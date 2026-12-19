package io.github.willzy12h.nocturne.core.night

import io.github.willzy12h.nocturne.core.link.SourcedStatus
import io.github.willzy12h.nocturne.core.link.ReportProgress
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.core.plan.recoverMetadata
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.plan.PlanException
import io.github.willzy12h.nocturne.core.plan.withStageValues
import io.github.willzy12h.nocturne.core.plan.withQuietLimit
import io.github.willzy12h.nocturne.core.plan.withoutQuiet
import io.github.willzy12h.nocturne.core.protocol.CommandSafety
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.plan.HeatingRun
import io.github.willzy12h.nocturne.core.protocol.StoredProgram
import java.time.Duration
import java.time.ZonedDateTime
import java.util.UUID

/** Immutable submission against the programme and the exact row the person saw. */
data class StageFanChange(val expected: NightIdentity, val deviceId: String, val activeIndex: Int, val values: Map<Int, Int>,
    val temperatures: Map<Int, Int> = emptyMap(),
    /** null keeps the current limit, 0 removes it. */
    val changeQuiet: Int? = null) {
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

    /** A temporary prefix is already on the unit. Prove its return before unlocking a later edit.
     * The caller holds the command lock and checks the same ready session on both sides of the read. */
    fun afterReturn(night: ActiveNight, at: ZonedDateTime, report: SourcedStatus, after: Long): ActiveNight? {
        val temporary = night.temporary ?: return night
        if (night.identity != expected || night.deviceId != deviceId || night.actualEnd != null ||
            night.trackingManual || night.pending != null || night.confidence != Confidence.CONFIRMED || night.isTestRun ||
            at.isBefore(ZonedDateTime.parse(temporary.until)) || (report.source == null && !DeviceId.isDemo(deviceId)) ||
            !ReportProgress.FRESH_PROGRESS.accepts(report, deviceId, after)) return null
        val plan = night.applied.plan() ?: return null
        val base = temporary.base.plan() ?: return null
        if (plan.steps.size != night.applied.programSteps.size || base.steps.size != temporary.base.programSteps.size ||
            plan.steps.getOrNull(activeIndex)?.block == Block.TEMPORARY || !matches(plan, report.status, at)) return null
        return night.copy(temporary = null, applied = AppliedProgram.from(plan.recoverMetadata(base), night.applied.revision))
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
        if (changeQuiet != null && (night.isNap || night.isQuickPreset || !now.isBefore(plan.wake)))
            return Preparation.Refused("Quiet is only available before this night’s wake.")
        if ((indices.isEmpty() && changeQuiet == null) || indices.any { it !in activeIndex..plan.steps.lastIndex })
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
                timed.withoutQuiet().withStageValues(values[activeIndex + offset], temperatures[activeIndex + offset], profile.limits)
            }
            if (night.isQuickPreset || night.isNap) {
                // An inherited Turbo can have a lower profile ceiling. Preserve the exact
                // compiled output, with no option to start a different Turbo on this path.
                suffix.forEachIndexed { i, entry ->
                    if (entry.step.mode == Mode.TURBO) {
                        val old = plan.steps[activeIndex + i]
                        val source = if (old.step.mode == Mode.WAIT) old.fanSource else old.step
                        if (source?.mode != Mode.TURBO || entry.step.fanStep != source.fanStep ||
                            entry.step.temperature != source.temperature || (night.isQuickPreset && source.fanStep != 19))
                            return Preparation.Refused("Keep the original Turbo setting or skip this step.")
                    }
                }
                val heat = HeatingRun()
                // A previous rewrite may have removed some played steps. Count that time
                // against the first known output. A zero-length slice cannot break a run.
                heat.append(plan.steps.first().step, Duration.between(ZonedDateTime.parse(night.startedAt), plan.start).toMinutes())
                plan.steps.take(activeIndex).forEach { heat.append(it.step, it.minutes.toLong()) }
                heat.append(active.step, elapsed)
                for (entry in suffix) heat.append(entry.step, entry.minutes.toLong())?.let { return Preparation.Refused(it) }
            }
            val cap = (changeQuiet ?: plan.quietLimit)?.takeUnless { it == 0 }
            val updated = Plan(start, plan.wake, suffix, plan.firstStageNumber + activeIndex)
                .withQuietLimit(cap, profile.limits)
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

/** A reset is one normal, guarded rewrite. The currently applied plan owns the baseline,
 * including its revised alarm and all timing. Never rebuild the night from the library. */
fun ActiveNight.restoreStages(current: Int, selected: Int? = null): StageFanChange? {
    if (isTestRun || trackingManual || temporary != null || pending != null || confidence != Confidence.CONFIRMED ||
        actualEnd != null || (selected == null && (isNap || isQuickPreset))) return null
    val programme = applied.plan() ?: return null
    val rows = programme.steps
    if (current !in rows.indices) return null
    val fans = mutableMapOf<Int, Int>()
    val targets = mutableMapOf<Int, Int>()
    for (i in current..rows.lastIndex) {
        if (selected != null && selected != i) continue
        val source = rows[i].fanSource?.takeIf { it.mode.usesFan } ?: continue
        fans[i] = (source.fanStep + 1) * 5
        if (source.mode.usesTemperature) targets[i] = source.temperature
    }
    // Earlier drafts could contain a temporary ceiling. A whole-programme reset
    // removes it, but restoring one step must never alter a different step.
    val clearLimit = selected == null && programme.quietLimit != null && rows[current].startsAt.isBefore(programme.wake)
    if (fans.isEmpty() && !clearLimit) return null
    return StageFanChange(identity, deviceId, current, fans, targets, changeQuiet = 0.takeIf { clearLimit })
}
