package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.plan.fanPercent
import io.github.willzy12h.nocturne.core.protocol.Mode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Exercise the production editor, persistence, simulator and preview as one flow. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class MotionProgrammeTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 390, 1f) { f, _ -> lakeProgramme(f) }
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private val repo get() = ui.graph.repository
    private fun tag(id: String) = c.onNodeWithTag(id)
    private fun tap(id: String) {
        val node = tag(id)
        if (id != "programme-close") node.performScrollTo()
        node.assertIsEnabled().performClick()
        ui.renderPendingFrames()
    }
    private fun progress(id: String) = tag(id).fetchSemanticsNode()
        .config[SemanticsProperties.ProgressBarRangeInfo].current
    private fun set(id: String, value: Int) {
        tag(id).performScrollTo().assertIsEnabled().performSemanticsAction(SemanticsActions.SetProgress) {
            assertTrue(it(value.toFloat()))
        }
        ui.renderPendingFrames()
    }
    private fun fixed() = listOf("tonight-hero", "tonight-card", "tonight-detail-toggle", "night-bar")
        .map { tag(it).getUnclippedBoundsInRoot() }

    @Test fun cancellingAStageDragRevertsThePreviewWithoutChangingTheRunningProgramme() {
        tap("tonight-start")
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        tap("stage-select-3")
        val original = requireNotNull(repo.activeNight.value)
        val generation = repo.runtime.value.generation
        for (id in listOf("stage-slider-3", "stage-temp-3")) {
            val slider = tag(id).performScrollTo()
            val before = progress(id)
            val geometry = fixed()
            slider.performTouchInput {
                down(center)
                moveTo(Offset(width * .68f, center.y))
                moveTo(Offset(width * .9f, center.y))
            }
            ui.renderPendingFrames()
            assertNotEquals(before, progress(id))
            assertEquals(original, repo.activeNight.value)
            slider.performTouchInput { cancel() }
            ui.renderPendingFrames()
            c.mainClock.advanceTimeBy(400)
            assertEquals(before, progress(id), 0f)
            assertEquals(geometry, fixed())
            assertEquals(original, repo.activeNight.value)
            assertEquals(generation, repo.runtime.value.generation)
        }
    }

    @Test fun returningTheSliderToItsOriginalValueRemovesOnlyTheTemporaryMarker() {
        val saved = repo.profiles.value
        tap("stage-select-3")
        val original = progress("stage-slider-3").toInt()
        val slots = fixed()
        set("stage-slider-3", if (original == 60) 55 else 60)
        ui.waitUntil { repo.settings.value.tonightStageFans != null && !ui.model.busy.value }
        tag("programme-changes").assertTextEquals(ui.s(R.string.lake_this_run))
        set("stage-slider-3", original)
        ui.waitUntil { repo.settings.value.tonightStageFans == null && !ui.model.busy.value }
        tag("programme-changes").assertDoesNotExist()
        tag("stage-select-3").assertIsSelected()
        assertEquals(slots, fixed())
        assertEquals(saved, repo.profiles.value)
    }

    @Test fun undoRestoresTheLastEditedValueAndResetRequiresASeparateDecision() {
        val saved = repo.profiles.value
        tap("stage-select-3")
        val bounds = fixed()
        tag("programme-changes").assertDoesNotExist()
        set("stage-temp-3", 49)
        ui.waitUntil { repo.settings.value.tonightStageFans?.temperatures?.get(2) == 49 }
        tag("programme-changes").assertTextEquals(ui.s(R.string.lake_this_run)).assertHasClickAction()
        assertEquals(bounds, fixed())
        ui.capture("tonight-only")
        set("stage-slider-3", 60)
        ui.waitUntil { repo.settings.value.tonightStageFans?.values?.get(2) == 60 }
        set("stage-slider-3", 0)
        ui.waitUntil { repo.settings.value.tonightStageFans?.values?.get(2) == 0 }
        tag("stage-skip-3").assertTextContains("60%", substring = true)
        assertEquals(bounds, fixed())
        ui.capture("skipped")
        tap("stage-undo")
        ui.waitUntil { repo.settings.value.tonightStageFans?.values?.get(2) == 60 }
        assertEquals(49f, progress("stage-temp-3"), 0f)
        assertEquals(bounds, fixed())
        tag("stage-undo").assertDoesNotExist()
        tap("stage-select-2")
        set("stage-slider-2", 45)
        ui.waitUntil { repo.settings.value.tonightStageFans?.values?.get(1) == 45 }
        tap("tonight-detail-toggle")
        tap("stage-revert")
        ui.waitUntil { repo.settings.value.tonightStageFans?.values == mapOf(2 to 60) }
        assertEquals(mapOf(2 to 49), repo.settings.value.tonightStageFans?.temperatures)
        val before = repo.settings.value
        tap("tonight-detail-toggle")
        tap("stage-reset")
        ui.capture("reset-review")
        tap("stage-reset-cancel")
        assertEquals(before, repo.settings.value)
        tap("stage-reset")
        tap("stage-reset-confirm")
        ui.waitUntil { repo.settings.value.tonightStageFans == null }
        tag("programme-changes").assertDoesNotExist()
        assertEquals(bounds, fixed())
        assertEquals(saved, repo.profiles.value)
        assertNull(repo.activeNight.value)
        assertEquals(Mode.STANDBY, ui.graph.link.status.value?.mode)
    }

    @Test fun twoConsecutiveSilentStepsHaveSeparateBoundariesAndOneRealReturnAfterWakeMoves() {
        val saved = repo.profiles.value
        tap("stage-select-3")
        set("stage-slider-3", 0)
        ui.waitUntil { repo.settings.value.tonightStageFans?.values?.get(2) == 0 }
        tap("stage-select-3")
        val before = fixed()
        val wake = ui.graph.now().plusDays(1).withHour(7).withMinute(45)
        c.runOnUiThread { ui.model.setTonightWake(wake) }
        ui.waitUntil { !ui.model.busy.value && c.onAllNodes(hasTestTag("tonight-hero-wake") and
            hasText("07:45", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        tag("programme-changes").assertTextEquals(ui.s(R.string.lake_this_run))
        ui.renderPendingFrames()
        assertEquals(before, fixed())
        tag("tonight-hero-wake").assertTextContains("07:45", substring = true)
        tag("programme-rehearse").assertDoesNotExist()
        ui.capture("alarm-moved")
        tap("programme-changes")
        tag("programme-change").assertExists()
        val snapshot = repo.settings.value
        tap("programme-rehearse")
        tap("rehearse-jump-1")
        tag("rehearse-output").assertTextContains("23:30", substring = true).assertTextContains("0%", substring = true)
            .assertTextContains(ui.s(R.string.step_skipped), substring = true)
        tag("rehearse-next").assertTextContains("03:30", substring = true)
        ui.capture("rehearsal")
        tap("rehearse-next-true")
        tag("rehearse-output").assertTextContains("03:10", substring = true).assertTextContains("0%", substring = true)
            .assertTextContains(ui.s(R.string.mode_pause), substring = true)
        tag("rehearse-jump-1").assertTextContains("0% fan").assertTextContains("23:30")
        ui.capture("rehearsal-rest")
        // The shortcut cycles to the first silent step. It must not label this as a later one.
        tap("rehearse-jump-1")
        tag("rehearse-output").assertTextContains("23:30", substring = true)
        tag("rehearse-jump-1").assertTextContains("03:10")
        tap("rehearse-next-true")
        tap("rehearse-prev-true")
        tap("rehearse-next-false")
        tag("rehearse-output").assertTextContains("03:30", substring = true).assertTextContains("55%", substring = true)
        tap("rehearse-jump-2")
        tag("rehearse-output").assertTextContains("07:45", substring = true)
        tap("programme-close")
        tap("programme-close")
        assertEquals(snapshot, repo.settings.value)
        assertEquals(saved, repo.profiles.value)
        assertEquals(Mode.STANDBY, ui.graph.link.status.value?.mode)
        tap("tonight-start")
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val started = requireNotNull(ui.model.activePlan())
        assertTrue(started.wake.isEqual(wake))
        assertEquals(listOf(Mode.WAIT, Mode.WAIT, Mode.COOL), started.steps.drop(2).take(3).map { it.step.mode })
        assertEquals(55, started.steps[4].fanPercent)
        assertEquals("03:30", Format.clock(started.steps[4].startsAt))
    }

    @Test fun startAndRunningEditsKeepTheSelectedStageAndRestoreOnlyTheCurrentRun() {
        val saved = repo.profiles.value
        tap("stage-select-3")
        val before = fixed()
        tap("tonight-start")
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        ui.renderPendingFrames()
        tag("stage-select-3").assertIsSelected()
        assertEquals(before, fixed())
        val record = requireNotNull(repo.activeNight.value).recordId
        set("stage-slider-3", 0)
        ui.waitUntil { ui.model.activePlan()?.steps?.getOrNull(2)?.fanPercent == 0 && !ui.model.busy.value }
        tag("stage-skip-3").assertIsEnabled().assertTextContains("40%", substring = true)
        tag("programme-changes").assertTextEquals(ui.s(R.string.lake_this_run))
        ui.capture("running-skip")
        tap("tonight-detail-toggle")
        tap("stage-reset")
        tap("stage-reset-confirm")
        ui.waitUntil { ui.model.activePlan()?.steps?.getOrNull(2)?.fanPercent == 40 && !ui.model.busy.value }
        tag("programme-changes").assertDoesNotExist()
        assertEquals(record, repo.activeNight.value?.recordId)
        assertEquals(Mode.TURBO, ui.graph.link.status.value?.mode)
        assertEquals(saved, repo.profiles.value)
        tag("stage-select-3").assertIsSelected()
        assertEquals(before, fixed())
    }
}
