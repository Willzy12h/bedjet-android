package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.Presets
import io.github.willzy12h.nocturne.core.store.NightRecord
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A screenshot at a scroll boundary can expose a sliver of a button. Reach it
 * through that same viewport, then measure the complete Android touch target. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class MotionReachabilityTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 411, 1f)
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private fun check(tag: String) = ui.checkControl(c.onNodeWithTag(tag), tag).assertHasClickAction()

    @Test fun sixSavedStepsFitExactlyWithoutAThreePixelScroll() {
        editSummer(ui)
        val row = c.onNodeWithTag("night-curve").fetchSemanticsNode()
        // This viewport gives 1,149 pixels for six slots. They cannot all round up to 192.
        assertEquals(0f, row.config[SemanticsProperties.HorizontalScrollAxisRange].maxValue(), 0f)
        val widths = (1..6).map { c.onNodeWithTag("saved-select-$it").fetchSemanticsNode().size.width }
        assertEquals(row.boundsInRoot.width, widths.sum().toFloat(), 0f)
        assertTrue(widths.max() - widths.min() <= 1)
        c.onNodeWithTag("saved-select-6").performTouchInput { click() }.assertIsSelected()
    }

    @Test fun longSavedProgrammesStillScrollToBothEndsWithoutShrinkingTheTargets() {
        val summer = Presets.summerCool
        val stages = List(5) { summer.start.first().copy(minutes = 6, fanPercent = 70 - 5 * it) }
        c.runOnUiThread { runBlocking { ui.graph.repository.saveProfile(summer.copy(start = stages)) } }
        editSummer(ui)
        val row = c.onNodeWithTag("night-curve").fetchSemanticsNode()
        assertTrue(row.config[SemanticsProperties.HorizontalScrollAxisRange].maxValue() > 0f)
        for (index in listOf(10, 1)) {
            check("saved-select-$index").performTouchInput { click() }
            ui.renderPendingFrames()
            c.onNodeWithTag("saved-select-$index").assertIsSelected()
        }
    }

    @Test fun savedTemperatureAndFanStayAlignedAcrossTheFahrenheitBoundary() = checkStageText(ui)

    @Test fun partiallyShownPaletteOptionsAndHistoryCanFullyScrollIntoView() {
        val end = ui.graph.now().withHour(7).withMinute(0)
        c.runOnUiThread {
            runBlocking {
                ui.graph.repository.addRecord(NightRecord("motion-history", "p", "October night",
                    end.minusHours(7).toString(), end.toString(), false))
            }
        }
        ui.tab("Settings")
        check("settings-page-night")
        c.openSettingsPage("appearance")
        check("night-palette-AUTUMN_RUST")
        check("day-palette-PLUM")
        c.backSettingsPage()
        c.openSettingsPage("sleep")
        val list = c.onNodeWithTag("sleep-list")
        list.performScrollToKey("nights")
        check("sleep-older")
        check("sleep-newer")
        list.performScrollToKey("history")
        check("sleep-history-row")
        val record = (hasAnyAncestor(hasTestTag("sleep-section-history")) and hasClickAction()
            and hasText("October night", substring = true))
        ui.checkControl(c.onNode(record), "Recorded night")
    }

    @Test fun allProfilesAndRemoteTilesRemainReachableAcrossTheViewportBoundary() {
        ui.tab("Profiles")
        val list = c.onNode(hasScrollToKeyAction())
        for (profile in ui.graph.repository.profiles.value) {
            list.performScrollToKey(profile.id)
            check("profile-open-${profile.id}")
            if (profile.id == ui.graph.repository.tonightsProfile()?.id)
                c.onNodeWithTag("profile-use-${profile.id}").assertDoesNotExist()
            else check("profile-use-${profile.id}")
            check("profile-edit-${profile.id}")
        }
        list.performScrollToNode(hasText(ui.s(R.string.cooldown_offer_title)))
        check("cooldown-choice-preset-spring-autumn")
        ui.tab("Remote")
        for (mode in listOf("TURBO", "HEAT", "EXTENDED_HEAT", "COOL", "DRY", "STANDBY")) {
            check("remote-mode-$mode")
        }
        check("remote-saved-presets")
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
class MotionStageLargeTextTest {
    private val ui = LargeTextActivityFixture(FixtureLook.DAYLIGHT)
    @get:Rule val rules = ui.rules

    @Test fun enlargedLabelsAndUnitsStayWholeOnANarrowScreen() = checkStageText(ui)
}

private fun editSummer(ui: LargeTextActivityFixture) {
    val c = ui.compose
    ui.tab("Profiles")
    c.onNode(hasScrollToKeyAction()).performScrollToKey(Presets.summerCool.id)
    c.onNodeWithTag("profile-edit-${Presets.summerCool.id}").performScrollTo().performClick()
    ui.renderPendingFrames()
    c.onNodeWithTag("night-curve").performScrollTo()
}

private fun checkStageText(ui: LargeTextActivityFixture) {
    val c = ui.compose
    c.runOnUiThread { runBlocking { ui.graph.repository.updateSettings { it.copy(fahrenheit = true) } } }
    editSummer(ui)
    c.onNodeWithTag("saved-select-5").performScrollTo().performTouchInput { click() }
    ui.renderPendingFrames()
    val temperature = c.onNodeWithTag("saved-temp")
    val fan = c.onNodeWithTag("saved-fan")
    temperature.performScrollTo()
    ui.renderPendingFrames()
    val track = temperature.getUnclippedBoundsInRoot()
    val lower = fan.getUnclippedBoundsInRoot()
    assertEquals(track.left, lower.left)
    assertEquals(track.right, lower.right)
    fun singleLine(text: String) {
        val results = mutableListOf<TextLayoutResult>()
        c.onNode(hasText(text) and hasAnyAncestor(hasTestTag("saved-controls")), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        assertEquals(text, 1, layout.lineCount)
        ui.assertLinesFit(layout, text)
    }
    for (step in listOf(75, 76)) {
        temperature.performSemanticsAction(SemanticsActions.SetProgress) { it(step.toFloat()) }
        ui.renderPendingFrames()
        ui.capture("saved-heat-$step")
        assertEquals(track, temperature.getUnclippedBoundsInRoot())
        assertEquals(lower, fan.getUnclippedBoundsInRoot())
        singleLine(Format.temp(step, true))
    }
    singleLine(ui.s(R.string.parity_temperature))
    singleLine(ui.s(R.string.quick_sequence_fan))
}
