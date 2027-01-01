package io.github.willzy12h.nocturne.night

import io.github.willzy12h.nocturne.core.protocol.CommandSafety
import io.github.willzy12h.nocturne.diagnostics.RadioEvent
import io.github.willzy12h.nocturne.diagnostics.RadioTask
import io.github.willzy12h.nocturne.diagnostics.RadioSource

import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.ble.BluetoothAdmission
import io.github.willzy12h.nocturne.ble.BluetoothCommandException
import io.github.willzy12h.nocturne.core.link.*
import io.github.willzy12h.nocturne.core.night.*
import io.github.willzy12h.nocturne.core.plan.*
import io.github.willzy12h.nocturne.core.store.BugTrace
import io.github.willzy12h.nocturne.core.protocol.*
import io.github.willzy12h.nocturne.core.store.*
import io.github.willzy12h.nocturne.data.SlotBackupsUnreadable
import io.github.willzy12h.nocturne.notify.Notifications
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime
import java.time.Duration
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** The only owner of complete BedJet transactions, target changes and local night transitions.
 * Callers own the coroutine lifecycle: foreground UI, bounded service, or cancellable JobService. */
class NightActions(private val graph: Graph) {
    private class RetimeTakeover : Exception("The BedJet programme changed during retime upload.")
    internal val repo get() = graph.repository
    private val context get() = graph.context
    private val lock = Mutex()
    // Reconnect taps live only in this process. Ordering them with stop intentions also protects
    // a tap already taken out of the reconnect queue and waiting for the service or command mutex.
    private val lastStopOrder = AtomicLong()
    private val fanChanges = FanChanges(graph)
    internal val fanTarget get() = fanChanges.target
    internal fun interruptFanChanges() = fanChanges.interrupt()
    internal fun keepFan(progress: FanChanges.Target) = fanChanges.keep(progress)
    internal fun recordStopIntent(order: Long = StatusReceiptOrder.next()): Long =
        lastStopOrder.accumulateAndGet(order, ::maxOf)

    internal fun reconnectSuperseded(tapOrder: Long?) = tapOrder != null && tapOrder < lastStopOrder.get()

    /** Link reports and request boundaries share one process order; queued reports keep their original receipt. */
    class StatusReceipt internal constructor(val epoch: String, val sequence: Long, val progressSequence: Long? = null)
    private val statusEpoch = StatusReceiptOrder.processId
    private val observationStartedSequence = StatusReceiptOrder.next()
    internal fun statusReceipt() = StatusReceipt(statusEpoch, StatusReceiptOrder.next())
    private fun receiptOf(report: SourcedStatus) = StatusReceipt(statusEpoch, report.receiptOrder, report.progressReceiptOrder)
    private fun receiptOf(status: DeviceStatus, target: String?): StatusReceipt? =
        graph.link.latestSourcedStatus()?.takeIf { it.status === status && it.isFrom(target) }?.let(::receiptOf)
    /** A programme containing a timed pause can look like standby while later steps are still queued. */
    private fun ActiveNight?.containsTimedPause() = this != null &&
        (applied.steps.any { it.mode == Mode.WAIT } || applied.programSteps.any { it.mode == Mode.WAIT })

    private fun standbyEvidence(status: DeviceStatus, needsProgress: Boolean, currentProgress: Boolean): Boolean =
        status.mode == Mode.STANDBY && (!needsProgress || (currentProgress && status.extra?.programStep == 0))

    private data class StatusObservation(val status: DeviceStatus, val target: String?, val receivedAt: ZonedDateTime,
        val source: String?, val receipt: StatusReceipt?)
    private data class ProgrammeBoundary(val identity: NightIdentity, val target: String, val receipt: Long? = null)
    private data class ProgrammeReports(val boundary: ProgrammeBoundary, var latest: StatusObservation? = null)
    private data class ProgrammeObservation(val boundary: ProgrammeBoundary, val report: StatusObservation)
    /** Queueing a report and the command's final unlock share this short, non-suspending handoff. */
    private val statusOwnership = Any()
    private var confirmedProgrammeBoundary: ProgrammeBoundary? = null
    private var reconciledProgrammeReceipt = Long.MIN_VALUE
    private var ownedProgrammeReports: ProgrammeReports? = null
    /** A failed local save cannot turn already-observed uncertainty back into visible confirmation. */
    private val unreconciledProgramme = MutableStateFlow<ProgrammeObservation?>(null)
    /** Monotonic milliseconds for admission and manual-run elapsed time; tests move it by hand. */
    internal var elapsedMs: () -> Long = { System.nanoTime() / 1_000_000 }
    private val _busy = MutableStateFlow(BusyState())
    val busy: StateFlow<BusyState> = _busy.asStateFlow()
    private val _outcomes = MutableSharedFlow<CommandOutcome>(extraBufferCapacity = 16)
    val outcomes: SharedFlow<CommandOutcome> = _outcomes.asSharedFlow()
    internal data class PhoneOffConfirmation(val identity: NightIdentity, val deviceId: String, val generation: Long)
    private val _phoneOffConfirmed = MutableSharedFlow<PhoneOffConfirmation>(extraBufferCapacity = 1)
    internal val phoneOffConfirmed = _phoneOffConfirmed.asSharedFlow()
    // UI feedback belongs to this process and to the exact receipt boundary written in the end journal.
    private var phoneOffReceipt: StatusReceipt? = null
    /** A slot write colours the status only while it is in question and concerns the tracked night, or, with no night,
     * only when a night could depend on it; an unknown pin of another slot is reported by its own outcome (IR-06). */
    val status: StateFlow<NightStatus> = combine(repo.activeNight, repo.runtime, repo.settings, unreconciledProgramme) { n, r, s, observed ->
        val slot = r.unresolvedSlotWrite?.takeIf { if (n == null) it.affectsNights(s.workingSlot) else it.displaced == n.identity }
        val unresolved = observed?.concerns(n, s.deviceId()) == true && n?.confidence != Confidence.PENDING
        NightStatus(if (unresolved) Confidence.UNKNOWN
            else if (wakeChangePending(n, r, s) && n?.confidence == Confidence.CONFIRMED) Confidence.PENDING
            else slot?.confidence ?: n?.confidence, if (unresolved) text(R.string.runtime_takeover) else r.reason) }
        .stateIn(graph.scope, SharingStarted.Eagerly, NightStatus(repo.activeNight.value?.confidence, repo.runtime.value.reason))

    enum class Command { START_NIGHT, END_NIGHT, OFF, TURBO, BOOST, COOL, WARM, RETIME, RETRY_RETIME, REAPPLY, SNOOZE_WARM, SNOOZE_COOL, EXTEND_WARM, EXTEND_COOL, RESUME, STOP_TRACKING, KEEP_TRACKING, CHECK_BEDJET, TEMPORARY }
    fun capture(command: Command, profileId: String? = null, requireIdentity: Boolean = false) =
        CommandRequest(command, profileId, repo.settings.value.deviceId(), repo.activeNight.value?.identity, requireIdentity,
            origin = defaultCommandOrigin(command), reviewedResumeOffer =
                if (command == Command.RESUME) validResumeOffer(repo.runtime.value)?.let(::resumeOfferHash) else null)

    internal data class NapStart(val request: CommandRequest, val preset: NapPreset, val slot: Int,
        val profile: Profile?, val wake: ZonedDateTime?, val alarm: AlarmSource.NextAlarm?, val durationOverride: Int?,
        val coolMinutes: Int = 0, val sourcePreset: NapPreset = preset) {
        // The BedJet accepts whole minutes; never select a minute later than the reported alarm.
        val programmeWake get() = if (alarm != null) alarm.napWakeMinute() else wake
        val programmePreset: NapPreset
            get() = preset.copy(durationMinutes = durationOverride ?: preset.durationMinutes, afterWake = emptyList())
    }

    internal fun captureNap(selectedProfile: Profile?, wake: ZonedDateTime? = null, alarm: AlarmSource.NextAlarm? = null,
        durationOverride: Int? = null, coolMinutes: Int? = null, programme: NapPreset? = null): NapStart {
        require(durationOverride == null || (wake == null && alarm == null))
        val settings = repo.settings.value
        val selected = programme ?: settings.napPreset
        return NapStart(capture(Command.START_NIGHT, requireIdentity = true), selected, settings.workingSlot,
            selectedProfile.takeIf { selected.useProfileOpening }, wake, alarm, durationOverride,
            coolMinutes ?: selected.cooling?.minutes ?: 0, settings.napPreset)
    }

    internal fun napStillCurrent(nap: NapStart, at: ZonedDateTime = graph.now()): Boolean {
        val settings = repo.settings.value
        if (settings.napPreset != nap.sourcePreset || settings.workingSlot != nap.slot || settings.deviceId() != nap.request.deviceId ||
            !NapProgramme.canStart(nap.preset)) return false
        if (nap.preset.useProfileOpening && (nap.profile == null || repo.tonightsProfile(at) != nap.profile)) return false
        return nap.alarm?.let { chosen ->
            val current = AlarmSource.describe(context, settings)
            chosen.time == nap.wake && chosen.time.isAfter(graph.now()) && current != null &&
                current.time.isEqual(chosen.time) && current.creator == chosen.creator && current.creatorUid == chosen.creatorUid
        } ?: true
    }

    internal suspend fun startNap(nap: NapStart, scheduled: ScheduledNap? = null): CommandOutcome {
        var applying = false
        return owned(text(R.string.nap_title), nap.request.deviceId, MIN_BUDGET_MS, origin = if (scheduled == null) CommandOrigin.APP else CommandOrigin.ALARM,
            declineIfBusy = scheduled != null, quietMiss = { scheduled != null && !applying }) {
            val request = nap.request
            val target = request.deviceId ?: return@owned refused(R.string.runtime_choose_target)
            if (request.expected != repo.activeNight.value?.identity || !napStillCurrent(nap)) return@owned stale()
            if (ReplacementPolicy.decide(Command.START_NIGHT, repo.activeNight.value).needsConfirmation && !request.replacementConfirmed)
                return@owned CommandOutcome(OutcomeKind.CONFIRMATION_REQUIRED, text(R.string.runtime_replace_confirmation))
            if (scheduled != null && (request.expected != null || !scheduled.due(graph.now()) ||
                scheduled.generation != repo.runtime.value.generation || graph.sessions.released.value ||
                !scheduled.reviewedStarts(graph))) return@owned stale()
            slotBackupsRefusal(nap.slot)?.let { return@owned it }
            connected {
                if (!napStillCurrent(nap)) return@connected stale()
                var idleReceipt: Long? = null
                fun idle(report: SourcedStatus?): Boolean {
                    if (report == null || !report.isFrom(target) || report.status.mode != Mode.STANDBY) return false
                    return (report.status.extra?.programStep == 0 && report.progressReceiptOrder == report.receiptOrder) ||
                        (report.status.extra == null && report.receiptOrder == idleReceipt)
                }
                if (scheduled != null && (!scheduled.due(graph.now()) || !idle(freshReport()))) return@connected stale()
                val prepared = graph.runner().prepareNap(text(R.string.nap_title), nap.programmePreset, nap.programmeWake, nap.alarm != null,
                    nap.profile, nap.slot, target, request.expected, repo.activeNight.value, nap.coolMinutes)
                if (prepared is Preparation.Ready) {
                    if (scheduled != null && !scheduled.due(graph.now())) return@connected stale()
                    applying = true
                    advanceGeneration()
                }
                apply(prepared, R.string.nap_started, validate = {
                    if (!napStillCurrent(nap) || (scheduled != null && (ScheduledNap.pending(graph) != scheduled || !scheduled.due(graph.now()) ||
                        !scheduled.reviewedStarts(graph) || !idle(graph.link.latestSourcedStatus())))) throw PlanException(text(R.string.runtime_stale))
                }, afterWrite = {
                    if (scheduled != null) {
                        // prepareForStart removes progress but preserves this exact receipt on both GATT and demo.
                        val verified = freshReport()
                        if (!idle(verified)) throw PlanException(text(R.string.runtime_stale))
                        idleReceipt = verified.receiptOrder
                    }
                })
            }
        }
    }

    internal data class QuickStart(val request: CommandRequest, val preset: QuickPreset, val slot: Int,
        val generation: Long, val report: SourcedStatus?, val ownerLabel: String) {
        val seen get() = report?.status
        val requiresReview get() = request.expected != null || seen?.isRunning == true || (seen?.extra?.programStep ?: 0) > 0

        fun sameRun(latest: SourcedStatus?, preparedReceipt: Long? = null): Boolean {
            val original = report ?: return false
            if (latest == null || !latest.isFrom(request.deviceId)) return false
            val before = original.status
            val after = latest.status
            val progress = after.extra?.programStep
            val originalProgress = before.extra?.programStep ?: return false
            if ((progress == null && latest.receiptOrder != preparedReceipt) ||
                (progress != null && progress != originalProgress) || before.mode != after.mode) return false
            if (before.mode.usesFan && (before.fanStep != after.fanStep || before.targetTemperature != after.targetTemperature)) return false
            if (!requiresReview) return true
            val elapsed = ((latest.measuredAtElapsedMs ?: 0L) - (original.measuredAtElapsedMs ?: 0L)).coerceAtLeast(0L) / 1000L
            return kotlin.math.abs((before.remainingSeconds - elapsed).coerceAtLeast(0L) - after.remainingSeconds) <= 5L
        }
    }

    internal fun captureQuickPreset(preset: QuickPreset, seen: DeviceStatus?): QuickStart {
        val request = capture(Command.START_NIGHT, requireIdentity = true)
        val owner = repo.activeNight.value
        val label = when {
            owner?.isQuickPreset == true -> owner.profile?.name ?: text(R.string.quick_sequence_current_run)
            owner?.isNap == true -> text(R.string.quick_sequence_current_nap)
            owner != null && !owner.trackingManual -> text(R.string.quick_sequence_current_night)
            else -> text(R.string.quick_sequence_current_run)
        }
        val report = graph.link.latestSourcedStatus()?.takeIf { it.isFrom(request.deviceId) && it.status == seen }
        return QuickStart(request, preset, repo.settings.value.workingSlot, repo.runtime.value.generation, report, label)
    }

    internal fun quickStillCurrent(start: QuickStart): Boolean = repo.settings.value.let {
        it.workingSlot == start.slot && it.deviceId() == start.request.deviceId && start.preset in it.customPresets
    }

    internal suspend fun startQuickPreset(start: QuickStart): CommandOutcome =
        owned(start.preset.name, start.request.deviceId, MIN_BUDGET_MS, origin = CommandOrigin.APP) {
            val target = start.request.deviceId ?: return@owned refused(R.string.runtime_choose_target)
            val request = start.request
            if (request.expected != repo.activeNight.value?.identity || !quickStillCurrent(start) ||
                repo.runtime.value.generation != start.generation) return@owned stale()
            if (start.requiresReview && !request.replacementConfirmed)
                return@owned CommandOutcome(OutcomeKind.CONFIRMATION_REQUIRED, text(R.string.runtime_replace_confirmation))
            slotBackupsRefusal(start.slot)?.let { return@owned it }
            connected {
                if (!start.sameRun(freshReport(ReportProgress.FRESH_PROGRESS))) return@connected stale()
                var preparedReceipt: Long? = null
                val prepared = graph.runner().prepareQuickPreset(start.preset, start.slot, target, request.expected, repo.activeNight.value)
                if (prepared is Preparation.Ready) advanceGeneration()
                apply(prepared, R.string.quick_sequence_started, validate = {
                    if (!quickStillCurrent(start) || !start.sameRun(graph.link.latestSourcedStatus(), preparedReceipt))
                        throw PlanException(text(R.string.runtime_stale))
                }, afterWrite = {
                    val verified = freshReport(ReportProgress.FRESH_PROGRESS)
                    if (!start.sameRun(verified)) throw PlanException(text(R.string.runtime_stale))
                    // prepareForStart deliberately clears only progress before the guarded START write.
                    preparedReceipt = verified.receiptOrder
                })
            }
        }

    fun shortTestPreview(): ShortTestPreview? = repo.settings.value.deviceId()?.let {
        ShortTestPreview(it, repo.settings.value.workingSlot, graph.now())
    }
    suspend fun startShortTest(preview: ShortTestPreview): CommandOutcome =
        owned(text(R.string.short_test_start), preview.deviceId, MIN_BUDGET_MS, origin = CommandOrigin.APP) {
            if (repo.activeNight.value != null) return@owned refused(R.string.short_test_active)
            if (repo.settings.value.workingSlot != preview.slot || preview.previewedAt.isAfter(graph.now()) ||
                !graph.now().isBefore(preview.previewedAt.plusMinutes(5))) return@owned stale(R.string.short_test_preview_changed)
            slotWriteRefusal(Command.START_NIGHT)?.let { return@owned it }
            connected {
                advanceGeneration()
                apply(graph.runner().prepareShortTest(text(R.string.short_test_name), preview.slot,
                    preview.deviceId, repo.activeNight.value), R.string.short_test_started)
            }
        }

    fun captureTemporary(preset: ActionPreset): CommandRequest =
        capture(Command.TEMPORARY, requireIdentity = true).copy(actionPreset = preset)

    /** Pure preview of the captured target, identity and preset. Execution prepares again under ownership. */
    fun previewTemporary(request: CommandRequest): TemporaryActionPreview = when (val preparation = prepareTemporary(request)) {
        is Preparation.Ready -> TemporaryActionPreview(preparation.change.plan, null)
        is Preparation.Refused -> TemporaryActionPreview(null, preparation.refusalText(context))
        is Preparation.Stale -> TemporaryActionPreview(null, text(R.string.runtime_stale))
    }

    private fun prepareTemporary(request: CommandRequest): Preparation {
        val preset = request.actionPreset
        if (request.command != Command.TEMPORARY || preset == null || !validCapturedPreset(request.command, preset))
            return Preparation.Refused(text(R.string.runtime_temporary_invalid))
        val night = repo.activeNight.value ?: return Preparation.Refused(text(R.string.runtime_no_night))
        if (request.expected != night.identity || request.deviceId != repo.settings.value.deviceId() || request.deviceId != night.deviceId)
            return Preparation.Stale(request.expected, night.identity)
        if (repo.runtime.value.unresolvedSlotWrite?.let { it.deviceId == night.deviceId && it.displaced == night.identity } == true)
            return Preparation.Refused(text(R.string.runtime_temporary_not_confirmed))
        return graph.runner().prepareTemporary(night, night.identity, preset)
    }

    /** Unconfirmed emergency Off resolves the captured target; a reviewed approval retains its captured night. */
    suspend fun perform(command: Command, profileId: String? = null, replacementConfirmed: Boolean = false): String =
        execute(capture(command, profileId, requireIdentity = replacementConfirmed).copy(replacementConfirmed = replacementConfirmed)).message
    /** Every command that may reach the BedJet is admitted only with [MIN_BUDGET_MS] left; Stop tracking is local (IR-11). */
    suspend fun execute(request: CommandRequest, reconnectTapOrder: Long? = null): CommandOutcome = owned(label(request.command), request.deviceId,
        minimumRemainingMs = if (request.command != Command.STOP_TRACKING) MIN_BUDGET_MS else 0,
        retimeWork = request.command == Command.RETIME || request.command == Command.RETRY_RETIME,
        command = request.command, origin = request.effectiveOrigin(), interruptsFan = request.command == Command.OFF || request.command == Command.END_NIGHT) {
        // A visible Off approval belongs to its reviewed night; unconfirmed emergency Off remains target-based.
        if ((request.command != Command.OFF || request.replacementConfirmed) &&
            (request.requireIdentity || request.command == Command.TEMPORARY) &&
            request.expected != repo.activeNight.value?.identity) return@owned stale()
        if (request.command == Command.RESUME) {
            val offer = validResumeOffer(repo.runtime.value) ?: return@owned refused(R.string.runtime_resume_expired)
            if (!request.matchesResumeOffer(offer)) return@owned stale()
        }
        if (request.command.usesCapturedPreset() && request.actionPreset?.let { !validCapturedPreset(request.command, it) } == true)
            return@owned refused(R.string.runtime_temporary_invalid)
        if (reconnectSuperseded(reconnectTapOrder)) return@owned cancelledByStop()
        if (request.command == Command.OFF || request.command == Command.END_NIGHT) recordStopIntent()
        val manualPreset = timedPreset(request.command)
        if (manualPreset != null && request.origin == CommandOrigin.NOTIFICATION &&
            (!request.requireIdentity || request.actionPreset != manualPreset)) return@owned stale(R.string.wake_action_changed)
        manualPreset?.let { timedPresetRefusal(context, it) }?.let { reason ->
            return@owned CommandOutcome(OutcomeKind.REFUSED, reason)
        }
        if (ReplacementPolicy.decide(request.command, repo.activeNight.value).needsConfirmation && !request.replacementConfirmed)
            return@owned CommandOutcome(OutcomeKind.CONFIRMATION_REQUIRED, text(R.string.runtime_replace_confirmation))
        when (request.command) {
            Command.CHECK_BEDJET -> {
                // A new connection can already have delivered the requested head. An old cached
                // reading still forces the original fresh-session path. This never authorises a write.
                graph.link.latestSourcedStatus()
                val boundary = StatusReceiptOrder.next()
                connected {
                    val report = graph.link.latestSourcedStatus()?.takeIf {
                        graph.link.state.value == LinkState.READY && ReportProgress.HEAD.accepts(it, request.deviceId, boundary)
                    } ?: freshReport(ReportProgress.HEAD)
                    val detail = text(R.string.runtime_bedjet_checked, bedJetTargetName(context, request.deviceId),
                        text(io.github.willzy12h.nocturne.ui.Format.modeNameRes(report.status.mode)), report.status.fanPercent)
                    val notify = request.origin == CommandOrigin.NOTIFICATION
                    if (notify) Notifications.showInfo(context, text(R.string.runtime_command_check_bedjet), detail)
                    // A fresh status read cannot confirm an earlier programme write, or replay it.
                    CommandOutcome(OutcomeKind.LOCAL, detail, notificationHandled = notify)
                }
            }
            Command.STOP_TRACKING -> stopTrackingLocked()
            Command.KEEP_TRACKING -> keepTrackingLocked()
            Command.TEMPORARY -> temporaryLocked(request)
            Command.RETRY_RETIME -> consumeAlarmObservation() ?: retryRetimeLocked()
            Command.RETIME -> {
                val result = consumeAlarmObservation() ?: kotlin.run {
                    val previous = repo.runtime.value.retime?.id
                    val queued = queueRetimeLocked()
                    // A quiet no-op must not execute an older pending request merely because its outcome is LOCAL.
                    if (queued.kind == OutcomeKind.LOCAL && repo.runtime.value.retime?.id?.let { it != previous } == true)
                        retryRetimeLocked() else queued
                }
                if (request.origin == CommandOrigin.APP) {
                    val detail = AlarmExplanation.resolve(repo.settings.value, repo.tonightsProfile(), graph.now(),
                        AlarmSource.describe(context, repo.settings.value), repo.activeNight.value, repo.runtime.value, status.value)
                        .recheckDescription(context)
                    result.copy(message = if (result.succeeded) detail else text(R.string.alarm_recheck_outcome, detail, result.message))
                } else result
            }
            else -> slotWriteRefusal(request.command) ?: connected {
                if (reconnectSuperseded(reconnectTapOrder)) cancelledByStop() else run(request, manualPreset)
            }
        }
    }

    private suspend fun CommandRequest.effectiveOrigin(): CommandOrigin =
        currentCoroutineContext()[CommandOriginContext]?.origin?.takeUnless { it == CommandOrigin.APP } ?: origin

    /** No FGS, detached launch or retry. Job cancellation propagates after durable uncertainty is saved. */
    suspend fun performJobOwned(request: CommandRequest, automaticWake: io.github.willzy12h.nocturne.core.plan.WakeChoice? = null,
        scheduledStart: ZonedDateTime? = null,
        stillEligible: () -> Boolean = { true }, onPrepared: (PreparedChange) -> Unit = {},
        eligible: suspend (DeviceStatus) -> Boolean): CommandOutcome =
        owned(label(request.command), request.deviceId, minimumRemainingMs = MIN_BUDGET_MS, origin = CommandOrigin.CHARGER, command = request.command) {
            if (request.requireIdentity && request.expected != repo.activeNight.value?.identity) return@owned stale()
            val manualPreset = timedPreset(request.command)
            manualPreset?.let { timedPresetRefusal(context, it) }?.let { reason ->
                return@owned CommandOutcome(OutcomeKind.REFUSED, reason)
            }
            slotWriteRefusal(request.command)?.let { return@owned it }
            connected {
                val fresh = freshStatus()
                if (repo.activeNight.value != null || !eligible(fresh) || !stillEligible()) return@connected refused(R.string.runtime_ineligible)
                run(request, manualPreset, automaticWake, stillEligible, onPrepared, scheduledStart)
            }
        }

