package io.github.willzy12h.nocturne.core.protocol

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class LiveRemoteTemperatureTest {
    private val cool = DeviceStatus(300, 46, 44, Mode.COOL, 5, 60, 38, 52, 42, 0, null)

    @Test fun coolUsesFreshRawEndpointsButPlannerStillAccepts31C() {
        assertEquals(38..52, cool.remoteTemperatureRange(current = true))
        assertEquals(38..51, cool.copy(maxTemperature = 51).remoteTemperatureRange(current = true))
        assertEquals(62, Mode.COOL.temperatureRange.last)
    }

    @Test fun staleAndMalformedReportsCannotEstablishALiveRange() {
        assertNull(cool.remoteTemperatureRange(current = false))
        assertNull(cool.copy(minTemperature = 55).remoteTemperatureRange(current = true))
        assertNull(cool.copy(mode = Mode.STANDBY).remoteTemperatureRange(current = true))
    }
}
