package io.github.willzy12h.nocturne.ui

import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.AppliedProgram
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.night.ResumeOffer
import io.github.willzy12h.nocturne.core.plan.PlanCompiler
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private enum class PrimaryScenario { IDLE, CONFIRMED, UNKNOWN_MANUAL, RESUME_PREVIOUS, SETUP, BACKUPS }

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
private annotation class PrimarySeed(val value: PrimaryScenario)

/** Actual screens, simultaneous narrow width and large text, including visible feedback. No device claims. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrimaryActionsLayoutTest(look: FixtureLook) {
    private val ui = LargeTextActivityFixture(look) { fixture, description ->
        val scenario = requireNotNull(description.getAnnotation(PrimarySeed::class.java)) {
            "Every primary layout test must declare its launch scenario"
        }.value
        val graph = fixture.graph
        when (scenario) {
            PrimaryScenario.IDLE -> Unit // The shared fixture launches an idle demo.
            PrimaryScenario.SETUP -> runBlocking {
                graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = null) }
            }
            PrimaryScenario.BACKUPS -> runBlocking {
                graph.repository.snapshotNow(fixture.s(R.string.snapshot_label_manual))
            }
            PrimaryScenario.CONFIRMED, PrimaryScenario.UNKNOWN_MANUAL, PrimaryScenario.RESUME_PREVIOUS -> {
                val profile = graph.repository.profiles.value.first()
                val now = graph.now()
                val wake = now.plusHours(8)
                val plan = requireNotNull(PlanCompiler.compile(profile, now, wake))
                val night = ActiveNight(
                    "u06-night", profile.id, now.toString(), wake.toString(), false, 2,
                    wake.minusMinutes(30).toString(), wake.plusMinutes(30).toString(),
                    deviceId = "demo", profile = profile, applied = AppliedProgram.from(plan), confidence = Confidence.CONFIRMED,
                )
                runBlocking {
                    if (scenario == PrimaryScenario.CONFIRMED) graph.repository.setActiveNight(night)
                    else {
                        if (scenario == PrimaryScenario.UNKNOWN_MANUAL) {
                            graph.repository.setActiveNight(night.copy(confidence = Confidence.UNKNOWN, trackingManual = true))
                        }
                        graph.repository.updateRuntime { it.copy(resumeOffer = ResumeOffer(night, night.applied.steps,
                            now.toString(), now.plusMinutes(15).toString(), it.generation)) }
                    }
                }
            }
        }
    }
    @get:Rule val rules = ui.rules

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = FixtureLook.entries.map { arrayOf(it) }
    }

    @PrimarySeed(PrimaryScenario.IDLE)
    @Test fun idleStartHasItsWholeLabelAndTouchTargetAboveFeedback() {
        withAndWithoutFeedback {
            ui.control(ui.s(R.string.tonight_start_now))
            ui.checkControl(ui.compose.onNodeWithTag("quick-nap-start"), "Quick nap").assertHasClickAction()
            ui.checkControl(ui.compose.onNodeWithTag("quick-nap-options"), "Nap options").assertHasClickAction()
            ui.checkControl(ui.compose.onNodeWithTag("tonight-detail-toggle"), "Stage breakdown").assertHasClickAction()
        }
    }

    @PrimarySeed(PrimaryScenario.CONFIRMED)
    @Test fun runningConfirmedEndAndTrackingActionsStayReachable() {
        ui.waitUntil { ui.graph.actions.status.value.confidence == Confidence.CONFIRMED }
        assertEquals(Confidence.CONFIRMED, ui.graph.repository.activeNight.value?.confidence)
        withAndWithoutFeedback {
            ui.control(ui.s(R.string.parity_end_night))
            ui.control(ui.s(R.string.runtime_command_stop_tracking))
            ui.checkControl(ui.compose.onNodeWithTag("tonight-detail-toggle"), "Stage breakdown").assertHasClickAction()
        }
    }

    @PrimarySeed(PrimaryScenario.UNKNOWN_MANUAL)
    @Test fun runningUnknownManualKeepStopAndResumeStayReachable() {
        ui.waitUntil { ui.graph.actions.status.value.confidence == Confidence.UNKNOWN }
        assertTrue(ui.graph.repository.activeNight.value!!.trackingManual)
        withAndWithoutFeedback {
            ui.control(ui.s(R.string.recovery_track_current_run))
            ui.control(ui.s(R.string.runtime_command_stop_tracking))
            ui.control(ui.s(R.string.recovery_resume_programme))
            ui.checkControl(ui.compose.onNodeWithTag("tonight-detail-toggle"), "Stage breakdown").assertHasClickAction()
        }
    }

    @PrimarySeed(PrimaryScenario.RESUME_PREVIOUS)
    @Test fun idleResumePreviousStaysReachable() {
        assertNull(ui.graph.repository.activeNight.value)
        assertNotNull(ui.graph.repository.runtime.value.resumeOffer)
        withAndWithoutFeedback {
            ui.control(ui.s(R.string.recovery_resume_previous))
            ui.control(ui.s(R.string.tonight_start_now))
        }
    }

    @PrimarySeed(PrimaryScenario.CONFIRMED)
    @Test fun runningConfirmedStopTrackingDialogKeepsBothChoicesReachable() {
        ui.waitUntil { ui.graph.actions.status.value.confidence == Confidence.CONFIRMED }
        ui.snackbar()
        ui.control(ui.s(R.string.runtime_command_stop_tracking)).performClick()
        val dialog = hasAnyAncestor(isDialog())
        ui.checkControl(ui.compose.onNode(hasText(ui.s(R.string.runtime_command_stop_tracking)) and hasClickAction() and dialog),
            ui.s(R.string.runtime_command_stop_tracking), scroll = false)
        ui.checkControl(ui.compose.onNode(hasText(ui.s(R.string.feature_cancel)) and hasClickAction() and dialog),
            ui.s(R.string.feature_cancel), scroll = false).performClick()
        assertNotNull("Cancel must only dismiss the dialog", ui.graph.repository.activeNight.value)
    }

    @PrimarySeed(PrimaryScenario.IDLE)
    @Test fun remoteModeAndTimerControlsAreReachableAboveFeedback() {
        val graph = ui.graph
        val warmPreset = io.github.willzy12h.nocturne.core.store.QuickDefaults.resolve(graph.repository.settings.value, Mode.HEAT)
        val warmFeedback = ui.compose.activity.resources.getQuantityString(
            R.plurals.runtime_captured_action_duration, warmPreset.minutes, ui.s(R.string.mode_heat), warmPreset.minutes)
        ui.quick(warmPreset).performClick()
        ui.waitUntil { graph.link.status.value?.mode == Mode.HEAT && graph.actions.busy.value.runningLabel == null }
        ui.waitUntil { ui.compose.onAllNodesWithText(warmFeedback).fetchSemanticsNodes().isNotEmpty() }
        // Dismiss the command's real feedback so the first pass has no snackbar and the controlled one can follow.
        ui.compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss))
            .performSemanticsAction(SemanticsActions.Dismiss) { assertTrue(it()) }
        ui.waitUntil { ui.compose.onAllNodesWithText(warmFeedback).fetchSemanticsNodes().isEmpty() }
        ui.tab(ui.s(R.string.tab_remote))
        ui.waitUntil { ui.compose.onAllNodesWithText(ui.s(R.string.remote_run_duration)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("The unit limits 40°C Heat at 30% fan to two hours", 120, graph.link.status.value?.maxRuntimeMinutes)
        fun timerOption(text: String) = ui.checkControl(ui.compose.onNode(
            hasClickAction() and hasText(text) and hasAnyAncestor(isDialog())), text).assertHasClickAction()
        withAndWithoutFeedback {
            listOf(R.string.mode_cool, R.string.mode_heat, R.string.mode_long_heat,
                R.string.mode_turbo, R.string.mode_dry, R.string.mode_off).forEach { ui.control(ui.s(it)) }
            ui.checkControl(ui.compose.onNodeWithTag("remote-boost-details"), "Boost details").assertHasClickAction()
            ui.compose.onNodeWithTag("remote-timer").performScrollTo().assertIsEnabled().performClick()
            timerOption(ui.s(R.string.minutes_short, 30))
            listOf(15, 45).forEach {
                ui.compose.onAllNodes(hasText(ui.s(R.string.minutes_short, it)) and hasClickAction()).assertCountEquals(0)
            }
            listOf(1, 2).forEach { timerOption(ui.s(R.string.duration_hours, it)) }
            listOf(4, 8).forEach {
                ui.compose.onAllNodes(hasText(ui.s(R.string.duration_hours, it)) and hasClickAction()).assertCountEquals(0)
            }
            ui.compose.onNodeWithTag("timer-cancel").performScrollTo().performClick()
        }
        ui.compose.onNodeWithTag("remote-timer").performScrollTo().assertIsEnabled().performClick()
        timerOption(ui.s(R.string.minutes_short, 30)).performClick()
        ui.compose.onNodeWithTag("timer-confirm").performScrollTo().assertIsEnabled().performClick()
        ui.waitUntil {
            val report = graph.link.latestSourcedStatus()?.status
            !ui.model.busy.value && report?.mode == Mode.HEAT && report.remainingSeconds in 30 * 60 - 5..30 * 60
        }
        ui.control(ui.s(R.string.mode_off)).performClick()
        ui.waitUntil { !ui.model.busy.value && graph.link.latestSourcedStatus()?.status?.mode == Mode.STANDBY }
    }

    @PrimarySeed(PrimaryScenario.IDLE)
    @Test fun longOwnerAndQueueDescriptionStaysWholeAtTwoHundredPercent() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val label = ui.s(R.string.runtime_override_label)
        val quick = ui.compose.onNodeWithTag("quick-nap-options").performScrollTo()
        val before = quick.getUnclippedBoundsInRoot()
        ui.compose.runOnUiThread {
            ui.graph.scope.launch { ui.graph.actions.remote(label) { gate.await() } }
            ui.graph.scope.launch { ui.graph.actions.remote("Second") { } }
            ui.graph.scope.launch { ui.graph.actions.remote("Third") { } }
        }
        try {
            ui.waitUntil { ui.graph.actions.busy.value.runningLabel == label && ui.graph.actions.busy.value.queuedCount == 2 }
            assertEquals("Owner progress must not move the nap editor control at 200%", before, quick.getUnclippedBoundsInRoot())
            val full = ui.s(R.string.busy_running, label) + " · " +
                ui.compose.activity.resources.getQuantityString(R.plurals.busy_queued, 2, 2)
            // Actual owner label and queued count, complete text semantics and no visually ellipsised line.
            ui.checkLayout(ui.compose.onNodeWithText(full), "Long owner and queue description", scroll = false)
        } finally { gate.complete(Unit) }
        ui.waitUntil { ui.graph.actions.busy.value.runningLabel == null }
    }

    @PrimarySeed(PrimaryScenario.SETUP)
    @Test fun tonightFirstRunOffersConnectionAndDemoWithoutSelectingEither() {
        ui.tab(ui.s(R.string.tab_tonight))
        ui.control(ui.s(R.string.first_run_connect))
        ui.control(ui.s(R.string.first_run_demo))
        assertNull(ui.graph.repository.settings.value.targetDevice)
        assertFalse(ui.graph.repository.settings.value.demoMode)
    }
    @PrimarySeed(PrimaryScenario.SETUP)
    @Test fun remoteSetupOffersNoDemo() = checkNoDemoChoice(R.string.tab_remote)
    @PrimarySeed(PrimaryScenario.SETUP)
    @Test fun settingsSetupOffersNoDemo() = checkNoDemoChoice(R.string.tab_settings)

    private fun checkNoDemoChoice(@StringRes tab: Int) {
        ui.tab(ui.s(tab))
        if (tab == R.string.tab_settings) ui.compose.openSettingsPage("bedjet")
        ui.compose.onAllNodesWithText("demo", substring = true, ignoreCase = true).assertCountEquals(0)
        assertNull(ui.graph.repository.settings.value.targetDevice)
    }

    @PrimarySeed(PrimaryScenario.BACKUPS)
    @Test fun settingsSlotAndBackupActionsHaveCompleteLabelsAndTargets() {
        ui.tab(ui.s(R.string.tab_settings))
        ui.compose.openSettingsPage("bedjet")
        withAndWithoutFeedback {
            (1..3).forEach { ui.control(ui.s(R.string.settings_slot, it)) }
            ui.compose.onNodeWithTag("settings-back").performScrollTo().performClick()
            ui.compose.openSettingsPage("backups")
            ui.control(ui.s(R.string.settings_snapshot_now))
            ui.control(ui.s(R.string.settings_export_file))
            ui.control(ui.s(R.string.settings_restore_from_file))
            val restores = ui.compose.onAllNodes(hasText(ui.s(R.string.settings_restore)) and hasClickAction())
            assertTrue("The manual snapshot must expose Restore", restores.fetchSemanticsNodes().isNotEmpty())
            restores.fetchSemanticsNodes().indices.forEach { ui.checkControl(restores[it], "${ui.s(R.string.settings_restore)} [$it]") }
            ui.control(ui.s(R.string.settings_delete))
            ui.compose.onNodeWithTag("settings-back").performScrollTo().performClick()
            ui.compose.openSettingsPage("about")
            ui.control(ui.s(R.string.settings_diagnostics_export))
            ui.compose.onNodeWithTag("settings-back").performScrollTo().performClick()
            ui.compose.openSettingsPage("bedjet")
        }
    }

    private fun withAndWithoutFeedback(check: () -> Unit) {
        check()
        ui.snackbar()
        check()
    }
}