    /** A read-only compatibility route. Production writes use named owned methods below. */
    internal suspend fun <T> exclusive(work: suspend () -> T): T {
        val admission = repo.operationAdmission.tryCommand() ?: error(text(R.string.import_command_blocked))
        try { return lock.withLock {
            try { withTimeout(OPERATION_MS) { graph.sessions.withConnection { work() } } }
            finally { drainLocalSafely() }
        } } finally { admission.close() }
    }

    /**
     * A read-only status read for the widgets, so they can show the BedJet without the app open. It steps aside
     * rather than wait: in demo, with no BedJet chosen, while a screen or command already holds the connection,
     * while the BedJet is released for another phone, during an import and while the owner is busy. It writes
     * nothing and reports no outcome; the report reaches the widgets the way every report does.
     */
    suspend fun readForWidget(source: WidgetReadSource = WidgetReadSource.SCHEDULED): WidgetRead {
        val trace = graph.bluetoothTrace
        if (!trace.recording) return widgetRead(source)
        val task = trace.task(when (source) {
            WidgetReadSource.TAP -> RadioSource.WIDGET_TAP
            WidgetReadSource.NEARBY -> RadioSource.NEARBY
            WidgetReadSource.SCHEDULED -> RadioSource.SCHEDULED
        })
        return trace.measure(task, RadioEvent.READ_START, { result ->
            when (result) {
                WidgetRead.READ -> RadioEvent.READ_OK
                WidgetRead.NOT_REACHED -> RadioEvent.MISSED
                WidgetRead.STEPPED_ASIDE -> RadioEvent.STEPPED_ASIDE
            }
        }) { widgetRead(source) }
    }

    private suspend fun widgetRead(source: WidgetReadSource): WidgetRead = try {
        withTimeoutOrNull(WIDGET_READ_MS) {
            if (source == WidgetReadSource.TAP) {
                graph.sessions.stepAside()?.join()
                tryWidgetRead(source)
            } else graph.sessions.asPassiveOwner { tryWidgetRead(source) }
        } ?: WidgetRead.NOT_REACHED
    } catch (_: LinkSessions.SteppedAside) {
        currentCoroutineContext().ensureActive()
        WidgetRead.STEPPED_ASIDE
    }

