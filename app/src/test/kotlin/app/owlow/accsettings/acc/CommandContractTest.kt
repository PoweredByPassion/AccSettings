package app.owlow.accsettings.acc

import app.owlow.accsettings.ChargeLimitReceiver
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Contract tests for the exact command strings [Command] sends to the ACC executable.
 *
 * These lock in the real-device-verified ACC CLI shape: a single `--set` option followed by
 * space-separated `prop=value` assignments, and no `--` prefix on individual assignments
 * (i.e. `acca --set sc=10`, never `acca --set --sc=10`).
 *
 * All tests short-circuit [Command.exec] via [Command.execOverride] so no real Shell is invoked,
 * and preset a known accPath via [Command.findAccExecutable] so path resolution never touches
 * the Shell either.
 */
class CommandContractTest {
    private val captured = mutableListOf<String>()

    @Before
    fun setUp() {
        captured.clear()
        Command.resetForTesting()
        // Preset the resolved ACC path so requireAccExecutable/findAccExecutable return it
        // without calling execTest() (which would hit the real Shell). The cache-revalidation
        // step re-checks pathExists on every call, so the path check is stubbed to keep the
        // whole resolution path off the Shell.
        val pathExists = { path: String -> path == "/dev/acca" || path == "/dev/accd" }
        Command.execTestOverride = pathExists
        Command.findAccExecutable(pathExists)
        Command.execOverride = { cmd ->
            captured += cmd
            ""
        }
    }

    @After
    fun tearDown() = Command.resetForTesting()

    @Test
    fun setConfig_uses_set_without_double_dash() = runBlocking {
        Command.setConfig("sc", "10")
        assertEquals(listOf("/dev/acca --set sc=10"), captured)
        assertFalse(captured.single().contains("--sc="))
    }

    @Test
    fun multiWordHookIsOneAssignment() = runBlocking {
        Command.setConfig("run_cmd_on_pause", "am broadcast --user 0")
        assertEquals(listOf("/dev/acca --set run_cmd_on_pause='am broadcast --user 0'"), captured)
    }

    @Test
    fun setConfig_batch_single_dash_set() = runBlocking {
        // The (property, vararg values) signature carries extra prop=val tokens in values,
        // yielding a single --set with space-separated assignments and no per-arg -- prefix.
        Command.setConfig("sc", "10", "cc", "65")
        assertEquals(listOf("/dev/acca --set sc=10 cc=65"), captured)
        assertFalse(captured.single().contains("--cc="))
    }

    @Test
    fun getCurrentConfig_uses_print() = runBlocking {
        Command.getCurrentConfig()
        assertEquals(listOf("/dev/acca --set --print"), captured)
    }

    @Test
    fun quotedPauseCommandRoundTripsThroughReminderCheck() = runBlocking {
        Command.execOverride = { "pause_capacity=45\nrun_cmd_on_pause=\"${ChargeLimitReceiver.HOOK}\"" }
        val config = Command.getCurrentConfig()
        assertEquals(ChargeLimitReceiver.HOOK, config.getProperty(ChargeLimitReceiver.KEY))
        assertTrue(ChargeLimitReceiver.shouldNotify(config, 0, 45))
    }

    @Test
    fun emptyPauseCommandIsDistinctFromUnsupportedSetting() = runBlocking {
        Command.execOverride = { "run_cmd_on_pause=\"\"" }
        assertEquals("", Command.getCurrentConfig().getProperty(ChargeLimitReceiver.KEY))
        assertEquals("", Command.getDefaultConfig().getProperty(ChargeLimitReceiver.KEY))
        Command.execOverride = { "pause_capacity=45" }
        assertNull(Command.getCurrentConfig().getProperty(ChargeLimitReceiver.KEY))
    }

