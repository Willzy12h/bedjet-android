package io.github.willzy12h.nocturne.ui

import android.content.Intent
import android.os.BatteryManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.Lifecycle
import io.github.willzy12h.nocturne.core.protocol.Mode
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class MotionBedsideTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 390, 1f)
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private fun tag(name: String) = c.onNodeWithTag(name)

    private fun launch(motion: Boolean = true) {
        Settings.Global.putFloat(c.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE,
            if (motion) 1f else 0f)
        ui.tab("Remote")
        tag("remote-start-cool").performScrollTo().assertIsEnabled().performClick()
        ui.waitUntil { ui.model.status.value?.mode == Mode.COOL && !ui.model.busy.value }
        tag("remote-bedside").performScrollTo().performClick()
        ui.renderPendingFrames()
        tag("bedside-portrait").assertExists()
        tag("bedside-clock").assertIsDisplayed()
        tag("bedside-current").assertTextContains("Cool", substring = true)
    }

    private fun battery(level: Int, plugged: Int = 0) {
        c.activity.sendBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BatteryManager.EXTRA_LEVEL, level)
            .putExtra(BatteryManager.EXTRA_SCALE, 100)
            .putExtra(BatteryManager.EXTRA_PLUGGED, plugged))
        ui.renderPendingFrames()
    }

    private fun View.hasWakeRequest(): Boolean =
        keepScreenOn || this is ViewGroup && (0 until childCount).any { getChildAt(it).hasWakeRequest() }

    private fun awake() = c.runOnUiThread { c.activity.window.decorView.hasWakeRequest() }

    @Test fun unpluggedThresholdAndExitRevokeTheOptInWithoutRestoringIt() {
        launch()
        val control = tag("bedside-awake")
        battery(21)
        control.assertIsOff().assertIsEnabled().performClick()
        control.assertIsOn()
        assertTrue(awake())
        battery(20)
        control.assertIsNotEnabled().assertIsOff()
        assertFalse(awake())
        ui.capture("low-battery")
        battery(8, BatteryManager.BATTERY_PLUGGED_USB)
        control.assertIsEnabled().assertIsOff().performClick()
        control.assertIsOn()
        battery(8)
        control.assertIsOff().assertIsNotEnabled()
        assertFalse(awake())
        battery(60)
        control.assertIsOff().performClick()
        control.assertIsOn()
        tag("bedside-close").performClick()
        tag("bedside-awake").assertDoesNotExist()
        assertFalse(awake())
        tag("remote-bedside").performScrollTo().performClick()
        battery(60)
        tag("bedside-awake").assertIsOff()
    }

    @Test fun backgroundDoesNotRetainOrAutomaticallyRestartWake() {
        launch()
        battery(72)
        tag("bedside-awake").performClick().assertIsOn()
        assertTrue(awake())
        val scenario = c.activityRule.scenario
        scenario.moveToState(Lifecycle.State.STARTED)
        ui.renderPendingFrames()
        assertFalse(awake())
        scenario.moveToState(Lifecycle.State.RESUMED)
        battery(72)
        tag("bedside-awake").assertIsEnabled().assertIsOff()
        assertFalse(awake())
    }

    @Test fun dimsInPlaceAndFirstTapOnlyRevealsWhileOffRemainsAvailable() {
        launch()
        battery(72)
        val report = ui.graph.link.status.value
        val clock = tag("bedside-clock").getUnclippedBoundsInRoot()
        val off = tag("bedside-off").getUnclippedBoundsInRoot()
        for (i in 0..2) {
            val labels = mutableListOf<TextLayoutResult>()
            tag("fan-tick-$i").assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(labels) }
            val ink = labels.single().layoutInput.style.color
            assertNotEquals(Color.Unspecified, ink)
            assertTrue("Fan tick $i disappears against black", (ink.luminance() + .05f) / .05f >= 4.5f)
        }
        ui.capture("awake")
        c.mainClock.advanceTimeBy(5500L)
        ui.renderPendingFrames()
        tag("bedside-reveal").assertIsDisplayed()
        tag("bedside-awake").assertDoesNotExist()
        tag("main-navigation").assertDoesNotExist()
        tag("bedside-current").assertTextContains("Cool", substring = true)
        assertEquals(clock, tag("bedside-clock").getUnclippedBoundsInRoot())
        assertEquals(off, tag("bedside-off").getUnclippedBoundsInRoot())
        ui.capture("resting")
        tag("bedside-reveal").performTouchInput { click() }
        tag("bedside-awake").assertIsOff()
        tag("main-navigation").assertIsDisplayed()
        // The simulator changes its air sensor while the fan runs. A wake tap must
        // leave the actual controls and the fixed-clock timer untouched.
        val after = requireNotNull(ui.graph.link.status.value)
        assertEquals(report?.copy(actualTemperature = after.actualTemperature), after)
        c.mainClock.advanceTimeBy(5500L)
        tag("bedside-reveal").assertIsDisplayed()
        tag("bedside-off").assertIsEnabled().performTouchInput { click() }
        ui.waitUntil { ui.graph.link.status.value?.mode == Mode.STANDBY && !ui.model.busy.value }
        tag("bedside-current").assertTextContains("off", substring = true, ignoreCase = true)
    }

    @Test fun disabledAnimationsKeepControlsAvailable() {
        launch(motion = false)
        c.mainClock.advanceTimeBy(7000L)
        tag("bedside-reveal").assertDoesNotExist()
        tag("bedside-awake").assertIsDisplayed()
        tag("main-navigation").assertIsDisplayed()
    }

    @Test fun malformedOrFractionalReadingsCannotBypassTheCutOff() {
        assertEquals(WakeBattery.LOW, wakeBattery(1, 5, 0))
        assertEquals(WakeBattery.AVAILABLE, wakeBattery(21, 101, 0))
        assertEquals(WakeBattery.LOW, wakeBattery(19, 96, 0))
        assertEquals(WakeBattery.UNKNOWN, wakeBattery(40, 0, 0))
        assertEquals(WakeBattery.UNKNOWN, wakeBattery(-1, 100, 0))
        assertEquals(WakeBattery.UNKNOWN, wakeBattery(60, 100, -1))
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w844dp-h390dp-land-xhdpi")
class MotionBedsideLandscapeTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 844, 1f)
    @get:Rule val rules = ui.rules

    @Test fun sideBySideShowsTheClockAndKeepsOffReachable() {
        ui.tab("Remote")
        val c = ui.compose
        c.onNodeWithTag("remote-start-cool").performScrollTo().performClick()
        ui.waitUntil { ui.model.status.value?.mode == Mode.COOL && !ui.model.busy.value }
        c.onNodeWithTag("remote-bedside").performScrollTo().performClick()
        ui.renderPendingFrames()
        c.onNodeWithTag("bedside-landscape").assertIsDisplayed()
        val time = c.onNodeWithTag("bedside-clock").assertIsDisplayed().getUnclippedBoundsInRoot()
        val fan = c.onNodeWithTag("remote-fan").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(fan.left > time.right)
        ui.checkControl(c.onNodeWithTag("bedside-off"), "Landscape Off", scroll = false)
        ui.capture("landscape")
        ui.checkControl(c.onNodeWithTag("bedside-awake"), "Landscape screen wake")
        c.onNodeWithTag("bedside-close").performScrollTo().performClick()
        c.onNodeWithTag("bedside-view").assertDoesNotExist()
    }
}
