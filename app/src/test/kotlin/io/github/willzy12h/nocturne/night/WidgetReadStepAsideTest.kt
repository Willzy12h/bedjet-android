package io.github.willzy12h.nocturne.night

import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.GraphLifecycle
import io.github.willzy12h.nocturne.ble.FakeRadio
import io.github.willzy12h.nocturne.ble.GattLink
import io.github.willzy12h.nocturne.ble.GattLinkTest
import io.github.willzy12h.nocturne.ble.Status
import io.github.willzy12h.nocturne.ble.eventually
import io.github.willzy12h.nocturne.core.link.BedJetLink
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.link.LinkState
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The widget's background read steps aside for demo, a missing target and the open app, and never writes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetReadStepAsideTest {
    @get:Rule val graphs = GraphLifecycle()
    private val context: Context = RuntimeEnvironment.getApplication()
    private var connects = 0
    private var writes = 0

    private fun graph(): Graph {
        val link = object : BedJetLink {
            override val state = MutableStateFlow(LinkState.SEARCHING)
            override val status = MutableStateFlow<DeviceStatus?>(null)
            override suspend fun connect() { connects++ }
            override suspend fun disconnect() { }
            override suspend fun send(command: ByteArray) { writes++ }
            override suspend fun query(request: Int): ByteArray = ByteArray(0)
        }
        return graphs.fresh { Graph(context, link) }
    }

    private val address = "AA:BB:CC:DD:EE:FF"
    private val target = DeviceId.ble(address)
    private val main get() = shadowOf(Looper.getMainLooper())

    private suspend fun graph(radio: FakeRadio, timings: GattLink.Timings = GattLinkTest.TIMINGS): Graph {
        val link = GattLink(radio.radio, { target }, timings)
        return graphs.fresh { Graph(context, link) }.also { graph ->
            graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = target) }
        }
    }

    @Test fun passiveReadUsesFirstFreshHeadWithoutNameWritesOrRemainderReadsAndReleasesBeforeReturn() = runBlocking {
        val radio = FakeRadio().apply { behaviour = FakeRadio.Behaviour(firstStatus = Status.head()) }
        val graph = graph(radio)
        assertEquals(WidgetRead.READ, graph.actions.readForWidget())
        val port = radio.ports.single()
        assertEquals(0, port.writes.size)
        assertEquals(0, port.reads.size)
        assertEquals(1, port.closes.get())
        assertEquals(false, graph.sessions.hasStatusDemand)
    }

    @Test fun aPassiveReadHasOneAttemptEvenOnAnImmediateGattFailure() = runBlocking {
        val radio = FakeRadio().apply { behaviour = FakeRadio.Behaviour(connectStatus = 133) }
        val graph = graph(radio)
        assertEquals(WidgetRead.NOT_REACHED, graph.actions.readForWidget())
        assertEquals(listOf(address), radio.connects)
        assertEquals(1, radio.ports.single().closes.get())
        assertEquals(false, graph.sessions.hasStatusDemand)
    }

    @Test fun lockingDuringARealPendingReadClosesItWithoutCountingAMissOrWaitingForUptime() = runBlocking {
        val radio = FakeRadio().apply { behaviour = FakeRadio.Behaviour(connectStatus = null) }
        val graph = graph(radio, GattLink.Timings())
        val power = shadowOf(context.getSystemService(PowerManager::class.java))
        power.turnScreenOn(true)
        try {
            val read = async(start = CoroutineStart.UNDISPATCHED) { graph.actions.readForWidget() }
            eventually { radio.ports.isNotEmpty() }
            main.idle()
            power.turnScreenOn(false)
            context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            main.idle()
            assertEquals(WidgetRead.STEPPED_ASIDE, withTimeout(2_000) { read.await() })
            assertEquals(false, graph.sessions.hasStatusDemand)
            assertEquals(1, radio.ports.single().closes.get())
            assertEquals(WidgetRead.STEPPED_ASIDE, graph.actions.readForWidget())
            assertEquals(1, radio.ports.size)
        } finally { power.turnScreenOn(true) }
    }

    @Test fun aDirectStatusCheckTakesPriorityAndUsesItsFirstNewReport() = runBlocking {
        val radio = FakeRadio().apply { upcoming.add(FakeRadio.Behaviour(connectStatus = null)) }
        val graph = graph(radio, GattLink.Timings())
        val read = async(start = CoroutineStart.UNDISPATCHED) { graph.actions.readForWidget(WidgetReadSource.NEARBY) }
        eventually { radio.ports.isNotEmpty() }
        assertEquals(WidgetRead.STEPPED_ASIDE, graph.actions.readForWidget())
        val result = withTimeout(3_000) {
            graph.actions.execute(graph.actions.capture(NightActions.Command.CHECK_BEDJET))
        }
        assertEquals(WidgetRead.STEPPED_ASIDE, read.await())
        assertEquals(OutcomeKind.LOCAL, result.kind)
        assertEquals(2, radio.ports.size)
        assertEquals(1, radio.ports.first().closes.get())
        assertEquals(0, radio.ports.first().writes.size)
        assertEquals(false, graph.sessions.hasStatusDemand)
        main.idleFor(java.time.Duration.ofSeconds(30))
        assertEquals(true, radio.ports.all { it.closes.get() == 1 })
    }

    @Test fun anExplicitGreyTapCanTakeOverFromANearbyCheckWithoutSendingAnyControl() = runBlocking {
        val radio = FakeRadio().apply { upcoming.add(FakeRadio.Behaviour(connectStatus = null)) }
        val graph = graph(radio, GattLink.Timings())
        val passive = async(start = CoroutineStart.UNDISPATCHED) { graph.actions.readForWidget(WidgetReadSource.NEARBY) }
        try {
            eventually { radio.ports.isNotEmpty() }
            val tap = withTimeout(3_000) { graph.actions.readForWidget(WidgetReadSource.TAP) }
            assertEquals(WidgetRead.READ, tap)
            assertEquals(WidgetRead.STEPPED_ASIDE, passive.await())
            assertEquals(2, radio.ports.size)
            assertEquals(true, radio.ports.all { it.closes.get() == 1 })
            // The only permissible write on this route is the existing read-only metadata query.
            assertEquals(true, radio.ports.all { port -> port.writes.all { it[0].toInt() == 0x41 } })
        } finally { passive.cancel() }
    }

    @Test fun explicitGreyTapStillGetsInteractiveRetries() = runBlocking {
        val radio = FakeRadio().apply { upcoming.add(FakeRadio.Behaviour(connectStatus = 133)) }
        val graph = graph(radio)
        assertEquals(WidgetRead.READ, graph.actions.readForWidget(WidgetReadSource.TAP))
        assertEquals(2, radio.ports.size)
        assertEquals(true, radio.ports.all { it.closes.get() == 1 })
        assertEquals(false, graph.sessions.hasStatusDemand)
    }

    @Test fun demoNeverReadsInTheBackground() = runBlocking {
        val graph = graph()
        graph.repository.updateSettings { it.copy(demoMode = true, targetDevice = "AA:BB:CC:DD:EE:FF") }
        assertEquals(WidgetRead.STEPPED_ASIDE, graph.actions.readForWidget())
        assertEquals(0, connects); assertEquals(0, writes)
    }

    @Test fun noTargetMeansNoRead() = runBlocking {
        val graph = graph()
        graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = null) }
        assertEquals(WidgetRead.STEPPED_ASIDE, graph.actions.readForWidget())
        assertEquals(0, connects); assertEquals(0, writes)
    }

    @Test fun theOpenAppKeepsTheConnection() = runBlocking {
        val graph = graph()
        graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = "AA:BB:CC:DD:EE:FF") }
        // Holding for the screen connects by itself; the widget read must add nothing to it.
        graph.sessions.holdForScreen(true)
        try {
            val before = connects
            assertEquals(WidgetRead.STEPPED_ASIDE, graph.actions.readForWidget())
            assertEquals(before, connects)
        } finally { graph.sessions.holdForScreen(false) }
        assertEquals(0, writes)
    }
}
