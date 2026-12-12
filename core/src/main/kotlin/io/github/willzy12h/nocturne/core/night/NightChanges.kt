package io.github.willzy12h.nocturne.core.night

import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.plan.NightDurationProblem
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.*
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.ZonedDateTime

sealed interface Preparation {
    data class Ready(val change: PreparedChange): Preparation
    data class Stale(val expected: NightIdentity?, val actual: NightIdentity?): Preparation
    /** [unchanged] identifies a harmless re-time no-op without comparing user-facing reason text. */
    data class Refused(val reason: String, val unchanged: Boolean = false,
        val durationProblem: NightDurationProblem? = null,
        val temporaryRefusal: TemporaryRefusal? = null): Preparation
}
/** The app maps these new reasons to its own string resources. */
enum class TemporaryRefusal {
    NOT_CONFIRMED, MANUAL, ENDED, MISSING_SNAPSHOT, INVALID_PRESET, PROFILE_LIMITS, TOO_CLOSE_TO_WAKE, TOO_MANY_STEPS,
}
/** No hardware work has happened. Persist [pendingNight] before executing this change. */
data class PreparedChange(val plan: Plan, val intended: ActiveNight, val previous: ActiveNight?, val request: PendingChange,
    val expectedCommand: Long? = null, val relativeNap: Boolean = false) {
    val startsNap: Boolean get() = (intended.isNap || intended.isQuickPreset) && request.kind == ChangeKind.START

    /** Record the transport START separately from the device-clock schedule, which stays fixed for an explicit wake. */
    fun confirmedAt(at: ZonedDateTime): ActiveNight {
        if (!startsNap) return intended
        if (!relativeNap) return intended.copy(startedAt = at.toString())
        val shift = Duration.between(plan.start, at)
        val actual = Plan(at, plan.wake.plus(shift), plan.steps.map { it.copy(startsAt = it.startsAt.plus(shift)) })
        return intended.copy(startedAt = at.toString(), wakeAt = actual.wake.toString(), endsAt = actual.end.toString(),
            wakeUpStart = actual.wakeUpStart.toString(), applied = AppliedProgram.from(actual, intended.revision))
    }

    fun matchesConfirmed(actual: ActiveNight): Boolean = actual == if (startsNap && actual.identity == intended.identity)
        confirmedAt(ZonedDateTime.parse(actual.startedAt)) else intended

    val pendingNight: ActiveNight get() = (previous ?: intended.copy(applied = AppliedProgram())).copy(
        confidence = Confidence.PENDING, pending = request.copy(intended = intended),
    )
}
sealed interface NightMutation {
    data class Applied(val plan: Plan, val night: ActiveNight): NightMutation {
        /** Idempotent append; the original steps remain the first revision for old readers. */
        fun recordRevision(record: NightRecord): NightRecord {
            // A fresh nap can start several seconds after its pre-write history row was persisted.
            val initial = if ((night.isNap || night.isQuickPreset) && night.applied.revision == 0) record.copy(
                startedAt = night.startedAt, steps = night.applied.steps, isNap = night.isNap, isQuickPreset = night.isQuickPreset) else record
            return initial.copy(
                revisions = initial.revisions.ifEmpty {
                    if (initial.steps.isEmpty()) emptyList() else listOf(AppliedProgram(initial.steps, initial.startedAt, initial.wakeAt))
                }.filterNot { it.revision == night.applied.revision } + night.applied,
                wakeAt = night.wakeAt, wakeFromAlarm = night.wakeFromAlarm,
            )
        }
    }
    data class Stale(val expected: NightIdentity?, val actual: NightIdentity?): NightMutation
    data class Refused(val reason: String): NightMutation
    /** [nothingWritten]: the failure came before any hardware write; [night] is then the one that was already there. */
    data class Failed(val night: ActiveNight, val cause: Exception, val nothingWritten: Boolean = false): NightMutation
}
object Eligibility {
    sealed interface Result
    data object Allowed: Result
    data class Stale(val expected: NightIdentity?, val actual: NightIdentity?): Result
    data class Refused(val reason: String): Result
    /** Call after acquiring the command lock and connection, immediately before a write. */
    fun check(night: ActiveNight?, now: ZonedDateTime, request: PendingChange): Result {
        if (night?.identity != request.expected) return Stale(request.expected, night?.identity)
        if (!now.isBefore(ZonedDateTime.parse(request.deadline))) return Refused("This request has expired.")
        if (request.kind == ChangeKind.STAGE_FAN && (night == null || night.actualEnd != null ||
                night.confidence != Confidence.CONFIRMED || night.pending != null || night.trackingManual || night.temporary != null))
            return Refused("Waiting for a matching BedJet programme report.")
        if (request.kind == ChangeKind.RETIME || request.kind == ChangeKind.REAPPLY || request.kind == ChangeKind.TEMPORARY) {
            if (night == null || night.actualEnd != null) return Refused("This night has ended.")
            if (!now.isBefore(ZonedDateTime.parse(night.wakeUpStart))) return Refused("Tonight's wake-up has already started.")
            val legacyFallback = night.profile == null && night.applied.steps.isEmpty() && night.pending == null
            if ((night.confidence == Confidence.UNKNOWN && !legacyFallback) || night.confidence == Confidence.FAILED) {
                return Refused("The BedJet programme must be checked before changing this night.")
            }
            if (request.kind == ChangeKind.TEMPORARY && (night.confidence != Confidence.CONFIRMED || night.pending != null || night.trackingManual))
                return Refused("The BedJet programme must be checked before changing this night.")
        }
        return Allowed
    }
}
@Serializable data class ResumeOffer(val night: ActiveNight, val remaining: List<RecordedStep>, val stoppedAt: String,
    val expiresAt: String, val commandVersion: Long)
