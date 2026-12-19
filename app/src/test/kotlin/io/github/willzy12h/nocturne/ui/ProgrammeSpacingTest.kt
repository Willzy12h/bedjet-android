package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import io.github.willzy12h.nocturne.ShadowPhoneClock
import io.github.willzy12h.nocturne.core.plan.Presets
import io.github.willzy12h.nocturne.core.plan.WakeSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Use the real profile chooser and the compiler, including the seven-step Winter Warm plan. */
abstract class ProgrammeSpacing(private val width: Int, private val scale: Float, private val imperial: Boolean) {
    private val profiles = Presets.all.map { it.copy(wakeSource = WakeSource(false, 435)) }
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, width, scale) { f, _ ->
        val repo = f.graph.repository
        runBlocking {
            profiles.forEach { profile ->
                val old = repo.profiles.value.singleOrNull { it.id == profile.id }
                repo.saveProfile(profile.copy(days = old?.days.orEmpty()))
            }
            repo.updateSettings { it.copy(targetDevice = "02:00:00:00:00:01", fahrenheit = imperial) }
        }
    }
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private fun tag(value: String) = c.onNodeWithTag(value)

    @Test fun changeProfileKeepsEachStepLegibleAndIndependentlySelectable() {
        val repo = ui.graph.repository
        val saved = repo.profiles.value
        val issues = mutableListOf<String>()
        val choices = if (scale == 1f) profiles else listOf(profiles[1], profiles.last())
        for (profile in choices) {
            tag("tonight-change").performScrollTo().performClick()
            tag("tonight-profile-list").performScrollToKey(profile.id)
            tag("tonight-choose-${profile.id}").performScrollTo().performClick()
            tag("tonight-picker-use").performClick()
            ui.waitUntil { repo.tonightsProfile()?.id == profile.id }
            c.waitForIdle()
            tag("tonight-profile-name").assertTextEquals(profile.name)
            val plan = requireNotNull(ui.model.startPreview(repo.tonightsProfile()!!).plan)
            val n = plan.steps.size
            val label = "${profile.name}, $width dp, $scale, $n steps"
            val graph = tag("night-bar")
            if (scale > 1f) graph.performScrollTo()
            val caption = ui.compose.activity.resources.getQuantityString(
                io.github.willzy12h.nocturne.R.plurals.stage_chart_caption, n, n)
            val captions = c.onAllNodes(hasText(caption) or hasContentDescription(caption), useUnmergedTree = true)
                .fetchSemanticsNodes().size
            val range = tag("tonight-content").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val visual = c.onAllNodesWithTag("tonight-stage-values").fetchSemanticsNodes().isNotEmpty()
            ui.capture("w$width-f$scale-${profile.id}")
            println("$label chart=${graph.getUnclippedBoundsInRoot()} inline=$visual caption=$captions overflow=${range.maxValue()}")
            if (captions != 1) issues += "$label has $captions chart captions"
            if (width >= 390 && scale == 1f && range.maxValue() > 1f) issues += "$label needs scrolling"
            val cells = plan.steps.indices.map { i -> tag("stage-select-${plan.firstStageNumber + i}") }
            val boxes = cells.map { it.assertHasClickAction().getUnclippedBoundsInRoot() }
            if (!visual) {
                if (scale == 1f && boxes.map { it.top }.distinct().size > 2)
                    issues += "$label unnecessarily wraps onto a third row"
                val chartBottom = graph.getUnclippedBoundsInRoot().bottom
                if (boxes.any { it.top < chartBottom }) issues += "$label draws a control over the chart"
            }
            boxes.forEachIndexed { i, r ->
                if ((r.right - r.left).value < 47.9f || (r.bottom - r.top).value < 47.9f) issues += "$label step $i is too small $r"
                for (s in boxes.drop(i + 1)) {
                    if (r.right > s.left && s.right > r.left && r.bottom > s.top && s.bottom > r.top)
                        issues += "$label steps overlap $r $s"
                }
            }
            val texts = c.onAllNodes(hasAnyAncestor(hasTestTag("tonight-card")) and
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
                .fetchSemanticsNodes()
            assertTrue("$label expected rendered labels", texts.isNotEmpty())
            c.runOnIdle {
                for (node in texts) {
                    val results = mutableListOf<TextLayoutResult>()
                    node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(results)
                    for (text in results) ui.assertLinesFit(text, "$label ${text.layoutInput.text}")
                }
            }
            if (scale > 1f) {
                cells[3].performScrollTo()
                ui.capture("larger-controls-${profile.id}")
            }
            val last = cells.last()
            last.performScrollTo().performTouchInput { click() }
            c.waitForIdle()
            last.assertIsSelected()
            last.performScrollTo().performClick()
            c.waitForIdle()
            last.assertIsNotSelected()
        }
        if (width == 411 || scale > 1f) {
            // A 12-hour display and duration-weighted plot have different width requirements.
            try {
                ShadowPhoneClock.twentyFourHour = false
                Format.followPhoneClock(c.activity)
                runBlocking { repo.updateSettings { it.copy(stageBarsByDuration = true) } }
                ui.renderPendingFrames()
                tag("night-bar").performScrollTo()
                ui.capture("proportional-12h-w$width")
                val strip = tag("night-bar").getUnclippedBoundsInRoot()
                val first = tag("stage-select-1").getUnclippedBoundsInRoot()
                val second = tag("stage-select-2").getUnclippedBoundsInRoot()
                assertTrue("The proportional buttons must stay inside the chart row",
                    first.top >= strip.top && first.bottom <= strip.bottom && second.top == first.top)
                assertTrue("Adjacent proportional buttons cannot overlap", first.right <= second.left)
                tag("stage-select-1").performScrollTo().performTouchInput { click() }.assertIsSelected()
            } finally {
                ShadowPhoneClock.twentyFourHour = true
                Format.followPhoneClock(c.activity)
            }
        }
        assertNull(repo.activeNight.value)
        assertEquals(saved, repo.profiles.value)
        assertTrue(issues.joinToString("\n"), issues.isEmpty())
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h819dp-xhdpi")
class ProgrammeSpacingReferenceTest : ProgrammeSpacing(411, 1f, false)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class ProgrammeSpacingMediumTest : ProgrammeSpacing(390, 1f, true)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class ProgrammeSpacingCompactTest : ProgrammeSpacing(360, 1f, false)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class ProgrammeSpacingAccessibleTest : ProgrammeSpacing(360, 2f, true)
