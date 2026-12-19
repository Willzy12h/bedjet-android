package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.DpRect
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.*
import io.github.willzy12h.nocturne.core.link.DemoBedJet
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.protocol.Mode
import java.time.Clock
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Reference programme is synthetic. Real saved fields, compiler, MainActivity and controls. */
internal fun lakeProgramme(f: LargeTextActivityFixture) {
    val graph = f.graph
    graph.clock = Clock.offset(graph.clock, Duration.ofMinutes(-30))
    val repo = graph.repository
    val p = requireNotNull(repo.tonightsProfile())
    runBlocking {
        repo.saveProfile(p.copy(name = "Warm Start, Cool Night", bedtimeMinute = 23 * 60, limits = ProfileLimits(),
            wakeSource = WakeSource(false, 7 * 60 + 15),
            start = listOf(Phase(Mode.TURBO, 86, 75, 10), Phase(Mode.HEAT, 68, 50, 20),
                Phase(Mode.COOL, 44, 40, 220), Phase(Mode.WAIT, 44, 5, 20)),
            middle = Middle(Mode.COOL, 55, 55, 42, 42), wake = emptyList(), afterWake = emptyList()))
        val nap = NapPreset(durationMinutes = 90, opening = listOf(
            Phase(Mode.TURBO, 86, 100, 10), Phase(Mode.HEAT, 68, 50, 20),
            Phase(Mode.COOL, 44, 40, 30), Phase(Mode.WAIT, 44, 5, 10)))
        repo.updateSettings { it.copy(targetDevice = "02:00:00:00:00:01", napPreset = nap) }
    }
}

abstract class LakeStages(private val width: Int, look: FixtureLook = FixtureLook.MIDNIGHT) {
    internal val ui = LargeTextActivityFixture(look, width, 1f) { f, _ -> lakeProgramme(f) }
    @get:Rule val rules = ui.rules
    protected val c get() = ui.compose
    protected fun tag(label: String) = c.onNodeWithTag(label)
    private fun equalSlot(left: DpRect, right: DpRect) {
        assertEquals(left.top.value, right.top.value, 1f)
        assertEquals(left.left.value, right.left.value, 1f)
        assertEquals(left.right.value, right.right.value, 1f)
        assertEquals(left.bottom.value, right.bottom.value, 1f)
    }