data class LocalTransition(val night: ActiveNight, val event: HistoryEvent, val resumeOffer: ResumeOffer?) {
    fun settingsAfter(settings: Settings): Settings = if (night.isTestRun || night.isNap || night.isQuickPreset) settings else settings.clearWakeOverride()
}
/** Local only: callers persist this transition and the offer under the same command lock. */
fun stopTracking(night: ActiveNight, reason: String, at: ZonedDateTime, commandVersion: Long = 0): LocalTransition {
    val underlying = night.temporary?.base?.plan()?.let { base -> night.copy(applied = night.temporary.base,
        temporary = null, wakeUpStart = base.wakeUpStart.toString(), endsAt = base.end.toString()) } ?: night
    val remaining = underlying.applied.steps.mapNotNull { s ->
        val start = ZonedDateTime.parse(s.startsAt)
        val end = start.plusMinutes(s.minutes.toLong())
        when {
            !end.isAfter(at) -> null
            s.mode == Mode.TURBO && !start.isAfter(at) -> null
            start.isBefore(at) -> {
                // Steps use whole minutes. Drop only complete elapsed minutes so the
                // stored end still meets the next step, even for a mid-minute stop.
                val elapsed = Duration.between(start, at).toMinutes()
                s.copy(startsAt = start.plusMinutes(elapsed).toString(), minutes = s.minutes - elapsed.toInt())
            }
            else -> s
        }
    }.filter { it.minutes > 0 }
    val offer = if (!night.isTestRun && !night.isQuickPreset && !underlying.hasClockTimedNap && night.profile != null && at.isBefore(ZonedDateTime.parse(night.wakeAt))) {
        ResumeOffer(underlying, remaining, at.toString(), at.plusMinutes(15).toString(), commandVersion)
    } else null
    return LocalTransition(night.copy(actualEnd = at.toString(), pending = null), HistoryEvent(at.toString(), EventKind.STOPPED, reason), offer)
}
fun expire(night: ActiveNight, at: ZonedDateTime): LocalTransition? {
    if (night.actualEnd != null || at.isBefore(ZonedDateTime.parse(night.endsAt))) return null
    return LocalTransition(night.copy(actualEnd = at.toString(), pending = null), HistoryEvent(at.toString(), EventKind.ENDED, "Night ended"), null)
}
