package io.github.willzy12h.nocturne.night

import io.github.willzy12h.nocturne.core.plan.Presets
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.WakePreference
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class GuardedAlarmCandidateTest {
    @Test fun confirmationIsBoundToTheReviewedIdentityPolicyAndCurrentSourcePermission() {
        val profile = Presets.warmStartCoolNight
        val now = ZonedDateTime.parse("2026-12-31T01:46:00Z")
        val samsung = "com.sec.android.app.clockpackage"
        val reported = AlarmSource.NextAlarm(now.withHour(6).withMinute(45), samsung, true, creatorUid = 10042)
        val settings = Settings(wakePreference = WakePreference.CONFIRM_PHONE, alarmPackages = setOf(samsung))
        fun allowed(next: AlarmSource.NextAlarm?, saved: Settings = settings) =
            AlarmSource.canConfirm(reported, next, profile, saved, now)
        assertTrue(allowed(reported))
        assertFalse(allowed(null))
        assertFalse(allowed(reported.copy(creatorUid = 10043)))
        assertFalse(allowed(reported.copy(time = reported.time.plusSeconds(1))))
        assertFalse(allowed(reported.copy(creator = "other.clock")))
        assertFalse(allowed(reported, settings.copy(alarmPackages = emptySet())))
        assertFalse(allowed(reported, settings.copy(wakePreference = WakePreference.SCHEDULE)))
        assertFalse(allowed(reported, settings.setWakeOverride(now.plusHours(9), now)))
    }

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
