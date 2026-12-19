package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.protocol.Limits
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.ProgramStep
import java.time.Duration
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/** Turns a profile and a wake time into the steps the BedJet runs, following the unit's limits. */
object PlanCompiler {
    /** Shortest last Middle step that ends at a clock time rather than after a duration. */
    const val MIN_CLOCK_TIME_STEP = 10

    /**
     * Compiles a night from [start] to [wake]. Wake-up keeps priority over Start, and Start over Middle, when the
     * night is too short for all of them. The BedJet's clock is set when the program starts, so the last Middle step
     * ends at the wake-up start measured on that clock.
     */
    fun compile(profile: Profile, startAt: ZonedDateTime, wake: ZonedDateTime): Plan =
        compileRemaining(profile, startAt, wake, Limits.TURBO_MINUTES)

    private fun compileRemaining(profile: Profile, startAt: ZonedDateTime, wake: ZonedDateTime, turboLeft: Int): Plan {
        if (Duration.between(startAt, wake) > WakeResolver.MAX_NIGHT) {
            throw NightDurationException(NightDurationProblem.TOO_LONG)
        }
        (profile.start + profile.wake + profile.afterWake).forEach { temperatureFor(it.mode, it.temperature, profile.limits) }
        temperatureFor(profile.middle.mode, profile.middle.tempStart, profile.limits)
        // The BedJet's clock is set to the minute, so the plan starts on that minute too.
        val start = startAt.truncatedTo(ChronoUnit.MINUTES)
        // Real minutes, not wall-clock minutes: a night across a clock change is an hour longer or shorter.
        val available = maxOf(0, Duration.between(start, wake).toMinutes().toInt())
        val wakePhases = trimFront(profile.wake, available)
        val startPhases = trimEnd(profile.start, available - wakePhases.sumOf { it.minutes })
        val middleMinutes = available - wakePhases.sumOf { it.minutes } - startPhases.sumOf { it.minutes }

        val blocks = buildList {
            startPhases.forEach { add(Block.START to it) }
            ramp(profile.middle, middleMinutes, profile.limits, profile.turboChain, turboLeft).forEach { add(Block.MIDDLE to it) }
            wakePhases.forEach { add(Block.WAKE to it) }
            profile.afterWake.forEach { add(Block.AFTER_WAKE to it) }
        }

        var elapsed = 0
        val steps = mutableListOf<PlannedStep>()
        for ((block, phase) in blocks) {
            for (step in phaseSteps(phase, profile.limits, profile.turboChain)) {
                steps += PlannedStep(block, step, start.plusMinutes(elapsed.toLong()), step.durationMinutes)
                elapsed += step.durationMinutes
            }
        }

        val lastMiddle = steps.indexOfLast { it.block == Block.MIDDLE }
        // A short last step could already be past its clock-time end by the time it begins (writing the night takes a
        // while), and the BedJet would then wait for that time tomorrow. Those run by duration instead.
        if (lastMiddle >= 0 && steps[lastMiddle].minutes >= MIN_CLOCK_TIME_STEP) {
            val planned = steps[lastMiddle]
            val endOnBedJetClock = start.toLocalTime().plusMinutes(Duration.between(start, planned.endsAt).toMinutes())
            steps[lastMiddle] = planned.copy(
                step = planned.step.copy(hours = endOnBedJetClock.hour, minutes = endOnBedJetClock.minute, endsAtClockTime = true),
            )
        }

        if (steps.size > Limits.STEPS_PER_PROGRAM) {
            throw PlanException(
                "This night needs ${steps.size} BedJet steps but the BedJet holds ${Limits.STEPS_PER_PROGRAM}. " +
                    "Remove some steps, use fewer temperature changes through the night, or shorten the Heat steps.",
            )
        }
        return Plan(start, wake, steps)
    }

