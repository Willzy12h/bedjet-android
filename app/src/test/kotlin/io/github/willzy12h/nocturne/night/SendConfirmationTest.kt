package io.github.willzy12h.nocturne.night

import android.content.Context
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.*
import io.github.willzy12h.nocturne.core.night.*
import io.github.willzy12h.nocturne.core.plan.Phase
import io.github.willzy12h.nocturne.core.plan.Presets
import io.github.willzy12h.nocturne.core.protocol.*
import io.github.willzy12h.nocturne.core.store.*
import io.github.willzy12h.nocturne.data.Repository
import io.github.willzy12h.nocturne.graph
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.map
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.*

/**
 * Complete auxiliary states can confirm an unchanged request. Modes and timed runs need a later report or a
 * fresh read: here [swallow] lets a write through the link without the unit acting on it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SendConfirmationTest {
    @get:org.junit.Rule val graphs = io.github.willzy12h.nocturne.GraphLifecycle()
    private val context: Context = RuntimeEnvironment.getApplication()
    private lateinit var graph: Graph
    private val target get() = graph.repository.settings.value.deviceId()!!
    private lateinit var demo: DemoBedJet
    private val sent = mutableListOf<ByteArray>()
    /** A write this matches is accepted by the link and never reaches the unit. */
    private var swallow: (ByteArray) -> Boolean = { false }
    private var foreign: SourcedStatus? = null
    private var headsOnly = false
    private var reportStatus: (DeviceStatus) -> DeviceStatus = { it }
    private var disconnects = 0
    private var connectionIdentity = Any()
    private var beforeBoundary: (ByteArray) -> Unit = {}
    private var afterSend: suspend (ByteArray) -> Unit = {}
    private val link: BedJetLink by lazy {
        demo = DemoBedJet(now = { graph.now() })
        object : BedJetLink by demo {
            override val readySession: Any? get() = connectionIdentity.takeIf { demo.state.value == LinkState.READY }
            override suspend fun send(command: ByteArray) {
                sent += command
                if (!swallow(command)) demo.send(command)
                afterSend(command)
            }
            override suspend fun sendGuarded(command: ByteArray, beforeWrite: () -> Unit) { beforeBoundary(command); beforeWrite(); send(command) }
            override suspend fun disconnect() { disconnects++; demo.disconnect() }
            override val sourcedStatus: kotlinx.coroutines.flow.Flow<SourcedStatus?>
                get() = foreign?.let { kotlinx.coroutines.flow.MutableStateFlow<SourcedStatus?>(it) }
                    ?: demo.sourcedStatus.map(::reported)
            override fun latestSourcedStatus(): SourcedStatus? = foreign ?: reported(demo.latestSourcedStatus())
        }
    }
    private fun reported(report: SourcedStatus?): SourcedStatus? = report?.let {
        val shown = reportStatus(if (headsOnly) it.status.copy(extra = null) else it.status)
        if (shown === it.status) it else it.copy(status = shown)
    }

    @Before fun setup() = runBlocking {
        graph = graphs.fresh { Graph(context, link) { scope, now -> Repository(context, scope, now = now) } }
        graph.clock = Clock.fixed(Instant.parse("2026-10-21T22:30:00Z"), ZoneOffset.UTC)
        context.graph.clock = graph.clock
        graph.repository.updateSettings { it.copy(demoMode = true) }
        graph.actions.confirmMs = 20
        graph.actions.freshStatusMs = 40
    }
    private suspend fun useRealHistory() {
        // Keep the target distinct from the deliberately foreign AA:BB:CC:DD:EE:FF reports.
        graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = "ble:AA:BB:CC:DD:EE:01") }
    }
    private suspend fun start(): ActiveNight {
        assertTrue(graph.actions.perform(NightActions.Command.START_NIGHT).contains("started"))
        return graph.repository.activeNight.value!!
    }
    private fun advance(minutes: Long) {
        graph.clock = Clock.fixed(graph.now().plusMinutes(minutes).toInstant(), ZoneOffset.UTC); context.graph.clock = graph.clock
        demo.tick()
    }
    private suspend fun run(command: NightActions.Command) =
        graph.actions.execute(graph.actions.capture(command, requireIdentity = true).copy(replacementConfirmed = true))
    private fun press(mode: Mode): (ByteArray) -> Boolean = { it.contentEquals(Codec.setMode(mode)!!) }
    private fun events(n: ActiveNight) = graph.repository.history.value.first { it.id == n.recordId }.events
    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    @Test fun widgetFanChangesOnlyAirflowAndAnOldControlCannotWriteAfterOff() = runBlocking {
        run(NightActions.Command.COOL)
        val before = requireNotNull(demo.status.value)
        val generation = graph.repository.runtime.value.generation
        val delta = if (before.fanStep == 19) -1 else 1
        sent.clear()
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.adjustWidgetFan(target, generation,
            before.mode, before.fanStep, delta).kind)
        val after = requireNotNull(demo.status.value)
        assertEquals(before.fanStep + delta, after.fanStep)
        assertEquals(before.mode, after.mode)
        assertEquals(before.targetTemperature, after.targetTemperature)
        assertEquals(before.remainingSeconds, after.remainingSeconds)
        assertEquals(1, sent.size)
        val oldGeneration = graph.repository.runtime.value.generation
        run(NightActions.Command.OFF)
        sent.clear()
        assertFalse(graph.actions.adjustWidgetFan(target, oldGeneration, after.mode, after.fanStep, -delta).succeeded)
        assertTrue(sent.isEmpty())
    }

    // Off and End night

    private suspend fun startWithTimedPause(): ActiveNight {
        useRealHistory()
        val profile = graph.repository.tonightsProfile()!!
        graph.repository.saveProfile(profile.copy(start = listOf(Phase(Mode.WAIT, 80, 5, 10),
            Phase(Mode.HEAT, 64, 30, 20))))
        return start().also { assertEquals(Mode.WAIT, demo.status.value!!.mode) }
    }

    @Test fun standbyDuringTimedPauseInvalidatesTrackingWithoutRecordingAStop() = runBlocking {
        val night = startWithTimedPause()
        advance(2)
        reportStatus = { it.copy(mode = Mode.STANDBY) }
        graph.actions.observeStatus(link.latestSourcedStatus()!!, target)
        assertEquals(Confidence.UNKNOWN, graph.repository.activeNight.value?.confidence)
        assertNull(graph.repository.history.value.single().standbyObservedAt)
        assertTrue(events(night).none { it.kind == EventKind.STOPPED || it.kind == EventKind.ENDED })
    }

    @Test fun offDuringTimedPauseNeedsFreshZeroProgressAndNeverResendsDuringRecovery() = runBlocking {
        val night = startWithTimedPause()
        val writesBefore = sent.count(press(Mode.STANDBY))
        swallow = press(Mode.STANDBY)
        reportStatus = { it.copy(mode = Mode.STANDBY) }
        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.OFF).kind)
        assertEquals(writesBefore + 1, sent.count(press(Mode.STANDBY)))
        assertEquals(night.identity, graph.repository.runtime.value.endRequested)

        headsOnly = true
        demo.tick()
        graph.actions.observeStatus(link.latestSourcedStatus()!!, target)
        assertEquals(night.identity, graph.repository.activeNight.value?.identity)
        headsOnly = false
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        val complete = link.latestSourcedStatus()!!
        val cachedProgress = complete.copy(progressReceiptOrder = complete.receiptOrder - 1)
        foreign = cachedProgress
        graph.actions.observeStatus(cachedProgress, target)
        assertEquals(night.identity, graph.repository.activeNight.value?.identity)
        assertNull(graph.repository.history.value.single().standbyObservedAt)

        foreign = null
        graph.actions.observeStatus(complete, target)
        assertNull(graph.repository.activeNight.value)
        assertEquals(1, events(night).count { it.kind == EventKind.STOPPED })
        assertEquals(writesBefore + 1, sent.count(press(Mode.STANDBY)))
    }

    @Test fun stoppingANapRecordsStandbyAndPreservesTonightsWakeChoice() = runBlocking {
        useRealHistory()
        graph.repository.updateSettings { it.setWakeOverride(graph.now().plusHours(8), graph.now()) }
        val savedWake = graph.repository.settings.value.tonightOverride
        assertNotNull(savedWake)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.startNap(graph.actions.captureNap(null)).kind)
        advance(12)
        assertEquals(OutcomeKind.CONFIRMED, run(NightActions.Command.OFF).kind)
        val record = graph.repository.history.value.single()
        assertTrue(record.isNap)
        assertEquals(graph.now().toString(), record.standbyObservedAt)
        assertEquals(savedWake, graph.repository.settings.value.tonightOverride)
    }

    @Test fun offTheBedJetReportsEndsTheNight() = runBlocking {
        useRealHistory()
        val n = start(); advance(30)
        val outcome = run(NightActions.Command.OFF)
        assertEquals(OutcomeKind.CONFIRMED, outcome.kind)
        assertEquals(text(R.string.runtime_off), outcome.message)
        assertNull(graph.repository.activeNight.value)
        assertTrue(events(n).any { it.kind == EventKind.STOPPED })
        assertEquals(graph.now().toString(), graph.repository.history.value.single().standbyObservedAt)
    }

    @Test fun offTheBedJetNeverReportsLeavesTheNightUnknownAndOffCanBeSentAgain() = runBlocking {
        useRealHistory()
        val n = start(); advance(30)
        swallow = press(Mode.STANDBY)
        val outcome = run(NightActions.Command.OFF)
        assertEquals(OutcomeKind.UNKNOWN, outcome.kind)
        assertEquals(text(R.string.runtime_off_unconfirmed), outcome.message)
        val kept = graph.repository.activeNight.value
        assertEquals("the night is not closed on the write alone", n.identity, kept?.identity)
        assertEquals("nor shown as still running its programme", Confidence.UNKNOWN, kept!!.confidence)
        assertEquals(text(R.string.runtime_off_unconfirmed), graph.repository.runtime.value.reason)
        assertTrue(events(n).none { it.kind == EventKind.STOPPED })
        assertTrue(events(n).any { it.kind == EventKind.ERROR && it.detail == text(R.string.runtime_off_unconfirmed) })
        // Off is always executable; once the BedJet reports standby, the night ends.
        swallow = { false }
        assertEquals(OutcomeKind.CONFIRMED, run(NightActions.Command.OFF).kind)
        assertNull(graph.repository.activeNight.value)
        assertTrue(events(n).any { it.kind == EventKind.STOPPED })
    }

    @Test fun endNightFollowsTheSameRule() = runBlocking {
        val n = start(); advance(30)
        swallow = press(Mode.STANDBY)
        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.END_NIGHT).kind)
        assertEquals(n.identity, graph.repository.activeNight.value?.identity)
    }

    @Test fun runningReportDuringOffOutweighsEarlierStandby() = runBlocking {
        useRealHistory()
        val night = start()
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        afterSend = { if (press(Mode.STANDBY)(it)) demo.send(Codec.setMode(Mode.COOL)!!) }

        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.OFF).kind)
        assertEquals(night.identity, graph.repository.activeNight.value?.identity)
        assertEquals(0, events(night).count { it.kind == EventKind.STOPPED })

        afterSend = {}
        assertEquals(OutcomeKind.CONFIRMED, run(NightActions.Command.OFF).kind)
        assertEquals(1, events(night).count { it.kind == EventKind.STOPPED })
    }

    @Test fun offWithNoNightSaysWhetherTheBedJetConfirmed() = runBlocking {
        demo.connect()
        demo.send(Codec.setMode(Mode.COOL)!!)
        swallow = press(Mode.STANDBY)
        val unconfirmed = run(NightActions.Command.OFF)
        assertEquals(OutcomeKind.ACCEPTED, unconfirmed.kind)
        assertEquals(text(R.string.runtime_off_unconfirmed), unconfirmed.message)
        swallow = { false }
        assertEquals(OutcomeKind.CONFIRMED, run(NightActions.Command.OFF).kind)
    }

    @Test fun untimedOffWithOnlyAPreviousStandbyReportRemainsUnconfirmed() = runBlocking {
        demo.connect()
        swallow = press(Mode.STANDBY)

        // Keep replaying the same selected-unit receipt, including after the attempted fresh read.
        foreign = demo.latestSourcedStatus()
        val outcome = run(NightActions.Command.OFF)
        assertEquals(OutcomeKind.ACCEPTED, outcome.kind)
        assertEquals(text(R.string.runtime_off_unconfirmed), outcome.message)
        assertTrue(sent.single().contentEquals(Codec.setMode(Mode.STANDBY)!!))
        assertEquals(1, disconnects)
    }

    @Test fun matchingRunningReportsAreSavedAtABoundedCadenceWithoutClaimingAStop() = runBlocking {
        useRealHistory()
        start()
        advance(10)
        graph.actions.observeStatus(demo.status.value!!, target)
        val first = graph.now().toString()
        assertEquals(first, graph.repository.history.value.single().lastRunningObservedAt)
        advance(1)
        graph.actions.observeStatus(demo.status.value!!, target)
        assertEquals(first, graph.repository.history.value.single().lastRunningObservedAt)
        advance(5)
        graph.actions.observeStatus(demo.status.value!!, target)
        val record = graph.repository.history.value.single()
        assertEquals(graph.now().toString(), record.lastRunningObservedAt)
        assertNull(record.standbyObservedAt)
    }

    @Test fun physicalRemoteStandbyBeforeTheEndIsEvidenceButTrackingStillNeedsRecovery() = runBlocking {
        useRealHistory()
        val night = start()
        advance(15)
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        graph.actions.observeStatus(demo.status.value!!, target)
        val record = graph.repository.history.value.single()
        assertEquals(graph.now().toString(), record.standbyObservedAt)
        assertEquals(Confidence.UNKNOWN, graph.repository.activeNight.value?.confidence)
        assertTrue(events(night).any { it.kind == EventKind.REMOTE_CHANGE })
        assertTrue(events(night).none { it.kind == EventKind.STOPPED || it.kind == EventKind.ENDED })
    }

    @Test fun stalePhysicalStandbyBeforeANewerRunningReportCannotAcquireStandbyEvidence() = runBlocking {
        useRealHistory()
        start()
        advance(15)
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        val older = demo.latestSourcedStatus()!!
        demo.send(Codec.setMode(Mode.COOL)!!)
        graph.actions.observeStatus(older, target)
        assertNull(graph.repository.history.value.single().standbyObservedAt)
    }

    @Test fun standbyObservedAfterTheProgrammeEndRetainsTheReceiptTime() = runBlocking {
        useRealHistory()
        val night = start()
        val observedAt = ZonedDateTime.parse(night.endsAt).plusMinutes(4)
        graph.clock = Clock.fixed(observedAt.toInstant(), ZoneOffset.UTC)
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        graph.actions.observeStatus(demo.status.value!!, target, receivedAt = observedAt)
        assertEquals(observedAt.toString(), graph.repository.history.value.single().standbyObservedAt)
        assertEquals(1, events(night).count { it.kind == EventKind.ENDED })
    }

    @Test fun aLateStandbyReportClosesAnUnconfirmedOffAsStoppedWithoutAnotherWrite() = runBlocking {
        useRealHistory()
        val n = start(); advance(30)
        swallow = press(Mode.STANDBY)
        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.OFF).kind)
        val writes = sent.size
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        graph.actions.observeStatus(demo.status.value!!, target)
        assertNull("a later target Standby confirms the pending Off", graph.repository.activeNight.value)
        assertEquals(graph.now().toString(), graph.repository.history.value.single().standbyObservedAt)
        assertEquals(writes, sent.size)
        assertEquals(1, events(n).count { it.kind == EventKind.STOPPED })
        assertTrue(events(n).none { it.kind == EventKind.ENDED })
        graph.actions.observeStatus(demo.status.value!!, target)
        assertEquals("repeated reports cannot duplicate the end", 1, events(n).count { it.kind == EventKind.STOPPED })
    }

    @Test fun delayedStandbyCannotFinishAnUnconfirmedOffAfterANewerRunningReport() = runBlocking {
        useRealHistory()
        val n = start()
        swallow = press(Mode.STANDBY)
        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.OFF).kind)
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        val standby = demo.latestSourcedStatus()!!
        demo.send(Codec.setMode(Mode.COOL)!!)
        graph.actions.observeStatus(standby, target)
        assertEquals(n.identity, graph.repository.activeNight.value?.identity)
        assertTrue(events(n).none { it.kind == EventKind.STOPPED })
    }

    @Test fun lateOffConfirmationNeedsTheTargetButNotProgrammeProgress() = runBlocking {
        useRealHistory()
        val n = start(); advance(30)
        swallow = press(Mode.STANDBY)
        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.OFF).kind)
        graph.actions.observeStatus(demo.status.value!!, target)
        assertNotNull("running is not an Off confirmation", graph.repository.activeNight.value)
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        val head = demo.status.value!!.copy(extra = null)
        val receipt = graph.actions.statusReceipt()
        graph.actions.observeStatus(head, target, source = "ble:AA:BB:CC:DD:EE:FF", receipt = receipt)
        assertNotNull("another BedJet cannot confirm Off", graph.repository.activeNight.value)
        assertTrue(events(n).none { it.kind == EventKind.STOPPED })
        graph.actions.observeStatus(head, target, receipt = receipt)
        assertNull("Standby is in the status head", graph.repository.activeNight.value)
        assertEquals(1, events(n).count { it.kind == EventKind.STOPPED })
    }

    @Test fun aPendingEndSurvivesRestartAndFreshStandbyWinsBeforeScheduledExpiry() = runBlocking {
        useRealHistory()
        val n = start(); advance(30)
        swallow = press(Mode.STANDBY)
        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.END_NIGHT).kind)
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        val savedClock = Clock.fixed(ZonedDateTime.parse(n.endsAt).plusSeconds(1).toInstant(), ZoneOffset.UTC)
        graph = graphs.fresh { Graph(context, link) { scope, now -> Repository(context, scope, now = now) } }
        graph.clock = savedClock
        graph.actions.freshStatusMs = 40
        val writes = sent.size
        graph.actions.reconcile()
        assertNull(graph.repository.activeNight.value)
        assertEquals(writes, sent.size)
        assertEquals("Off is stopped even when its old end time has passed", 1, events(n).count { it.kind == EventKind.STOPPED })
        assertTrue(events(n).none { it.kind == EventKind.ENDED })
    }

    @Test fun reconcileCannotUseAnotherUnitsStandbyToConfirmOff() = runBlocking {
        useRealHistory()
        val n = start(); advance(30)
        swallow = press(Mode.STANDBY)
        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.OFF).kind)
        val running = demo.status.value!!
        foreign = SourcedStatus("ble:AA:BB:CC:DD:EE:FF", running.copy(mode = Mode.STANDBY))
        graph.actions.reconcile()
        assertEquals(n.identity, graph.repository.activeNight.value?.identity)
        assertEquals(Confidence.UNKNOWN, graph.repository.activeNight.value?.confidence)
        assertTrue(events(n).none { it.kind == EventKind.STOPPED })
        foreign = null
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        graph.actions.reconcile()
        assertNull(graph.repository.activeNight.value)
        assertEquals(1, events(n).count { it.kind == EventKind.STOPPED })
    }

    @Test fun reconcileAcceptsFreshTargetStandbyWithoutWaitingForAProgressTail() = runBlocking {
        useRealHistory()
        val n = start(); advance(30)
        swallow = press(Mode.STANDBY)
        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.OFF).kind)
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        headsOnly = true
        graph.actions.reconcile()
        assertNull("a fresh Standby head is enough to confirm the pending end", graph.repository.activeNight.value)
        assertEquals(1, events(n).count { it.kind == EventKind.STOPPED })
    }

    @Test fun takeBackSettlesAPendingOffFromItsFreshStandbyRead() = runBlocking {
        useRealHistory()
        val n = start(); advance(30)
        swallow = press(Mode.STANDBY)
        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.OFF).kind)
        // The unit stops without an observer delivery. Take back must use its own fresh report.
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        graph.actions.releaseForOtherPhone()
        headsOnly = true
        val writes = sent.size
        val result = graph.actions.takeBack()
        assertEquals(result.message, OutcomeKind.LOCAL, result.kind)
        assertNull(graph.repository.activeNight.value)
        assertEquals(writes, sent.size)
        assertEquals(1, events(n).count { it.kind == EventKind.STOPPED })
        assertTrue(events(n).none { it.kind == EventKind.REMOTE_CHANGE || it.kind == EventKind.ENDED })
    }

    @Test fun refusedStartAndReapplyCannotEraseThePendingOff() = runBlocking {
        useRealHistory()
        val n = start(); advance(30)
        swallow = press(Mode.STANDBY)
        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.OFF).kind)
        val writes = sent.size
        assertEquals(OutcomeKind.REFUSED, run(NightActions.Command.REAPPLY).kind)
        graph.repository.updateSettings { it.setWakeOverride(graph.now().plusMinutes(1), graph.now()) }
        assertEquals(OutcomeKind.REFUSED, run(NightActions.Command.START_NIGHT).kind)
        assertEquals(writes, sent.size)
        assertEquals(n.identity, graph.repository.activeNight.value?.identity)
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        graph.actions.observeStatus(demo.status.value!!, target)
        assertNull("nothing superseded the ending intention", graph.repository.activeNight.value)
        assertEquals(1, events(n).count { it.kind == EventKind.STOPPED })
    }

    @Test fun anUnconfirmedOffDoesNotExpireAsAnEndedProgramme() = runBlocking {
        val n = start(); advance(30)
        swallow = press(Mode.STANDBY)
        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.OFF).kind)
        graph.clock = Clock.fixed(ZonedDateTime.parse(n.endsAt).plusSeconds(1).toInstant(), ZoneOffset.UTC)
        assertFalse("an unresolved Off must not be relabelled as natural completion", graph.actions.expire(n.identity))
        assertEquals(n.identity, graph.repository.activeNight.value?.identity)
        assertTrue(events(n).none { it.kind == EventKind.ENDED || it.kind == EventKind.STOPPED })
    }

    @Test fun aReplacementCannotInheritThePreviousNightsUnconfirmedOff() = runBlocking {
        val old = start(); advance(30)
        swallow = press(Mode.STANDBY)
        assertEquals(OutcomeKind.UNKNOWN, run(NightActions.Command.OFF).kind)
        swallow = { false }
        assertEquals(OutcomeKind.CONFIRMED, run(NightActions.Command.START_NIGHT).kind)
        val replacement = graph.repository.activeNight.value!!
        assertNotEquals(old.identity, replacement.identity)
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        graph.actions.observeStatus(demo.status.value!!, target)
        assertEquals(replacement.identity, graph.repository.activeNight.value?.identity)
        assertEquals(Confidence.UNKNOWN, graph.repository.activeNight.value?.confidence)
        assertTrue(events(replacement).none { it.kind == EventKind.STOPPED })
    }

    @Test fun anUnknownNightWithoutAnEndingCommandIsNotClosedByStandby() = runBlocking {
        val n = start(); advance(30)
        graph.repository.setActiveNight(n.copy(confidence = Confidence.UNKNOWN))
        demo.send(Codec.setMode(Mode.STANDBY)!!)
        graph.actions.observeStatus(demo.status.value!!, target)
        graph.actions.reconcile()
        assertEquals(n.identity, graph.repository.activeNight.value?.identity)
        assertTrue(events(n).none { it.kind == EventKind.STOPPED })
    }

    @Test fun aRemoteEndingCommandWithoutConfirmationIsRefusedBeforeSending() = runBlocking {
        val n = start(); advance(30)
        val writes = sent.size
        val outcome = graph.actions.remote("Off", endsNight = true, expected = n.identity) { it.stop() }
        assertEquals(OutcomeKind.REFUSED, outcome.kind)
        assertEquals(writes, sent.size)
        assertEquals(n, graph.repository.activeNight.value)
        assertTrue(events(n).none { it.kind == EventKind.STOPPED })
    }

    // Quick actions

    @Test fun turboTheBedJetReportsEndsTheNight() = runBlocking {
        start(); advance(30)
        val outcome = run(NightActions.Command.TURBO)
        assertEquals(OutcomeKind.CONFIRMED, outcome.kind)
        assertEquals(text(R.string.runtime_turbo), outcome.message)
        assertNull(graph.repository.activeNight.value)
    }

    @Test fun turboTheBedJetNeverReportsDoesNotEndTheNight() = runBlocking {
        val n = start(); advance(30)
        swallow = press(Mode.TURBO)
        val outcome = run(NightActions.Command.TURBO)
        assertEquals(OutcomeKind.UNKNOWN, outcome.kind)
        assertEquals(text(R.string.runtime_sent_unconfirmed, text(R.string.runtime_turbo)), outcome.message)
        assertEquals(n.identity, graph.repository.activeNight.value?.identity)
        assertEquals(Confidence.UNKNOWN, graph.repository.activeNight.value!!.confidence)
    }

    @Test fun aMatchingProgrammeTurboBeforeTheWriteCannotConfirmQuickTurbo() = runBlocking {
        val started = graph.actions.execute(graph.actions.capture(NightActions.Command.START_NIGHT, Presets.winterWarm.id))
        assertEquals(OutcomeKind.CONFIRMED, started.kind)
        val night = graph.repository.activeNight.value!!
        assertEquals(Mode.TURBO, demo.status.value!!.mode)
        assertTrue(demo.status.value!!.extra!!.programStep > 0)
        swallow = { true }

        val outcome = run(NightActions.Command.TURBO)

        assertEquals("the existing programme is not a new manual Turbo", OutcomeKind.UNKNOWN, outcome.kind)
        assertEquals(night.identity, graph.repository.activeNight.value?.identity)
        assertEquals(Confidence.UNKNOWN, graph.repository.activeNight.value?.confidence)
        assertTrue(events(night).none { it.kind == EventKind.STOPPED })
    }

    @Test fun aPostSendProgrammeStepCannotConfirmAManualPreset() = runBlocking {
        demo.connect()
        reportStatus = { it.copy(extra = it.extra!!.copy(programStep = 2)) }

        val outcome = run(NightActions.Command.TURBO)

        assertEquals("matching mode and controls still describe a programme", OutcomeKind.ACCEPTED, outcome.kind)
    }

    @Test fun aPostSendHeadWithoutProgressCannotConfirmAManualPreset() = runBlocking {
        demo.connect()
        headsOnly = true

        val outcome = run(NightActions.Command.TURBO)

        assertEquals("manual mode cannot be established without the extension", OutcomeKind.ACCEPTED, outcome.kind)
    }

    @Test fun aManualPresetRejectsAnEarlyOrExtendedRuntimeIncludingTheOldTwoMinuteBoundaries() = runBlocking {
        demo.connect()
        for (seconds in listOf(1679, 1680, 1794, 1801, 1920, 1921)) {
            reportStatus = { it.copy(remainingSeconds = seconds) }
            assertEquals("30-minute Warm must reject $seconds seconds", OutcomeKind.ACCEPTED, run(NightActions.Command.WARM).kind)
        }
    }

    @Test fun aManualPresetAcceptsBothRuntimeToleranceBoundaries() = runBlocking {
        demo.connect()
        for (seconds in listOf(1795, 1799, 1800)) {
            reportStatus = { it.copy(remainingSeconds = seconds) }
            assertEquals("30-minute Warm accepts $seconds seconds", OutcomeKind.CONFIRMED, run(NightActions.Command.WARM).kind)
        }
    }

    @Test fun aManualPresetAllowsElapsedSendTimeDespiteAWallClockCorrection() = runBlocking {
        demo.connect()
        var elapsed = 0L
        graph.actions.elapsedMs = { elapsed }
        afterSend = { command ->
            if (command.first() == 0x02.toByte()) {
                elapsed += 60_000
                graph.clock = Clock.offset(graph.clock, Duration.ofHours(-1))
                context.graph.clock = graph.clock
            }
        }

        for (seconds in listOf(1735, 1740)) {
            reportStatus = { it.copy(remainingSeconds = seconds) }
            assertEquals("after one elapsed minute, $seconds seconds is a tolerance boundary", OutcomeKind.CONFIRMED,
                run(NightActions.Command.WARM).kind)
        }
    }

    @Test fun aManualPresetRejectsARuntimeBeyondTheElapsedUpperBoundary() = runBlocking {
        demo.connect()
        var elapsed = 0L
        graph.actions.elapsedMs = { elapsed }
        reportStatus = { it.copy(remainingSeconds = 1741) }
        afterSend = { command ->
            if (command.first() == 0x02.toByte()) {
                elapsed += 60_000
                graph.clock = Clock.offset(graph.clock, Duration.ofHours(-1))
                context.graph.clock = graph.clock
            }
        }

        assertEquals("after one elapsed minute, more than 29 minutes left is outside the tolerance", OutcomeKind.ACCEPTED,
            run(NightActions.Command.WARM).kind)
    }

    @Test fun aSnoozeIsConfirmedOnlyByTheBedJetsReport() = runBlocking {
        start(); advance(30)
        assertEquals(OutcomeKind.CONFIRMED, run(NightActions.Command.SNOOZE_WARM).kind)
        swallow = press(Mode.COOL)
        val outcome = run(NightActions.Command.SNOOZE_COOL)
        assertEquals(OutcomeKind.ACCEPTED, outcome.kind)
        assertTrue(outcome.message, outcome.message.startsWith(text(R.string.runtime_sent_unconfirmed, "")))
    }

    // Remote

    @Test fun anUnchangedTemperatureIsSentAndRequiresAFreshRead() = runBlocking {
        demo.connect()
        demo.send(Codec.setMode(Mode.HEAT)!!)
        demo.send(Codec.setTemperature(70))
        val before = sent.size

        val outcome = graph.actions.remote("Temperature set", affectsProgramme = true, confirms = { it.targetTemperature == 70 }) {
            it.setTemperature(70)
        }

        assertEquals(OutcomeKind.CONFIRMED, outcome.kind)
        assertEquals("an unchanged request is still sent", before + 1, sent.size)
        assertTrue(sent.last().contentEquals(Codec.setTemperature(70)))
        assertEquals("the pre-send snapshot cannot confirm a programme-affecting control", 1, disconnects)
    }

    @Test fun anAlreadyMatchingModeWaitsForAPostSendReport() = runBlocking {
        demo.connect()
        demo.send(Codec.setMode(Mode.HEAT)!!)
        val written = CompletableDeferred<Unit>()
        swallow = press(Mode.HEAT)
        afterSend = { if (it.contentEquals(Codec.setMode(Mode.HEAT)!!)) written.complete(Unit) }
        graph.actions.confirmMs = 10_000
        val outcome = async {
            graph.actions.remote("Heat", endsNight = true, confirms = { it.mode == Mode.HEAT }) { it.setMode(Mode.HEAT) }
        }
        try {
            withTimeout(5_000) { written.await() }
            assertNull("the pre-send mode must not finish the command after write finalisation",
                withTimeoutOrNull(1_000) { outcome.await() })
            assertFalse("a running mode is not a complete-state pre-send confirmation", outcome.isCompleted)
            demo.send(Codec.setTemperature(70))
            assertEquals(OutcomeKind.CONFIRMED, withTimeout(5_000) { outcome.await() }.kind)
            assertEquals(0, disconnects)
        } finally { outcome.cancel() }
    }

    @Test fun anAlreadyMatchingTimerWaitsForAPostSendReport() = runBlocking {
        demo.connect()
        demo.send(Codec.setMode(Mode.HEAT)!!)
        demo.send(Codec.setRuntime(30))
        val written = CompletableDeferred<Unit>()
        swallow = { it.contentEquals(Codec.setRuntime(30)) }
        afterSend = { if (it.contentEquals(Codec.setRuntime(30))) written.complete(Unit) }
        graph.actions.confirmMs = 10_000
        val outcome = async {
            graph.actions.remote("Timer set", affectsProgramme = true, confirms = { it.remainingSeconds == 1800 }) { it.setRuntime(30) }
        }
        try {
            withTimeout(5_000) { written.await() }
            assertNull("the pre-send timer must not finish the command after write finalisation",
                withTimeoutOrNull(1_000) { outcome.await() })
            assertFalse("a matching countdown can predate the requested timer reset", outcome.isCompleted)
            demo.send(Codec.setTemperature(70))
            assertEquals(OutcomeKind.CONFIRMED, withTimeout(5_000) { outcome.await() }.kind)
            assertEquals(0, disconnects)
        } finally { outcome.cancel() }
    }

    @Test fun unchangedLightsMuteAndNoticeAreStillSentAndConfirmedWithoutAFreshRead() = runBlocking {
        demo.connect()
        swallow = { true }
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.remote("Lights on", confirms = { it.extra?.ledEnabled == true }) { it.setLed(true) }.kind)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.remote("Beeps on", confirms = { it.extra?.beepsMuted == false }) { it.setMuted(false) }.kind)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.remote("Reminder cleared", confirms = { it.extra?.notification == 0 }) { it.acknowledge() }.kind)
        assertEquals("every accepted auxiliary request is still sent", 3, sent.size)
        assertEquals(0, disconnects)
    }

    @Test fun aChangedRemoteValueWaitsForItsLaterTargetReport() = runBlocking {
        demo.connect()
        demo.send(Codec.setMode(Mode.HEAT)!!)
        demo.send(Codec.setTemperature(70))
        val written = CompletableDeferred<Unit>()
        swallow = { it.contentEquals(Codec.setTemperature(72)) }
        afterSend = { if (it.contentEquals(Codec.setTemperature(72))) written.complete(Unit) }
        graph.actions.confirmMs = 10_000
        val outcome = async {
            graph.actions.remote("Temperature set", affectsProgramme = true, confirms = { it.targetTemperature == 72 }) { it.setTemperature(72) }
        }
        try {
            withTimeout(5_000) { written.await() }
            assertFalse("a different current value cannot confirm an accepted write", outcome.isCompleted)
            demo.send(Codec.setTemperature(72))
            assertEquals(OutcomeKind.CONFIRMED, withTimeout(5_000) { outcome.await() }.kind)
            assertEquals("the later target report avoids the fallback read", 0, disconnects)
        } finally { outcome.cancel() }
    }

    @Test fun anotherUnitsAlreadyMatchingValueCannotConfirmTheWrite() = runBlocking {
        demo.connect()
        demo.send(Codec.setMode(Mode.HEAT)!!)
        foreign = SourcedStatus("ble:AA:BB:CC:DD:EE:FF", demo.status.value!!.copy(targetTemperature = 70))
        val outcome = graph.actions.remote("Temperature set", affectsProgramme = true, confirms = { it.targetTemperature == 70 }) {
            it.setTemperature(70)
        }
        assertEquals(OutcomeKind.ACCEPTED, outcome.kind)
        assertTrue("the guarded request is still sent", sent.single().contentEquals(Codec.setTemperature(70)))
    }

    @Test fun anAlreadyMatchingStatusCannotHideASendFailure() = runBlocking {
        demo.connect()
        val outcome = graph.actions.remote("Off", confirms = { it.mode == Mode.STANDBY }) {
            throw BedJetError.NotConnected()
        }
        assertEquals(OutcomeKind.FAILED, outcome.kind)
    }

    @Test fun aFailedSendStillMakesTheTrackedNightUnknownWhenItsCurrentStatusMatches() = runBlocking {
        val night = start()
        val mode = demo.status.value!!.mode
        val outcome = graph.actions.remote("Mode set", endsNight = true, expected = night.identity,
            confirms = { it.mode == mode }) { throw BedJetError.NotConnected() }
        assertEquals(OutcomeKind.UNKNOWN, outcome.kind)
        assertEquals(night.identity, graph.repository.activeNight.value?.identity)
        assertEquals(Confidence.UNKNOWN, graph.repository.activeNight.value?.confidence)
        assertTrue(events(night).none { it.kind == EventKind.STOPPED })
    }

    @Test fun aRemoteChangeIsConfirmedOnlyByAMatchingReport() = runBlocking {
        demo.connect()
        demo.send(Codec.setMode(Mode.HEAT)!!)
        val set = graph.actions.remote("Temperature set", affectsProgramme = true, confirms = { it.targetTemperature == 70 }) { it.setTemperature(70) }
        assertEquals(OutcomeKind.CONFIRMED, set.kind)
        assertEquals("Temperature set", set.message)
        swallow = { it[0] == 0x03.toByte() }
        val unseen = graph.actions.remote("Temperature set", affectsProgramme = true, confirms = { it.targetTemperature == 72 }) { it.setTemperature(72) }
        assertEquals(OutcomeKind.ACCEPTED, unseen.kind)
        assertEquals(text(R.string.runtime_sent_unconfirmed, "Temperature set"), unseen.message)
        val unchecked = graph.actions.remote("Reminder cleared") { it.acknowledge() }
        assertEquals("with nothing to compare, it is only sent", OutcomeKind.ACCEPTED, unchecked.kind)
    }

    @Test fun aRemoteModeChangeTheBedJetNeverReportsKeepsTheNightUnknown() = runBlocking {
        val n = start(); advance(30)
        swallow = press(Mode.HEAT)
        val outcome = graph.actions.remote("Heat", endsNight = true, expected = n.identity, confirms = { it.mode == Mode.HEAT }) { it.setMode(Mode.HEAT) }
        assertEquals(OutcomeKind.UNKNOWN, outcome.kind)
        assertEquals(n.identity, graph.repository.activeNight.value?.identity)
        swallow = { false }
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.remote("Heat", endsNight = true, expected = n.identity,
            confirms = { it.mode == Mode.HEAT }) { it.setMode(Mode.HEAT) }.kind)
        assertNull(graph.repository.activeNight.value)
    }

    // Boost

    /** Not reproduced: the start's own confirmation is a report after the start showing step 1. Kept as a guard. */
    @Test fun aBoostWhoseStartTheBedJetNeverReportsIsUnknown() = runBlocking {
        swallow = { it.contentEquals(Codec.startProgram(2)) }
        val outcome = run(NightActions.Command.BOOST)
        assertEquals(OutcomeKind.UNKNOWN, outcome.kind)
        assertEquals(Confidence.UNKNOWN, graph.repository.runtime.value.slotWrite?.confidence)
    }
    private fun requested() = graph.actions.capture(NightActions.Command.OFF, requireIdentity = true)
    private fun fanCommands() = sent.filter { it.firstOrNull()?.toInt() == 7 }.map { it[1].toInt() }

    private suspend fun startManualCool(step: Int = 7) {
        useRealHistory()
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.selectRemoteMode("Cool", requested(), Mode.COOL).kind)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.adjustRemoteControl("Fan", requested(), Mode.COOL, null, step).kind)
        sent.clear()
    }

    @Test fun gradualFanIsOptInAndOnlySavesTheFinalConfirmedTarget() = runBlocking {
        startManualCool()
        assertFalse(graph.repository.settings.value.gradualFan)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.adjustRemoteControl("Fan", requested(), Mode.COOL, null, 19).kind)
        assertEquals(listOf(19), fanCommands())
        graph.repository.updateSettings { it.copy(gradualFan = true) }
        sent.clear()
        val timer = demo.status.value!!.remainingSeconds
        afterSend = { assertEquals(19, graph.repository.settings.value.manualFor(target, Mode.COOL)?.fanStep) }
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.adjustRemoteControl("Fan", requested(), Mode.COOL, null, 7).kind)
        assertEquals(listOf(16, 13, 10, 7), fanCommands())
        assertEquals(7, graph.repository.settings.value.manualFor(target, Mode.COOL)?.fanStep)
        assertEquals(timer, demo.status.value!!.remainingSeconds)
        // This fixture normally freezes time. Exercise all seven seconds of the rise with
        // a ticking BedJet, so that neither an extended nor a frozen timer can pass.
        val start = graph.now().toInstant()
        val times = listOf(1L, 2L, 4L, 5L, 7L).iterator()
        afterSend = {
            graph.clock = Clock.fixed(start.plusSeconds(times.next()), ZoneOffset.UTC)
            demo.tick()
        }
        sent.clear()
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.adjustRemoteControl("Fan", requested(), Mode.COOL, null, 19).kind)
        assertEquals(timer - 7, demo.status.value!!.remainingSeconds)
        assertEquals(listOf(10, 13, 15, 17, 19), fanCommands())
        assertEquals(fanCommands().size, sent.size)
        assertEquals(19, graph.repository.settings.value.manualFor(target, Mode.COOL)?.fanStep)
    }

    @Test fun gradualOffInterruptsWhileWaitingAndThereIsNoFanReplay() = runBlocking {
        startManualCool()
        graph.repository.updateSettings { it.copy(gradualFan = true) }
        val first = CompletableDeferred<Unit>()
        val blocked = CompletableDeferred<Unit>()
        afterSend = { if (it.contentEquals(Codec.setFan(10))) { first.complete(Unit); blocked.await() } }
        val rise = async { graph.actions.adjustRemoteControl("Fan", requested(), Mode.COOL, null, 19) }
        try {
            withTimeout(5_000) { first.await() }
            val stopped = withTimeout(3_000) { run(NightActions.Command.OFF) }
            assertEquals(OutcomeKind.CONFIRMED, stopped.kind)
            assertEquals(OutcomeKind.CANCELLED, rise.await().kind)
        } finally { blocked.complete(Unit) }
        assertEquals(listOf(10), fanCommands())
        assertEquals(Mode.STANDBY, demo.status.value!!.mode)
        assertEquals(7, graph.repository.settings.value.manualFor(target, Mode.COOL)?.fanStep)
        assertTrue(press(Mode.STANDBY)(sent.last()))
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.selectRemoteMode("Dry", requested(), Mode.DRY).kind)
        assertEquals(listOf(10), fanCommands())
    }

    @Test fun gradualFanRefusesAnUnsafeHeatDestinationBeforeEvenOneIntermediateWrite() = runBlocking {
        useRealHistory()
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.selectRemoteMode("Heat", requested(), Mode.HEAT).kind)
        graph.repository.updateSettings { it.copy(gradualFan = true) }
        // Two hours is allowed at 40 °C and 20% but too long at full speed.
        graph.controller().runManual(Mode.HEAT, 80, 3, 120)
        assertEquals(7_200, demo.status.value!!.remainingSeconds)
        sent.clear()
        val result = graph.actions.adjustRemoteControl("Fan", requested(), Mode.HEAT, null, 19)
        assertFalse(result.succeeded)
        assertTrue(sent.isEmpty())
        assertEquals(3, demo.status.value!!.fanStep)
        assertEquals(7_200, demo.status.value!!.remainingSeconds)
        assertNull(graph.repository.settings.value.manualFor(target, Mode.HEAT))
    }

    @Test fun gradualMissingReceiptNeverAdvancesOrCommitsAnUnconfirmedSpeed() = runBlocking {
        startManualCool()
        graph.repository.updateSettings { it.copy(gradualFan = true) }
        val initialDisconnects = disconnects
        swallow = { it.contentEquals(Codec.setFan(10)) }
        assertFalse(graph.actions.adjustRemoteControl("Fan", requested(), Mode.COOL, null, 19).succeeded)
        assertEquals(listOf(10), fanCommands())
        assertEquals(initialDisconnects, disconnects)
        assertEquals(7, graph.repository.settings.value.manualFor(target, Mode.COOL)?.fanStep)
    }

    @Test fun gradualPresetDoesNotContinueAfterConnectionReplacementEvenWithIdenticalStatus() = runBlocking {
        graph.repository.updateSettings { it.copy(gradualFan = true) }
        afterSend = { if (it.contentEquals(Codec.setRuntime(15))) connectionIdentity = Any() }
        val request = graph.actions.capture(NightActions.Command.COOL).copy(actionPreset = ActionPreset(Mode.COOL, 44, 65, 15))
        assertFalse(graph.actions.execute(request).succeeded)
        assertEquals(listOf(7), fanCommands())
        assertEquals(1, sent.count { it.contentEquals(Codec.setRuntime(15)) })
    }

    @Test fun gradualFanDoesNotFollowAReconnectedUnitOrAnotherManualRun() = runBlocking {
        startManualCool()
        graph.repository.updateSettings { it.copy(gradualFan = true) }
        afterSend = { if (it.contentEquals(Codec.setFan(10))) demo.disconnect() }
        assertFalse(graph.actions.adjustRemoteControl("Fan", requested(), Mode.COOL, null, 19).succeeded)
        assertEquals(listOf(10), fanCommands())
        afterSend = {}
        demo.connect()
        assertEquals(7, graph.repository.settings.value.manualFor(target, Mode.COOL)?.fanStep)
        assertEquals(listOf(10), fanCommands())
    }

    @Test fun aCoolDraftProvesItsOwnTimerBeforeAnInterruptedFanRampAndKeepsTileMemory() = runBlocking {
        useRealHistory()
        val saved = ManualControls(target, Mode.COOL, 44, 7, 90)
        graph.repository.updateSettings { it.copy(gradualFan = true).rememberManual(saved) }
        val timer = Codec.setRuntime(15)
        val firstFan = Codec.setFan(10)
        var secondsAtFan: Int? = null
        afterSend = {
            if (it.contentEquals(firstFan)) {
                secondsAtFan = demo.status.value?.remainingSeconds
                demo.disconnect()
            }
        }
        val draft = ActionPreset(Mode.COOL, 44, 70, 15)
        val offered = graph.actions.capture(NightActions.Command.COOL, requireIdentity = true)
        val result = graph.actions.selectRemoteMode("Start Cool", offered, Mode.COOL, idleCool = draft)
        assertFalse(result.succeeded)
        assertEquals(1, sent.count { it.contentEquals(timer) })
        assertTrue(sent.indexOfFirst { it.contentEquals(timer) } < sent.indexOfFirst { it.contentEquals(firstFan) })
        assertEquals(15 * 60, secondsAtFan)
        assertEquals(listOf(10), fanCommands())
        assertEquals(saved, graph.repository.settings.value.manualFor(target, Mode.COOL))
    }

    @Test fun gradualPresetSetsItsTimerOnceAndTurboRemainsOneFullStep() = runBlocking {
        graph.repository.updateSettings { it.copy(gradualFan = true) }
        val preset = ActionPreset(Mode.COOL, 44, 65, 15)
        val request = graph.actions.capture(NightActions.Command.COOL).copy(actionPreset = preset)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.execute(request).kind)
        assertEquals(listOf(7, 10, 12), fanCommands())
        assertEquals(1, sent.count { it.contentEquals(Codec.setRuntime(15)) })
        sent.clear()
        assertEquals(OutcomeKind.CONFIRMED, run(NightActions.Command.TURBO).kind)
        assertEquals(listOf(19), fanCommands())
    }

    @Test fun manualRemoteRemembersOnlyConfirmedChoicesAndReappliesOnModeSelection() = runBlocking {
        useRealHistory()
        fun request() = graph.actions.capture(NightActions.Command.OFF, requireIdentity = true)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.selectRemoteMode("Cool", request(), Mode.COOL).kind)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.adjustRemoteControl("Fan", request(), Mode.COOL, null, 10).kind)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.adjustRemoteControl("Temperature", request(), Mode.COOL, 46, null).kind)
        swallow = { it.contentEquals(Codec.setFan(11)) }
        assertNotEquals(OutcomeKind.CONFIRMED, graph.actions.adjustRemoteControl("Fan", request(), Mode.COOL, null, 11).kind)
        assertEquals(ManualControls(target, Mode.COOL, 46, 10), graph.repository.settings.value.manualFor(target, Mode.COOL))
        swallow = { false }
        graph.actions.selectRemoteMode("Heat", request(), Mode.HEAT)
        val before = sent.size
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.selectRemoteMode("Cool", request(), Mode.COOL).kind)
        assertTrue(sent.drop(before).any { it.contentEquals(Codec.setFan(10)) })
        assertTrue(sent.drop(before).any { it.contentEquals(Codec.setTemperature(46)) })
        assertEquals(Mode.COOL, graph.link.latestSourcedStatus()?.status?.mode)
    }

    @Test fun remoteTimerHasToBeConfirmedAndIsAppliedOnceOnlyInItsOwnMode() = runBlocking {
        useRealHistory()
        suspend fun select(mode: Mode) = graph.actions.selectRemoteMode(mode.name,
            graph.actions.capture(NightActions.Command.OFF, requireIdentity = true), mode)
        suspend fun set(minutes: Int) = graph.actions.remoteDuration("Timer",
            io.github.willzy12h.nocturne.ui.captureDuration(graph, requireNotNull(graph.link.latestSourcedStatus()).status, minutes).request)
        assertEquals(OutcomeKind.CONFIRMED, select(Mode.COOL).kind)
        assertEquals(OutcomeKind.CONFIRMED, set(90).kind)
        assertEquals(90, graph.repository.settings.value.manualFor(target, Mode.COOL)?.minutes)
        swallow = { it.contentEquals(Codec.setRuntime(30)) }
        assertNotEquals(OutcomeKind.CONFIRMED, set(30).kind)
        assertEquals(90, graph.repository.settings.value.manualFor(target, Mode.COOL)?.minutes)
        swallow = { false }
        val sentAt = sent.size
        assertEquals(OutcomeKind.CONFIRMED, select(Mode.HEAT).kind)
        assertFalse(sent.drop(sentAt).any { it.contentEquals(Codec.setRuntime(90)) })
        assertEquals(OutcomeKind.CONFIRMED, select(Mode.COOL).kind)
        assertEquals(1, sent.drop(sentAt).count { it.contentEquals(Codec.setRuntime(90)) })
        assertEquals(5400, graph.link.latestSourcedStatus()?.status?.remainingSeconds)
        assertNull(graph.repository.settings.value.manualFor(target, Mode.HEAT))
    }

    @Test fun externalStartCannotUseAnEditedProfileAfterConsent() = runBlocking {
        val profile = graph.repository.tonightsProfile()!!
        val request = graph.actions.capture(NightActions.Command.START_NIGHT, profile.id, requireIdentity = true)
            .copy(reviewedProfileHash = reviewedProfileHash(profile), replacementConfirmed = true)
        graph.repository.saveProfile(profile.copy(name = "Changed since approval"))
        val result = graph.actions.execute(request)
        assertEquals(OutcomeKind.STALE, result.kind)
        assertTrue(sent.none { it.contentEquals(Codec.startProgram(2)) })
    }

    @Test fun anInvalidSavedHeatPairCannotStartAndItsRepairIsLocal() = runBlocking {
        useRealHistory()
        val invalid = ManualControls(target, Mode.HEAT, 80, 19, 360)
        assertTrue(invalid.needsReview)
        graph.repository.updateSettings { it.rememberManual(invalid) }
        val request = graph.actions.capture(NightActions.Command.OFF)
        val count = sent.size
        assertEquals(OutcomeKind.REFUSED, graph.actions.selectRemoteMode("Heat", request, Mode.HEAT).kind)
        val choices = invalid.repairs()
        assertTrue(choices.isNotEmpty())
        assertTrue(choices.all { !it.needsReview })
        graph.repository.updateSettings { it.rememberManual(choices.first()) }
        assertEquals(count, sent.size)
    }

    @Test fun aNewStopBeforeAdmissionOrDuringTheRadioWaitWinsOverHeat() = runBlocking {
        useRealHistory()
        val request = graph.actions.capture(NightActions.Command.OFF)
        val original = io.github.willzy12h.nocturne.core.link.StatusReceiptOrder.next()
        graph.actions.recordStopIntent()
        val held = graph.actions.selectRemoteMode("Heat", request, Mode.HEAT, selectionOrder = original)
        assertFalse(held.succeeded)
        beforeBoundary = { if (it.contentEquals(Codec.setMode(Mode.HEAT))) graph.actions.recordStopIntent() }
        val delayed = graph.actions.selectRemoteMode("Heat", request, Mode.HEAT, afterOff = { true })
        assertFalse(delayed.succeeded)
        assertTrue(sent.none { it.contentEquals(Codec.setMode(Mode.HEAT)) })
    }

    @Test fun aDifferentTimerStopsAGradualPresetBeforeItsNextFanWrite() = runBlocking {
        graph.repository.updateSettings { it.copy(gradualFan = true) }
        afterSend = { if (it.contentEquals(Codec.setFan(10))) reportStatus = { row -> row.copy(remainingSeconds = 60) } }
        val request = graph.actions.capture(NightActions.Command.COOL).copy(actionPreset = ActionPreset(Mode.COOL, 44, 65, 15))
        assertFalse(graph.actions.execute(request).succeeded)
        assertEquals(listOf(7, 10), fanCommands())
        assertEquals(1, sent.count { it.contentEquals(Codec.setRuntime(15)) })
    }

    @Test fun timerProofUsesElapsedTimeAcrossShortAndLongRuns() = runBlocking {
        useRealHistory()
        graph.actions.selectRemoteMode("Cool", graph.actions.capture(NightActions.Command.OFF), Mode.COOL)
        val first = requireNotNull(link.latestSourcedStatus()).status
        var tick = 0L
        val receipt = TimerReceipt(link, target) { tick }
        for (minutes in listOf(1, 5, 15, 30)) {
            receipt.mark()
            tick += 7_100
            graph.clock = Clock.offset(graph.clock, java.time.Duration.ofHours(1))
            for (delta in listOf(-6, -5, 0, 1, 7, 120)) {
                val report = SourcedStatus(target, first.copy(remainingSeconds = minutes * 60 - 7 + delta))
                foreign = report
                assertEquals(delta in -5..0, receipt.matches(report.status, minutes))
            }
            val previous = foreign!!
            receipt.mark()
            assertFalse(receipt.matches(previous.status, minutes))
        }
    }

    @Test fun expiryInsideTheRadioQueueCancelsAfterOffBeforeTheFirstPacket() = runBlocking {
        useRealHistory()
        val request = graph.actions.capture(NightActions.Command.OFF)
        var expired = false
        beforeBoundary = { if (it.contentEquals(Codec.setMode(Mode.HEAT))) expired = true }
        val result = graph.actions.selectRemoteMode("Heat", request, Mode.HEAT, afterOff = { advanced -> !advanced || !expired })
        assertTrue(expired)
        assertEquals(OutcomeKind.CANCELLED, result.kind)
        assertTrue(sent.none { it.contentEquals(Codec.setMode(Mode.HEAT)) })
    }

    @Test fun staleNotificationCannotSubstituteAChangedPresetOrSendAMode() = runBlocking {
        val saved = graph.repository.settings.value.snoozeWarm
        val request = graph.actions.capture(NightActions.Command.SNOOZE_WARM, requireIdentity = true)
            .copy(origin = CommandOrigin.NOTIFICATION, actionPreset = saved)
        graph.repository.updateSettings { it.copy(snoozeWarm = saved.copy(mode = Mode.COOL, temperature = 44)) }
        assertEquals(OutcomeKind.STALE, graph.actions.execute(request).kind)
        assertTrue(sent.isEmpty())
    }

    @Test fun timerProofRequiresItsOwnFreshProgressOnTheOriginalConnection() = runBlocking {
        useRealHistory()
        graph.actions.selectRemoteMode("Cool", graph.actions.capture(NightActions.Command.OFF), Mode.COOL)
        val old = requireNotNull(link.latestSourcedStatus())
        val desired = old.status.copy(remainingSeconds = 600)
        val proof = TimerReceipt(link, target) { 500L }
        proof.mark()
        foreign = old.copy(status = desired)
        assertFalse(proof.matches(desired, 10))
        foreign = SourcedStatus(target, desired, progressReceiptOrder = old.receiptOrder)
        assertFalse(proof.matches(desired, 10))
        for (left in listOf(594, 595, 600, 601)) {
            val report = SourcedStatus(target, desired.copy(remainingSeconds = left))
            foreign = report
            assertEquals(left in 595..600, proof.matches(report.status, 10))
        }
        foreign = SourcedStatus(target, desired)
        connectionIdentity = Any()
        assertFalse(proof.matches(desired, 10))
    }

    @Test fun restoringHeatChecksTheCombinedFanAndTemperatureBeforeEitherWrite() = runBlocking {
        useRealHistory()
        graph.repository.updateSettings { it.rememberManual(ManualControls(target, Mode.HEAT, 72, 19)) }
        reportStatus = { it.copy(remainingSeconds = 6 * 3600, targetTemperature = 60, fanStep = 0,
            minTemperature = 45, maxTemperature = 80) }
        val start = sent.size
        val result = graph.actions.selectRemoteMode("Heat", graph.actions.capture(NightActions.Command.OFF), Mode.HEAT)
        assertNotEquals(OutcomeKind.CONFIRMED, result.kind)
        assertTrue(sent.drop(start).none { it.contentEquals(Codec.setTemperature(72)) || it.contentEquals(Codec.setFan(19)) })
    }

}
