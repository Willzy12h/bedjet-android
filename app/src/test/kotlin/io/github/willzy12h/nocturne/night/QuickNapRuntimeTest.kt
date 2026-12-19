package io.github.willzy12h.nocturne.night

import io.github.willzy12h.nocturne.*
import io.github.willzy12h.nocturne.core.link.*
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.store.*
import io.github.willzy12h.nocturne.platform.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuickNapRuntimeTest {
    @get:Rule val graphs = GraphLifecycle()
    private val app = RuntimeEnvironment.getApplication() as App
    private lateinit var graph: Graph
    private var writes = 0
    private var delayStartSeconds = 0L
    @Before fun setup() = runBlocking {
        val demo = DemoBedJet { graph.now() }
        graph = graphs.fresh { Graph(app, object : BedJetLink by demo {
            override suspend fun send(command: ByteArray) { writes++; demo.send(command) }
            override suspend fun sendGuarded(command: ByteArray, beforeWrite: () -> Unit) {
                if (delayStartSeconds > 0 && command.contentEquals(io.github.willzy12h.nocturne.core.protocol.Codec.startProgram(graph.repository.settings.value.workingSlot))) {
                    graph.clock = Clock.offset(graph.clock, java.time.Duration.ofSeconds(delayStartSeconds))
                    delayStartSeconds = 0
                }
                beforeWrite()
                send(command)
            }
        }) }
        org.robolectric.util.ReflectionHelpers.setField(app, "graph", graph)
        graph.clock = Clock.fixed(Instant.parse("2026-10-26T22:30:00Z"), ZoneOffset.UTC)
        graph.repository.updateSettings { it.copy(demoMode = true) }
    }

    @Test fun capturesDurationAtStartAndRecordsTheProgrammeAcrossRelaunch() = runBlocking {
        val captured = graph.actions.captureNap(null)
        graph.clock = Clock.offset(graph.clock, java.time.Duration.ofMinutes(5))
        val start = graph.now()
        val outcome = graph.actions.startNap(captured)
        assertEquals(outcome.message, OutcomeKind.CONFIRMED, outcome.kind)
        val night = graph.repository.activeNight.value!!
        assertEquals(start.plusMinutes(90).toString(), night.wakeAt)
        assertTrue(night.isNap)
        assertFalse(night.wakeFromAlarm)
        graph.actions.submitAlarmChange()
        assertNull(graph.repository.runtime.value.alarmInbox)
        assertNull(graph.repository.runtime.value.retime)
        assertEquals(listOf(10, 30, 50), night.applied.steps.map { it.minutes })
        assertTrue(graph.repository.slotBackups.value.any { it.deviceId == captured.request.deviceId })
        graph = graphs.fresh { Graph(app) }
        assertTrue(graph.repository.activeNight.value!!.isNap)
        val record = graph.repository.history.value.single()
        assertTrue(record.isNap)
        assertEquals(start.toString(), record.startedAt)
        assertEquals(night.wakeAt, record.wakeAt)
        assertTrue(HistoryCsv.encode(listOf(record), false, false).lineSequence().any {
            it.startsWith("nap,") && it.endsWith("Fixed nap timing")
        })
    }

    @Test fun selectedRegularOpeningChangingWhileWaitingRefusesWithoutAWrite() = runBlocking {
        val profiles = graph.repository.profiles.value
        graph.repository.updateSettings { it.chooseTonight(profiles[0].id, graph.now())
            .copy(napPreset = it.napPreset.copy(useProfileOpening = true)) }
        val captured = graph.actions.captureNap(profiles[0])
        graph.repository.updateSettings { it.chooseTonight(profiles[1].id, graph.now()) }
        assertEquals(profiles[0], graph.repository.profile(profiles[0].id))
        assertEquals(OutcomeKind.STALE, graph.actions.startNap(captured).kind)
        assertEquals(0, writes)
    }

    @Test fun oneOffDurationStartsAtTheTransportWriteAndKeepsTheSavedPreset() = runBlocking {
        val saved = graph.repository.settings.value.napPreset
        val captured = graph.actions.captureNap(null, durationOverride = 30)
        val actualStart = graph.now().plusSeconds(19)
        delayStartSeconds = 19

        val outcome = graph.actions.startNap(captured)

        assertEquals(outcome.message, OutcomeKind.CONFIRMED, outcome.kind)
        val night = graph.repository.activeNight.value!!
        assertEquals(actualStart.toString(), night.startedAt)
        assertEquals(actualStart.plusMinutes(30).toString(), night.wakeAt)
        assertEquals(night.wakeAt, night.endsAt)
        assertEquals(listOf(10, 20), night.applied.steps.map { it.minutes })
        assertEquals(night.wakeAt, graph.repository.history.value.single().wakeAt)
        assertEquals(saved, graph.repository.settings.value.napPreset)
    }

    @Test fun interruptedHistorySettlementRecoversTheActualStartAndItsSteps() = runBlocking {
        val start = graph.now()
        val prep = graph.runner().prepareNap("Quick nap", graph.repository.settings.value.napPreset, start.plusMinutes(90), false, null,
            2, DeviceId.DEMO, null, null) as io.github.willzy12h.nocturne.core.night.Preparation.Ready
        val planned = prep.change.intended
        val actual = prep.change.confirmedAt(start.plusSeconds(24))
        graph.repository.addRecord(NightRecord(planned.recordId, planned.profileId, "Quick nap", planned.startedAt,
            planned.wakeAt, false, planned.applied.steps, deviceId = DeviceId.DEMO, isNap = true))
        graph.repository.setActiveNight(actual)
        graph.actions.reconcile()
        val record = graph.repository.history.value.single()
        assertEquals(actual.startedAt, record.startedAt)
        assertEquals(actual.wakeAt, record.wakeAt)
        assertEquals(actual.applied.steps, record.steps)
        assertEquals(actual.applied, record.revisions.single())
    }

    @Test fun changedPresetOrSlotAndUnconfirmedReplacementDoNotSend() = runBlocking {
        val original = graph.actions.captureNap(null, durationOverride = 30)
        graph.repository.updateSettings { it.copy(napPreset = it.napPreset.copy(durationMinutes = 55)) }
        assertEquals(OutcomeKind.STALE, graph.actions.startNap(original).kind)
        val changedSlot = graph.actions.captureNap(null)
        graph.repository.updateSettings { it.copy(workingSlot = (it.workingSlot + 1) % 3) }
        assertEquals(OutcomeKind.STALE, graph.actions.startNap(changedSlot).kind)
        assertEquals(0, writes)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.startNap(graph.actions.captureNap(null)).kind)
        val before = writes
        assertEquals(OutcomeKind.STALE, graph.actions.startNap(changedSlot).kind)
        assertEquals(OutcomeKind.CONFIRMATION_REQUIRED, graph.actions.startNap(graph.actions.captureNap(null)).kind)
        assertEquals(before, writes)
    }

    @Test fun existingAlarmIsUsedOnlyByConsentAndLaterChangesCannotRetimeTheNap() = runBlocking {
        val manager = app.getSystemService(android.app.AlarmManager::class.java)
        val sender = android.app.PendingIntent.getBroadcast(app, 191, android.content.Intent("test.nap.clock"),
            android.app.PendingIntent.FLAG_IMMUTABLE)
        fun alarmAt(minutes: Long) {
            val time = graph.now().plusMinutes(minutes).toInstant().toEpochMilli()
            manager.setAlarmClock(android.app.AlarmManager.AlarmClockInfo(time, clockAlarmShow(app)), sender)
        }
        alarmAt(35)
        val consent = AlarmSource.describe(app, graph.repository.settings.value)!!
        assertTrue(consent.counts)
        val first = graph.actions.captureNap(null, consent.time, consent)
        alarmAt(60)
        assertEquals(OutcomeKind.STALE, graph.actions.startNap(first).kind)
        assertEquals(0, writes)
        val approved = AlarmSource.describe(app, graph.repository.settings.value)!!
        val expectedStart = graph.now().plusSeconds(19)
        delayStartSeconds = 19
        val result = graph.actions.startNap(graph.actions.captureNap(null, approved.time, approved))
        assertEquals(result.message, OutcomeKind.CONFIRMED, result.kind)
        val run = graph.repository.activeNight.value!!
        assertEquals(approved.time.toInstant(), java.time.ZonedDateTime.parse(run.wakeAt).toInstant())
        assertTrue(run.wakeFromAlarm)
        assertEquals(expectedStart.toString(), run.startedAt)
        assertEquals(run.startedAt, graph.repository.history.value.single().startedAt)
        assertEquals(approved.time.toInstant().toEpochMilli(), manager.nextAlarmClock.triggerTime)
        alarmAt(30)
        val before = writes
        graph.actions.submitAlarmChange()
        assertNull(graph.repository.runtime.value.alarmInbox)
        assertEquals(before, writes)
        assertEquals(run, graph.repository.activeNight.value)
    }

    @Test fun explicitlyChosenFiveMinuteAlarmCanComeFromAnExcludedApp() = runBlocking {
        val manager = app.getSystemService(android.app.AlarmManager::class.java)
        val sender = android.app.PendingIntent.getBroadcast(app, 195, android.content.Intent("test.nap.excluded"),
            android.app.PendingIntent.FLAG_IMMUTABLE)
        val show = clockAlarmShow(app)
        org.robolectric.Shadows.shadowOf(show).setCreatorPackage("com.example.whitenoise")
        val end = graph.now().plusMinutes(5)
        manager.setAlarmClock(android.app.AlarmManager.AlarmClockInfo(end.toInstant().toEpochMilli(), show), sender)
        val reported = AlarmSource.describe(app, graph.repository.settings.value)!!
        assertFalse(reported.counts)
        assertNull(AlarmSource.next(app, graph.repository.settings.value))
        val approved = graph.actions.captureNap(null, reported.time, reported)
        val result = graph.actions.startNap(approved)
        assertEquals(result.message, OutcomeKind.CONFIRMED, result.kind)
        val running = graph.repository.activeNight.value!!
        assertEquals(end.toInstant(), java.time.ZonedDateTime.parse(running.endsAt).toInstant())
        assertEquals(running.wakeAt, running.endsAt)
        assertEquals(listOf(5), running.applied.steps.map { it.minutes })
        assertTrue(running.wakeFromAlarm)
        manager.cancel(sender)
        graph.actions.submitAlarmChange()
        assertEquals(running, graph.repository.activeNight.value)
    }

    @Test fun deletingTheBookedOpeningCancelsOnlyThatJobEvenAfterBuiltInsReturn() = runBlocking {
        val repo = graph.repository
        val selected = repo.profiles.value.first().copy(start = listOf(io.github.willzy12h.nocturne.core.plan.Phase(
            io.github.willzy12h.nocturne.core.protocol.Mode.COOL, 44, 40, 11)))
        repo.updateSettings { it.copy(demoMode = false, targetDevice = "ble:AA:BB:CC:DD:EE:FF") }
        repo.saveProfile(selected)
        repo.updateSettings { it.chooseTonight(selected.id, graph.now()).copy(napPreset = it.napPreset.copy(useProfileOpening = true)) }
        val at = graph.now().plusMinutes(15)
        val captured = graph.actions.captureNap(selected, durationOverride = 60)
        val booked = ScheduledNap.schedule(graph, captured, at, at.plusMinutes(11))!!
        repo.deleteProfile(repo.profiles.value.last().id)
        assertEquals(booked, ScheduledNap.pending(graph))
        repo.deleteProfile(selected.id)
        assertNull(ScheduledNap.pending(graph))
        repo.restoreBuiltInProfiles()
        assertNull(ScheduledNap.pending(graph))
        assertEquals(0, writes)
    }

    @Test fun crossingNoonCapturesTheOpeningAtStartAndDetectsALaterChange() = runBlocking {
        graph.clock = Clock.fixed(Instant.parse("2026-10-26T11:50:00Z"), ZoneOffset.UTC)
        val repo = graph.repository
        val profiles = repo.profiles.value
        val chosen = profiles[1].copy(start = listOf(io.github.willzy12h.nocturne.core.plan.Phase(io.github.willzy12h.nocturne.core.protocol.Mode.COOL, 44, 40, 11)))
        repo.saveProfile(chosen)
        repo.setWeeklyProfile(java.time.DayOfWeek.MONDAY, chosen.id)
        repo.updateSettings { it.chooseTonight(profiles[0].id, graph.now()).copy(napPreset = it.napPreset.copy(useProfileOpening = true)) }
        val at = graph.now().plusMinutes(15)
        assertEquals(profiles[0].id, repo.tonightsProfile()!!.id)
        assertEquals(chosen, repo.tonightsProfile(at))
        val old = graph.actions.captureNap(profiles[0], durationOverride = 60)
        assertNull(ScheduledNap.schedule(graph, old, at, at.plusMinutes(11)))
        val captured = graph.actions.captureNap(chosen, durationOverride = 60, coolMinutes = 10)
        val booked = ScheduledNap.schedule(graph, captured, at, at.plusMinutes(11))!!
        graph.clock = Clock.offset(graph.clock, java.time.Duration.ofMinutes(15))
        val request = requireNotNull(booked.request(graph))
        assertEquals(10, request.coolMinutes)
        assertEquals(at.plusMinutes(11), request.programmeWake)
        repo.saveProfile(chosen.copy(name = "Revised opening"))
        assertNull(booked.request(graph))
        assertEquals(0, writes)
    }

    @Test fun customBookingKeepsItsOwnStagesAndCoolingWithoutEditingQuickNap() = runBlocking {
        val saved = graph.repository.settings.value.napPreset
        val cool = io.github.willzy12h.nocturne.core.plan.Phase(io.github.willzy12h.nocturne.core.protocol.Mode.COOL, 48, 60, 15)
        val copy = saved.copy(opening = listOf(cool.copy(minutes = 35, fanPercent = 55)), afterWake = emptyList(),
            durationMinutes = 35, cooling = cool)
        val at = graph.now().plusMinutes(15)
        val nap = graph.actions.captureNap(null, programme = copy, durationOverride = 35)
        val job = requireNotNull(ScheduledNap.schedule(graph, nap, at, at.plusMinutes(35)))
        assertEquals(copy, ScheduledNap.pending(graph)!!.programme)
        assertEquals(saved, graph.repository.settings.value.napPreset)
        graph.clock = Clock.offset(graph.clock, java.time.Duration.ofMinutes(15))
        val start = requireNotNull(job.request(graph))
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.startNap(start, job).kind)
        val plan = graph.repository.activeNight.value!!.applied.plan()!!
        assertEquals(10, plan.steps.first().step.fanStep)
        assertEquals(11, plan.steps.last().step.fanStep)
        assertEquals(48, plan.steps.last().step.temperature)
        assertEquals(at.plusMinutes(50), plan.end)
        assertEquals(saved, graph.repository.settings.value.napPreset)
    }

    @Test fun aRecoveredUnsafeNapCannotBeStartedOrScheduledWithAShorterOverride() = runBlocking {
        val saved = graph.repository.settings.value.napPreset
        for (preset in listOf(saved.copy(opening = listOf(saved.opening[0], saved.opening[0])),
            saved.copy(durationMinutes = 19 * 60))) {
            graph.repository.updateSettings { it.copy(napPreset = preset) }
            val nap = graph.actions.captureNap(null, durationOverride = 5)
            val at = graph.now().plusMinutes(15)
            assertNull(ScheduledNap.schedule(graph, nap, at, at.plusMinutes(5)))
            assertFalse(graph.actions.startNap(nap).succeeded)
            assertEquals(0, writes)
            assertNull(graph.repository.activeNight.value)
        }
    }

    @Test fun optedInCoolBeginsAtTheActualWakeAndKeepsASeparateOffTime() = runBlocking {
        val captured = graph.actions.captureNap(null, durationOverride = 30, coolMinutes = 10)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.startNap(captured).kind)
        val plan = requireNotNull(graph.repository.activeNight.value!!.applied.plan())
        assertEquals(plan.start.plusMinutes(30), plan.wake)
        assertEquals(plan.wake.plusMinutes(10), plan.end)
        assertEquals(io.github.willzy12h.nocturne.core.protocol.Mode.COOL, plan.steps.last().step.mode)
    }

    @Test fun scheduleUsesOneSelectedMinuteAndKeepsItsAbsoluteEndThroughUpload() = runBlocking {
        val start = graph.now().plusMinutes(15)
        val end = start.plusMinutes(30)
        val scheduled = ScheduledNap.schedule(graph, graph.actions.captureNap(null, durationOverride = 30), start, end)!!
        assertEquals(scheduled, ScheduledNap.pending(graph))
        assertFalse(scheduled.due(start.minusSeconds(1)))
        assertFalse(scheduled.due(start.plusMinutes(1)))
        graph.clock = Clock.offset(graph.clock, java.time.Duration.ofMinutes(15))
        assertTrue(scheduled.due(graph.now()))
        val request = scheduled.request(graph)!!
        delayStartSeconds = 20
        val result = graph.actions.startNap(request, scheduled)
        assertEquals(result.message, OutcomeKind.CONFIRMED, result.kind)
        assertEquals(end.toString(), graph.repository.activeNight.value!!.endsAt)
        assertNull(scheduled.request(graph))
    }

    private suspend fun automatic(time: Int, weekdays: Map<String, Int> = emptyMap()) {
        val unit = "ble:AA:BB:CC:DD:EE:FF"
        val profile = graph.repository.profiles.value.first()
        graph.repository.updateSettings { saved ->
            saved.copy(demoMode = false, targetDevice = unit,
                platform = saved.platform.copy(autoStart = AutoStartSettings(enabled = true,
                    deviceId = unit, profileId = profile.id, fixedMinute = time, fixedByDay = weekdays)))
        }
    }

    @Test fun anOverlapOnlyDuringCoolingNeedsConsentAndCancellingReleasesTheStart() = runBlocking {
        automatic(23 * 60 + 20)
        val at = graph.now().plusMinutes(15)
        val wake = at.plusMinutes(30)
        val off = wake.plusMinutes(15)
        val request = graph.actions.captureNap(null, durationOverride = 30, coolMinutes = 15)
        val auto = requireNotNull(AutoStartSchedule.nextScheduled(graph))
        assertTrue(napOverlaps(graph, at, wake).isEmpty())
        assertTrue(napOverlaps(graph, at, auto.startAt).isEmpty())
        val review = napOverlaps(graph, at, off)
        assertEquals(listOf(auto.ticket()), review.map { it.ticket })
        assertNull(ScheduledNap.schedule(graph, request, at, wake))
        assertNull(ScheduledNap.pending(graph))
        val scheduled = requireNotNull(ScheduledNap.schedule(graph, request, at, wake, review))
        assertEquals(off, scheduled.off)
        assertEquals(scheduled, ScheduledNap.pending(graph))
        assertTrue(ScheduledNap.skips(graph, auto.ticket()))
        assertNotEquals(auto, AutoStartSchedule.nextScheduled(graph))
        assertEquals(auto, AutoStartSchedule.nextEditable(graph))
        assertTrue(graph.repository.automation.value.skippedStarts.isEmpty())
        ScheduledNap.cancel(graph, scheduled.id)
        assertFalse(ScheduledNap.skips(graph, auto.ticket()))
        assertEquals(auto, AutoStartSchedule.nextScheduled(graph))
        assertEquals(0, writes)
    }

    @Test fun aNapAcrossMidnightRequiresBothCustomStartsAndCannotSkipAnEditedOne() = runBlocking {
        automatic(23 * 60 + 50, mapOf("TUESDAY" to 15))
        val at = graph.now().plusMinutes(75)
        val end = at.plusMinutes(60)
        val nap = graph.actions.captureNap(null, durationOverride = 60)
        val both = napOverlaps(graph, at, end)
        assertEquals(2, both.size)
        assertNull(ScheduledNap.schedule(graph, nap, at, end, both.take(1)))
        val scheduled = requireNotNull(ScheduledNap.schedule(graph, nap, at, end, both))
        assertEquals(both.map { it.ticket.fingerprint }, ScheduledNap.pending(graph)?.skips)
        automatic(23 * 60 + 52, mapOf("TUESDAY" to 15))
        val edited = requireNotNull(AutoStartSchedule.nextScheduled(graph))
        assertEquals(52, edited.startAt.minute)
        assertFalse(ScheduledNap.skips(graph, edited.ticket()))
        assertNull(scheduled.request(graph))
        assertNull(ScheduledNap.schedule(graph, nap, at, end, both))
        val updated = napOverlaps(graph, at, end)
        assertTrue(ScheduledNap.approveStarts(graph, scheduled, updated))
        assertFalse(ScheduledNap.approveStarts(graph, scheduled, updated))
        assertTrue(ScheduledNap.skips(graph, edited.ticket()))
        graph.clock = Clock.offset(graph.clock, java.time.Duration.ofMinutes(82))
        assertNull(AutoStartSchedule.due(graph, edited.ticket()))
        assertNull(AutoStartSchedule.due(graph))
        assertEquals(0, writes)
    }

    @Test fun changingAutoStartNeedsTheExactBookingAndCanReleaseItsSkipAgain() = runBlocking {
        automatic(23 * 60 + 50)
        val prior = AutoStartSchedule.settings(graph)
        val at = graph.now().plusMinutes(15)
        val request = graph.actions.captureNap(null, durationOverride = 30, coolMinutes = 15)
        val first = requireNotNull(ScheduledNap.schedule(graph, request, at, at.plusMinutes(30)))
        suspend fun moveToCooling() = saveAutomaticSchedule(graph, prior, prior.deviceId) { it.copy(fixedMinute = 23 * 60 + 20) }
        val review = moveToCooling() as AutoStartEdit.Review
        assertEquals(first, review.booking)
        assertEquals(1, review.overlaps.size)
        assertEquals(prior, AutoStartSchedule.settings(graph))
        assertEquals(first, ScheduledNap.pending(graph))

        val replacement = requireNotNull(ScheduledNap.schedule(graph, request, at, at.plusMinutes(30)))
        suspend fun approve(check: AutoStartEdit.Review) =
            saveAutomaticSchedule(graph, prior, prior.deviceId, check) { check.updated }
        assertEquals(AutoStartEdit.Changed, approve(review))
        assertEquals(prior, AutoStartSchedule.settings(graph))
        assertEquals(replacement, ScheduledNap.pending(graph))
        val checked = moveToCooling() as AutoStartEdit.Review
        assertEquals(AutoStartEdit.Applied, approve(checked))
        assertEquals(checked.updated, AutoStartSchedule.settings(graph))
        val ticket = checked.overlaps.single().ticket
        assertTrue(ScheduledNap.skips(graph, ticket))
        assertFalse(AutoStartSchedule.setSkipped(graph, ticket, true))
        assertTrue(graph.repository.automation.value.skippedStarts.isEmpty())
        assertEquals(AutoStartEdit.Applied, saveAutomaticSchedule(graph, checked.updated, prior.deviceId) { prior })
        assertFalse(ScheduledNap.skips(graph, ticket))
        assertEquals(replacement, ScheduledNap.pending(graph))
        assertTrue(moveToCooling() is AutoStartEdit.Review)
        assertEquals(0, writes)
    }

    @Test fun afterNapDeliveryOnlyTheExactStartRemainsSkippedNotItsWholeDay() = runBlocking {
        automatic(23 * 60 + 20)
        val at = graph.now().plusMinutes(15)
        val wake = at.plusMinutes(55)
        val request = graph.actions.captureNap(null, durationOverride = 55)
        val original = requireNotNull(AutoStartSchedule.nextScheduled(graph))
        val booking = requireNotNull(ScheduledNap.schedule(graph, request, at, wake, napOverlaps(graph, at, wake)))
        booking.retainReviewedStarts(graph)
        booking.retainReviewedStarts(graph)
        ScheduledNap.cancel(graph.context, booking.id) // Android removes the job after a successful delivery.
        assertNull(ScheduledNap.pending(graph))
        assertTrue(ScheduledNap.skips(graph, original.ticket()))
        assertNotEquals(original, AutoStartSchedule.nextScheduled(graph))
        assertTrue(napOverlaps(graph, at, wake).isEmpty())
        assertEquals(1, graph.repository.automation.value.claims.count { it.startsWith("nap-skip:") })
        automatic(23 * 60 + 25)
        val moved = requireNotNull(AutoStartSchedule.nextScheduled(graph))
        assertEquals(original.key, moved.key)
        assertEquals(original.startAt.plusMinutes(5), moved.startAt)
        assertFalse(ScheduledNap.skips(graph, moved.ticket()))
        assertEquals(moved.ticket(), napOverlaps(graph, at, wake).single().ticket)
        graph.clock = Clock.offset(graph.clock, java.time.Duration.ofMinutes(55))
        assertEquals(moved, AutoStartSchedule.due(graph, moved.ticket()))
        assertEquals(moved, AutoStartSchedule.due(graph))
        assertEquals(0, writes)
    }

    @Test fun supersededTicketCannotCancelNewScheduleAndMissedMinuteSendsNothing() = runBlocking {
        val start = graph.now().plusMinutes(15)
        fun schedule(at: java.time.ZonedDateTime) = ScheduledNap.schedule(graph,
            graph.actions.captureNap(null, durationOverride = 30), at, at.plusMinutes(30))!!
        val first = schedule(start)
        val second = schedule(start.plusMinutes(5))
        assertNull(first.request(graph))
        ScheduledNap.cancel(graph, first.id)
        assertEquals(second, ScheduledNap.pending(graph))
        graph.clock = Clock.offset(graph.clock, java.time.Duration.ofMinutes(21))
        assertEquals(OutcomeKind.STALE, graph.actions.startNap(second.request(graph)!!, second).kind)
        assertEquals(0, writes)
        assertTrue(graph.repository.history.value.isEmpty())
        ScheduledNap.cancel(graph, second.id)
        assertNull(ScheduledNap.pending(graph))
    }
}
