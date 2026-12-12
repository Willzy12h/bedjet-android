package io.github.willzy12h.nocturne.core.night

import io.github.willzy12h.nocturne.core.link.SourcedStatus
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.plan.PlanException
import io.github.willzy12h.nocturne.core.plan.withStageValues
import io.github.willzy12h.nocturne.core.protocol.CommandSafety
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.ProgramStep
import io.github.willzy12h.nocturne.core.protocol.StoredProgram
import java.time.Duration
import java.time.ZonedDateTime
import java.util.UUID

/** Immutable submission against the programme and the exact row the person saw. */
data class StageFanChange(val expected: NightIdentity, val deviceId: String, val activeIndex: Int, val values: Map<Int, Int>,
    val temperatures: Map<Int, Int> = emptyMap()) {
    fun matches(plan: Plan, report: DeviceStatus, now: ZonedDateTime): Boolean {
        val (index, entry) = plan.stepAt(now) ?: return false
        val step = entry.step
        val timeDifference = Duration.between(now, entry.endsAt).seconds - report.remainingSeconds
        // Both clocks run to minute precision. A manual timer change can otherwise leave the
        // same mode, fan, temperature and step number on screen while replacing the run's end.
        return timeDifference in -90L..90L && index == activeIndex && report.extra?.programStep == index + 1 && report.mode == step.mode &&
            (!step.mode.usesTemperature || report.targetTemperature == step.temperature) &&
            (!step.mode.usesFan || report.fanStep == step.fanStep)
    }

    /** Only the explicit progress reset on the very same pre-START receipt may lack its step number. */
    fun stillMatches(plan: Plan, latest: SourcedStatus?, beforePrepare: SourcedStatus?, now: ZonedDateTime): Boolean {
        if (latest == null || !latest.isFrom(deviceId)) return false
        if (latest.status.extra != null) return matches(plan, latest.status, now) &&
            (latest.progressReceiptOrder == latest.receiptOrder ||
                (beforePrepare != null && latest.progressReceiptOrder == beforePrepare.progressReceiptOrder))
        return beforePrepare != null && latest.receiptOrder == beforePrepare.receiptOrder &&
            latest.status == beforePrepare.status.copy(extra = null) && matches(plan, beforePrepare.status, now)
    }

    fun prepare(night: ActiveNight, now: ZonedDateTime, report: DeviceStatus): Preparation {
        if (night.identity != expected || deviceId != night.deviceId) return Preparation.Stale(expected, night.identity)
        val plan = night.applied.plan()
        val profile = night.profile
        if (night.confidence != Confidence.CONFIRMED || night.pending != null || night.trackingManual ||
            night.actualEnd != null || night.temporary != null || night.isTestRun || plan == null || profile == null ||
            night.applied.programSteps.size != plan.steps.size || !matches(plan, report, now))
            return Preparation.Refused("Waiting for a matching BedJet programme report.")
        val indices = values.keys + temperatures.keys
        if (indices.isEmpty() || indices.any { it !in activeIndex..plan.steps.lastIndex })
            return Preparation.Refused("That step has already ended or changed.")
        val active = plan.steps[activeIndex]
        // The BedJet accepts whole minutes. Preserve the programme's original minute alignment
        // and pin the end of the current step to its device-clock minute before restarting.
        val elapsed = Duration.between(active.startsAt, now).toMinutes()
        val start = active.startsAt.plusMinutes(elapsed)
        val deadline = minOf(active.endsAt.minusMinutes(1), now.plusSeconds(45))
        if (!deadline.isAfter(now)) return Preparation.Refused("This step is too close to ending.")
        return try {
            val suffix = plan.steps.drop(activeIndex).mapIndexed { offset, entry ->
                val remaining = if (offset == 0) entry.copy(startsAt = start, minutes = entry.minutes - elapsed.toInt()) else entry
                val timed = if (offset == 0 || entry.step.endsAtClockTime) {
                    val clock = start.toLocalTime().plusMinutes(Duration.between(start, entry.endsAt).toMinutes())
                    remaining.copy(step = remaining.step.copy(hours = clock.hour, minutes = clock.minute, endsAtClockTime = true))
                } else remaining
                timed.withStageValues(values[activeIndex + offset], temperatures[activeIndex + offset], profile.limits)
            }
            if (night.isQuickPreset || night.isNap) {
                if (suffix.any { it.step.mode == Mode.TURBO && it.step.fanStep != 19 })
                    return Preparation.Refused("Turbo uses 100% fan in this programme.")
                // These editors limit adjacent, identical Heat runs as a whole. Include the played
                // prefix even when the changed row is in the future. Earlier rewritten prefixes
                // with unavailable control history are conservatively counted towards the cutoff.
                var prior: ProgramStep? = plan.steps.first().step
                var minutes = Duration.between(ZonedDateTime.parse(night.startedAt), plan.start).toMinutes().coerceAtLeast(0)
                fun fits(step: ProgramStep, duration: Long): Boolean {
                    if (prior?.let { it.mode == step.mode && it.fanStep == step.fanStep && it.temperature == step.temperature } != true)
                        minutes = 0
                    minutes += duration
                    prior = step
                    return step.mode !in setOf(Mode.HEAT, Mode.TURBO) || minutes <= step.longestMinutes
                }
                if (plan.steps.take(activeIndex).any { !fits(it.step, it.minutes.toLong()) } ||
                    !fits(active.step, elapsed) || suffix.any { !fits(it.step, it.minutes.toLong()) })
                    return Preparation.Refused("Shorten the uninterrupted heating run or choose another fan speed.")
            }
            val updated = Plan(start, plan.wake, suffix, plan.firstStageNumber + activeIndex)
            if (CommandSafety.programme(StoredProgram(profile.name, updated.programSteps), start.toLocalTime()) != null)
                return Preparation.Refused("Outside the limits for this programme.")
            val revision = night.revision + 1
            val intended = night.copy(revision = revision, applied = AppliedProgram.from(updated, revision))
            val request = PendingChange(UUID.randomUUID().toString(), ChangeKind.STAGE_FAN, null,
                now.toString(), deadline.toString(), expected)
            Preparation.Ready(PreparedChange(updated, intended, night, request))
        } catch (e: PlanException) { Preparation.Refused(e.message.orEmpty()) }
    }
}
