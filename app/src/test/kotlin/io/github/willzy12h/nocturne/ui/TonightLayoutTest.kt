package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.lifecycle.Lifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.plan.WakeProtection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The approved compact layout, saved detail state and real owner progress remain usable. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class TonightLayoutTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, widthDp = 411, fontScale = 1f)
    @get:Rule val rules = ui.rules
    private fun tab(id: Int) {
        ui.compose.navTab(ui.s(id))
        ui.compose.waitForIdle()
    }
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private fun saved() = json.encodeToString(Settings.serializer(), ui.graph.repository.settings.value)

    @Test fun quickNapSitsBetweenWakeAndProgrammeAndPresetsBelongToRemote() {
        ui.compose.onNodeWithTag("quick-controls").assertDoesNotExist()
        val nap = ui.compose.onNodeWithTag("quick-nap-start").performScrollTo().assertIsDisplayed()
        val card = ui.compose.onNodeWithTag("tonight-card").getUnclippedBoundsInRoot()
        assertTrue(ui.compose.onNodeWithTag("tonight-hero").getUnclippedBoundsInRoot().bottom < nap.getUnclippedBoundsInRoot().top)
        assertTrue(nap.getUnclippedBoundsInRoot().bottom < card.top)
        tab(R.string.tab_remote)
        ui.compose.onNodeWithTag("remote-saved-presets").performScrollTo().assertIsDisplayed()
        tab(R.string.tab_tonight)
        nap.performScrollTo().assertIsDisplayed()
    }

    @Test fun openingDeviceReportFromTonightLeavesTheBedJetIdle() {
        val initialMode = ui.graph.link.status.value?.mode
        ui.compose.onNodeWithTag("header-readings").assertHasClickAction().assertIsDisplayed().performClick()
        ui.compose.onNodeWithText(ui.s(R.string.remote_device_report)).assertIsDisplayed()
        ui.compose.onNodeWithText(ui.s(R.string.remote_close)).performClick()
        assertEquals(initialMode, ui.graph.link.status.value?.mode)
        assertNull(ui.graph.actions.busy.value.runningLabel)
    }

    @Test fun collapsedHomeFitsAndWakeRemainsReachableWhenDetailsScroll() {
        val content = ui.compose.onNodeWithTag("tonight-content")
        val wake = ui.compose.onNodeWithTag("tonight-fixed-wake")
        val collapsed = wake.getUnclippedBoundsInRoot()
        content.performTouchInput { swipeUp() }
        assertEquals("The collapsed reference home should fit without scrolling", collapsed, wake.getUnclippedBoundsInRoot())
        ui.compose.openTonightDetail()
        val scrolledWake = ui.compose.onNodeWithTag("tonight-fixed-wake").performScrollTo()
        val before = scrolledWake.getUnclippedBoundsInRoot()
        content.performTouchInput { swipeUp() }
        assertNotEquals("The expanded card belongs to the scroll content", before, scrolledWake.getUnclippedBoundsInRoot())
        ui.checkControl(scrolledWake, "Wake picker").performClick()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertTrue(dialog is android.app.TimePickerDialog && dialog.isShowing)
        ui.compose.runOnUiThread { dialog.dismiss() }
    }

    @Test fun usualWakeIsLabelledAndRequiresConfirmationBeforeStart() {
        val policy = WakeProtection.fromUsualWake(7 * 60 + 15)
        ui.compose.runOnIdle { runBlocking { ui.graph.repository.updateSettings { it.copy(wakeProtection = policy) } } }
        val start = ui.compose.onNodeWithText(ui.s(R.string.tonight_choose_wake_and_start))
        start.assertIsDisplayed()
        ui.compose.onNodeWithTag("tonight-wake-source").assertTextContains(ui.s(R.string.wake_usual)).performClick()
        val time = Format.dayClock(ui.model.startPreview(requireNotNull(ui.model.tonightsProfile())).wake.time)
        ui.compose.onNodeWithText(ui.s(R.string.wake_no_alarm_confirm_usual, time)).assertExists()
        ui.compose.onNodeWithText(ui.s(R.string.remote_close)).performClick()
        start.performClick()
        ui.compose.onNode(hasText(ui.s(R.string.guard_confirm_time, time)) and hasAnyAncestor(isDialog())).assertExists()
        assertNull(ui.graph.repository.activeNight.value)
        assertNull(ui.graph.repository.settings.value.tonightOverride)
    }

    @Test fun detailExpansionSurvivesActivityRecreationAndCanCollapseAgain() {
        val toggle = ui.compose.onNodeWithTag("tonight-detail-toggle")
        fun assertToggle(state: Int, action: Int) {
            val config = toggle.fetchSemanticsNode().config
            assertEquals(ui.s(state), config[SemanticsProperties.StateDescription])
            assertEquals(ui.s(action), config[SemanticsActions.OnClick].label)
        }
        assertToggle(R.string.weekly_collapsed, R.string.parity_show_detail)
        ui.compose.onNodeWithTag("night-timeline").assertDoesNotExist()
        ui.compose.openTonightDetail()
        ui.compose.onNodeWithTag("night-timeline").performScrollTo().assertIsDisplayed()
        ui.compose.activityRule.scenario.recreate()
        assertToggle(R.string.weekly_expanded, R.string.parity_settings_hide_details)
        ui.compose.onNodeWithTag("night-timeline").performScrollTo().assertIsDisplayed()
        ui.compose.openTonightDetail()
        ui.compose.onNodeWithTag("night-timeline").assertDoesNotExist()
        assertToggle(R.string.weekly_collapsed, R.string.parity_show_detail)
        ui.compose.onNodeWithTag("quick-nap-start").performScrollTo().assertIsDisplayed()
    }

    @Test fun draggingCompactContentDoesNotRewriteLegacySectionOrder() {
        val before = ui.graph.repository.settings.value.tonightSectionOrder
        ui.compose.onNodeWithText("Reorder sections").assertDoesNotExist()
        ui.compose.onNodeWithTag("tonight-content").performTouchInput { swipeUp(); swipeDown() }
        assertEquals(before, ui.graph.repository.settings.value.tonightSectionOrder)
        tab(R.string.tab_settings); tab(R.string.tab_tonight)
        assertTrue(ui.compose.onNodeWithTag("quick-nap-start").getUnclippedBoundsInRoot().bottom <
            ui.compose.onNodeWithTag("tonight-card").getUnclippedBoundsInRoot().top)
    }

    @Test fun malformedLegacyOrderCannotDuplicateOrHideCurrentControls() {
        val malformed = json.decodeFromString(Settings.serializer(), saved().dropLast(1) +
            ",\"tonightSectionOrder\":[\"connection\",\"connection\",\"unknown\"]}")
        runBlocking { ui.graph.repository.updateSettings { malformed } }
        tab(R.string.tab_settings); tab(R.string.tab_tonight)
        ui.compose.onAllNodesWithTag("header-readings").assertCountEquals(1)
        ui.compose.onAllNodesWithTag("tonight-card").assertCountEquals(1)
        ui.compose.onAllNodesWithTag("tonight-fixed-wake").assertCountEquals(1)
        ui.compose.onAllNodesWithTag("quick-nap-start").assertCountEquals(1)
        assertTrue(ui.compose.onNodeWithTag("quick-nap-start").getUnclippedBoundsInRoot().bottom <
            ui.compose.onNodeWithTag("tonight-card").getUnclippedBoundsInRoot().top)
    }

    @Test fun queuedWorkDoesNotMoveTheQuickControls() {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val holder = ui.graph.scope.launch { ui.graph.actions.exclusive { entered.complete(Unit); release.await() } }
        ui.waitUntil { entered.isCompleted }
        val quick = ui.compose.onNodeWithTag("quick-nap-start")
        quick.performScrollTo()
        val before = quick.getUnclippedBoundsInRoot()
        try {
            ui.compose.runOnUiThread { ui.model.run(io.github.willzy12h.nocturne.night.NightActions.Command.WARM) }
            ui.waitUntil { ui.graph.actions.busy.value.queuedCount > 0 }
            assertEquals(before, quick.getUnclippedBoundsInRoot())
        } finally { release.complete(Unit); holder.cancel() }
    }

    @Test fun reducedMotionDoesNotInventACompletionPercentageForBusyWork() {
        android.provider.Settings.Global.putFloat(ui.compose.activity.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val gate = CompletableDeferred<Unit>()
        ui.compose.runOnUiThread { ui.graph.scope.launch { ui.graph.actions.remote("Lights test") { gate.await() } } }
        try {
            ui.waitUntil { ui.graph.actions.busy.value.runningLabel == "Lights test" }
            ui.compose.onNode(hasProgressBarRangeInfo(androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate)).assertExists()
            ui.compose.onNodeWithText(ui.s(R.string.busy_running, "Lights test")).assertIsDisplayed()
        } finally { gate.complete(Unit) }
        ui.waitUntil { ui.graph.actions.busy.value.runningLabel == null }
    }

    @Test fun aStepLongPressUsesTheLatestProfileWhenItsProgrammeIsUnchanged() {
        val selected = requireNotNull(ui.model.tonightsProfile())
        val renamed = selected.copy(name = "Renamed current profile")
        ui.compose.runOnUiThread { runBlocking { ui.graph.repository.saveProfile(renamed) } }
        ui.compose.openTonightDetail()
        ui.compose.onNodeWithTag("tonight-profile-name").assertTextContains(renamed.name, substring = true)
        ui.compose.onNodeWithTag("night-timeline").performScrollTo().performTouchInput {
            longClick(Offset(width / 2f, 24f))
        }
        ui.compose.onNode(hasText(ui.s(R.string.editor_name)) and hasSetTextAction()).assertTextContains(renamed.name)
    }

    @Test fun pausedTonightDoesNotRunItsThirtySecondRefreshLoop() {
        ui.compose.waitForIdle()
        val model = ui.model
        assertNull(model.nextAlarm.value)
        val activity = ui.compose.activity
        val manager = activity.getSystemService(android.app.AlarmManager::class.java)
        val pending = android.app.PendingIntent.getBroadcast(activity, 771, android.content.Intent("ux.alarm.refresh"), android.app.PendingIntent.FLAG_IMMUTABLE)
        org.robolectric.Shadows.shadowOf(pending).setCreatorPackage("com.sec.android.app.clockpackage")
        ui.compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        manager.setAlarmClock(android.app.AlarmManager.AlarmClockInfo(ui.graph.now().plusHours(2).toInstant().toEpochMilli(), pending), pending)
        try {
            ui.compose.mainClock.advanceTimeBy(60_001)
            assertNull("A paused Tonight must not poll AlarmManager", model.nextAlarm.value)
        } finally { ui.compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED) }
        ui.waitUntil { model.nextAlarm.value != null }
    }
}