    private suspend fun tryWidgetRead(source: WidgetReadSource): WidgetRead {
        val settings = repo.settings.value
        if (settings.demoMode || settings.deviceId() == null || graph.sessions.hasStatusDemand || graph.sessions.released.value)
            return WidgetRead.STEPPED_ASIDE
        val admission = repo.operationAdmission.tryCommand() ?: return WidgetRead.STEPPED_ASIDE
        try {
            val owner = Any()
            if (!lock.tryLock(owner)) return WidgetRead.STEPPED_ASIDE
            try {
                // Stamp cached default-link data first. A new report can arrive while connect is completing.
                graph.link.latestSourcedStatus()
                val boundary = StatusReceiptOrder.next()
                return connected(widgetRead = source) {
                    freshReport(ReportProgress.HEAD, reconnect = false, boundary = boundary)
                    WidgetRead.READ
                }
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { return WidgetRead.NOT_REACHED
            } finally { try { drainLocalSafely() } finally { lock.unlock(owner) } }
        } finally { admission.close() }
    }

    /** What [pauseForPairing] did. */
    enum class PairingPause { PAUSED, ALREADY_FREE, BUSY }

    /**
     * Lets go of the BedJet so Android's companion-device search can see it: a connected BedJet stops advertising,
     * so the search would never find it. Nothing is sent. The release ends by itself after [forMs] should
     * [endPairingPause] never come. A running command is never interrupted ([PairingPause.BUSY]), and a BedJet already
     * released for another phone is left as it is ([PairingPause.ALREADY_FREE]).
     */
    suspend fun pauseForPairing(forMs: Long): PairingPause {
        if (repo.settings.value.demoMode || graph.sessions.released.value) return PairingPause.ALREADY_FREE
        val admission = repo.operationAdmission.tryCommand() ?: return PairingPause.BUSY
        try {
            val owner = Any()
            if (!lock.tryLock(owner)) return PairingPause.BUSY
            try { graph.sessions.suspendAutoConnect(graph.clock.millis() + forMs).join() } finally { lock.unlock(owner) }
            return PairingPause.PAUSED
        } finally { admission.close() }
    }

    /** Ends a [pauseForPairing] release: Nocturne reconnects if a screen is holding the BedJet. */
    fun endPairingPause() = graph.sessions.resumeAutoConnect()

    private suspend fun owned(label: String, target: String?, minimumRemainingMs: Long = 0, retimeWork: Boolean = false,
        origin: CommandOrigin? = null, declineIfBusy: Boolean = false, quietMiss: () -> Boolean = { false }, interruptsFan: Boolean = false,
        command: Command? = null, work: suspend () -> CommandOutcome): CommandOutcome {
        val source = origin ?: currentCoroutineContext()[CommandOriginContext]?.origin ?: CommandOrigin.APP
        suspend fun runOwner() = runOwnedCommand(label, target, minimumRemainingMs, retimeWork, source,
            declineIfBusy, quietMiss, interruptsFan, work)
        val trace = graph.bluetoothTrace
        if (!trace.recording || (minimumRemainingMs == 0L && command == null)) return runOwner()
        // The display label can contain user text. Only the command enum crosses this boundary.
        return trace.measure(trace.task(RadioSource.COMMAND, source, command),
            RadioEvent.COMMAND, { RadioEvent.RESULT }) { runOwner() }
    }

    private suspend fun runOwnedCommand(label: String, target: String?, minimumRemainingMs: Long,
        retimeWork: Boolean, source: CommandOrigin, declineIfBusy: Boolean, quietMiss: () -> Boolean,
        interruptsFan: Boolean, work: suspend () -> CommandOutcome): CommandOutcome {
        fun tagged(outcome: CommandOutcome): CommandOutcome {
            val tagged = if (outcome.origin == CommandOrigin.UNSPECIFIED) outcome.copy(origin = source) else outcome
            return if (quietMiss() && !tagged.succeeded) tagged.copy(announceInApp = false) else tagged
        }
        val admission = repo.operationAdmission.tryCommand()
            ?: return tagged(refused(R.string.import_command_blocked)).also { _outcomes.emit(it) }
        if (minimumRemainingMs > 0 && target != null && target == repo.settings.value.deviceId()) graph.sessions.stepAside()
        if (interruptsFan && target != null && target == repo.settings.value.deviceId()) interruptFanChanges()
        val fanPermit = fanChanges.capture()
        _busy.update { it.copy(queuedCount = it.queuedCount + 1) }
        var acquired = false
        val owner = Any()
        val startedAt = elapsedMs()
        var radio: BluetoothAdmission? = null
        try {
            if (minimumRemainingMs > 0 && !repo.settings.value.demoMode) {
                radio = currentCoroutineContext()[BluetoothAdmission] ?: BluetoothAdmission(context)
                // Alarm observations can settle entirely from saved metadata. Keep the interruption guard
                // through their queue, then check it only if resolution actually needs the BedJet.
                if (!retimeWork) radio.check()
            }
            return withTimeout(OPERATION_MS) {
                if (declineIfBusy) {
                    if (!lock.tryLock(owner)) return@withTimeout tagged(refused(R.string.runtime_busy)).also { _outcomes.emit(it) }
                } else lock.lock(owner)
                acquired = true
                _busy.update { it.copy(runningLabel = label, queuedCount = it.queuedCount - 1) }
                val submitted = currentCoroutineContext()[SubmissionTarget]
                val remainingMs = OPERATION_MS - (elapsedMs() - startedAt)
                val result = tagged(if (minimumRemainingMs > 0 && remainingMs < minimumRemainingMs) waitedTooLong(retimeWork)
                else if (target != repo.settings.value.deviceId() ||
                    (submitted != null && submitted.deviceId != repo.settings.value.deviceId())) stale(R.string.runtime_target_changed) else {
                    if (!retimeWork) radio?.admit()
                    currentCoroutineContext()[CommandFeedback]?.admitted(source)
                    withContext((radio ?: kotlin.coroutines.EmptyCoroutineContext) + fanPermit) { work() }
                })
                val settled = reconcileProgrammeOutcome(result)
                _outcomes.emit(settled)
                settled
            }
        } catch (e: CancellationException) { throw e
        } catch (_: FanChanges.Stopped) {
            return tagged(CommandOutcome(OutcomeKind.CANCELLED, text(R.string.fan_stopped), announceInApp = false)).also { _outcomes.emit(it) }
        } catch (e: SlotBackupsUnreadable) {
            // Thrown before any slot write; the night's confidence is left as it was (IR-03).
            return tagged(refused(R.string.runtime_slot_backups_unreadable)).also { _outcomes.emit(it) }
        } catch (e: Exception) {
            if (quietMiss()) return tagged(stale())
            val reason = e.planMessage(context)
            recordError("$label: ${reason.orEmpty()}")
            val bluetoothOff = e is BluetoothCommandException
            if (e is BluetoothCommandException) Notifications.showBluetoothFailure(context, source, e)
            // A slot write reports its own outcome; an old one in question says nothing about this failure (IR-06).
            return tagged(CommandOutcome(if (!bluetoothOff && repo.activeNight.value?.confidence == Confidence.UNKNOWN) OutcomeKind.UNKNOWN else OutcomeKind.FAILED,
                reason ?: text(R.string.runtime_failed), notificationHandled = bluetoothOff)).also { _outcomes.emit(it) }
        } finally {
            try {
            radio?.close()
            // Ownership is tested even if timeout raced with resumption after lock.lock().
            _busy.update { if (acquired) it.copy(runningLabel = null) else it.copy(queuedCount = (it.queuedCount - 1).coerceAtLeast(0)) }
            if (lock.holdsLock(owner)) {
                // Confirmed-command repair and local delivery share one cleanup grace after the owner budget.
                fun cleanupMs() = minOf(8_000L, OPERATION_MS + 8_000L - (elapsedMs() - startedAt))
                try { drainLocalSafely(cleanupMs()) } finally { releaseProgrammeReports(owner, cleanupMs()) }
            }
            } finally { admission.close() }
        }
    }
    /** Only a refused re-time attempt may have consumed its alarm. Other queued taps leave that retry's time alone. */
    private fun waitedTooLong(retimeWork: Boolean): CommandOutcome {
        if (retimeWork) {
            repo.runtime.value.retime?.let { NightAlarms.scheduleRetry(context, it, graph.now()) }
            if (repo.runtime.value.alarmInbox != null) NightAlarms.scheduleObservation(context, graph.now())
        }
        return refused(R.string.runtime_waited_too_long)
    }
    /** IR-03: while the saved originals are unreadable, a slot with none is not written, and nothing is published or
     * sent first. Repository.recordOriginalSlot stays the final barrier. */
    private fun slotBackupsRefusal(slot: Int?): CommandOutcome? {
        val target = repo.settings.value.deviceId() ?: return null
        return if (slot != null && repo.originalsUnreadableFor(target, slot)) refused(R.string.runtime_slot_backups_unreadable) else null
    }
    /** [slotBackupsRefusal] for the commands that write a slot, checked before connecting. */
    private fun slotWriteRefusal(command: Command): CommandOutcome? = slotBackupsRefusal(when (command) {
        Command.START_NIGHT, Command.BOOST -> repo.settings.value.workingSlot
        Command.REAPPLY, Command.TEMPORARY -> repo.activeNight.value?.slot
        Command.RESUME -> repo.runtime.value.resumeOffer?.night?.slot
        else -> null
    })
    private suspend fun <T> connected(widgetRead: WidgetReadSource? = null, work: suspend () -> T): T {
        check(repo.settings.value.deviceId() != null) { text(R.string.runtime_choose_target) }
        val radio = currentCoroutineContext()[BluetoothAdmission]
        if (radio != null) radio.admit()
        else io.github.willzy12h.nocturne.ble.BluetoothAvailability.requireEnabled(context)
        val tap = currentCoroutineContext()[ConnectingCommand]
        suspend fun admitted(): T {
            tap?.admit(graph)
            return work()
        }
        return when (widgetRead) {
            null -> graph.sessions.withConnection { admitted() }
            WidgetReadSource.TAP -> graph.sessions.withConnection(releaseAfterMs = 0) { admitted() }
            else -> graph.sessions.withPassiveRead { admitted() }
        }
    }
    /** A newly displaced programme gets a new choice. Manual-only adjustments, including after tracking ended,
     * preserve its valid choice and expiry; programme replacement/reapply/resume and target changes supersede it. */
    private suspend fun advanceGeneration(preserveOffer: Boolean = false) {
        repo.updateRuntime { it.copy(generation = it.generation + 1, reason = null,
            resumeOffer = validResumeOffer(it)?.takeIf { preserveOffer }
                ?.copy(commandVersion = it.generation + 1)) }
    }
    private fun validResumeOffer(runtime: RuntimeState): ResumeOffer? = runtime.resumeOffer?.takeIf {
        !it.night.hasClockTimedNap && it.commandVersion == runtime.generation && it.night.deviceId == repo.settings.value.deviceId() &&
            graph.now().isBefore(ZonedDateTime.parse(it.expiresAt)) && graph.now().isBefore(ZonedDateTime.parse(it.night.wakeAt))
    }
    /** [night] leaves its programme for a manual run: offer to resume the programme, as Stop tracking would. A night
     * already manual keeps the offer it has, since its own steps are not a programme to resume. */
    private suspend fun offerProgrammeResume(night: ActiveNight) {
        if (night.trackingManual || night.hasClockTimedNap) return
        val offer = io.github.willzy12h.nocturne.core.night.stopTracking(night, text(R.string.runtime_manual_tracking), graph.now(),
            repo.runtime.value.generation).resumeOffer
        // The newest programme actually displaced wins; its own 15-minute window starts at this adjustment.
        repo.updateRuntime { it.copy(resumeOffer = offer) }
    }
    /** One stored programme owns the return. There is no later phone timer or detached resume command. */
    private suspend fun temporaryLocked(request: CommandRequest): CommandOutcome {
        val preview = prepareTemporary(request)
        if (preview !is Preparation.Ready) return apply(preview, R.string.runtime_temporary_confirmed)
        slotWriteRefusal(Command.TEMPORARY)?.let { return it }
        return connected {
            val night = repo.activeNight.value ?: return@connected refused(R.string.runtime_no_night)
            if (request.expected != night.identity) return@connected stale()
            takeoverBeforeRewrite(night)?.let { return@connected it }
            // The fresh read may have used the remaining safe interval; never apply the earlier preview.
            val preparation = prepareTemporary(request)
            if (preparation !is Preparation.Ready) return@connected apply(preparation, R.string.runtime_temporary_confirmed)
            // Journal the observation before a possible write. A crash after the new CONFIRMED
            // revision must not strand an alarm request whose identity still names the old one.
            repo.updateRuntime { it.withTemporaryAlarmHandoff(preparation.change) }
            if (repo.runtime.value.alarmInbox?.let { it.nightId == night.recordId && it.deviceId == night.deviceId } == true)
                NightAlarms.scheduleObservation(context, graph.now())
            advanceGeneration()
            apply(preparation, R.string.runtime_temporary_confirmed, afterWrite = {
                // A physical Off while uploading must not be undone by this programme start.
                if (!matchesCurrentProgramme(night, freshStatus(), graph.now())) throw RetimeTakeover()
            })
        }
    }
    suspend fun savePlannedStageFans(profile: Profile, target: String?, signature: String, values: Map<Int, Int>,
        temperatures: Map<Int, Int> = emptyMap(), changeQuiet: Int? = null): CommandOutcome =
        owned(text(R.string.stage_fan_action), target) {
            if (repo.activeNight.value != null || repo.tonightsProfile() != profile) return@owned stale()
            val settings = repo.settings.value
            val now = graph.now()
            val alarm = AlarmSource.describe(context, settings)
            val plan = NightPreview.forStartNow(profile, now, alarm?.time, settings.resolveWakeOverride(now),
                settings, alarm?.creator).planForEditing(profile, now, settings) ?: return@owned stale()
            if (TonightStageFans.signature(plan, profile, settings) != signature || (values.keys + temperatures.keys).any { it !in plan.steps.indices })
                return@owned stale()
            val previous = settings.tonightStageFans?.takeIf { it.appliesTo(plan, profile, settings) }
            val restore = previous?.restoreFans.orEmpty().toMutableMap()
            for ((i, percent) in values) {
                val entry = plan.steps[i]
                // The compiler above returns the unedited profile. A pause restores
                // the last reviewed output, including a prior fan edit for tonight.
                if (percent == 0) restore[i] = previous?.values?.get(i)?.takeIf { it > 0 }
                    ?: previous?.restoreFans?.get(i) ?: entry.beforeQuiet ?: entry.restorePercent ?: entry.fanPercent
                else restore.remove(i)
            }
            val fans = (previous?.values.orEmpty() + values).filter { (i, value) ->
                val raw = plan.steps[i]
                value != ((raw.fanSource ?: raw.step).fanStep + 1) * 5
            }
            val targets = (previous?.temperatures.orEmpty() + temperatures).filter { (i, value) ->
                val raw = plan.steps[i]
                value != (raw.fanSource ?: raw.step).temperature
            }
            val edits = TonightStageFans(signature, fans, targets,
                (changeQuiet ?: previous?.quietLimit)?.takeIf { it > 0 }, restore, plan.wake.toString(),
                settings.manualNightDate(plan.start).toString())
            try { edits.applyTo(plan, profile, settings) }
            catch (e: PlanException) { return@owned CommandOutcome(OutcomeKind.REFUSED, e.message.orEmpty()) }
            repo.updateSettings { it.copy(tonightStageFans = edits.takeUnless {
                it.values.isEmpty() && it.temperatures.isEmpty() && it.quietLimit == null
            }) }
            // A local draft is already shown on the chart. Preserve refusal, failure and device notices.
            local(R.string.stage_fan_saved).copy(origin = CommandOrigin.SETTINGS)
        }

    /** A slider gesture owns a single verified rewrite, including all future edited steps. */
    suspend fun applyStageFans(change: StageFanChange): CommandOutcome =
        owned(text(R.string.stage_fan_action), change.deviceId, MIN_BUDGET_MS, declineIfBusy = true) {
            val night = repo.activeNight.value ?: return@owned stale()
            if (night.identity != change.expected || night.deviceId != change.deviceId) return@owned stale()
            if (repo.runtime.value.retime != null || repo.runtime.value.alarmInbox != null ||
                hasUnreconciledProgramme(night)) return@owned refused(R.string.stage_fan_check)
            slotWriteRefusal(Command.TEMPORARY)?.let { return@owned it }
            connected {
                val plan = night.applied.plan() ?: return@connected refused(R.string.stage_fan_check)
                val returning = night.temporary != null
                if (returning) reconnectForReport()
                val session = graph.link.readySession
                val boundary = StatusReceiptOrder.next()
                val report = freshReport(ReportProgress.FRESH_PROGRESS, reconnect = !returning)
                if (!report.isFrom(change.deviceId) || repo.activeNight.value != night ||
                    repo.settings.value.deviceId() != change.deviceId ||
                    (returning && (session == null || session !== graph.link.readySession))) return@connected stale()
                val now = graph.now()
                val editable = change.afterReturn(night, now, report, boundary)
                    ?: return@connected refused(R.string.stage_fan_check)
                val preparation = change.prepare(editable, now, report.status)
                if (preparation is Preparation.Ready) {
                    if (returning) repo.setActiveNight(editable)
                    advanceGeneration()
                }
                var beforePrepare: SourcedStatus? = null
                apply(preparation, R.string.stage_fan_updated, validate = {
                    val latest = graph.link.latestSourcedStatus()
                    if (graph.link.state.value != LinkState.READY ||
                        !change.stillMatches(plan, latest, beforePrepare, graph.now())) throw RetimeTakeover()
                }, afterWrite = {
                    val latest = freshReport(ReportProgress.FRESH_PROGRESS)
                    if (!latest.isFrom(change.deviceId) || !change.matches(plan, latest.status, graph.now()))
                        throw RetimeTakeover()
                    beforePrepare = latest
                })
            }
        }

    /** Resolve once under the owner, before a connection can suspend or the command changes generation. */
    private fun timedPreset(command: Command): ActionPreset? = repo.settings.value.let { settings ->
        when (command) {
            Command.SNOOZE_WARM -> settings.snoozeWarm
            Command.SNOOZE_COOL -> settings.snoozeCool
            Command.EXTEND_WARM -> settings.extendWarm
            Command.EXTEND_COOL -> settings.extendCool
            else -> null
        }
    }

    private suspend fun run(request: CommandRequest, manualPreset: ActionPreset?,
        automaticWake: io.github.willzy12h.nocturne.core.plan.WakeChoice? = null, stillEligible: () -> Boolean = { true },
        onPrepared: (PreparedChange) -> Unit = {}, scheduledStart: ZonedDateTime? = null): CommandOutcome {
        if (request.deviceId != repo.settings.value.deviceId()) return stale(R.string.runtime_target_changed)
        val command = request.command
        if (manualPreset != null && request.origin == CommandOrigin.NOTIFICATION &&
            (request.expected != repo.activeNight.value?.identity || request.actionPreset != timedPreset(command)))
            return stale(R.string.wake_action_changed)
        if (command == Command.RESUME) return resumeLocked(request)
        if (command == Command.START_NIGHT) {
            val profile = if (request.profileId == null) repo.tonightsProfile() else repo.profile(request.profileId)
            if (profile == null) return refused(if (request.profileId == null) R.string.runtime_add_profile else R.string.runtime_profile_deleted)
            if (request.reviewedProfileHash != null && request.reviewedProfileHash != reviewedProfileHash(profile))
                return stale(R.string.shortcut_changed)
            val s = repo.settings.value
            if (request.reviewedWakeOverride != null &&
                (s.resolveWakeOverride(graph.now())?.wakeAt != request.reviewedWakeOverride || repo.tonightsProfile()?.id != profile.id))
                return stale(R.string.runtime_wake_night_changed)
            if (request.reviewedWakePreference != null && request.reviewedWakePreference != s.wakePreference)
                return stale(R.string.guard_alarm_changed)
            if (automaticWake?.fromAlarm == true && !AlarmPolicy(s).followsPhone)
                return stale(R.string.auto_start_skip_changed)
            val old = repo.activeNight.value
            val alarm = AlarmSource.describe(context, s)
            AlarmSource.traceCandidate(graph.bugTrace, alarm, graph.now())
            if (alarm != null && graph.bugTrace.state() == BugTrace.State.RECORDING) {
                if (!alarm.counts) graph.bugTrace.record(BugTrace.Event.SOURCE_REJECTED)
                else if (!AlarmPolicy(s).acceptsGuardedWake(alarm.time, profile, scheduledStart ?: graph.now()))
                    graph.bugTrace.record(BugTrace.Event.OUTSIDE_WAKE_WINDOW)
            }
            val reviewed = request.reviewedGuardedAlarm
            if (reviewed != null && (!AlarmPolicy(s).followsPhone || !AlarmSource.sameCandidate(reviewed, alarm)))
                return stale(R.string.guard_alarm_changed)
            val approved = request.confirmedPhoneAlarm
            if (approved != null && (automaticWake != null || request.confirmedShortcutWake != null ||
                    !AlarmSource.canConfirm(approved, alarm, profile, s, graph.now())))
                return stale(R.string.guard_alarm_changed)
            val explicit = request.confirmedShortcutWake?.let { TonightOverride(it.toString(), graph.now().toString()) }
                ?: s.resolveWakeOverride(graph.now()).takeUnless { AlarmPolicy(s).requiresWakeConfirmation(profile) && automaticWake?.fromAlarm == true }
            val override = explicit ?: automaticWake?.let {
                io.github.willzy12h.nocturne.core.plan.TonightOverride(it.time.toString(), graph.now().toString())
            }
            val prepared = graph.runner().prepareStart(profile, alarm?.time, s.workingSlot, request.deviceId!!,
                old?.identity, old, override, s, alarm?.creator, scheduledStart, confirmedPhoneWake = approved?.time)
            val attributed = if (explicit == null && automaticWake != null && prepared is Preparation.Ready)
                Preparation.Ready(prepared.change.copy(intended = prepared.change.intended.copy(
                    wakeOrigin = WakeOrigin.AUTO_START, wakeFromAlarm = automaticWake.fromAlarm,
                    autoFollowAlarm = when (s.platform.autoStart?.wakeMode) {
                        ScheduledWake.ALARM -> true
                        ScheduledWake.TIME, ScheduledWake.USUAL -> false
                        else -> null
                    }))) else prepared
            if (attributed is Preparation.Ready) {
                // An unresolved wake (for example a previously rendered widget) cannot discard Resume.
                advanceGeneration()
                graph.bugTrace.record(when {
                    explicit != null -> BugTrace.Event.MANUAL_WAKE
                    automaticWake != null -> BugTrace.Event.SCHEDULED_WAKE
                    attributed.change.intended.wakeFromAlarm -> BugTrace.Event.PHONE_WAKE
                    else -> BugTrace.Event.SCHEDULED_WAKE
                })
                onPrepared(attributed.change)
            } else if (attributed is Preparation.Refused && attributed.durationProblem == NightDurationProblem.CONFIRM_WAKE)
                graph.bugTrace.record(BugTrace.Event.CONFIRMATION_REQUIRED)
            return apply(attributed, R.string.runtime_started, validate = {
                if (!stillEligible()) throw PlanException(text(R.string.auto_start_skip_changed))
                val currentSettings = repo.settings.value
                if (s.wakeProtection != currentSettings.wakeProtection || s.tonightWakeWindow != currentSettings.tonightWakeWindow ||
                    s.wakePreference != currentSettings.wakePreference)
                    throw PlanException(text(R.string.guard_alarm_changed))
                if (approved != null && !AlarmSource.canConfirm(approved, AlarmSource.describe(context, currentSettings),
                        profile, currentSettings, graph.now())) throw PlanException(text(R.string.guard_alarm_changed))
                if (approved == null && AlarmPolicy(s).requiresWakeConfirmation(profile) && explicit == null && automaticWake == null &&
                    prepared is Preparation.Ready && prepared.change.intended.wakeFromAlarm &&
                    (alarm == null || !AlarmSource.sameCandidate(alarm, AlarmSource.describe(context, repo.settings.value))))
                    throw PlanException(text(R.string.guard_alarm_changed))
            })
        }
        if (command == Command.REAPPLY) {
            val night = repo.activeNight.value ?: return refused(R.string.runtime_no_night)
            if (night.isQuickPreset) return refused(R.string.quick_sequence_fixed)
            if (night.isNap) return refused(R.string.nap_fixed_wake)
            if (night.isTestRun) return refused(R.string.short_test_fixed_plan)
            if (night.trackingManual) return refused(R.string.runtime_manual_tracking)
            val profile = repo.profile(night.profileId) ?: return refused(R.string.runtime_profile_deleted)
            takeoverBeforeRewrite(night)?.let { return it }
            advanceGeneration()
            return apply(graph.runner().reapply(night, profile, night.identity, repo.settings.value.resolveWakeOverride(graph.now())?.wakeAt?.let(ZonedDateTime::parse)), R.string.runtime_reapplied)
        }
        advanceGeneration(preserveOffer = command in TIMED_MANUAL || repo.activeNight.value?.trackingManual != false || repo.activeNight.value?.hasClockTimedNap == true)
        return when (command) {
            Command.OFF, Command.END_NIGHT -> manualChange(text(R.string.runtime_off), endsNight = true, confirms = { it.mode == Mode.STANDBY },
                isOff = true, phoneOff = request.effectiveOrigin() == CommandOrigin.APP,
                unconfirmed = text(R.string.runtime_off_unconfirmed)) { graph.controller().stop() }.let { receipt ->
                    // The origin can also be APP for a shortcut. Only an actual UI control owns inline feedback.
                    if (receipt.kind == OutcomeKind.CONFIRMED && currentCoroutineContext()[ConnectingCommand]?.off == true)
                        receipt.copy(shownOnControls = true) else receipt
                }
            Command.TURBO -> quick(request.actionPreset ?: ActionPreset(Mode.TURBO, 86, 100, 10),
                request.actionPreset?.let { capturedPresetMessage(context, it) } ?: text(R.string.runtime_turbo))
            Command.COOL -> quick(request.actionPreset ?: repo.settings.value.extendCool,
                request.actionPreset?.let { capturedPresetMessage(context, it) } ?: text(R.string.runtime_cooling))
            Command.WARM -> quick(request.actionPreset ?: repo.settings.value.extendWarm,
                request.actionPreset?.let { capturedPresetMessage(context, it) } ?: text(R.string.runtime_warming))
            Command.BOOST -> boostLocked(request.actionPreset)
            Command.SNOOZE_WARM, Command.SNOOZE_COOL, Command.EXTEND_WARM, Command.EXTEND_COOL -> {
                val snooze = command == Command.SNOOZE_WARM || command == Command.SNOOZE_COOL
                val preset = requireNotNull(manualPreset)
                timedManual(preset, if (snooze) EventKind.SNOOZED else EventKind.EXTENDED,
                    text(io.github.willzy12h.nocturne.ui.Format.modeNameRes(preset.mode)), request)
            }
            else -> refused(R.string.runtime_ineligible)
        }
    }
    private suspend fun apply(preparation: Preparation, message: Int,
        validate: () -> Unit = {}, afterWrite: suspend () -> Unit = {}): CommandOutcome {
        val change = when (preparation) {
            is Preparation.Ready -> preparation.change
            is Preparation.Refused -> return if (preparation.unchanged) local(R.string.runtime_unchanged)
                else CommandOutcome(OutcomeKind.REFUSED, preparation.refusalText(context))
            is Preparation.Stale -> return stale()
        }
        val pendingRetimeId = repo.runtime.value.retime?.id
        return try { applyPrepared(change, message, afterWrite, validate)
        } catch (e: CancellationException) {
            confirmedPreparedProgramme(change)?.let { confirmed ->
                withContext(NonCancellable) {
                    try {
                        withTimeout(8_000) {
                            try {
                                // Publication can have completed before clearing an older ending marker failed.
                                publishNight(confirmed)
                                recordConfirmedProgramme(change, confirmed, message)
                            } finally {
                                settleConfirmedProgramme(pendingRetimeId, confirmed, reason = null,
                                    resumeGeneration = change.expectedCommand.takeIf { change.request.kind == ChangeKind.RESUME }, change = change)
                            }
                        }
                    } catch (cleanup: Exception) { e.addSuppressed(cleanup) }
                }
            }
            throw e
        } catch (e: Exception) {
            val confirmed = confirmedPreparedProgramme(change) ?: throw e
            // The exact prepared programme is durably confirmed. A later local save failure cannot undo that proof.
            val detail = text(R.string.runtime_programme_record_incomplete, e.message ?: text(R.string.runtime_failed))
            settleConfirmedProgramme(pendingRetimeId, confirmed, detail,
                resumeGeneration = change.expectedCommand.takeIf { change.request.kind == ChangeKind.RESUME }, change = change)
            Notifications.showInfo(context, text(message, confirmed.profile!!.name, clock(confirmed.wakeAt)), detail)
            CommandOutcome(OutcomeKind.CONFIRMED, detail, notificationHandled = true)
        }
    }
    private fun confirmedPreparedProgramme(change: PreparedChange): ActiveNight? = repo.activeNight.value?.takeIf {
        change.request.kind in setOf(ChangeKind.START, ChangeKind.REAPPLY, ChangeKind.RESUME, ChangeKind.TEMPORARY, ChangeKind.STAGE_FAN) &&
            change.matchesConfirmed(it) && it.confidence == Confidence.CONFIRMED && !it.trackingManual && !hasUnreconciledProgramme(it)
    }
    /** A revision and its event share one durable history write, so interrupted settlement can repeat safely. */
    private suspend fun recordConfirmedProgramme(change: PreparedChange, night: ActiveNight, message: Int) {
        change.previous?.takeIf { it.recordId != night.recordId }?.let { previous ->
            val replaced = text(R.string.runtime_replaced)
            val last = repo.history.value.firstOrNull { it.id == previous.recordId }?.events?.lastOrNull()
            if (last?.kind != EventKind.STOPPED || last.detail != replaced)
                repo.addEvent(previous.recordId, event(EventKind.STOPPED, replaced))
            // A Resume already settled before cancellation must not recreate the offer it consumed.
            if (change.request.kind != ChangeKind.RESUME || repo.runtime.value.generation == change.expectedCommand) {
                val offer = io.github.willzy12h.nocturne.core.night.stopTracking(previous, replaced, graph.now(), repo.runtime.value.generation).resumeOffer
                repo.updateRuntime { it.copy(resumeOffer = offer) }
            }
        }
        val existing = repo.history.value.firstOrNull { it.id == night.recordId }
        val record = existing ?: NightRecord(night.recordId, night.profileId, night.profile!!.name, night.startedAt,
            night.wakeAt, night.wakeFromAlarm, night.applied.steps, deviceId = night.deviceId, isTestRun = night.isTestRun, isQuickPreset = night.isQuickPreset, isNap = night.isNap)
        val revised = NightMutation.Applied(change.plan, night).recordRevision(record)
        val started = existing == null || change.request.kind == ChangeKind.START
        val events = if (night.applied in record.revisions) record.events else record.events +
            event(if (started) EventKind.STARTED else if (change.request.kind == ChangeKind.TEMPORARY) EventKind.TEMPORARY else EventKind.RETIMED,
                programmeDetail(change, night, message))
        val continuous = change.request.kind == ChangeKind.START ||
            (record.bedJetRunConfirmed && change.previous?.confidence == Confidence.CONFIRMED &&
                change.previous?.trackingManual == false && events.none {
                    it.kind in setOf(EventKind.ERROR, EventKind.STOPPED, EventKind.REMOTE_CHANGE, EventKind.RECOVERED)
                })
        // A new programme confirmed after an earlier observed standby has a new running interval.
        val restarted = record.standbyObservedAt != null && night.applied !in record.revisions
        val confirmedRun = continuous && !repo.settings.value.demoMode && !night.isQuickPreset && !night.isTestRun && !DeviceId.isDemo(night.deviceId) &&
            night.deviceId.startsWith("ble:") && night.confidence == Confidence.CONFIRMED && night.pending == null
        repo.addRecord(revised.copy(events = events, bedJetRunConfirmed = confirmedRun,
            standbyObservedAt = if (restarted) null else record.standbyObservedAt,
            lastRunningObservedAt = if (restarted) events.last().at else record.lastRunningObservedAt))
    }
    private fun temporaryShortened(change: PreparedChange): Boolean {
        if (change.request.kind != ChangeKind.RETIME) return false
        val old = change.previous?.temporary?.until?.let(ZonedDateTime::parse) ?: return false
        val new = change.intended.temporary?.until?.let(ZonedDateTime::parse)
        return if (new == null) old.isAfter(change.plan.start) else new.isBefore(old)
    }
    private fun programmeDetail(change: PreparedChange, night: ActiveNight, message: Int): String =
        text(message, night.profile!!.name, clock(night.wakeAt)) +
            if (temporaryShortened(change)) " " + text(R.string.runtime_temporary_shortened) else ""

    /** A pending alarm belongs to the old revision. Retain its observation for the newly confirmed programme. */
    private fun RuntimeState.withTemporaryAlarmHandoff(change: PreparedChange?): RuntimeState {
        if (change == null || change.request.kind !in setOf(ChangeKind.TEMPORARY, ChangeKind.STAGE_FAN)) return this
        val pending = retime?.takeIf { it.expected == change.previous?.identity && it.deviceId == change.intended.deviceId } ?: return this
        val matchingInbox = alarmInbox?.takeIf { it.nightId == change.intended.recordId && it.deviceId == pending.deviceId }
        return copy(alarmInbox = matchingInbox ?: AlarmObservation(UUID.randomUUID().toString(),
            change.intended.recordId, pending.deviceId, graph.now().toString()))
    }
    private suspend fun applyPrepared(change: PreparedChange, message: Int, afterWrite: suspend () -> Unit,
        validate: () -> Unit): CommandOutcome {
        var confirmedPublicationFailure: Exception? = null
        val result = graph.runner().apply(change, { repo.activeNight.value }, { repo.runtime.value.generation },
            publish = {
                try { publishNight(it) } catch (e: Exception) {
                    if (!change.matchesConfirmed(it) || repo.activeNight.value != it) throw e
                    // The confirmed snapshot is already durable. Defer a later local failure (including
                    // cancellation) beyond the core's hardware-failure catch so it cannot undo that proof.
                    confirmedPublicationFailure = e
                }
                val starting = change.request.kind == ChangeKind.START && !change.intended.isNap
                val retiming = change.request.kind == ChangeKind.RETIME ||
                    (change.request.kind == ChangeKind.REAPPLY && change.previous?.wakeAt != change.intended.wakeAt)
                if (starting || retiming) {
                    val event = when {
                        it.confidence == Confidence.PENDING -> if (starting) BugTrace.Event.START_PENDING else BugTrace.Event.RETIME_PENDING
                        change.matchesConfirmed(it) -> if (starting) BugTrace.Event.START_CONFIRMED else BugTrace.Event.RETIME_CONFIRMED
                        else -> if (starting) BugTrace.Event.START_UNCONFIRMED else BugTrace.Event.RETIME_UNCONFIRMED
                    }
                    graph.bugTrace.record(event)
                }
                // IR-23: a first start's record exists before the first write, with the steps it is to run.
                // The pending night of a fresh start carries no applied steps; its intended snapshot does.
                val intended = it.pending?.intended
                if (it.confidence == Confidence.PENDING && it.pending?.kind == ChangeKind.START && intended != null &&
                    repo.history.value.none { record -> record.id == it.recordId }) {
                    repo.addRecord(NightRecord(intended.recordId, intended.profileId, intended.profile!!.name, intended.startedAt,
                        intended.wakeAt, intended.wakeFromAlarm, intended.applied.steps, deviceId = intended.deviceId,
                        isTestRun = intended.isTestRun, isQuickPreset = intended.isQuickPreset, isNap = intended.isNap))
                }
                if (it.confidence != Confidence.CONFIRMED) Notifications.cancelQuiet(context)
            }, validate = validate, onConfirmed = { programmeConfirmed(change.intended, it) },
            beforeWrite = { backup(change.intended.deviceId, change.intended.slot) }, afterWrite = afterWrite)
        confirmedPublicationFailure?.let { throw it }
        val outcome = when (result) {
            is NightMutation.Applied -> {
                val n = result.night
                recordConfirmedProgramme(change, n, message)
                // IR-06: a confirmed write of this BedJet slot settles an earlier write of it still in question.
                repo.updateRuntime { it.withTemporaryAlarmHandoff(change).copy(retime = null, reason = null, wakeShown = null, manualWakeShown = false,
                    generation = if (change.request.kind == ChangeKind.RESUME) it.generation + 1 else it.generation,
                    resumeOffer = if (change.request.kind == ChangeKind.RESUME) null else it.resumeOffer,
                    slotWrite = it.slotWrite?.takeUnless { w -> w.deviceId == n.deviceId && w.slot == n.slot }) }
                NightAlarms.schedule(context, n)
                NightAlarms.cancelRetry(context)
                if (repo.runtime.value.alarmInbox != null) NightAlarms.scheduleObservation(context, graph.now())
                Notifications.cancelWakeUp(context)
                refreshQuietNotification()
                if (message != R.string.runtime_resumed && change.previous?.recordId != n.recordId &&
                    repo.runtime.value.resumeOffer != null) Notifications.showResume(context)
                if (message == R.string.runtime_retimed) Notifications.showInfo(context, text(R.string.runtime_moved_title, clock(n.wakeAt)),
                    text(R.string.runtime_moved_body, clock(n.wakeAt), clock(change.previous!!.wakeAt)) +
                        if (temporaryShortened(change)) " " + text(R.string.runtime_temporary_shortened) else "")
                if (change.request.kind == ChangeKind.START && n.wakeLocked && !n.isNap && !n.isTestRun)
                    repo.updateSettings { it.clearWakeOverride() }
                CommandOutcome(OutcomeKind.CONFIRMED, programmeDetail(change, n, message),
                    shownOnTonight = n.identity.takeIf { !n.isNap && !n.isQuickPreset && !n.isTestRun &&
                        (message == R.string.runtime_started || message == R.string.runtime_resumed ||
                            change.request.kind == ChangeKind.STAGE_FAN && message == R.string.stage_fan_updated) })
            }
            is NightMutation.Failed -> {
                if (result.nothingWritten && retimeExpired(change)) {
                    // The backup/read can outlive the request. The old night is unchanged and no restart was sent.
                    expireRetimeFor(change.intended.recordId)
                    local(R.string.runtime_retime_expired)
                } else if (result.cause is SlotBackupsUnreadable) refused(R.string.runtime_slot_backups_unreadable)
                else if (result.cause is RetimeTakeover) {
                    val reason = text(R.string.runtime_takeover)
                    repo.updateRuntime { it.copy(reason = reason) }
                    repo.addEvent(change.intended.recordId, event(EventKind.REMOTE_CHANGE, reason))
                    Notifications.showInfo(context, text(R.string.runtime_takeover_title), reason)
                    CommandOutcome(OutcomeKind.UNKNOWN, reason, notificationHandled = true)
                } else {
                    val reason = result.cause.planMessage(context)
                    repo.updateRuntime { it.copy(reason = reason) }
                    if (change.request.kind == ChangeKind.START)
                        repo.addEvent(change.intended.recordId, event(EventKind.ERROR, reason.orEmpty()))
                    else recordError(reason.orEmpty())
                    // The final check before writing ruled the change out for good (the request expired, its wake-up
                    // has begun): nothing was written and trying again cannot help, so it is refused, not retried. A
                    // check only this moment failed (a clock-time step about to end, the offset changing) stays a
                    // failure, which a re-time tries again within its deadline. Either way the reason and the
                    // night's record keep the error.
                    if (result.nothingWritten && result.cause is PlanException && result.cause !is RetryablePlanException)
                        CommandOutcome(OutcomeKind.REFUSED, reason.orEmpty())
                    // IR-05: nothing written means the night shown is the one still running, whatever its confidence.
                    else CommandOutcome(if (!result.nothingWritten && result.night.confidence == Confidence.UNKNOWN) OutcomeKind.UNKNOWN else OutcomeKind.FAILED,
                        reason ?: text(R.string.runtime_failed))
                }
            }
            is NightMutation.Refused -> if (retimeExpired(change)) {
                expireRetimeFor(change.intended.recordId)
                local(R.string.runtime_retime_expired)
            } else CommandOutcome(OutcomeKind.REFUSED, result.reason)
            is NightMutation.Stale -> stale()
        }
        // Every branch, including a late originals barrier, agrees with this request's durable FAILED publication.
        return reconcileProgrammeOutcome(if (result is NightMutation.Failed && result.night.confidence == Confidence.FAILED &&
            result.night.pending?.requestId == change.request.requestId) outcome.copy(kind = OutcomeKind.FAILED) else outcome)
    }
    private fun retimeExpired(change: PreparedChange): Boolean = change.request.kind == ChangeKind.RETIME &&
        !graph.now().isBefore(ZonedDateTime.parse(change.request.deadline))
    internal suspend fun backup(device: String, slot: Int) {
        repo.originalsFor(device)
        val existing = repo.originalSlot(device, slot)
        val original = existing?.program ?: if (existing == null) graph.controller().storedPrograms()[slot] else null
        repo.recordOriginalSlot(device, slot, original)
    }
    private suspend fun quick(preset: ActionPreset, message: String): CommandOutcome {
        if (!safePreset(preset)) return refused(R.string.runtime_command_out_of_range)
        val proof = TimerReceipt(graph.link, repo.settings.value.deviceId(), elapsedMs)
        return manualChange(message, true, confirms = runs(preset, proof)) {
            runPreset(preset, proof)
        }
    }
    private fun safePreset(preset: ActionPreset): Boolean {
        val bounds = limits()
        return CommandSafety.manual(preset.mode, PlanCompiler.temperatureFor(preset.mode, preset.temperature, bounds),
            PlanCompiler.fanStepFor(preset.fanPercent, bounds), preset.minutes) == null
    }
    private suspend fun runPreset(preset: ActionPreset, proof: TimerReceipt, beforeMode: (() -> Unit)? = null) {
        val limits = limits()
        val controller = graph.controller()
        val mode = preset.mode
        val temperature = PlanCompiler.temperatureFor(mode, preset.temperature, limits)
        val fan = PlanCompiler.fanStepFor(preset.fanPercent, limits)
        val seed = fanChanges.seed(mode, temperature, fan, preset.minutes, PlanCompiler.fanStepFor(5, limits),
            PlanCompiler.fanStepFor(100, limits))
        if (seed == fan) return controller.runManual(mode, temperature, fan, preset.minutes, proof::mark, beforeMode)
        val session = graph.link.readySession ?: throw BedJetError.NotConnected()
        // The original run owns its timer. Only the airflow changes after that initial batch.
        fanChanges.withinTurn { permit ->
            if (!sentAndConfirmed({ it.mode == mode && it.extra?.programStep == 0 &&
                    it.fanStep == seed && it.targetTemperature == temperature && proof.confirmBeforeRamp(it, preset.minutes) },
                    readBackOnTimeout = false) {
                    permit.check()
                    if (session !== graph.link.readySession) throw BedJetError.NotConnected()
                    controller.runManual(mode, temperature, seed, preset.minutes, proof::mark, beforeMode)
                }) throw BedJetError.Timeout()
        }
        adjustFan(controller, mode, fan, session) { proof.matches(it, preset.minutes) }
    }

    private suspend fun adjustFan(controller: BedJetController, mode: Mode, step: Int, seedSession: Any? = null,
        timerProof: ((DeviceStatus) -> Boolean)? = null) {
        fanChanges.adjust(controller, mode, step, elapsedMs, seedSession, timerProof) { matches, send ->
            // Never open a second connection to finish a live fan adjustment.
            sentAndConfirmed(matches, readBackOnTimeout = false, send = send)
        }
    }
    /** A complete manual run: controls, no programme step, and a timer consistent with monotonic time since sending. */
    private fun runs(preset: ActionPreset, proof: TimerReceipt): (DeviceStatus) -> Boolean {
        val limits = limits()
        val temperature = PlanCompiler.temperatureFor(preset.mode, preset.temperature, limits).coerceIn(preset.mode.temperatureRange)
        val fan = PlanCompiler.fanStepFor(preset.fanPercent, limits)
        return { s ->
            s.extra?.programStep == 0 && s.mode == preset.mode &&
                (!preset.mode.usesTemperature || s.targetTemperature == temperature) &&
                (!preset.mode.usesFan || s.fanStep == fan) && proof.matches(s, preset.minutes)
        }
    }
    /**
     * Always runs [send]. Only complete-state commands may use an already matching snapshot. Other commands need
     * a matching receipt after [send] began or, after [confirmMs], one fresh read. An accepted write alone does not
     * prove a change took effect. Null [matches] confirms nothing.
     */
    private suspend fun sentAndConfirmed(matches: ((DeviceStatus) -> Boolean)?, allowCurrentStatus: Boolean = false,
        requireProgress: Boolean = true, standbyNeedsProgress: Boolean = false, readBackOnTimeout: Boolean = true,
        send: suspend () -> Unit): Boolean = coroutineScope {
        val target = repo.settings.value.deviceId()
        graph.link.latestSourcedStatus() // Stamp a cached default-link receipt before the send boundary.
        val reports = Channel<SourcedStatus>(64, BufferOverflow.DROP_OLDEST)
        // Subscribe first, then capture the send boundary; delayed older reports retain their earlier receipt.
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            graph.link.sourcedStatus.filterNotNull().collect { if (it.isFrom(target)) reports.trySend(it) }
        }
        try {
            val sentAfter = StatusReceiptOrder.next()
            send()
            if (matches == null) false
            else {
                fun matchesReport(report: SourcedStatus): Boolean = matches(report.status) &&
                    (!standbyNeedsProgress || report.status.isRunning ||
                        standbyEvidence(report.status, true, report.progressReceiptOrder == report.receiptOrder))
                fun currentMatches() = graph.link.latestSourcedStatus()?.let { latest ->
                    latest.isFrom(target) && (allowCurrentStatus || latest.receiptOrder > sentAfter) && matchesReport(latest)
                } == true
                currentMatches() || withTimeoutOrNull(confirmMs) {
                    reports.receiveAsFlow().first { it.receiptOrder > sentAfter && matchesReport(it) && currentMatches() }
                } != null || (readBackOnTimeout && freshlyShows(requireProgress || standbyNeedsProgress, ::matchesReport) && currentMatches())
            }
        } finally { watcher.cancel() }
    }
    /** One fresh read of the target; a read that fails confirms nothing. */
    private suspend fun freshlyShows(requireProgress: Boolean, matches: (SourcedStatus) -> Boolean): Boolean =
        try { matches(freshReport(if (requireProgress) ReportProgress.WITH_PROGRESS else ReportProgress.HEAD)) }
        catch (e: CancellationException) { throw e } catch (_: Exception) { false }
    /** How long [sentAndConfirmed] waits for a matching report before reading the BedJet afresh; tests shorten it. */
    internal var confirmMs = 5_000L
    /**
     * A manual change: [work] is sent, and the outcome is CONFIRMED only when the BedJet's own report [confirms] it.
     * Otherwise the outcome says it was sent and is waiting for the BedJet ([unconfirmed]).
     *
     * [endsNight]: the tracked night ends only on that confirmation. Without it the night is kept, marked UNKNOWN with
     * [unconfirmed] as its reason and an ERROR event, so it never reads as running a programme, nor as ended, on a
     * write the unit did not report. Its ending intention survives interruption, so a later target Standby can close
     * the same night as STOPPED. Off stays available to send again, and Stop tracking ends it locally.
     */
    private suspend fun manualChange(message: String, endsNight: Boolean, affectsProgramme: Boolean = false,
        confirms: ((DeviceStatus) -> Boolean)?, allowCurrentStatus: Boolean = false,
        isOff: Boolean = false, phoneOff: Boolean = false, unconfirmed: String = text(R.string.runtime_sent_unconfirmed, message),
        work: suspend () -> Unit): CommandOutcome {
        val night = repo.activeNight.value
        val requestedAt = graph.now()
        val requestedReceipt = statusReceipt()
        val pending = night?.copy(confidence = Confidence.PENDING, pending = PendingChange(UUID.randomUUID().toString(),
            ChangeKind.MANUAL, null, requestedAt.toString(), requestedAt.plusMinutes(1).toString(), night.identity))
        var writeMayHaveHappened = false
        var confirmedEnd: PendingEnd? = null
        try {
            pending?.let { publishNight(it) }
            if (endsNight && night != null) {
                // Persist before the write: a lost acknowledgement or process death cannot erase the ending intention.
                // This records intent, not successful delivery; only the target's stopped state completes it.
                repo.updateRuntime { it.copy(endRequested = night.identity, endRequestedLabel = message,
                    endRequestedAt = requestedAt.toString(), endRequestedEpoch = requestedReceipt.epoch,
                    endRequestedSequence = requestedReceipt.sequence, retime = null, alarmInbox = null) }
                NightAlarms.cancelRetry(context)
            }
            val confirmed = sentAndConfirmed(confirms, allowCurrentStatus, requireProgress = !endsNight,
                standbyNeedsProgress = endsNight && night.containsTimedPause()) {
                if (endsNight && night != null) phoneOffReceipt = requestedReceipt.takeIf { phoneOff }
                writeMayHaveHappened = true
                work()
            }
            if (endsNight && night != null) {
                if (confirmed) {
                    val end = PendingEnd(night.identity, event(EventKind.STOPPED, message), isTestRun = night.isTestRun,
                        isQuickPreset = night.isQuickPreset, isNap = night.isNap, standbyObservedAt = if (isOff) graph.now().toString() else null)
                    confirmedEnd = end
                    finishLocked(night, EventKind.STOPPED, message, end)
                }
                else {
                    publishNight(night.copy(confidence = Confidence.UNKNOWN, pending = null))
                    repo.updateRuntime { it.copy(retime = null, reason = unconfirmed) }
                    repo.addEvent(night.recordId, event(EventKind.ERROR, unconfirmed))
                    NightAlarms.cancelRetry(context)
                    Notifications.cancelQuiet(context)
                    return CommandOutcome(OutcomeKind.UNKNOWN, unconfirmed)
                }
            }
            else if (affectsProgramme && night != null) {
                // The packet was accepted, but a temperature/fan/timer change is not proof
                // that the saved programme still describes the unit's running state.
                publishNight(night.copy(confidence = Confidence.UNKNOWN, pending = null, trackingManual = true))
                repo.updateRuntime { it.copy(retime = null, reason = text(R.string.runtime_manual_tracking)) }
                offerProgrammeResume(night)
                NightAlarms.cancelRetry(context)
                Notifications.cancelQuiet(context)
            }
            else if (night != null) publishNight(night)
            return if (confirmed) CommandOutcome(OutcomeKind.CONFIRMED, message) else CommandOutcome(OutcomeKind.ACCEPTED, unconfirmed)
        } catch (e: Exception) {
            val reason = when (e) {
                is FanChanges.Stopped -> text(R.string.fan_stopped)
                is TimeoutCancellationException -> text(R.string.runtime_operation_timeout)
                is CancellationException -> text(R.string.runtime_interrupted)
                else -> e.planMessage(context) ?: text(R.string.runtime_failed)
            }
            try {
                // Confirmation and its fresh fallback belong to the transaction too. Repair only this still-pending
                // request; a published confirmation, ending or newer request must never be put back to UNKNOWN.
                withContext(NonCancellable) { withTimeout(8_000) {
                    val current = repo.activeNight.value
                    val ownsPending = pending != null && current?.identity == pending.identity &&
                        current.confidence == Confidence.PENDING && current.pending?.requestId == pending.pending?.requestId
                    if (confirmedEnd != null && repo.runtime.value.ending == confirmedEnd && (ownsPending || current == null)) {
                        // The matching report and its durable ending already won; finish that exact journal locally.
                        completeLocalEnd()
                        repo.runtime.value.resumeOffer?.let { Notifications.showResume(context) }
                    } else if (ownsPending) {
                        publishNight(if (writeMayHaveHappened) current!!.copy(confidence = Confidence.UNKNOWN, pending = null) else night)
                        // Publishing the same night retains any valid Off intention and its receipt boundary.
                        repo.updateRuntime { it.copy(reason = reason) }
                    } else if (night == null && current == null) repo.updateRuntime { it.copy(reason = reason) }
                } }
            } catch (cleanup: Exception) { if (cleanup !== e) e.addSuppressed(cleanup) }
            throw e
        }
    }
    private suspend fun timedManual(preset: ActionPreset, kind: EventKind, label: String, request: CommandRequest): CommandOutcome {
        if (!safePreset(preset)) return refused(R.string.runtime_command_out_of_range)
        val old = repo.activeNight.value
        val message = text(R.string.runtime_timed, label, preset.minutes)
        val proof = TimerReceipt(graph.link, request.deviceId, elapsedMs)
        val result = manualChange(message, false, affectsProgramme = true, confirms = runs(preset, proof)) {
            runPreset(preset, proof) {
                if (request.origin == CommandOrigin.NOTIFICATION &&
                    (request.deviceId != repo.settings.value.deviceId() || request.expected != repo.activeNight.value?.identity ||
                        preset != timedPreset(request.command))) throw BedJetError.InvalidProgram(text(R.string.wake_action_changed))
            }
        }
        if (old != null) {
            val until = graph.now().plusMinutes(preset.minutes.toLong())
            val bounds = limits()
            val step = ProgramStep(preset.mode, PlanCompiler.fanStepFor(preset.fanPercent, bounds),
                PlanCompiler.temperatureFor(preset.mode, preset.temperature, bounds), preset.minutes / 60, preset.minutes % 60)
            val plan = Plan(graph.now(), ZonedDateTime.parse(old.wakeAt), listOf(PlannedStep(Block.MIDDLE, step, graph.now(), preset.minutes)))
            val n = old.copy(endsAt = until.toString(), revision = old.revision + 1, confidence = Confidence.UNKNOWN,
                pending = null, trackingManual = true, applied = AppliedProgram.from(plan, old.revision + 1))
            publishNight(n)
            repo.history.value.firstOrNull { it.id == n.recordId }?.let { repo.addRecord(NightMutation.Applied(plan, n).recordRevision(it)) }
            repo.addEvent(n.recordId, event(kind, message))
            repo.updateRuntime { it.copy(retime = null, wakeShown = n.identity, manualWakeShown = true,
                reason = text(R.string.runtime_manual_tracking)) }
            NightAlarms.schedule(context, n)
            Notifications.showWakeUp(context, n, repo.settings.value, result.message, logNotice = false)
        }
        return result
    }
    private suspend fun boostLocked(captured: ActionPreset? = null): CommandOutcome {
        val s = repo.settings.value
        val preset = captured ?: ActionPreset(Mode.TURBO, 86, 100, s.boostMinutes)
        val steps = PlanCompiler.phaseSteps(Phase(preset.mode, preset.temperature, preset.fanPercent, preset.minutes), limits(), TurboChain.TURBO_THEN_HEAT)
        val result = writeSlotLocked(s.workingSlot, StoredProgram("Boost", steps), boostDescription(context, preset.minutes), start = true)
        if (result.succeeded) repo.activeNight.value?.let { finishLocked(it, EventKind.STOPPED, result.message) }
        return result
    }
    suspend fun finish(night: ActiveNight, kind: EventKind, detail: String) = lock.withLock {
        if (repo.activeNight.value?.identity == night.identity) finishLocked(night, kind, detail)
    }
    private suspend fun finishLocked(night: ActiveNight, kind: EventKind, detail: String,
        end: PendingEnd = PendingEnd(night.identity, event(kind, detail), isTestRun = night.isTestRun, isQuickPreset = night.isQuickPreset, isNap = night.isNap,
            confirmedCompletionAt = confirmedCompletion(night, kind))) {
        val runtime = repo.runtime.value
        val fromAppOff = end.standbyObservedAt != null && kind == EventKind.STOPPED && runtime.endRequested == night.identity &&
            phoneOffReceipt?.let { it.epoch == runtime.endRequestedEpoch && it.sequence == runtime.endRequestedSequence } == true
        val transition = io.github.willzy12h.nocturne.core.night.stopTracking(night, detail, graph.now(), runtime.generation)
        // IR-06: a slot write made in this night, or one that displaced it, ends with it.
        repo.updateRuntime { it.copy(ending = end,
            endRequested = null, endRequestedLabel = null, endRequestedAt = null, retime = null,
            endRequestedEpoch = null, endRequestedSequence = null,
            resumeOffer = when {
                kind == EventKind.ENDED -> null
                night.trackingManual || night.hasClockTimedNap -> validResumeOffer(it)
                else -> transition.resumeOffer
            }, reason = null,
            wakeShown = null, manualWakeShown = false, slotWrite = it.slotWrite?.takeUnless { w -> w.belongsTo(night.recordId) }) }
        completeLocalEnd()
        phoneOffReceipt = null
        if (fromAppOff && repo.activeNight.value == null && DeviceId.same(night.deviceId, repo.settings.value.deviceId()))
            _phoneOffConfirmed.tryEmit(PhoneOffConfirmation(night.identity, night.deviceId, runtime.generation))
        repo.runtime.value.resumeOffer?.let { Notifications.showResume(context) }
    }
    /** A clock or an ENDED label alone cannot turn uncertain tracking into a confirmed completed programme. */
    private fun confirmedCompletion(night: ActiveNight, kind: EventKind): String? = night.endsAt.takeIf {
        kind == EventKind.ENDED && night.confidence == Confidence.CONFIRMED && night.pending == null &&
            !night.trackingManual && !hasUnreconciledProgramme(night) && !night.isQuickPreset && !night.isTestRun && !repo.settings.value.demoMode &&
            !io.github.willzy12h.nocturne.core.link.DeviceId.isDemo(night.deviceId) &&
            repo.runtime.value.retime == null && repo.runtime.value.alarmInbox == null &&
            !graph.now().isBefore(ZonedDateTime.parse(night.endsAt)) &&
            repo.history.value.any { it.id == night.recordId && it.bedJetRunConfirmed }
    }
    /** Complete an idempotent local journal after a crash between the separate durable files. */
    private suspend fun completeLocalEnd() {
        val end = repo.runtime.value.ending ?: return
        val active = repo.activeNight.value
        if (active == null || active.identity == end.identity) {
            repo.completeHistoryRecord(end.identity.nightId, end.event, end.confirmedCompletionAt, end.standbyObservedAt)
            publishNight(null)
            if (!end.isQuickPreset && !end.isTestRun && !end.isNap && active?.isTestRun != true && active?.isNap != true &&
                repo.history.value.none { it.id == end.identity.nightId && (it.isQuickPreset || it.isTestRun || it.isNap) })
                repo.updateSettings { it.clearWakeOverride() }
            NightAlarms.cancel(context)
            Notifications.cancelWakeUp(context)
            Notifications.cancelQuiet(context)
        }
        repo.updateRuntime { it.copy(ending = null) }
    }
    private suspend fun stopTrackingLocked(): CommandOutcome {
        val n = repo.activeNight.value ?: return refused(R.string.runtime_no_night)
        advanceGeneration(preserveOffer = n.trackingManual || n.hasClockTimedNap)
        finishLocked(n, EventKind.STOPPED, text(R.string.runtime_stop_tracking))
        return CommandOutcome(OutcomeKind.LOCAL, text(R.string.runtime_stop_tracking))
    }
    suspend fun expire(expected: NightIdentity? = repo.activeNight.value?.identity): Boolean = lock.withLock { expireLocked(expected) }
    private suspend fun expireLocked(expected: NightIdentity?, standbyObservedAt: ZonedDateTime? = null): Boolean {
        val n = repo.activeNight.value ?: return false
        // The old programme end cannot convert an unconfirmed explicit ending command into natural completion.
        if (repo.runtime.value.endRequested == n.identity) return false
        if (n.identity != expected || io.github.willzy12h.nocturne.core.night.expire(n, graph.now()) == null) return false
        advanceGeneration()
        val detail = text(R.string.runtime_ended)
        finishLocked(n, EventKind.ENDED, detail, PendingEnd(n.identity, event(EventKind.ENDED, detail), n.isTestRun,
            confirmedCompletionAt = confirmedCompletion(n, EventKind.ENDED), isQuickPreset = n.isQuickPreset, isNap = n.isNap,
            standbyObservedAt = standbyObservedAt?.toString()))
        return true
    }
    val retimePending: Boolean get() = repo.runtime.value.retime != null || repo.runtime.value.alarmInbox != null
    suspend fun retryPendingRetime(): String? = if (!retimePending) null else owned(label(Command.RETIME), repo.settings.value.deviceId(), MIN_BUDGET_MS,
        retimeWork = true, origin = CommandOrigin.ALARM) { consumeAlarmObservation() ?: retryRetimeLocked() }.message
    /** Transient disposition for an expiry completed while another delivery waits. Display text is never policy. */
    private data class RetimeExpiry(val expected: NightIdentity, val deviceId: String, val generation: Long)
    @Volatile private var lastRetimeExpiry: RetimeExpiry? = null
    /** One terminal request can revisit cleanup, including from a direct caller without service context. */
    private data class TerminalRetime(val requestId: String, val outcome: CommandOutcome, val notice: String)
    private var lastTerminalRetime: TerminalRetime? = null
    private fun retimeWasExpired(night: ActiveNight): Boolean = lastRetimeExpiry?.let {
        night.confidence == Confidence.CONFIRMED && it.expected == night.identity && it.deviceId == night.deviceId &&
            it.deviceId == repo.settings.value.deviceId() && it.generation == repo.runtime.value.generation
    } == true
    /** This describes the current programme only; it never credits a timed-out request with a successful change. */
    internal fun currentConfirmedProgramme(): ActiveNight? = repo.activeNight.value?.takeIf {
        it.confidence == Confidence.CONFIRMED && !it.trackingManual && !hasUnreconciledProgramme(it) &&
            it.deviceId == repo.settings.value.deviceId() && !hasUnfinishedReplacement(it)
    }
    /** Quietly return a no-write timeout to the matching eligibility or expiry owner, including a due deadline. */
    internal fun quietRetimeTimeout(expected: NightIdentity?, target: String?, admitted: Boolean): String? {
        val night = repo.activeNight.value ?: return null
        if (night.identity != expected || night.deviceId != target || repo.settings.value.deviceId() != target) return null
        // A queued delivery never reached BLE. After admission, an unchanged confirmed programme is required;
        // a possible write publishes UNKNOWN and must receive its own terminal notice instead.
        val unchanged = night.confidence == Confidence.CONFIRMED && !night.trackingManual &&
            !hasUnreconciledProgramme(night) && !hasUnfinishedReplacement(night)
        if (admitted && !unchanged) return null
        val runtime = repo.runtime.value
        val now = graph.now()
        val pending = runtime.retime?.takeIf { it.expected == expected && it.deviceId == target }
        val observed = runtime.alarmInbox?.let { it.nightId == night.recordId && it.deviceId == target } == true
        when {
            pending != null && now.isBefore(ZonedDateTime.parse(pending.deadline)) -> NightAlarms.scheduleRetry(context, pending, now)
            // scheduleRetry cancels a due deadline. A future observation lets normal expiry own its sole notice.
            pending != null || observed -> NightAlarms.scheduleObservation(context, now)
            unchanged && runtime.retime == null && runtime.alarmInbox == null -> return text(
                if (retimeWasExpired(night)) R.string.runtime_retime_expired else R.string.runtime_unchanged)
            else -> return null
        }
        return text(R.string.runtime_retime_pending)
    }
    /** Cancel only the settled request's delivery; a separately saved observation still needs its own retry. */
    private fun settleRetimeAlarm(pendingId: String?) {
        NightAlarms.cancelRetry(context)
        val runtime = repo.runtime.value
        val newer = runtime.retime?.takeUnless { it.id == pendingId }
        if (newer != null) NightAlarms.scheduleRetry(context, newer, graph.now())
        else if (runtime.alarmInbox != null) NightAlarms.scheduleObservation(context, graph.now())
    }
    /** A coalesced observation inbox, not a second command owner. This only uses the repository writer.
     * The receiver can submit while a whole hardware transaction holds the coordinator mutex. */
    suspend fun submitAlarmChange(): CommandOutcome {
        val admission = repo.operationAdmission.tryCommand()
            ?: return refused(R.string.import_command_blocked).copy(origin = CommandOrigin.ALARM)
        try { return submitAlarmChangeLocal().copy(origin = CommandOrigin.ALARM) }
        finally { admission.close() }
    }
    private suspend fun submitAlarmChangeLocal(): CommandOutcome {
        val night = repo.activeNight.value
        if (night == null) {
            withTimeout(8_000) { repo.updateRuntime { if (repo.activeNight.value == null) it.copy(alarmInbox = null, retime = null) else it } }
            if (!retimePending) NightAlarms.cancelRetry(context)
            return refused(R.string.runtime_no_night)
        }
        if (night.isQuickPreset) return local(R.string.quick_sequence_fixed)
        if (night.isNap) return local(R.string.nap_fixed_wake)
        if (ignoresPhoneChanges(night)) return local(R.string.runtime_unchanged)
        if (!graph.now().isBefore(ZonedDateTime.parse(night.wakeUpStart))) {
            expireRetimeFor(night.recordId)
            return local(R.string.runtime_unchanged)
        }
        val device = repo.settings.value.deviceId() ?: return refused(R.string.runtime_choose_target)
        val observation = AlarmObservation(UUID.randomUUID().toString(), night.recordId, device, graph.now().toString())
        NightAlarms.scheduleObservation(context, graph.now())
        var expired = false
        withTimeout(8_000) {
            repo.updateRuntime {
                // This expires only submission metadata, never active state or a hardware transaction.
                expired = repo.activeNight.value?.identity == night.identity && !graph.now().isBefore(ZonedDateTime.parse(night.wakeUpStart))
                if (expired) it // Preserve pending evidence until the single expiry owner consumes it below.
                else it.copy(alarmInbox = observation)
            }
        }
        if (expired) {
            expireRetimeFor(night.recordId)
            return local(R.string.runtime_unchanged)
        }
        return CommandOutcome(OutcomeKind.LOCAL, text(R.string.runtime_retime_pending))
    }
    suspend fun recordPendingRetime(): CommandOutcome = submitAlarmChange()
    private suspend fun consumeAlarmObservation(): CommandOutcome? {
        val observed = repo.runtime.value.alarmInbox ?: return null
        val night = repo.activeNight.value
        val previousPendingId = repo.runtime.value.retime?.id
        var expiry: RetimeExpiry? = null
        val outcome = if (night?.recordId == observed.nightId && repo.settings.value.deviceId() == observed.deviceId) {
            if (!graph.now().isBefore(ZonedDateTime.parse(night.wakeUpStart))) {
                expiry = expireRetimeFor(night.recordId)
                expiry?.let { local(R.string.runtime_retime_expired) }
                    ?: if (previousPendingId == null) local(R.string.runtime_unchanged) else null
            } else queueRetimeLocked(observed.id)
        } else null
        val preparedNewRequest = repo.runtime.value.retime?.id?.let { it != previousPendingId } == true
        repo.updateRuntime { if (it.alarmInbox?.id == observed.id) it.copy(alarmInbox = null) else it }
        if (!retimePending) NightAlarms.cancelRetry(context)
        // A quiet observation must not fall through to an unsafe-night refusal or execute an older pending change.
        // Keep terminal outcomes too, so an explicit service retry cannot report the same refusal twice.
        return outcome?.takeIf { it.notificationHandled || expiry != null || (it.kind == OutcomeKind.LOCAL && !preparedNewRequest) }
    }
    private fun unchangedAlarmObservation(night: ActiveNight): Boolean {
        if (night.wakeOrigin == WakeOrigin.OVERRIDE) return true
        val alarm = AlarmSource.describe(context, repo.settings.value)
        if (alarm?.counts == false) return true
        val prepared = graph.runner().prepareRetime(night, night.identity, alarm?.time,
            ZonedDateTime.parse(night.wakeUpStart), repo.profile(night.profileId), repo.settings.value, alarm?.creator)
        return prepared is Preparation.Refused && prepared.unchanged
    }
    /** Atomically consume the real pending change; repeated observations/retries cannot post duplicate expiry notices. */
    private suspend fun expireRetimeFor(nightId: String): RetimeExpiry? {
        var expired = false
        var disposition: RetimeExpiry? = null
        var expiredRequest: PendingRetime? = null
        var expiredObservation: AlarmObservation? = null
        var expiredAt: String? = null
        var expiryDetail: String? = null
        var consumedRuntime: RuntimeState? = null
        var consumedPublished = false
        return try {
            repo.updateRuntime { runtime ->
                val active = repo.activeNight.value?.takeIf { it.recordId == nightId }
                // An alarm observation does not own an in-flight re-time. START may already have been sent;
                // only that command can decide whether it completed or expired without a write.
                if (active?.confidence == Confidence.PENDING &&
                    active.pending?.kind == ChangeKind.RETIME) return@updateRuntime runtime
                val pending = runtime.retime?.takeIf { it.expected.nightId == nightId }
                expired = pending != null && active?.identity == pending.expected && active.confidence == Confidence.CONFIRMED
                if (expired) {
                    expiredRequest = pending
                    expiredObservation = runtime.alarmInbox?.takeIf { it.nightId == nightId }
                    expiredAt = active!!.wakeUpStart
                    expiryDetail = retimeWarningDetail(text(R.string.runtime_retime_expired_detail),
                        requestedRetimeWake(pending), pending!!.deviceId)
                }
                val observed = runtime.alarmInbox?.nightId == nightId
                // An unchanged observation never requested a rewrite, so crossing wake-up cannot give it an expiry.
                if (expired || (pending == null && observed && active?.confidence == Confidence.CONFIRMED &&
                        !unchangedAlarmObservation(active)))
                    disposition = RetimeExpiry(active!!.identity, active.deviceId, runtime.generation)
                // Publication can win this race: an old revision's request says nothing about a new or uncertain start.
                val reason = when {
                    disposition != null -> text(R.string.runtime_retime_expired)
                    pending != null && active?.confidence == Confidence.CONFIRMED && active.identity != pending.expected -> null
                    else -> runtime.reason
                }
                runtime.copy(retime = runtime.retime?.takeUnless { it.expected.nightId == nightId },
                    alarmInbox = runtime.alarmInbox?.takeUnless { it.nightId == nightId },
                    reason = reason).also { if (expired) consumedRuntime = it }
            }
            consumedPublished = true
            disposition?.let { lastRetimeExpiry = it }
            if (!retimePending) NightAlarms.cancelRetry(context)
            if (expired) {
                // The night and its wake boundary identify this expiry across a later local retry.
                val failure = retimeFailureEvent(OutcomeKind.LOCAL, R.string.runtime_retime_expired,
                    expiryDetail!!, expiredAt!!)
                if (failure !in repo.history.value.firstOrNull { it.id == nightId }?.events.orEmpty()) repo.addEvent(nightId, failure)
                Notifications.showRetimeError(context, text(R.string.runtime_retime_expired), expiryDetail!!, expiredRequest!!.deviceId)
                currentCoroutineContext()[RetimeExecution]?.reportedNotice = text(R.string.runtime_retime_expired)
            }
            disposition
        } catch (e: Exception) {
            val request = expiredRequest
            val consumed = consumedRuntime
            // Repository may publish the clear before prompt cancellation prevents its withContext return.
            if (request != null && consumed != null && (consumedPublished || repo.runtime.value === consumed)) {
                val failure = retimeFailureEvent(OutcomeKind.LOCAL, R.string.runtime_retime_expired,
                    expiryDetail!!, expiredAt!!)
                if (failure !in repo.history.value.firstOrNull { it.id == nightId }?.events.orEmpty()) {
                    try {
                        // A local receiver can own this expiry. Allow only a short repair tail after cancellation.
                        withContext(NonCancellable) { withTimeout(500) {
                            var restored = false
                            repo.updateRuntime { runtime ->
                                val active = repo.activeNight.value
                                // Never overwrite newer work or return this expired request to another night/target.
                                if (runtime.retime != null || runtime.generation != consumed.generation || active?.identity != request.expected ||
                                    active.confidence != Confidence.CONFIRMED || active.deviceId != request.deviceId ||
                                    repo.settings.value.deviceId() != request.deviceId) runtime
                                else {
                                    restored = true
                                    runtime.copy(retime = request, alarmInbox = runtime.alarmInbox ?: expiredObservation)
                                }
                            }
                            if (restored) NightAlarms.scheduleObservation(context, graph.now())
                        } }
                    } catch (cleanup: Exception) { if (cleanup !== e) e.addSuppressed(cleanup) }
                }
            }
            throw e
        }
    }
    /** A Boost that displaced [night] and may have run. An old FAILED entry wrote nothing (IR-06). */
    private fun hasUnfinishedReplacement(night: ActiveNight): Boolean =
        repo.runtime.value.slotWrite?.let { it.startRequested && it.displaced == night.identity && it.confidence != Confidence.FAILED } == true
    /** Skip no-op alarm broadcasts before scheduling a wakeup. A real pending repair still owns its retry. */
    internal fun needsAlarmObservation(): Boolean {
        val night = repo.activeNight.value ?: return false
        return retimePending || (!night.isNap && !night.isQuickPreset && !ignoresPhoneChanges(night))
    }

