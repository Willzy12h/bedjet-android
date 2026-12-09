package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.link.BedJetController
import io.github.willzy12h.nocturne.core.link.DemoBedJet
import io.github.willzy12h.nocturne.core.night.*
import io.github.willzy12h.nocturne.core.store.Settings
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.ZonedDateTime

class GlobalWakeProtectionTest {
    private val start = ZonedDateTime.parse("2026-12-06T21:30Z")
    private val monday = start.toLocalDate().plusDays(1)
    private val samsung = "com.sec.android.app.clockpackage"
    private val profile = Presets.springAutumn
    private val default = WakingDayRule(420, 390, 480)
    private val mondayRule = WakingDayRule(450, 420, 510)
    private val policy = WakeProtection(default, mapOf(DayOfWeek.MONDAY to mondayRule))
    private val settings = Settings(wakeProtection = policy)

    @Test fun sundayBedtimeUsesMondayAndRejectsThePreviousEveningsAlarm() {
        val warning = NightPreview.forStartNow(profile, start, start.plusMinutes(90), settings = settings, alarmOrigin = samsung)
        assertEquals(NightDurationProblem.CONFIRM_WAKE, warning.durationProblem)
        assertEquals(monday.atTime(7, 30).atZone(start.zone), warning.wake.time)
        assertNotNull(NightPreview.forStartNow(profile, start, warning.wake.time, settings = settings, alarmOrigin = samsung).plan)
    }

    @Test fun changingDefaultLeavesOverridesAndDeletingOneRestoresInheritance() {
        val newRule = WakingDayRule(460, 420, 500)
        val changed = policy.copy(default = newRule)
        assertEquals(mondayRule, changed.rule(DayOfWeek.MONDAY))
        assertEquals(newRule, changed.rule(DayOfWeek.TUESDAY))
        assertEquals(newRule, changed.copy(days = emptyMap()).rule(DayOfWeek.MONDAY))
        assertFalse(WakingDayRule(420, 1380, 480).valid())
    }

    @Test fun temporaryRangeAppliesToItsDateAndAnExactWakeWins() {
        val late = monday.atTime(8, 45).atZone(start.zone)
        val temporary = settings.copy(tonightWakeWindow = TonightWakeWindow(monday.toString(), 480, 540))
        assertEquals(late, NightPreview.forStartNow(profile, start, late, settings = temporary, alarmOrigin = samsung).plan?.wake)
        val exact = temporary.setWakeOverride(late.plusMinutes(15), start)
        assertEquals(late.plusMinutes(15), NightPreview.forStartNow(profile, start, late, exact.resolveWakeOverride(start), exact, samsung).plan?.wake)
        assertNull(NightPreview.forStartNow(profile, start.plusDays(7), late.plusDays(7), settings = temporary, alarmOrigin = samsung).plan)
    }

    @Test fun startedNightKeepsTheConfirmedWakeAfterMovingOrRemovingTheAlarm() {
        val runner = NightRunner(BedJetController(DemoBedJet { start }) { start }) { start }
        val wake = monday.atTime(7, 30).atZone(start.zone)
        val prepared = runner.prepareStart(profile, wake, 0, "demo:bedjet", null, null,
            settings = settings, alarmOrigin = samsung) as Preparation.Ready
        val night = prepared.change.intended
        assertTrue(night.wakeLocked)
        for (alarm in listOf(wake.plusMinutes(30), null)) {
            assertTrue((runner.prepareRetime(night, night.identity, alarm, alarmOrigin = samsung) as Preparation.Refused).unchanged)
        }
        assertEquals(wake.toString(), night.wakeAt)
    }
    @Test fun explicitlyConfirmedUsualWakeSurvivesPersistedStopAndResume() {
        val runner = NightRunner(BedJetController(DemoBedJet { start }) { start }) { start }
        val wrongDate = start.plusMinutes(90)
        val warning = NightPreview.forStartNow(profile, start, wrongDate, settings = settings, alarmOrigin = samsung)
        assertNull(warning.plan)
        val selected = settings.setWakeOverride(warning.wake.time, start)
        val prepared = runner.prepareStart(profile, wrongDate, 0, "demo:bedjet", null, null,
            override = selected.resolveWakeOverride(start), settings = selected, alarmOrigin = samsung) as Preparation.Ready
        val stoppedAt = start.plusMinutes(4)
        val offer = requireNotNull(stopTracking(prepared.change.intended, "Stopped", stoppedAt, 3).resumeOffer)
        val codec = io.github.willzy12h.nocturne.core.store.BackupCodec.json
        val persisted = codec.decodeFromString(ResumeOffer.serializer(), codec.encodeToString(ResumeOffer.serializer(), offer))
        val resumed = runner.resume(persisted, stoppedAt.plusMinutes(1), 3) as Preparation.Ready
        assertEquals(warning.wake.time, resumed.change.plan.wake)
        assertTrue(resumed.change.intended.wakeLocked)
        assertTrue(runner.resume(persisted, stoppedAt.plusMinutes(15), 3) is Preparation.Refused)
        val newAlarm = warning.wake.time.plusMinutes(30)
        val newNight = NightPreview.forStartNow(profile, stoppedAt, newAlarm, settings = selected.clearWakeOverride(), alarmOrigin = samsung)
        assertEquals(newAlarm, newNight.plan?.wake)
        assertEquals(NightDurationProblem.CONFIRM_WAKE,
            NightPreview.forStartNow(profile, stoppedAt, null, settings = selected.clearWakeOverride()).durationProblem)
    }

    @Test fun existingSettingsKeepTheirOriginalGuardUntilOptIn() {
        val codec = io.github.willzy12h.nocturne.core.store.BackupCodec.json
        val previous = codec.decodeFromString(Settings.serializer(), "{}")
        assertNull(previous.validWakeProtection())
        val earlier = start.plusMinutes(90)
        assertEquals(earlier, NightPreview.forStartNow(profile, start, earlier, settings = previous, alarmOrigin = samsung).wake.time)
        val guarded = profile.copy(wakeSource = profile.wakeSource.copy(guardPhoneWake = true))
        assertEquals(NightDurationProblem.CONFIRM_WAKE,
            NightPreview.forStartNow(guarded, start, earlier, settings = previous, alarmOrigin = samsung).durationProblem)
        assertEquals(settings.wakeProtection, codec.decodeFromString(Settings.serializer(),
            codec.encodeToString(Settings.serializer(), settings)).wakeProtection)
    }

}
