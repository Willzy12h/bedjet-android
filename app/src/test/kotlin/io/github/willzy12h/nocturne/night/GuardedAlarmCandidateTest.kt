package io.github.willzy12h.nocturne.night

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class GuardedAlarmCandidateTest {
    @Test fun comparesInstantRawCreatorAndUid() {
        val reported = AlarmSource.NextAlarm(ZonedDateTime.parse("2026-12-06T23:00:03Z"),
            "com.sec.android.app.clockpackage", true, creatorUid = 10042)
        assertTrue(AlarmSource.sameCandidate(reported,
            reported.copy(time = reported.time.withZoneSameInstant(ZoneId.of("Europe/Berlin")))))
        assertFalse(AlarmSource.sameCandidate(reported, null))
        assertFalse(AlarmSource.sameCandidate(reported, reported.copy(time = reported.time.plusSeconds(1))))
        assertFalse(AlarmSource.sameCandidate(reported, reported.copy(creator = null)))
        assertFalse(AlarmSource.sameCandidate(reported, reported.copy(creatorUid = 10043)))
    }
}
