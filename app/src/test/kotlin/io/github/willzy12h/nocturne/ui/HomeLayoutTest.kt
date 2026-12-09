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

    @Test fun liveTemperatureIsCompactAndTheWakeTimeLeads() {
        ui.waitUntil { ui.model.hasLiveStatus.value && ui.model.status.value != null }
        ui.compose.onNodeWithTag("header-readings").assertIsDisplayed().assertHasClickAction()
        val wakeLayouts = mutableListOf<TextLayoutResult>()
        ui.compose.onNodeWithTag("tonight-hero-wake").performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            it(wakeLayouts)
        }
        assertEquals(36f, wakeLayouts.single().layoutInput.style.fontSize.value, .01f)
    }
}
