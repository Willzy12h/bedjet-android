package io.github.willzy12h.nocturne.ui

import android.Manifest
import android.os.SystemClock
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.App
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.BedJetLink
import io.github.willzy12h.nocturne.core.link.LinkState
import io.github.willzy12h.nocturne.core.link.SourcedStatus
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.data.Repository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** A connected transport is not evidence that a saved night programme is confirmed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class RemediationStateSafetyTest {
    private val link = ReceiptLink()
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, widthDp = 411, fontScale = 1f) { fixture, test ->
        val clock = fixture.graph.clock
        val app = RuntimeEnvironment.getApplication() as App
        val graph = fixture.graphs.fresh {
            Graph(app, link, repositoryFactory = { scope, now -> Repository(app, scope, writer = Dispatchers.Main.immediate, now = now) })
                .also { it.clock = clock }
        }
        ReflectionHelpers.setField(app, "graph", graph)
        runBlocking {
            graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = TARGET) }
            if (test.methodName.contains("WithoutAFresh")) {
                link.status.value = null
                link.sourcedStatus.value = null
            } else {
                val profile = graph.repository.profiles.value.first()
                val now = graph.now()
                val manual = test.methodName.startsWith("manual")
                graph.repository.setActiveNight(ActiveNight("status-proof", profile.id, now.toString(), now.plusHours(8).toString(),
                    false, 0, now.plusHours(7).toString(), now.plusHours(9).toString(), deviceId = TARGET, profile = profile,
                    confidence = if (manual) Confidence.CONFIRMED else Confidence.UNKNOWN, trackingManual = manual))
            }
        }
    }
    @get:Rule val rules = ui.rules

    @Test fun unconfirmedNightDoesNotClaimToBeRunningInTheStatusLine() = assertConnectedWithoutProgrammeClaim()
    @Test fun manualTrackingDoesNotClaimTheNightProgrammeIsRunning() = assertConnectedWithoutProgrammeClaim()

    private fun reportStatus() = ui.compose.onNode(hasTestTag("status-connection") and hasAnyAncestor(isDialog()))

    private fun assertConnectedWithoutProgrammeClaim() {
        ui.waitUntil { ui.model.hasLiveStatus.value }
        ui.compose.runOnUiThread {
            link.sourcedStatus.value = SourcedStatus(TARGET, requireNotNull(link.status.value),
                measuredAtElapsedMs = SystemClock.elapsedRealtime())
        }
        ui.waitUntil { ui.model.readingFresh.value }
        assertEquals(LinkState.READY, ui.model.linkState.value)
        assertNotNull(ui.graph.repository.activeNight.value)
        ui.compose.onAllNodes(hasTestTag("tonight-hero-status") and hasText(ui.s(R.string.lake_running))).assertCountEquals(0)
        ui.compose.onNodeWithTag("night-active-phase").assertDoesNotExist()
        ui.compose.onNodeWithTag("header-readings").assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription,
                ui.s(R.string.status_connected))).performClick()
        reportStatus().assertIsDisplayed().assertTextEquals(ui.s(R.string.parity_status_line,
            "AA:BB:CC:DD:EE:01", ui.s(R.string.parity_status_connected)))
            .assertContentDescriptionEquals(ui.s(R.string.uat_connection_description,
                "AA:BB:CC:DD:EE:01", ui.s(R.string.status_connected)))
        ui.compose.onAllNodes(hasTestTag("status-connection") and hasText("running", substring = true,
            ignoreCase = true)).assertCountEquals(0)
        assertTrue(link.writes.isEmpty())
    }

    @Test fun aHeadWithoutASensorTimeCannotUpgradeCheckingToConnectedInTheReport() {
        ui.waitUntil { ui.model.hasLiveStatus.value && ui.model.status.value != null }
        assertFalse(ui.model.readingFresh.value)
        ui.compose.onNodeWithTag("header-readings").assertContentDescriptionEquals(ui.s(R.string.uat_connecting))
            .performClick()
        reportStatus().assertIsDisplayed().assertTextEquals(ui.s(R.string.parity_status_line,
            "AA:BB:CC:DD:EE:01", ui.s(R.string.parity_status_connecting)))
        ui.compose.onNodeWithTag("remote-details-status").performScrollTo().assertTextEquals("Last seen: Heat")
        assertTrue(link.writes.isEmpty())
    }

    @Test fun aReleasedUnitCannotShowLiveTemperaturesOrTargetDuringTheLastReadyFrame() {
        val graph = ui.graph
        ui.compose.runOnUiThread {
            runBlocking { graph.repository.setActiveNight(null) }
            link.sourcedStatus.value = SourcedStatus(TARGET, requireNotNull(link.status.value),
                measuredAtElapsedMs = SystemClock.elapsedRealtime())
        }
        ui.waitUntil { ui.model.hasLiveStatus.value && ui.model.readingFresh.value }
        val readings = ui.compose.onNodeWithTag("header-readings")
        readings.assertContentDescriptionEquals(ui.s(R.string.remote_air_room, Format.temp(50, false),
            Format.temp(44, false)))
        // The fake disconnect deliberately leaves the last packet and READY in place.
        ui.compose.runOnIdle { graph.sessions.suspendAutoConnect(null) }
        ui.waitUntil { graph.sessions.released.value }
        assertEquals(LinkState.READY, ui.model.linkState.value)
        assertTrue(ui.model.readingFresh.value)
        readings.assertContentDescriptionEquals(ui.s(R.string.status_disconnected)).performClick()
        ui.compose.onNodeWithTag("remote-details-status").performScrollTo().assertTextEquals("Last seen: Heat")
        ui.compose.onNodeWithText(ui.s(R.string.remote_last_target, Format.temp(64, false))).performScrollTo().assertIsDisplayed()
        ui.compose.onNodeWithText(ui.s(R.string.remote_report_target, Format.temp(64, false))).assertDoesNotExist()
        assertTrue(link.writes.isEmpty())
    }

    @Test fun quickPresetsWithoutAFreshReportOfferACancellableRequest() {
        val app = ui.compose.activity.application
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setState(BluetoothAdapter.STATE_ON)
        ui.compose.runOnIdle { ui.model.refreshBluetooth() }
        assertFalse(ui.model.hasLiveStatus.value)
        ui.openSavedPresets()
        listOf("TURBO", "HEAT", "COOL", "DRY", "BOOST", "STANDBY").forEach { mode ->
            ui.compose.onNodeWithTag("quick-mode-$mode").performScrollTo().assertIsEnabled()
        }
        ui.compose.onNodeWithTag("quick-mode-COOL").performScrollTo().performClick()
        val pending = requireNotNull(ui.model.connectingCommand.value)
        ui.compose.onNodeWithText("Cancel").assertIsDisplayed().performClick()
        ui.compose.runOnIdle { assertEquals(io.github.willzy12h.nocturne.night.ConnectingCommand.Phase.CANCELLED, pending.phase.value) }
        ui.waitUntil { ui.model.connectingCommand.value == null }
        assertTrue("A cancelled preset cannot issue a transport write", link.writes.isEmpty())
    }

    @Test fun settingsWithoutAFreshReportDoesNotClaimAConfirmedConnection() {
        assertFalse(ui.model.hasLiveStatus.value)
        ui.tab("Settings")
        ui.compose.onNodeWithTag("settings-page-bedjet")
            .assertTextContains(ui.s(io.github.willzy12h.nocturne.R.string.uat_connecting), substring = true)
    }

    private class ReceiptLink : BedJetLink {
        override val state = MutableStateFlow(LinkState.READY)
        override val status = MutableStateFlow<DeviceStatus?>(DeviceStatus(600, 50, 64, Mode.HEAT, 9, 600, 38, 86, 44, 0,
            DeviceStatus.Extra(false, false, 0, 0)))
        override val sourcedStatus = MutableStateFlow<SourcedStatus?>(SourcedStatus(TARGET, requireNotNull(status.value)))
        val writes = mutableListOf<ByteArray>()
        override fun latestSourcedStatus() = sourcedStatus.value
        override suspend fun connect() = Unit
        override suspend fun disconnect() = Unit
        override suspend fun send(command: ByteArray) { writes += command.copyOf() }
        override suspend fun query(request: Int) = byteArrayOf()
    }
    companion object { private const val TARGET = "ble:AA:BB:CC:DD:EE:01" }
}