    /**
     * Recompiles the rest of a running night for a new wake time, from [now]. Returns null once the wake-up has
     * begun, because by then the person is waking and the plan is left alone.
     */
    fun replan(profile: Profile, plan: Plan, now: ZonedDateTime, newWake: ZonedDateTime): Plan? {
        if (!now.isBefore(plan.wakeUpStart)) return null
        // What is left of Start carries on, a running Turbo included: it keeps only the minutes it had left, so it
        // never runs longer than first planned.
        val at = now.truncatedTo(ChronoUnit.MINUTES)
        val original = plan.copy(steps = plan.steps.map { s ->
            s.withoutQuiet().let { it.copy(step = it.fanSource ?: it.step) }
        })
        val remainingStart = original.steps.filter { it.block == Block.START && it.endsAt.isAfter(at) }.map { s ->
            Phase(s.step.mode, s.step.temperature, fanPercentOf(s.step),
                Duration.between(maxOf(s.startsAt, at), s.endsAt).toMinutes().toInt())
        }.filter { it.minutes > 0 }
        val middle = original.steps.filter { it.block == Block.MIDDLE }
        val left = if (profile.middle.mode != Mode.TURBO || middle.isEmpty() || at.isBefore(middle.first().startsAt))
            Limits.TURBO_MINUTES else middle.takeWhile { it.step.mode == Mode.TURBO }.sumOf { s ->
                Duration.between(maxOf(s.startsAt, at), s.endsAt).toMinutes().toInt().coerceAtLeast(0)
            }.coerceAtMost(Limits.TURBO_MINUTES)
        val compiled = compileRemaining(profile.copy(start = remainingStart,
            middle = continuedMiddle(profile, original, at)), now, newWake, left)
        // The write guard needs strictly more than ten minutes for a clock anchor.
        // At the exact boundary use a duration, just as for a shorter remaining middle.
        val timed = compiled.steps.indexOfFirst { it.step.endsAtClockTime }
        val ready = if (timed >= 0 && !now.isBefore(compiled.steps[timed].endsAt.minusMinutes(MIN_CLOCK_TIME_STEP.toLong()))) {
            compiled.copy(steps = compiled.steps.mapIndexed { index, row ->
                if (index != timed) row else row.copy(step = row.step.copy(hours = row.minutes / 60,
                    minutes = row.minutes % 60, endsAtClockTime = false))
            })
        } else compiled
        return ready.carryEdits(plan, at, profile.limits,
            fanRuns = profile.middle.quietFan != null && profile.middle.tempStart == profile.middle.tempEnd)
    }

    /**
     * The Middle as it goes on from [now]: a Middle under way keeps its current temperature and fan, finishes what is
     * left of a Quiet settle, and ramps on to the same end values over the ramp steps it has left, rather than
     * starting the ramp again.
     */
    private fun continuedMiddle(profile: Profile, plan: Plan, now: ZonedDateTime): Middle {
        val middle = profile.middle
        val steps = plan.steps.filter { it.block == Block.MIDDLE }
        val running = steps.lastOrNull { !it.startsAt.isAfter(now) } ?: return middle
        val quiet = middle.quietFan?.let { it.copy(settleMinutes = remainingSettle(steps, it, now, profile.limits)) }
        // A Turbo Middle's own Turbo-then-Heat split is not a ramp step, so it is not continued from a step.
        if (middle.mode == Mode.TURBO) return middle.copy(quietFan = quiet)
        // A ramp step is a run of steps at one temperature (and, outside Quiet, one fan speed). Splits for the
        // unit's longest step repeat the same values, so they are part of the same run.
        val runs = steps.indices.count { i ->
            i == 0 || steps[i].step.temperature != steps[i - 1].step.temperature ||
                (quiet == null && steps[i].step.fanStep != steps[i - 1].step.fanStep)
        }
        val begun = steps.indices.count { i ->
            !steps[i].startsAt.isAfter(now) && (i == 0 || steps[i].step.temperature != steps[i - 1].step.temperature ||
                (quiet == null && steps[i].step.fanStep != steps[i - 1].step.fanStep))
        }
        val temperature = if (middle.tempStart == middle.tempEnd) middle.tempStart else running.step.temperature
        val fan = when {
            quiet != null || middle.fanStart == middle.fanEnd -> middle.fanStart
            // Already at the end speed: say so exactly, so a rounded speed does not read as a fan change still to come.
            running.step.fanStep == fanStepFor(middle.fanEnd, profile.limits) -> middle.fanEnd
            else -> fanPercentOf(running.step)
        }
        return middle.copy(tempStart = temperature, fanStart = fan, rampSteps = (runs - begun + 1).coerceIn(1, 8), quietFan = quiet)
    }

