package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.plan.Presets
import io.github.willzy12h.nocturne.core.plan.WakeSource
import io.github.willzy12h.nocturne.core.plan.fanPercent
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Reproduce the approved phone example with the real Compose screens and demo transport. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class MotionComparisonTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 390, 1f) { f, _ ->
        val repo = f.graph.repository
        val selected = requireNotNull(repo.tonightsProfile())
        runBlocking {
            repo.saveProfile(Presets.summerCool.copy(id = selected.id, days = selected.days,
                wakeSource = WakeSource(false, 7 * 60)))
            repo.updateSettings { it.copy(targetDevice = "02:00:00:00:00:01") }
        }
    }
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private fun tag(id: String) = c.onNodeWithTag(id)
    private fun tap(id: String) {
        tag(id).performScrollTo().assertIsEnabled().performClick()
        ui.renderPendingFrames()
    }
    private fun frame() = listOf("tonight-hero", "tonight-summary", "night-bar", "tonight-detail-toggle").map { tag(it).getUnclippedBoundsInRoot() }

    @Test fun aNewTabTakesOverBeforeThePreviousInkFinishesSliding() {
        val labels = listOf("Tonight", "Remote", "Profiles", "Settings")
        fun button(label: String) = c.onNode(hasText(label) and hasAnyAncestor(hasTestTag("main-navigation")))
        fun bounds() = labels.map { button(it).getUnclippedBoundsInRoot() }
        val original = bounds()
        val old = c.mainClock.autoAdvance
        c.mainClock.autoAdvance = false
        try {
            for (label in listOf("Remote", "Profiles", "Tonight")) {
                button(label).performClick()
                ui.renderPendingFrames()
                button(label).assertIsSelected()
                assertEquals(original, bounds())
                ui.capture("fast-tab-$label")
            }
            c.mainClock.advanceTimeBy(260)
            button("Tonight").assertIsSelected()
            assertEquals(original, bounds())
            tag("tonight-start").assertIsDisplayed()
            ui.capture("settled-tab")
        } finally {
            c.mainClock.autoAdvance = old
        }
    }

    @Test fun summerCoolSkipHeatAndMoveTheAlarmByHalfAnHour() {
        val repo = ui.graph.repository
        val original = repo.profiles.value
        tag("tonight-hero-wake").assertTextEquals("07:00")
        tag("tonight-hero-off").assertTextContains("07:20", substring = true)
        tag("last-night").assertTextContains("asleep", substring = true)
        val ready = frame()
        ui.capture("phone-home")
        tap("tonight-start")
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        ui.renderPendingFrames()
        assertEquals(ready, frame())
        tag("last-night").assertTextContains("asleep", substring = true)
        ui.capture("phone-running")
        tap("stage-select-5")
        assertEquals(ready, frame())
        tag("stage-temp-5").assertIsEnabled()
        val expanded = tag("tonight-card").getUnclippedBoundsInRoot()
        ui.capture("phone-selected")
        tag("stage-slider-5").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(0f)) }
        ui.waitUntil { ui.model.activePlan()?.steps?.getOrNull(4)?.step?.mode == Mode.WAIT && !ui.model.busy.value }
        ui.renderPendingFrames()
        tag("stage-skip-5").assertTextContains("30%", substring = true)
        tag("stage-select-5").assert(hasContentDescription(ui.s(R.string.step_skipped), substring = true))
        assertEquals(ready, frame())
        assertEquals(expanded, tag("tonight-card").getUnclippedBoundsInRoot())
        ui.capture("phone-skipped")
        val recap = tag("weekly-recap-toggle").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val wake = ui.graph.now().plusDays(1).withHour(7).withMinute(30)
        c.runOnUiThread { ui.model.setTonightWake(wake) }
        ui.waitUntil { ui.model.activePlan()?.wake?.isEqual(wake) == true && !ui.model.busy.value }
        ui.renderPendingFrames()
        val actual = requireNotNull(ui.model.activePlan())
        assertEquals(listOf(70, 50, 40, 25, 0, 40), actual.steps.map { it.fanPercent })
        assertEquals(listOf("23:30", "00:00", "02:23", "04:46", "07:10", "07:30"),
            actual.steps.map { Format.clock(it.startsAt) })
        assertEquals(Mode.WAIT, actual.steps[4].step.mode)
        assertEquals(Mode.COOL, actual.steps[5].step.mode)
        assertTrue(actual.end.isEqual(wake.plusMinutes(20)))
        tag("tonight-hero-wake").assertTextEquals("07:30")
        tag("tonight-hero-off").assertTextContains("07:50", substring = true)
        tag("stage-select-5").assertIsSelected()
        assertEquals(ready, frame())
        assertEquals(expanded, tag("tonight-card").getUnclippedBoundsInRoot())
        tag("feedback-bubble").assertDoesNotExist()
        assertEquals(recap, tag("weekly-recap-toggle").assertIsDisplayed().fetchSemanticsNode().boundsInRoot)
        ui.capture("phone-later")
        val confirmed = repo.activeNight.value
        val generation = repo.runtime.value.generation
        tap("programme-changes")
        tag("programme-change").assertIsDisplayed()
        ui.capture("phone-details")
        tap("programme-rehearse")
        tap("rehearse-jump-1")
        tag("rehearse-output").assertTextContains("07:10", substring = true).assertTextContains("0%", substring = true)
        tag("rehearse-next").assertTextContains("07:30", substring = true)
        ui.capture("phone-rehearse")
        tap("rehearse-next-false")
        tag("rehearse-output").assertTextContains("07:30", substring = true).assertTextContains("40%", substring = true)
        tap("rehearse-jump-3")
        tag("rehearse-output").assertTextContains("07:50", substring = true)
        repeat(2) { tag("programme-close").performClick() }
        tap("stage-select-5")
        tag("stage-breakdown").assertDoesNotExist()
        assertEquals(ready, frame())
        assertEquals(confirmed, repo.activeNight.value)
        assertEquals(generation, repo.runtime.value.generation)
        assertEquals(original, repo.profiles.value)
    }
}
