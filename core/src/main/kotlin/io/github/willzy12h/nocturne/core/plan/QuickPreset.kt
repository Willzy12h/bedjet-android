package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.protocol.Limits
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.ProgramStep
import kotlinx.serialization.Serializable
import java.time.ZonedDateTime

/** A named sequence runs entirely in the unit, including a timed pause when a stage requests zero airflow. */
@Serializable
data class QuickPreset(val id: String, val name: String, val steps: List<Phase>) {
    fun problem(): String? {
        if (id.isBlank() || id.length > 128 || id.any(Char::isISOControl)) return "The preset ID is invalid."
        if (name.isBlank() || name.length > 60 || name.any(Char::isISOControl)) return "Give your preset a name of up to 60 characters."
        if (steps.size !in 1..Limits.STEPS_PER_PROGRAM) return "Choose between 1 and 32 steps."
        var previous: ProgramStep? = null
        var continuousMinutes = 0
        for ((index, phase) in steps.withIndex()) {
            val step = phase.output()
            val mode = phase.mode
            val error = when {
                mode == Mode.STANDBY -> "Choose Fan off for a timed pause."
                mode == Mode.TURBO && phase != defaultStep(Mode.TURBO) -> "Turbo runs for 10 minutes at 43 °C and 100%."
                mode == Mode.WAIT && (phase.fanPercent != 0 || phase.temperature != 80) -> "A fan-off step needs 0% fan."
                mode.usesFan && (phase.temperature !in mode.temperatureRange || phase.temperature % 2 != 0) ->
                    "Choose a whole-degree target within the mode’s range."
                phase.fanPercent !in 0..100 || phase.fanPercent % 5 != 0 -> "Choose a fan speed in increments of 5%."
                phase.minutes !in 1..step.longestMinutes -> "Choose a duration from 1 to ${step.longestMinutes} minutes."
                else -> null
            }
            if (error != null) return "Step ${index + 1} · $error"
            continuousMinutes = if (previous?.let { it.mode == step.mode && it.temperature == step.temperature && it.fanStep == step.fanStep } == true)
                continuousMinutes + phase.minutes else phase.minutes
            if (step.mode in setOf(Mode.TURBO, Mode.HEAT) && continuousMinutes > step.longestMinutes)
                return "Step ${index + 1} · Shorten the uninterrupted ${step.mode.displayName} run."
            previous = step
        }
        return null
    }

    fun plan(start: ZonedDateTime): Plan {
        problem()?.let { throw PlanException(it) }
        var cursor = start
        val sequence = steps.map { phase ->
            PlannedStep(Block.START, phase.output(), cursor, phase.minutes).also { cursor = it.endsAt }
        }
        return Plan(start, cursor, sequence)
    }

    companion object {
        fun defaultStep(mode: Mode): Phase = when (mode) {
            Mode.TURBO -> Phase(mode, 86, 100, Limits.TURBO_MINUTES)
            Mode.WAIT -> Phase(mode, 80, 0, 10)
            Mode.HEAT, Mode.EXTENDED_HEAT -> Phase(mode, 64, 30, 30)
            else -> Phase(mode, 44, 30, 30)
        }

        private fun Phase.output(): ProgramStep {
            val output = if (fanPercent == 0) Mode.WAIT else mode
            return ProgramStep(output, if (output == Mode.WAIT) 0 else fanPercent / 5 - 1,
                if (output == Mode.WAIT) 80 else temperature, minutes / 60, minutes % 60)
        }
    }
}