    @Test
    fun onlyOuterPauseCommandQuotesAreRemoved() = runBlocking {
        val custom = "echo \"battery full\""
        for (value in listOf(custom, "\"$custom\"")) {
            Command.execOverride = { "run_cmd_on_pause=$value\nother=\"unchanged\"" }
            val config = Command.getCurrentConfig()
            assertEquals(custom, config.getProperty(ChargeLimitReceiver.KEY))
            assertEquals("\"unchanged\"", config.getProperty("other"))
        }
    }

    @Test
    fun getVersion_uses_dash_v() = runBlocking {
        Command.getVersion()
        assertEquals(listOf("/dev/acca -v"), captured)
    }

    @Test
    fun isDaemonRunning_uses_daemon() = runBlocking {
        Command.isDaemonRunning()
        assertEquals(listOf("/dev/acca --daemon"), captured)
    }

    @Test
    fun disableCharging_uses_dash_d() = runBlocking {
        Command.disableCharging()
        assertEquals(listOf("/dev/acca -d"), captured)
    }

    @Test
    fun disableCharging_with_duration_uses_detached_chained_command() = runBlocking {
        Command.disableCharging("1h")
        assertEquals(listOf("nohup sh -c \"/dev/acca -d 1h; /dev/accd\" > /dev/null 2>&1 &"), captured)
    }

    @Test
    fun disableCharging_with_capacity_uses_detached_chained_command() = runBlocking {
        Command.disableCharging("50%")
        assertEquals(listOf("nohup sh -c \"/dev/acca -d 50%; /dev/accd\" > /dev/null 2>&1 &"), captured)
    }

    @Test
    fun startDaemon_uses_accd_command() = runBlocking {
        Command.startDaemon()
        assertEquals(listOf("/dev/accd"), captured)
    }

    @Test
    fun enableCharging_without_condition_delegates_to_startDaemon() = runBlocking {
        Command.enableCharging()
        assertEquals(listOf("/dev/accd"), captured)
    }

    @Test
    fun enableCharging_with_capacity_uses_detached_chained_command() = runBlocking {
        Command.enableCharging("75%")
        assertEquals(listOf("nohup sh -c \"/dev/acca -e 75%; /dev/accd\" > /dev/null 2>&1 &"), captured)
    }

    @Test
    fun enableCharging_with_duration_uses_detached_chained_command() = runBlocking {
        Command.enableCharging("30m")
        assertEquals(listOf("nohup sh -c \"/dev/acca -e 30m; /dev/accd\" > /dev/null 2>&1 &"), captured)
    }

    @Test
    fun forceFullCharge_uses_detached_dash_f_with_capacity() = runBlocking {
        Command.forceFullCharge(90)
        assertEquals(listOf("nohup sh -c \"/dev/acca -f 90; /dev/accd\" > /dev/null 2>&1 &"), captured)
    }

    @Test
    fun forceFullCharge_defaults_to_100() = runBlocking {
        Command.forceFullCharge()
        assertEquals(listOf("nohup sh -c \"/dev/acca -f 100; /dev/accd\" > /dev/null 2>&1 &"), captured)
    }

    @Test
    fun readBatteryHealth_uses_dash_H() = runBlocking {
        Command.execOverride = { cmd ->
            captured += cmd
            "87.3%"
        }
        assertEquals("87.3%", Command.readBatteryHealth(4000))
        assertEquals(listOf("/dev/acca -H 4000"), captured)
    }

    @Test
    fun readBatteryHealth_returnsExclamationOnEmptyOutput() = runBlocking {
        Command.execOverride = { "" }
        assertEquals("!", Command.readBatteryHealth(4000))
    }

    @Test
    fun resetBatteryStats_uses_dash_R() = runBlocking {
        Command.resetBatteryStats()
        assertEquals(listOf("/dev/acca -R"), captured)
    }

    @Test
    fun exportLogs_uses_dash_l_dash_e() = runBlocking {
        Command.execOverride = { cmd ->
            captured += cmd
            "/sdcard/Download/acc-logs-device_20260811.tgz"
        }
        assertEquals(
            "/sdcard/Download/acc-logs-device_20260811.tgz",
            Command.exportLogs()
        )
        assertEquals(listOf("/dev/acca -l -e"), captured)
    }

