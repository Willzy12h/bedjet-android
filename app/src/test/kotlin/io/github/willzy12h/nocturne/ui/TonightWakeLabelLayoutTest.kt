package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import io.github.willzy12h.nocturne.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** U-B4: inspect real text layout, including the unaffected sides of the compact-label boundary. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TonightWakeLabelLayoutTest(
    private val look: FixtureLook,
    private val widthDp: Int,
    private val fontScale: Float,
) {
    private val ui = LargeTextActivityFixture(look, widthDp = widthDp, fontScale = fontScale) { fixture, _ ->
        val graph = fixture.graph
        val now = graph.now()
        runBlocking { graph.repository.updateSettings { it.setWakeOverride(now.plusHours(7), now) } }
    }
    private val width = TestRule { base, _ -> object : Statement() {
        override fun evaluate() {
            RuntimeEnvironment.setQualifiers("w${widthDp}dp-h640dp-xhdpi")
            base.evaluate()
        }
    } }
    @get:Rule val rules: TestRule = RuleChain.outerRule(width).around(ui.rules)

    companion object {
        private const val COMPACT_LABEL = "Tonight only"

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}dp-font{2}")
        fun layouts(): List<Array<Any>> = buildList {
            FixtureLook.entries.forEach { add(arrayOf(it, 320, 2f)) }
            listOf(FixtureLook.SIMPLE_MIDNIGHT, FixtureLook.SIMPLE_DAYLIGHT).forEach {
                add(arrayOf(it, 320, 1f))
                add(arrayOf(it, 411, 2f))
            }
        }
    }

    @Test fun overrideWakeSourceAndTimelineTitlesKeepWholeWords() {
        val fullLabel = ui.s(R.string.wake_origin_override)
        val source = ui.compose.onNode(hasAnyAncestor(hasTestTag("tonight-wake-source")) and hasText(fullLabel),
            useUnmergedTree = true)
        assertWakeTitleFits(source, "Tonight-only wake source", fullLabel)

        ui.compose.openTonightDetail()
        val timelineLabel = if (widthDp <= 320 && fontScale >= 2f) COMPACT_LABEL else fullLabel
        val timelineTitle = ui.compose.onNode(hasAnyAncestor(hasTestTag("night-timeline")) and hasText(timelineLabel),
            useUnmergedTree = true)
        assertWakeTitleFits(timelineTitle, "Tonight-only wake timeline", timelineLabel)
    }

    private fun assertWakeTitleFits(node: SemanticsNodeInteraction, label: String, expected: String) {
        ui.checkLayout(node, label)
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals("The wake title must expose its actual rendered text layout", 1, layouts.size)
        val layout = layouts.single()
        val text = layout.layoutInput.text.text
        assertEquals(expected, text)
        Regex("""\S+""").findAll(text).forEach { word ->
            assertEquals("$label splits '${word.value}'", layout.getLineForOffset(word.range.first),
                layout.getLineForOffset(word.range.last))
        }
    }
}
