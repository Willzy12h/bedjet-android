package io.github.willzy12h.nocturne.core.night

import io.github.willzy12h.nocturne.core.plan.*
import io.github.willzy12h.nocturne.core.protocol.ProgramStep
import io.github.willzy12h.nocturne.core.store.Migrations
import io.github.willzy12h.nocturne.core.store.RecordedStep
import kotlinx.serialization.Serializable
import java.time.ZonedDateTime

@Serializable enum class WakeOrigin { ALARM, PROFILE_DEFAULT, OVERRIDE, AUTO_START }
@Serializable enum class Confidence { CONFIRMED, PENDING, FAILED, UNKNOWN }
@Serializable enum class ChangeKind { START, RETIME, REAPPLY, RESUME, STOP, MANUAL, TEMPORARY, STAGE_FAN }
@Serializable data class NightIdentity(val nightId: String, val revision: Int)
@Serializable data class PendingChange(
    val requestId: String, val kind: ChangeKind, val requestedWake: String?,
    val requestedAt: String, val deadline: String, val expected: NightIdentity? = null,
    /** Complete immutable intention; never rebuilt from a subsequently edited live profile. */
    val intended: ActiveNight? = null,
)

/** One confirmed write, including the clock-time flags actually sent to the unit. */
@Serializable data class AppliedProgram(
    val steps: List<RecordedStep> = emptyList(),
    val start: String = "", val wake: String = "", val revision: Int = 0,
    val programSteps: List<ProgramStep> = emptyList(),
    val fanSources: Map<Int, ProgramStep> = emptyMap(),
    val firstStageNumber: Int = 1,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val quietLimit: Int? = null,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val beforeQuiet: Map<Int, Int> = emptyMap(),
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val skippedControls: Map<Int, ProgramStep> = emptyMap(),
) {
    fun plan(): Plan? {
        if (start.isEmpty() || wake.isEmpty()) return null
        return Plan(ZonedDateTime.parse(start), ZonedDateTime.parse(wake), steps.mapIndexed { i, s ->
            PlannedStep(s.block, programSteps.getOrNull(i) ?: ProgramStep(s.mode, s.fanPercent / 5 - 1,
                s.temperature, s.minutes / 60, s.minutes % 60), ZonedDateTime.parse(s.startsAt), s.minutes, fanSources[i], beforeQuiet[i], skippedControls[i])
        }, firstStageNumber, quietLimit)
    }
    companion object {
        fun from(plan: Plan, revision: Int = 0) = AppliedProgram(plan.steps.map {
            RecordedStep(it.block, it.step.mode, it.step.temperature, (it.step.fanStep + 1) * 5, it.startsAt.toString(), it.minutes)
        }, plan.start.toString(), plan.wake.toString(), revision, plan.programSteps,
            plan.steps.mapIndexedNotNull { i, s -> s.fanSource?.let { i to it } }.toMap(), plan.firstStageNumber,
            plan.quietLimit, plan.steps.mapIndexedNotNull { i, s -> s.beforeQuiet?.let { i to it } }.toMap(),
            plan.steps.mapIndexedNotNull { i, s -> s.skippedControls?.let { i to it } }.toMap())
    }
}

/** The underlying night and the absolute temporary interval, independent of any later profile edits. */
@Serializable data class TemporaryOverride(
    val base: AppliedProgram,
    val steps: List<RecordedStep>,
    val until: String,
)

/** v1 JSON remains readable. Missing snapshots are explicitly marked as a live-profile fallback. */
@Serializable data class ActiveNight(
    val recordId: String, val profileId: String, val startedAt: String, val wakeAt: String,
    val wakeFromAlarm: Boolean, val slot: Int, val wakeUpStart: String, val endsAt: String,
    val deviceId: String = Migrations.UNKNOWN_DEVICE,
    val profile: Profile? = null,
    val wakeOrigin: WakeOrigin = if (wakeFromAlarm) WakeOrigin.ALARM else WakeOrigin.PROFILE_DEFAULT,
    val revision: Int = 0,
    val applied: AppliedProgram = AppliedProgram(),
    val confidence: Confidence = Confidence.UNKNOWN,
    val pending: PendingChange? = null,
    val actualEnd: String? = null,
    val trackingManual: Boolean = false,
    /** Explicit short equipment test; never a real sleep session. */
    val isTestRun: Boolean = false,
    val temporary: TemporaryOverride? = null,
    /** The night length, in minutes, an auto-start agreed when 1.1.0-beta.3 and beta.4 measured alarms from bedtime.
     * Only nights saved by those versions carry it, and it is still read so a night running across the upgrade keeps
     * its window (see AlarmPolicy.earliest). Null for every other night. */
    val shortAlarmNightMinutes: Int? = null,
    val isNap: Boolean = false,
    val isQuickPreset: Boolean = false,
    val wakeLocked: Boolean = false,
    /** A scheduled run keeps its consent even if tomorrow’s schedule is edited. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val autoFollowAlarm: Boolean? = null,
) {
    val identity: NightIdentity get() = NightIdentity(recordId, revision)
    /** Resume rebuilds remaining steps as durations. A nap that depends on a fixed clock must retain its wake. */
    val hasClockTimedNap: Boolean get() = isNap && (temporary?.base ?: applied).programSteps.any { it.endsAtClockTime }
    val usesLiveProfileFallback: Boolean get() = profile == null
    /** A kept, freshly checked manual run has a captured end. UNKNOWN adjustments retain only an old timestamp. */
    val hasPlannedManualEnd: Boolean get() = trackingManual && confidence == Confidence.CONFIRMED
    fun activePlan(liveProfile: Profile? = null): Plan? = applied.plan() ?: (profile ?: liveProfile)?.let {
        PlanCompiler.compile(it, ZonedDateTime.parse(startedAt), ZonedDateTime.parse(wakeAt))
    }
}