    private fun ignoresPhoneChanges(night: ActiveNight): Boolean =
        night.wakeOrigin == WakeOrigin.OVERRIDE || guardedWake(night)

    private fun guardedWake(night: ActiveNight): Boolean =
        night.wakeLocked || !AlarmPolicy(repo.settings.value).followsPhone ||
            night.profile?.wakeSource?.usesWakeGuard == true || repo.profile(night.profileId)?.wakeSource?.usesWakeGuard == true

    private suspend fun queueRetimeLocked(observationId: String? = null): CommandOutcome {
        val n = repo.activeNight.value ?: return refused(R.string.runtime_no_night)
        if (ignoresPhoneChanges(n)) return local(R.string.runtime_unchanged)
        val alarm = AlarmSource.describe(context, repo.settings.value)
        if (alarm?.counts == false) return local(R.string.runtime_unchanged)
        val deadline = ZonedDateTime.parse(n.wakeUpStart)
        if (!graph.now().isBefore(deadline)) return local(R.string.runtime_retime_expired)
        val prepared = graph.runner().prepareRetime(n, n.identity, alarm?.time, deadline, repo.profile(n.profileId), repo.settings.value, alarm?.creator)
        // An unchanged resolved wake asks for no hardware change, even while existing tracking needs checking.
        if (prepared is Preparation.Refused && prepared.unchanged) return dropRetimeLocked(local(R.string.runtime_unchanged), observationId)
        if (hasUnfinishedReplacement(n) || n.confidence != Confidence.CONFIRMED) return dropRetimeLocked(refused(R.string.runtime_reconcile_needed), observationId)
        if (n.trackingManual) return dropRetimeLocked(refused(R.string.runtime_manual_tracking), observationId)
        if (prepared !is Preparation.Ready) {
            val outcome = if (prepared is Preparation.Refused) CommandOutcome(OutcomeKind.REFUSED, prepared.refusalText(context)) else stale()
            return dropRetimeLocked(outcome, observationId)
        }
        val pending = PendingRetime(UUID.randomUUID().toString(), n.identity, repo.settings.value.deviceId() ?: return refused(R.string.runtime_choose_target),
            alarm?.time?.toString(), alarm?.creator, deadline.toString(), prepared.change.intended.wakeAt)
        repo.updateRuntime { it.copy(retime = pending, reason = text(R.string.runtime_retime_pending)) }
        if (repo.runtime.value.retime?.id == pending.id) lastRetimeExpiry = null
        NightAlarms.scheduleRetry(context, pending, graph.now())
        return CommandOutcome(OutcomeKind.LOCAL, text(R.string.runtime_retime_pending))
    }
    private suspend fun dropRetimeLocked(outcome: CommandOutcome, observationId: String?): CommandOutcome {
        if (!retimePending) return outcome
        val failedPending = !outcome.succeeded && outcome.kind != OutcomeKind.STALE
        // A qualifying alarm observation is a requested change even before preparation. Early manual/reconcile
        // refusals therefore own the same terminal notice as preparation refusals; ignored alarms stay quiet.
        return notifyRetimeFailure(outcome, requestId = observationId, requestedWake = requestedRetimeWake(null)) { detail ->
            repo.updateRuntime { it.copy(retime = null, reason = if (failedPending) detail else it.reason) }
            if (!retimePending) NightAlarms.cancelRetry(context)
        }
    }
    private suspend fun retryRetimeLocked(): CommandOutcome {
        val execution = currentCoroutineContext()[RetimeExecution]
        val pending = repo.runtime.value.retime ?: run {
            val night = repo.activeNight.value ?: return refused(R.string.runtime_no_night)
            return when {
                night.confidence != Confidence.CONFIRMED || hasUnfinishedReplacement(night) -> refused(R.string.runtime_reconcile_needed)
                // A queued retry can arrive after a locked wake ignored the broadcast. It has no change to refuse.
                night.trackingManual && ignoresPhoneChanges(night) -> local(R.string.runtime_unchanged)
                night.trackingManual -> refused(R.string.runtime_manual_tracking)
                retimeWasExpired(night) -> local(R.string.runtime_retime_expired)
                else -> local(R.string.runtime_unchanged)
            }
        }
        val n = repo.activeNight.value
        if (!graph.now().isBefore(ZonedDateTime.parse(pending.deadline))) {
            expireRetimeFor(pending.expected.nightId)
            return local(R.string.runtime_retime_expired)
        }
        if (n?.identity != pending.expected || hasUnfinishedReplacement(n) || n.trackingManual || n.confidence != Confidence.CONFIRMED || pending.deviceId != repo.settings.value.deviceId()) {
            val superseded = n != null && n.confidence == Confidence.CONFIRMED && !n.trackingManual &&
                n.identity != pending.expected && !hasUnfinishedReplacement(n)
            try {
                withTimeout(8_000) {
                    repo.updateRuntime { if (it.retime?.id == pending.id) it.copy(retime = null) else it }
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (!superseded) throw e
                // The old request cannot run against this confirmed revision. Failure to clear its journal is
                // local bookkeeping, not evidence that the current programme or another re-time failed.
                return CommandOutcome(OutcomeKind.LOCAL, text(R.string.runtime_retime_cleanup_pending, e.message.orEmpty()))
            } finally { settleRetimeAlarm(pending.id) }
            return stale()
        }
        slotBackupsRefusal(n.slot)?.let { refusal ->
            // A background retry has no screen to show the refusal, so the wake-up change isn't dropped silently (IR-03).
            return notifyRetimeFailure(refusal, pending.expected.nightId, pending.id) { detail ->
                repo.updateRuntime { it.copy(retime = null, reason = detail) }; NightAlarms.cancelRetry(context)
            }
        }
        if (guardedWake(n)) {
            if (n.pending != null || hasUnreconciledProgramme(n)) return refused(R.string.runtime_reconcile_needed)
            repo.updateRuntime { if (it.retime?.id == pending.id) it.copy(retime = null) else it }
            settleRetimeAlarm(pending.id)
            return local(R.string.runtime_unchanged)
        }
        execution?.identity = pending.expected
        execution?.requestedWakeAt = requestedRetimeWake(pending)
        var preparedChange: PreparedChange? = null
        fun requestedWake() = preparedChange?.intended?.wakeAt ?: requestedRetimeWake(pending)
        return try {
            connected {
                // A remote Off or manual change may have happened while disconnected. A local
                // CONFIRMED night is not evidence that the BedJet is still running our programme.
                takeoverBeforeRewrite(n)?.let {
                    if (it.notificationHandled) execution?.reportedNotice = it.message
                    return@connected it
                }
                val preparation = graph.runner().prepareRetime(n, pending.expected, pending.alarmAt?.let(ZonedDateTime::parse),
                    ZonedDateTime.parse(pending.deadline), repo.profile(n.profileId), repo.settings.value, pending.alarmOrigin)
                preparedChange = (preparation as? Preparation.Ready)?.change
                preparedChange?.let { change ->
                    // Source settings may have changed while the request waited. Every later warning must name
                    // the wake in this actual upload, including service timeout and process-recovery paths.
                    execution?.requestedWakeAt = change.intended.wakeAt
                    if (pending.requestedWakeAt != change.intended.wakeAt) repo.updateRuntime { runtime ->
                        runtime.retime?.takeIf { it.id == pending.id }?.let { current ->
                            runtime.copy(retime = current.copy(requestedWakeAt = change.intended.wakeAt))
                        } ?: runtime
                    }
                }
                if (!graph.now().isBefore(ZonedDateTime.parse(pending.deadline))) {
                    expireRetimeFor(pending.expected.nightId)
                    return@connected local(R.string.runtime_retime_expired)
                }
                val result = apply(preparation,
                    R.string.runtime_retimed, validate = {
                        if (guardedWake(n)) throw PlanException(text(R.string.guard_keep_running_wake))
                    }, afterWrite = {
                        // A physical Off can arrive during the upload while status observation is held
                        // behind transaction ownership. Reconnect to demand a fresh hardware report.
                        if (!matchesCurrentProgramme(n, freshStatus(), graph.now())) throw RetimeTakeover()
                    })
                if (result.notificationHandled) execution?.reportedNotice = result.message
                val current = repo.activeNight.value
                if (result.kind == OutcomeKind.FAILED && current?.identity == pending.expected && current.confidence == Confidence.CONFIRMED) {
                    // IR-05: it failed before writing and the night runs on unchanged, so the change is tried
                    // again (never past its deadline, checked above), as after a failed connection.
                    repo.updateRuntime { it.copy(reason = result.message) }
                    NightAlarms.scheduleRetry(context, pending, graph.now())
                } else if (result.kind == OutcomeKind.LOCAL) {
                    repo.updateRuntime { if (it.retime?.id == pending.id) it.copy(retime = null, reason = null) else it }
                    if (!retimePending) NightAlarms.cancelRetry(context)
                } else if (!result.succeeded) {
                    return@connected notifyRetimeFailure(result, pending.expected.nightId, pending.id, requestedWake()) { detail ->
                        repo.updateRuntime { it.copy(retime = null, reason = detail) }
                        NightAlarms.cancelRetry(context)
                    }
                }
                result
            }
        } catch (e: CancellationException) {
            val current = repo.activeNight.value
            val change = preparedChange
            if (e is TimeoutCancellationException && current != null && current.identity == change?.intended?.identity &&
                current.confidence == Confidence.CONFIRMED && !hasUnreconciledProgramme(current)) {
                withContext(NonCancellable) {
                    try {
                        withTimeout(8_000) {
                            settleConfirmedRetime(pending, current, text(R.string.runtime_retime_record_incomplete,
                                text(R.string.runtime_operation_timeout)))
                        }
                    } catch (cleanup: Exception) { e.addSuppressed(cleanup) }
                    val detail = text(R.string.runtime_retime_timeout_current_confirmed)
                    Notifications.showInfo(context, text(R.string.runtime_retime_timeout_current_wake, clock(current.wakeAt)), detail)
                    execution?.reportedNotice = detail
                }
            } else if (e is TimeoutCancellationException && change != null && current?.identity == pending.expected &&
                current.confidence == Confidence.UNKNOWN && current.pending?.requestId == change.request.requestId) {
                // Only this request's possible write is terminal. A confirmed no-write timeout retains its
                // journal even past the deadline, so the observation/expiry path still owns its one notice.
                withContext(NonCancellable) {
                    try {
                        withTimeout(8_000) {
                            if (execution?.reportedNotice == null && lastTerminalRetime?.requestId != pending.id) recordRetimeFailure(pending.expected.nightId,
                                OutcomeKind.UNKNOWN, R.string.runtime_retime_timeout,
                                retimeWarningDetail(text(R.string.runtime_retime_unknown_detail, text(R.string.runtime_retime_timeout_detail)),
                                    requestedWake(), pending.deviceId))
                            repo.updateRuntime { if (it.retime?.id == pending.id)
                                it.copy(retime = null, reason = execution?.reportedNotice ?: text(R.string.runtime_retime_timeout_detail)) else it }
                        }
                    } catch (cleanup: Exception) { e.addSuppressed(cleanup)
                    } finally { settleRetimeAlarm(pending.id) }
                }
            }
            throw e
        } catch (e: Exception) {
            val current = repo.activeNight.value
            if (hasUnreconciledProgramme(current))
                return reconcileProgrammeOutcome(CommandOutcome(OutcomeKind.UNKNOWN, text(R.string.runtime_takeover)))
            // Publication of this prepared revision proves the BedJet confirmed it. A later local save failure
            // cannot turn that into a failed change, nor credit some unrelated CONFIRMED revision to this request.
            if (current != null && current.identity == preparedChange?.intended?.identity && current.confidence == Confidence.CONFIRMED) {
                val detail = text(R.string.runtime_retime_record_incomplete, e.message ?: text(R.string.runtime_failed))
                settleConfirmedRetime(pending, current, detail)
                Notifications.showInfo(context, text(R.string.runtime_moved_title, clock(current.wakeAt)), detail)
                return CommandOutcome(OutcomeKind.CONFIRMED, detail, notificationHandled = true)
            }
            if (e is BluetoothCommandException && current?.identity == pending.expected && current.confidence == Confidence.CONFIRMED) {
                // The confirmed revision is unchanged: no re-time write began. Refuse this attempt rather
                // than silently replaying it when Bluetooth returns. A newer observation keeps its delivery.
                try {
                    repo.updateRuntime { if (it.retime?.id == pending.id)
                        it.copy(retime = null, reason = e.planMessage(context)) else it }
                } finally { settleRetimeAlarm(pending.id) }
                // The owner supplies the exact FAILED reason, origin and deduplicated Bluetooth notice.
                throw e
            }
            if (current?.identity == pending.expected && current.confidence == Confidence.CONFIRMED &&
                !graph.now().isBefore(ZonedDateTime.parse(pending.deadline))) {
                expireRetimeFor(pending.expected.nightId)
                return local(R.string.runtime_retime_expired)
            }
            if (current?.identity != pending.expected || current.confidence in setOf(Confidence.UNKNOWN, Confidence.FAILED)) {
                return notifyRetimeFailure(CommandOutcome(if (current?.confidence == Confidence.UNKNOWN) OutcomeKind.UNKNOWN else OutcomeKind.FAILED,
                    e.message ?: text(R.string.runtime_failed)), pending.expected.nightId, pending.id, requestedWake()) { detail ->
                    repo.updateRuntime { it.copy(retime = null, reason = detail) }
                    NightAlarms.cancelRetry(context)
                }
            }
            repo.updateRuntime { it.copy(reason = text(R.string.runtime_retime_pending)) }
            NightAlarms.scheduleRetry(context, pending, graph.now())
            recordError(e.message.orEmpty())
            CommandOutcome(OutcomeKind.FAILED, text(R.string.runtime_retime_pending))
        }
    }
    /** The active-night file already records the confirmed revision. Even persistent journal failure must not
     * undo that proof or keep scheduling the old request. A newer observation retains its separate delivery. */
    private suspend fun settleConfirmedRetime(pending: PendingRetime, confirmed: ActiveNight, reason: String) {
        settleConfirmedProgramme(pending.id, confirmed, reason)
    }
    private suspend fun settleConfirmedProgramme(pendingId: String?, confirmed: ActiveNight, reason: String?,
        resumeGeneration: Long? = null, change: PreparedChange? = null) {
        try {
            repo.updateRuntime { it.withTemporaryAlarmHandoff(change).copy(retime = it.retime?.takeUnless { request -> request.id == pendingId },
                generation = if (it.generation == resumeGeneration) it.generation + 1 else it.generation,
                resumeOffer = if (it.generation == resumeGeneration) null else it.resumeOffer,
                reason = reason, wakeShown = null, manualWakeShown = false,
                slotWrite = it.slotWrite?.takeUnless { write -> write.deviceId == confirmed.deviceId && write.slot == confirmed.slot }) }
        } catch (e: CancellationException) { throw e
        } catch (_: Exception) {
            // The warning retains the original local error; this best-effort save is not a new hardware outcome.
        } finally {
            NightAlarms.schedule(context, confirmed)
            settleRetimeAlarm(pendingId)
            Notifications.cancelWakeUp(context)
            refreshQuietNotification()
        }
    }
    private fun retimeFailureEvent(kind: OutcomeKind, title: Int, detail: String, at: String = graph.now().toString()) =
        HistoryEvent(at, EventKind.ERROR, "${text(title)} [${kind.name}]: $detail")
    private suspend fun recordRetimeFailure(recordId: String?, kind: OutcomeKind, title: Int, detail: String) {
        recordId?.let { repo.addEvent(it, retimeFailureEvent(kind, title, detail)) }
    }
    /** History owns the typed terminal reason before clearing the retry or posting its dismissible notice. */
    private suspend fun notifyRetimeFailure(outcome: CommandOutcome, recordId: String? = repo.activeNight.value?.recordId,
        requestId: String? = null, requestedWake: String? = requestedRetimeWake(),
        settle: suspend (String) -> Unit = {}): CommandOutcome {
        val execution = currentCoroutineContext()[RetimeExecution]
        val retained = lastTerminalRetime?.takeIf { requestId != null && it.requestId == requestId }
        val terminal = retained?.outcome ?: outcome
        if (terminal.succeeded || terminal.kind == OutcomeKind.STALE || terminal.notificationHandled || execution?.reportedNotice != null) {
            val result = if (execution?.reportedNotice != null) terminal.copy(notificationHandled = true) else terminal
            val detail = retained?.notice ?: execution?.reportedNotice ?: result.message
            if (result.notificationHandled && requestId != null) lastTerminalRetime = TerminalRetime(requestId, result, detail)
            settle(detail)
            return result
        }
        val unknown = terminal.kind == OutcomeKind.UNKNOWN || repo.activeNight.value?.confidence == Confidence.UNKNOWN
        val title = if (!unknown && terminal.kind == OutcomeKind.REFUSED) R.string.runtime_retime_refused else R.string.runtime_retime_failed
        val target = repo.runtime.value.retime?.deviceId ?: repo.activeNight.value?.deviceId ?: repo.settings.value.deviceId()
        val detail = retimeWarningDetail(if (unknown) text(R.string.runtime_retime_unknown_detail, terminal.message) else terminal.message,
            requestedWake, target)
        recordRetimeFailure(recordId, terminal.kind, title, detail)
        val handled = terminal.copy(notificationHandled = true)
        try { settle(detail) } finally {
            // A later cleanup exception still belongs to this terminal result, including its saved history.
            if (requestId != null) lastTerminalRetime = TerminalRetime(requestId, handled, detail)
            Notifications.showRetimeError(context, text(title), detail, target)
            execution?.reportedNotice = detail
        }
        return handled
    }

    private fun requestedRetimeWake(pending: PendingRetime? = repo.runtime.value.retime): String? {
        pending?.requestedWakeAt?.let { return it }
        val night = repo.activeNight.value ?: return pending?.alarmAt
        // An older uncertain write is not the alarm observation now being refused.
        val profile = night.profile ?: repo.profile(night.profileId) ?: return pending?.alarmAt
        val alarm = if (pending == null) AlarmSource.describe(context, repo.settings.value) else null
        return NightPreview.forStartNow(profile, ZonedDateTime.parse(night.startedAt),
            pending?.alarmAt?.let(ZonedDateTime::parse) ?: alarm?.time, settings = repo.settings.value,
            alarmOrigin = pending?.alarmOrigin ?: alarm?.creator).wake.time.toString()
    }

    internal fun retimeWarningDetail(detail: String, requestedWake: String? = requestedRetimeWake(),
        target: String? = repo.runtime.value.retime?.deviceId ?: repo.activeNight.value?.deviceId ?: repo.settings.value.deviceId()): String {
        val name = bedJetTargetName(context, target)
        return if (requestedWake == null) text(R.string.runtime_retime_target_context, name, detail)
        else text(R.string.runtime_retime_request_context, clock(requestedWake), name, detail)
    }
    private fun CommandRequest.matchesResumeOffer(offer: ResumeOffer): Boolean =
        offer.night.deviceId == deviceId && reviewedResumeOffer == resumeOfferHash(offer)

    internal fun hasReviewedResumeOffer(request: CommandRequest): Boolean =
        validResumeOffer(repo.runtime.value)?.let { request.matchesResumeOffer(it) } == true

    private suspend fun resumeLocked(request: CommandRequest): CommandOutcome {
        val offer = validResumeOffer(repo.runtime.value) ?: return refused(R.string.runtime_resume_expired)
        if (!request.matchesResumeOffer(offer)) return stale()
        val initial = graph.runner().resume(offer, graph.now(), repo.runtime.value.generation)
        val current = repo.activeNight.value
        val prepared = if (initial is Preparation.Ready && current != null) Preparation.Ready(initial.change.copy(
            previous = current, request = initial.change.request.copy(expected = current.identity))) else initial
        return apply(prepared, R.string.runtime_resumed)
    }
    private suspend fun keepTrackingLocked(): CommandOutcome = connected {
        val night = repo.activeNight.value ?: return@connected refused(R.string.runtime_no_night)
        if (night.confidence != Confidence.UNKNOWN) return@connected refused(R.string.runtime_ineligible)
        val fresh = freshStatus()
        if (!fresh.isRunning) return@connected refused(R.string.runtime_reconcile_needed)
        advanceGeneration(preserveOffer = true)
        val minutes = ((fresh.remainingSeconds + 59) / 60).coerceAtLeast(1)
        val step = ProgramStep(fresh.mode, fresh.fanStep, fresh.targetTemperature, minutes / 60, minutes % 60)
        val plan = Plan(graph.now(), ZonedDateTime.parse(night.wakeAt), listOf(PlannedStep(Block.MIDDLE, step, graph.now(), minutes)))
        val updated = night.copy(confidence = Confidence.CONFIRMED, pending = null, trackingManual = true,
            revision = night.revision + 1, endsAt = graph.now().plusSeconds(fresh.remainingSeconds.toLong()).toString(),
            applied = AppliedProgram.from(plan, night.revision + 1))
        publishNight(updated)
        repo.history.value.firstOrNull { it.id == night.recordId }?.let { repo.addRecord(NightMutation.Applied(plan, updated).recordRevision(it)) }
        // Keeping a fresh run acknowledges a slot write that displaced or interrupted this night (IR-06).
        repo.updateRuntime { it.copy(retime = null, reason = null,
            wakeShown = if (it.manualWakeShown && it.wakeShown == night.identity) updated.identity else it.wakeShown,
            slotWrite = it.slotWrite?.takeUnless { w -> w.belongsTo(night.recordId) }) }
        repo.addEvent(night.recordId, event(EventKind.RECOVERED, text(R.string.runtime_manual_tracking)))
        offerProgrammeResume(night)
        NightAlarms.schedule(context, updated)
        // A snooze's wake-up notification still on screen now names this run's own end, not the old wake (P5).
        if (repo.runtime.value.let { it.manualWakeShown && it.wakeShown == updated.identity })
            Notifications.showWakeUp(context, updated, repo.settings.value, logNotice = false)
        CommandOutcome(OutcomeKind.LOCAL, text(R.string.runtime_manual_tracking))
    }
    private suspend fun reconnectForReport() {
        graph.bluetoothTrace.event(RadioEvent.FRESH_REPORT_REQUEST, currentCoroutineContext()[RadioTask])
        graph.link.disconnect()
        graph.link.connect()
    }

    private suspend fun freshStatus(): DeviceStatus = freshReport().status
    /**
     * The chosen BedJet's next report. Commands reconnect first, under whole-command ownership, because an existing
     * READY status may predate the operation. A read-only background read passes [reconnect] false: the connection
     * it holds streams reports by itself, so a report received after this call is just as fresh.
     */
    private suspend fun freshReport(
        progress: ReportProgress = ReportProgress.WITH_PROGRESS,
        reconnect: Boolean = true,
        boundary: Long? = null,
    ): SourcedStatus {
        val target = repo.settings.value.deviceId()
        // Default links stamp their cached snapshot lazily; observe it before the read's receipt boundary.
        val receivedAfter = boundary ?: run {
            graph.link.latestSourcedStatus()
            StatusReceiptOrder.next()
        }
        if (reconnect) reconnectForReport()
        // Only the chosen BedJet's own report counts: one from a session still on another unit says nothing about it.
        // A status that never arrives is a failed attempt with nothing written. Only this wait's own timeout is turned
        // into that: a cancellation from outside, such as the owner's budget running out, still cancels.
        return withTimeoutOrNull(freshStatusMs) {
            graph.link.sourcedStatus.filterNotNull().first { progress.accepts(it, target, receivedAfter) }
        } ?: throw BedJetError.Timeout()
    }
    /** How long [freshStatus] waits for the target's report with program progress; tests shorten it. */
    internal var freshStatusMs = 10_000L
    /** Actual received wake/end signals only. Startup never invents historical deliveries. */
    suspend fun submitLocalDelivery(action: String, expected: NightIdentity?) {
        if (expected == null || action !in setOf(NightAlarms.ACTION_WAKE_UP, NightAlarms.ACTION_NIGHT_END)) return
        if (repo.activeNight.value?.identity != expected) return
        NightAlarms.scheduleLocalRetry(context)
        withTimeout(8_000) {
            val received = LocalDelivery(UUID.randomUUID().toString(), action, expected, graph.now().toString())
            repo.updateRuntime {
                if (repo.activeNight.value?.identity != expected) it
                else it.copy(localDeliveries = it.localDeliveries.filter { old -> old.action != action } + received)
            }
        }
        NightAlarms.scheduleLocalRetry(context)
        drainLocalDeliveries()
    }
    /** Never wait behind hardware ownership in a receiver. Durable retry and owner-finally handle contention. */
    suspend fun drainLocalDeliveries() {
        if (repo.runtime.value.localDeliveries.isEmpty()) return
        NightAlarms.scheduleLocalRetry(context)
        val owner = Any()
        if (!lock.tryLock(owner)) return
        try { consumeLocalDeliveriesLocked() } finally { lock.unlock(owner) }
    }
    private suspend fun drainLocalSafely(remainingMs: Long = 8_000) {
        if (repo.runtime.value.localDeliveries.isEmpty()) return
        if (remainingMs <= 0) { NightAlarms.scheduleLocalRetry(context); return }
        try { withContext(NonCancellable) { withTimeout(minOf(8_000L, remainingMs)) { consumeLocalDeliveriesLocked() } } }
        catch (_: Exception) { NightAlarms.scheduleLocalRetry(context) }
    }
    private suspend fun consumeLocalDeliveriesLocked() {
        for (delivery in repo.runtime.value.localDeliveries) {
            if (delivery.action == NightAlarms.ACTION_WAKE_UP) wakeUpLocked(delivery.expected)
            else if (delivery.action == NightAlarms.ACTION_NIGHT_END) expireLocked(delivery.expected)
            repo.updateRuntime { it.copy(localDeliveries = it.localDeliveries.filterNot { item -> item.id == delivery.id }) }
        }
        if (repo.runtime.value.localDeliveries.isEmpty()) NightAlarms.cancelLocalRetry(context)
        else NightAlarms.scheduleLocalRetry(context)
    }
    /** Confirmation may reach disk before History. Retain that proof without inferring a new command event. */
    private suspend fun recoverConfirmedRevision() {
        val night = repo.activeNight.value ?: return
        if (night.confidence != Confidence.CONFIRMED || night.trackingManual || night.pending != null ||
            hasUnfinishedReplacement(night) || night.applied.revision != night.revision) return
        val record = repo.history.value.firstOrNull { it.id == night.recordId && DeviceId.same(it.deviceId, night.deviceId) } ?: return
        // A recorded or newer revision is already authoritative; an absent record stays absent.
        if (record.revisions.any { it.revision >= night.applied.revision }) return
        val plan = runCatching { night.applied.plan() }.getOrNull() ?: return
        try { repo.addRecord(NightMutation.Applied(plan, night).recordRevision(record)) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            // Retry the missing revision on a later reconcile. History storage cannot prevent
            // restoration of the confirmed programme's wake/end alarms and alarm observation.
        }
    }
    suspend fun reconcile() {
        lock.withLock {
            if (!retryUnreconciledProgramme()) return
            recoverConfirmedRevision()
            completeLocalEnd()
            completeWakeSourceChange()
            // Only an interrupted replacement: under way (PENDING) or written but not yet finished (CONFIRMED). A write
            // that failed first changed nothing, and an UNKNOWN one already marked its night (IR-06).
            val displaced = repo.runtime.value.slotWrite?.takeIf { it.startRequested &&
                (it.confidence == Confidence.PENDING || it.confidence == Confidence.CONFIRMED) }?.displaced
            repo.activeNight.value?.takeIf { it.identity == displaced && it.confidence != Confidence.UNKNOWN }?.let { previous ->
                publishNight(previous.copy(confidence = Confidence.UNKNOWN))
                repo.updateRuntime { it.copy(reason = text(R.string.runtime_interrupted), retime = null) }
                Notifications.cancelQuiet(context)
            }
            val n = repo.activeNight.value
            // A process died with an uncompleted intention. Never replay a possibly partial upload.
            if (n?.confidence == Confidence.PENDING) {
                publishNight(n.copy(confidence = Confidence.UNKNOWN))
                repo.updateRuntime { it.copy(reason = text(R.string.runtime_interrupted), retime = null) }
            }
            repo.runtime.value.slotWrite?.takeIf { it.confidence == Confidence.PENDING }?.let { slot ->
                repo.updateRuntime { it.copy(slotWrite = slot.copy(confidence = Confidence.UNKNOWN), reason = text(R.string.runtime_interrupted)) }
            }
            repo.runtime.value.endRequested?.let { expected ->
                if (repo.activeNight.value?.identity != expected) repo.updateRuntime {
                    it.copy(endRequested = null, endRequestedLabel = null, endRequestedAt = null,
                        endRequestedEpoch = null, endRequestedSequence = null) }
                else try {
                    // A fresh head can settle a plain stop; the ending handler still checks progress for a timed pause.
                    connected { freshReport(ReportProgress.HEAD).let { finishRequestedEnd(it.status, receiptOf(it)) } }
                } catch (e: CancellationException) { throw e
                } catch (_: Exception) { /* Keep the durable intention and UNKNOWN state until a target report arrives. */ }
            }
            repo.runtime.value.resumeOffer?.takeIf { !graph.now().isBefore(ZonedDateTime.parse(it.expiresAt)) }?.let {
                repo.updateRuntime { it.copy(resumeOffer = null) }
            }
        }
        drainLocalDeliveries()
        expire()
        repo.activeNight.value?.let { NightAlarms.schedule(context, it); refreshQuietNotification() }
        repo.runtime.value.retime?.let { pending ->
            val current = repo.activeNight.value
            if (current?.confidence == Confidence.CONFIRMED &&
                (pending.expected != current.identity || pending.deviceId != current.deviceId || pending.deviceId != repo.settings.value.deviceId()))
                settleRetimeAlarm(pending.id)
            else NightAlarms.scheduleRetry(context, pending, graph.now())
        }
        if (repo.runtime.value.alarmInbox != null) NightAlarms.scheduleObservation(context, graph.now())
    }
    suspend fun wakeUp(expected: NightIdentity?) = lock.withLock { wakeUpLocked(expected) }
    private suspend fun wakeUpLocked(expected: NightIdentity?) {
        val n = repo.activeNight.value ?: return
        if (n.identity != expected || n.trackingManual || n.isQuickPreset || n.isNap || n.confidence != Confidence.CONFIRMED || repo.runtime.value.wakeShown == n.identity ||
            hasUnreconciledProgramme(n) ||
            graph.now().isBefore(ZonedDateTime.parse(n.wakeUpStart)) || !graph.now().isBefore(ZonedDateTime.parse(n.endsAt))) return
        repo.updateRuntime { it.copy(wakeShown = n.identity, manualWakeShown = false) }
        Notifications.showWakeUp(context, n, repo.settings.value)
    }
    /** Keep the original receipt even if a later packet became the link's current value before collection. */
    suspend fun observeStatus(report: SourcedStatus, target: String?, receivedAt: ZonedDateTime = graph.now()) =
        observeStatus(report.status, target, receivedAt, report.source ?: target, receiptOf(report))

    suspend fun observeStatus(status: DeviceStatus, target: String?, receivedAt: ZonedDateTime = graph.now(), source: String? = target,
        receipt: StatusReceipt? = receiptOf(status, target)) {
        val observed = StatusObservation(status, target, receivedAt, source, receipt)
        val acquired = synchronized(statusOwnership) {
            if (lock.tryLock()) true else { queueProgrammeReport(observed); false }
        }
        if (!acquired) return
        try {
            if (!retryUnreconciledProgramme()) return
            val night = repo.activeNight.value
            if (night?.confidence != Confidence.CONFIRMED || night.trackingManual ||
                night.deviceId != target || target != repo.settings.value.deviceId() ||
                !DeviceId.same(source, target) || graph.link.state.value != LinkState.READY) {
                observeStatusLocked(observed)
            } else {
                // A restored night has no start receipt in this process. Its live observation still belongs
                // to this exact identity; the current-target/readiness checks above remain mandatory.
                val boundary = synchronized(statusOwnership) { confirmedProgrammeBoundary }
                    ?.takeIf { it.identity == night.identity && it.target == target }
                    ?: ProgrammeBoundary(night.identity, night.deviceId)
                try { withTimeoutOrNull(8_000) { observeProgrammeLocked(ProgrammeObservation(boundary, observed)) } }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (!hasUnreconciledProgramme(night)) throw e
                    // The live collector must keep receiving reports while this known contradiction awaits a save.
                }
            }
        } finally { lock.unlock() }
    }

