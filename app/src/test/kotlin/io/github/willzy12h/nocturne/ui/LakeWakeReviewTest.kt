package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsProperties
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.App
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.ShadowPhoneClock
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.plan.WakeProtection
import io.github.willzy12h.nocturne.core.plan.WakingDayRule
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.AlarmApps
import io.github.willzy12h.nocturne.core.store.WakePreference
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.ZonedDateTime

/** Uses the one nextAlarmClock seen by the Android activity, never a guessed purpose or a private Clock API. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h819dp-xhdpi")
class LakeWakeReviewTest {
    private val sunday = ZonedDateTime.parse("2026-11-08T22:50:00Z[Europe/London]")
    private val monday = sunday.plusDays(1).withHour(7).withMinute(15)
    private val later = monday.plusMinutes(90)
    private val creator = "com.sec.android.app.clockpackage"
    private val protection = WakeProtection(WakingDayRule(360, 330, 400),
        mapOf(DayOfWeek.MONDAY to WakingDayRule(435, 375, 540)))

    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 411, 1f) { f, _ ->
        f.graph.clock = Clock.fixed(sunday.plusMinutes(30).toInstant(), sunday.zone)
        lakeProgramme(f)
        runBlocking {
            // The shared chart fixture deliberately uses a fixed wake. Tests of phone alarms
            // opt in explicitly, while the fixed-profile regression below switches it back off.
            val profile = requireNotNull(f.graph.repository.tonightsProfile())
            f.graph.repository.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(useAlarm = true)))
            f.graph.repository.updateSettings { it.copy(wakeProtection = protection, alarmPackages = setOf(creator),
                alarmApps = AlarmApps.ONE_APP, alarmAppsChosen = true, acceptUnknownAlarmSource = false) }
        }
    }
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private val repo get() = ui.graph.repository
    private fun tag(value: String) = c.onNodeWithTag(value)
    private fun tap(id: String) {
        tag(id).performScrollTo().assertIsEnabled().performTouchInput { click() }
        c.waitForIdle()
    }

    private fun nextAlarm(whenAt: ZonedDateTime?) {
        val app = RuntimeEnvironment.getApplication() as App
        c.runOnUiThread {
            val alarm = app.getSystemService(AlarmManager::class.java)
            val show = PendingIntent.getBroadcast(app, 76, Intent("test.nocturne.synthetic.clock"), PendingIntent.FLAG_IMMUTABLE)
            shadowOf(show).setCreatorPackage(creator)
            alarm.cancel(show)
            if (whenAt != null) alarm.setAlarmClock(AlarmManager.AlarmClockInfo(whenAt.toInstant().toEpochMilli(), show), show)
            app.sendBroadcast(Intent(AlarmManager.ACTION_NEXT_ALARM_CLOCK_CHANGED))
        }
        ui.waitUntil { ui.model.nextAlarm.value?.time?.toInstant() == whenAt?.toInstant() }
        if (whenAt != null) assertTrue(requireNotNull(ui.model.nextAlarm.value).counts)
        ui.renderPendingFrames()
    }

    private fun dialogChoice(id: Int) {
        c.onNode(hasText(ui.s(id)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
    }

    private fun confirmed() {
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val night = requireNotNull(repo.activeNight.value)
        assertTrue(night.wakeLocked)
        assertEquals(monday.toInstant(), ZonedDateTime.parse(night.wakeAt).toInstant())
        tag("tonight-hero-wake").assertTextEquals(Format.clock(monday))
        assertNotNull(ui.graph.link.status.value?.extra?.programStep)
    }

    private fun stop() {
        ui.graph.clock = Clock.offset(ui.graph.clock, Duration.ofSeconds(95))
        tap("tonight-end-night")
        dialogChoice(R.string.guard_confirm)
        ui.waitUntil { repo.activeNight.value == null && repo.runtime.value.resumeOffer != null && !ui.model.busy.value }
        assertEquals(Mode.STANDBY, ui.graph.link.status.value?.mode)
        val saved = requireNotNull(repo.runtime.value.resumeOffer)
        assertEquals(monday.toInstant(), ZonedDateTime.parse(saved.night.wakeAt).toInstant())
        tag("tonight-resume-time").assertTextEquals(Format.clock(monday)).assertHasNoClickAction()
        tag("tonight-resume").assertHasClickAction().assert(SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, ui.s(R.string.review_original_wake) + " " + Format.clock(monday)))
    }

    private fun choosePreference(mode: WakePreference, usualMinute: Int = 645) {
        runBlocking { repo.updateSettings { it.copy(wakePreference = mode,
            wakeProtection = WakeProtection(WakingDayRule(usualMinute, 300, 690))) } }
        ui.waitUntil { ui.model.settings.value.wakePreference == mode }
        ui.renderPendingFrames()
    }

    @Test fun recheckShowsOneCurrentResultAndForgetsAReplacedProfileRule() {
        choosePreference(WakePreference.FOLLOW_PHONE, usualMinute = 420)
        nextAlarm(monday.withHour(4).withMinute(0))
        ui.tab(ui.s(R.string.tab_settings))
        c.openSettingsPage("night")
        fun check() {
            ui.control(ui.s(R.string.recovery_recheck_alarm)).performTouchInput { click() }
            c.waitForIdle()
            tag("feedback-bubble").assertDoesNotExist()
            tag("alarm-check-result").performScrollTo().assertIsDisplayed()
        }
        check()
        tag("alarm-check-result").assertTextContains("Outside your usual wake window", substring = true)
            .assertTextContains(Format.clock(monday.withMinute(0)), substring = true)
        ui.capture("samsung-recheck-excluded")
        nextAlarm(monday.withHour(10).withMinute(45))
        tag("alarm-check-result").assertDoesNotExist()
        check()
        tag("alarm-check-result").assertTextContains("will use this time", substring = true)
        ui.capture("samsung-recheck-revealed")
        val profile = requireNotNull(repo.tonightsProfile())
        runBlocking {
            repo.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(useAlarm = false, defaultWakeMinute = 555)))
        }
        ui.waitUntil { ui.model.alarmCheck.value == null }
        tag("alarm-check-result").assertDoesNotExist()
        check()
        tag("alarm-check-result").assertTextContains("Profile wake", substring = true)
            .assertTextContains(Format.clockOfDay(555), substring = true)
        assertNull(repo.activeNight.value)
    }

    @Test fun equalTimesHaveOneStartForTheReviewedUsualWake() {
        choosePreference(WakePreference.CONFIRM_PHONE, usualMinute = 435)
        nextAlarm(monday)
        tap("tonight-start")
        tag("wake-start-phone").assertDoesNotExist()
        tag("wake-start-usual").assertIsDisplayed()
        c.onNodeWithText(ui.s(R.string.wake_same_time, ui.s(R.string.alarm_source_samsung_clock), Format.clock(monday)),
            useUnmergedTree = true).assertIsDisplayed()
        ui.capture("samsung-same-wake")
        dismissChoice()
        assertNull(repo.activeNight.value)
    }

    @Test fun anAlmostEqualPhoneTimeStaysDistinctInTheChoice() {
        choosePreference(WakePreference.CONFIRM_PHONE, usualMinute = 435)
        val earlier = monday.minusSeconds(1)
        nextAlarm(earlier)
        tap("tonight-start")
        tag("wake-start-phone").assertTextContains(Format.exactAlarmClock(earlier), substring = true)
        tag("wake-start-usual").assertTextContains(Format.clock(monday), substring = true)
        dismissChoice()
        assertNull(repo.activeNight.value)
        assertNull(repo.settings.value.tonightOverride)
    }

    @Test fun aUsualWakeThatHasPassedCannotBeStartedInsteadOfTheRemainingPhoneOption() {
        ui.graph.clock = Clock.fixed(monday.plusHours(1).toInstant(), monday.zone)
        c.activityRule.scenario.recreate()
        choosePreference(WakePreference.CONFIRM_PHONE, usualMinute = 435)
        nextAlarm(monday.withHour(10).withMinute(45))
        tap("tonight-start")
        tag("wake-start-usual").assertDoesNotExist()
        tag("wake-start-phone").assertIsDisplayed()
        c.onNodeWithText(ui.s(R.string.wake_cannot_offer_usual, Format.dayClock(monday))).assertIsDisplayed()
        dismissChoice()
        assertNull(repo.activeNight.value)
    }

    @Test fun changingSamsungEventRetiresTheOpenSuggestionAndUsualTimeNeedsATap() {
        val usual = monday.withHour(10).withMinute(45)
        choosePreference(WakePreference.CONFIRM_PHONE)
        val profile = repo.tonightsProfile()
        nextAlarm(monday.withHour(6).withMinute(45))
        tag("tonight-hero-wake").assertTextEquals(Format.clock(usual))
        tap("tonight-start")
        tag("wake-start-phone").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        tag("wake-start-usual").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        assertTrue(tag("wake-start-usual").fetchSemanticsNode().boundsInRoot.bottom <=
            tag("wake-start-phone").fetchSemanticsNode().boundsInRoot.top)
        ui.capture("samsung-wake-choice")
        assertNull(repo.activeNight.value)
        nextAlarm(monday.withMinute(6))
        tag("wake-start-phone").assertDoesNotExist()
        c.onNodeWithText(ui.s(R.string.guard_alarm_changed)).assertIsDisplayed()
        ui.capture("samsung-wake-replaced")
        assertNull(repo.activeNight.value)
        tag("wake-start-usual").performTouchInput { click() }
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val night = requireNotNull(repo.activeNight.value)
        assertEquals(usual.toInstant(), ZonedDateTime.parse(night.wakeAt).toInstant())
        assertFalse(night.wakeFromAlarm)
        assertTrue(night.wakeLocked)
        assertNull(repo.settings.value.tonightOverride)
        assertEquals(profile, repo.tonightsProfile())
    }

    @Test fun rejectingFourDoesNotRevealAHiddenAlarmAndDismissingTheChoiceStartsNothing() {
        choosePreference(WakePreference.CONFIRM_PHONE, usualMinute = 420)
        nextAlarm(monday.withHour(4).withMinute(0))
        tag("tonight-hero-wake").assertTextEquals(Format.clock(monday.withMinute(0)))
        tap("tonight-start")
        tag("wake-start-phone").assertDoesNotExist()
        tag("wake-start-usual").assertIsDisplayed()
        ui.capture("samsung-outside-window")
        dismissChoice()
        assertNull(repo.activeNight.value)
        assertNull(repo.settings.value.tonightOverride)
    }

    private fun dismissChoice() {
        c.runOnUiThread {
            val dialog = android.view.inspector.WindowInspector.getGlobalWindowViews()
                .last { it.isShown && it !== c.activity.window.decorView }
            dialog.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK))
            dialog.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK))
        }
        c.waitForIdle()
        tag("wake-confirmation").assertDoesNotExist()
    }

    @Test fun choosingTheRevealedPhoneAlarmLocksItThroughRemovalStopAndResume() {
        choosePreference(WakePreference.CONFIRM_PHONE)
        nextAlarm(monday.withHour(4))
        nextAlarm(monday)
        tap("tonight-start")
        tag("wake-start-phone").performTouchInput { click() }
        confirmed()
        assertTrue(requireNotNull(repo.activeNight.value).wakeFromAlarm)
        assertNull(repo.settings.value.tonightOverride)
        nextAlarm(later)
        confirmed()
        nextAlarm(null)
        confirmed()
        stop()
        nextAlarm(later)
        tap("tonight-resume")
        confirmed()
    }

    @Test fun scheduleStartsForTheUsualWakeEvenWhenSamsungReportsAnEarlierTime() {
        choosePreference(WakePreference.SCHEDULE, usualMinute = 435)
        nextAlarm(monday.withHour(6).withMinute(45))
        ui.capture("samsung-use-schedule")
        tag("tonight-hero-wake").assertTextEquals(Format.clock(monday))
        tag("tonight-start").assertTextEquals(ui.s(R.string.tonight_start_now))
        tap("tonight-start")
        confirmed()
        assertFalse(requireNotNull(repo.activeNight.value).wakeFromAlarm)
    }

    @Test fun fixedProfileKeepsItsOwnVisibleAndAppliedWakeUnderSharedProtection() {
        val original = requireNotNull(repo.tonightsProfile())
        val fixed = original.copy(wakeSource = original.wakeSource.copy(useAlarm = false, defaultWakeMinute = 645))
        runBlocking { repo.saveProfile(fixed) }
        nextAlarm(monday)
        val wake = monday.withHour(10).withMinute(45)
        tag("tonight-hero-wake").assertTextEquals(Format.clock(wake))
        tag("tonight-start").assertTextEquals(ui.s(R.string.tonight_start_now))
        tap("tonight-start")
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val night = requireNotNull(repo.activeNight.value)
        assertEquals(wake.toInstant(), ZonedDateTime.parse(night.wakeAt).toInstant())
        assertFalse(night.wakeFromAlarm)
        assertEquals(protection, repo.settings.value.wakeProtection)
    }

    @Test fun aSubMinuteAlarmUsesThePhoneClockAndRoundingOnlyChangesThisNight() {
        val original = requireNotNull(repo.tonightsProfile())
        val summer = io.github.willzy12h.nocturne.core.plan.Presets.summerCool.copy(
            id = original.id, wakeSource = original.wakeSource, days = original.days)
        runBlocking { repo.saveProfile(summer) }
        val profiles = repo.profiles.value
        val alarm = monday.withHour(6).withMinute(59).withSecond(45)
        val earlier = alarm.withSecond(0)
        val next = earlier.plusMinutes(1)
        try {
            ShadowPhoneClock.twentyFourHour = false
            Format.followPhoneClock(c.activity)
            nextAlarm(alarm)
            tag("tonight-hero-wake").assertTextEquals(Format.clock(earlier))
            tag("tonight-hero-off").assertTextContains(Format.clock(earlier.plusMinutes(20)), substring = true)
            val exact = Format.clock(earlier).replace("6:59", "6:59:45")
            tag("alarm-with-seconds").assertTextEquals(ui.s(R.string.review_alarm_seconds,
                exact, Format.clock(earlier), Format.clock(earlier.plusMinutes(20))))
            tag("alarm-next-minute").assertTextContains(Format.clock(next), substring = true)
                .assertTextContains(Format.clock(next.plusMinutes(20)), substring = true)
            assertNull(repo.settings.value.tonightOverride)
            fun bounds() = listOf("tonight-hero", "tonight-card", "night-bar", "tonight-detail-toggle")
                .map { tag(it).getUnclippedBoundsInRoot() }
            val fixed = bounds()
            fun checkChoice(at: ZonedDateTime, other: ZonedDateTime) {
                val later = at == next
                ui.waitUntil { repo.settings.value.tonightOverride?.wakeAt?.let { ZonedDateTime.parse(it).isEqual(at) } == true &&
                    !ui.model.busy.value }
                ui.renderPendingFrames()
                tag("tonight-hero-wake").assertTextEquals(Format.clock(at))
                tag("tonight-hero-off").assertTextContains(Format.clock(at.plusMinutes(20)), substring = true)
                tag("alarm-with-seconds").assertTextEquals(ui.s(R.string.review_alarm_seconds,
                    exact, Format.clock(at), Format.clock(at.plusMinutes(20))))
                tag(if (later) "alarm-next-minute" else "alarm-earlier-minute").assertDoesNotExist()
                tag(if (later) "alarm-earlier-minute" else "alarm-next-minute")
                    .assertTextContains(Format.clock(other), substring = true)
                    .assertTextContains(Format.clock(other.plusMinutes(20)), substring = true)
                assertEquals(fixed, bounds())
            }
            ui.capture("subminute-before")
            tap("alarm-next-minute")
            checkChoice(next, earlier)
            ui.capture("subminute-chosen")
            c.activityRule.scenario.recreate()
            checkChoice(next, earlier)
            tap("alarm-earlier-minute")
            checkChoice(earlier, next)
            tap("alarm-next-minute")
            checkChoice(next, earlier)
            assertEquals(alarm.toInstant(), ui.model.nextAlarm.value?.time?.toInstant())
            nextAlarm(monday)
            tag("alarm-with-seconds").assertDoesNotExist()
            tag("alarm-earlier-minute").assertDoesNotExist()
            tag("alarm-next-minute").assertDoesNotExist()
            tag("tonight-hero-wake").assertTextEquals(Format.clock(next))
            assertEquals(profiles, repo.profiles.value)
            assertNull(repo.activeNight.value)
            assertEquals(Mode.STANDBY, ui.graph.link.status.value?.mode)
        } finally {
            ShadowPhoneClock.twentyFourHour = true
            Format.followPhoneClock(c.activity)
        }
    }

    @Test fun aGuardedSummerCoolFanCanBeEditedWithoutAcceptingOrChangingTheWake() {
        val original = requireNotNull(repo.tonightsProfile())
        val summer = io.github.willzy12h.nocturne.core.plan.Presets.summerCool.copy(
            id = original.id, wakeSource = original.wakeSource, days = original.days)
        runBlocking { repo.saveProfile(summer) }
        nextAlarm(sunday.withHour(23).withMinute(0).withSecond(3))
        val before = repo.profiles.value
        val reading = ui.graph.link.status.value
        tag("tonight-start").assertTextEquals(ui.s(R.string.quiet_confirm_wake))
        tap("stage-select-1")
        val slider = tag("stage-slider-1").performScrollTo().assertIsEnabled()
        slider.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(65f) }
        ui.waitUntil { ui.model.settings.value.tonightStageFans?.values?.get(0) == 65 }
        assertNull(ui.model.startPreview(summer).plan)
        assertNull(repo.settings.value.tonightOverride)
        assertEquals(before, repo.profiles.value)
        assertEquals(reading, ui.graph.link.status.value)
        assertNull(repo.activeNight.value)
        ui.capture("summer-planning")
        tap("tonight-start")
        assertNull(repo.activeNight.value)
        c.onNodeWithText(ui.s(R.string.guard_confirm_time, Format.dayClock(monday))).assertIsDisplayed()
        dialogChoice(R.string.tonight_start_now)
        confirmed()
        assertEquals(12, requireNotNull(repo.activeNight.value).applied.programSteps.first().fanStep)
        assertEquals(before, repo.profiles.value)
    }

    @Test fun sundayAlarmChangedRemovedAndRevealedCannotRewriteMondaysReviewedNight() {
        val profiles = repo.profiles.value
        assertEquals(sunday, ui.graph.now())
        assertEquals(DayOfWeek.MONDAY, repo.settings.value.wakingDate(sunday).dayOfWeek)
        nextAlarm(later)
        tag("tonight-hero-wake").assertTextEquals(Format.clock(later))
        tag("tonight-fixed-wake").assertTextEquals(ui.s(R.string.review_alarm_from_phone, Format.clock(later)))
        nextAlarm(sunday.withHour(23).withMinute(0).withSecond(3))
        tag("tonight-start").assertTextEquals(ui.s(R.string.quiet_confirm_wake))
        tag("tonight-hero-wake").assertTextEquals(Format.clock(monday))
        tag("tonight-fixed-wake").assertTextEquals(ui.s(R.string.review_alarm_usual, Format.clock(monday)))
        ui.capture("guard-sunday")
        tap("tonight-start")
        assertNull(repo.activeNight.value)
        c.onNodeWithText(ui.s(R.string.guard_confirm_time, Format.dayClock(monday))).assertIsDisplayed()
        dialogChoice(R.string.tonight_start_now)
        confirmed()
        val original = requireNotNull(repo.activeNight.value)
        nextAlarm(later)
        confirmed()
        c.activityRule.scenario.recreate()
        confirmed()
        nextAlarm(null)
        confirmed()
        assertEquals(original.revision, repo.activeNight.value?.revision)
        stop()
        tag("tonight-new-wake").assertDoesNotExist()
        nextAlarm(monday)
        tag("tonight-start").assertTextEquals(ui.s(R.string.tonight_start_now))
        tag("tonight-hero-wake").assertTextEquals(Format.clock(monday))
        tag("tonight-resume-time").assertTextEquals(Format.clock(monday))
        tag("tonight-new-wake").assertDoesNotExist()
        ui.capture("guard-same")
        nextAlarm(later)
        tag("tonight-resume-time").assertTextEquals(Format.clock(monday)).assertHasNoClickAction()
        tag("tonight-resume").assertHasClickAction().assert(SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, ui.s(R.string.review_original_wake) + " " + Format.clock(monday)))
        tag("tonight-hero-wake").assertTextEquals(Format.clock(later))
        tag("tonight-start").assertTextEquals(ui.s(R.string.tonight_start_now)).assertHasClickAction()
        tag("tonight-new-wake").assertTextEquals("New wake & Off")
        tag("programme-changes").assertTextEquals("Wake moved")
        assertNull(repo.settings.value.tonightStageFans)
        ui.capture("guard-offer")
        nextAlarm(null)
        tag("tonight-new-wake").assertDoesNotExist()
        tag("tonight-start").assertTextEquals(ui.s(R.string.quiet_confirm_wake))
        tap("tonight-resume")
        confirmed()
        assertNull(repo.runtime.value.resumeOffer)
        tag("tonight-new-wake").assertDoesNotExist()
        tag("tonight-resume").assertDoesNotExist()
        ui.capture("guard-resumed")
        stop()
        nextAlarm(later)
        tap("tonight-wake-source")
        dialogChoice(R.string.wake_end_stopped)
        ui.waitUntil { repo.runtime.value.resumeOffer == null && !ui.model.busy.value }
        tag("tonight-resume").assertDoesNotExist()
        tag("tonight-hero-wake").assertTextEquals(Format.clock(later))
        assertNull(repo.activeNight.value)
        assertEquals(profiles, repo.profiles.value)
        assertEquals(protection, repo.settings.value.wakeProtection)
        assertEquals(Mode.STANDBY, ui.graph.link.status.value?.mode)
        ui.capture("guard-released")
    }
}