    /** Minutes left of a Quiet settle that is running at [now]; none once it has finished. */
    private fun remainingSettle(steps: List<PlannedStep>, quiet: QuietFan, now: ZonedDateTime, limits: ProfileLimits): Int {
        val settleStep = fanStepFor(quiet.settle, limits)
        if (settleStep == fanStepFor(quiet.asleep, limits) || steps.firstOrNull()?.step?.fanStep != settleStep) return 0
        val settleEnd = steps.takeWhile { it.step.fanStep == settleStep }.last().endsAt
        return Duration.between(now, settleEnd).toMinutes().toInt().coerceAtLeast(0)
    }

    private fun fanPercentOf(step: ProgramStep): Int = (step.fanStep + 1) * 5

    // Phase shaping

    /** Temperature steps cut again at independent fan boundaries, including Ease when temperature stays. */
    private fun ramp(middle: Middle, minutes: Int, limits: ProfileLimits, turboChain: TurboChain, turboLeft: Int): List<Phase> {
        val phases = rampPhases(middle, minutes)
        if (middle.mode != Mode.TURBO || turboChain == TurboChain.REPEAT_TURBO) return phases
        // One allowance for the entire Middle, including changes in temperature or fan.
        var left = turboLeft
        return buildList {
            for (phase in phases) {
                val turbo = minOf(phase.minutes, left)
                if (turbo > 0) add(phase.copy(minutes = turbo))
                left -= turbo
                if (phase.minutes > turbo) add(phase.copy(mode = Mode.HEAT, temperature = limits.maxTemp,
                    minutes = phase.minutes - turbo))
            }
        }
    }

    private fun rampPhases(middle: Middle, minutes: Int): List<Phase> {
        val temperatures = temperatureSteps(middle, minutes)
        if (temperatures.isEmpty()) return temperatures
        val fans = middle.quietFan?.let { quiet ->
            val rise = minOf(quiet.riseMinutes, minutes)
            val settle = minOf(quiet.settleMinutes, minutes - rise)
            listOf(settle to quiet.settle, minutes - settle - rise to quiet.asleep, rise to quiet.rise).filter { it.first > 0 }
        } ?: run {
            // Existing multi-step Ease already carries both endpoints. Stay needs fan-only boundaries;
            // increasing the temperature count would also activate its unused temperature endpoint.
            if (temperatures.size > 1 || !middle.mode.usesFan || middle.fanStart == middle.fanEnd) return temperatures
            if (minutes < 2) throw PlanException(
                "This Middle needs at least two minutes to use both fan speeds. Choose Steady or allow more time before wake-up.")
            val first = minutes / 2
            listOf(first to middle.fanStart, minutes - first to middle.fanEnd)
        }
        val out = mutableListOf<Phase>()
        var t = 0
        var f = 0
        var tLeft = temperatures.firstOrNull()?.minutes ?: 0
        var fLeft = fans.firstOrNull()?.first ?: 0
        while (t < temperatures.size && f < fans.size) {
            val take = minOf(tLeft, fLeft)
            val phase = temperatures[t].copy(fanPercent = fans[f].second, minutes = take)
            out += phase
            tLeft -= take
            fLeft -= take
            if (tLeft == 0 && ++t < temperatures.size) tLeft = temperatures[t].minutes
            if (fLeft == 0 && ++f < fans.size) fLeft = fans[f].first
        }
        return out
    }

    private fun temperatureSteps(middle: Middle, minutes: Int): List<Phase> {
        if (minutes <= 0) return emptyList()
        val count = middle.rampSteps.coerceIn(1, 8).coerceAtMost(minutes)
        return (0 until count).map { i ->
            val t = if (count == 1) 0.0 else i.toDouble() / (count - 1)
            val share = minutes / count + if (i >= count - minutes % count) 1 else 0
            Phase(
                mode = middle.mode,
                temperature = lerp(middle.tempStart, middle.tempEnd, t),
                fanPercent = lerp(middle.fanStart, middle.fanEnd, t),
                minutes = share,
            )
        }
    }

