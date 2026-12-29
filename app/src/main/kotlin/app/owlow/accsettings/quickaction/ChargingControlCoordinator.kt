package app.owlow.accsettings.quickaction

import android.content.Context
import android.os.SystemClock
import app.owlow.accsettings.ChargeLimitReceiver
import app.owlow.accsettings.acc.AccStatus
import app.owlow.accsettings.acc.ChargingControlMode
import app.owlow.accsettings.data.ForceStopChargingStore
import app.owlow.accsettings.data.ForceStopState
import app.owlow.accsettings.data.LiveOverviewRepository
import app.owlow.accsettings.data.OverviewRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns start/stop of the foreground service that hosts the live notification.
 *
 * Implementations must support idempotent [stop] — it is safe to call even when the service
 * was never started (e.g. cancelling with no active operation).
 */
interface ServiceController {
    fun start()
    fun stop()
}

class ChargingControlCoordinator(
    private val repository: OverviewRepository,
    private val store: ForceStopChargingStore,
    private val serviceController: ServiceController,
    private val bootTimestampMs: () -> Long = { 0L },
    private val onTargetReached: (Int) -> Unit = {},
    private val elapsedTimeMs: () -> Long = SystemClock::elapsedRealtime
) {
    private val _state = MutableStateFlow(store.load())
    val state: StateFlow<ForceStopState> = _state.asStateFlow()

    data class Snapshot(val status: AccStatus?, val task: ForceStopState)
    private var cached: Snapshot? = null
    private var sampledAt = 0L

    /** Read and reconcile under the same lock as task replacement. */
    suspend fun refresh(force: Boolean = false): Snapshot = executionMutex.withLock {
        val recent = cached
        if (!force && recent != null && elapsedTimeMs() - sampledAt in 0L until SAMPLE_TTL_MS) {
            return@withLock recent
        }
        val status = repository.loadStatus()
        val task = reconcileLocked(status, System.currentTimeMillis())
        sampledAt = elapsedTimeMs()
        Snapshot(status, task).also { cached = it }
    }

    suspend fun changeDaemon(start: Boolean, initial: Boolean = false): AccStatus? =
        executionMutex.withLock {
            cached = null
            if (initial) repository.startService() else repository.setDaemonRunning(start)
        }

    suspend fun execute(action: QuickAction, sink: FeedbackSink? = null): ForceStopState =
        executionMutex.withLock {
            cached = null
            when (action) {
                is QuickAction.Pause -> runStart({ repository.setForceStopCharging(true, action.condition) }, ChargingControlMode.STOP, action.condition, sink)
                is QuickAction.ChargeTo -> runStart({ repository.enableCharging(action.target) }, ChargingControlMode.CHARGE_TO, action.target, sink)
                is QuickAction.ForceFull -> runStart({ repository.forceFullCharge(action.capacity) }, ChargingControlMode.FORCE_FULL, action.capacity.toString(), sink)
                // cancelAnyLocked, not cancelAny — the lock is already held here (Mutex is non-reentrant).
                QuickAction.Cancel -> cancelAnyLocked(sink)
                is QuickAction.StartDaemon -> runDaemon({ repository.setDaemonRunning(true) }, sink)
                is QuickAction.StopDaemon -> runDaemon({ repository.setDaemonRunning(false) }, sink)
            }
        }

    /** Cancel the active operation (if any) and restore normal charging. Mutex-guarded like [execute]. */
    suspend fun cancelAny(sink: FeedbackSink? = null): ForceStopState = executionMutex.withLock {
        cancelAnyLocked(sink)
    }

    /** Cancel body, to be called only while [executionMutex] is held. */
    private suspend fun cancelAnyLocked(sink: FeedbackSink?): ForceStopState {
        cached = null
        val active = store.load()
        if (active.active) {
            repository.cancelChargeAction(active.mode)
        }
        val cleared = clearTask()
        sink?.show("Charging restored")
        return cleared
    }

    private fun clearTask(): ForceStopState {
        val cleared = ForceStopState(active = false)
        store.clear()
        _state.value = cleared
        serviceController.stop()
        return cleared
    }

    private suspend fun runStart(
        call: suspend () -> Unit,
        mode: ChargingControlMode,
        condition: String?,
        sink: FeedbackSink?
    ): ForceStopState {
        val current = store.load()
        if (current.active) {
            // Auto-cancel first. If cancelling the active op fails, do NOT start the new one —
            // two blocking acc commands must never fight for ACC's lock.
            repository.cancelChargeAction(current.mode)
            clearTask()
        }
        if (mode == ChargingControlMode.CHARGE_TO && condition == null) {
            // Cancelling an active task already restored the daemon.
            if (!current.active) call()
            sink?.show("Charging restored")
            return store.load().also { _state.value = it }
        }
        call()
        val active = ForceStopState(
            active = true,
            mode = mode,
            condition = condition,
            startedAt = System.currentTimeMillis()
        )
        store.save(active)
        _state.value = active
        serviceController.start()
        sink?.show("Done")
        return active
    }

    private suspend fun runDaemon(call: suspend () -> Unit, sink: FeedbackSink?): ForceStopState {
        call()
        sink?.show("Done")
        return store.load()
    }

    internal suspend fun reconcile(status: AccStatus?, now: Long): ForceStopState =
        executionMutex.withLock {
            cached = null
            reconcileLocked(status, now)
        }

    private fun reconcileLocked(status: AccStatus?, now: Long): ForceStopState {
        val current = store.load()
        val info = status?.takeIf { it.lastError == null }?.chargingInfo
        val chargingStatus = info?.status
        val level = info?.level
        val boot = bootTimestampMs()
        val result = ForceStopReconciler.reconcile(current, chargingStatus, level, boot, now)
        if (result.recovered) {
            clearTask()
            result.reachedTarget?.let(onTargetReached)
        } else {
            _state.value = current
        }
        return _state.value
    }

    companion object {
        private const val SAMPLE_TTL_MS = 3_000L
        private val executionMutex = Mutex()
        private var instance: ChargingControlCoordinator? = null

        @Synchronized
        fun forContext(context: Context): ChargingControlCoordinator =
            instance ?: create(context.applicationContext).also { instance = it }

        private fun create(context: Context) = ChargingControlCoordinator(
            repository = LiveOverviewRepository,
            store = ForceStopChargingStore.from(context.applicationContext),
            serviceController = ServiceControllerImpl(context.applicationContext),
            bootTimestampMs = { System.currentTimeMillis() - SystemClock.elapsedRealtime() },
            onTargetReached = { ChargeLimitReceiver.sendCompletion(context, it) }
        )
    }
}
