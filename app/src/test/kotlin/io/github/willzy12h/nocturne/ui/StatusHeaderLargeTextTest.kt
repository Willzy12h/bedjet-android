package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h891dp-notnight-xhdpi")
class StatusHeaderLargeTextTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, widthDp = 320, fontScale = 2f) { fixture, _ ->
        runBlocking { fixture.graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = null) } }
    }
    @get:Rule val rules = ui.rules

    @Test fun unavailableTemperaturesRemainReadableAndTheReportIsReachable() {
        assertNull(ui.model.status.value)
        val readings = ui.compose.onNodeWithTag("header-readings")
        ui.checkControl(readings, "Temperature report", scroll = false)
        readings.assertContentDescriptionEquals(ui.s(io.github.willzy12h.nocturne.R.string.bedside_readings_unavailable))
            .performClick()
        ui.compose.onNodeWithText(ui.s(io.github.willzy12h.nocturne.R.string.remote_device_report)).assertIsDisplayed()
    }
}