    /** One phase becomes one or more steps: clamped to the limits, then split where the unit would stop it. */
    fun phaseSteps(phase: Phase, limits: ProfileLimits, turboChain: TurboChain): List<ProgramStep> {
        if (phase.minutes <= 0) return emptyList()
        temperatureFor(phase.mode, phase.temperature, limits)
        val fanStep = fanStepFor(phase.fanPercent, limits)
        return when (phase.mode) {
            Mode.TURBO -> {
                val turbo = step(Mode.TURBO, fanStep, Mode.TURBO.temperatureRange.first, minOf(phase.minutes, Limits.TURBO_MINUTES))
                val rest = phase.minutes - turbo.durationMinutes
                when {
                    rest <= 0 -> listOf(turbo)
                    turboChain == TurboChain.REPEAT_TURBO ->
                        split(rest, Limits.TURBO_MINUTES).map { turbo.copy(hours = it / 60, minutes = it % 60) }.let { listOf(turbo) + it }
                    else -> listOf(turbo) + phaseSteps(Phase(Mode.HEAT, limits.maxTemp, phase.fanPercent, rest), limits, turboChain)
                }
            }
            else -> {
                val temperature = temperatureFor(phase.mode, phase.temperature, limits)
                val longest = ProgramStep.longestMinutes(phase.mode, temperature, fanStep)
                split(phase.minutes, longest).map { step(phase.mode, fanStep, temperature, it) }
            }
        }
    }

    /** Fan percent held to the limits, as the BedJet's 0..19 fan step. */
    fun fanStepFor(fanPercent: Int, limits: ProfileLimits): Int {
        val low = (maxOf(5, limits.minFan) + 4) / 5
        val high = minOf(100, limits.maxFan) / 5
        if (low > high) throw PlanException("No BedJet fan speed fits this profile's limits.")
        return (fanPercent / 5.0).roundToInt().coerceIn(low, high) - 1
    }

    /** A target held to the limits and to what the BedJet accepts for the mode. */
    fun temperatureFor(mode: Mode, requested: Int, limits: ProfileLimits): Int {
        val range = mode.temperatureRange
        if (mode == Mode.TURBO && limits.maxTemp < 86) {
            throw PlanException("Turbo always runs at 43 °C, above this profile's temperature limit.")
        }
        if (mode == Mode.STANDBY || mode == Mode.WAIT) return range.first
        val low = maxOf(limits.minTemp, range.first)
        val high = minOf(limits.maxTemp, range.last)
        if (low > high) throw PlanException("${mode.displayName} can't stay within this profile's temperature limits.")
        return requested.coerceIn(low, high)
    }

    private fun step(mode: Mode, fanStep: Int, temperature: Int, minutes: Int) =
        ProgramStep(mode, fanStep, temperature, hours = minutes / 60, minutes = minutes % 60)

    /** Splits [minutes] into the fewest near-equal parts no longer than [longest]. */
    private fun split(minutes: Int, longest: Int): List<Int> {
        val parts = (minutes + longest - 1) / longest
        return (0 until parts).map { i -> minutes / parts + if (i >= parts - minutes % parts) 1 else 0 }
    }

    private fun trimFront(phases: List<Phase>, budget: Int): List<Phase> =
        trimEnd(phases.reversed(), budget).reversed()

    private fun trimEnd(phases: List<Phase>, budget: Int): List<Phase> {
        var left = maxOf(0, budget)
        return phases.mapNotNull { phase ->
            val kept = minOf(phase.minutes, left)
            left -= kept
            if (kept > 0) phase.copy(minutes = kept) else null
        }
    }

    private fun dropFront(phases: List<Phase>, minutes: Int): List<Phase> {
        var skip = maxOf(0, minutes)
        return phases.mapNotNull { phase ->
            val dropped = minOf(phase.minutes, skip)
            skip -= dropped
            if (phase.minutes - dropped > 0) phase.copy(minutes = phase.minutes - dropped) else null
        }
    }

    private fun lerp(from: Int, to: Int, t: Double): Int = (from + (to - from) * t).roundToInt()
}
