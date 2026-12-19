package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.NapProgramme
import io.github.willzy12h.nocturne.core.plan.Phase
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.night.ScheduledNap
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Follow a scheduled nap from Tonight into the editor and back through the persisted job. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class MotionNapTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 390, 1f) { f, _ -> lakeProgramme(f) }
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private val repo get() = ui.graph.repository
    private fun tag(id: String) = c.onNodeWithTag(id)
    private fun tap(id: String, scroll: Boolean = true) {
        val node = tag(id)
        if (scroll) node.performScrollTo()
        node.assertIsEnabled().performClick()
        ui.renderPendingFrames()
    }
    private fun set(id: String, value: Int) {
        tag(id).performScrollTo().assertIsEnabled().performSemanticsAction(SemanticsActions.SetProgress) {
            assertTrue(it(value.toFloat()))
        }
        ui.renderPendingFrames()
        assertEquals(value.toFloat(), progress(id), 0f)
    }
    private fun progress(id: String) = tag(id).fetchSemanticsNode()
        .config[SemanticsProperties.ProgressBarRangeInfo].current
    private fun pending() = ScheduledNap.pending(ui.graph)

    @Test fun savingADefaultMarksTheHeaderOnceAndNeverStartsANap() {
        val logo = tag("lake-brand").getUnclippedBoundsInRoot()
        fun saved() = c.onNodeWithTag("setting-saved", useUnmergedTree = true)
        tap("quick-nap-options")
        saved().assertDoesNotExist()
        tag("nap-custom-duration").performScrollTo().performTextReplacement("75")
        tap("nap-save-default")
        ui.waitUntil { repo.settings.value.napPreset.durationMinutes == 75 }
        ui.renderPendingFrames()
        saved().assertIsDisplayed()
        assertEquals(logo, tag("lake-brand").getUnclippedBoundsInRoot())
        ui.capture("nap-default-saved")
        c.mainClock.advanceTimeBy(1300)
        saved().assertDoesNotExist()
        tap("quick-nap-options")
        tag("nap-custom-duration").assertTextContains("75")
        tap("nap-save-default")
        ui.renderPendingFrames()
        saved().assertDoesNotExist()
        assertNull(repo.activeNight.value)
        assertNull(pending())
    }

    @Test fun oneOffHeatSkipAndCoolingSurviveReopeningAndCancelLeavesThePresetAlone() {
        val saved = repo.settings.value.napPreset
        tap("quick-nap-schedule")
        tag("nap-custom-duration").performScrollTo().performTextReplacement("85")
        tag("nap-save-default").assertDoesNotExist()
        tap("nap-edit-stages")
        c.onNodeWithText(ui.s(R.string.motion_nap_edit_steps)).assertIsDisplayed()
        c.onNodeWithText(ui.s(R.string.nap_editor_title)).assertDoesNotExist()
        tap("nap-select-2")
        set("nap-temp", 70)
        set("nap-fan", 65)
        fun geometry() = listOf("nap-controls", "nap-fan", "nap-add", "nap-advanced").map {
            tag(it).getUnclippedBoundsInRoot()
        }
        val original = geometry()
        set("nap-fan", 0)
        assertEquals(original, geometry())
        tag("nap-restore").assertTextContains("65%", substring = true)
        tap("nap-select-4")
        tag("nap-fan").assertDoesNotExist()
        tag("nap-restore").assertDoesNotExist()
        tap("nap-select-2")
        assertEquals(0f, progress("nap-fan"), 0f)
        ui.capture("scheduled-skip")
        tap("save-nap-preset", false)
        tap("nap-cool-15")
        set("nap-cool-temp", 48)
        set("nap-cool-fan", 55)
        ui.capture("scheduled-cooling")
        tap("nap-save-plan", false)
        ui.waitUntil { pending() != null }
        val first = requireNotNull(pending())
        val start = ZonedDateTime.parse(first.start)
        assertEquals(start.plusMinutes(85), ZonedDateTime.parse(first.end))
        assertEquals(start.plusMinutes(100), first.off)
        val snapshot = requireNotNull(first.programme)
        assertEquals(Phase(Mode.COOL, 48, 55, 15), snapshot.cooling)
        assertEquals(Phase(Mode.HEAT, 70, 65, 20), snapshot.opening[1])
        assertEquals(setOf(1), snapshot.skippedOpenings)
        assertEquals(Mode.WAIT, NapProgramme.plan(snapshot, start).steps[1].step.mode)
        assertEquals(saved, repo.settings.value.napPreset)
        assertNull(repo.activeNight.value)

        c.activityRule.scenario.recreate()
        ui.renderPendingFrames()
        tap("quick-nap-options")
        tag("nap-custom-duration").assertTextContains("85")
        tag("nap-cool-15").assertIsSelected()
        assertEquals(48f, progress("nap-cool-temp"), 0f)
        assertEquals(55f, progress("nap-cool-fan"), 0f)
        tap("nap-edit-stages")
        tap("nap-select-2")
        tap("nap-restore")
        assertEquals(70f, progress("nap-temp"), 0f)
        assertEquals(65f, progress("nap-fan"), 0f)
        tap("save-nap-preset", false)
        tap("nap-save-plan", false)
        ui.waitUntil { pending()?.let { it.id != first.id } == true }
        val second = requireNotNull(pending())
        assertEquals(first.off, second.off)
        assertEquals(snapshot.copy(skippedOpenings = emptySet()), second.programme)
        ScheduledNap.cancel(ui.graph, first.id)
        assertEquals(second, pending())
        c.onNodeWithText(ui.s(R.string.nap_cancel_schedule)).performScrollTo().performClick()
        ui.waitUntil { pending() == null }
        tag("quick-nap-schedule").assertExists()
        assertNull(repo.activeNight.value)
        assertEquals(saved, repo.settings.value.napPreset)
    }
}
