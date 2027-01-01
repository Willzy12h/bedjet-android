package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.link.BedJetController
import io.github.willzy12h.nocturne.core.link.DemoBedJet
import io.github.willzy12h.nocturne.core.night.*
import io.github.willzy12h.nocturne.core.store.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.ZonedDateTime

class WakePreferenceTest {
    private val now = ZonedDateTime.parse("2026-12-31T01:46Z")
    private fun at(h: Int, m: Int = 0) = now.withHour(h).withMinute(m)
    private val samsung = "com.sec.android.app.clockpackage"
    private val profile = Presets.warmStartCoolNight
    private val fixed = profile.copy(wakeSource = WakeSource(useAlarm = false, defaultWakeMinute = 645))
    private val broad = WakeProtection(WakingDayRule(420, 300, 690))
    private val usual = broad.copy(default = broad.default.copy(usualMinute = 645))
    private val follow = Settings(wakeProtection = broad)
    private val ask = Settings(wakePreference = WakePreference.CONFIRM_PHONE, wakeProtection = usual)
    private val schedule = ask.copy(wakePreference = WakePreference.SCHEDULE)
    private val runner = NightRunner(BedJetController(DemoBedJet { now }) { now }) { now }

    private fun preview(s: Settings, event: ZonedDateTime?, p: Profile = profile, source: String? = samsung,
        approval: ZonedDateTime? = null) = NightPreview.forStartNow(p, now, event, s.resolveWakeOverride(now),
            s, source, confirmedPhoneWake = approval)

    @Test fun fixedProfileKeepsOwnWakeInAllModesEvenWithADifferentSharedUsualWake() {
        for (mode in WakePreference.entries) {
            val s = follow.copy(wakePreference = mode)
            for (event in listOf(at(6, 45), at(4), null)) {
                val result = preview(s, event, fixed)
                assertEquals(at(10, 45), result.plan?.wake)
                assertFalse(result.wake.fromAlarm)
                assertNull(result.phoneSuggestion)
            }
            assertEquals(at(9), preview(s.setWakeOverride(at(9), now), at(6, 45), fixed).plan?.wake)
        }
    }

    @Test fun followUsesOnlyTheCurrentEventAndNeverInventsTheHiddenAlarm() {
        for (event in listOf(at(6, 45), at(7), at(8), at(7, 6), at(10, 45))) {
            assertEquals(event, preview(follow, event).plan?.wake)
            assertTrue(preview(follow, event).wake.fromAlarm)
        }
        for (event in listOf(at(4), null)) {
            val result = preview(follow, event)
            assertEquals(at(7), result.wake.time)
            assertNull(result.plan)
            assertEquals(NightDurationProblem.CONFIRM_WAKE, result.durationProblem)
        }
    }

    @Test fun confirmShowsTheUsualTimeAndASeparateEligibleSuggestionWithoutStarting() {
        for (event in listOf(at(6, 45), at(7), at(8), at(7, 6), at(10, 45))) {
            val result = preview(ask, event)
            assertNull(result.plan)
            assertEquals(at(10, 45), result.wake.time)
            assertEquals(event, result.phoneSuggestion)
            assertEquals(at(10, 45), result.planForEditing(profile, now, ask)?.wake)
            assertFalse(result.wake.fromAlarm)
            val approved = preview(ask, event, approval = event)
            assertEquals(event, approved.plan?.wake)
            assertEquals(WakeOrigin.ALARM, approved.wake.origin)
        }
    }

    @Test fun declinedMissingOutOfWindowOrReplacedEventsNeverInheritApproval() {
        val old = at(6, 45)
        for (event in listOf(at(4), at(7, 6), old.plusSeconds(1), null)) {
            val result = preview(ask, event, approval = old)
            assertNull(result.plan)
            assertEquals(at(10, 45), result.wake.time)
        }
        assertNull(preview(ask, at(4), approval = at(4)).phoneSuggestion)
        assertNull(preview(ask, old, source = "other.clock", approval = old).phoneSuggestion)
        assertNull(preview(ask, old, source = null, approval = old).phoneSuggestion)
        assertNull(preview(ask.copy(alarmApps = AlarmApps.NONE), old, approval = old).phoneSuggestion)
        val temporary = ask.copy(tonightWakeWindow = TonightWakeWindow(now.toLocalDate().toString(), 600, 690))
        assertNull(preview(temporary, old).phoneSuggestion)
        assertEquals(at(10, 45), preview(temporary, at(10, 45)).phoneSuggestion)
    }

