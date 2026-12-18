package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.protocol.Mode
import java.time.Duration
import java.time.ZonedDateTime

val PlannedStep.fanPercent: Int get() = if (step.mode.usesFan) (step.fanStep + 1) * 5 else 0
val PlannedStep.targetTemperature: Int? get() = step.temperature.takeIf { step.mode.usesTemperature }
val PlannedStep.restorePercent: Int? get() = (skippedControls ?: fanSource)?.takeIf {
    step.mode == Mode.WAIT && it.mode.usesFan
}?.let { (it.fanStep + 1) * 5 }

internal fun PlannedStep.withoutQuiet(): PlannedStep {
    val speed = beforeQuiet ?: return this
    if (!step.mode.usesFan || speed !in 5..100 || speed % 5 != 0) throw PlanException("Check the original fan setting.")
    return copy(step = step.copy(fanStep = speed / 5 - 1), beforeQuiet = null)
}

/** Quiet is a reversible ceiling on this schedule, never an edit of the saved profile. */
fun Plan.withQuietLimit(limit: Int?, limits: ProfileLimits): Plan {
    if (limit != null && (limit !in 5..100 || limit % 5 != 0 || limit !in limits.minFan..limits.maxFan))
        throw PlanException("Choose a Quiet limit within this profile’s fan range.")
    if (limit == null && quietLimit == null && steps.none { it.beforeQuiet != null }) return this
    val rows = steps.mapIndexed { index, original ->
        val raw = original.withoutQuiet()
        if (!raw.step.mode.usesFan || !raw.startsAt.isBefore(wake) || raw.block == Block.AFTER_WAKE) return@mapIndexed raw
        val speed = raw.fanPercent
        val next = if (limit == null || speed <= limit) raw else
            raw.copy(step = raw.step.copy(fanStep = limit / 5 - 1), beforeQuiet = speed)
        if (next.minutes > next.step.longestMinutes || !next.step.fitsUnitLimits ||
            next.fanPercent !in limits.minFan..limits.maxFan)
            throw PlanException("Step ${firstStageNumber + index} would exceed its timer. Choose another fan limit.")
        next
    }
    return copy(steps = rows, quietLimit = limit)
}

/** A rehearsal reads the same compiled steps the writer consumes. The end is exclusive. */
data class ProgrammeMoment(val at: ZonedDateTime, val number: Int?, val row: PlannedStep?, val nextAir: ZonedDateTime?)
fun Plan.moment(at: ZonedDateTime): ProgrammeMoment {
    val active = stepAt(at)
    val next = if (active?.second?.step?.mode == Mode.WAIT)
        steps.drop(active.first + 1).firstOrNull { it.step.mode.usesFan }?.startsAt else null
    return ProgrammeMoment(at, active?.let { firstStageNumber + it.first }, active?.second, next)
}

/** Only restore controls for a genuine clipped interval, never a gap left by an interrupted Turbo. */
internal fun Plan.recoverMetadata(original: Plan): Plan {
    if (!wake.isEqual(original.wake)) return this
    val rows = steps.map { current ->
        val previous = original.steps.singleOrNull { old ->
            old.block == current.block && old.step.mode == current.step.mode &&
                !current.startsAt.isBefore(old.startsAt) && current.endsAt.isEqual(old.endsAt) &&
                (!old.step.mode.usesFan || old.step.fanStep == current.step.fanStep) &&
                (!old.step.mode.usesTemperature || old.step.temperature == current.step.temperature)
        } ?: return@map current
        val source = previous.fanSource
        if (source != null && (!source.mode.usesFan || !source.fitsUnitLimits ||
                (source.mode == Mode.TURBO && current.step.mode == Mode.WAIT && current.startsAt.isAfter(previous.startsAt))))
            return@map current
        current.copy(fanSource = source, beforeQuiet = previous.beforeQuiet, skippedControls = previous.skippedControls)
    }
    return copy(steps = rows, quietLimit = original.quietLimit)
}

val Plan.durationMinutes: Int get() = Duration.between(start, end).toMinutes().toInt()

/** Carry actual edits by phase and position. Wake-up is trimmed from its front.
 * A split or merged phase has no safe positional match, so leave the current run intact. */
internal fun Plan.carryEdits(previous: Plan, at: ZonedDateTime, limits: ProfileLimits): Plan {
    val left = previous.steps.filter { it.endsAt.isAfter(at) && it.block != Block.TEMPORARY }
    val result = steps.toMutableList()
    for ((block, rows) in left.groupBy { it.block }) {
        if (rows.none { it.fanSource != null }) continue
        val slots = result.indices.filter { result[it].block == block }
        for ((index, old) in rows.withIndex()) {
            val source = old.fanSource ?: continue
            val position = if (block == Block.WAKE) index + slots.size - rows.size else index
            val slot = slots.getOrNull(position)
            if (slot == null || (block == Block.MIDDLE && slots.size != rows.size) ||
                result[slot].step.mode != source.mode)
                throw PlanException("This time would change an edited step. Keep the current wake or review the programme.")
            val base = old.withoutQuiet()
            val temp = (base.skippedControls ?: base.step).temperature.takeIf { source.mode.usesTemperature && source.mode != Mode.TURBO }
            result[slot] = result[slot].withStageValues(base.fanPercent, temp, limits)
                .copy(skippedControls = old.skippedControls)
        }
    }
    val removed = previous.steps.indexOfFirst { it.endsAt.isAfter(at) }.coerceAtLeast(0)
    return copy(steps = result, firstStageNumber = (previous.firstStageNumber + removed).coerceAtMost(32))
        .withQuietLimit(previous.quietLimit, limits)
}
