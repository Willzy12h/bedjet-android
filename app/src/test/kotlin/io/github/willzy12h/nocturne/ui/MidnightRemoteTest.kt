package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.link.LinkState
import io.github.willzy12h.nocturne.night.NightActions.Command
import io.github.willzy12h.nocturne.night.OutcomeKind
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class MidnightRemoteTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, widthDp = 411, fontScale = 1f) { fixture, description ->
        runBlocking {
            fixture.graph.actions.confirmMs = 40
            fixture.graph.repository.updateSettings { it.copy(boostMinutes = 15) }
            val command = if (description.methodName.startsWith("anAdjustment")) Command.START_NIGHT else Command.WARM
            assertEquals(OutcomeKind.CONFIRMED, fixture.graph.actions.execute(fixture.graph.actions.capture(command)).kind)
        }
    }
    @get:Rule val rules = ui.rules

    @Test fun fineControlsMoveByOneReportedIncrementAndRetainTheHeader() {
        ui.compose.openRemote()
        ui.waitUntil { ui.model.hasLiveStatus.value && ui.model.status.value != null }
        val initial = ui.model.status.value!!
        val strip = ui.compose.onNodeWithTag("header-readings")
        val headerTop = strip.fetchSemanticsNode().boundsInRoot.top
        ui.compose.onNodeWithContentDescription(ui.s(R.string.slider_temp)).performScrollTo().assertIsEnabled()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) {
                it(initial.targetTemperature - 1f)
            }
        ui.waitUntil { !ui.model.busy.value && ui.model.status.value?.targetTemperature == initial.targetTemperature - 1 }
        ui.compose.onNodeWithContentDescription(ui.s(R.string.slider_fan)).performScrollTo().assertIsEnabled()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) {
                it(initial.fanPercent + 5f)
            }
        ui.waitUntil { !ui.model.busy.value && ui.model.status.value?.fanStep == initial.fanStep + 1 }
        strip.assertIsDisplayed()
        assertEquals(headerTop, strip.fetchSemanticsNode().boundsInRoot.top, 1f)
    }

    @Test fun reviewingBoostShowsItsTwoStagesWithoutStartingIt() {
        ui.compose.openRemote()
        ui.waitUntil { ui.model.hasLiveStatus.value && ui.model.status.value != null }
        val before = ui.model.status.value!!.mode
        ui.compose.onNodeWithTag("remote-boost-details").performScrollTo().performClick()
        ui.compose.onNodeWithText("First · Turbo", substring = true).assertExists()
        ui.compose.onNodeWithText("Then · Heat", substring = true).assertExists()
        ui.compose.onNodeWithText(ui.s(R.string.remote_boost_start)).assertIsEnabled()
        ui.compose.onNodeWithText(ui.s(R.string.remote_close)).performClick()
        assertEquals(before, ui.model.status.value?.mode)
    }

    @Test fun anAdjustmentFromThePreviousScreenCannotTakeOverANewNight() {
        val night = requireNotNull(ui.graph.repository.activeNight.value)
        val report = requireNotNull(ui.graph.link.status.value)
        val outcomes = CopyOnWriteArrayList<OutcomeKind>()
        ui.graph.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            ui.graph.actions.outcomes.collect { outcomes += it.kind }
        }
        ui.compose.runOnIdle {
            // The previous composition was manual. The command owner now has a different night.
            ui.model.adjustRemoteControl("Fan set", report.mode, DeviceId.DEMO, expectedNight = null,
                fanStep = (report.fanStep + 1) % 20) {}
        }
        ui.waitUntil { outcomes.isNotEmpty() }
        assertEquals(listOf(OutcomeKind.STALE), outcomes.toList())
        assertEquals(night, ui.graph.repository.activeNight.value)
        assertEquals(report.fanStep, ui.graph.link.status.value?.fanStep)
    }

    @Test fun readyWithAnExpiredSensorPacketDoesNotEnableReportedControls() {
        assertFalse(remoteReportIsCurrent(LinkState.READY, live = true, demo = false, recent = false))
        assertFalse(remoteReportIsCurrent(LinkState.READY, live = false, demo = true, recent = false))
        assertFalse(remoteReportIsCurrent(LinkState.CONNECTING, live = true, demo = false, recent = true))
        assertTrue(remoteReportIsCurrent(LinkState.READY, live = true, demo = false, recent = true))
        assertTrue(remoteReportIsCurrent(LinkState.READY, live = true, demo = true, recent = false))
        assertFalse(remoteReportIsCurrent(LinkState.READY, live = true, demo = false, recent = true, released = true))
        assertFalse(remoteReportIsCurrent(LinkState.READY, live = true, demo = false, recent = true, bluetoothOff = true))
        assertTrue(remoteReportIsCurrent(LinkState.READY, live = true, demo = true, recent = false,
            released = true, bluetoothOff = true))
    }
}
