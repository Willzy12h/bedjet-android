package io.github.willzy12h.nocturne.ui

import io.github.willzy12h.nocturne.core.protocol.Mode
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteTemperatureFormatTest {
    @Test fun reportedCoolEndpointsKeepTheSameLabelsInBothUnits() {
        assertEquals("26°C", Format.temp(52, fahrenheit = false))
        assertEquals("79°F", Format.temp(52, fahrenheit = true))
        assertEquals("25.5°C", Format.temp(51, fahrenheit = false))
        assertEquals("78°F", Format.temp(51, fahrenheit = true))
    }

    @Test fun neighbouringFahrenheitTargetsRemainDistinct() {
        assertEquals("72.5°F", Format.temp(45, true))
        assertEquals("73.4°F", Format.temp(46, true))
        val range = 38..86
        assertEquals(range.count(), range.map { Format.temp(it, true) }.distinct().size)
    }

    @Test fun coolPlannerMaximumStillFormatsAs31C() {
        assertEquals("31°C", Format.temp(Mode.COOL.temperatureRange.last, fahrenheit = false))
    }
}
