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
}
