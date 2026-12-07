package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.QuickPreset
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.widget.editPresetsIntent
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import androidx.test.platform.app.InstrumentationRegistry
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class CustomPresetEditorTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, widthDp = 411, fontScale = 1f)
    @get:Rule val rules = ui.rules

    @Test fun createsReordersEditsAndDeletesNamedSequence() {
        ui.tab("Remote")
        ui.compose.onNodeWithTag("remote-saved-presets").performScrollTo().performClick()
        fun click(label: String) { ui.compose.onNodeWithText(label).performScrollTo().performClick() }
        click("Try Turbo then cool")
        click("Add step")
        ui.compose.onNodeWithTag("custom-mode-WAIT").performScrollTo().performClick()
        click("Move up")
        ui.compose.onNodeWithTag("custom-preset-minutes").performScrollTo().performTextReplacement("12")
        click("Save preset")
        ui.waitUntil { ui.model.settings.value.customPresets.size == 1 }
        val saved = ui.model.settings.value.customPresets.single()
        assertEquals(listOf(Mode.TURBO, Mode.WAIT, Mode.COOL), saved.steps.map { it.mode })
        assertEquals(12, saved.steps[1].minutes)
        click("Edit Turbo then cool")
        ui.compose.onNodeWithTag("custom-preset-step-2").performScrollTo().performClick()
        ui.compose.onNodeWithTag("custom-preset-temp").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(23f) }
        ui.compose.onNodeWithTag("custom-preset-fan").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        click("Save preset")
        ui.waitUntil { ui.model.settings.value.customPresets.single().steps.last().fanPercent == 0 }
        assertEquals(46, ui.model.settings.value.customPresets.single().steps.last().temperature)
        click("Edit Turbo then cool")
        click("Delete preset")
        ui.compose.onNodeWithTag("confirm-delete-custom-preset").performClick()
        ui.waitUntil { ui.model.settings.value.customPresets.isEmpty() }
    }

    @Test fun openingAWidgetReviewsTheCurrentSequenceAndDoesNotStartIt() {
        val preset = QuickPreset("quiet", "Quiet cool-down", listOf(QuickPreset.defaultStep(Mode.COOL)))
        val graph = ui.graph
        ui.compose.runOnUiThread {
            runBlocking { graph.repository.updateSettings { it.copy(customPresets = listOf(preset.copy(name = "Gentle cool-down"))) } }
        }
        val activity = ui.compose.activity
        val launchIntent = activity.intent
        fun openWidget() {
            val widgetIntent = editPresetsIntent(activity, preset.id)
            ui.compose.runOnUiThread {
                InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(activity, widgetIntent)
            }
        }
        try {
            openWidget()
            ui.compose.onNodeWithText(ui.s(R.string.widget_review_title)).assertIsDisplayed()
            ui.compose.onNodeWithText("Gentle cool-down").assertIsDisplayed()
            ui.compose.onNodeWithText("Quiet cool-down").assertDoesNotExist()
            assertNull(graph.repository.activeNight.value)
            ui.compose.closeSavedPresets()

            ui.compose.runOnUiThread {
                runBlocking { graph.repository.updateSettings { it.copy(customPresets = emptyList()) } }
            }
            openWidget()
            ui.compose.onNodeWithText(ui.s(R.string.widget_preset_unavailable)).assertIsDisplayed()
            ui.compose.onNodeWithText(ui.s(R.string.quick_sequence_run, "Gentle cool-down")).assertDoesNotExist()
            assertNull(graph.repository.activeNight.value)
        } finally {
            // ActivityScenario identifies its activity by the original launch intent during teardown.
            ui.compose.runOnUiThread { activity.intent = launchIntent }
        }
    }
}
