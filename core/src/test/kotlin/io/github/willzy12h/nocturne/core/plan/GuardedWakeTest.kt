package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.night.*
import io.github.willzy12h.nocturne.core.link.*
import io.github.willzy12h.nocturne.core.store.Settings
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.ZonedDateTime

class GuardedWakeTest {
    private val start = ZonedDateTime.parse("2026-12-06T21:30:00Z")
    private val late = ZonedDateTime.parse("2026-12-06T23:00:03Z")
    private val morning = ZonedDateTime.parse("2026-12-07T07:00:00Z")
    private val creator = "com.sec.android.app.clockpackage"
    private val settings = Settings(alarmPackages = setOf(creator))
    private val profile = Presets.springAutumn.copy(wakeSource = WakeSource(guardPhoneWake = true))

    @Test fun lateSamsungAlarmIsRejectedOnlyWhenOptedIn() {
        val rejected = NightPreview.forStartNow(profile, start, late, settings = settings, alarmOrigin = creator)
        assertNull(rejected.plan)
        assertEquals(NightDurationProblem.CONFIRM_WAKE, rejected.durationProblem)
        assertEquals(morning, rejected.wake.time)
        val legacy = NightPreview.forStartNow(profile.copy(wakeSource = WakeSource()), start, late,
            settings = settings, alarmOrigin = creator)
        assertEquals(late, legacy.wake.time)
    }

    @Test fun supportsAllowedMorningAlarmAndRefusesWrongOrMissingSource() {
        assertNotNull(NightPreview.forStartNow(profile, start, morning, settings = settings, alarmOrigin = creator).plan)
        assertNull(NightPreview.forStartNow(profile, start, morning, settings = settings, alarmOrigin = "other").plan)
        assertNull(NightPreview.forStartNow(profile, start, null, settings = settings).plan)
    }

    @Test fun explicitFixedWakeDoesNotReplaceProfileDefault() {
        val chosen = morning.plusMinutes(30)
        val saved = settings.setWakeOverride(chosen, start)
        assertEquals(chosen, NightPreview.forStartNow(profile, start, late, saved.resolveWakeOverride(start), saved, creator).plan?.wake)
        assertEquals(420, profile.wakeSource.defaultWakeMinute)
        assertNull(saved.resolveWakeOverride(chosen))
        assertNull(NightPreview.forStartNow(profile, start, late, saved.clearWakeOverride().resolveWakeOverride(start), saved, creator).plan)
    }

    @Test fun activeGuardSuppressesUnconfirmedRetimeAndRetainsPendingExplicitWake() {
        val runner = NightRunner(BedJetController(DemoBedJet { start }) { start }) { start }
        val initial = runner.prepareStart(profile, morning, 0, "demo:bedjet", null, null,
            settings = settings, alarmOrigin = creator) as Preparation.Ready
        val night = initial.change.intended
        for (event in listOf(null, late, morning.plusMinutes(20))) {
            assertTrue((runner.prepareRetime(night, night.identity, event, settings = settings,
                alarmOrigin = creator) as Preparation.Refused).unchanged)
        }
        val updated = runner.prepareWakeOverride(night, profile, night.identity, morning.plusMinutes(20)) as Preparation.Ready
        assertEquals(night.wakeAt, updated.change.pendingNight.wakeAt)
        assertEquals(Confidence.PENDING, updated.change.pendingNight.confidence)
    }
}
