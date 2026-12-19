package io.github.willzy12h.nocturne.night

import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.ProgramStep
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class RemoteGestureTest {
    private val report = DeviceStatus(3600, 51, 68, Mode.HEAT, 7, 719, 45, 80, 43, 0, null)

    @Test fun ambientChangesAndAnOrdinaryCountdownAreNotAnIndependentAdjustment() {
        val drag = RemoteGesture("demo", Any(), 4, report, 1000)
        assertTrue(drag.matches(report.copy(ambientTemperature = 44, actualTemperature = 52, remainingSeconds = 3596), 4200))
        assertFalse(drag.matches(report, -1))
        for (changed in listOf(report.copy(remainingSeconds = 3500), report.copy(remainingSeconds = 3601),
            report.copy(remainingSeconds = 0), report.copy(minTemperature = 46), report.copy(maxTemperature = 79),
            report.copy(mode = Mode.STANDBY), report.copy(targetTemperature = 69), report.copy(fanStep = 8))) {
            assertFalse(drag.matches(changed, 4200))
        }
    }

    @Test fun heatOffersStayInsideBothTimerAndDeviceLimitsAndNeverOvershootTheFinger() {
        var alternatives = 0
        for (seconds in listOf(60, 3600, 3601, 7201, 14401, 21601, 43140)) {
            for (isTemperature in listOf(false, true)) {
                val range = if (isTemperature) 49..78 else 0..19
                for (current in range) for (wanted in range) {
                    val live = report.copy(remainingSeconds = seconds, minTemperature = 49, maxTemperature = 78,
                        targetTemperature = if (isTemperature) current else 76, fanStep = if (isTemperature) 10 else current)
                    val legal = range.filter { trial ->
                        trial in minOf(wanted, current)..maxOf(wanted, current) &&
                            ProgramStep.longestMinutes(Mode.HEAT, if (isTemperature) trial else live.targetTemperature,
                                if (isTemperature) live.fanStep else trial) * 60 >= seconds
                    }
                    val expected = legal.minByOrNull { abs(it - wanted) }
                    val offered = live.nearestHeatSetting(wanted, isTemperature)
                    assertEquals(expected, offered)
                    if (offered != null && offered != current && offered != wanted) alternatives++
                }
            }
        }
        assertTrue(alternatives > 0)
        assertNull(report.nearestHeatSetting(81, true))
        assertNull(report.nearestHeatSetting(-1, false))
        assertNull(report.copy(mode = Mode.COOL).nearestHeatSetting(51, true))
        assertNull(report.copy(remainingSeconds = 0).nearestHeatSetting(69, true))
    }
}
