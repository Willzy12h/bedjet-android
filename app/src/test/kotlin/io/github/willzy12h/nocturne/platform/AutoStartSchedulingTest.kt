package io.github.willzy12h.nocturne.platform

import io.github.willzy12h.nocturne.operationIntent
import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobScheduler
import android.content.Context
import android.content.Intent
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.ui.Format
import io.github.willzy12h.nocturne.widget.WidgetReading
import io.github.willzy12h.nocturne.widget.nightSummary
import io.github.willzy12h.nocturne.core.link.DemoBedJet
import io.github.willzy12h.nocturne.core.store.BackupCodec
import io.github.willzy12h.nocturne.core.store.PlatformSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** C8: observe the actual platform schedule, including loading new and legacy saved settings. */
@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class AutoStartSchedulingTest : PlatformGraphFixture() {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val device = "ble:AA:BB:CC:DD:EE:FF"

    private suspend fun setup(): Graph {
        val graph = fresh { Graph(context, DemoBedJet()) }
        graph.clock = Clock.fixed(Instant.parse("2026-10-26T20:00:00Z"), ZoneOffset.UTC)
        graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = device) }
        return graph
    }

    private fun pendingStarts() = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms
        .filter { shadowOf(it.operationIntent).savedIntent.component?.className ==
            "io.github.willzy12h.nocturne.platform.AutoStartReceiver" }

    private suspend fun explicit(graph: Graph, mode: String = "FIXED", fixed: Int = 1380, before: Int = 480) {
        val profile = graph.repository.profiles.value.first()
        val settings = BackupCodec.json.decodeFromString(PlatformSettings.serializer(), """
            {"autoStart":{"enabled":true,"mode":"$mode","fixedMinute":$fixed,
              "minutesBeforeWake":$before,"profileId":"${profile.id}","deviceId":"$device",
              "onlyIfCharging":false}}
        """.trimIndent())
        graph.repository.updateSettings { it.copy(platform = settings) }
    }

    @Test fun legacyChargingOptInSchedulesOneBedtimeAlarmInsteadOfPeriodicPolling() = runBlocking {
        val graph = setup()
        val profile = graph.repository.profiles.value.first().copy(bedtimeMinute = 22 * 60 + 30)
        graph.repository.saveProfile(profile)
        graph.repository.updateSettings { it.chooseTonight(profile.id, graph.now()).copy(
            platform = it.platform.copy(chargerAutoStart = true, chargerDevice = device)) }
        ChargerJobs.sync(graph)
        assertNull("The old periodic charging job must be cancelled",
            context.getSystemService(JobScheduler::class.java).getPendingJob(ChargerJobs.ID))
        assertEquals("Exactly one alarm must represent this night", 1, pendingStarts().size)
        assertEquals(Instant.parse("2026-10-26T22:30:00Z").toEpochMilli(), pendingStarts().single().triggerAtMs)
    }

    @Test fun explicitFixedTimeSchedulesWithoutRequiringChargingAndReplacesItsOwnAlarm() = runBlocking {
        val graph = setup()
        explicit(graph)
        repeat(3) { ChargerJobs.sync(graph) }
        assertEquals(1, pendingStarts().size)
        assertEquals(Instant.parse("2026-10-26T23:00:00Z").toEpochMilli(), pendingStarts().single().triggerAtMs)
        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(ChargerJobs.ID))
    }

    @Test fun anOptInReminderIsBoundToOneFutureOccurrenceAndWithdrawsWhenItMovesOrIsSkipped() = runBlocking {
        val graph = setup()
        explicit(graph)
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        PlatformNotifications.channel(context)
        ChargerJobs.sync(graph)
        assertEquals(1, pendingStarts().size)

        graph.repository.updateSettings { it.copy(platform = it.platform.copy(scheduledStartReminder = true)) }
        ChargerJobs.sync(graph)
        fun reminder() = pendingStarts().single {
            shadowOf(it.operationIntent).savedIntent.action == AutoStartReminder.ACTION
        }
        assertEquals(Instant.parse("2026-10-26T22:30:00Z").toEpochMilli(), reminder().triggerAtMs)
        val first = AutoStartSchedule.nextScheduled(graph)!!.ticket()
        val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
        AutoStartReminder.deliver(graph, first)
        assertNull(notifications.getNotification(AutoStartReminder.ID))

        graph.clock = Clock.fixed(Instant.parse("2026-10-26T22:31:00Z"), ZoneOffset.UTC)
        AutoStartReminder.deliver(graph, first)
        val posted = requireNotNull(notifications.getNotification(AutoStartReminder.ID))
        assertTrue(shadowOf(posted.contentIntent).savedIntent.getBooleanExtra("openTonight", false))
        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(ChargerJobs.ID))
        AutoStartReminder.deliver(graph, first)
        assertEquals(1, graph.repository.automation.value.claims.count { it.startsWith("start-reminder:") })

        graph.repository.updateSettings { old -> old.copy(platform = old.platform.copy(
            autoStart = old.platform.autoStart!!.copy(fixedMinute = 1410))) }
        ChargerJobs.sync(graph)
        assertNull(notifications.getNotification(AutoStartReminder.ID))
        AutoStartReminder.deliver(graph, first)
        assertNull(notifications.getNotification(AutoStartReminder.ID))
        assertEquals(Instant.parse("2026-10-26T23:00:00Z").toEpochMilli(), reminder().triggerAtMs)
        graph.clock = Clock.fixed(Instant.parse("2026-10-26T23:01:00Z"), ZoneOffset.UTC)
        val moved = AutoStartSchedule.nextScheduled(graph)!!.ticket()
        AutoStartReminder.deliver(graph, moved)
        assertNotNull(notifications.getNotification(AutoStartReminder.ID))
        assertTrue(AutoStartSchedule.setSkipped(graph, moved, true))
        assertNull(notifications.getNotification(AutoStartReminder.ID))
        AutoStartReminder.deliver(graph, moved)
        assertNull(notifications.getNotification(AutoStartReminder.ID))
    }

    @Test fun skippingAnOccurrenceSurvivesRestartAndUndoRestoresThatExactAlarm() = runBlocking {
        val graph = setup()
        explicit(graph)
        val today = AutoStartSchedule.nextScheduled(graph)!!
        assertTrue(AutoStartSchedule.setSkipped(graph, today.ticket(), true))
        assertEquals(today.startAt.plusDays(1), AutoStartSchedule.nextScheduled(graph)!!.startAt)
        val restarted = fresh { Graph(context, DemoBedJet()) }.apply { clock = graph.clock }
        val shown = AutoStartSchedule.nextEditable(restarted)!!
        assertEquals(today.key, shown.key)
        assertTrue(AutoStartSchedule.claimed(restarted, shown.key))
        assertTrue(AutoStartSchedule.setSkipped(restarted, shown.ticket(), false))
        assertEquals(today, AutoStartSchedule.nextScheduled(restarted))
        assertEquals(today.startAt.toInstant().toEpochMilli(), pendingStarts().single().triggerAtMs)
    }

    @Test fun movedWakeOnTheSameDateStaysSkippedButADifferentNightStillRuns() = runBlocking {
        val graph = setup()
        explicit(graph, mode = "BEFORE_WAKE", before = 480)
        graph.repository.updateSettings { it.copy(tonightOverride = io.github.willzy12h.nocturne.core.plan.TonightOverride(
            "2026-10-27T07:00Z", graph.now().toString())) }
        val first = AutoStartSchedule.nextEditable(graph)!!
        assertTrue(AutoStartSchedule.setSkipped(graph, first.ticket(), true))
        graph.repository.updateSettings { it.copy(tonightOverride = io.github.willzy12h.nocturne.core.plan.TonightOverride(
            "2026-10-27T08:00Z", graph.now().toString())) }
        val updated = AutoStartSchedule.nextEditable(graph)!!
        assertEquals(first.key, updated.key)
        assertEquals(first.startAt.plusHours(1), updated.startAt)
        assertFalse(AutoStartSchedule.setSkipped(graph, first.ticket(), false))
        assertNotEquals(first.key, AutoStartSchedule.nextScheduled(graph)!!.key)
        graph.clock = Clock.fixed(updated.startAt.plusMinutes(1).toInstant(), ZoneOffset.UTC)
        assertFalse(AutoStartSchedule.setSkipped(graph, updated.ticket(), false))
        assertFalse(ChargerJobs.enqueue(graph, updated.ticket()))
        assertNotEquals(first.key, AutoStartSchedule.nextScheduled(graph)!!.key)
    }

    @Test fun oneSkippedLocalDateDoesNotSkipTheNightAfterTheClocksChange() = runBlocking {
        val graph = setup()
        val zone = java.time.ZoneId.of("Europe/London")
        graph.clock = Clock.fixed(Instant.parse("2026-10-24T19:00:00Z"), zone)
        explicit(graph, fixed = 23 * 60)
        val tonight = AutoStartSchedule.nextEditable(graph)!!
        assertTrue(AutoStartSchedule.setSkipped(graph, tonight.ticket(), true))
        val tomorrow = AutoStartSchedule.nextScheduled(graph)!!
        assertEquals(tonight.startAt.toLocalDate().plusDays(1), tomorrow.startAt.toLocalDate())
        assertEquals(25L, java.time.Duration.between(tonight.startAt, tomorrow.startAt).toHours())
    }

    @Test fun skippingTheRepeated0130StillArmsTheFollowingDaysFixedStart() = runBlocking {
        val graph = setup()
        val zone = java.time.ZoneId.of("Europe/London")
        graph.clock = Clock.fixed(Instant.parse("2026-10-24T23:10:00Z"), zone)
        explicit(graph, fixed = 90)
        val first = AutoStartSchedule.nextEditable(graph)!!
        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), first.startAt.toInstant())
        assertTrue(AutoStartSchedule.setSkipped(graph, first.ticket(), true))
        val next = Instant.parse("2026-10-26T01:30:00Z")
        assertEquals(next, AutoStartSchedule.nextScheduled(graph)!!.startAt.toInstant())
        assertEquals(next.toEpochMilli(), pendingStarts().single().triggerAtMs)
    }

    @Test fun skippingARepeatedWakeSkipsBothRelativeOccurrences() = runBlocking {
        val graph = setup()
        val zone = java.time.ZoneId.of("Europe/London")
        graph.clock = Clock.fixed(Instant.parse("2026-10-24T23:10:00Z"), zone)
        val profile = graph.repository.profiles.value.first()
        graph.repository.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(defaultWakeMinute = 90)))
        explicit(graph, mode = "BEFORE_WAKE", before = 60)
        val first = AutoStartSchedule.nextEditable(graph)!!
        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), first.wakeAt!!.toInstant())
        assertTrue(AutoStartSchedule.setSkipped(graph, first.ticket(), true))
        val next = AutoStartSchedule.nextScheduled(graph)!!
        assertEquals(Instant.parse("2026-10-26T01:30:00Z"), next.wakeAt!!.toInstant())
        assertEquals(Instant.parse("2026-10-26T00:30:00Z").toEpochMilli(), pendingStarts().single().triggerAtMs)
    }

    @Test fun relativeStartUsesTheAcceptedNextAlarmEvenForAFixedWakeProfile() = runBlocking {
        val graph = setup()
        val profile = graph.repository.profiles.value.first()
        graph.repository.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(useAlarm = false)))
        val alarm = context.getSystemService(AlarmManager::class.java)
        alarm.setAlarmClock(AlarmManager.AlarmClockInfo(Instant.parse("2026-10-27T07:30:00Z").toEpochMilli(), io.github.willzy12h.nocturne.clockAlarmShow(context)),
            PendingIntent.getBroadcast(context, 919, Intent("test.next-alarm"), PendingIntent.FLAG_IMMUTABLE))
        explicit(graph, mode = "BEFORE_WAKE")
        ChargerJobs.sync(graph)
        assertEquals(1, pendingStarts().size)
        assertEquals(Instant.parse("2026-10-26T23:30:00Z").toEpochMilli(), pendingStarts().single().triggerAtMs)
    }

    @Test fun absentAlarmUsesTheChosenProfilesWakeFallback() = runBlocking {
        val graph = setup()
        val profile = graph.repository.profiles.value.first()
        graph.repository.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(defaultWakeMinute = 7 * 60)))
        explicit(graph, mode = "BEFORE_WAKE")
        ChargerJobs.sync(graph)
        assertEquals(1, pendingStarts().size)
        assertEquals(Instant.parse("2026-10-26T23:00:00Z").toEpochMilli(), pendingStarts().single().triggerAtMs)
    }

    @Test fun widgetNamesTheNextEligibleDayAndTimeAfterSkipUndoQueueAndClaim() = runBlocking {
        // The idle widget reads the application's graph, including the native job queue.
        val graph = context.graph
        graph.clock = Clock.fixed(Instant.parse("2026-10-26T20:00:00Z"), ZoneOffset.UTC)
        graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = device) }
        explicit(graph)
        val today = requireNotNull(AutoStartSchedule.nextScheduled(graph))
        fun checkDay(offset: Long) {
            val at = today.startAt.plusDays(offset)
            assertEquals(at, AutoStartSchedule.nextScheduled(graph)?.startAt)
            val widget = requireNotNull(nightSummary(context, null, WidgetReading(null, null, null),
                graph.repository.runtime.value))
            assertEquals(today.profile.name, widget.name)
            assertEquals(context.getString(R.string.widget_night_starts, Format.dayClock(at)), widget.time)
            assertFalse(widget.running)
        }
        checkDay(0)
        assertTrue(AutoStartSchedule.setSkipped(graph, today.ticket(), true))
        checkDay(1)
        assertTrue(AutoStartSchedule.setSkipped(graph, today.ticket(), false))
        checkDay(0)
        graph.clock = Clock.fixed(today.startAt.toInstant(), ZoneOffset.UTC)
        assertTrue(ChargerJobs.enqueue(graph, today.ticket()))
        checkDay(1)
        assertTrue(graph.repository.claimAutomation("charger:${today.key}"))
        context.getSystemService(JobScheduler::class.java).cancel(ChargerJobs.ID)
        checkDay(1)
    }

    @Test fun aSkippedStartBeforeMidnightDoesNotHideTheFollowingDaysValidWindow() = runBlocking {
        val graph = setup()
        explicit(graph)
        graph.clock = Clock.fixed(Instant.parse("2026-10-22T23:50:00Z"), ZoneOffset.UTC)
        graph.repository.updateSettings { state -> state.copy(platform = state.platform.copy(
            autoStart = state.platform.autoStart!!.copy(fixedByDay = mapOf("THURSDAY" to 1435, "FRIDAY" to 5)))) }
        val first = AutoStartSchedule.nextEditable(graph)!!
        assertTrue(AutoStartSchedule.setSkipped(graph, first.ticket(), true))
        val next = AutoStartSchedule.nextScheduled(graph)!!
        assertEquals("2026-10-23T00:05Z", next.startAt.toString())
        graph.clock = Clock.fixed(Instant.parse("2026-10-23T00:06:00Z"), ZoneOffset.UTC)
        assertEquals(next, AutoStartSchedule.nextScheduled(graph))
        assertEquals(next, AutoStartSchedule.due(graph))
        graph.clock = Clock.fixed(Instant.parse("2026-10-23T00:19:59Z"), ZoneOffset.UTC)
        assertEquals(next, AutoStartSchedule.due(graph, next.ticket()))
        assertEquals(next, AutoStartSchedule.due(graph))
        graph.clock = Clock.offset(graph.clock, java.time.Duration.ofSeconds(1))
        assertNull(AutoStartSchedule.due(graph, next.ticket()))
        assertNull(AutoStartSchedule.due(graph))
    }

    @Test fun deletingAndRestoringABuiltInCannotEnableItsStartOrTonightChoice() = runBlocking {
        val graph = setup()
        explicit(graph)
        val profile = AutoStartSchedule.nextScheduled(graph)!!.profile
        graph.repository.updateSettings { it.chooseTonight(profile.id, graph.now()) }
        graph.repository.deleteProfile(profile.id)
        graph.repository.restoreBuiltInProfiles()
        val restarted = fresh { Graph(context, DemoBedJet()) }.apply { clock = graph.clock }
        assertNotNull(restarted.repository.profile(profile.id))
        val saved = restarted.repository.settings.value
        assertFalse(saved.platform.autoStart!!.enabled)
        assertNull(saved.platform.autoStart!!.profileId)
        assertNull(saved.tonightChoice)
        assertNull(AutoStartSchedule.nextScheduled(restarted))
    }

    @Test fun enteringDemoCancelsTheRealAutomaticStart() = runBlocking {
        val graph = setup()
        explicit(graph)
        ChargerJobs.sync(graph)
        assertEquals(1, pendingStarts().size)
        graph.repository.updateSettings { it.copy(demoMode = true) }
        ChargerJobs.sync(graph)
        assertTrue(pendingStarts().isEmpty())
        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(ChargerJobs.ID))
        assertTrue(graph.repository.automation.value.claims.isEmpty())
    }
}
