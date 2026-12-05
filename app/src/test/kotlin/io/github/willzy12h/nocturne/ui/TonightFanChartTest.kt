package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.plan.PlannedStep
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.ProgramStep
import io.github.willzy12h.nocturne.core.store.Palette
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class TonightFanChartTest {
    @Test fun fanControlsHeightWhileDurationAndModeRemainIndependent() {
        val start = ZonedDateTime.parse("2026-11-20T00:00Z")
        fun step(mode: Mode, fan: Int, offset: Long, minutes: Int) = PlannedStep(Block.MIDDLE,
            ProgramStep(mode, fan / 5 - 1, 60, 0, minutes), start.plusMinutes(offset), minutes)
        val plan = Plan(start, start.plusMinutes(100), listOf(step(Mode.COOL, 70, 0, 30),
            step(Mode.COOL, 25, 30, 40), step(Mode.HEAT, 25, 70, 20), step(Mode.WAIT, 100, 90, 10)))
        for (palette in Palette.entries) {
            val bars = tonightBarSegments(plan, palette.tokens)
            assertEquals(listOf(30L, 40L, 20L, 10L), bars.map { it.minutes })
            assertEquals(.7f, bars[0].heightFraction, .001f)
            assertEquals(.25f, bars[1].heightFraction, .001f)
            assertEquals(bars[1].heightFraction, bars[2].heightFraction)
            assertNotEquals(bars[1].colour, bars[2].colour)
            assertEquals(0f, bars[3].heightFraction, 0f)
        }
    }

    @Test fun aTemporaryStepSeparatesTwoMiddleGroupsAndAReportHighlightsOnlyOne() {
        val start = ZonedDateTime.parse("2026-11-20T00:00Z")
        val blocks = listOf(Block.START, Block.MIDDLE, Block.MIDDLE, Block.TEMPORARY, Block.MIDDLE, Block.AFTER_WAKE)
        val plan = Plan(start, start.plusMinutes(5), blocks.mapIndexed { index, block ->
            PlannedStep(block, ProgramStep(Mode.COOL, index, 44, 0, 1), start.plusMinutes(index.toLong()), 1)
        })
        val groups = fanStages(tonightBarSegments(plan, Palette.MIDNIGHT_INK.tokens))
        assertEquals(listOf(1L, 2L, 1L, 1L, 1L), groups.map { it.minutes })
        assertEquals(listOf(false, true, false, false, false), groups.map { it.contains(2) })
        assertTrue(groups.none { it.contains(null) })
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class TonightFanChartSemanticsTest : ComposeActivityFixture() {
    @Test fun legendAndSpokenChartLoseTheActiveLabelWhenEvidenceIsCleared() {
        val at = ZonedDateTime.parse("2026-12-05T02:00Z")
        val plan = Plan(at, at.plusHours(1), listOf(
            PlannedStep(Block.MIDDLE, ProgramStep(Mode.COOL, 4, 44, 0, 45), at, 45),
            PlannedStep(Block.WAKE, ProgramStep(Mode.WAIT, 19, 44, 0, 15), at.plusMinutes(45), 15),
        ))
        val active = androidx.compose.runtime.mutableStateOf<Int?>(0)
        setContent { NocturneTheme { NightBar(plan, active.value) } }
        compose.onNodeWithText("Active · ", substring = true).assertExists()
        compose.onNodeWithContentDescription("25% fan", substring = true).assertExists()
        compose.onNodeWithContentDescription("0% fan", substring = true).assertExists()
        compose.runOnIdle { active.value = null }
        compose.onNodeWithText("Active · ", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Active · ", substring = true).assertDoesNotExist()
    }
}
