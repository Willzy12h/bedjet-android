package io.github.willzy12h.nocturne.ui

import io.github.willzy12h.nocturne.core.night.WakeOrigin
import io.github.willzy12h.nocturne.core.plan.PlanCompiler
import io.github.willzy12h.nocturne.core.plan.Presets
import java.time.Instant
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockLabelTest {
    @Test fun theRecapKeepsBothEndsWithoutPrintingDatesOneBarApart() {
        fun shown(days: Int) = (0 until days).filter { showTrendDate(it, days) }
        assertEquals((0..6).toList(), shown(7))
        assertEquals(listOf(0, 6, 13), shown(14))
        assertEquals(listOf(0, 8, 15, 22, 29), shown(30))
        assertEquals(listOf(0, 89), shown(90))
    }

    @Test fun adjacentAirflowMinutesApplyOnlyToTheSameAlarmOrATonightOverride() {
        val earlier = ZonedDateTime.parse("2026-11-08T23:59:00Z")
        val exact = earlier.plusSeconds(45)
        val later = earlier.plusMinutes(1)
        val plan = PlanCompiler.compile(Presets.summerCool, earlier.minusHours(8), exact)
        assertTrue(plan.hasMinuteChoice(exact, WakeOrigin.ALARM))
        assertTrue(plan.copy(wake = earlier).hasMinuteChoice(exact, WakeOrigin.OVERRIDE))
        assertTrue(plan.copy(wake = later).hasMinuteChoice(exact, WakeOrigin.OVERRIDE))
        assertFalse(plan.copy(wake = later).hasMinuteChoice(exact, WakeOrigin.PROFILE_DEFAULT))
        assertFalse(plan.copy(wake = later).hasMinuteChoice(later, WakeOrigin.OVERRIDE))
        assertFalse(plan.copy(wake = later).hasMinuteChoice(exact.plusMinutes(6), WakeOrigin.OVERRIDE))
    }

    @Test fun limitFeedbackOnlyMarksARealTouchCrossingAndThrottlesWobble() {
        val stop = SliderStop()
        assertFalse(stop.enter(100f, true, 0))
        stop.begin(100f)
        assertFalse(stop.enter(100f, true, 10))
        assertFalse(stop.enter(90f, false, 20))
        assertTrue(stop.enter(100f, true, 25))
        assertFalse(stop.enter(100f, true, 35))
        assertFalse(stop.enter(95f, false, 45))
        assertFalse(stop.enter(100f, true, 50))
        assertFalse(stop.enter(70f, false, 130))
        assertTrue(stop.enter(0f, true, 140))
        stop.end()
        assertFalse(stop.enter(100f, true, 270))
    }

    @Test fun onlyChangedTimesOnTheSameStepLightUpAfterAnAlarmEdit() {
        val old = ClockLabel(Instant.parse("2026-10-23T06:00:00Z"), "06:40", 5)
        val next = old.copy(alarm = old.alarm.plusSeconds(1800), text = "07:10")
        assertTrue(next.movedFrom(old))
        assertFalse(next.movedFrom(null))
        assertFalse(next.copy(owner = 6).movedFrom(old))
        assertFalse(next.copy(text = old.text).movedFrom(old))
        assertFalse(old.copy(text = "06:41").movedFrom(old))
    }
}
