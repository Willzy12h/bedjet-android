package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.test.*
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
