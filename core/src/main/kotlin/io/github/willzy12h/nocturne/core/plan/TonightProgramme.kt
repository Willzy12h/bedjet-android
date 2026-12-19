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

/** A constant-temperature middle can collapse several identical rows when the wake moves.
 * Match contiguous output runs, keeping a separate timed interval for each edited row.
 * Never guess which row to change when a run disappears, or change the output already in use. */
private fun Plan.retimeFanRuns(previous: Plan, at: ZonedDateTime, limits: ProfileLimits): List<PlannedStep> {
    val old = previous.steps.filter { it.block == Block.MIDDLE && it.endsAt.isAfter(at) }
    val fresh = steps.filter { it.block == Block.MIDDLE }
    fun refuse(): Nothing = throw PlanException("This time would change an edited step. Keep the current wake or review the programme.")
    fun PlannedStep.output() = (fanSource ?: withoutQuiet().step).let { Triple(it.mode, it.temperature, it.fanStep) }
    if (old.isEmpty()) return fresh
    if (!at.isBefore(old.first().startsAt) && old.first().output() != fresh.firstOrNull()?.output()) refuse()
    if (old.none { it.fanSource != null }) return fresh

    val pending = old.toMutableList()
    val rebuilt = mutableListOf<PlannedStep>()
    for ((i, row) in fresh.withIndex()) {
        val count = pending.takeWhile { it.output() == row.output() }.size
        if (count == 0) refuse()
        // The compiler may still need several identical rows for this run.
        val following = fresh.drop(i + 1).takeWhile { it.output() == row.output() }.size
        val consumed = if (following == 0) count else 1
        val sources = pending.take(consumed)
        pending.subList(0, consumed).clear()
        val pieces = if (sources.any { it.fanSource != null }) sources.size else 1
        if (pieces > row.minutes) refuse()
        var cursor = row.startsAt
        repeat(pieces) { part ->
            val duration = row.minutes / pieces + if (part >= pieces - row.minutes % pieces) 1 else 0
            val step = if (part == pieces - 1 && row.step.endsAtClockTime) row.step else
                row.step.copy(hours = duration / 60, minutes = duration % 60, endsAtClockTime = false)
            val replacement = row.copy(step = step, startsAt = cursor, minutes = duration)
            rebuilt += replacement.carryControls(sources[part], limits)
            cursor = cursor.plusMinutes(duration.toLong())
        }
    }
    if (pending.any { it.fanSource != null }) refuse()
    return rebuilt
}

private fun PlannedStep.carryControls(previous: PlannedStep, limits: ProfileLimits): PlannedStep {
    val source = previous.fanSource ?: return this
    if (step.mode != source.mode) throw PlanException("An edited step no longer has the same mode.")
    val base = previous.withoutQuiet()
    val temp = (base.skippedControls ?: base.step).temperature.takeIf { source.mode.usesTemperature }
    return withStageValues(base.fanPercent, temp, limits).copy(skippedControls = base.skippedControls)
}

/** Resolve other edits by phase and position. Wake-up is trimmed from its front. */
internal fun Plan.carryEdits(previous: Plan, at: ZonedDateTime, limits: ProfileLimits, fanRuns: Boolean): Plan {
    val left = previous.steps.filter { it.endsAt.isAfter(at) && it.block != Block.TEMPORARY }
    val regroup = fanRuns && previous.steps.any { it.fanSource != null }
    val result = if (regroup) {
        val middle = retimeFanRuns(previous, at, limits)
        (steps.takeWhile { it.block == Block.START } + middle +
            steps.filter { it.block == Block.WAKE || it.block == Block.AFTER_WAKE }).toMutableList()
    } else steps.toMutableList()
    if (result.size > io.github.willzy12h.nocturne.core.protocol.Limits.STEPS_PER_PROGRAM)
        throw PlanException("Keeping the edited steps would exceed the BedJet programme limit.")
    for ((block, rows) in left.groupBy { it.block }) {
        if (block == Block.MIDDLE && regroup || rows.none { it.fanSource != null }) continue
        val slots = result.indices.filter { result[it].block == block }
        for ((index, old) in rows.withIndex()) {
            if (old.fanSource == null) continue
            val position = if (block == Block.WAKE) index + slots.size - rows.size else index
            val slot = slots.getOrNull(position)
            if (slot == null || (block == Block.MIDDLE && slots.size != rows.size))
                throw PlanException("This time would change an edited step. Keep the current wake or review the programme.")
            result[slot] = result[slot].carryControls(old, limits)
        }
    }
    val removed = previous.steps.indexOfFirst { it.endsAt.isAfter(at) }.coerceAtLeast(0)
    return copy(steps = result, firstStageNumber = (previous.firstStageNumber + removed).coerceAtMost(32))
        .withQuietLimit(previous.quietLimit, limits)
}

/** An identical neighbouring step is not a change in airflow, even across a block
 * boundary. Ignore the placeholder temperature and fan bits in an unpowered step. */
fun Plan.nextOutputIndex(index: Int): Int? {
    val row = steps.getOrNull(index) ?: return null
    return (index + 1..steps.lastIndex).firstOrNull { other ->
        val next = steps[other]
        row.step.mode != next.step.mode ||
            row.step.mode.usesFan && row.fanPercent != next.fanPercent ||
            row.step.mode.usesTemperature && row.targetTemperature != next.targetTemperature
    }
}