    private suspend fun observeStatusLocked(observed: StatusObservation, receivedDuringProgramme: Boolean = false) {
        val (status, target, receivedAt, source, receipt) = observed
        // A report from another BedJet is never this target's state.
        if (target != repo.settings.value.deviceId() || !DeviceId.same(source, target) ||
            (!receivedDuringProgramme && graph.link.state.value != LinkState.READY)) return
        val n = repo.activeNight.value ?: return
        if (finishRequestedEnd(status, receipt, receivedAt)) return
        if (!admitProgrammeReceipt(observed, n)) return
        // Ambiguous standby still invalidates ownership, but cannot establish a stop during a timed pause.
        if (n.confidence == Confidence.CONFIRMED && !n.trackingManual && !status.isRunning) {
            val latest = graph.link.latestSourcedStatus()
            val needsProgress = n.containsTimedPause()
            val witnessed = receipt?.epoch == statusEpoch && receipt.sequence > observationStartedSequence &&
                DeviceId.same(n.deviceId, target) && latest != null && latest.receiptOrder >= receipt.sequence &&
                latest.isFrom(n.deviceId) && standbyEvidence(status, needsProgress, receipt.progressSequence == receipt.sequence) &&
                standbyEvidence(latest.status, needsProgress, latest.progressReceiptOrder == latest.receiptOrder)
            if (witnessed && !receivedAt.isBefore(ZonedDateTime.parse(n.endsAt)) && expireLocked(n.identity, receivedAt)) return
            recordTakeover(n, standbyObservedAt = if (witnessed) receivedAt else null)
            return
        }
        val extra = status.extra ?: return
        if (extra.notification != 0 && lastNotice != (n.recordId to extra.notification)) {
            lastNotice = n.recordId to extra.notification
            repo.addEvent(n.recordId, event(EventKind.UNIT_NOTICE, text(R.string.runtime_unit_notice, extra.notification)))
        } else if (extra.notification == 0) lastNotice = null
        if (n.confidence != Confidence.CONFIRMED) return
        // IR-08: a kept manual run is watched against its own step.
        if (n.trackingManual) { if (contradictsManual(n, status, receivedAt)) recordTakeover(n); return }
        if (matchesCurrentProgramme(n, status, receivedAt)) {
            if (status.isRunning && receipt?.epoch == statusEpoch && receipt.sequence > observationStartedSequence) {
                // History is best-effort. A failed sample must not interrupt the status collector or command settlement.
                try { repo.recordRunningReport(n, receivedAt) } catch (e: CancellationException) { throw e }
                catch (_: java.io.IOException) { }
            }
            return
        }
        recordTakeover(n)
    }

