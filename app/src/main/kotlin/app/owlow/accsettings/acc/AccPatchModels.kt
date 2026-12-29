package app.owlow.accsettings.acc

enum class PatchGroup {
    CAPACITY,
    TEMPERATURE,
    COOLDOWN,
    CHARGING_CONTROL,
    CURRENT_VOLTAGE,
    RUNTIME_HOOKS,
    STATS_RESET
}

data class ApplyGroupedPatchRequest(
    val base: GroupedConfigRead,
    val target: GroupedConfigRead,
    val groups: Set<PatchGroup>,
    val allowProtectedGroupRebuild: Boolean = false
)

internal fun GroupedConfigRead.changedProperties(base: GroupedConfigRead): Map<PatchGroup, List<String>> =
    current.stringPropertyNames()
        .filterNot(::isStructuredThresholdKey)
        .filter { current.getProperty(it) != base.current.getProperty(it) }
        .groupBy(::inferGroup)

private fun inferGroup(key: String): PatchGroup = when {
    key.contains("cooldown") -> PatchGroup.COOLDOWN
    key.contains("charging_switch") || key.contains("batt_idle") -> PatchGroup.CHARGING_CONTROL
    key.contains("charging_current") || key.contains("charging_voltage") -> PatchGroup.CURRENT_VOLTAGE
    key.contains("reset_batt_stats") -> PatchGroup.STATS_RESET
    else -> PatchGroup.RUNTIME_HOOKS
}

internal fun isStructuredThresholdKey(key: String): Boolean = key in thresholdKeys

private val thresholdKeys = setOf(
    "capacity",
    "temperature",
    "shutdown_capacity",
    "cooldown_capacity",
    "resume_capacity",
    "pause_capacity",
    "capacity_mask",
    "cooldown_temp",
    "resume_temp",
    "max_temp",
    "shutdown_temp"
)
