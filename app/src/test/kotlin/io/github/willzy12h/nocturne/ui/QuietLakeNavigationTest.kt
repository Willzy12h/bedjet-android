package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h819dp-xhdpi")
class QuietLakeNavigationTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 411, 1f) { f, _ -> lakeProgramme(f) }
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private fun tag(value: String) = c.onNodeWithTag(value)
    private fun tap(value: String) {
        val target = tag(value)
        if (!target.isDisplayed()) target.performScrollTo()
        target.assertIsDisplayed().assertIsEnabled().performTouchInput { click() }
        c.waitForIdle()
    }
    private fun back() {
        c.runOnUiThread { c.activity.onBackPressedDispatcher.onBackPressed() }
        c.waitForIdle()
    }

    @Test fun setupOpensTheWidgetEditorWithoutPinningOrChangingEarlierChoices() {
        val repo = ui.graph.repository
        val original = repo.settings.value
        ui.tab("Settings")
        tap("settings-page-setup")
        tap("setup-arrange-widget")
        tag("sample-size").assertIsDisplayed()
        tag("setup-checklist").assertDoesNotExist()
        back()
        tag("setup-checklist").assertExists()
        tag("setup-arrange-widget").assertIsDisplayed()
        assertEquals(original, repo.settings.value)
        assertNull(repo.activeNight.value)
    }

    @Test fun reviewingFirstRunNeverUndoesEarlierSkipsAndBackClosesTheReview() {
        val skipped = setOf("health", "widget")
        val repo = ui.graph.repository
        c.runOnUiThread { runBlocking { repo.updateSettings { it.copy(setupDismissedOptional = skipped) } } }
        c.waitForIdle()
        val original = repo.settings.value
        tag("setup-health").assertDoesNotExist()
        fun reopen() {
            ui.tab("Settings")
            tap("settings-page-setup")
            tag("setup-alarm-apps").assertIsDisplayed()
            tag("setup-health").assertExists()
            tag("setup-widget").assertExists()
            assertEquals(skipped, repo.settings.value.setupDismissedOptional)
            tag("settings-review-back").assertIsDisplayed()
            tag("tonight-card").assertDoesNotExist()
        }
        reopen()
        c.onNodeWithContentDescription(ui.s(R.string.uat_setup_dismiss_item, ui.s(R.string.uat_setup_health)))
            .performScrollTo().performTouchInput { click() }
        c.waitForIdle()
        tag("setup-health").assertDoesNotExist()
        tag("setup-widget").assertExists()
        ui.capture("review-setup")
        back()
        tag("setup-widget").assertDoesNotExist()
        assertFalse(ui.model.setupChecklistOpen.value)
        tag("settings-page-setup").assertIsDisplayed()
        reopen()
        ui.tab("Remote")
        ui.tab("Tonight")
        tag("setup-health").assertDoesNotExist()
        assertEquals(original, repo.settings.value)
        assertNull(repo.activeNight.value)
    }

    @Test fun wakeLinksReturnToWakeAndDirectSettingsLinksReturnHome() {
        ui.tab("Settings")
        c.openSettingsPage("night")
        c.onAllNodesWithText(ui.s(io.github.willzy12h.nocturne.R.string.settings_nav_night)).assertCountEquals(1)
        val buttons = listOf("lake-guard-settings", "lake-alert-settings").map { id ->
            tag(id).assertHasClickAction().assertIsDisplayed().getUnclippedBoundsInRoot()
        }
        org.junit.Assert.assertEquals(buttons.first().left, buttons.last().left)
        org.junit.Assert.assertEquals(buttons.first().right, buttons.last().right)
        org.junit.Assert.assertTrue(buttons.first().bottom <= buttons.last().top)
        buttons.forEach { org.junit.Assert.assertTrue((it.bottom - it.top).value >= 48f) }
        ui.capture("wake-reminders")
        tap("lake-guard-settings")
        ui.capture("protection")
        back()
        tag("lake-guard-settings").assertIsDisplayed()
        tap("lake-alert-settings")
        ui.capture("notifications")
        tap("settings-back")
        tag("lake-alert-settings").assertIsDisplayed()
        back()
        tag("settings-page-night").assertIsDisplayed()
        tap("settings-page-wake-protection")
        tag("settings-back").assert(hasText("Settings", substring = true))
        back()
        ui.capture("settings-home-return")
        tag("settings-page-night").assertIsDisplayed()
        assertNull(ui.graph.repository.activeNight.value)
    }

    @Test fun historyReturnsToTheExpandedNightAndSameSelectedStage() {
        val original = ui.graph.repository.profiles.value
        tap("stage-select-3")
        tag("stage-select-3").assertIsSelected()
        tap("last-night")
        val more = tag("lake-history-open")
        more.performScrollTo()
        c.waitForIdle()
        val y = more.getUnclippedBoundsInRoot().top.value
        ui.capture("expanded-history")
        tap("lake-history-open")
        tag("sleep-range").assertExists()
        tag("settings-back").assert(hasText("Tonight", substring = true))
        ui.capture("night-history")
        back()
        ui.renderPendingFrames()
        tag("tonight-content").assertExists()
        tag("stage-select-3").assertIsSelected()
        ui.capture("history-return")
        tag("lake-history-open").assertIsDisplayed()
        assertEquals(y, tag("lake-history-open").getUnclippedBoundsInRoot().top.value, 1f)
        assertEquals(original, ui.graph.repository.profiles.value)
        assertNull(ui.graph.repository.activeNight.value)
    }

    @Test fun historyRetentionBackClosesOneLevel() {
        ui.tab("Settings")
        c.openSettingsPage("sleep")
        tag("sleep-list").performScrollToNode(hasTestTag("sleep-history-row"))
        tap("sleep-history-row")
        tag("sleep-keep").assertExists()
        back()
        tag("sleep-range").assertExists()
        ui.capture("retention-return")
        tag("sleep-history-row").assertIsDisplayed()
        tap("settings-back")
        tag("settings-page-sleep").assertIsDisplayed()
    }

    @Test fun savedEditAndRemoteReturnToTheSamePlanUnlessTheProfileChanges() {
        tap("stage-select-2")
        tap("tonight-detail-toggle")
        tap("lake-edit-saved")
        tag("editor-timing").assertExists()
        tap("editor-back")
        tag("stage-select-2").assertIsSelected()
        ui.tab("Remote")
        ui.tab("Tonight")
        tag("stage-select-2").assertIsSelected()
        val other = ui.graph.repository.profiles.value.first { it.id != ui.graph.repository.tonightsProfile()?.id }
        tap("tonight-change")
        tap("tonight-choose-" + other.id)
        tap("tonight-picker-use")
        ui.waitUntil { ui.graph.repository.tonightsProfile()?.id == other.id }
        tag("stage-breakdown").assertDoesNotExist()
        assertNull(ui.graph.repository.activeNight.value)
    }
}
