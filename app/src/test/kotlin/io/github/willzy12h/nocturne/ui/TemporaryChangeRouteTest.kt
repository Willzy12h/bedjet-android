package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.night.NightActions
import io.github.willzy12h.nocturne.night.OutcomeKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class TemporaryChangeRouteTest {
    private val start = ZonedDateTime.parse("2026-10-23T23:50:00Z")
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 411, 1f) { fixture, _ ->
        fixture.graph.clock = Clock.fixed(start.toInstant(), start.zone)
        runBlocking {
            val result = fixture.graph.actions.execute(fixture.graph.actions.capture(NightActions.Command.START_NIGHT))
            assertEquals(result.message, OutcomeKind.CONFIRMED, result.kind)
        }
    }
    @get:Rule val rules = ui.rules

    @Test fun theRemoteTimerSlotReturnsToTheRunningProgrammeWithoutSendingACommand() {
        val night = requireNotNull(ui.graph.repository.activeNight.value)
        val generation = ui.graph.repository.runtime.value.generation
        ui.tab("Remote")
        ui.compose.onNodeWithTag("remote-timer").assertDoesNotExist()
        ui.compose.onNodeWithTag("remote-view-programme").performScrollTo().assertIsEnabled().performClick()
        ui.compose.onNodeWithTag("tonight-end-night").assertIsDisplayed()
        ui.compose.onNodeWithTag("night-bar").assertIsDisplayed()
        assertEquals(night, ui.graph.repository.activeNight.value)
        assertEquals(generation, ui.graph.repository.runtime.value.generation)
    }

    @Test fun customiseHeatForSeventeenMinutesThenResumeAtTheOriginalWake() {
        val repo = ui.graph.repository
        val before = requireNotNull(repo.activeNight.value)
        val preset = repo.settings.value.quickDefaults
        val c = ui.compose
        c.onNodeWithTag("temporary-change-open").performScrollTo().performClick()
        c.onNodeWithTag("temporary-change-mode-HEAT").performScrollTo().performClick()
        for ((id, target) in listOf("temperature" to 68f, "fan" to 65f, "minutes" to 17f)) {
            c.onNodeWithTag("temporary-$id").performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { org.junit.Assert.assertTrue(it(target)) }
            assertEquals(before, repo.activeNight.value)
        }
        c.onNodeWithTag("temporary-change-mode-HEAT").assertIsSelected()
        val expected = ui.s(R.string.temporary_return, Format.dayClock(start.plusMinutes(17)), Format.dayClock(before.wakeAt))
        c.onNodeWithText(expected).performScrollTo().assertIsDisplayed()
        c.onNodeWithText(ui.s(R.string.temporary_review_change)).performClick()
        assertEquals(before, repo.activeNight.value)
        c.onNodeWithText(expected).assertExists()
        c.onNode(hasText(ui.s(R.string.temporary_confirm)) and hasClickAction()).performClick()
        ui.waitUntil { repo.activeNight.value?.temporary != null && !ui.model.busy.value }
        val applied = requireNotNull(repo.activeNight.value)
        val change = requireNotNull(applied.applied.plan()).steps.first()
        assertEquals(Block.TEMPORARY, change.block)
        assertEquals(Mode.HEAT, change.step.mode)
        assertEquals(68, change.step.temperature)
        assertEquals(12, change.step.fanStep)
        assertEquals(start.plusMinutes(17), change.endsAt)
        assertEquals(before.wakeAt, applied.wakeAt)
        assertEquals(before.endsAt, applied.endsAt)
        assertEquals(preset, repo.settings.value.quickDefaults)
    }

    @Test fun reviewingThirtyMinutesAcrossMidnightThenCancellingPreservesTheProgramme() {
        val night = requireNotNull(ui.graph.repository.activeNight.value)
        ui.tab("Remote")
        ui.compose.onNodeWithTag("temporary-change-open").performScrollTo().performClick()
        ui.compose.onNodeWithTag("temporary-change-minutes-30").performScrollTo().performClick()
        val expected = ui.s(R.string.temporary_return, Format.dayClock(start.plusMinutes(30)), Format.dayClock(night.wakeAt))
        ui.compose.onNodeWithText(expected).assertExists()
        ui.compose.onNodeWithText(ui.s(R.string.temporary_review_change)).performClick()
        ui.compose.onNodeWithText(expected).assertExists()
        assertEquals(night, ui.graph.repository.activeNight.value)
        ui.compose.onNode(hasAnyAncestor(isDialog()) and hasText(ui.s(R.string.feature_cancel))).performClick()
        assertEquals(night, ui.graph.repository.activeNight.value)
    }
}
