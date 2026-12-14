package io.github.willzy12h.nocturne.core.protocol

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.math.abs

class FanRampTest {
    @Test fun curvesPreserveTheRequestedTargetWithoutAddingAReversalOrAnExtraStep() {
        for (from in 0..19) for (to in 0..19) {
            val curve = FanRamp.between(from, to)
            assertEquals(to, curve.last().fanStep)
            assertTrue(curve.size <= 8)
            if (abs(to - from) <= 1) {
                assertEquals(listOf(FanRamp.Point(to, 0L)), curve)
                continue
            }
            assertTrue(curve.last().atMillis <= 8_000)
            for ((a, b) in (listOf(FanRamp.Point(from, 0L)) + curve).zipWithNext()) {
                assertTrue(b.atMillis > a.atMillis)
                assertTrue(b.fanStep in 0..19)
                assertTrue(abs(b.fanStep - a.fanStep) in 1..3)
                assertEquals(to > from, b.fanStep > a.fanStep)
            }
        }
        assertThrows<IllegalArgumentException> { FanRamp.between(-1, 19) }
        assertThrows<IllegalArgumentException> { FanRamp.between(0, 20) }
    }

    @Test fun upperRangeIsSofterGoingUpAndQuickerComingDown() {
        val up = FanRamp.between(7, 19)
        assertEquals(listOf(55, 70, 80, 90, 100), up.map { 5 * (it.fanStep + 1) })
        assertEquals(listOf(1_000L, 2_500L, 4_000L, 5_500L, 7_000L), up.map { it.atMillis })
        assertEquals(3_000L, FanRamp.between(19, 7).last().atMillis)
        assertTrue(FanRamp.between(0, 7).last().atMillis < 1_000)
        assertTrue(FanRamp.between(6, 9).last().atMillis < 1_000)
    }
}