    /** Upload intermediates precede this actual, matching start receipt and can never be replayed as takeover. */
    private fun programmeConfirmed(night: ActiveNight, report: SourcedStatus) {
        if (!report.isFrom(night.deviceId)) throw BedJetError.NotConnected()
        synchronized(statusOwnership) {
            val boundary = ProgrammeBoundary(night.identity, night.deviceId, report.receiptOrder)
            confirmedProgrammeBoundary = boundary
            reconciledProgrammeReceipt = report.receiptOrder
            ownedProgrammeReports = ProgrammeReports(boundary)
            // A new packet may have arrived between the controller's return and this callback.
            graph.link.latestSourcedStatus()?.let { latest ->
                queueProgrammeReport(StatusObservation(latest.status, night.deviceId, graph.now(),
                    latest.source ?: night.deviceId, receiptOf(latest)))
            }
        }
    }

    /** Called only under statusOwnership. There is one latest eligible receipt, not a queue of upload packets. */
    private fun queueProgrammeReport(observed: StatusObservation) {
        val reports = ownedProgrammeReports ?: return
        val receipt = observed.receipt ?: return
        val boundary = reports.boundary
        val confirmedAt = boundary.receipt ?: return
        if (observed.target != boundary.target || !DeviceId.same(observed.source, boundary.target) ||
            receipt.epoch != statusEpoch || receipt.sequence <= confirmedAt || receipt.sequence < reconciledProgrammeReceipt) return
        val previous = reports.latest
        val previousSequence = previous?.receipt?.sequence ?: Long.MIN_VALUE
        if (receipt.sequence > previousSequence || (receipt.sequence == previousSequence && observed.status.extra != null))
            reports.latest = observed
    }

    /** Keep receipt order after a queue drains. Equal receipts may carry fresh progress over cached head metadata. */
    private fun admitProgrammeReceipt(observed: StatusObservation, night: ActiveNight): Boolean = synchronized(statusOwnership) {
        val boundary = confirmedProgrammeBoundary
        val receipt = observed.receipt
        if (boundary?.identity != night.identity || boundary.target != observed.target || receipt?.epoch != statusEpoch) true
        else if (receipt.sequence <= (boundary.receipt ?: Long.MIN_VALUE) || receipt.sequence < reconciledProgrammeReceipt) false
        else { reconciledProgrammeReceipt = receipt.sequence; true }
    }

    private fun pendingProgrammeObservation(): ProgrammeObservation? = ownedProgrammeReports?.let { reports ->
        reports.latest?.let { ProgrammeObservation(reports.boundary, it) }
    }

    private fun ProgrammeObservation.concerns(night: ActiveNight?, target: String?): Boolean =
        boundary.identity == night?.identity && boundary.target == target && night?.deviceId == target

    private fun hasUnreconciledProgramme(night: ActiveNight?): Boolean =
        unreconciledProgramme.value?.concerns(night, repo.settings.value.deviceId()) == true

    internal fun hasProgrammeUncertainty(night: ActiveNight?): Boolean = hasUnreconciledProgramme(night)

    private fun unreconciledForCurrentNight(): ProgrammeObservation? {
        val observed = unreconciledProgramme.value ?: return null
        // Demo has separate disposable state. A real receipt is retained while that state is displayed.
        if (observed.boundary.target != repo.settings.value.deviceId()) return null
        if (observed.concerns(repo.activeNight.value, repo.settings.value.deviceId())) return observed
        unreconciledProgramme.compareAndSet(observed, null)
        return null
    }

    private fun retainProgrammeUncertainty(observed: ProgrammeObservation) {
        val night = repo.activeNight.value ?: return
        // Demo publication is in memory and must not replace a real session's pending local save.
        if (repo.isDemoSession || !observed.concerns(night, repo.settings.value.deviceId()) ||
            night.confidence != Confidence.CONFIRMED || night.trackingManual) return
        val report = observed.report
        if (!admitProgrammeReceipt(report, night)) return
        if ((report.status.extra != null || !report.status.isRunning) &&
            !matchesCurrentProgramme(night, report.status, report.receivedAt)) {
            unreconciledProgramme.value = observed
        }
    }

    private suspend fun retryUnreconciledProgramme(): Boolean {
        val observed = unreconciledForCurrentNight() ?: return true
        return try { withTimeoutOrNull(8_000) { observeProgrammeLocked(observed); true } ?: false }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { false } // Retain the receipt and visible UNKNOWN until a later local save can finish.
    }

    private suspend fun observeProgrammeLocked(observed: ProgrammeObservation) {
        val night = repo.activeNight.value
        if (night == null || !observed.concerns(night, repo.settings.value.deviceId())) {
            if (observed.boundary.target == repo.settings.value.deviceId()) unreconciledProgramme.compareAndSet(observed, null)
            return
        }
        if (!admitProgrammeReceipt(observed.report, night)) {
            unreconciledProgramme.compareAndSet(observed, null)
            return
        }
        retainProgrammeUncertainty(observed)
        if (hasUnreconciledProgramme(repo.activeNight.value)) {
            Notifications.cancelQuiet(context)
            Notifications.cancelWakeUp(context)
        }
        // This receipt was already admitted for this night and target. A later disconnect cannot undo it.
        observeStatusLocked(observed.report, receivedDuringProgramme = true)
        unreconciledProgramme.compareAndSet(observed, null)
    }

    private suspend fun reconcileProgrammeReports() {
        while (true) {
            val observed = unreconciledForCurrentNight()
                ?: synchronized(statusOwnership) { pendingProgrammeObservation() } ?: return
            observeProgrammeLocked(observed)
            synchronized(statusOwnership) {
                ownedProgrammeReports?.takeIf { it.boundary == observed.boundary && it.latest === observed.report }?.latest = null
            }
        }
    }

    private suspend fun reconcileProgrammeOutcome(outcome: CommandOutcome): CommandOutcome {
        try { reconcileProgrammeReports() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (unreconciledForCurrentNight() == null) throw e
            return outcome.copy(kind = OutcomeKind.UNKNOWN, notificationHandled = false,
                message = text(R.string.runtime_takeover) + " " + text(R.string.runtime_save_failed, e.message ?: text(R.string.runtime_failed)))
        }
        val boundary = synchronized(statusOwnership) { ownedProgrammeReports?.boundary }
        val night = repo.activeNight.value
        return if (outcome.kind == OutcomeKind.CONFIRMED && boundary?.identity == night?.identity &&
            night?.confidence == Confidence.UNKNOWN) outcome.copy(kind = OutcomeKind.UNKNOWN, message = text(R.string.runtime_takeover),
                notificationHandled = true) else outcome
    }

