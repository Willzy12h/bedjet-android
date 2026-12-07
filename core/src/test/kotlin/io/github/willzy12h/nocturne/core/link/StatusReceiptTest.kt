package io.github.willzy12h.nocturne.core.link

import io.github.willzy12h.nocturne.core.protocol.Codec
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.ZonedDateTime

/** A default link keeps one receipt for its current snapshot across reads and collectors. */
class StatusReceiptTest {
    private val link = DemoBedJet(now = { ZonedDateTime.parse("2026-10-21T22:30Z") })

    @Test fun cachedReadsKeepTheOriginalReport() = runBlocking {
        link.connect()
        val received = link.latestSourcedStatus()!!

        assertSame(received, link.latestSourcedStatus(), "reading cached state does not receive another report")
        assertSame(received, link.latestSourcedStatus())
    }

    @Test fun collectorsShareTheOriginalReport() = runBlocking {
        link.connect()
        val received = link.sourcedStatus.first()!!

        assertSame(received, link.sourcedStatus.first(), "recollecting cached state does not receive another report")
        assertSame(received, link.latestSourcedStatus(), "latest and flow expose the same receipt")
    }

    @Test fun anEqualValueSuppressedByStateFlowCannotBecomeANewReceiptOnRead() = runBlocking {
        link.connect()
        val received = link.latestSourcedStatus()!!
        link.connect()

        assertSame(received, link.latestSourcedStatus(), "an equal cached status cannot acquire a fresh receipt")
    }

    @Test fun aChangedUnitReportIsDistinctAndThenRemainsStable() = runBlocking {
        link.connect()
        val before = link.latestSourcedStatus()!!
        link.send(Codec.setMode(Mode.COOL)!!)
        val after = link.sourcedStatus.first()!!

        assertNotSame(before, after)
        assertEquals(Mode.COOL, after.status.mode)
        assertSame(after, link.latestSourcedStatus(), "the next lookup retains this new receipt")
    }

    @Test fun aFreshHeadWithCachedProgressDoesNotSatisfyFreshProgress() = runBlocking {
        link.connect()
        val target = "ble:AA:BB:CC:DD:EE:FF"
        val report = requireNotNull(link.latestSourcedStatus()).copy(source = target)
        assertNotNull(report.status.extra)
        val boundary = report.receiptOrder
        val cached = report.copy(receiptOrder = boundary + 1, progressReceiptOrder = boundary)
        val head = cached.copy(status = cached.status.copy(extra = null), progressReceiptOrder = null)
        val fresh = cached.copy(progressReceiptOrder = cached.receiptOrder)

        assertTrue(ReportProgress.HEAD.accepts(head, target, boundary))
        assertFalse(ReportProgress.WITH_PROGRESS.accepts(head, target, boundary))
        assertTrue(ReportProgress.WITH_PROGRESS.accepts(cached, target, boundary))
        assertFalse(ReportProgress.FRESH_PROGRESS.accepts(cached, target, boundary))
        assertTrue(ReportProgress.FRESH_PROGRESS.accepts(fresh, target, boundary))
        assertFalse(ReportProgress.HEAD.accepts(report, target, boundary))
        assertFalse(ReportProgress.HEAD.accepts(fresh, "ble:00:11:22:33:44:55", boundary))
    }

}
