package io.github.willzy12h.nocturne.diagnostics

import io.github.willzy12h.nocturne.ble.FakeRadio
import io.github.willzy12h.nocturne.ble.GattLink
import io.github.willzy12h.nocturne.ble.GattLinkTest
import io.github.willzy12h.nocturne.ble.Status
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.night.CommandOrigin
import io.github.willzy12h.nocturne.night.NightActions
import kotlinx.coroutines.*
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class BluetoothTraceTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = File(folder.root, "trace.bin")
    private var elapsed = 73_000L
    private var up = 20_000L
    private var boot = 10
    private var visible = true
    private fun create(scope: CoroutineScope, io: CoroutineDispatcher = Dispatchers.Unconfined) =
        BluetoothTrace(file, scope, { visible }, { true }, { boot }, { elapsed }, { up }, { 1_800_000_000_000L }, io)

    @Test fun defaultIsOffAndAReviewedTraceIsRelativeBoundedAndSingleUse() = runTest {
        val log = create(this, StandardTestDispatcher(testScheduler))
        log.event(RadioEvent.VISIBLE)
        assertFalse(file.exists())
        assertNull(log.review())
        log.start()
        val task = log.task(RadioSource.COMMAND, CommandOrigin.WIDGET, NightActions.Command.OFF)
        log.event(RadioEvent.COMMAND, task)
        elapsed += 4_100
        up += 7
        visible = false
        log.display(false)
        log.completed(RadioEvent.RESULT, task)
        log.stop()
        runCurrent()
        assertTrue(file.length() in 1..BluetoothTrace.MAX_BYTES.toLong())
        assertFalse(log.storageProblem.value)
        val review = requireNotNull(log.review())
        assertTrue(review.text.contains("+4100 up=7 background screen-off"))
        assertTrue(review.text.contains("COMMAND WIDGET OFF"))
        assertTrue(review.text.contains("RESULT ms=4100"))
        assertFalse(review.text.contains("2027-"))
        assertFalse(review.text.contains("1800000000000"))
        log.event(RadioEvent.SERVICE_START)
        log.cancel("unrelated")
        assertEquals(review.text, log.takeReviewed(review.token))
        assertNull(log.takeReviewed(review.token))
        val cancelled = requireNotNull(log.review())
        log.cancel(cancelled.token)
        assertNull(log.takeReviewed(cancelled.token))
        log.delete()
        runCurrent()
        assertFalse(file.exists())
        assertEquals(BluetoothTrace.State.OFF, log.state())
    }

    @Test fun boundedStorageRestartsWithANewClientCountExpiresWithoutATimerAndCannotResurrectADeletion() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        val log = create(this, io)
        log.start(includeClock = true)
        val first = log.id()
        log.opened(first, log.task(RadioSource.SCHEDULED))
        repeat(5_000) { log.event(RadioEvent.WRITE, client = first) }
        log.event(RadioEvent.HIDDEN, checkpoint = true)
        runCurrent()
        assertTrue(file.length() in 1..BluetoothTrace.MAX_BYTES.toLong())
        val restored = create(this, io)
        restored.restore()
        assertTrue(restored.id() > first)
        elapsed += BluetoothTrace.RECORD_MS
        restored.event(RadioEvent.READY)
        assertEquals(BluetoothTrace.State.STOPPED, restored.state())
        val reviewed = requireNotNull(restored.review())
        assertTrue(reviewed.text.contains("UTC included"))
        assertTrue(reviewed.text.contains("2027-01-15T08:00:00Z"))
        assertTrue(reviewed.text.contains("owned=0 PROCESS_RESTART"))
        assertFalse(reviewed.text.contains(" READY"))
        assertFalse(reviewed.text.contains("Older events removed: 0."))
        assertTrue(reviewed.text.lines().size < BluetoothTrace.CAP + 14)
        elapsed += BluetoothTrace.KEEP_MS - BluetoothTrace.RECORD_MS
        assertNull(restored.takeReviewed(reviewed.token))
        runCurrent()
        assertFalse(file.exists())
        restored.start()
        restored.stop()
        restored.delete()
        runCurrent()
        assertFalse(file.exists())
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test fun corruptDataAndPreviousBootAreForgotten() = runTest {
        file.writeText("untrusted imported label")
        create(this).also { it.restore(); assertEquals(BluetoothTrace.State.OFF, it.state()) }
        assertFalse(file.exists())
        create(this).start()
        assertTrue(file.exists())
        boot++
        create(this).also { it.restore(); assertEquals(BluetoothTrace.State.OFF, it.state()) }
        assertFalse(file.exists())
    }

    @Test fun realGattAdapterBoundaryRecordsRetrySubscriptionAndOneCloseEvenWhenDisconnectThrows() = runBlocking {
        val fake = FakeRadio()
        fake.upcoming.add(FakeRadio.Behaviour(connectStatus = 133, connectsInline = true))
        val link = GattLink(fake.radio, { DeviceId.ble(GattLinkTest.ADDRESS) }, GattLinkTest.TIMINGS)
        val log = create(this)
        link.trace = log
        log.start()
        val task = log.task(RadioSource.SCREEN)
        withContext(task) { link.connect() }
        val port = fake.ports.last()
        port.onDisconnect = { throw SecurityException("synthetic-private-value") }
        repeat(250) { port.sink.onNotify(io.github.willzy12h.nocturne.ble.Attr.STATUS, Status.full(0)) }
        link.disconnect()
        log.stop()
        val text = requireNotNull(log.review()).text
        for (word in listOf("CLIENT_OPEN", "LINK_DOWN_CALLBACK value=133", "RETRY_MS", "CONNECTED", "MTU_REQUEST",
            "DISCOVERED", "SUBSCRIBE", "READY", "DISCONNECT_FAILED", "STATUS_COUNT value=251")) {
            assertTrue(word, text.contains(word))
        }
        assertEquals(2, text.lines().count { it.contains("owned=0 CLOSE ms=") })
        assertTrue(text.contains("Close returned 2, close failed 0"))
        assertTrue(text.contains("Retry delays 1"))
        assertTrue(text.contains(" QUERY ms="))
        assertFalse(text.contains(" WRITE ms="))
        assertFalse(text.contains(GattLinkTest.ADDRESS))
        assertFalse(text.contains("synthetic-private-value"))
        assertTrue(text.lines().size < 60)
        assertTrue(fake.ports.all { it.closes.get() == 1 })
    }

    @Test fun deletingAndRestartingWhileConnectedClearsOldCountsAndTiming() = runBlocking {
        val fake = FakeRadio()
        val link = GattLink(fake.radio, { DeviceId.ble(GattLinkTest.ADDRESS) }, GattLinkTest.TIMINGS, clock = { elapsed })
        val log = create(this)
        link.trace = log
        log.start(includeClock = true)
        link.connect()
        fake.drain()
        val port = fake.ports.single()
        repeat(12) { port.notify(Status.full(0)) }
        fake.drain()
        elapsed += 5_400
        log.delete()
        log.start()
        repeat(3) { port.notify(Status.full(0)) }
        fake.drain()
        elapsed += 35
        link.disconnect()
        log.stop()
        val text = requireNotNull(log.review()).text
        assertTrue(text.contains("STATUS_COUNT value=3"))
        assertTrue(text.contains("CLOSE ms=35"))
        assertFalse(text.contains("UTC included"))
        assertFalse(text.contains("5435"))
    }

    @Test fun midSessionStartAndThrowingCloseStayHonest() = runBlocking {
        val fake = FakeRadio()
        val link = GattLink(fake.radio, { DeviceId.ble(GattLinkTest.ADDRESS) }, GattLinkTest.TIMINGS)
        val log = create(this)
        link.trace = log
        link.connect()
        log.start()
        fake.ports.single().onClose = { throw IllegalStateException("hidden detail") }
        link.disconnect()
        log.stop()
        val text = requireNotNull(log.review()).text
        assertTrue(text.contains("owned=1 ALREADY_OPEN"))
        assertTrue(text.contains("CLOSE_FAILED ms="))
        assertTrue(text.contains("Close returned 0, close failed 1"))
        assertFalse(text.contains("hidden detail"))
        assertEquals(1, fake.ports.single().closes.get())
    }
}
