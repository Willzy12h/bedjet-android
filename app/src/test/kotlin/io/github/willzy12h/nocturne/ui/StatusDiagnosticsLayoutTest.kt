package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.DemoBedJet
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A new sensor value must not move the diagnostics button out from under a user's finger. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h891dp-notnight-xhdpi")
class StatusDiagnosticsLayoutTest {
    private val bed = DemoBedJet()
    private val ui = LargeTextActivityFixture(FixtureLook.SIMPLE_MIDNIGHT, linkOverride = bed) { _, _ ->
        runBlocking { bed.connect() }
    }
    @get:Rule val rules = ui.rules

    @Test fun aHalfDegreeUpdateKeepsExportVisibleWithoutASecondScroll() {
        val c = ui.compose
        c.onNodeWithTag("header-readings").performTouchInput { click() }
        val air = c.onNodeWithTag("remote-details-temperature", useUnmergedTree = true)
        val export = ui.s(R.string.settings_diagnostics_export)
        ui.checkLayout(air, "Before sensor update").assertTextEquals(Format.temp(46, false))
        fun readingLines(): Int {
            val layouts = mutableListOf<TextLayoutResult>()
            air.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            return layouts.single().lineCount
        }
        assertEquals(1, readingLines())
        val original = ui.control(export).fetchSemanticsNode().boundsInRoot
        c.runOnUiThread { bed.tick() } // Initial 23 °C drifts toward room temperature, 22.5 °C.
        ui.waitUntil {
            air.fetchSemanticsNode().config[SemanticsProperties.Text].single().text == Format.temp(45, false)
        }
        ui.renderPendingFrames()
        assertEquals(1, readingLines())
        val button = ui.control(export, scroll = false)
        assertEquals(original, button.fetchSemanticsNode().boundsInRoot)
        button.performTouchInput { click() }
        ui.waitUntil { c.onAllNodesWithTag("diagnostics-preview-content").fetchSemanticsNodes().size == 1 }
    }
}
