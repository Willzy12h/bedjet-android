package io.github.willzy12h.nocturne.ui

import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.store.WakePreference
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class SettingsNavigationTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, widthDp = 411, fontScale = 1f)
    @get:Rule val rules = ui.rules
    private val rows = listOf(
        "bedjet" to "BedJet", "wake-protection" to "Wake protection", "night" to "Wake & reminders", "appearance" to "Appearance",
        "widgets" to "Widgets", "permissions" to "Permissions", "backups" to "Profiles and backups", "notifications" to "Notifications",
        "sleep" to "Night history", "health" to "Health Connect", "about" to "Help and about",
    )
    private fun settings() = ui.compose.onNode(hasText(ui.s(R.string.tab_settings)) and hasClickAction()).performClick()
    private fun row(id: String) = ui.compose.onNodeWithTag("settings-page-$id").performScrollTo()

    @Test fun eachSettingsDestinationOpensItsPage() {
        settings()
        val titles = mapOf(
            "bedjet" to R.string.settings_nav_bedjet,
            "night" to R.string.settings_nav_night,
            "wake-protection" to R.string.wake_protection,
            "appearance" to R.string.settings_nav_appearance,
            "widgets" to R.string.studio_widgets, "permissions" to R.string.settings_nav_permissions,
            "backups" to R.string.settings_nav_backups,
            "notifications" to R.string.settings_nav_notifications,
            "sleep" to R.string.history_title,
            "health" to R.string.settings_nav_health,
            "about" to R.string.settings_nav_about,
        )
        for ((id, label) in rows) {
            row(id).assertTextContains(label, substring = true).assertHasClickAction().performClick()
            ui.compose.onNode(hasText(ui.s(titles.getValue(id))) and isHeading()).assertIsDisplayed()
            ui.compose.onNodeWithTag("settings-back").performClick()
            row(id).assertExists()
        }
    }

    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun wakeChoiceIsAccessibleRetainedAndIndependentOfProtectionSetup() {
        settings()
        row("wake-protection").performClick()
        fun choice(mode: WakePreference) = ui.compose.onNodeWithTag("wake-preference-" + mode.name).performScrollTo()
        choice(WakePreference.FOLLOW_PHONE).assertIsSelected()
        for (mode in listOf(WakePreference.CONFIRM_PHONE, WakePreference.SCHEDULE)) {
            choice(mode).assertHeightIsAtLeast(48.dp).performTouchInput { click() }
            ui.waitUntil { ui.model.settings.value.wakePreference == mode }
            choice(mode).assertIsSelected()
            if (mode == WakePreference.CONFIRM_PHONE) ui.capture("wake-preference")
            assertEquals(null, ui.graph.repository.settings.value.wakeProtection)
        }
        ui.compose.activityRule.scenario.recreate()
        choice(WakePreference.SCHEDULE).assertIsSelected()
        choice(WakePreference.FOLLOW_PHONE).assertIsNotSelected()
    }

    @Test fun dismissingWakeProtectionFromSettingsLeavesItDisabled() {
        settings()
        row("wake-protection").performClick()
        ui.compose.onNodeWithText(ui.s(R.string.wake_protection_setup)).performScrollTo().performClick()
        ui.compose.onNodeWithText(ui.s(R.string.wake_not_now)).performScrollTo().performClick()
        assertEquals(null, ui.graph.repository.settings.value.wakeProtection)
        ui.compose.onNodeWithText(ui.s(R.string.wake_protection_setup)).assertIsDisplayed()
    }

    @Test fun settingsGroupsHaveOneFullRowPerDestinationAndEqualInsets() {
        settings()
        val sections = listOf(
            "Sleep & alarms" to listOf("wake-protection", "night", "sleep", "health"),
            "Your setup" to listOf("bedjet", "appearance", "widgets", "setup", "notifications", "permissions"),
            "Data & support" to listOf("backups", "about"),
        )
        // Use unclipped geometry so scrolling to later cards cannot hide a broken group order.
        var previousBottom = 0.dp
        for ((heading, ids) in sections) {
            val title = ui.compose.onNode(hasText(heading) and isHeading())
            val titleBounds = title.getUnclippedBoundsInRoot()
            assertTrue(titleBounds.top >= previousBottom)
            previousBottom = titleBounds.bottom
            for (id in ids) {
                val row = ui.compose.onNodeWithTag("settings-page-$id").assertHasClickAction().getUnclippedBoundsInRoot()
                val icon = ui.compose.onNodeWithTag("settings-icon-$id", useUnmergedTree = true).getUnclippedBoundsInRoot()
                val chevron = ui.compose.onNodeWithTag("settings-chevron-$id", useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertTrue("$id follows its heading", row.top >= previousBottom)
                assertTrue("$id has room for touch", row.bottom - row.top >= 60.dp)
                assertEquals(16.dp, icon.left - row.left)
                assertEquals(16.dp, row.right - chevron.right)
                previousBottom = row.bottom
            }
        }
    }

    @Test fun selectedPageSurvivesActivityRecreationAndBackReturnsToRoot() {
        settings()
        row("appearance").performClick()
        ui.compose.onNodeWithTag("night-palette-FOREST").performScrollTo().assertExists()
        ui.compose.activityRule.scenario.recreate()
        ui.compose.onNodeWithTag("night-palette-FOREST").performScrollTo().assertExists()
        ui.compose.onNodeWithTag("settings-back").performClick()
        row("appearance").assertExists()
    }

    @Test fun aboutLicencesOpensAndClosesItsDialog() {
        settings()
        row("about").performClick()
        ui.compose.onNode(hasText("Licences") and hasClickAction()).performScrollTo().performClick()
        ui.compose.onNode(hasText("Licences") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        ui.compose.onNode(hasText("Done") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        ui.compose.onAllNodes(isDialog()).assertCountEquals(0)
        ui.compose.onNodeWithText(ui.s(R.string.settings_source_code)).assertExists()
    }

    @Test fun scheduledThemeExplainsChosenPalettesWithoutOldFixedNames() {
        settings()
        row("appearance").performClick()
        ui.compose.onNodeWithText(ui.s(R.string.theme_scheduled)).performScrollTo().performClick()
        val help = ui.s(R.string.settings_scheduled_help)
        org.junit.Assert.assertFalse(help.contains("Daylight", ignoreCase = true))
        org.junit.Assert.assertFalse(help.contains("Midnight Ink", ignoreCase = true))
        org.junit.Assert.assertTrue(help.contains("night palette", ignoreCase = true))
        org.junit.Assert.assertTrue(help.contains("day palette", ignoreCase = true))
        org.junit.Assert.assertTrue(help.contains("equal", ignoreCase = true))
        ui.compose.onNodeWithText(help).assertExists()
        ui.compose.onNodeWithText("Day from").performScrollTo().assertExists()
    }

    private fun deepLink(backups: Int, alarms: Int) {
        ui.compose.runOnUiThread { ui.compose.activity.setContent {
            NocturneTheme(ui.graph.repository.settings.collectAsState().value, ui.graph.now()) {
                SettingsScreen(ui.model, Modifier, backupsRequest = backups, alarmsRequest = alarms)
            }
        } }
        ui.compose.waitForIdle()
    }

    @Test fun backupsRequestOpensBackupControls() {
        deepLink(backups = 1, alarms = 0)
        ui.compose.onNodeWithText(ui.s(R.string.settings_snapshot_now)).assertIsDisplayed()
    }

    @Test fun alarmsRequestOpensAlarmControls() {
        deepLink(backups = 0, alarms = 1)
        ui.compose.onNode(hasText(ui.s(R.string.settings_nav_night)) and isHeading()).assertIsDisplayed()
    }
}
