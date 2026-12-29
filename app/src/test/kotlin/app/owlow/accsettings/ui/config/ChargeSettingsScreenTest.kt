package app.owlow.accsettings.ui.config

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import app.owlow.accsettings.ChargeLimitReceiver
import app.owlow.accsettings.R
import app.owlow.accsettings.acc.CapacityConfig
import app.owlow.accsettings.acc.GroupedConfigRead
import app.owlow.accsettings.ui.config.components.ConfigGroupSection
import app.owlow.accsettings.ui.theme.AccSettingTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Properties

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChargeSettingsScreenTest {
    @get:Rule val compose = createComposeRule()

    private fun render(hook: String, onEdit: (String, String) -> Unit) {
        val config = GroupedConfigRead(
            current = Properties().apply {
                setProperty(ChargeLimitReceiver.KEY, hook)
                setProperty("reset_batt_stats_on_pause", "false")
            },
            defaults = Properties(),
            currentCapacity = CapacityConfig.parse("(5 75 70 80 false)")
        )
        val groups = config.toConfigGroups()
        val fields = groups.flatMap { it.fields }.filter {
            it.key == ChargeLimitReceiver.FIELD || it.key == "reset_batt_stats_on_pause"
        }
        compose.setContent {
            AccSettingTheme {
                ConfigGroupSection(
                    ConfigGroupUiModel(R.string.stats_group_title, R.string.stats_group_summary, fields),
                    onEdit
                )
            }
        }
    }

    @Test
    fun switchesSendIndependentEdits() {
        val edits = mutableListOf<Pair<String, String>>()
        render("") { key, value -> edits.add(key to value) }
        compose.onAllNodes(isToggleable())[0].performClick()
        compose.onAllNodes(isToggleable())[1].performClick()
        assertEquals(listOf("reset_batt_stats_on_pause" to "true", ChargeLimitReceiver.FIELD to "true"), edits)
    }

    @Test
    fun existingPauseCommandDisablesReminder() {
        render("custom-script") { _, _ -> error("Unexpected edit") }
        compose.onAllNodes(isToggleable())[1].assertIsNotEnabled()
    }
}
