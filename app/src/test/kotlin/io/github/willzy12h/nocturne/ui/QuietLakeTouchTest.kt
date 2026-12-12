package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.plan.PlannedStep
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.ProgramStep
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class QuietLakeTouchTest : ComposeActivityFixture() {
    @Test fun onlyTheReportedStageIsAnnouncedAsActive() {
        val at = ZonedDateTime.parse("2026-12-11T23:00Z")
        val plan = Plan(at, at.plusHours(1), listOf(
            PlannedStep(Block.MIDDLE, ProgramStep(Mode.COOL, 4, 44, 0, 45), at, 45),
            PlannedStep(Block.WAKE, ProgramStep(Mode.WAIT, 19, 44, 0, 15), at.plusMinutes(45), 15),
        ))
        val reported = mutableStateOf<Int?>(0)
        setContent { NocturneTheme { TonightProgrammeBar(plan, reported.value, false, false) } }
        compose.onNodeWithTag("tonight-stage-values").assertExists()
        val active = hasContentDescription("Active · ", substring = true)
        compose.onNode(active and hasContentDescription("25% fan", substring = true)).assertExists()
        compose.runOnIdle { reported.value = 1 }
        compose.onNode(active and hasContentDescription("0% fan", substring = true)).assertExists()
        compose.runOnIdle { reported.value = null }
        compose.onNode(active).assertDoesNotExist()
    }

    @Test fun edgeTapsNeverCrossButtonsEvenWhenResumeWraps() {
        val width = mutableIntStateOf(411)
        val scale = mutableStateOf(1f)
        val hits = mutableListOf<String>()
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                NocturneTheme {
                    Column(Modifier.width(width.intValue.dp).padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Spacer(Modifier.height(8.dp))
                        CompactNapActions(180, true, { hits += "quick-nap-start" }, { hits += "quick-nap-options" }) {
                            ResumeNightButton { hits += "tonight-resume" }
                        }
                        Box(Modifier.fillMaxWidth().height(48.dp).testTag("below").clickable { hits += "below" }) {
                            Text("Programme")
                        }
                    }
                }
            }
        }
        val root = compose.onRoot()
        val pixel = compose.density.density
        fun bounds(id: String) = compose.onNodeWithTag(id).fetchSemanticsNode().touchBoundsInRoot
        fun checkTap(point: Offset, expected: String?) {
            hits.clear()
            root.performTouchInput { click(point) }
            compose.waitForIdle()
            assertEquals("Tap at $point at ${width.intValue}dp / ${scale.value}", listOfNotNull(expected), hits)
        }
        for ((w, font) in listOf(411 to 1f, 390 to 1f, 360 to 1f, 360 to 1.6f, 360 to 2f)) {
            compose.runOnIdle { width.intValue = w; scale.value = font }
            compose.waitForIdle()
            val buttons = listOf("quick-nap-start", "quick-nap-options", "tonight-resume", "below")
            val boxes = buttons.map(::bounds)
            for ((key, r) in buttons.zip(boxes)) {
                assertTrue("$key $r", r.width >= 48 * pixel - 1 && r.height >= 48 * pixel - 1)
                checkTap(Offset(r.left + pixel, r.center.y), key)
                checkTap(Offset(r.right - pixel, r.center.y), key)
                checkTap(Offset(r.center.x, r.top + pixel), key)
                checkTap(Offset(r.center.x, r.bottom - pixel), key)
            }
            val (nap, edit, resume, below) = boxes
            println("Nap targets at $w dp, font $font: $boxes")
            assertTrue(boxes.none { a -> boxes.any { b -> a !== b && a.overlaps(b) } })
            if (font == 1f) assertEquals(nap.top, resume.top, 1f)
            if (font >= 1.6f) assertTrue("Resume should reflow at $w and $font: $boxes", resume.top > edit.bottom)
            checkTap(bounds("nap-duration").center, null)
            checkTap(Offset(nap.center.x, nap.top - 3 * pixel), null)
            checkTap(Offset(nap.right + 3 * pixel, nap.center.y), null)
            checkTap(Offset(edit.right + 2 * pixel, edit.center.y), null)
            for (r in listOf(nap, edit, resume)) checkTap(Offset(r.center.x, below.top - 3 * pixel), null)
        }
    }
}
