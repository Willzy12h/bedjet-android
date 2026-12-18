package io.github.willzy12h.nocturne.platform

import io.github.willzy12h.nocturne.operationIntent
import android.Manifest
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.Context
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.core.link.DemoBedJet
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.night.OutcomeKind
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class) @Config(sdk=[34])
class PlatformAdapterTest : io.github.willzy12h.nocturne.platform.PlatformGraphFixture() {
    private val context:Context=RuntimeEnvironment.getApplication()
    @Test fun reminderPermissionThenDuplicateSuppressionAndPreviewIntent() = runBlocking {
        val graph=context.graph
        graph.clock=Clock.fixed(Instant.parse("2026-10-22T22:00:00Z"),ZoneOffset.UTC)
        val repo=graph.repository; val profile=repo.profiles.value.first().copy(bedtimeMinute=22*60+30)
        repo.saveProfile(profile)
        repo.updateSettings {it.chooseTonight(profile.id,graph.now()).copy(platform=it.platform.copy(bedtimeReminder=true))}
        PlatformNotifications.channel(context)
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val bedtime=graph.now().plusMinutes(30)
        assertFalse(BedtimeReminders.deliver(graph,profile.id,bedtime))
        assertTrue(repo.automation.value.claims.isEmpty())
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(BedtimeReminders.deliver(graph,profile.id,bedtime))
        assertFalse(BedtimeReminders.deliver(graph,profile.id,bedtime))
        val notification=shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(PlatformNotifications.REMINDER_ID)
        assertEquals(PlatformActionActivity::class.java.name,shadowOf(notification.contentIntent).savedIntent.component!!.className)
        graph.clock=Clock.offset(graph.clock,Duration.ofHours(3))
        assertFalse(BedtimeReminders.deliver(graph,profile.id,bedtime))
    }
    @Test fun fridayOnlyReminderRearmsForNextWeekAfterTodaysReminderHasPassed() = runBlocking {
        val graph = context.graph
        graph.clock = Clock.fixed(Instant.parse("2026-11-27T23:00:00Z"), ZoneOffset.UTC)
        val repo = graph.repository
        val profile = repo.profiles.value.first().copy(bedtimeMinute = 22 * 60 + 30)
        repo.saveProfile(profile)
        repo.setWeeklyFallback(null)
        repo.setWeeklyProfile(DayOfWeek.FRIDAY, profile.id)
        repo.updateSettings { it.copy(platform = it.platform.copy(bedtimeReminder = true, reminderMinutes = 30)) }

        BedtimeReminders.sync(graph)

        val alarms = shadowOf(context.getSystemService(android.app.AlarmManager::class.java)).scheduledAlarms
        val reminder = alarms.single {
            shadowOf(it.operationIntent).savedIntent.component?.className == BedtimeReminderReceiver::class.java.name
        }
        assertEquals(Instant.parse("2026-12-04T22:00:00Z").toEpochMilli(), reminder.triggerAtMs)
    }
    @Test fun reminderAtMidnightUsesThatWeekdayAndOneClaimForTheWholeEvening() = runBlocking {
        val repo = context.graph.repository
        val friday = repo.profiles.value.first().copy(bedtimeMinute = 30)
        val saturday = repo.profiles.value[1].copy(bedtimeMinute = 45)
        val list = listOf(friday, saturday)
        val settings = repo.settings.value.let { it.copy(platform = it.platform.copy(bedtimeReminder = true),
            weeklySchedule = io.github.willzy12h.nocturne.core.store.WeeklySchedule()
                .withProfile(DayOfWeek.FRIDAY, friday.id).withProfile(DayOfWeek.SATURDAY, saturday.id)) }
        val start = ZonedDateTime.parse("2026-10-22T23:00Z")
        val reminder = BedtimeReminders.next(settings, list, start, emptyList())!!
        assertEquals(friday.id, reminder.profile)
        assertEquals("reminder:2026-10-22", reminder.claim)
        val late = friday.copy(bedtimeMinute = 1350)
        val other = BedtimeReminders.next(settings, listOf(late, saturday), start, listOf(reminder.claim))!!
        assertEquals("reminder:2026-10-23", other.claim)
        assertEquals(other.claim, BedtimeReminders.occurrence(settings, listOf(late, saturday), saturday,
            LocalDate.parse("2026-10-24"), ZoneOffset.UTC)!!.claim)
    }

