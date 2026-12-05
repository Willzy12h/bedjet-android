package io.github.willzy12h.nocturne.ui

import io.github.willzy12h.nocturne.core.store.EventKind
import io.github.willzy12h.nocturne.core.store.HistoryEvent
import io.github.willzy12h.nocturne.core.store.NightRecord
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class TonightMorningRecapTest {
    private val now = ZonedDateTime.parse("2026-12-05T09:00:00Z")
    private val unit = "ble:AA:BB:CC:DD:EE:FF"
    private fun record(id: String, end: ZonedDateTime) = NightRecord(id, "profile", "Summer",
        now.minusHours(10).toString(), now.minusHours(1).toString(), false,
        events = listOf(HistoryEvent(end.toString(), EventKind.ENDED, "Ended")), deviceId = unit)

    @Test fun picksLatestFinishedNightForCurrentBedJetOnly() {
        val older = record("older", now.minusHours(2))
        val latest = record("latest", now.minusMinutes(10))
        val recent = record("other", now.minusMinutes(5))
        assertEquals(latest, morningRecord(listOf(older, latest, recent.copy(isNap = true), recent.copy(isTestRun = true),
            recent.copy(deviceId = "demo"), record("future", now.plusMinutes(5))), now, unit))
    }

    @Test fun aWakeTargetAloneOrAnOlderNightCannotTriggerTheMorningScreen() {
        val due = record("record", now)
        assertNull(morningRecord(listOf(due.copy(events = emptyList()), record("old", now.minusDays(1))), now, unit))
        assertNull(morningRecord(listOf(due), now.withHour(12), unit))
        assertNull(morningRecord(listOf(due), now, null))
    }
}