    @Test
    fun cancelChargeAction_stop_pkills_then_restarts_daemon() = runBlocking {
        Command.cancelChargeAction(ChargingControlMode.STOP)
        assertEquals(
            listOf("pkill -f \"/dev/acca -d\" > /dev/null 2>&1; true", "/dev/accd"),
            captured
        )
    }

    @Test
    fun cancelChargeAction_chargeTo_pkills_dash_e() = runBlocking {
        Command.cancelChargeAction(ChargingControlMode.CHARGE_TO)
        assertEquals(
            listOf("pkill -f \"/dev/acca -e\" > /dev/null 2>&1; true", "/dev/accd"),
            captured
        )
    }

    @Test
    fun cancelChargeAction_forceFull_pkills_dash_f() = runBlocking {
        Command.cancelChargeAction(ChargingControlMode.FORCE_FULL)
        assertEquals(
            listOf("pkill -f \"/dev/acca -f\" > /dev/null 2>&1; true", "/dev/accd"),
            captured
        )
    }

    @Test
    fun setConfig_rejectsOddNumberOfArguments() = runBlocking {
        try {
            Command.setConfig("sc", "10", "cc")
            org.junit.Assert.fail("Expected IllegalArgumentException for odd argument count")
        } catch (e: IllegalArgumentException) {
            assertEquals("setConfig requires property/value pairs", e.message)
        }
    }

    @Test
    fun listChargingSwitches_uses_dash_s_s_colon() = runBlocking {
        Command.execOverride = { cmd ->
            captured += cmd
            "battery/charging_enabled 1 0\ninput_suspend 1 0\n"
        }
        assertEquals(
            listOf("battery/charging_enabled 1 0", "input_suspend 1 0"),
            Command.listChargingSwitches()
        )
        assertEquals(listOf("/dev/acca -s s:"), captured)
    }

    @Test
    fun listChargingSwitches_trims_and_skips_blank_lines() = runBlocking {
        Command.execOverride = { "  battery/charging_enabled  1 0  \n\n  \n" }
        assertEquals(listOf("battery/charging_enabled  1 0"), Command.listChargingSwitches())
    }

    @Test
    fun listChargingSwitches_returnsEmptyOnFailure() = runBlocking {
        Command.execOverride = { throw Command.NotRootException() }
        assertEquals(emptyList<String>(), Command.listChargingSwitches())
    }

    @Test
    fun readMaxChargingCurrent_uses_full_key_print() = runBlocking {
        Command.execOverride = { cmd ->
            captured += cmd
            "max_charging_current=500\n"
        }
        assertEquals("500", Command.readMaxChargingCurrent())
        assertEquals(listOf("/dev/acca --set --print max_charging_current"), captured)
    }

    @Test
    fun readMaxChargingVoltage_uses_full_key_print() = runBlocking {
        Command.execOverride = { cmd ->
            captured += cmd
            "max_charging_voltage=4200\n"
        }
        assertEquals("4200", Command.readMaxChargingVoltage())
        assertEquals(listOf("/dev/acca --set --print max_charging_voltage"), captured)
    }

    @Test
    fun readMaxChargingCurrent_ignoresUnrelatedLines() = runBlocking {
        // --set --print emits the whole config; only the exact key= line is used.
        Command.execOverride = { "acc_version=v2025.5.18-dev (202505180)\n\nmax_charging_current=500\n" }
        assertEquals("500", Command.readMaxChargingCurrent())
    }

    @Test
    fun readMaxChargingCurrent_returnsNullWhenKeyAbsent() = runBlocking {
        Command.execOverride = { "acc_version=v2025.5.18-dev (202505180)\n" }
        assertNull(Command.readMaxChargingCurrent())
    }
}
