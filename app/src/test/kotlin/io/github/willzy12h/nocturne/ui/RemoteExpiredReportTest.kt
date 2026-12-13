package io.github.willzy12h.nocturne.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.willzy12h.nocturne.App
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.GraphLifecycle
import io.github.willzy12h.nocturne.core.link.BedJetLink
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.link.LinkState
import io.github.willzy12h.nocturne.core.link.SourcedStatus
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class RemoteExpiredReportTest {
    private val target = DeviceId.ble("00:11:22:33:44:55")
    private val data = DeviceStatus(600, 52, 64, Mode.HEAT, 5, 60, 45, 80, 44, 0, DeviceStatus.Extra(true, false, 0, 0))
    private val writes = AtomicInteger()
    private val raw = MutableStateFlow<SourcedStatus?>(null)
    private val link = object : BedJetLink {
        override val state = MutableStateFlow(LinkState.READY)
        override val status = MutableStateFlow<DeviceStatus?>(data)
        override val sourcedStatus = raw
        override fun latestSourcedStatus() = raw.value
        override suspend fun connect() = Unit
        override suspend fun disconnect() = Unit
        override suspend fun send(command: ByteArray) { writes.incrementAndGet() }
        override suspend fun query(request: Int) = byteArrayOf()
    }
    private val graphs = GraphLifecycle()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val fixture = TestRule { base, _ -> object : Statement() {
        override fun evaluate() {
            val app = RuntimeEnvironment.getApplication() as App
            shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.POST_NOTIFICATIONS)
            shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setState(BluetoothAdapter.STATE_ON)
            val graph = graphs.fresh { Graph(app, link) }
            ReflectionHelpers.setField(app, "graph", graph)
            runBlocking { graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = target) } }
            base.evaluate()
        }
    } }
    @get:Rule val rules: TestRule = RuleChain.outerRule(graphs).around(fixture).around(compose)

    private fun reportCool(min: Int, max: Int, age: Long = 0L) {
        val value = data.copy(mode = Mode.COOL, minTemperature = min, maxTemperature = max, targetTemperature = max)
        compose.runOnUiThread {
            link.status.value = value
            raw.value = SourcedStatus(target, value, measuredAtElapsedMs = SystemClock.elapsedRealtime() - age)
        }
        compose.waitForIdle()
    }

    @Test fun aHalfDegreeOnlyRangeHasTwoIndependentLabelsAndNoDuplicateMidpoint() {
        compose.openRemote()
        val initial = writes.get()
        reportCool(52, 52)
        compose.onNodeWithTag("temperature-tick-1").assertTextEquals("26°C")
        val fixed = compose.onNodeWithContentDescription("Temperature").fetchSemanticsNode()
        org.junit.Assert.assertFalse(androidx.compose.ui.semantics.SemanticsActions.SetProgress in fixed.config)

        reportCool(51, 52)
        val low = compose.onNodeWithTag("temperature-tick-0").assertTextEquals("25.5°C")
        val high = compose.onNodeWithTag("temperature-tick-2").assertTextEquals("26°C")
        compose.onNodeWithTag("temperature-tick-1").assertDoesNotExist()
        val slider = compose.onNodeWithContentDescription("Temperature").performScrollTo().assertIsEnabled()
        assertEquals(51f..52f, slider.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo].range)
        org.junit.Assert.assertTrue(low.fetchSemanticsNode().boundsInRoot.right <= high.fetchSemanticsNode().boundsInRoot.left)
        assertEquals(initial, writes.get())
    }

    @Test fun coolTileSliderAndSpokenMaximumFollowOnlyTheCurrentDeviceReport() {
        compose.openRemote()
        val initial = writes.get()
        val mode = compose.onNodeWithTag("remote-mode-COOL")
        val app = RuntimeEnvironment.getApplication() as App
        for ((high, fahrenheit, text) in listOf(Triple(52, false, "26°C"), Triple(51, false, "25.5°C"),
            Triple(52, true, "79°F"), Triple(51, true, "78°F"))) {
            runBlocking { app.graph.repository.updateSettings { it.copy(fahrenheit = fahrenheit) } }
            reportCool(38, high)
            mode.assertIsSelected().assertTextContains("max $text")
            val slider = compose.onNodeWithContentDescription("Temperature").performScrollTo().assertIsEnabled()
            val config = slider.fetchSemanticsNode().config
            val info = config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo]
            assertEquals(38f..high.toFloat(), info.range)
            assertEquals(high - 38 - 1, info.steps)
            assertEquals(high.toFloat(), info.current, 0f)
            val unit = if (fahrenheit) " degrees Fahrenheit" else " degrees Celsius"
            assertEquals(text.substringBefore('°') + unit, config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription])
            compose.onNodeWithTag("temperature-tick-2").assertTextEquals(text)
        }
        reportCool(38, 52, age = 60_000)
        mode.assertIsNotSelected()
        compose.onNodeWithTag("temperature-unavailable").assertExists()
        compose.onNodeWithTag("remote-mode-STANDBY").assertIsEnabled()
        reportCool(65, 70) // No intersection with the Cool range.
        compose.onNodeWithTag("temperature-unavailable").assertExists()
        compose.onNodeWithContentDescription("Temperature").assertDoesNotExist()
        assertEquals(initial, writes.get())
    }

    @Test fun aReadyLinkWithAnExpiredSensorReadingRevokesTheOpenPickerAndStillOffersOff() {
        compose.openRemote()
        compose.runOnUiThread { raw.value = SourcedStatus(target, data, measuredAtElapsedMs = SystemClock.elapsedRealtime()) }
        compose.onNodeWithTag("remote-timer").performScrollTo().assertIsEnabled().performClick()
        val before = writes.get()
        compose.onNodeWithText("Custom…").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithText("Set duration").assertIsEnabled()
        compose.runOnUiThread {
            raw.value = SourcedStatus(target, data, measuredAtElapsedMs = SystemClock.elapsedRealtime() - 60_000)
        }
        compose.waitForIdle()
        compose.onNodeWithText("Set duration").assertDoesNotExist()
        compose.onNodeWithContentDescription("Fan").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Custom…").assertDoesNotExist()
        compose.onNodeWithTag("mode-timer-dialog").assertDoesNotExist()
        compose.onNodeWithTag("remote-timer").performScrollTo().assertHasNoClickAction()
        compose.onNodeWithTag("remote-mode-HEAT").assertIsNotSelected()
        compose.onNodeWithTag("remote-mode-STANDBY").performScrollTo().assertIsEnabled()
        assertEquals("Review and expiry must not send any device command", before, writes.get())
    }

    @Test fun remoteClearsTheOffHighlightWhenOnlyTheReceiptExpires() {
        val off = data.copy(mode = Mode.STANDBY, remainingSeconds = 0)
        compose.runOnUiThread { raw.value = SourcedStatus(target, off, measuredAtElapsedMs = SystemClock.elapsedRealtime()) }
        compose.navTab("Remote")
        val offTile = compose.onNodeWithTag("remote-mode-STANDBY").performScrollTo()
        offTile.assertIsSelected()
        // The link stays READY and emits nothing while the ten-second freshness window expires.
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(11))
        compose.waitForIdle()
        offTile.assertIsNotSelected().assertIsEnabled()
    }

    @Test fun aTransientGapKeepsTheIdleCoolDraftAndItsLocalTimerButCannotSubmitItOrCarryItToAnotherUnit() {
        val off = data.copy(mode = Mode.STANDBY, remainingSeconds = 0)
        fun report(unit: String, age: Long = 0L) {
            compose.runOnUiThread {
                raw.value = SourcedStatus(unit, off, measuredAtElapsedMs = SystemClock.elapsedRealtime() - age)
            }
            compose.waitForIdle()
        }
        fun tag(value: String) = compose.onNodeWithTag(value)
        fun fan() = tag("draft-cool-fan").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo].current
        report(target)
        compose.navTab("Remote")
        val baseline = fan()
        val newFan = if (baseline == 75f) 50f else 75f
        val before = writes.get()
        tag("draft-cool-fan").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(newFan) }
        assertEquals(newFan, fan())
        tag("remote-timer").performScrollTo().performClick()
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("1")
        compose.onAllNodes(hasSetTextAction())[1].performTextReplacement("23")
        report(target, 60_000)
        compose.onNodeWithText("Set duration").assertIsNotEnabled()
        tag("remote-mode-STANDBY").assertIsNotSelected()
        report(target)
        compose.onNodeWithText("23").assertExists()
        compose.onNodeWithText("Set duration").assertIsEnabled().performClick()
        assertEquals(newFan, fan())
        report(target, 60_000)
        report(target)
        assertEquals(newFan, fan())
        tag("remote-timer").performClick()
        compose.onNodeWithText("23").assertExists()
        val other = DeviceId.ble("00:11:22:33:44:66")
        runBlocking { (RuntimeEnvironment.getApplication() as App).graph.repository.updateSettings { it.copy(targetDevice = other) } }
        report(other)
        compose.onNodeWithText("Set duration").assertDoesNotExist()
        assertEquals(baseline, fan())
        assertEquals(before, writes.get())
    }

    @Test fun controlDragDoesNotSubmitIntoAReplacementMode() {
        val current = data.copy(mode = Mode.HEAT, targetTemperature = 64)
        fun report(value: DeviceStatus) {
            compose.runOnUiThread {
                raw.value = SourcedStatus(target, value, measuredAtElapsedMs = SystemClock.elapsedRealtime())
            }
            compose.waitForIdle()
        }
        report(current)
        compose.navTab("Remote")
        val before = writes.get()
        val fan = compose.onNodeWithContentDescription("Fan").performScrollTo().assertIsEnabled()
        fun progress() = fan.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo].current
        val original = progress()
        fan.performTouchInput { down(center); moveTo(androidx.compose.ui.geometry.Offset(width * .79f, center.y)) }
        try {
            val dragged = progress()
            org.junit.Assert.assertTrue("Moved the real thumb", kotlin.math.abs(original - dragged) > 5f)
            report(current.copy(fanStep = 2))
            assertEquals(dragged, progress(), .001f)
            report(current.copy(mode = Mode.DRY, targetTemperature = 52, minTemperature = 40, maxTemperature = 62, fanStep = 3))
            compose.onNodeWithTag("remote-mode-DRY").assertIsSelected()
        } finally {
            compose.onRoot().performTouchInput { up() }
        }
        compose.waitForIdle()
        assertEquals(20f, progress(), .001f)
        assertEquals("No write from a gesture on another mode", before, writes.get())
    }
}