    @Test fun useMyScheduleTakesTheWakingDayAndIgnoresPhoneEvents() {
        val s = schedule.copy(wakeProtection = usual.copy(days = mapOf(DayOfWeek.THURSDAY to WakingDayRule(615, 300, 690))))
        for (event in listOf(at(4), at(6, 45), at(10, 45), null)) {
            val result = preview(s, event)
            assertEquals(at(10, 15), result.plan?.wake)
            assertFalse(result.wake.fromAlarm)
            assertNull(result.phoneSuggestion)
        }
        val beforeMidnight = now.minusHours(3)
        assertEquals(at(10, 15), NightPreview.forStartNow(profile, beforeMidnight, at(8),
            settings = s, alarmOrigin = samsung).plan?.wake)
        assertEquals(at(7), preview(s.copy(wakeProtection = null), at(6, 45)).plan?.wake)
        assertEquals(at(11), preview(s.setWakeOverride(at(11), now), at(6, 45)).plan?.wake)
    }

    @Test fun noGlobalRuleUsesExistingProfileUsualAndRetainsTimingAndLegacyProtection() {
        val s = ask.copy(wakeProtection = null)
        assertEquals(at(7), preview(s, at(8)).wake.time)
        assertNull(preview(s, at(2)).phoneSuggestion)
        assertNull(preview(s, now.plusHours(19)).phoneSuggestion)
        val guarded = profile.copy(wakeSource = profile.wakeSource.copy(guardPhoneWake = true))
        assertNull(preview(s, at(10, 45), guarded).phoneSuggestion)
        assertEquals(at(8), preview(s, at(8), guarded).phoneSuggestion)
        val invalid = s.setWakeOverride(at(2), now)
        assertEquals(NightDurationProblem.OUTSIDE_WINDOW, preview(invalid, at(8)).durationProblem)
    }

    @Test fun explicitChoicesAndScheduleSurviveAChangedAlarmAndRestoredResume() {
        val reported = at(6, 45)
        for ((settings, approval, expected) in listOf(
            Triple(ask, reported, reported),
            Triple(ask.setWakeOverride(at(10, 45), now), null, at(10, 45)),
            Triple(schedule, null, at(10, 45)),
            Triple(ask.copy(wakeProtection = null), reported, reported)
        )) {
            val result = runner.prepareStart(profile, reported, 0, "demo:bedjet", null, null,
                settings.resolveWakeOverride(now), settings, samsung, confirmedPhoneWake = approval) as Preparation.Ready
            val night = result.change.intended
            assertTrue(night.wakeLocked)
            assertEquals(expected.toString(), night.wakeAt)
            assertEquals(approval != null, night.wakeFromAlarm)
            for (newEvent in listOf(at(7, 6), null)) {
                val changed = runner.prepareRetime(night, night.identity, newEvent, settings = Settings(), alarmOrigin = samsung)
                assertTrue((changed as Preparation.Refused).unchanged)
            }
            val offer = requireNotNull(stopTracking(night, "Stopped", now.plusMinutes(3), 8).resumeOffer)
            val codec = BackupCodec.json
            val restored = codec.decodeFromString(ResumeOffer.serializer(), codec.encodeToString(ResumeOffer.serializer(), offer))
            val resumed = runner.resume(restored, now.plusMinutes(4), 8) as Preparation.Ready
            assertEquals(expected, resumed.change.plan.wake)
            assertTrue(resumed.change.intended.wakeLocked)
        }
    }

    @Test fun changingPreferenceProtectsAnAlreadyRunningUnguardedNight() {
        val night = (runner.prepareStart(profile, at(10, 45), 0, "demo:bedjet", null, null,
            settings = Settings(), alarmOrigin = samsung) as Preparation.Ready).change.intended
        for (policy in listOf(ask, schedule)) {
            val result = runner.prepareRetime(night, night.identity, at(6, 45), settings = policy, alarmOrigin = samsung)
            assertTrue((result as Preparation.Refused).unchanged)
        }
    }

    @Test fun oldSettingsRetainFollowAndEveryChoiceRoundTripsWithoutChangingOtherFields() {
        val codec = BackupCodec.json
        val original = codec.decodeFromString(Settings.serializer(), "{}")
        assertEquals(WakePreference.FOLLOW_PHONE, original.wakePreference)
        assertFalse(codec.encodeToString(Settings.serializer(), original).contains("wakePreference"))
        for (mode in WakePreference.entries) {
            val s = ask.copy(wakePreference = mode)
            assertEquals(s, codec.decodeFromString(Settings.serializer(), codec.encodeToString(Settings.serializer(), s)))
        }
    }
}
