package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.night.CommandOutcome
import io.github.willzy12h.nocturne.night.OutcomeKind
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.plan.WakeProtection
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Clock
import java.time.Duration
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class QuietLakeRoundTripTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 411, 1f) { f, _ ->
        val graph = f.graph
        val now = graph.now()
        runBlocking {
            graph.repository.updateSettings {
                it.copy(wakeProtection = WakeProtection.fromUsualWake(420)).setWakeOverride(now.plusHours(8), now)
            }
        }
    }
    @get:Rule val rules = ui.rules

    @Test fun editingOnePlannedTargetDoesNotSaveTheProfileOrStartAnything() {
        val before = ui.graph.repository.profiles.value
        ui.compose.onNodeWithTag("tonight-detail-toggle").performScrollTo().performClick()
        val slider = ui.compose.onNodeWithTag("stage-temp-1").performScrollTo()
        val info = slider.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo]
        val next = if (info.current == info.range.endInclusive) info.current - 1 else info.current + 1
        slider.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(next) }
        ui.waitUntil { ui.model.settings.value.tonightStageFans?.temperatures?.get(0) == next.toInt() }
        assertEquals(before, ui.graph.repository.profiles.value)
        assertNull(ui.graph.repository.activeNight.value)
        ui.compose.onNodeWithTag("lake-edit-saved").performScrollTo().performClick()
        ui.compose.onNodeWithTag("editor-timing").assertExists()
    }

    @Test fun eightTapsAreLocalAndDismissible() {
        repeat(7) { ui.compose.onNodeWithTag("lake-brand").performClick() }
        ui.compose.onNodeWithTag("lake-moment").assertDoesNotExist()
        ui.compose.onNodeWithTag("lake-brand").performClick()
        ui.compose.onNodeWithTag("lake-moment").assertExists()
        ui.compose.onNodeWithText(ui.s(R.string.lake_close)).performClick()
        ui.compose.onNodeWithTag("lake-moment").assertDoesNotExist()
        assertNull(ui.graph.repository.activeNight.value)
    }

    @Test fun appearancePreviewsTilesWithoutStartingAnything() {
        ui.tab("Settings")
        ui.compose.openSettingsPage("appearance")
        fun tap(tag: String) = ui.compose.onNodeWithTag(tag).performScrollTo().performClick()
        tap("lake-widgets")
        for (n in 1..4) {
            tap("widget-columns-$n")
            tap("widget-rows-${5 - n}")
            ui.compose.onNodeWithTag("sample-size").assertTextEquals("$n × ${5 - n}")
        }
        tap("widget-wallpaper")
        assertNull(ui.graph.repository.activeNight.value)
    }

    @Test fun napEditingDoesNotStartANapOrReplaceTheSavedPlan() {
        val before = ui.graph.repository.settings.value.napPreset
        ui.compose.onNodeWithTag("quick-nap-options").performScrollTo().performClick()
        ui.compose.onNodeWithTag("nap-edit-stages").performScrollTo().performClick()
        ui.compose.onNodeWithTag("nap-preview").performScrollTo().assertIsDisplayed()
        ui.compose.onNodeWithText(ui.s(R.string.feature_cancel)).performClick()
        assertEquals(before, ui.graph.repository.settings.value.napPreset)
        assertNull(ui.graph.repository.activeNight.value)
    }

    @Test fun runningTemperatureChangeRequiresAReportedRevisionAndKeepsTheWakeAndProfile() {
        val repo = ui.graph.repository
        val saved = repo.profiles.value
        ui.compose.onNodeWithTag("tonight-start").performScrollTo().performTouchInput { click() }
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val before = requireNotNull(repo.activeNight.value)
        ui.compose.onNodeWithTag("tonight-detail-toggle").performScrollTo().performClick()
        val slider = ui.compose.onNodeWithTag("stage-temp-1").performScrollTo().assertIsEnabled()
        val range = slider.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo]
        val next = if (range.current == range.range.endInclusive) range.current - 1 else range.current + 1
        slider.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(next) }
        ui.waitUntil { repo.activeNight.value?.revision == before.revision + 1 &&
            repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val after = requireNotNull(repo.activeNight.value)
        assertEquals(before.recordId, after.recordId)
        assertEquals(before.wakeAt, after.wakeAt)
        assertEquals(next.toInt(), after.applied.programSteps.first().temperature)
        assertEquals(next.toInt(), ui.graph.link.latestSourcedStatus()?.status?.targetTemperature)
        assertEquals(saved, repo.profiles.value)
        assertTrue(after.wakeLocked)
    }

    @Test fun guardedStartEndResumeKeepsTheCapturedWake() {
        val graph = ui.graph
        val repo = graph.repository
        val expectedWake = graph.now().plusHours(8).toInstant()
        val original = repo.profiles.value
        fun tap(tag: String) {
            ui.compose.onNodeWithTag(tag).performScrollTo().assertIsEnabled().performTouchInput { click() }
        }
        fun confirmed() {
            ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
            val active = requireNotNull(repo.activeNight.value)
            assertTrue(active.wakeLocked)
            assertFalse(active.isNap)
            assertEquals(expectedWake, ZonedDateTime.parse(active.wakeAt).toInstant())
            assertNotNull(graph.link.status.value?.extra?.programStep)
        }
        tap("tonight-start")
        confirmed()
        // The card itself confirms Start. No duplicate bubble may hide the lower programme.
        val started = hasText("started. Waking you", substring = true)
        fun assertRunning() {
            ui.waitUntil { ui.compose.onAllNodes(hasTestTag("tonight-hero-status") and
                hasText(ui.s(R.string.lake_running))).fetchSemanticsNodes().isNotEmpty() }
            ui.compose.onNodeWithTag("tonight-hero-status").assertIsDisplayed()
            ui.compose.onNodeWithTag("tonight-hero-step").assertTextContains("Step ", substring = true)
            ui.compose.onNode(started).assertDoesNotExist()
        }
        assertRunning()
        ui.capture("night-started")
        graph.clock = Clock.offset(graph.clock, Duration.ofSeconds(95))
        tap("tonight-end-night")
        val dialog = hasAnyAncestor(isDialog())
        ui.compose.onNode(hasText(ui.s(R.string.guard_confirm)) and hasClickAction() and dialog).performClick()
        ui.waitUntil { repo.activeNight.value == null && repo.runtime.value.resumeOffer != null && !ui.model.busy.value }
        assertEquals(Mode.STANDBY, graph.link.status.value?.mode)
        ui.compose.runOnIdle { runBlocking { repo.updateSettings { it.clearWakeOverride() } } }
        ui.renderPendingFrames()
        ui.compose.onNodeWithTag("tonight-hero-wake").assertTextEquals(Format.clock(expectedWake.atZone(graph.now().zone)))
        ui.compose.mainClock.advanceTimeBy(500)
        ui.compose.onNode(started).assertDoesNotExist()
        ui.compose.onNodeWithText(ui.s(R.string.lake_stopped)).assertIsDisplayed()
        ui.compose.onNodeWithText(ui.s(R.string.tonight_running_off_confirmed)).assertIsDisplayed()
        ui.compose.onNodeWithText(ui.s(R.string.tonight_running_night_ended)).assertDoesNotExist()
        ui.capture("night-stopped")
        tap("dismiss-off-receipt")
        ui.compose.onNodeWithTag("tonight-off-confirmed").assertDoesNotExist()
        assertNotNull(repo.runtime.value.resumeOffer)
        assertEquals(Mode.STANDBY, graph.link.status.value?.mode)
        tap("tonight-resume")
        confirmed()
        assertNull(repo.runtime.value.resumeOffer)
        assertEquals(original, repo.profiles.value)
        ui.compose.mainClock.advanceTimeBy(500)
        assertRunning()
        ui.compose.onNode(hasText("Resumed the rest of", substring = true)).assertDoesNotExist()
        ui.capture("night-resumed")
    }

    @Test fun aWarningIsNotDiscardedWhenANightStarts() {
        val text = "An earlier request could not be confirmed"
        ui.compose.runOnIdle { ui.model.report(CommandOutcome(OutcomeKind.UNKNOWN, text)) }
        ui.waitUntil { ui.compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        ui.compose.onNodeWithTag("tonight-start").performTouchInput { click() }
        ui.waitUntil { ui.graph.repository.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        ui.compose.mainClock.advanceTimeBy(500)
        ui.compose.onNodeWithText(text).assertIsDisplayed()
    }
}
