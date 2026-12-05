package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.lifecycle.Lifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.store.Settings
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
    private val ui = U06Fixture(U06Look.MIDNIGHT, widthDp = 411, fontScale = 1f)
    @get:Rule val rules = ui.rules
    private fun tab(id: Int) {
        ui.compose.onNode(hasText(ui.s(id)) and hasClickAction()).performClick()
        ui.compose.waitForIdle()
    }
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private fun saved() = json.encodeToString(Settings.serializer(), ui.graph.repository.settings.value)

    @Test fun quickControlsFollowThePlanAndRemainAvailableAfterNavigation() {
        val warm = ui.compose.onNodeWithTag("quick-mode-HEAT")
        warm.performScrollTo().assertIsDisplayed()
        val card = ui.compose.onNodeWithTag("tonight-card").getUnclippedBoundsInRoot()
        assertTrue(card.bottom < warm.getUnclippedBoundsInRoot().top)
        tab(R.string.tab_settings); tab(R.string.tab_tonight)
        warm.performScrollTo().assertIsDisplayed().performClick()
        ui.waitUntil { ui.graph.link.status.value?.mode == io.github.willzy12h.nocturne.core.protocol.Mode.HEAT }
    }

    @Test fun holdingHeatOpensItsEditorAndLeavesTheBedJetIdle() {
        val heat = ui.compose.onNodeWithTag("quick-mode-HEAT")
        val initialMode = ui.graph.link.status.value?.mode
        heat.performScrollTo().performTouchInput { longClick() }
        ui.compose.onNodeWithTag("quick-hours").assertExists()
        ui.compose.onNodeWithText(ui.s(R.string.uat_quick_cancel)).performClick()
        ui.compose.waitForIdle()
        assertEquals(initialMode, ui.graph.link.status.value?.mode)
        assertNull(ui.graph.actions.busy.value.runningLabel)
        assertEquals(0, ui.graph.actions.busy.value.queuedCount)
    }

    @Test fun wakeScrollsWithItsCardAndRemainsReachableOnTheRight() {
        val wake = ui.compose.onNodeWithTag("tonight-fixed-wake").performScrollTo()
        val before = wake.getUnclippedBoundsInRoot()
        assertTrue("Wake occupies the right side", (before.left.value + before.right.value) / 2 > 205f)
        ui.compose.onNodeWithTag("tonight-content").performTouchInput { swipeUp() }
        assertNotEquals("The compact card belongs to the scroll content", before, wake.getUnclippedBoundsInRoot())
        ui.checkControl(wake, "Wake picker").performClick()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertTrue(dialog is android.app.TimePickerDialog && dialog.isShowing)
        ui.compose.runOnUiThread { dialog.dismiss() }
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
        ui.compose.onNodeWithTag("quick-mode-HEAT").performScrollTo().assertIsDisplayed()
    }

    @Test fun draggingCompactContentDoesNotRewriteLegacySectionOrder() {
        val before = ui.graph.repository.settings.value.tonightSectionOrder
        ui.compose.onNodeWithText("Reorder sections").assertDoesNotExist()
        ui.compose.onNodeWithTag("tonight-content").performTouchInput { swipeUp(); swipeDown() }
        assertEquals(before, ui.graph.repository.settings.value.tonightSectionOrder)
        tab(R.string.tab_settings); tab(R.string.tab_tonight)
        assertTrue(ui.compose.onNodeWithTag("tonight-card").getUnclippedBoundsInRoot().bottom <
            ui.compose.onNodeWithTag("quick-controls").getUnclippedBoundsInRoot().top)
    }

    @Test fun malformedLegacyOrderCannotDuplicateOrHideCurrentControls() {
        val malformed = json.decodeFromString(Settings.serializer(), saved().dropLast(1) +
            ",\"tonightSectionOrder\":[\"connection\",\"connection\",\"unknown\"]}")
        runBlocking { ui.graph.repository.updateSettings { malformed } }
        tab(R.string.tab_settings); tab(R.string.tab_tonight)
        ui.compose.onAllNodesWithTag("status-header").assertCountEquals(1)
        ui.compose.onAllNodesWithTag("tonight-card").assertCountEquals(1)
        ui.compose.onAllNodesWithTag("tonight-fixed-wake").assertCountEquals(1)
        ui.compose.onAllNodesWithTag("quick-controls").assertCountEquals(1)
        assertTrue(ui.compose.onNodeWithTag("tonight-card").getUnclippedBoundsInRoot().bottom <
            ui.compose.onNodeWithTag("quick-controls").getUnclippedBoundsInRoot().top)
    }

    @Test fun queuedWorkDoesNotMoveTheQuickControls() {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val holder = ui.graph.scope.launch { ui.graph.actions.exclusive { entered.complete(Unit); release.await() } }
        ui.waitUntil { entered.isCompleted }
        val quick = ui.compose.onNodeWithTag("quick-controls")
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
        ui.compose.onNodeWithTag("tonight-profile-scope").assertTextContains(renamed.name, substring = true)
        ui.compose.openTonightDetail()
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
