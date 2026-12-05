package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NarrowControlTypographyTest {
    private val ui = U06Fixture(U06Look.MIDNIGHT, widthDp = 320, fontScale = 2f)
    @get:Rule val rules = ui.rules

    private fun assertWholeWords(parent: String, text: String) {
        val results = mutableListOf<TextLayoutResult>()
        ui.compose.onNode(hasAnyAncestor(hasTestTag(parent)) and hasText(text), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
        val layout = results.single()
        assertFalse("Clipped text in $parent: $text", layout.hasVisualOverflow)
        Regex("\\S+").findAll(text).forEach { word ->
            assertEquals("Split word in $parent: ${word.value}", layout.getLineForOffset(word.range.first),
                layout.getLineForOffset(word.range.last))
        }
    }

    @Test fun profileTimesKeepTheirDigitsTogetherAlongsideEveryWeeklyAssignment() {
        ui.tab("Profiles")
        val profiles = ui.graph.repository.profiles.value
        assertTrue(profiles.isNotEmpty())
        for (profile in profiles) {
            ui.compose.onNode(hasScrollToKeyAction()).performScrollToKey(profile.id)
            val times = ui.s(R.string.parity_profile_times, Format.clockOfDay(profile.bedtimeMinute),
                Format.clock(ui.model.wakePreview(profile).time))
            assertWholeWords("profile-card-${profile.id}", times)
        }
    }

    @Test fun remoteModesAndTemperatureUnitsStayTogetherInBothScales() {
        ui.tab("Remote")
        val modes = listOf(Mode.TURBO, Mode.HEAT, Mode.EXTENDED_HEAT, Mode.COOL, Mode.DRY, Mode.STANDBY)
        for (fahrenheit in listOf(false, true)) {
            ui.compose.runOnIdle { runBlocking { ui.graph.repository.updateSettings { it.copy(fahrenheit = fahrenheit) } } }
            for (mode in modes) {
                val tile = "remote-mode-${mode.name}"
                ui.compose.onNodeWithTag(tile).performScrollTo().assertIsDisplayed()
                assertWholeWords(tile, ui.s(Format.modeNameRes(mode)))
                if (mode.usesFan) assertWholeWords(tile,
                    ui.s(R.string.ux_mode_max, Format.temp(mode.temperatureRange.last, fahrenheit)))
            }
        }
    }
}
