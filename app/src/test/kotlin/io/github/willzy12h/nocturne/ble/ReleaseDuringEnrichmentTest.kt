package io.github.willzy12h.nocturne.ble

import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.link.LinkState
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Test

/** Optional sensor details must never extend a screen-off release into the next waking period. */
class ReleaseDuringEnrichmentTest {
    @Test fun releasingDoesNotWaitForAnUnansweredStatusRemainder() = runBlocking {
        val fake = FakeRadio()
        val link = GattLink(fake.radio, { DeviceId.ble("AA:BB:CC:DD:EE:FF") })
        try {
            link.connect()
            val port = fake.ports.single()
            port.holdStatusReads = true
            port.notify(Status.head())
            withTimeout(2_000) { while (Attr.STATUS !in port.reads) delay(1) }
            link.setStatusDemand(false)
            val release = async(start = CoroutineStart.UNDISPATCHED) { link.disconnect() }
            val returned = withTimeoutOrNull(1_000) { release.await(); true }
            // A late reply cannot restore the last reading. Deliver it even on failure to release the fake.
            port.answerStatusRead(Status.remainder(programStep = 1))
            fake.drain()
            release.await()
            assertEquals("Still waiting for optional sensor data", true, returned)
            assertEquals(1, port.closes.get())
            assertEquals(1, port.disconnects.get())
            assertEquals(LinkState.SEARCHING, link.state.value)
            assertNull(link.latestSourcedStatus())
        } finally { link.shutdown() }
    }
}