    @Test fun changingClocksKeepTheSameBookedOccurrenceAndOnlyAConfirmedNightSuppressesIt() = runBlocking {
        val graph = context.graph
        val zone = ZoneId.of("Europe/London")
        val repo = graph.repository
        val profile = repo.profiles.value.first().copy(bedtimeMinute = 90)
        repo.saveProfile(profile)
        repo.setWeeklyProfile(DayOfWeek.SUNDAY, profile.id)
        repo.updateSettings { it.copy(platform = it.platform.copy(bedtimeReminder = true)) }
        val settings = repo.settings.value
        fun at(date: String) = BedtimeReminders.occurrence(settings, repo.profiles.value, profile, LocalDate.parse(date), zone)!!
        assertEquals("2026-03-29T02:30+01:00[Europe/London]", at("2026-03-29").bedtime.toString())
        val reminder = at("2026-10-25")
        assertEquals("2026-10-25T01:30+01:00[Europe/London]", reminder.bedtime.toString())
        val now = reminder.due
        graph.clock = Clock.fixed(now.toInstant(), zone)
        val end = now.plusHours(7).toString()
        val night = io.github.willzy12h.nocturne.core.night.ActiveNight("running", profile.id, now.minusHours(1).toString(),
            end, false, 1, end, end, confidence = io.github.willzy12h.nocturne.core.night.Confidence.CONFIRMED)
        assertTrue(BedtimeReminders.alreadyStarted(night, reminder, now))
        assertFalse(BedtimeReminders.alreadyStarted(night.copy(isNap = true), reminder, now))
        assertFalse(BedtimeReminders.alreadyStarted(night.copy(trackingManual = true), reminder, now))
        assertFalse(BedtimeReminders.alreadyStarted(night.copy(confidence =
            io.github.willzy12h.nocturne.core.night.Confidence.UNKNOWN), reminder, now))
        PlatformNotifications.channel(context)
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        repo.setActiveNight(night)
        assertFalse(BedtimeReminders.deliver(graph, profile.id, reminder.bedtime))
        assertFalse(reminder.claim in repo.automation.value.claims)
        repo.setActiveNight(null)
        assertFalse(BedtimeReminders.deliver(graph, profile.id, reminder.bedtime.withLaterOffsetAtOverlap()))
        assertTrue(BedtimeReminders.deliver(graph, profile.id, reminder.bedtime))
        assertFalse(BedtimeReminders.deliver(graph, profile.id, reminder.bedtime))
    }

    @Test fun fullBatteryWithoutPowerIsNotCharging() {
        // Seed the system-only sticky battery broadcast; Robolectric has no public replacement setter.
        @Suppress("DEPRECATION")
        context.sendStickyBroadcast(android.content.Intent(android.content.Intent.ACTION_BATTERY_CHANGED)
            .putExtra(android.os.BatteryManager.EXTRA_STATUS,android.os.BatteryManager.BATTERY_STATUS_FULL)
            .putExtra(android.os.BatteryManager.EXTRA_PLUGGED,0))
        assertFalse(ChargerJobs.charging(context))
    }
    @Test fun autoStartSchedulerUsesOneAlarmAndCancelsOnDisableWithoutCollidingWithWorkManager() = runBlocking {
        // WorkManager is a runtime-only Glance transitive dependency, not a new compile dependency.
        val builder=Class.forName("androidx.work.Configuration\$Builder").getConstructor().newInstance()
        val workRange=builder.javaClass.getMethod("build").invoke(builder)
        val min=workRange.javaClass.getMethod("getMinJobSchedulerId").invoke(workRange) as Int
        val max=workRange.javaClass.getMethod("getMaxJobSchedulerId").invoke(workRange) as Int
        assertFalse(ChargerJobs.ID in min..max)
        val graph=fresh { Graph(context,DemoBedJet()) }
        val scheduler=context.getSystemService(JobScheduler::class.java)
        val alarms=shadowOf(context.getSystemService(android.app.AlarmManager::class.java))
        fun automaticAlarms() = alarms.scheduledAlarms.filter {
            shadowOf(it.operationIntent).savedIntent.component?.className == AutoStartReceiver::class.java.name
        }
        val device="ble:AA:BB:CC:DD:EE:FF"
        graph.repository.updateSettings {it.copy(demoMode=false,targetDevice=device,platform=it.platform.copy(
            autoStart=io.github.willzy12h.nocturne.core.store.AutoStartSettings(enabled=true,
                profileId=graph.repository.profiles.value.first().id,deviceId=device)))}
        ChargerJobs.sync(graph);ChargerJobs.sync(graph)
        assertNull(scheduler.getPendingJob(ChargerJobs.ID))
        val alarm=automaticAlarms().single()
        assertEquals(0L,alarm.intervalMs)
        assertTrue(alarm.operationIntent!!.isImmutable)
        graph.repository.updateSettings {it.copy(platform=it.platform.copy(autoStart=it.platform.autoStart!!.copy(enabled=false)))}
        ChargerJobs.sync(graph)
        assertTrue(automaticAlarms().isEmpty())
        assertNull(scheduler.getPendingJob(ChargerJobs.ID))
    }
    @Test fun manualHandoverUsesCoordinatorSuspendResume() = runBlocking {
        lateinit var graph:Graph
        graph=fresh { Graph(context,DemoBedJet(now={graph.now()})) }
        graph.repository.updateSettings {it.copy(demoMode=true)}
        assertEquals(OutcomeKind.LOCAL,graph.platform.handover.release().kind)
        assertTrue(graph.sessions.released.value)
        assertEquals(OutcomeKind.LOCAL,graph.platform.handover.takeBack().kind)
        assertFalse(graph.sessions.released.value)
    }
}
