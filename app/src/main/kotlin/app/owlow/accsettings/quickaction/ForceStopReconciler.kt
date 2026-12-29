package app.owlow.accsettings.quickaction

import app.owlow.accsettings.acc.ChargingControlMode
import app.owlow.accsettings.data.ForceStopState

/**
 * Shared recovery detection for charging-control operations.
 *
 * Both the app Overview VM and the notification service call this on every status refresh to
 * decide whether an in-effect operation has ended (duration elapsed / capacity reached /
 * charging resumed past the grace period / started before last boot) and can be cleared.
 */
object ForceStopReconciler {
    /**
     * Seconds after enabling before a `Charging` status is trusted as recovery. The detached
     * `acc -d <condition>` takes a moment to actually cut the charging switch; during that
     * window the battery still reports `Charging` even though force-stop is in effect.
     */
    const val RECOVERY_GRACE_SECONDS = 15L

    data class ReconcileResult(
        val active: Boolean,
        val mode: ChargingControlMode,
        val condition: String?,
        val startedAt: Long?,
        val recovered: Boolean,
        val reachedTarget: Int? = null
    )

    fun reconcile(
        current: ForceStopState,
        chargingStatus: String?,
        level: String?,
        bootTimestampMs: Long,
        now: Long
    ): ReconcileResult {
        if (!current.active) {
            return current.toResult(recovered = false)
        }
        val elapsed = current.startedAt?.let { ((now - it) / 1000L).coerceAtLeast(0L) } ?: 0L
        // Started before last boot: ACC's detached timer and the sysfs switch die on reboot, and
        // ACC's boot service restarts the daemon with the normal config, so the state is stale.
        if (current.startedAt != null && current.startedAt < bootTimestampMs) {
            return current.toResult(recovered = true)
        }
        // Android reports levels such as "85.0". Keep fractional values for threshold comparisons.
        val percent = level?.trim()?.toDoubleOrNull()?.takeIf { it in 0.0..100.0 }
        val target = when (current.mode) {
            ChargingControlMode.CHARGE_TO -> current.condition?.takeIf { it.endsWith("%") }
                ?.removeSuffix("%")?.toIntOrNull()
            ChargingControlMode.FORCE_FULL -> current.condition?.toIntOrNull()
            ChargingControlMode.STOP -> null
        }
        if (target != null && target in 1..100 && percent != null && percent >= target) {
            return current.toResult(recovered = true).copy(reachedTarget = target)
        }
        return current.toResult(recovered = isRecovered(current, chargingStatus, percent, elapsed))
    }

    private fun isRecovered(
        current: ForceStopState,
        chargingStatus: String?,
        percent: Double?,
        elapsed: Long
    ): Boolean {
        val charging = chargingStatus?.trim()?.equals("charging", ignoreCase = true) == true
        return when (current.mode) {
            ChargingControlMode.STOP -> {
                val durationSeconds = when (current.condition) {
                    "30m" -> 30 * 60L
                    "1h" -> 60 * 60L
                    "2h" -> 2 * 60 * 60L
                    else -> null
                }
                val capacityThreshold = when (current.condition) {
                    "50%" -> 50
                    "60%" -> 60
                    "70%" -> 70
                    else -> null
                }
                when {
                    charging && elapsed >= RECOVERY_GRACE_SECONDS -> true
                    durationSeconds != null && elapsed >= durationSeconds -> true
                    capacityThreshold != null && percent != null && percent <= capacityThreshold -> true
                    else -> false
                }
            }
            ChargingControlMode.CHARGE_TO -> {
                // Older versions persisted "resume now" as an unbounded task.
                if (current.condition == null) return true
                val durationSeconds = when (current.condition) {
                    "30m" -> 30 * 60L
                    "1h" -> 60 * 60L
                    else -> null
                }
                durationSeconds != null && elapsed >= durationSeconds
            }
            ChargingControlMode.FORCE_FULL ->
                !charging && chargingStatus != null && elapsed >= RECOVERY_GRACE_SECONDS
        }
    }

    private fun ForceStopState.toResult(recovered: Boolean) = ReconcileResult(
        active = active && !recovered,
        mode = mode,
        condition = condition,
        startedAt = startedAt,
        recovered = recovered
    )
}