    /** No report can be queued between the final empty check and unlock. Cancellation retains the same handoff. */
    private suspend fun releaseProgrammeReports(owner: Any, remainingMs: Long) {
        var released = false
        try {
            if (remainingMs > 0) withContext(NonCancellable) { withTimeout(remainingMs) {
                while (true) {
                    reconcileProgrammeReports()
                    val complete = synchronized(statusOwnership) {
                        if (ownedProgrammeReports?.latest != null) false else {
                            ownedProgrammeReports = null
                            released = true
                            lock.unlock(owner)
                            true
                        }
                    }
                    if (complete) break
                }
            } }
        } catch (_: Exception) {
            // A storage delay must not consume another owner budget; deliver the original observation below.
        } finally {
            val pending = if (released) null else synchronized(statusOwnership) {
                    val observed = pendingProgrammeObservation()
                    // Admission must see known uncertainty before the next owner resumes from unlock.
                    try { observed?.let(::retainProgrammeUncertainty) }
                    finally {
                        ownedProgrammeReports = null
                        if (lock.holdsLock(owner)) lock.unlock(owner)
                    }
                    observed
                }
            if (pending != null) {
                graph.scope.launch {
                    try { lock.withLock { withTimeout(8_000) { observeProgrammeLocked(pending) } } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* The original receipt and UNKNOWN remain for a later observation. */ }
                }
            }
        }
    }
    /** Receipt order never depends on wall time. Restored/legacy markers require a new report in this runtime. */
    private suspend fun finishRequestedEnd(status: DeviceStatus, receipt: StatusReceipt?, receivedAt: ZonedDateTime = graph.now()): Boolean {
        val night = repo.activeNight.value ?: return false
        val request = repo.runtime.value
        val requestedSequence = request.endRequestedSequence?.takeIf { request.endRequestedEpoch == statusEpoch }
        val needsProgress = night.containsTimedPause()
        if (request.endRequested != night.identity || receipt == null || receipt.epoch != statusEpoch ||
            !standbyEvidence(status, needsProgress, receipt.progressSequence == receipt.sequence) ||
            receipt.sequence <= maxOf(observationStartedSequence, requestedSequence ?: observationStartedSequence)) return false
        val latest = graph.link.latestSourcedStatus()
        if (latest != null && latest.receiptOrder >= receipt.sequence &&
            (!latest.isFrom(night.deviceId) || !standbyEvidence(latest.status, needsProgress,
                latest.progressReceiptOrder == latest.receiptOrder))) return false
        val detail = request.endRequestedLabel ?: text(R.string.runtime_stopped)
        finishLocked(night, EventKind.STOPPED, detail, PendingEnd(night.identity, event(EventKind.STOPPED, detail),
            isTestRun = night.isTestRun, isQuickPreset = night.isQuickPreset, isNap = night.isNap, standbyObservedAt = receivedAt.toString()))
        return true
    }
    /** An automatic or programme-preserving rewrite never silently undoes a physical-remote change (IR-01).
     * Reads the BedJet first. Null means it still runs the tracked night and the rewrite may go ahead. */
    private suspend fun takeoverBeforeRewrite(n: ActiveNight): CommandOutcome? {
        if (n.confidence != Confidence.CONFIRMED || n.trackingManual) return null
        if (unreconciledForCurrentNight()?.concerns(n, repo.settings.value.deviceId()) == true)
            return reconcileProgrammeOutcome(CommandOutcome(OutcomeKind.UNKNOWN, text(R.string.runtime_takeover), notificationHandled = true))
        // A local CONFIRMED night is not evidence that the BedJet still runs our programme: a remote Off or
        // manual change may have happened while disconnected.
        val report = freshReport()
        val receivedAt = graph.now()
        if (matchesCurrentProgramme(n, report.status, receivedAt)) return null
        recordTakeover(n, standbyObservedAt = receivedAt.takeIf { report.isFrom(n.deviceId) &&
            standbyEvidence(report.status, n.containsTimedPause(), report.progressReceiptOrder == report.receiptOrder) })
        return CommandOutcome(OutcomeKind.UNKNOWN, text(R.string.runtime_takeover), notificationHandled = true)
    }
    private suspend fun recordTakeover(n: ActiveNight, standbyObservedAt: ZonedDateTime? = null) {
        publishNight(n.copy(confidence = Confidence.UNKNOWN))
        repo.updateRuntime { it.copy(retime = null, reason = text(R.string.runtime_takeover)) }
        val historyEvent = standbyObservedAt?.let { HistoryEvent(it.toString(), EventKind.REMOTE_CHANGE,
            text(R.string.sleep_standby_event)) } ?: event(EventKind.REMOTE_CHANGE, text(R.string.runtime_takeover))
        repo.addEvent(n.recordId, historyEvent, standbyObservedAt?.toString())
        NightAlarms.cancelRetry(context)
        Notifications.showInfo(context, text(R.string.runtime_takeover_title), text(R.string.runtime_takeover))
    }
    private fun matchesCurrentProgramme(night: ActiveNight, status: DeviceStatus, at: ZonedDateTime): Boolean {
        if (!status.isRunning) return false
        val plan = night.activePlan(repo.profile(night.profileId)) ?: return false
        val current = plan.stepAt(at) ?: return false
        val extra = status.extra ?: return false
        if (extra.programStep == 0) return false
        fun matches(index: Int): Boolean {
            val step = plan.steps.getOrNull(index)?.step ?: return false
            // A step that does not use the fan (Wait) says nothing about it, as with temperature.
            return extra.programStep == index + 1 && status.mode == step.mode && (!step.mode.usesFan || status.fanStep == step.fanStep) &&
                (!status.mode.usesTemperature || status.targetTemperature == step.temperature)
        }
        if (matches(current.first)) return true
        // During a step transition only the immediately previous programme step is plausible.
        // A different mode or temperature is still a physical takeover, even in this grace period.
        return at.isBefore(current.second.startsAt.plusSeconds(TAKEOVER_GRACE_S)) && matches(current.first - 1)
    }
    /** Whether [status] shows the BedJet running something other than [n]'s one manual step, outside the run's first
     * moments and its last minute and a half, when it may already have stopped by itself. */
    private fun contradictsManual(n: ActiveNight, status: DeviceStatus, at: ZonedDateTime): Boolean {
        val step = n.applied.programSteps.singleOrNull() ?: return false
        val began = n.applied.start.takeIf { it.isNotEmpty() }?.let(ZonedDateTime::parse) ?: return false
        if (at.isBefore(began.plusSeconds(TAKEOVER_GRACE_S)) || !at.isBefore(ZonedDateTime.parse(n.endsAt).minusSeconds(MANUAL_TIMER_SLACK_S))) return false
        return !status.isRunning || status.mode != step.mode || (step.mode.usesTemperature && status.targetTemperature != step.temperature)
    }
    private var lastNotice: Pair<String, Int>? = null
    suspend fun pin(profileId: String, slot: Int, expectedTarget: String? = null,
        expectedProfile: Profile? = null, expectedWorkingSlot: Int? = null,
        previewedAt: ZonedDateTime? = null, expectedProgram: StoredProgram? = null): CommandOutcome =
        owned(text(R.string.runtime_pin_label), repo.settings.value.deviceId(), MIN_BUDGET_MS) {
        fun previewExpired(): Boolean = previewedAt?.let {
            Duration.between(it.toInstant(), graph.now().toInstant()).let { age -> age.isNegative || age >= Duration.ofMinutes(1) }
        } ?: false
        if (expectedTarget != null && repo.settings.value.deviceId() != expectedTarget) return@owned stale()
        if (expectedWorkingSlot != null && repo.settings.value.workingSlot != expectedWorkingSlot) return@owned stale()
        if (expectedProfile != null && repo.profile(profileId) != expectedProfile) return@owned stale()
        if (previewExpired()) return@owned stale(R.string.pin_preview_expired)
        if (repo.activeNight.value != null) return@owned refused(R.string.runtime_restore_active)
        if (slot !in 0..2 || slot == repo.settings.value.workingSlot) return@owned refused(R.string.runtime_pin_slot)
        val profile = repo.profile(profileId) ?: return@owned refused(R.string.runtime_profile_deleted)
        slotBackupsRefusal(slot)?.let { return@owned it }
        connected {
            if (freshStatus().extra?.programStep != 0) return@connected refused(R.string.runtime_slot_running)
            val preview = NightPreview.forStartNow(profile, graph.now(), null, settings = repo.settings.value)
            val plan = preview.plan ?: return@connected CommandOutcome(OutcomeKind.REFUSED, preview.refusalText(context).orEmpty())
            val steps = plan.steps.map { it.step.copy(hours = it.minutes / 60, minutes = it.minutes % 60, endsAtClockTime = false) }
            val program = StoredProgram(profile.name, steps)
            if (previewExpired() || (expectedProgram != null && program != expectedProgram))
                return@connected stale(R.string.pin_preview_expired)
            advanceGeneration()
            writeSlotLocked(slot, program, text(R.string.runtime_pinned, slot + 1))
        }
    }
    /** Capture before owner admission: a direct slot request cannot bind to a later imported record either. */
    suspend fun restoreOriginal(slot: Int): CommandOutcome {
        val target = repo.settings.value.deviceId()
        return restoreOriginal(slot, target, target?.let { repo.originalSlot(it, slot) })
    }
    /** The exact record that was previewed, including its payload and provenance. */
    suspend fun restoreOriginal(original: SlotBackup): CommandOutcome =
        restoreOriginal(original.slot, original.deviceId, original)
    private suspend fun restoreOriginal(slot: Int, target: String?, expectedOriginal: SlotBackup?): CommandOutcome =
        owned(text(R.string.runtime_restore_label), target, MIN_BUDGET_MS) {
        if (!ReplacementPolicy.permitsSlotRestore(repo.activeNight.value)) return@owned refused(R.string.runtime_restore_active)
        if (slot !in 0..2) return@owned refused(R.string.runtime_pin_slot)
        val device = repo.settings.value.deviceId() ?: return@owned refused(R.string.runtime_choose_target)
        repo.originalsFor(device)
        val original = expectedOriginal ?: return@owned refused(R.string.runtime_no_original)
        fun originalChanged() = original.deviceId != device || original.slot != slot || repo.originalSlot(device, slot) != original
        if (originalChanged()) return@owned refused(R.string.runtime_restore_preview_changed)
        // The validator lets a saved original hold any temperature the codec carries, as a BedJet recorded it. One
        // from a backup file or snapshot may have been edited, so heating/cooling steps must stay in range,
        // including Turbo's fixed temperature. Standby and Wait ignore their placeholder temperature byte.
        if (original.imported && original.program?.steps.orEmpty().any {
                it.mode != Mode.STANDBY && it.mode != Mode.WAIT && it.temperature !in it.mode.temperatureRange
            })
            return@owned refused(R.string.runtime_restore_imported_out_of_range)
        if (original.program?.let { CommandSafety.programme(it, graph.now().toLocalTime()) } != null)
            return@owned refused(R.string.runtime_restore_unsafe)
        connected {
            if (freshStatus().extra?.programStep != 0) return@connected refused(R.string.runtime_slot_running)
            if (originalChanged()) return@connected refused(R.string.runtime_restore_preview_changed)
            advanceGeneration()
            if (originalChanged()) return@connected refused(R.string.runtime_restore_preview_changed)
            writeSlotLocked(slot, original.program, text(R.string.runtime_restored, slot + 1), expectedOriginal = original)
        }
    }
    private suspend fun writeSlotLocked(slot: Int, program: StoredProgram?, label: String, start: Boolean = false,
        expectedOriginal: SlotBackup? = null): CommandOutcome {
        if (program != null && CommandSafety.programme(program, graph.now().toLocalTime()) != null)
            return refused(R.string.runtime_restore_unsafe)
        val target = repo.settings.value.deviceId() ?: return refused(R.string.runtime_choose_target)
        val earlier = repo.runtime.value.slotWrite
        val night = repo.activeNight.value
        val intent = SlotWrite(target, slot, program, label = label, startRequested = start,
            displaced = if (start) night?.identity else null, nightId = night?.recordId)
        repo.updateRuntime { it.copy(slotWrite = intent) }
        var writing = false
        try {
            backup(target, slot)
            // Import uses the repository writer independently of command ownership. Recheck after its final
            // preparation suspension; the upload payload always remains the captured, reviewed programme.
            if (expectedOriginal != null && repo.originalSlot(target, slot) != expectedOriginal) {
                val outcome = refused(R.string.runtime_restore_preview_changed)
                repo.updateRuntime { if (it.slotWrite == intent) it.copy(slotWrite = earlier?.takeIf { write ->
                    write.confidence == Confidence.PENDING || write.confidence == Confidence.UNKNOWN }, reason = outcome.message) else it }
                return outcome
            }
            writing = true
            if (program != null) graph.controller().store(program, slot) else {
                graph.link.send(Codec.deleteProgram(slot))
                if (graph.controller().storedPrograms()[slot] != null) throw BedJetError.VerifyFailed()
            }
            if (start) graph.controller().startProgram(slot)
            repo.updateRuntime { it.copy(slotWrite = intent.copy(confidence = Confidence.CONFIRMED)) }
            return CommandOutcome(OutcomeKind.CONFIRMED, label)
        } catch (e: Exception) {
            val reason = if (e is TimeoutCancellationException) text(R.string.runtime_operation_timeout) else e.planMessage(context)
            withContext(NonCancellable) {
                if (!writing) {
                    // IR-05/IR-06: nothing reached the BedJet after a backup failure. Keep the error message, but leave
                    // the journal and the running night as they were: no false uncertain intent, no FAILED night.
                    repo.updateRuntime { it.copy(slotWrite = earlier?.takeIf { w -> w.confidence == Confidence.PENDING || w.confidence == Confidence.UNKNOWN },
                        reason = reason) }
                } else {
                    repo.updateRuntime { it.copy(slotWrite = intent.copy(confidence = Confidence.UNKNOWN), reason = reason) }
                    if (start) repo.activeNight.value?.let { publishNight(it.copy(confidence = Confidence.UNKNOWN)) }
                }
            }
            if (e is CancellationException) throw e
            if (e is SlotBackupsUnreadable) return refused(R.string.runtime_slot_backups_unreadable)
            // The write reports its own outcome: a write that may have reached the BedJet is UNKNOWN (IR-06).
            recordError("$label: ${e.message.orEmpty()}")
            return CommandOutcome(if (writing) OutcomeKind.UNKNOWN else OutcomeKind.FAILED, e.planMessage(context) ?: text(R.string.runtime_failed))
        }
    }
    /** The user has checked the BedJet: a slot write in question no longer holds anything back (IR-06). Local only. */
    suspend fun acknowledgeSlotWrite(): CommandOutcome = lock.withLock {
        repo.updateRuntime { it.copy(slotWrite = null) }
        CommandOutcome(OutcomeKind.LOCAL, text(R.string.runtime_slot_write_acknowledged), origin = CommandOrigin.APP)
    }
    suspend fun initialise() {
        lock.withLock {
            if (repo.settings.value.targetDevice == null && !repo.settings.value.demoMode &&
                !repo.settings.value.demoTargetMigrated && !repo.startupMigrationBlocked) graph.bleLink.rememberedAddress()?.let { address ->
                repo.updateSettings { it.copy(targetDevice = DeviceId.ble(address)) }
                repo.addNotice(LoggedNotice(graph.now().toString(), NoticeKind.INFO, text(R.string.runtime_target_saved), text(R.string.runtime_adopted)))
            }
            repo.runtime.value.retime?.takeIf { pending ->
                val current = repo.activeNight.value
                current == null || pending.expected != current.identity || pending.deviceId != current.deviceId ||
                    pending.deviceId != repo.settings.value.deviceId()
            }?.let { obsolete ->
                try {
                    repo.updateRuntime { if (it.retime?.id == obsolete.id) it.copy(retime = null) else it }
                } catch (e: CancellationException) { throw e
                } catch (_: Exception) {
                    // Keep the durable journal if storage is unavailable; it cannot make the confirmed night pending.
                } finally { settleRetimeAlarm(obsolete.id) }
            }
        }
        reconcile()
    }
    /** Commit both parts of the idle picker together. This operation can never retime a running night. */
    internal suspend fun chooseTonight(profile: Profile, reviewed: Settings, at: ZonedDateTime,
        wake: ZonedDateTime?, clear: Boolean): CommandOutcome = owned(text(R.string.runtime_override_label),
        reviewed.deviceId(), origin = CommandOrigin.SETTINGS) {
        val current = repo.settings.value
        val now = graph.now()
        if (repo.activeNight.value != null || current.deviceId() != reviewed.deviceId() ||
            current.manualNightDate(now) != reviewed.manualNightDate(at) ||
            current.tonightOverride != reviewed.tonightOverride || current.tonightWakeWindow != reviewed.tonightWakeWindow ||
            current.tonightChoice != reviewed.tonightChoice || repo.profile(profile.id) != profile ||
            (wake != null && (!wake.isAfter(now) || wake.zone != now.zone))) return@owned stale()
        repo.updateSettings { saved ->
            val chosen = saved.chooseTonight(profile.id, now)
            when {
                clear -> chosen.clearWakeOverride()
                wake != null -> chosen.setWakeOverride(wake, now)
                else -> chosen
            }
        }
        local(R.string.runtime_settings_saved)
    }

    suspend fun setWakeOverride(wake: ZonedDateTime?, expected: NightIdentity? = repo.activeNight.value?.identity,
        target: String? = repo.settings.value.deviceId(), startAfterSave: CommandRequest? = null): CommandOutcome =
        owned(text(R.string.runtime_override_label), target, if (expected != null) MIN_BUDGET_MS else 0) {
        val n = repo.activeNight.value
        if (n?.identity != expected) return@owned stale()
        if (startAfterSave != null) {
            val profile = repo.tonightsProfile()
            if (n != null || profile == null || profile.id != startAfterSave.profileId ||
                reviewedProfileHash(profile) != startAfterSave.reviewedProfileHash) return@owned stale(R.string.shortcut_changed)
        }
        if (n?.isQuickPreset == true) return@owned refused(R.string.quick_sequence_fixed)
        if (n?.isNap == true) return@owned refused(R.string.nap_fixed_wake)
        if (n?.isTestRun == true) return@owned refused(R.string.short_test_fixed_plan)
        if (n != null && (n.confidence != Confidence.CONFIRMED || n.trackingManual)) return@owned refused(R.string.runtime_reconcile_needed)
        if (n == null) {
            repo.updateSettings { if (wake == null) it.clearWakeOverride() else it.setWakeOverride(wake, graph.now()) }
            return@owned CommandOutcome(OutcomeKind.LOCAL, text(R.string.runtime_settings_saved), origin = CommandOrigin.SETTINGS)
        }
        val profile = n.profile ?: repo.profile(n.profileId) ?: return@owned refused(R.string.runtime_profile_deleted)
        if (wake == null && guardedWake(n)) {
            repo.updateSettings { it.clearWakeOverride() }
            return@owned local(R.string.guard_keep_running_wake)
        }
        val alarm = AlarmSource.describe(context, repo.settings.value)
        if (wake == null) {
            val fallback = NightPreview.forStartNow(profile, ZonedDateTime.parse(n.startedAt), alarm?.time,
                settings = repo.settings.value, alarmOrigin = alarm?.creator).wake
            if (fallback.time.isEqual(ZonedDateTime.parse(n.wakeAt))) {
                advanceGeneration()
                repo.updateRuntime { it.copy(wakeSourceChange = WakeSourceChange(n.identity, fallback.origin)) }
                completeWakeSourceChange()
                return@owned CommandOutcome(OutcomeKind.LOCAL, text(R.string.runtime_override_cleared))
            }
        }
        if (wake != null) graph.bugTrace.record(BugTrace.Event.MANUAL_WAKE)
        val prepared = if (wake != null) graph.runner().prepareWakeOverride(n, profile, n.identity, wake)
            else graph.runner().prepareRetime(n.copy(wakeOrigin = WakeOrigin.PROFILE_DEFAULT), n.identity,
                alarm?.time, liveProfile = profile, settings = repo.settings.value, alarmOrigin = alarm?.creator)
        if (prepared is Preparation.Refused) return@owned CommandOutcome(OutcomeKind.REFUSED, prepared.refusalText(context))
        slotBackupsRefusal(n.slot)?.let { return@owned it }
        connected {
            // Checked before the override is saved, so a refused override is not stored (IR-01).
            takeoverBeforeRewrite(n)?.let { return@connected it }
            advanceGeneration()
            // Saved only once the BedJet runs the rewrite, so a failed or uncertain one never shows the new time as
            // tonight's while the night keeps the old one.
            val result = apply(prepared, R.string.runtime_reapplied)
            if (result.kind != OutcomeKind.CONFIRMED) return@connected result
            repo.updateSettings { if (wake == null) it.clearWakeOverride() else it.setWakeOverride(wake, graph.now()) }
            // Tonight already shows the confirmed time. Keep notices on other tabs and for
            // temporary changes, clearing an override or anything other than a successful move.
            if (wake != null && n.temporary == null && prepared is Preparation.Ready &&
                prepared.change.intended.wakeAt != n.wakeAt)
                result.copy(shownOnTonight = prepared.change.intended.identity)
            else result
        }
    }
    private suspend fun completeWakeSourceChange() {
        val change = repo.runtime.value.wakeSourceChange ?: return
        val n = repo.activeNight.value
        if (n?.identity == change.expected) {
            repo.updateSettings { it.clearWakeOverride() }
            publishNight(n.copy(wakeOrigin = change.origin, wakeFromAlarm = change.origin == WakeOrigin.ALARM))
        }
        repo.updateRuntime { if (it.wakeSourceChange == change) it.copy(wakeSourceChange = null) else it }
    }
    suspend fun finishStoppedNight(reviewedOffer: String, target: String?): CommandOutcome =
        owned(text(R.string.wake_end_stopped), target, origin = CommandOrigin.APP) {
            val offer = validResumeOffer(repo.runtime.value)
            if (offer == null || offer.night.deviceId != target || resumeOfferHash(offer) != reviewedOffer ||
                repo.activeNight.value != null) return@owned stale()
            repo.updateRuntime { it.copy(resumeOffer = null) }
            repo.updateSettings { it.clearWakeOverride() }
            Notifications.cancelResume(context)
            local(R.string.wake_stopped_ended)
        }

    suspend fun saveTonightWindow(window: io.github.willzy12h.nocturne.core.plan.TonightWakeWindow, target: String?): CommandOutcome =
        owned(text(R.string.wake_temporary_window), target, origin = CommandOrigin.SETTINGS) {
            val saved = repo.settings.value
            if (saved.deviceId() != target || repo.activeNight.value != null ||
                saved.wakingDate(graph.now()).toString() != window.wakingDate) return@owned stale()
            if (saved.validWakeProtection() == null || !window.valid()) return@owned refused(R.string.wake_invalid_window)
            repo.updateSettings { it.copy(tonightOverride = null, tonightWakeWindow = window) }
            local(R.string.runtime_settings_saved)
        }

    suspend fun updateSettings(change: (Settings) -> Settings): CommandOutcome = owned(text(R.string.runtime_target_label), repo.settings.value.deviceId(),
        origin = CommandOrigin.SETTINGS) {
        val old = repo.settings.value
        val updated = change(old)
        if (updated.demoMode != old.demoMode) return@owned changeDemoModeLocked(updated.demoMode)
        if (updated.deviceId() != old.deviceId() || updated.targetDevice != old.targetDevice) {
            if (repo.startupMigrationBlocked) return@owned refused(R.string.gpt12_demo_migration_failed)
            if (repo.activeNight.value != null) return@owned refused(R.string.runtime_active_target)
            advanceGeneration(); graph.link.disconnect()
        }
        repo.updateSettings { updated }
        refreshQuietNotification()
        CommandOutcome(OutcomeKind.LOCAL, text(R.string.runtime_settings_saved))
    }
    suspend fun selectTarget(deviceId: String?, useRealDevice: Boolean = false): CommandOutcome = owned(text(R.string.runtime_target_label), repo.settings.value.deviceId()) {
        if (repo.startupMigrationBlocked) return@owned refused(R.string.gpt12_demo_migration_failed)
        if (deviceId != null && DeviceId.address(deviceId)?.matches(Regex("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}")) != true) return@owned refused(R.string.runtime_invalid_target)
        if (repo.isDemoSession) {
            if (!useRealDevice) return@owned refused(R.string.gpt12_demo_pair_help)
            val exit = changeDemoModeLocked(false)
            if (!exit.succeeded) return@owned exit
        }
        if (repo.activeNight.value != null) return@owned refused(R.string.runtime_active_target)
        val selected = deviceId?.let { DeviceId.ble(DeviceId.address(it)!!) }
        advanceGeneration()
        graph.link.disconnect()
        // Setup must not expose a real target while Demo is still selected, or vice versa.
        repo.updateSettings { current ->
            val remembered = current.normalisedRememberedBedJets()
            current.copy(targetDevice = selected, demoMode = if (useRealDevice) false else current.demoMode,
                rememberedBedJets = if (selected == null) remembered.filterNot { it == current.targetDevice }
                    else (listOf(selected) + remembered).distinct().take(16), demoTargetMigrated = false,
                setupFanCheckedDevice = current.setupFanCheckedDevice.takeIf { checked -> selected != null && checked == selected })
        }
        if (selected == null) graph.bleLink.forget()
        CommandOutcome(OutcomeKind.LOCAL, text(if (selected == null) R.string.runtime_target_forgotten else R.string.runtime_target_saved))
    }
    suspend fun setDemoMode(enabled: Boolean): CommandOutcome = owned(text(R.string.runtime_demo_label),
        repo.settings.value.deviceId(), declineIfBusy = enabled) { changeDemoModeLocked(enabled) }

