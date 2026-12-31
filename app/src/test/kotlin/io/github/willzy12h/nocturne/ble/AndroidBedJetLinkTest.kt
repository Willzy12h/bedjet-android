package io.github.willzy12h.nocturne.ble

import android.content.Context
import io.github.willzy12h.nocturne.core.link.BedJetError
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.link.LinkState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import io.github.willzy12h.nocturne.core.protocol.Codec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import io.github.willzy12h.nocturne.diagnostics.ActivityField.*
import io.github.willzy12h.nocturne.diagnostics.ActivityFilter
import org.robolectric.Robolectric
import io.github.willzy12h.nocturne.graph
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The Android adapter's own duties: forwarding to its engine, the old remembered address, forgetting, and permission checks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidBedJetLinkTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val prefs = context.getSharedPreferences("ble", Context.MODE_PRIVATE)

    @Test fun activityCountsRadioAttemptsOnceAndIgnoresReusedConnectionsAndPermissionRefusals() = runBlocking {
        val meter = context.graph.activityMeter
        meter.reset(dayOnly = true)
        val fake = FakeRadio()
        fake.upcoming.add(FakeRadio.Behaviour(connectStatus = 133))
        val adapter = AndroidBedJetLink(context, radio = fake.radio) { DeviceId.ble("AA:BB:CC:DD:EE:01") }
        try {
            adapter.connect()
            repeat(20) { adapter.connect() }
            assertEquals(2, fake.connects.size)
            assertEquals(1L, meter.day()[CONNECTED])
            assertEquals(1L, meter.day()[RETRY])
            assertEquals(1L, meter.day()[FAILED])
            assertEquals(0L, meter.day()[RECONNECTED])
            fake.ports.last().drop()
            fake.drain()
            adapter.connect()
            assertEquals(1L, meter.day()[RECONNECTED])
            adapter.disconnect()
            adapter.connect()
            adapter.disconnect()
            fake.availability = Radio.UNAUTHORIZED
            assertThrows<BedJetError.NotConnected> { adapter.connect() }
            assertEquals(4, fake.connects.size)
            val snapshot = meter.day()
            assertEquals(3L, snapshot[CONNECTED])
            assertEquals(1L, snapshot[RECONNECTED])
            assertEquals(1L, snapshot[FAILED])
            assertEquals(1L, snapshot[RETRY])
            assertTrue(fake.scans.isEmpty())
        } finally { adapter.disconnect() }
    }

    @Test fun openingTheAppDuringAttachDoesNotMoveTheAttemptIntoForeground() = runBlocking {
        val meter = context.graph.activityMeter
        meter.reset(dayOnly = true)
        val window = Robolectric.buildActivity(android.app.Activity::class.java).create()
        val fake = FakeRadio()
        val switched = object : GattRadio by fake.radio {
            override fun connect(address: String, sink: GattSink): GattPort {
                if (fake.connects.isEmpty()) window.start().resume() else window.pause().stop()
                return fake.radio.connect(address, sink)
            }
        }
        val adapter = AndroidBedJetLink(context, switched) { DeviceId.ble("AA:BB:CC:DD:EE:01") }
        try {
            assertEquals(ActivityFilter.BACKGROUND, meter.visibility())
            adapter.connect()
            assertEquals(ActivityFilter.FOREGROUND, meter.visibility())
            assertEquals(1L, meter.day()[CONNECTED, ActivityFilter.BACKGROUND])
            assertEquals(0L, meter.day()[CONNECTED, ActivityFilter.FOREGROUND])
            fake.ports.last().drop()
            fake.drain()
            adapter.connect()
            assertEquals(ActivityFilter.BACKGROUND, meter.visibility())
            val day = meter.day()
            assertEquals(1L, day[CONNECTED, ActivityFilter.FOREGROUND])
            assertEquals(1L, day[RECONNECTED, ActivityFilter.FOREGROUND])
            assertEquals(0L, day[RECONNECTED, ActivityFilter.BACKGROUND])
            assertEquals(2, fake.connects.size)
            assertTrue(fake.scans.isEmpty())
        } finally {
            adapter.disconnect()
            window.destroy()
        }
    }

    @Test fun diagnosticsFailureCannotChangeRadioOperation() = runBlocking {
        val fake = FakeRadio()
        val adapter = GattLink(fake.radio, { DeviceId.ble("AA:BB:CC:DD:EE:01") },
            onAttempt = { _ -> { _ -> error("Counters unavailable") } })
        try {
            adapter.connect()
            assertEquals(LinkState.READY, adapter.state.value)
            assertEquals(1, fake.connects.size)
        } finally { adapter.disconnect() }
    }

    @Test fun outerAdapterForwardsFreshStatusPreparationThroughItsGattEngine() = runBlocking {
        val fake = FakeRadio().apply { behaviour = FakeRadio.Behaviour(firstStatus = Status.full(programStep = 1)) }
        val adapter = AndroidBedJetLink(context, radio = fake.radio) { DeviceId.ble("AA:BB:CC:DD:EE:01") }
        adapter.connect()
        assertEquals(1, adapter.status.value?.extra?.programStep)
        // The source comes from the engine too, not the interface's unattributed default.
        assertEquals(DeviceId.ble("AA:BB:CC:DD:EE:01"), adapter.latestSourcedStatus()?.source)
        assertEquals(DeviceId.ble("AA:BB:CC:DD:EE:01"), adapter.sourcedStatus.first()?.source)
        adapter.prepareForStart()
        assertNull(adapter.status.value!!.extra)
        adapter.disconnect()
    }

    @Test fun outerAdapterForwardsTheStartBoundaryCallsToItsGattEngine() = runBlocking {
        val fake = FakeRadio().apply { behaviour = FakeRadio.Behaviour(firstStatus = Status.full(programStep = 1)) }
        val adapter = AndroidBedJetLink(context, radio = fake.radio) { DeviceId.ble("AA:BB:CC:DD:EE:01") }
        try {
            adapter.connect()
            val port = fake.ports.single()
            adapter.prepareForStart()
            // A full report before the start says nothing about the program.
            port.notify(Status.full(programStep = 1))
            fake.drain()
            assertNull(adapter.status.value!!.extra)
            // Ending the preparation reaches the engine: progress is reported again.
            adapter.cancelPreparedStart()
            port.notify(Status.full(programStep = 1))
            fake.drain()
            assertEquals(1, adapter.status.value?.extra?.programStep)
            // The guarded start reaches the engine too: unprepared, it is refused before its final check runs.
            var guarded = false
            assertThrows<BedJetError.NotConnected> { adapter.sendGuarded(Codec.startProgram(2)) { guarded = true } }
            assertFalse("The interface default ran the final check outside the engine", guarded)
            assertFalse(port.writes.any { it.contentEquals(Codec.startProgram(2)) })
        } finally {
            adapter.disconnect()
        }
    }

    @Test
    fun exposesTheAddressRememberedBeforeTargetsExisted() {
        prefs.edit().putString("address", "AA:BB:CC:DD:EE:01").putString("name", "BEDJET 3").commit()
        val link = AndroidBedJetLink(context) { null }
        assertEquals("AA:BB:CC:DD:EE:01", link.rememberedAddress())
        assertEquals("BEDJET 3", link.deviceName)
        link.forget()
        assertNull(link.rememberedAddress())
        assertNull(link.deviceName)
    }

    @Test
    fun withoutBluetoothPermissionConnectAndDiscoverReportUnauthorized(): Unit = runBlocking {
        val link = AndroidBedJetLink(context) { "ble:AA:BB:CC:DD:EE:01" }
        assertThrows<BedJetError.NotConnected> { link.connect() }
        assertEquals(LinkState.UNAUTHORIZED, link.state.value)
        assertThrows<BedJetError.NotConnected> { link.discover(100) }
    }
}