    @Test fun advancedStepKeepsItsModeAndFooterWhenChangingOutput() {
        val repo = ui.graph.repository
        val saved = repo.profiles.value
        c.openTonightDetail()
        tag("lake-edit-saved-preview").performScrollTo().performTouchInput { click() }
        tag("editor-phase-START-1").performScrollTo().performTouchInput { click() }
        c.mainClock.advanceTimeBy(550)
        ui.renderPendingFrames()
        val controls = "editor-phase-controls-START-1"
        val anchors = listOf(controls, "step-done", "step-mode", "step-length", "step-delete")
        val frames = listOf(Mode.HEAT, Mode.TURBO, Mode.COOL, Mode.WAIT, Mode.COOL, Mode.DRY,
            Mode.EXTENDED_HEAT, Mode.HEAT).mapIndexed { i, mode ->
            val choice = tag("step-mode-$mode")
            choice.assertIsDisplayed().performTouchInput { click() }
            c.mainClock.advanceTimeBy(48)
            val initial = anchors.map { tag(it).getUnclippedBoundsInRoot() }
            c.mainClock.advanceTimeBy(352)
            ui.renderPendingFrames()
            choice.assertIsSelected()
            if (mode == Mode.WAIT || mode == Mode.TURBO) {
                val slider = SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.SetProgress)
                c.onAllNodes(slider and hasAnyAncestor(hasTestTag(controls)) and !hasTestTag("step-length"))
                    .assertCountEquals(0)
            }
            if (mode == Mode.WAIT) {
                tag("step-static-fan").assertTextEquals(ui.s(R.string.quiet_waiting))
                tag("step-next").assertTextContains("Cool", substring = true)
                tag("step-temp").assertDoesNotExist()
            }
            if (mode == Mode.EXTENDED_HEAT) c.onNodeWithText(ui.s(R.string.parity_long_heat_info)).assertIsDisplayed()
            if (mode != Mode.TURBO) {
                val shortcut = tag("step-chip-60").getUnclippedBoundsInRoot()
                assertTrue((shortcut.right - shortcut.left).value >= 48f && (shortcut.bottom - shortcut.top).value >= 48f)
            }
            if (i < 4 || mode == Mode.EXTENDED_HEAT) ui.capture("advanced-step-$width-$mode")
            anchors.map { tag(it).getUnclippedBoundsInRoot() }.also { rects ->
                println("Advanced step $width $mode $rects")
                initial.zip(rects).forEach { (a, b) -> equalSlot(a, b) }
            }
        }
        frames.drop(1).forEach { sample ->
            frames.first().zip(sample).forEach { (a, b) -> equalSlot(a, b) }
        }
        tag("step-done").performTouchInput { click() }
        c.mainClock.advanceTimeBy(500)
        tag(controls).assertDoesNotExist()
        assertEquals(saved, repo.profiles.value)
        assertNull(repo.activeNight.value)
    }

    @Test fun changeOnlyTheSelectedStageAndKeepTheGraphAnchored() {
        val repo = ui.graph.repository
        val before = repo.profiles.value
        ui.renderPendingFrames()
        val graph = tag("night-bar").getUnclippedBoundsInRoot()
        ui.capture("plan-$width")
        var opened: DpRect? = null
        for (step in listOf(1, 2, 3, 4, 5, 1)) {
            val button = tag("stage-select-$step")
            ui.checkControl(button, "Select step $step", scroll = false).performTouchInput { click() }
            ui.renderPendingFrames()
            button.assertIsSelected()
            equalSlot(graph, tag("night-bar").getUnclippedBoundsInRoot())
            val editor = tag("stage-breakdown").getUnclippedBoundsInRoot()
            opened?.let { equalSlot(it, editor) }
            opened = editor
            println("Lake selection $width $step $graph $editor")
            ui.capture("select-$width-$step")
            if (step == 4) {
                // This WAIT belongs to the profile. It is never a user-skipped fan step.
                button.assert(hasContentDescription(ui.s(R.string.mode_pause), substring = true))
                c.onNode(hasText(ui.s(R.string.mode_pause), substring = true) and
                    hasAnyAncestor(hasTestTag("stage-breakdown"))).assertIsDisplayed()
                tag("stage-skip-4").assertDoesNotExist()
                tag("stage-slider-4").assertDoesNotExist()
                tag("stage-temp-4").assertDoesNotExist()
                tag("stage-static-fan").assertTextContains("Fan off", substring = true)
                tag("stage-next").assertTextContains("03:30", substring = true)
            }
            if (step == 1) tag("stage-temp-1").assertDoesNotExist()
            if (step == 3) {
                val temp = tag("stage-temp-3")
                val fan = tag("stage-slider-3")
                assertFalse(temp.fetchSemanticsNode().touchBoundsInRoot.overlaps(fan.fetchSemanticsNode().touchBoundsInRoot))
                temp.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(45f) }
                fan.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(50f) }
                ui.waitUntil { repo.settings.value.tonightStageFans?.let {
                    it.values[2] == 50 && it.temperatures[2] == 45
                } == true }
                assertEquals(1, repo.settings.value.tonightStageFans!!.temperatures.size)
                assertEquals(1, repo.settings.value.tonightStageFans!!.values.size)
            }
        }
        assertNull(repo.activeNight.value)
        tag("feedback-bubble").assertDoesNotExist()
        assertEquals(before, repo.profiles.value)
        if (width == 411) {
            val range = tag("tonight-content").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertEquals("Open selection in usable 411dp viewport", 0f, range.maxValue(), 1f)
        }
        c.openTonightDetail()
        val edits = requireNotNull(repo.settings.value.tonightStageFans)
        tag("stage-reset").performScrollTo().performClick()
        tag("stage-reset-cancel").performScrollTo().performClick()
        assertEquals(edits, repo.settings.value.tonightStageFans)
        tag("stage-reset").performScrollTo().performClick()
        tag("stage-reset-confirm").performScrollTo().performClick()
        ui.waitUntil { repo.settings.value.tonightStageFans == null }
        assertEquals(before, repo.profiles.value)
        assertNull(repo.activeNight.value)
    }

    @Test fun napSelectionDoesNotJumpAndEditedDraftCanBeRetainedOrDiscardedWithoutStarting() {
        val repo = ui.graph.repository
        val saved = repo.settings.value.napPreset
        tag("quick-nap-options").performClick()
        tag("nap-edit-stages").performScrollTo().performClick()
        ui.renderPendingFrames()
        val graph = tag("nap-ribbon").getUnclippedBoundsInRoot()
        val save = tag("save-nap-preset").getUnclippedBoundsInRoot()
        var controls: DpRect? = null
        for (i in listOf(1, 2, 3, 4, 5, 1)) {
            tag("nap-select-$i").assertIsDisplayed().performTouchInput { click() }
            ui.renderPendingFrames()
            tag("nap-select-$i").assertIsSelected()
            equalSlot(graph, tag("nap-ribbon").getUnclippedBoundsInRoot())
            equalSlot(save, tag("save-nap-preset").getUnclippedBoundsInRoot())
            val box = tag("nap-controls").getUnclippedBoundsInRoot()
            controls?.let { equalSlot(it, box) }
            controls = box
            println("Nap selection $width $i $graph $box $save")
            if (i == 4) {
                tag("nap-fan").assertDoesNotExist()
                tag("nap-temp").assertDoesNotExist()
                tag("nap-static-fan").assertTextContains("Fan off", substring = true)
                tag("nap-next").assertTextContains("Cool", substring = true)
                ui.capture("nap-pause-$width")
            }
        }
        tag("nap-select-2").performClick()
        tag("nap-fan").performScrollTo()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(75f) }
        c.onNodeWithText(ui.s(R.string.feature_cancel)).performClick()
        c.onNodeWithText(ui.s(R.string.editor_keep_editing)).performClick()
        assertEquals(75f, tag("nap-fan").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current)
        c.onNodeWithText(ui.s(R.string.feature_cancel)).performClick()
        c.onNodeWithText(ui.s(R.string.editor_discard)).performClick()
        tag("nap-preview").assertDoesNotExist()
        assertEquals(saved, repo.settings.value.napPreset)
        assertNull(repo.activeNight.value)
    }

    @Test fun savedStageSelectionStaysInPlaceAndCancelKeepsTheProfile() {
        val repo = ui.graph.repository
        val saved = repo.profiles.value
        c.openTonightDetail()
        tag("lake-edit-saved-preview").performScrollTo().performClick()
        ui.renderPendingFrames()
        ui.capture("profile-$width")
        val first = tag("saved-select-1").getUnclippedBoundsInRoot()
        var opened: DpRect? = null
        var footer: List<DpRect>? = null
        val save = tag("editor-save").getUnclippedBoundsInRoot()
        for (i in listOf(1,2,3,4,5,3)) {
            tag("saved-select-$i").performTouchInput { click() }
            ui.renderPendingFrames()
            tag("saved-select-$i").assertIsSelected()
            equalSlot(first, tag("saved-select-1").getUnclippedBoundsInRoot())
            equalSlot(save, tag("editor-save").getUnclippedBoundsInRoot())
            val editor = tag("saved-controls").getUnclippedBoundsInRoot()
            val buttons = listOf("saved-add", "saved-remove").map { tag(it).getUnclippedBoundsInRoot() }
            footer?.zip(buttons)?.forEach { (a, b) -> equalSlot(a, b) }
            footer = buttons
            println("Saved selection $width $i $first $editor $buttons $save")
            opened?.let { equalSlot(it, editor) }
            opened = editor
            if (i == 4) tag("saved-next").assertTextContains("03:30", substring = true)
            if (i in listOf(1,4,5)) ui.capture("saved-select-$width-$i")
        }
        tag("editor-back").performClick()
        assertEquals(saved, repo.profiles.value)
        tag("tonight-start").assertExists()
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h819dp-xhdpi")
class LakeStageReferenceTest : LakeStages(411) {

    @Test fun scrollingPastTonightMustNotMoveTheProgrammeBackUnderMyFinger() {
        val scroll = tag("tonight-content")
        tag("weekly-recap-toggle").performTouchInput { click() }
        ui.renderPendingFrames()
        val range = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        fun move(pixels: Float) {
            scroll.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.ScrollBy) { it(0f, pixels) }
            c.waitForIdle()
            ui.renderPendingFrames()
            c.waitForIdle()
        }
        fun top() = tag("night-bar").getUnclippedBoundsInRoot().top.value
        val density = c.density.density
        val boundary = tag("tonight-hero").getUnclippedBoundsInRoot().bottom.value - scroll.getUnclippedBoundsInRoot().top.value
        val original = top()
        val goal = boundary + 10f
        assertTrue("A genuine scroll is needed for this test", range.maxValue() > goal * density)
        move((boundary - 80) * density)
        val oldY = top()
        tag("tonight-pinned").assertDoesNotExist()
        val before = range.value()
        move(goal * density - before)
        val change = (range.value() - before) / density
        assertEquals("Completed scroll", 90f, change, 1f)
        tag("pinned-start").assertIsDisplayed()
        tag("tonight-start").assertIsNotDisplayed()
        val pin = tag("tonight-pinned").fetchSemanticsNode().boundsInRoot
        val view = scroll.fetchSemanticsNode().boundsInRoot
        assertTrue("Pin occupies its own space", pin.bottom <= view.top + 1)
        val at = top()
        println("Scroll anchor: finger=$change graph=$oldY to=$at pin=$pin viewport=$view")
        ui.capture("intermediate-pin")
        assertEquals("Scroll cannot move the selected stage under my finger", oldY - change, at, 1f)
        move(-range.value())
        tag("tonight-pinned").assertDoesNotExist()
        assertEquals(original, top(), 1f)
        tag("tonight-start").assertIsDisplayed()
    }

    @Test fun updatingAFutureStageDuringStepTwoKeepsTheSameStepUnderMyFinger() {
        val repo = ui.graph.repository
        val profiles = repo.profiles.value
        val graph = ui.graph
        tag("tonight-start").performScrollTo().performTouchInput { click() }
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val before = requireNotNull(repo.activeNight.value)
        c.runOnIdle {
            graph.clock = Clock.offset(graph.clock, Duration.ofMinutes(12))
            (graph.link as DemoBedJet).tick()
        }
        ui.waitUntil { graph.link.status.value?.extra?.programStep == 2 }
        fun select(number: Int) = tag("stage-select-$number").performScrollTo().performTouchInput { click() }
        select(1)
        tag("stage-slider-1").assertDoesNotExist()
        tag("stage-temp-1").assertDoesNotExist()
        select(3)
        tag("stage-select-3").assertIsSelected()
        ui.capture("before-running-edit")
        tag("stage-slider-3").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(55f) }
        ui.waitUntil { repo.activeNight.value?.revision == before.revision + 1 &&
            repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val revised = requireNotNull(repo.activeNight.value)
        assertEquals(before.wakeAt, revised.wakeAt)
        assertEquals(2, revised.applied.firstStageNumber)
        assertEquals(55, 5 * (revised.applied.programSteps[1].fanStep + 1))
        ui.renderPendingFrames()
        ui.capture("after-running-edit")
        c.onNodeWithTag("feedback-bubble").assertDoesNotExist()
        tag("stage-select-3").assertIsSelected()
        tag("stage-slider-3").assertIsDisplayed()
        progress("stage-temp-3", 45f)
        ui.waitUntil { repo.activeNight.value?.revision == revised.revision + 1 &&
            repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val result = requireNotNull(repo.activeNight.value)
        assertEquals(45, result.applied.programSteps[1].temperature)
        assertEquals(55, 5 * (result.applied.programSteps[1].fanStep + 1))
        assertEquals(before.applied.programSteps[1].temperature, result.applied.programSteps[0].temperature)
        assertEquals(before.wakeAt, result.wakeAt)
        assertEquals(profiles, repo.profiles.value)
    }

    @Test fun aNewStageDraftAfterStopCannotChangeTheRetainedProgramme() {
        val repo = ui.graph.repository
        val profiles = repo.profiles.value
        val graph = ui.graph
        fun tap(id: String) = tag(id).performScrollTo().performTouchInput { click() }
        tap("tonight-start")
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val before = requireNotNull(repo.activeNight.value)
        graph.clock = Clock.offset(graph.clock, Duration.ofSeconds(90))
        tap("tonight-end-night")
        c.onNode(hasText(ui.s(R.string.guard_confirm)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        ui.waitUntil { repo.activeNight.value == null && repo.runtime.value.resumeOffer != null && !ui.model.busy.value }
        val offer = requireNotNull(repo.runtime.value.resumeOffer)
        tap("stage-select-3")
        progress("stage-temp-3", 45f)
        ui.waitUntil { repo.settings.value.tonightStageFans?.temperatures?.get(2) == 45 && !ui.model.busy.value }
        assertEquals(offer, repo.runtime.value.resumeOffer)
        assertEquals(Mode.STANDBY, graph.link.status.value?.mode)
        ui.capture("draft-after-stop")
        tap("tonight-resume")
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val result = requireNotNull(repo.activeNight.value)
        assertEquals(before.wakeAt, result.wakeAt)
        assertEquals(44, result.applied.programSteps.first { it.mode == Mode.COOL }.temperature)
        assertEquals(profiles, repo.profiles.value)
        assertNull(repo.runtime.value.resumeOffer)
    }

    @Test fun closingTheStageControlsDoesNotFlashTheFirstStepOrLeaveItTappable() {
        tag("stage-select-4").performScrollTo().performTouchInput { click() }
        ui.renderPendingFrames()
        tag("stage-next").assertTextContains("03:30", substring = true)
        c.mainClock.autoAdvance = false
        try {
            tag("stage-select-4").performClick()
            c.mainClock.advanceTimeBy(48L)
            tag("stage-slider-1").assertDoesNotExist()
            tag("stage-temp-1").assertDoesNotExist()
            // Motion closes immediately. No old target may remain actionable during the tint.
            tag("stage-next").assertDoesNotExist()
            tag("stage-slider-4").assertDoesNotExist()
            tag("stage-temp-4").assertDoesNotExist()
            c.mainClock.advanceTimeBy(250L)
            tag("stage-breakdown").assertDoesNotExist()
        } finally { c.mainClock.autoAdvance = true }
        assertNull(ui.graph.repository.settings.value.tonightStageFans)
    }

    @Test fun durationDraftSurvivesActivityRecreationAndCancelReturnsToTheRightStage() {
        val repo = ui.graph.repository
        val original = requireNotNull(repo.tonightsProfile())
        openSaved()
        pick(3)
        progress("saved-fan", 65f)
        tag("saved-duration").performScrollTo().performTouchInput { click() }
        tag("type-time-minutes").performTextReplacement("36")
        tag("type-time-minutes").assertTextContains("36")
        c.activityRule.scenario.recreate()
        ui.renderPendingFrames()
        ui.capture("duration-restored")
        tag("type-time-hours").assertTextContains("3")
        tag("type-time-minutes").assertTextContains("36")
        c.onNode(hasText(ui.s(R.string.feature_cancel)) and hasAnyAncestor(isDialog())).performClick()
        ui.renderPendingFrames()
        tag("saved-select-3").assertIsSelected()
        tag("type-time-minutes").assertDoesNotExist()
        assertEquals(65f, tag("saved-fan").fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.01f)
        tag("saved-duration").performScrollTo().performTouchInput { click() }
        tag("type-time-minutes").assertTextContains("40")
        assertEquals(original, repo.tonightsProfile())
        assertNull(repo.activeNight.value)
    }

    @Test fun advancedDurationKeepsItsDraftAndOnePhaseAcrossRecreation() {
        val repo = ui.graph.repository
        val original = requireNotNull(repo.tonightsProfile())
        openSaved()
        pick(3)
        tag("saved-advanced").performScrollTo().performClick()
        ui.renderPendingFrames()
        tag("editor-phase-controls-START-2").assertExists()
        tag("step-type-time").performScrollTo().performClick()
        tag("type-time-minutes").performTextReplacement("36")
        tag("type-time-hours").performTextReplacement("2")
        c.activityRule.scenario.recreate()
        ui.renderPendingFrames()
        tag("type-time-minutes").assertTextContains("36")
        tag("type-time-hours").assertTextContains("2")
        c.onNode(hasText(ui.s(R.string.uat_setup_done)) and hasClickAction() and
            hasAnyAncestor(isDialog() and hasAnyDescendant(hasTestTag("type-time-hours")))).performClick()
        tag("step-length").assertTextEquals(ui.s(R.string.parity_h_min, 2, 36))
        tag("step-done").performScrollTo().performClick()
        ui.renderPendingFrames()
        assertEquals(original, repo.tonightsProfile())
        tag("editor-save").performClick()
        ui.waitUntil { repo.tonightsProfile()?.start?.get(2)?.minutes == 156 }
        assertEquals(original.start.mapIndexed { i, p -> if (i == 2) p.copy(minutes = 156) else p },
            requireNotNull(repo.tonightsProfile()).start)
        assertNull(repo.activeNight.value)
    }

    @Test fun focusedFanControlRetainsFocusThroughRepeatedAdjustments() {
        openSaved()
        pick(3)
        tag("saved-fan").performScrollTo().performSemanticsAction(
            androidx.compose.ui.semantics.SemanticsActions.RequestFocus) { it() }
        tag("saved-fan").assertIsFocused()
        for (value in listOf(55f, 60f, 65f)) {
            progress("saved-fan", value)
            tag("saved-fan").assertIsFocused()
            tag("saved-select-3").assertIsSelected()
        }
        assertNull(ui.graph.repository.activeNight.value)
    }

    @Test fun reducedMotionClosesInOneFrameWithoutLeavingAnyStageControl() {
        val resolver = c.activity.contentResolver
        val key = android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
        val old = android.provider.Settings.Global.getString(resolver, key)
        try {
            // Only Robolectric's in-memory Settings provider is used here.
            android.provider.Settings.Global.putFloat(resolver, key, 0f)
            c.activityRule.scenario.recreate()
            ui.renderPendingFrames()
            tag("stage-select-4").performScrollTo().performTouchInput { click() }
            ui.renderPendingFrames()
            tag("stage-next").assertTextContains("03:30", substring = true)
            c.mainClock.autoAdvance = false
            tag("stage-select-4").performClick()
            c.mainClock.advanceTimeByFrame()
            tag("stage-breakdown").assertDoesNotExist()
            tag("stage-next").assertDoesNotExist()
            tag("stage-select-4").assertHasClickAction()
        } finally {
            c.mainClock.autoAdvance = true
            android.provider.Settings.Global.putString(resolver, key, old)
        }
    }

    private fun openSaved() {
        c.openTonightDetail()
        tag("lake-edit-saved-preview").performScrollTo().performClick()
        ui.renderPendingFrames()
    }
    private fun pick(number: Int) {
        // The cells are inside a horizontal scroller. Return the outer vertical viewport first.
        tag("night-curve").performScrollTo()
        ui.renderPendingFrames()
        tag("saved-select-$number").performScrollTo().assertIsDisplayed().performTouchInput { click() }
        ui.renderPendingFrames()
        tag("saved-select-$number").assertIsSelected()
    }
    private fun progress(field: String, value: Float) {
        tag(field).performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(value) }
        ui.renderPendingFrames()
        assertEquals(value, tag(field).fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.001f)
    }
    @Test fun editSavedValuesCancelReopenAndSaveWithoutAlteringOtherStages() {
        val repo = ui.graph.repository
        val original = requireNotNull(repo.tonightsProfile())
        openSaved()
        pick(3)
        tag("saved-mode").performClick()
        tag("saved-mode-DRY").performClick()
        progress("saved-temp", 48f)
        progress("saved-fan", 65f)
        tag("curve-phase-detail").assertTextContains("24°C", substring = true)
        pick(4)
        tag("editor-back").performClick()
        c.onNodeWithText(ui.s(R.string.editor_keep_editing)).performClick()
        pick(3)
        tag("curve-phase-detail").assertTextContains("24°C", substring = true)
        tag("editor-back").performClick()
        c.onNodeWithText(ui.s(R.string.editor_discard)).performClick()
        assertEquals(original, repo.tonightsProfile())
        openSaved()
        pick(3)
        tag("curve-phase-detail").assertTextContains("22°C", substring = true)
        tag("saved-mode").performClick()
        tag("saved-mode-DRY").performClick()
        progress("saved-temp", 48f)
        progress("saved-fan", 65f)
        tag("editor-save").assertIsEnabled().performClick()
        ui.waitUntil { repo.tonightsProfile()?.start?.get(2)?.fanPercent == 65 }
        val saved = requireNotNull(repo.tonightsProfile())
        assertEquals(original.start.toMutableList().apply { this[2] = Phase(Mode.DRY,48,65,220) }, saved.start)
        assertEquals(original.middle, saved.middle)
        assertNull(repo.activeNight.value)
        tag("tonight-start").assertExists()
    }

    @Test fun rotationDuringAddRetainsTheChoiceAndNeverAddsTheDefaultInstead() {
        val original = requireNotNull(ui.graph.repository.tonightsProfile())
        openSaved()
        pick(2)
        tag("saved-add").performScrollTo().performClick()
        tag("add-choice-COOL").performScrollTo().performClick()
        c.activityRule.scenario.recreate()
        ui.renderPendingFrames()
        tag("add-choice-COOL").assertIsSelected()
        tag("add-next").performScrollTo().performClick()
        tag("editor-phase-controls-START-4").assertExists()
        tag("step-done").performScrollTo().performClick()
        c.activityRule.scenario.recreate()
        ui.renderPendingFrames()
        tag("editor-phase-controls-START-4").assertDoesNotExist()
        tag("editor-add-sheet").assertDoesNotExist()
        tag("editor-save").performClick()
        val repo = ui.graph.repository
        ui.waitUntil { repo.tonightsProfile()?.start?.size == 5 }
        assertEquals(original.start + ADD_STEP_CHOICES.single { it.mode == Mode.COOL }, repo.tonightsProfile()?.start)
        assertNull(repo.activeNight.value)
    }

    @Test fun structuralChangesInvalidateSelectionAndKeepTheRequiredMiddle() {
        val repo = ui.graph.repository
        val original = requireNotNull(repo.tonightsProfile())
        openSaved()
        pick(5)
        tag("saved-remove").assertIsNotEnabled()
        pick(2)
        tag("saved-add").performScrollTo().performClick()
        tag("add-choice-COOL").performScrollTo().performClick()
        tag("add-next").performScrollTo().performClick()
        tag("editor-phase-controls-START-4").assertExists()
        tag("step-done").performScrollTo().performClick()
        tag("saved-controls").assertDoesNotExist()
        for (i in listOf(5, 2, 1)) {
            pick(i)
            tag("saved-remove").performScrollTo().performClick()
            tag("saved-controls").assertDoesNotExist()
        }
        pick(1)
        tag("curve-phase-detail").assertTextContains("Cool", substring = true)
        progress("saved-fan", 70f)
        tag("editor-save").assertIsEnabled().performClick()
        ui.waitUntil { repo.tonightsProfile()?.start?.size == 2 }
        val saved = requireNotNull(repo.tonightsProfile())
        assertEquals(listOf(original.start[2].copy(fanPercent = 70), original.start[3]), saved.start)
        assertEquals(original.middle, saved.middle)
        assertNull(repo.activeNight.value)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class LakeStageNarrowTest : LakeStages(360)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class LakeStageLightTest : LakeStages(390, FixtureLook.DAYLIGHT)
