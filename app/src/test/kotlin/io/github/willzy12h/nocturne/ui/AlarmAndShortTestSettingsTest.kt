package io.github.willzy12h.nocturne.ui

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Intent
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.App
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.WakeProtection
import io.github.willzy12h.nocturne.core.plan.WakingDayRule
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
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
class AlarmAndShortTestSettingsTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT) { f, _ ->
        f.graph.clock = Clock.fixed(Instant.parse("2026-10-26T22:30:00Z"), ZoneOffset.UTC)
    }
    @get:Rule val rules = ui.rules

    @Test fun recheckSeparatesASamsungSuggestionFromTheWakeAndClearsOldDecisions() {
        val repo = ui.graph.repository
        val app = RuntimeEnvironment.getApplication() as App
        val clock = app.getSystemService(AlarmManager::class.java)
        val fire = PendingIntent.getBroadcast(app, 946, Intent("test.wake.suggestion"), PendingIntent.FLAG_IMMUTABLE)
        shadowOf(fire).setCreatorPackage("com.sec.android.app.clockpackage")
        val profile = requireNotNull(repo.tonightsProfile())
        runBlocking {
            repo.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(useAlarm = true)))
            repo.updateSettings { it.copy(wakePreference = WakePreference.CONFIRM_PHONE,
                wakeProtection = WakeProtection(WakingDayRule(645, 300, 690))) }
        }
        ui.tab(ui.s(R.string.tab_settings))
        ui.compose.openSettingsPage("night")
        val reported = ui.graph.now().plusHours(8).plusMinutes(15)
        clock.setAlarmClock(AlarmManager.AlarmClockInfo(reported.toInstant().toEpochMilli(), fire), fire)
        fun checkResult() = ui.compose.onNodeWithTag("alarm-check-result")
        ui.control("Re-check alarm").performClick()
        checkResult().assertTextContains("Samsung Clock", substring = true)
            .assertTextContains("6:45", substring = true).assertTextContains("10:45", substring = true)
            .assertTextContains("Choose which time", substring = true)
        ui.control("Re-check alarm").performClick()
        checkResult().assertTextContains("Phone time unchanged", substring = true)
        runBlocking { repo.updateSettings { it.copy(wakePreference = WakePreference.SCHEDULE) } }
        ui.waitUntil { ui.model.alarmCheck.value == null }
        checkResult().assertDoesNotExist()
        ui.control("Re-check alarm").performClick()
        checkResult().assertTextContains("Scheduled wake 10:45", substring = true)
        assertNull(repo.activeNight.value)
    }

    @Test fun movingTheEarlierSamsungEventRevealsTheOrdinaryAlarmOnlyWhenAndroidReportsItFirst() {
        // Two distinct PendingIntents from the same clock. Their purpose is known only to this fixture.
        val repo = ui.graph.repository
        val app = RuntimeEnvironment.getApplication() as App
        val clock = app.getSystemService(AlarmManager::class.java)
        ui.graph.clock = Clock.fixed(Instant.parse("2026-12-31T01:46:00Z"), ZoneOffset.UTC)
        val day = ui.graph.now().toLocalDate().atStartOfDay(ZoneOffset.UTC)
        fun event(id: Int) = PendingIntent.getBroadcast(app, id, Intent("test.clock.event"), PendingIntent.FLAG_IMMUTABLE)
            .also { shadowOf(it).setCreatorPackage("com.sec.android.app.clockpackage") }
        val early = event(947)
        val ordinary = event(948)
        fun move(id: PendingIntent, minute: Int) {
            clock.cancel(id)
            clock.setAlarmClock(AlarmManager.AlarmClockInfo(day.plusMinutes(minute.toLong()).toInstant().toEpochMilli(), id), id)
        }
        fun checkReport(minute: Int): SemanticsNodeInteraction {
            val instant = day.plusMinutes(minute.toLong()).toInstant()
            assertEquals(instant.toEpochMilli(), requireNotNull(clock.nextAlarmClock).triggerTime)
            ui.control("Re-check alarm").performClick()
            assertEquals(instant, ui.model.nextAlarm.value?.time?.toInstant())
            ui.compose.waitForIdle()
            ui.compose.onNodeWithTag("feedback-bubble").assertDoesNotExist()
            return ui.compose.onNodeWithTag("alarm-check-result")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                .assertTextContains("Samsung Clock", substring = true)
                .assertTextContains(Format.clockOfDay(minute), substring = true)
        }
        val profile = requireNotNull(repo.tonightsProfile())
        runBlocking {
            repo.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(useAlarm = true)))
            repo.updateSettings { it.copy(wakePreference = WakePreference.FOLLOW_PHONE,
                wakeProtection = WakeProtection(WakingDayRule(420, 300, 690))) }
        }
        ui.tab(ui.s(R.string.tab_settings))
        ui.compose.openSettingsPage("night")
        try {
            val recheck = ui.control(ui.s(R.string.recovery_recheck_alarm)).getUnclippedBoundsInRoot()
            val help = ui.compose.onNodeWithTag("alarm-details").getUnclippedBoundsInRoot()
            // At 320 dp and double text, each link needs its own row.
            assertTrue("Re-check $recheck, help $help", help.top >= recheck.bottom)
            ui.checkControl(ui.compose.onNodeWithTag("alarm-details"), "Alarm help")
            move(ordinary, 645)
            for (minute in listOf(405, 420, 480)) {
                move(early, minute)
                checkReport(minute).assertTextContains("will use this time", substring = true)
            }
            move(early, 240)
            for (minute in listOf(426, 480, 600, 645)) {
                move(ordinary, minute)
                checkReport(240).assertTextContains("Outside your usual wake window", substring = true)
                    .assertTextContains("Confirm your usual wake", substring = true)
                    .assertTextContains(Format.clockOfDay(420), substring = true)
                assertFalse(requireNotNull(ui.model.alarmCheck.value).contains(Format.clockOfDay(minute)))
            }
            move(early, 660)
            checkReport(645).assertTextContains("will use this time", substring = true)
            move(ordinary, 426)
            checkReport(426).assertTextContains("will use this time", substring = true)
            assertNull(repo.activeNight.value)
            assertNull(repo.settings.value.tonightOverride)
        } finally {
            clock.cancel(early)
            clock.cancel(ordinary)
        }
    }

    @Test fun recheckReadsTheNewAndroidAlarmEveryTimeAndStatesSourceAndFallback() {
        ui.tab(ui.s(R.string.tab_settings))
        ui.compose.openSettingsPage("night")
        val app = RuntimeEnvironment.getApplication() as App
        val fire = PendingIntent.getBroadcast(app, 613, Intent("test.ux.alarm"), PendingIntent.FLAG_IMMUTABLE)
        shadowOf(fire).setCreatorPackage("com.sec.android.app.clockpackage")
        app.getSystemService(AlarmManager::class.java).setAlarmClock(
            AlarmManager.AlarmClockInfo(ui.graph.clock.millis() + 5 * 60_000, fire), fire)
        ui.control("Re-check alarm").performClick()
        ui.waitUntil { ui.model.nextAlarm.value?.creator == "com.sec.android.app.clockpackage" }
        ui.compose.onNodeWithTag("alarm-check-result").assertTextContains("Samsung Clock", substring = true)
            .assertTextContains("too early", substring = true).assertTextContains("Profile wake", substring = true)
        app.getSystemService(AlarmManager::class.java).cancel(fire)
        ui.control("Re-check alarm").performClick()
        ui.waitUntil { ui.model.nextAlarm.value == null }
        ui.compose.onNodeWithTag("alarm-check-result").assertTextContains("Android reported no next alarm", substring = true)
    }

    @Test fun shortTestPreviewNamesTargetAndPhasesAndCancelDoesNotStart() {
        ui.tab(ui.s(R.string.tab_settings))
        ui.compose.openSettingsPage("night")
        ui.compose.onNodeWithText("Preview five-minute test").performScrollTo().performClick()
        ui.compose.onNodeWithText("Start five-minute test?").assertIsDisplayed()
        ui.compose.onNodeWithText("Demo BedJet · BedJet slot 3").assertExists()
        ui.compose.onNodeWithText("2 minutes", substring = true).assertExists()
        assertNull(ui.graph.repository.activeNight.value)
        ui.control("Cancel", scroll = false).performClick()
        assertNull(ui.graph.repository.activeNight.value)
        assertTrue(ui.graph.repository.history.value.none { it.isTestRun })
    }

    @Test fun onlyThePositiveConfirmationStartsAMarkedTestThroughTheOwner() {
        ui.tab(ui.s(R.string.tab_settings))
        ui.compose.openSettingsPage("night")
        ui.compose.onNodeWithText("Preview five-minute test").performScrollTo().performClick()
        assertNull(ui.graph.repository.activeNight.value)
        ui.control("Start test", scroll = false).performClick()
        ui.waitUntil { ui.graph.repository.activeNight.value?.confidence ==
            io.github.willzy12h.nocturne.core.night.Confidence.CONFIRMED && ui.graph.actions.busy.value.runningLabel == null }
        assertTrue(ui.graph.repository.activeNight.value!!.isTestRun)
        assertTrue(ui.graph.repository.history.value.single().isTestRun)
        assertTrue(ui.model.history.value.isEmpty())
    }
}
