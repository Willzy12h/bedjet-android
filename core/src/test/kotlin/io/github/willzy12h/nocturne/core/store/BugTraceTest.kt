package io.github.willzy12h.nocturne.core.store

import io.github.willzy12h.nocturne.core.store.BugTrace.Event
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BugTraceTest {
    @Test fun reviewsAreBoundedOneShotAndExpire() {
        var time = 0L
        val trace = BugTrace { time }
        trace.record(Event.START_CONFIRMED)
        assertNull(trace.review())
        trace.start()
        repeat(200) { trace.record(Event.CANDIDATE, BugTrace.Source.SAMSUNG_CLOCK, 547) }
        assertNull(trace.review())
        time += 25 * 60_000
        val review = requireNotNull(trace.review())
        assertSame(review, trace.reviewed(review.token))
        assertNull(BugTrace { time }.reviewed(review.token))
        assertEquals(128, review.text.lineSequence().count { it.startsWith("+") })
        assertTrue(review.text.toByteArray().size <= 16 * 1024)
        assertFalse(review.text.contains("547"))
        assertFalse(review.text.contains("START_CONFIRMED"))
        assertEquals(review.text, trace.takeReviewed(review.token))
        assertNull(trace.takeReviewed(review.token))
        time += 15 * 60_000
        assertEquals(BugTrace.State.OFF, trace.state())
    }
}
