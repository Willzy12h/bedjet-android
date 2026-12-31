package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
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

// Synthetic controller only. Drive the normal MainActivity and production destinations.
abstract class ReviewForms(private val width:Int, private val look: FixtureLook, private val text: Float = 1f) {
    private val ui = LargeTextActivityFixture(look, width, text) { f, _ ->
        lakeProgramme(f)
    }
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private fun tag(id:String)=c.onNodeWithTag(id)
    private fun shot(name:String) {
        ui.renderPendingFrames()
        c.waitForIdle()
        assertTrue(ui.graph.repository.settings.value.demoMode)
        ui.capture("proof-$width-$text-$name")
    }
    private fun metric(name:String) {
        val r = tag(name).getUnclippedBoundsInRoot()
        println("FIT $width $look $name ${r.left.value} ${r.top.value} ${(r.right-r.left).value} ${(r.bottom-r.top).value}")
        assertTrue("$name height $r", (r.bottom-r.top).value >= 47.99f)
        assertTrue("$name width $r", (r.right-r.left).value >= 47.99f)
    }
    private fun at(id:String) = tag(id).performScrollTo().assertIsDisplayed()
    @Test fun surfaces() {
        val repo = ui.graph.repository
        val profiles = repo.profiles.value
        ui.waitUntil { ui.model.hasLiveStatus.value && ui.model.status.value?.mode == Mode.STANDBY && !ui.model.busy.value }
        shot("tonight")
        if (text == 1f) {
            listOf("tonight-start","tonight-change","tonight-fixed-wake","quick-nap-start","quick-nap-options","quick-nap-schedule").forEach(::metric)
            val n = tag("tonight-content").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
            println("FIT $width $look closed ${n/c.density.density}")
            assertTrue("standard layout must fit",n<=1f)
        }
        val stage = if (text == 1f) "stage-select-3" else "stage-select-1"
        if (text > 1f) {
            tag("night-bar").performScrollTo()
            ui.renderPendingFrames()
            c.waitForIdle()
            shot("scroll")
        }
        at(stage).performTouchInput { click() }
        shot("slider")
        tag(stage).assertIsSelected()
        tag(stage).performScrollTo().performTouchInput { click() }
        ui.renderPendingFrames()
        ui.tab("Profiles")
        shot("profiles")
        tag("profiles-weekly-schedule").assertIsDisplayed().assertHasClickAction()
        if (text==1f) listOf("profiles-weekly-schedule","profiles-import","profiles-new").forEach(::metric)
        ui.tab("Settings")
        shot("settings")
        at("settings-page-night").performClick()
        shot("night")
        c.onNodeWithText("No upcoming alarm reported.").performScrollTo().assertIsDisplayed()
        tag("settings-back").assertIsDisplayed().performClick()
        at("settings-page-notifications").performClick()
        shot("notifications")
        tag("settings-back").assertIsDisplayed().performClick()
        at("settings-page-wake-protection").performClick()
        shot("wake")
        tag("settings-back").assertIsDisplayed().performClick()
        at("settings-page-appearance").performClick()
        shot("appearance")
        tag("day-palette-OVERCAST").assertIsSelected().assertContentDescriptionEquals("Lake Mist")
        tag("night-palette-MIDNIGHT_INK").assertIsSelected().assertContentDescriptionEquals("Midnight Ink")
        tag("settings-back").assertIsDisplayed().performClick()
        ui.tab("Remote")
        ui.waitUntil { ui.model.hasLiveStatus.value && ui.model.status.value != null && !ui.model.busy.value }
        shot("remote-idle")
        if(text==1f) listOf("remote-mode-HEAT","remote-mode-STANDBY","remote-timer").forEach(::metric)
        assertEquals(profiles, repo.profiles.value)
        assertNull(repo.activeNight.value)
        assertEquals(Mode.STANDBY,ui.model.status.value?.mode)
        assertTrue(repo.settings.value.demoMode)
        at("remote-mode-HEAT").performTouchInput { click() }
        ui.waitUntil { ui.model.status.value?.mode == Mode.HEAT && !ui.model.busy.value }
        shot("remote-active")
        tag("remote-mode-HEAT").assertIsSelected()
        // This fixture starts Heat at 23:00. The only timer must retain the cross-day finish.
        val end = ui.model.now().plusSeconds(requireNotNull(ui.model.status.value).remainingSeconds.toLong())
        assertTrue(end.toLocalDate().isAfter(ui.model.now().toLocalDate()))
        c.onNodeWithText(ui.s(R.string.quick_sequence_until, Format.dayClock(end))).assertExists()
        at("remote-mode-STANDBY").performTouchInput { click() }
        ui.waitUntil { ui.model.status.value?.mode == Mode.STANDBY && !ui.model.busy.value }
        assertEquals(profiles,repo.profiles.value)
        assertNull(repo.activeNight.value)
    }
}
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h819dp-xhdpi")
class MainStudioPolishTest : ReviewForms(411,FixtureLook.MIDNIGHT)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class NarrowStudioPolishTest : ReviewForms(360,FixtureLook.MIDNIGHT)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class LightStudioPolishTest : ReviewForms(390,FixtureLook.DAYLIGHT)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class LargeStudioPolishTest : ReviewForms(360,FixtureLook.MIDNIGHT,1.5f)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h819dp-xhdpi")
class LakeMistStudioTest : ReviewForms(411, FixtureLook.DAYLIGHT)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class LakeMistLargeStudioTest : ReviewForms(360, FixtureLook.DAYLIGHT, 1.5f)
