package app.owlow.accsettings.data

import app.owlow.accsettings.acc.AccStateManager
import app.owlow.accsettings.acc.AccStatus
import app.owlow.accsettings.acc.ChargingControlMode

interface OverviewRepository {
    suspend fun loadStatus(): AccStatus?
    suspend fun startService(): AccStatus?
    suspend fun setDaemonRunning(enabled: Boolean): AccStatus?
    suspend fun setForceStopCharging(enabled: Boolean, condition: String?): AccStatus?
    suspend fun enableCharging(condition: String?): AccStatus?
    suspend fun forceFullCharge(capacity: Int): AccStatus?
    suspend fun cancelChargeAction(mode: ChargingControlMode): AccStatus?
}

object LiveOverviewRepository : OverviewRepository {
    override suspend fun loadStatus(): AccStatus? = AccStateManager.refreshStatus()

    override suspend fun startService(): AccStatus? {
        check(AccStateManager.setDaemonRunning(true)) { "ACC command failed" }
        return AccStateManager.accStatus.value
    }

    override suspend fun setDaemonRunning(enabled: Boolean): AccStatus? {
        check(AccStateManager.setDaemonRunning(enabled)) { "ACC command failed" }
        return AccStateManager.accStatus.value
    }

    override suspend fun setForceStopCharging(enabled: Boolean, condition: String?): AccStatus? {
        check(AccStateManager.setForceStopCharging(enabled, condition)) { "ACC command failed" }
        return AccStateManager.accStatus.value
    }

    override suspend fun enableCharging(condition: String?): AccStatus? {
        check(AccStateManager.enableCharging(condition)) { "ACC command failed" }
        return AccStateManager.accStatus.value
    }

    override suspend fun forceFullCharge(capacity: Int): AccStatus? {
        check(AccStateManager.forceFullCharge(capacity)) { "ACC command failed" }
        return AccStateManager.accStatus.value
    }

    override suspend fun cancelChargeAction(mode: ChargingControlMode): AccStatus? {
        check(AccStateManager.cancelChargeAction(mode)) { "ACC command failed" }
        return AccStateManager.accStatus.value
    }
}
