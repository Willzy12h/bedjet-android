package io.github.willzy12h.nocturne.ui

import android.view.ViewConfiguration
import androidx.compose.ui.test.*
import androidx.test.platform.app.InstrumentationRegistry
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.widget.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class WidgetEditorFlowTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 411, 1f)
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private fun tag(id: String) = c.onNodeWithTag(id)
    private fun bounds(id: String) = tag(id).fetchSemanticsNode().boundsInRoot
    private fun tap(id: String) {
        val item = tag(id)
        if (!item.isDisplayed()) item.performScrollTo()
        item.assertIsDisplayed().performTouchInput { click() }
    }

    @Test fun aLargerPreviewLeavesTheOptionsInPlaceAndBothSwapGesturesAreInert() {
        val graph = ui.graph
        val before = graph.link.status.value
        val realDefaults = WidgetDraft.defaults(c.activity)
        ui.tab("Settings")
        c.openSettingsPage("widgets")
        tap("widget-rows-3")
        val frame = bounds("widget-frame")
        val chips = bounds("widget-rows-3")
        val compact = bounds("widget-face")
        tap("widget-rows-5")
        assertEquals(frame, bounds("widget-frame"))
        assertEquals(chips, bounds("widget-rows-3"))
        assertTrue(bounds("widget-face").height > compact.height)
        tap("widget-state-NIGHT")
        tag("sample-size").assertTextEquals("4 × 5")
        val programme = bounds("widget-preview-programme")
        assertTrue(bounds("widget-preview-header").bottom <= programme.top)
        assertTrue(programme.bottom <= bounds("widget-preview-fan").top)
        ui.capture("full-night-widget")
        tap("widget-section-BUTTONS")
        val topRight = bounds("widget-sample-COOL")
        val off = bounds("widget-sample-OFF")
        assertTrue(topRight.height / c.density.density >= 48f)
        assertTrue(off.height / c.density.density >= 48f)
        tag("widget-sample-OFF").performTouchInput {
            down(center)
            advanceEventTime(ViewConfiguration.getLongPressTimeout().toLong() + 50)
            moveBy(topRight.center - off.center)
            advanceEventTime(30)
            up()
        }
        ui.renderPendingFrames()
        assertEquals(topRight, bounds("widget-sample-OFF"))
        assertEquals(frame, bounds("widget-frame"))
        tap("widget-sample-COOL")
        tap("widget-sample-HEAT")
        assertEquals(topRight, bounds("widget-sample-OFF"))
        assertEquals(off, bounds("widget-sample-HEAT"))
        ui.capture("swapped-off")
        tap("widget-section-STYLE")
        tap("widget-skin-LIGHT")
        tap("controls-save")
        assertEquals(realDefaults, WidgetDraft.defaults(c.activity))
        val stored = WidgetDraft.defaults(c.activity, demo = true)
        assertEquals(WidgetSkin.LIGHT, stored.skin)
        assertEquals(PRESET_OFF, stored.buttons[2])
        assertEquals("HEAT", stored.buttons.last())
        tap("settings-back")
        c.openSettingsPage("widgets")
        tap("widget-state-NIGHT")
        assertEquals(topRight, bounds("widget-sample-OFF"))
        ui.capture("saved-light-widget")
        assertEquals(before, graph.link.status.value)
        assertNull(graph.repository.activeNight.value)
    }

    @Test fun cancellingChangesAndOpeningRemoteCannotStartAnActionOrRedirectBackToTonight() {
        val graph = ui.graph
        val saved = WidgetDraft.defaults(c.activity, demo = true)
        val before = graph.link.status.value
        ui.tab("Settings")
        c.openSettingsPage("widgets")
        tap("widget-rows-5")
        tap("settings-back")
        c.onNodeWithText(ui.s(R.string.widget_editor_discard_yes)).performClick()
        assertEquals(saved, WidgetDraft.defaults(c.activity, demo = true))
        val activity = c.activity
        val launch = activity.intent
        fun open(remote: Boolean) {
            val intent = widgetSection(activity, remote)
            c.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, intent) }
            ui.renderPendingFrames()
        }
        try {
            open(true)
            tag("remote-landscape").assertExists()
            tag("lake-brand").performClick()
            tag("remote-landscape").assertExists()
            open(false)
            tag("tonight-hero").assertExists()
            assertEquals(before, graph.link.status.value)
            assertNull(graph.repository.activeNight.value)
        } finally {
            // ActivityScenario tracks the original intent to close its activity after this test.
            c.runOnUiThread { activity.intent = launch }
        }
    }
}
