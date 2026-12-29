package app.owlow.accsettings.acc

import java.util.Properties

class AccBridge(
    private val capabilityProbe: suspend () -> AccCapability,
    private val versionReader: suspend () -> Pair<Int, String?>,
    private val daemonReader: suspend () -> Boolean,
    private val currentConfigReader: suspend () -> Properties,
    private val defaultConfigReader: suspend () -> Properties,
    private val latestGroupedConfigReader: suspend () -> GroupedConfigRead = {
        GroupedConfigRead(current = currentConfigReader(), defaults = defaultConfigReader())
    },
    private val groupedPatchWriter: suspend (PatchGroup, GroupedConfigRead) -> GroupApplyWriteResult = { _, _ ->
        GroupApplyWriteResult.Success
    },
    private val verificationGroupedConfigReader: suspend () -> GroupedConfigRead = {
        latestGroupedConfigReader()
    },
    private val installAction: suspend () -> Unit = {},
    private val upgradeAction: suspend () -> Unit = {},
    private val repairAction: suspend () -> Unit = {},
    private val uninstallAction: suspend () -> Unit = {},
    private val daemonToggleAction: suspend (Boolean) -> Boolean = { it },
    private val forceStopChargingAction: suspend (Boolean, String?) -> Boolean = { _, _ -> false },
    private val enableChargingAction: suspend (String?) -> Boolean = { _ -> false },
    private val forceFullChargeAction: suspend (Int) -> Boolean = { _ -> false },
    private val batteryHealthReader: suspend (Int) -> String = { "!" },
    private val resetBatteryStatsAction: suspend () -> Boolean = { false },
    private val exportLogsAction: suspend () -> String = { "" },
    private val cancelChargeActionImpl: suspend (ChargingControlMode) -> Boolean = { _ -> false },
    private val reinitializeAction: suspend () -> Unit = {},
    private val lifecycleCapabilityRefresh: suspend () -> AccCapability = {
        capabilityProbe()
    },
    private val groupedConfigReader: suspend (Properties, Properties) -> GroupedConfigRead = { current, defaults ->
        GroupedConfigRead(current = current, defaults = defaults)
    },
    private val bundledVersionCodeProvider: () -> Int = { 0 },
    private val chargingInfoReader: (suspend () -> ChargingInfo?)? = null,
    private val taskRunner: AccTaskRunner = AccTaskRunner()
) {
    suspend fun probeCapabilities(): AccCapability = capabilityProbe()

    suspend fun readStatus(): AccStatus {
        val (installedVersionCode, installedVersionName) = versionReader()
        val daemonRunning = daemonReader()
        val chargingInfo = chargingInfoReader?.invoke()
        return AccStatusResolver.resolve(
            installedVersionCode = installedVersionCode,
            installedVersionName = installedVersionName,
            bundledVersionCode = bundledVersionCodeProvider(),
            daemonRunning = daemonRunning,
            chargingInfo = chargingInfo
        )
    }

    suspend fun readCurrentConfig(): Properties = currentConfigReader()

    suspend fun readDefaultConfig(): Properties = defaultConfigReader()

    suspend fun readGroupedConfig(): GroupedConfigRead {
        val current = readCurrentConfig()
        val defaults = readDefaultConfig()
        return groupedConfigReader(current, defaults).resolveGroups()
    }

    suspend fun applyGroupedPatch(request: ApplyGroupedPatchRequest): ApplyGroupedPatchResult =
        taskRunner.runSerialized {
            val latest = latestGroupedConfigReader()
            if (!latest.isSameAs(request.base)) {
                return@runSerialized ApplyGroupedPatchResult.StaleBaseConfig
            }

            val validationErrors = validateRequest(request)
            if (validationErrors.isNotEmpty()) {
                return@runSerialized ApplyGroupedPatchResult.ValidationFailed(validationErrors)
            }

            val appliedGroups = mutableListOf<PatchGroup>()
            val failedGroups = linkedMapOf<PatchGroup, String>()

            val changes = request.target.changedProperties(latest)
            for (group in request.groups.sortedBy { it.ordinal }) {
                // Keep typed thresholds intact and send only edited properties to ACC.
                val properties = Properties()
                changes[group].orEmpty().forEach { key ->
                    properties.setProperty(key, request.target.current.getProperty(key))
                }
                val patch = request.target.copy(current = properties)
                when (val result = groupedPatchWriter(group, patch)) {
                    GroupApplyWriteResult.Success -> appliedGroups += group
                    is GroupApplyWriteResult.Failure -> failedGroups[group] = result.message
                }
            }

            val verified = verificationGroupedConfigReader()
            return@runSerialized when {
                failedGroups.isNotEmpty() -> ApplyGroupedPatchResult.Partial(
                    appliedGroups = appliedGroups,
                    failedGroups = failedGroups,
                    verifiedConfig = verified
                )
                !verified.isSameAs(request.target) -> ApplyGroupedPatchResult.VerificationMismatch(
                    appliedGroups = appliedGroups,
                    verifiedConfig = verified
                )
                else -> ApplyGroupedPatchResult.Success(
                    appliedGroups = appliedGroups,
                    verifiedConfig = verified
                )
            }
        }

    private fun validateRequest(request: ApplyGroupedPatchRequest): List<String> {
        val errors = mutableListOf<String>()
        if (PatchGroup.CAPACITY in request.groups) {
            val capacity = request.target.currentCapacity
            if (capacity != null &&
                capacity.mode == ConfigGroupMode.NORMAL &&
                !isValidCapacityOrdering(capacity)
            ) {
                errors += "capacity ordering is invalid"
            }
        }
        if (PatchGroup.TEMPERATURE in request.groups) {
            val temperature = request.target.currentTemperature
            if (temperature != null &&
                temperature.mode == ConfigGroupMode.NORMAL &&
                !isValidTemperatureOrdering(temperature)
            ) {
                errors += "temperature ordering is invalid"
            }
        }
        return errors
    }

    private fun isValidCapacityOrdering(capacity: CapacityConfig): Boolean {
        val shutdownEffective = if (capacity.shutdown < 1) -1 else capacity.shutdown
        if (capacity.cooldown == 101) {
            return shutdownEffective < capacity.resume && capacity.resume < capacity.pause
        }
        return shutdownEffective < capacity.resume &&
            capacity.resume <= capacity.cooldown &&
            capacity.cooldown <= capacity.pause
    }

    private fun isValidTemperatureOrdering(temperature: TemperatureConfig): Boolean {
        val shutdownEffective = if (temperature.shutdown < 1) Int.MAX_VALUE else temperature.shutdown
        return temperature.resume <= temperature.pause && temperature.pause <= shutdownEffective
    }

    suspend fun ensureInstalled(): LifecycleActionResult = taskRunner.runSerialized {
        val capability = probeCapabilities()
        val installedVersionCode = capability.staticAvailability.accVersionCode
        val decision = when {
            installedVersionCode <= 0 -> LifecycleDecision.INSTALL
            bundledVersionCodeProvider() > installedVersionCode -> LifecycleDecision.UPGRADE
            else -> LifecycleDecision.NO_OP
        }
        when (decision) {
            LifecycleDecision.INSTALL -> installAction()
            LifecycleDecision.UPGRADE -> upgradeAction()
            LifecycleDecision.NO_OP,
            LifecycleDecision.REPAIR,
            LifecycleDecision.UNINSTALL,
            LifecycleDecision.REINITIALIZE -> Unit
        }
        LifecycleActionResult(decision = decision, capability = lifecycleCapabilityRefresh())
    }

    suspend fun repair(): LifecycleActionResult = taskRunner.runSerialized {
        repairAction()
        LifecycleActionResult(
            decision = LifecycleDecision.REPAIR,
            capability = lifecycleCapabilityRefresh()
        )
    }

    suspend fun uninstall(): LifecycleActionResult = taskRunner.runSerialized {
        uninstallAction()
        LifecycleActionResult(
            decision = LifecycleDecision.UNINSTALL,
            capability = lifecycleCapabilityRefresh()
        )
    }

    suspend fun reinitialize(): LifecycleActionResult = taskRunner.runSerialized {
        reinitializeAction()
        LifecycleActionResult(
            decision = LifecycleDecision.REINITIALIZE,
            capability = lifecycleCapabilityRefresh()
        )
    }

    suspend fun setDaemonRunning(daemonRunning: Boolean): DaemonActionResult = taskRunner.runSerialized {
        val success = daemonToggleAction(daemonRunning)
        DaemonActionResult(success = success, daemonRunning = if (success) daemonRunning else daemonReader())
    }

    suspend fun setForceStopCharging(enabled: Boolean, condition: String?): DaemonActionResult = taskRunner.runSerialized {
        val success = forceStopChargingAction(enabled, condition)
        DaemonActionResult(success = success, daemonRunning = if (success) !enabled else daemonReader())
    }

    /** Enables charging, optionally to a target condition (ACC blocks until met, detached via nohup). */
    suspend fun enableCharging(condition: String?): DaemonActionResult = taskRunner.runSerialized {
        val success = enableChargingAction(condition)
        DaemonActionResult(success = success, daemonRunning = if (success) true else daemonReader())
    }

    /** One-shot force-full charge to [capacity]%. Fire-and-forget; ACC handles completion. */
    suspend fun forceFullCharge(capacity: Int): DaemonActionResult = taskRunner.runSerialized {
        val success = forceFullChargeAction(capacity)
        DaemonActionResult(success = success, daemonRunning = daemonReader())
    }

    /** Estimates battery health for a design capacity (mAh). */
    suspend fun readBatteryHealth(designCapacityMah: Int): String = batteryHealthReader(designCapacityMah)

    /** Resets Android battery statistics via ACC. */
    suspend fun resetBatteryStats(): Boolean = taskRunner.runSerialized {
        resetBatteryStatsAction()
    }

    /** Exports ACC logs, returning the destination path. */
    suspend fun exportLogs(): String = taskRunner.runSerialized {
        exportLogsAction()
    }

    /** Cancels the in-effect charging-control operation and restores the normal charging config. */
    suspend fun cancelChargeAction(mode: ChargingControlMode): Boolean = taskRunner.runSerialized {
        cancelChargeActionImpl(mode)
    }
}