    private suspend fun changeDemoModeLocked(enabled: Boolean): CommandOutcome {
        if (repo.startupMigrationBlocked) return refused(R.string.gpt12_demo_migration_failed)
        if (enabled == repo.settings.value.demoMode) return local(if (enabled) R.string.gpt12_demo_started else R.string.gpt12_demo_ended)
        if (enabled) {
            if (repo.activeNight.value != null) return refused(R.string.runtime_active_target)
            try {
                graph.sessions.beginDemoTransition()
                graph.link.disconnect()
                graph.resetDemoSession()
                repo.enterDemoSession()
            } finally {
                // Publication may win a cancellation while returning from the repository writer.
                graph.sessions.finishDemoTransition(repo.isDemoSession)
            }
        } else if (repo.isDemoSession) {
            // The owner has finished any simulated command. No simulated ending reaches real History or originals.
            try {
                graph.sessions.beginDemoTransition()
                graph.link.disconnect()
                NightAlarms.cancel(context)
                NightAlarms.cancelLocalRetry(context)
                NightAlarms.cancelReconcileRetry(context)
                Notifications.cancelWakeUp(context)
                Notifications.cancelResume(context)
                repo.exitDemoSession()
                graph.resetDemoSession()
            } finally {
                graph.sessions.finishDemoTransition(repo.isDemoSession)
            }
        } else {
            // Compatibility for a pre-upgrade repository used before application startup normalisation.
            if (repo.activeNight.value != null) return refused(R.string.runtime_active_target)
            advanceGeneration()
            graph.link.disconnect()
            repo.updateSettings { it.copy(demoMode = false) }
            graph.resetDemoSession()
        }
        refreshQuietNotification()
        return local(if (enabled) R.string.gpt12_demo_started else R.string.gpt12_demo_ended)
    }
    suspend fun forgetTarget(): CommandOutcome = selectTarget(null)
    suspend fun setupFanCheck(): CommandOutcome = owned(text(R.string.runtime_fan_check), repo.settings.value.deviceId(), MIN_BUDGET_MS) {
        if (repo.activeNight.value != null) return@owned refused(R.string.runtime_active_target)
        connected {
            val initial = freshStatus()
            if (initial.isRunning || initial.extra?.programStep != 0) return@connected refused(R.string.runtime_fan_refused)
            val changed = if (initial.fanStep < 19) initial.fanStep + 1 else initial.fanStep - 1
            var seen = false
            try { seen = sentAndConfirmed({ it.fanStep == changed }) { graph.controller().setFan(changed) } }
            finally { withContext(NonCancellable) { withTimeout(5_000) { graph.controller().setFan(initial.fanStep) } } }
            // The restore is read back too: the check says the fan is as it was only when the BedJet reports it so.
            if (!freshlyShows(requireProgress = true) { it.status.fanStep == initial.fanStep }) return@connected CommandOutcome(OutcomeKind.UNKNOWN, text(R.string.runtime_fan_restore_unconfirmed))
            if (!seen) return@connected CommandOutcome(OutcomeKind.FAILED, text(R.string.runtime_fan_change_unseen))
            repo.settings.value.takeIf { !it.demoMode }?.targetDevice?.let { target ->
                repo.updateSettings { it.copy(setupFanCheckedDevice = target) }
            }
            CommandOutcome(OutcomeKind.CONFIRMED, text(R.string.runtime_fan_checked))
        }
    }
    suspend fun releaseForOtherPhone(): CommandOutcome {
        return owned(text(R.string.runtime_release_label), repo.settings.value.deviceId()) {
            // Handover invalidates queued commands, but an existing recovery reason and
            // short-lived resume offer remain meaningful when this phone releases the link.
            val device = repo.settings.value.takeUnless { it.demoMode }?.deviceId()
            repo.updateRuntime { it.copy(generation = it.generation + 1,
                releasedDevices = if (device == null) it.releasedDevices else it.releasedDevices + device,
                resumeOffer = validResumeOffer(it)?.copy(commandVersion = it.generation + 1)) }
            if (device == null) graph.sessions.suspendAutoConnect(null).join()
            else graph.sessions.disconnectReleased().join()
            CommandOutcome(OutcomeKind.LOCAL, text(R.string.runtime_released))
        }
    }
    suspend fun takeBack(): CommandOutcome = owned(text(R.string.runtime_take_back), repo.settings.value.deviceId(), MIN_BUDGET_MS) {
        repo.settings.value.deviceId()?.takeIf { it in repo.runtime.value.releasedDevices }?.let { target ->
            repo.updateRuntime { it.copy(releasedDevices = it.releasedDevices - target) }
        }
        graph.sessions.resumeAutoConnect()
        connected {
            val pendingEnd = repo.runtime.value.endRequested?.let { it == repo.activeNight.value?.identity } == true
            val report = freshReport(if (pendingEnd) ReportProgress.HEAD else ReportProgress.WITH_PROGRESS)
            val status = report.status
            if (finishRequestedEnd(status, receiptOf(report))) return@connected CommandOutcome(OutcomeKind.LOCAL, text(R.string.runtime_taken_back))
            // Uncertain hardware is never replayed. The user can keep a fresh manual run or stop tracking.
            repo.activeNight.value?.let { n ->
                // The same comparison as takeover detection: a kept manual run against its own step (IR-08).
                val runs = if (n.trackingManual) !contradictsManual(n, status, graph.now()) else matchesCurrentProgramme(n, status, graph.now())
                if (!runs) {
                    recordTakeover(n)
                    // The outcome says what the check found, not only that it ran.
                    return@connected CommandOutcome(OutcomeKind.UNKNOWN, text(R.string.runtime_taken_back_takeover), notificationHandled = true)
                }
            }
            CommandOutcome(OutcomeKind.LOCAL, text(R.string.runtime_taken_back))
        }
    }
    /** A reviewed runtime keeps its target/night through both dialogues and rechecks the live mode's limit. */
    suspend fun remoteDuration(label: String, request: CommandRequest, finishAt: java.time.Instant? = null,
        rememberEdits: Boolean = true): CommandOutcome =
        owned(label, request.deviceId, MIN_BUDGET_MS, origin = request.origin) {
            if (request.expected != repo.activeNight.value?.identity) return@owned stale()
            val selected = request.actionPreset ?: return@owned refused(R.string.remote_custom_invalid)
            connected {
                val current = graph.link.latestSourcedStatus()?.takeIf { it.isFrom(request.deviceId) }?.status
                    ?: return@connected refused(R.string.remote_custom_changed)
                val preset = if (finishAt == null) selected else {
                    if (current.extra?.programStep != 0) return@connected refused(R.string.remote_custom_changed)
                    val minutes = manualMinutesUntil(graph.now().toInstant(), finishAt, manualRuntimeMaximum(current))
                        ?: return@connected refused(R.string.finish_time_invalid)
                    selected.copy(minutes = minutes)
                }
                if (current.mode != preset.mode) return@connected refused(R.string.remote_custom_changed)
                val leaveProgramme = request.expected != null || (current.extra?.programStep ?: 0) > 0
                if (leaveProgramme && (current.targetTemperature != preset.temperature || current.fanPercent != preset.fanPercent))
                    return@connected refused(R.string.remote_custom_changed)
                // runManual applies the mode's protocol range. Refuse rather than change the reviewed live setpoint.
                if (leaveProgramme && preset.mode.usesTemperature && preset.temperature !in preset.mode.temperatureRange)
                    return@connected refused(R.string.remote_custom_temperature)
                if (preset.minutes !in 1..manualRuntimeMaximum(current))
                    return@connected refused(R.string.remote_custom_changed)
                advanceGeneration(preserveOffer = repo.activeNight.value?.trackingManual != false)
                val proof = TimerReceipt(graph.link, request.deviceId, elapsedMs)
                manualChange(label, endsNight = true, affectsProgramme = true,
                    unconfirmed = text(R.string.remote_timer_unconfirmed, label), confirms = { report ->
                    report.mode == preset.mode && proof.matches(report, preset.minutes) &&
                        (!leaveProgramme || (report.extra?.programStep == 0 &&
                            (!preset.mode.usesTemperature || report.targetTemperature == preset.temperature) &&
                            (!preset.mode.usesFan || report.fanPercent == preset.fanPercent)))
                }) {
                    if (leaveProgramme) graph.controller().runManual(preset.mode, preset.temperature,
                        (preset.fanPercent / 5) - 1, preset.minutes, proof::mark)
                    else graph.controller().setRuntimeGuarded(preset.minutes, proof::mark)
                }.let { outcome ->
                    // Only deliberate, confirmed relative timers on a manual run are reusable.
                    // Absolute finishes, replacements and demo actions never seed a future start.
                    val device = request.deviceId
                    if (rememberEdits && outcome.kind == OutcomeKind.CONFIRMED && finishAt == null && !leaveProgramme &&
                        current.extra?.programStep == 0 && graph.link.latestStatusFrom(device)?.let {
                            it.mode == preset.mode && it.extra?.programStep == 0
                        } == true &&
                        device != null && !DeviceId.isDemo(device) && preset.mode != Mode.TURBO) {
                        repo.updateSettings { saved ->
                            if (saved.demoMode || saved.deviceId() != device) saved
                            else saved.rememberManual(ManualControls(device, preset.mode, minutes = preset.minutes))
                        }
                    }
                    if (outcome.kind == OutcomeKind.ACCEPTED) outcome.copy(kind = OutcomeKind.UNKNOWN) else outcome
                }
            }
        }

    suspend fun selectRemoteMode(label: String, request: CommandRequest, mode: Mode,
        idleCool: ActionPreset? = null, afterOff: ((Boolean) -> Boolean)? = null,
        selectionOrder: Long = StatusReceiptOrder.next()): CommandOutcome {
        // Only Start Cool can supply this unsaved draft. Never apply it to a newly running night or mode.
        if (idleCool != null && (request.expected != null || request.deviceId == null || mode != Mode.COOL ||
            idleCool.mode != mode || !QuickDefaults.valid(idleCool))) return refused(R.string.remote_custom_changed)
        var appliedFan: Int? = null
        var appliedTemperature: Int? = null
        var timer: Int? = null
        val proof = TimerReceipt(graph.link, request.deviceId, elapsedMs)
        var reviewed: ManualControls? = null
        fun recalled() = if (idleCool == null) repo.settings.value.manualFor(request.deviceId, mode)
            else ManualControls(requireNotNull(request.deviceId), mode, idleCool.temperature,
                idleCool.fanPercent / 5 - 1, idleCool.minutes)
        fun matches(status: DeviceStatus) = status.mode == mode && status.extra?.programStep == 0 &&
            (appliedTemperature == null || status.targetTemperature == appliedTemperature) &&
            (appliedFan == null || status.fanStep == appliedFan)
        return remote(label, endsNight = true, target = request.deviceId, expected = request.expected,
            stopOrder = selectionOrder,
            // The live Remote banner already shows this confirmed selection. Never suppress failures.
            announceConfirmation = request.expected != null,
            expectedMode = if (idleCool != null || afterOff != null) Mode.STANDBY else null,
            admitChange = {
                reviewed = recalled()
                // A one-off Cool draft was checked with QuickDefaults above. Only saved
                // controls require a physical BLE address, which the simulator never has.
                val demoDraft = idleCool != null && repo.settings.value.demoMode && DeviceId.isDemo(request.deviceId)
                !reconnectSuperseded(selectionOrder) && afterOff?.invoke(false) != false &&
                    (demoDraft || reviewed?.needsReview != true)
            },
            confirms = { it.mode == mode && (request.expected == null || it.extra?.programStep == 0) &&
                (appliedTemperature == null || it.targetTemperature == appliedTemperature) &&
                (appliedFan == null || it.fanStep == appliedFan) &&
                (timer?.let { minutes -> matches(it) && proof.matches(it, minutes) } ?: true) }) { controller ->
            val memory = reviewed
            // Compare to the submitted choice, never a newer Stop observed after the connection wait.
            suspend fun startMode() = controller.setModeGuarded(mode) {
                if (lastStopOrder.get() != selectionOrder || request.deviceId != repo.settings.value.deviceId() ||
                    memory != recalled() || afterOff?.invoke(true) == false) throw FanChanges.Stopped()
            }
            appliedFan = memory?.fanStep
            if (memory == null) startMode()
            else {
                if (!sentAndConfirmed({ it.mode == mode && it.extra?.programStep == 0 }) { startMode() })
                    throw BedJetError.Timeout()
                val live = graph.link.latestStatusFrom(request.deviceId) ?: throw BedJetError.NotConnected()
                if (live.mode != mode) throw BedJetError.NotConnected()
                val minimum = maxOf(mode.temperatureRange.first, live.minTemperature)
                val maximum = minOf(mode.temperatureRange.last, live.maxTemperature)
                if (memory.temperature != null && minimum > maximum) throw BedJetError.InvalidProgram(text(R.string.remote_custom_temperature))
                if (memory.temperature != null && memory.temperature !in minimum..maximum)
                    throw BedJetError.InvalidProgram(text(R.string.remote_custom_temperature))
                appliedTemperature = memory.temperature
                val temperature = appliedTemperature ?: live.targetTemperature
                val fan = memory.fanStep ?: live.fanStep
                if (CommandSafety.controls(mode, temperature, fan) != null ||
                    live.remainingSeconds > ProgramStep.longestMinutes(mode, temperature, fan) * 60)
                    throw BedJetError.ProgramTooLong()

                // Lower the fan first when both values change to avoid a hotter, faster intermediate pair.
                // The second write uses the unit's confirmed first setting when it enforces its runtime limit.
                val both = appliedTemperature != null && memory.fanStep != null
                suspend fun applyFan(value: Int) {
                    val requested = timer
                    if (requested == null) adjustFan(controller, mode, value)
                    else adjustFan(controller, mode, value) { proof.matches(it, requested) }
                }
                suspend fun adjust() {
                    if (both && fan < live.fanStep) {
                        if (!sentAndConfirmed({ it.mode == mode && it.fanStep == fan }) { applyFan(fan) })
                            throw BedJetError.Timeout()
                        controller.setTemperature(temperature)
                    } else {
                        if (both) {
                            if (!sentAndConfirmed({ it.mode == mode && it.targetTemperature == temperature }) {
                                    controller.setTemperature(temperature)
                                }) throw BedJetError.Timeout()
                        } else appliedTemperature?.let { controller.setTemperature(it) }
                        memory.fanStep?.let { applyFan(it) }
                    }
                }
                val minutes = memory.minutes
                if (minutes == null) adjust()
                else if (mode == Mode.COOL) {
                    // The user's timer must be proved before a paced fan adjustment can be interrupted.
                    timer = minutes
                    if (!sentAndConfirmed({ it.mode == mode && proof.confirmBeforeRamp(it, minutes) }) {
                            controller.setRuntimeGuarded(minutes, proof::mark)
                        }) throw BedJetError.Timeout()
                    adjust()
                } else {
                    if (memory.temperature != null || memory.fanStep != null) {
                        if (!sentAndConfirmed(::matches) { adjust() }) throw BedJetError.Timeout()
                    }
                    val updated = graph.link.latestStatusFrom(request.deviceId)?.takeIf(::matches)
                        ?: throw BedJetError.NotConnected()
                    if (minutes !in 1..manualRuntimeMaximum(updated)) throw BedJetError.ProgramTooLong()
                    timer = minutes
                    if (!sentAndConfirmed({ matches(it) && proof.matches(it, minutes) }) {
                            controller.setRuntimeGuarded(minutes, proof::mark)
                        }) throw BedJetError.Timeout()
                }
            }
        }
    }

    internal suspend fun adjustRemoteControl(label: String, request: CommandRequest, mode: Mode,
        temperature: Int?, fanStep: Int?, rememberEdits: Boolean = true, gesture: RemoteGesture? = null): CommandOutcome {
        val device = request.deviceId ?: return refused(R.string.remote_custom_changed)
        return remote(label, affectsProgramme = true, target = device, expected = request.expected,
            expectedMode = mode, confirms = { it.mode == mode && (temperature == null || it.targetTemperature == temperature) &&
                (fanStep == null || it.fanStep == fanStep) },
            remember = ManualControls(device, mode, temperature, fanStep).takeIf { rememberEdits },
            admitChange = { gesture == null || gesture.device == device && gesture.report.mode == mode && gesture.valid(graph) },
            announceConfirmation = false) { controller ->
            temperature?.let { controller.setTemperature(it) }
            fanStep?.let { adjustFan(controller, mode, it) }
        }
    }

    /** Widget clicks can outlive the display that captured their target, mode and command generation. */
    internal suspend fun adjustWidgetFan(device: String, generation: Long, mode: Mode, from: Int, delta: Int): CommandOutcome {
        val step = from + delta
        if (delta !in listOf(-1, 1) || from !in 0..19 || step !in 0..19 || !mode.usesFan)
            return refused(R.string.remote_custom_changed)
        val night = repo.activeNight.value
        return remote(text(R.string.remote_fan_set), affectsProgramme = true, target = device, expected = night?.identity,
            expectedMode = mode, confirms = { it.mode == mode && it.fanStep == step },
            remember = ManualControls(device, mode, null, step), announceConfirmation = false,
            admitChange = {
                repo.runtime.value.generation == generation && repo.activeNight.value?.trackingManual != false &&
                    graph.link.latestSourcedStatus()?.let { report ->
                        val age = report.measuredAtElapsedMs?.let { android.os.SystemClock.elapsedRealtime() - it }
                        report.isFrom(device) && (repo.settings.value.demoMode || age != null && age in 0 until 10_000L) &&
                            report.status.isRunning && report.status.mode == mode && report.status.fanStep == from
                    } == true
            }) { adjustFan(it, mode, step) }
    }

    /** A Remote-screen change. [confirms] says which BedJet report shows it took effect; without one it is only sent. */
    suspend fun remote(label: String, endsNight: Boolean = false, affectsProgramme: Boolean = false,
        target: String? = repo.settings.value.deviceId(), expected: NightIdentity? = repo.activeNight.value?.identity,
        confirms: ((DeviceStatus) -> Boolean)? = null,
        announceConfirmation: Boolean = true, expectedMode: Mode? = null, remember: ManualControls? = null,
        admitChange: () -> Boolean = { true }, stopOrder: Long? = null, work: suspend (BedJetController) -> Unit): CommandOutcome = owned(label, target, MIN_BUDGET_MS, interruptsFan = endsNight) {
        if (endsNight && confirms == null) return@owned refused(R.string.runtime_remote_confirmation_required)
        // The tap's night, captured then: a change queued behind a Start or re-time never converts another night (IR-09).
        if ((endsNight || affectsProgramme) && expected != repo.activeNight.value?.identity) return@owned stale()
        if (endsNight) recordStopIntent(stopOrder ?: StatusReceiptOrder.next())
        connected {
            if (!admitChange() || (expectedMode != null && graph.link.latestStatusFrom(target)?.mode != expectedMode))
                return@connected refused(R.string.remote_custom_changed)
            advanceGeneration(preserveOffer = !endsNight || repo.activeNight.value?.trackingManual != false)
            // Only lights, beeps and notice acknowledgement leave both the programme and tracking untouched.
            manualChange(label, endsNight, affectsProgramme, confirms, allowCurrentStatus = !endsNight && !affectsProgramme) {
                work(graph.controller())
            }.let { outcome ->
                if (outcome.kind == OutcomeKind.CONFIRMED && remember?.valid() == true)
                    repo.updateSettings { it.rememberManual(remember) }
                if (!announceConfirmation && outcome.kind == OutcomeKind.CONFIRMED) outcome.copy(announceInApp = false) else outcome
            }
        }
    }
    /** [open] is how the file is opened; tests make it fail. A file that can't be opened throws, so nothing claims it saved. */
    suspend fun exportDiagnostics(uri: android.net.Uri, includeAlarmTimes: Boolean = false,
        open: (android.net.Uri) -> java.io.OutputStream? = ::openDiagnosticsFile) {
        io.github.willzy12h.nocturne.data.ExportDestination.check(context, uri)
        val snapshot = withContext(Dispatchers.IO) { diagnostics(includeAlarmTimes) }
        exportReviewedDiagnostics(uri, snapshot, open)
    }

    private fun openDiagnosticsFile(uri: android.net.Uri) = context.contentResolver.openOutputStream(uri, "wt")

    internal suspend fun exportReviewedDiagnostics(uri: android.net.Uri, report: String,
        open: (android.net.Uri) -> java.io.OutputStream? = ::openDiagnosticsFile) {
        withContext(Dispatchers.IO) {
            io.github.willzy12h.nocturne.data.ExportDestination.check(context, uri)
            open(uri)?.use { it.write(report.toByteArray(Charsets.UTF_8)) }
                ?: throw java.io.IOException(text(R.string.runtime_export_failed))
        }
    }
    fun diagnostics(includeAlarmTimes: Boolean = false): String = supportDiagnostics(graph, includeAlarmTimes)
    private suspend fun publishNight(night: ActiveNight?) {
        repo.setActiveNight(night)
        // A refused/pre-write-failed replacement keeps the same night and its ending intention. A different
        // published identity supersedes it; a leftover marker after a crash is also checked by reconcile.
        if (repo.runtime.value.endRequested?.let { it != night?.identity } == true)
            repo.updateRuntime { if (it.endRequested == night?.identity) it
                else it.copy(endRequested = null, endRequestedLabel = null, endRequestedAt = null,
                    endRequestedEpoch = null, endRequestedSequence = null) }
        refreshQuietNotification()
    }
    internal fun refreshQuietNotification() {
        val night = repo.activeNight.value
        if (night == null || hasUnreconciledProgramme(night)) Notifications.cancelQuiet(context)
        else Notifications.showQuiet(context, night, repo.settings.value, wakeChangePending())
    }
    /** Only work for this displayed night and target makes its wake pending. An obsolete journal can remain
     * after a save failure without undoing a published confirmation; raw [retimePending] still requests cleanup. */
    internal fun wakeChangePending(night: ActiveNight? = repo.activeNight.value, runtime: RuntimeState = repo.runtime.value,
        settings: Settings = repo.settings.value): Boolean {
        val target = settings.deviceId()
        if (night == null || night.isQuickPreset || night.isNap || night.deviceId != target) return false
        return runtime.retime?.let { it.expected == night.identity && it.deviceId == target } == true ||
            runtime.alarmInbox?.let { it.nightId == night.recordId && it.deviceId == target } == true
    }
    private fun event(kind: EventKind, detail: String) = HistoryEvent(graph.now().toString(), kind, detail)
    private suspend fun recordError(detail: String) { repo.activeNight.value?.let { repo.addEvent(it.recordId, event(EventKind.ERROR, detail)) } }
    private fun limits(): ProfileLimits = (repo.activeNight.value?.let { it.profile ?: repo.profile(it.profileId) } ?: repo.tonightsProfile())?.limits ?: ProfileLimits()
    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)
    private fun local(id: Int) = CommandOutcome(OutcomeKind.LOCAL, text(id))
    private fun refused(id: Int) = CommandOutcome(OutcomeKind.REFUSED, text(id))
    private fun stale(id: Int = R.string.runtime_stale) = CommandOutcome(OutcomeKind.STALE, text(id))
    private fun cancelledByStop() = CommandOutcome(OutcomeKind.CANCELLED, text(R.string.runtime_preset_cancelled_by_stop))
    private fun label(command: Command) = commandLabel(context, command)
    private fun clock(iso: String) = io.github.willzy12h.nocturne.ui.Format.clock(ZonedDateTime.parse(iso))
    companion object {
        const val OPERATION_MS = 90_000L
        /** A background widget read's whole budget: one connection attempt and its first report, no retries. */
        const val WIDGET_READ_MS = 15_000L
        /** The least of [OPERATION_MS] a hardware request must have left once it holds the lock (IR-11). */
        const val MIN_BUDGET_MS = 30_000L
        private val TIMED_MANUAL = setOf(Command.SNOOZE_WARM, Command.SNOOZE_COOL, Command.EXTEND_WARM, Command.EXTEND_COOL)
        /** A step boundary is not a takeover: the unit's report may lag the planned boundary briefly. */
        private const val TAKEOVER_GRACE_S = 20L
        /** A manual run this close to its end may stop by itself; that is not a takeover. */
        private const val MANUAL_TIMER_SLACK_S = 90L
        fun commandLabel(context: android.content.Context, command: Command): String = context.getString(when (command) {
            Command.START_NIGHT -> R.string.runtime_command_start_night
            Command.END_NIGHT -> R.string.runtime_command_end_night
            Command.OFF -> R.string.runtime_command_off
            Command.TURBO -> R.string.runtime_command_turbo
            Command.BOOST -> R.string.runtime_command_boost
            Command.COOL -> R.string.runtime_command_cool
            Command.WARM -> R.string.runtime_command_warm
            Command.RETIME -> R.string.runtime_command_retime
            Command.RETRY_RETIME -> R.string.runtime_command_retry_retime
            Command.REAPPLY -> R.string.runtime_command_reapply
            Command.SNOOZE_WARM -> R.string.runtime_command_snooze_warm
            Command.SNOOZE_COOL -> R.string.runtime_command_snooze_cool
            Command.EXTEND_WARM -> R.string.runtime_command_extend_warm
            Command.EXTEND_COOL -> R.string.runtime_command_extend_cool
            Command.RESUME -> R.string.runtime_command_resume
            Command.STOP_TRACKING -> R.string.runtime_command_stop_tracking
            Command.KEEP_TRACKING -> R.string.runtime_command_keep_tracking
            Command.CHECK_BEDJET -> R.string.runtime_command_check_bedjet
            Command.TEMPORARY -> R.string.runtime_command_temporary
        })
    }
}

/** Explicit grey taps retain the normal retry budget. Automatic reads get one radio attempt. */
enum class WidgetReadSource { SCHEDULED, NEARBY, TAP }

/** How a background widget read went. Only [NOT_REACHED] counts towards reading less often. */
enum class WidgetRead {
    /** A fresh report arrived. */
    READ,
    /** Another holder, demo, a release for another phone or a busy owner: nothing was tried. */
    STEPPED_ASIDE,
    /** The BedJet did not answer in time: out of range, off, or Bluetooth unavailable. */
    NOT_REACHED,
}
