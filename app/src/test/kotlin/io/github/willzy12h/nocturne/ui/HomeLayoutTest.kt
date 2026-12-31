package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import io.github.willzy12h.nocturne.R
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class HomeLayoutTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, widthDp = 411, fontScale = 1f)
    @get:Rule val rules = ui.rules

    @Test fun nightStartPrecedesQuickNap() {
        val start = ui.compose.onNode(hasText(ui.s(R.string.tonight_start_now)) and hasClickAction())
        val quick = ui.compose.onNodeWithTag("quick-nap-start")
        val startBounds = start.getUnclippedBoundsInRoot()
        val quickBounds = quick.getUnclippedBoundsInRoot()
        assertTrue("Tonight's Start should precede Quick nap", startBounds.bottom < quickBounds.top)
    }

    @Test fun liveTemperatureIsCompactWithTheWakeAndOffTimesTogether() {
        ui.waitUntil { ui.model.hasLiveStatus.value && ui.model.status.value != null }
        ui.compose.onNodeWithTag("header-readings").assertIsDisplayed().assertHasClickAction()
        val wakeLayouts = mutableListOf<TextLayoutResult>()
        ui.compose.onNodeWithTag("tonight-hero-wake").performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            it(wakeLayouts)
        }
        assertEquals(16f, wakeLayouts.single().layoutInput.style.fontSize.value, .01f)
        val wake = ui.compose.onNodeWithTag("tonight-hero-wake").getUnclippedBoundsInRoot()
        val plan = requireNotNull(ui.model.startPreview(requireNotNull(ui.graph.repository.tonightsProfile())).plan)
        val finish = ui.compose.onNodeWithTag("tonight-hero-off")
        if (plan.airflowWake().isEqual(plan.end)) {
            val label = ui.compose.onNodeWithText(ui.s(io.github.willzy12h.nocturne.R.string.review_wake_end))
                .assertIsDisplayed().getUnclippedBoundsInRoot()
            finish.assertDoesNotExist()
            ui.compose.onNodeWithTag("tonight-hero-wake").assertTextEquals(Format.clock(plan.end))
            assertTrue(label.right <= wake.left && label.top < wake.bottom && wake.top < label.bottom)
        } else {
            val off = finish.assertTextContains(Format.clock(plan.end), substring = true).getUnclippedBoundsInRoot()
            assertTrue(wake.right <= off.left && wake.top < off.bottom && off.top < wake.bottom)
        }
    }
}
