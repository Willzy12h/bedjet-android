package io.github.willzy12h.nocturne.platform

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.core.link.BedJetLink
import io.github.willzy12h.nocturne.core.link.DemoBedJet
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.store.AutoStartMode
import io.github.willzy12h.nocturne.core.store.AutoStartSettings
import io.github.willzy12h.nocturne.core.store.ScheduledWake
import io.github.willzy12h.nocturne.core.store.WakePreference
import io.github.willzy12h.nocturne.core.plan.WakeProtection
import io.github.willzy12h.nocturne.core.plan.WakingDayRule
import io.github.willzy12h.nocturne.night.AlarmExplanation
import io.github.willzy12h.nocturne.night.AlarmSource
import io.github.willzy12h.nocturne.night.NightActions.Command
import io.github.willzy12h.nocturne.night.OutcomeKind
import io.github.willzy12h.nocturne.night.description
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

@RunWith(RobolectricTestRunner::class) @Config(sdk = [34])
class AutoStartExecutionTest : PlatformGraphFixture() {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val device = "ble:AA:BB:CC:DD:EE:FF"
    private suspend fun setup(link: (DemoBedJet) -> BedJetLink = { it }): Graph {
        lateinit var graph: Graph
        graph = fresh { Graph(context, link(DemoBedJet(now = { graph.now() }))) }
        graph.clock = Clock.fixed(Instant.parse("2026-10-26T22:30:00Z"), ZoneOffset.UTC)
        val profile = graph.repository.profiles.value.first()
        graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = device,
            platform = it.platform.copy(autoStart = AutoStartSettings(enabled = true,
                profileId = profile.id, deviceId = device, fixedMinute = 22 * 60 + 30))) }
        graph.actions.confirmMs = 1
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        PlatformNotifications.channel(context)
        return graph
    }
    private fun alarm(at: String, creator: String? = "com.google.android.deskclock") {
        val fire = PendingIntent.getBroadcast(context, 922, Intent("test.auto.alarm"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (creator != null) shadowOf(fire).setCreatorPackage(creator)
        context.getSystemService(AlarmManager::class.java).setAlarmClock(
            AlarmManager.AlarmClockInfo(Instant.parse(at).toEpochMilli(), fire.takeIf { creator != null }), fire)
    }

    private suspend fun chooseWake(graph: Graph, source: ScheduledWake, skip: Boolean = true,
        mode: AutoStartMode = AutoStartMode.FIXED) {
        graph.repository.updateSettings { it.copy(platform = it.platform.copy(autoStart = it.platform.autoStart!!.copy(
            mode = mode, wakeMode = source, skipIfMissing = skip, specificWakeMinute = 6 * 60 + 15))) }
    }

    private suspend fun useMode(graph: Graph, mode: WakePreference) {
        val repo = graph.repository
        val p = repo.profiles.value.first()
        repo.saveProfile(p.copy(wakeSource = p.wakeSource.copy(useAlarm = true)))
        repo.updateSettings { it.copy(wakePreference = mode, wakeProtection = WakeProtection(WakingDayRule(645, 300, 690)),
            alarmPackages = setOf("com.sec.android.app.clockpackage")) }
    }

    @Test fun confirmationCannotBeGuessedByAnAutomaticStartOrInheritedFromAnOldTicket() = runBlocking {
        val graph = setup()
        useMode(graph, WakePreference.FOLLOW_PHONE)
        alarm("2026-10-27T06:30:00Z", "com.sec.android.app.clockpackage")
        chooseWake(graph, ScheduledWake.ALARM)
        val stale = requireNotNull(AutoStartSchedule.due(graph)).ticket()
        useMode(graph, WakePreference.CONFIRM_PHONE)
        assertNull(AutoStartSchedule.due(graph, stale))
        for (mode in AutoStartMode.entries) for (source in listOf(ScheduledWake.ALARM, ScheduledWake.INHERIT)) {
            chooseWake(graph, source, mode = mode)
            assertNull(AutoStartSchedule.nextScheduled(graph))
            ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
            assertNull(graph.repository.activeNight.value)
            assertTrue(graph.repository.history.value.isEmpty())
        }
        val wake = graph.now().plusHours(8)
        graph.repository.updateSettings { it.setWakeOverride(wake, graph.now()) }
        chooseWake(graph, ScheduledWake.INHERIT, mode = AutoStartMode.BEFORE_WAKE)
        ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
        val night = requireNotNull(graph.repository.activeNight.value)
        assertFalse(night.wakeFromAlarm)
        assertEquals(wake.toString(), night.wakeAt)
        assertTrue(night.wakeLocked)
    }

    @Test fun scheduleUsesTheSameMorningForBothStartModesAndNeverCountsTheMaskedEvent() = runBlocking {
        val graph = setup()
        useMode(graph, WakePreference.SCHEDULE)
        alarm("2026-10-27T06:30:00Z", "com.sec.android.app.clockpackage")
        for (mode in AutoStartMode.entries) {
            chooseWake(graph, ScheduledWake.ALARM, mode = mode)
            assertNull(AutoStartSchedule.nextScheduled(graph))
            chooseWake(graph, ScheduledWake.INHERIT, mode = mode)
            val next = requireNotNull(AutoStartSchedule.next(graph, graph.now().minusMinutes(1)))
            assertEquals(AutoStartWakeSource.PROFILE, next.wakeSource)
            assertEquals(Instant.parse("2026-10-27T10:45:00Z"), next.wakeAt!!.toInstant())
        }
        chooseWake(graph, ScheduledWake.INHERIT)
        ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
        val night = requireNotNull(graph.repository.activeNight.value)
        assertEquals(Instant.parse("2026-10-27T10:45:00Z"), java.time.ZonedDateTime.parse(night.wakeAt).toInstant())
        assertTrue(night.wakeLocked)
        assertFalse(night.wakeFromAlarm)
    }

    @Test fun aSharedWakeCannotReplaceAnInheritedFixedProfileEvenOnRelativeStarts() = runBlocking {
        val graph = setup()
        useMode(graph, WakePreference.FOLLOW_PHONE)
        val profile = graph.repository.profiles.value.first()
        graph.repository.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(useAlarm = false, defaultWakeMinute = 390)))
        alarm("2026-10-27T07:00:00Z", "com.sec.android.app.clockpackage")
        for (mode in AutoStartMode.entries) {
            chooseWake(graph, ScheduledWake.INHERIT, mode = mode)
            val next = requireNotNull(AutoStartSchedule.due(graph))
            assertEquals(Instant.parse("2026-10-27T06:30:00Z"), next.wakeAt!!.toInstant())
            assertEquals(AutoStartWakeSource.PROFILE, next.wakeSource)
        }
        ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
        val night = requireNotNull(graph.repository.activeNight.value)
        assertFalse(night.wakeFromAlarm)
        assertEquals(Instant.parse("2026-10-27T06:30:00Z"), java.time.ZonedDateTime.parse(night.wakeAt).toInstant())
    }

    @Test fun confirmedSamsungEventMustStillMatchAtTheLastTransportGuard() = runBlocking {
        var prepared = false
        var starts = 0
        val samsung = "com.sec.android.app.clockpackage"
        val graph = setup { demo -> object : BedJetLink by demo {
            override suspend fun prepareForStart() {
                demo.prepareForStart()
                prepared = true
                alarm("2026-10-27T10:45:00Z", samsung)
            }
            override suspend fun sendGuarded(command: ByteArray, beforeWrite: () -> Unit) {
                beforeWrite()
                if (command[0] == 0x01.toByte() && command[1].toInt() and 0xff in 0x80..0x85) starts++
                demo.send(command)
            }
        } }
        useMode(graph, WakePreference.CONFIRM_PHONE)
        alarm("2026-10-27T06:45:00Z", samsung)
        val offer = requireNotNull(AlarmSource.describe(context, graph.repository.settings.value))
        val request = graph.actions.capture(Command.START_NIGHT, graph.repository.profiles.value.first().id,
            requireIdentity = true).copy(confirmedPhoneAlarm = offer, reviewedWakePreference = WakePreference.CONFIRM_PHONE)
        val result = graph.actions.execute(request)
        assertTrue(result.message, prepared)
        assertEquals(0, starts)
        assertNotEquals(OutcomeKind.CONFIRMED, result.kind)
        assertTrue(graph.repository.history.value.none { it.bedJetRunConfirmed })
    }

    @Test fun queuedAlarmCannotRetimeTheNightAfterSwitchingToConfirm() = runBlocking {
        val (graph, sent) = startAlarmFollowingAutomaticNight()
        val original = graph.repository.activeNight.value
        alarm("2026-10-27T07:30:00Z", "approved.clock")
        graph.actions.submitAlarmChange()
        graph.repository.updateSettings { it.copy(wakePreference = WakePreference.CONFIRM_PHONE) }
        graph.actions.execute(graph.actions.capture(Command.RETRY_RETIME))
        assertEquals(original, graph.repository.activeNight.value)
        assertTrue(sent.isEmpty())
        assertNull(graph.repository.runtime.value.alarmInbox)
        assertNull(graph.repository.runtime.value.retime)
    }

    @Test fun fixedStartFollowsSelectedAlarmEvenOnAFixedWakeProfileAndKeepsThatChoice() = runBlocking {
        val graph = setup()
        val profile = graph.repository.profiles.value.first()
        graph.repository.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(useAlarm = false)))
        chooseWake(graph, ScheduledWake.ALARM)
        assertNull(AutoStartSchedule.due(graph))
        alarm("2026-10-27T07:30:00Z")
        val ticket = AutoStartSchedule.due(graph)!!.ticket()
        alarm("2026-10-27T07:20:00Z")
        assertNull(AutoStartSchedule.due(graph, ticket))
        ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
        val active = graph.repository.activeNight.value!!
        assertEquals(true, active.autoFollowAlarm)
        assertTrue(active.wakeFromAlarm)
        assertEquals(Instant.parse("2026-10-27T07:20:00Z"), java.time.ZonedDateTime.parse(active.wakeAt).toInstant())
        chooseWake(graph, ScheduledWake.USUAL)
        alarm("2026-10-27T07:45:00Z")
        graph.actions.perform(Command.RETIME)
        assertEquals(Instant.parse("2026-10-27T07:45:00Z"),
            java.time.ZonedDateTime.parse(graph.repository.activeNight.value!!.wakeAt).toInstant())
    }

    @Test fun noEligibleAlarmMeansSkipOrUsualForEitherStartMode() = runBlocking {
        val graph = setup()
        val profile = graph.repository.profiles.value.first()
        graph.repository.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(defaultWakeMinute = 7 * 60)))
        alarm("2026-10-27T07:30:00Z", "unapproved.clock")
        for (mode in AutoStartMode.entries) {
            chooseWake(graph, ScheduledWake.ALARM, mode = mode)
            assertNull(AutoStartSchedule.nextScheduled(graph))
            chooseWake(graph, ScheduledWake.ALARM, skip = false, mode = mode)
            val next = AutoStartSchedule.nextScheduled(graph)!!
            assertEquals(Instant.parse("2026-10-27T07:00:00Z"), next.wakeAt!!.toInstant())
            assertEquals(AutoStartWakeSource.PROFILE, next.wakeSource)
        }
    }

    @Test fun specificWakeIgnoresLaterAlarmAndRetainsTheSelectedMinute() = runBlocking {
        val graph = setup()
        chooseWake(graph, ScheduledWake.TIME)
        alarm("2026-10-27T07:30:00Z")
        ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
        val active = graph.repository.activeNight.value!!
        assertEquals(false, active.autoFollowAlarm)
        assertEquals(Instant.parse("2026-10-27T06:15:00Z"), java.time.ZonedDateTime.parse(active.wakeAt).toInstant())
        alarm("2026-10-27T07:45:00Z")
        graph.actions.perform(Command.RETIME)
        assertEquals(active, graph.repository.activeNight.value)
    }

    @Test fun chargingOffByDefaultStartsTheChosenProfileWithoutAGraceDelay() = runBlocking {
        val graph = setup()
        val chosen = graph.repository.profiles.value.first()
        val other = graph.repository.profiles.value.last()
        graph.repository.updateSettings { it.chooseTonight(other.id, graph.now()) }
        var grace = 0
        var countdown = 0
        ChargerRun(graph, { false }, { _, _ -> countdown++; true }, { grace++ }, { true }).execute()
        val night = graph.repository.activeNight.value
        assertNotNull("A fixed start must work when the charging option is off", night)
        assertEquals(chosen.id, night!!.profileId)
        assertEquals(Confidence.CONFIRMED, night.confidence)
        assertEquals(0, grace)
        assertEquals(0, countdown)
        val confirmation = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications
            .single { it.extras.getString("android.text").orEmpty().contains("confirmed", ignoreCase = true) }
        assertEquals(android.app.Notification.CATEGORY_STATUS, confirmation.category)
        assertNull(confirmation.sound)
        assertNull(confirmation.vibrate)
        assertTrue(confirmation.actions.isNullOrEmpty())
        val destination = shadowOf(confirmation.contentIntent).savedIntent
        assertTrue(destination.getBooleanExtra("openTonight", false))
        assertFalse(destination.hasExtra("command"))
    }

    @Test fun changingMondayStartInvalidatesTheCapturedTicketWithoutChangingTheAutomaticProfile() = runBlocking {
        val graph = setup()
        val now = graph.now()
        val first = requireNotNull(AutoStartSchedule.next(graph, now.minusMinutes(1)))
        graph.repository.updateSettings { saved ->
            val fixed = requireNotNull(saved.platform.autoStart)
            saved.copy(platform = saved.platform.copy(autoStart = fixed.copy(fixedByDay = mapOf("MONDAY" to 1395))))
        }
        val next = requireNotNull(AutoStartSchedule.next(graph))
        assertEquals(23, next.startAt.hour)
        assertEquals(15, next.startAt.minute)
        assertEquals(first.profile, next.profile)
        assertNull(AutoStartSchedule.due(graph, first.ticket()))
        assertNull(graph.repository.activeNight.value)
        graph.clock = Clock.offset(graph.clock, java.time.Duration.ofMinutes(45))
        assertEquals(next, AutoStartSchedule.due(graph, next.ticket()))
    }

    @Test fun aFixedOccurrenceRemainsScheduledDuringItsDeliveryWindow() = runBlocking {
        val graph = setup()
        val expected = AutoStartSchedule.nextScheduled(graph)!!
        graph.clock = Clock.offset(graph.clock, java.time.Duration.ofSeconds(1))
        assertEquals(expected.ticket(), AutoStartSchedule.nextScheduled(graph)?.ticket())
        graph.clock = Clock.offset(graph.clock, java.time.Duration.ofMinutes(15))
        assertNotEquals(expected.ticket(), AutoStartSchedule.nextScheduled(graph)?.ticket())
    }

    @Test fun aOneHourOffsetSurvivesTheChargingCountdown() = runBlocking {
        val graph = setup()
        graph.repository.updateSettings { it.copy(platform = it.platform.copy(autoStart =
            it.platform.autoStart!!.copy(mode = AutoStartMode.BEFORE_WAKE, minutesBeforeWake = 60, onlyIfCharging = true))) }
        alarm("2026-10-26T23:30:00Z")
        val ticket = AutoStartSchedule.due(graph)!!.ticket()
        ChargerRun(graph, { true }, { _, _ -> true }, {
            graph.clock = Clock.offset(graph.clock, java.time.Duration.ofMinutes(1))
        }, { true }, ticket).execute()
        assertEquals(Instant.parse("2026-10-26T23:30:00Z"),
            java.time.ZonedDateTime.parse(graph.repository.activeNight.value!!.wakeAt).toInstant())
    }

    @Test fun chargingOptInSkipsUnpluggedAndRetainsTheCancelGrace() = runBlocking {
        val graph = setup()
        graph.repository.updateSettings { it.copy(platform = it.platform.copy(autoStart = it.platform.autoStart!!.copy(onlyIfCharging = true))) }
        var grace = 0
        ChargerRun(graph, { false }, { _, _ -> true }, { grace++ }, { true }).execute()
        assertNull(graph.repository.activeNight.value)
        assertEquals(0, grace)
        ChargerRun(graph, { true }, { _, _ -> true }, {
            grace++
            graph.repository.claimAutomation("cancel:$device:2026-10-26")
        }, { true }).execute()
        assertEquals(1, grace)
        assertNull(graph.repository.activeNight.value)
        assertTrue(graph.repository.history.value.isEmpty())
    }

    @Test fun beforeWakeCapturesTheAcceptedAlarmForAFixedProfileWithoutInventingAUserOverride() = runBlocking {
        val graph = setup()
        val profile = graph.repository.profiles.value.first()
        graph.repository.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(useAlarm = false, defaultWakeMinute = 7 * 60)))
        alarm("2026-10-27T06:30:00Z")
        graph.repository.updateSettings { it.copy(platform = it.platform.copy(autoStart = it.platform.autoStart!!.copy(mode = AutoStartMode.BEFORE_WAKE))) }
        ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
        val night = graph.repository.activeNight.value
        assertNotNull(night)
        assertEquals(Instant.parse("2026-10-27T06:30:00Z"), java.time.ZonedDateTime.parse(night!!.wakeAt).toInstant())
        assertEquals("AUTO_START", night.wakeOrigin.name)
        assertNull(graph.repository.settings.value.tonightOverride)
        val description = AlarmExplanation.resolve(graph.repository.settings.value, profile, graph.now(),
            AlarmSource.describe(context, graph.repository.settings.value), night).description(context)
        assertTrue(description, description.contains("Auto-start", ignoreCase = true))
        assertFalse(description, description.contains("override", ignoreCase = true))
        alarm("2026-10-27T07:30:00Z")
        graph.actions.perform(Command.RETIME)
        assertEquals(night.wakeAt, graph.repository.activeNight.value!!.wakeAt)
        assertEquals(night.revision, graph.repository.activeNight.value!!.revision)
        assertFalse(graph.repository.profile(profile.id)!!.wakeSource.useAlarm)
    }

    @Test fun actualTonightOverrideKeepsItsUserProvenance() = runBlocking {
        val graph = setup()
        alarm("2026-10-27T07:30:00Z")
        val wake = graph.now().plusHours(8)
        graph.repository.updateSettings { it.setWakeOverride(wake, graph.now()).copy(platform = it.platform.copy(
            autoStart = it.platform.autoStart!!.copy(mode = AutoStartMode.BEFORE_WAKE))) }
        ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
        val night = graph.repository.activeNight.value
        assertNotNull(night)
        assertEquals(wake.toString(), night!!.wakeAt)
        assertEquals("OVERRIDE", night.wakeOrigin.name)
        assertEquals(wake.toString(), graph.repository.settings.value.tonightOverride!!.wakeAt)
        alarm("2026-10-27T08:30:00Z")
        graph.actions.submitAlarmChange()
        assertEquals(OutcomeKind.LOCAL, graph.actions.execute(graph.actions.capture(Command.RETRY_RETIME)).kind)
        assertEquals(night, graph.repository.activeNight.value)
    }

    @Test fun anAlarmFollowingAutomaticNightRetimesWhenTheAcceptedAlarmChanges() = runBlocking {
        val (graph, sent) = startAlarmFollowingAutomaticNight()
        val original = graph.repository.activeNight.value!!
        alarm("2026-10-27T07:30:00Z", "approved.clock")
        graph.actions.submitAlarmChange()

        val outcome = graph.actions.execute(graph.actions.capture(Command.RETRY_RETIME))

        assertEquals(outcome.message, OutcomeKind.CONFIRMED, outcome.kind)
        val updated = graph.repository.activeNight.value!!
        assertEquals(original.recordId, updated.recordId)
        assertEquals(original.revision + 1, updated.revision)
        assertEquals(Instant.parse("2026-10-27T07:30:00Z"), java.time.ZonedDateTime.parse(updated.wakeAt).toInstant())
        assertTrue(updated.wakeFromAlarm)
        assertEquals(Confidence.CONFIRMED, updated.confidence)
        assertTrue("The owner must write the newly confirmed programme", sent.isNotEmpty())
        assertNull(graph.repository.runtime.value.alarmInbox)
        assertNull(graph.repository.runtime.value.retime)
        assertNull(graph.repository.settings.value.tonightOverride)
    }

    @Test fun anUnchangedAcceptedAlarmDoesNotRewriteAnAutomaticNight() = runBlocking {
        val (graph, sent) = startAlarmFollowingAutomaticNight()
        val original = graph.repository.activeNight.value
        graph.actions.submitAlarmChange()

        val outcome = graph.actions.execute(graph.actions.capture(Command.RETRY_RETIME))

        assertEquals(OutcomeKind.LOCAL, outcome.kind)
        assertEquals(original, graph.repository.activeNight.value)
        assertTrue(sent.isEmpty())
        assertNull(graph.repository.runtime.value.alarmInbox)
        assertNull(graph.repository.runtime.value.retime)
    }

    @Test fun anUnacceptedAlarmDoesNotRewriteAnAutomaticNight() = runBlocking {
        val (graph, sent) = startAlarmFollowingAutomaticNight()
        val original = graph.repository.activeNight.value
        alarm("2026-10-27T07:30:00Z", "unapproved.clock")
        graph.actions.submitAlarmChange()

        val outcome = graph.actions.execute(graph.actions.capture(Command.RETRY_RETIME))

        assertEquals(OutcomeKind.LOCAL, outcome.kind)
        assertEquals(original, graph.repository.activeNight.value)
        assertTrue(sent.isEmpty())
        assertNull(graph.repository.runtime.value.alarmInbox)
        assertNull(graph.repository.runtime.value.retime)
    }

    @Test fun anEveningAutoStartBeforeBedtimeFollowsItsAlarmWhenItMoves() = runBlocking {
        // Four hours before a 01:00 alarm starts at 21:00, ahead of a 22:30 bedtime. Alarms count from an hour after
        // the start whatever the bedtime, so no agreed window is saved and the night follows the alarm to 01:15.
        val graph = setup()
        graph.clock = Clock.fixed(Instant.parse("2026-10-26T21:00:00Z"), ZoneOffset.UTC)
        val profile = graph.repository.profiles.value.first()
        graph.repository.saveProfile(profile.copy(bedtimeMinute = 22 * 60 + 30,
            wakeSource = profile.wakeSource.copy(useAlarm = true)))
        alarm("2026-10-27T01:00:00Z")
        graph.repository.updateSettings { it.copy(platform = it.platform.copy(autoStart = it.platform.autoStart!!.copy(
            mode = AutoStartMode.BEFORE_WAKE, minutesBeforeWake = 4 * 60))) }
        ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
        val night = graph.repository.activeNight.value
        assertNotNull(night)
        assertEquals(Instant.parse("2026-10-27T01:00:00Z"), java.time.ZonedDateTime.parse(night!!.wakeAt).toInstant())
        assertNull(night.shortAlarmNightMinutes)
        alarm("2026-10-27T01:15:00Z")
        graph.actions.perform(Command.RETIME)
        assertEquals(Instant.parse("2026-10-27T01:15:00Z"),
            java.time.ZonedDateTime.parse(graph.repository.activeNight.value!!.wakeAt).toInstant())
    }

    private suspend fun startAlarmFollowingAutomaticNight(): Pair<Graph, MutableList<ByteArray>> {
        val sent = mutableListOf<ByteArray>()
        val graph = setup { demo -> object : BedJetLink by demo {
            override suspend fun send(command: ByteArray) { sent += command; demo.send(command) }
            override suspend fun sendGuarded(command: ByteArray, beforeWrite: () -> Unit) {
                beforeWrite(); send(command)
            }
        } }
        val profile = graph.repository.profiles.value.first()
        graph.repository.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(useAlarm = true)))
        graph.repository.updateSettings { it.copy(alarmPackages = setOf("approved.clock"), acceptUnknownAlarmSource = false,
            platform = it.platform.copy(autoStart = it.platform.autoStart!!.copy(mode = AutoStartMode.BEFORE_WAKE))) }
        alarm("2026-10-27T06:30:00Z", "approved.clock")
        ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
        val started = graph.repository.activeNight.value!!
        assertEquals(Confidence.CONFIRMED, started.confidence)
        assertEquals("AUTO_START", started.wakeOrigin.name)
        assertEquals(Instant.parse("2026-10-27T06:30:00Z"), java.time.ZonedDateTime.parse(started.wakeAt).toInstant())
        assertTrue(started.profile!!.wakeSource.useAlarm)
        sent.clear()
        return graph to sent
    }

    @Test fun anAlarmChangeDuringChargingGraceCannotStartTheStalePlan() = runBlocking {
        val graph = setup()
        alarm("2026-10-27T06:30:00Z")
        graph.repository.updateSettings { it.copy(platform = it.platform.copy(autoStart = it.platform.autoStart!!.copy(
            mode = AutoStartMode.BEFORE_WAKE, onlyIfCharging = true))) }
        var grace = 0
        ChargerRun(graph, { true }, { _, _ -> true }, { grace++; alarm("2026-10-27T07:30:00Z") }, { true }).execute()
        assertEquals(1, grace)
        assertNull(graph.repository.activeNight.value)
        assertTrue(graph.repository.history.value.isEmpty())
    }

    @Test fun settingsChangedAtTheFinalTransportPreparationCannotStartAnOldProgramme() = runBlocking {
        lateinit var graph: Graph
        var prepared = false
        var starts = 0
        graph = setup { demo -> object : BedJetLink by demo {
            override suspend fun prepareForStart() {
                demo.prepareForStart()
                prepared = true
                graph.repository.updateSettings { it.copy(platform = it.platform.copy(autoStart = it.platform.autoStart!!.copy(enabled = false))) }
            }
            override suspend fun sendGuarded(command: ByteArray, beforeWrite: () -> Unit) {
                beforeWrite()
                if (command[0] == 0x01.toByte() && command[1].toInt() and 0xff in 0x80..0x85) starts++
                demo.send(command)
            }
        } }
        ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
        assertTrue("The test must reach the final preparation boundary", prepared)
        assertEquals("The last transport guard must recheck the captured auto-start plan", 0, starts)
        assertNotEquals(Confidence.CONFIRMED, graph.repository.activeNight.value?.confidence)
        assertTrue(graph.repository.history.value.none { it.bedJetRunConfirmed })
    }

    @Test fun anAttemptCannotRepeatThatNightAfterLocalStopTracking() = runBlocking {
        val graph = setup()
        val run = ChargerRun(graph, { false }, { _, _ -> true }, {}, { true })
        run.execute()
        assertNotNull(graph.repository.activeNight.value)
        graph.actions.perform(Command.STOP_TRACKING)
        run.execute()
        assertNull(graph.repository.activeNight.value)
        assertEquals(1, graph.repository.history.value.size)
        assertTrue(graph.repository.automation.value.claims.contains("charger:$device:2026-10-26"))
    }

    @Test fun aRunningNightAndDemoBothRefuseAutomaticControl() = runBlocking {
        val graph = setup()
        graph.actions.perform(Command.START_NIGHT, graph.repository.profiles.value.first().id)
        val original = graph.repository.activeNight.value
        ChargerRun(graph, { false }, { _, _ -> fail("No grace while a night is running"); true }, {}, { true }).execute()
        assertEquals(original, graph.repository.activeNight.value)
        assertTrue(graph.repository.automation.value.claims.none { it.startsWith("charger:") })
        graph.actions.perform(Command.STOP_TRACKING)
        graph.repository.updateSettings { it.copy(demoMode = true) }
        val history = graph.repository.history.value
        ChargerRun(graph, { false }, { _, _ -> fail("No demo countdown"); true }, {}, { true }).execute()
        assertNull(graph.repository.activeNight.value)
        assertEquals(history, graph.repository.history.value)
        assertTrue(graph.repository.automation.value.claims.none { it.startsWith("charger:") })
    }

    @Test fun anUnreachableBedJetProducesAFailedOutcomeWithoutConfirmedHistory() = runBlocking {
        val graph = setup { demo -> object : BedJetLink by demo {
            override suspend fun connect() { throw IllegalStateException("Unavailable test transport") }
        } }
        ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
        assertNull(graph.repository.activeNight.value)
        assertTrue(graph.repository.history.value.isEmpty())
        assertTrue(graph.repository.notices.value.any { it.text.contains("failed", ignoreCase = true) })
        assertTrue(shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.any {
            it.extras.getString("android.text").orEmpty().contains("failed", ignoreCase = true)
        })
    }
    @Test fun explicitlyReapplyingAnAutomaticNightKeepsItsCapturedAlarmAttribution() = runBlocking {
        val graph = setup()
        val profile = graph.repository.profiles.value.first()
        graph.repository.saveProfile(profile.copy(wakeSource = profile.wakeSource.copy(useAlarm = false)))
        alarm("2026-10-27T06:30:00Z")
        graph.repository.updateSettings { it.copy(platform = it.platform.copy(autoStart = it.platform.autoStart!!.copy(mode = AutoStartMode.BEFORE_WAKE))) }
        ChargerRun(graph, { false }, { _, _ -> true }, {}, { true }).execute()
        val original = graph.repository.activeNight.value!!
        assertEquals(Confidence.CONFIRMED, original.confidence)
        assertTrue(original.wakeFromAlarm)
        graph.repository.saveProfile(graph.repository.profile(profile.id)!!.copy(name = profile.name + " updated"))
        val outcome = graph.actions.perform(Command.REAPPLY, replacementConfirmed = true)
        val reapplied = graph.repository.activeNight.value!!
        assertEquals(outcome, Confidence.CONFIRMED, reapplied.confidence)
        assertEquals(original.wakeAt, reapplied.wakeAt)
        assertEquals("AUTO_START", reapplied.wakeOrigin.name)
        assertTrue("Reapply must retain the provenance of the captured alarm", reapplied.wakeFromAlarm)
    }

}
