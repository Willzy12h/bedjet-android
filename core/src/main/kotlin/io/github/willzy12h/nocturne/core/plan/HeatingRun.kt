package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.ProgramStep

/** Identical adjacent outputs share a heat allowance even across hardware step boundaries.
 * Durations come from the plan, including when the encoded time is a clock reading. */
internal class HeatingRun {
    private var last: ProgramStep? = null
    private var total = 0L

    fun append(step: ProgramStep, minutes: Long): String? {
        if (minutes <= 0L) return null
        val prior = last
        if (prior == null || prior.mode != step.mode || prior.temperature != step.temperature || prior.fanStep != step.fanStep)
            total = 0
        total += minutes
        last = step
        if (step.mode != Mode.HEAT && step.mode != Mode.TURBO) return null
        val maximum = step.longestMinutes
        return if (total <= maximum) null else
            "Uninterrupted ${step.mode.displayName} would last $total min. Shorten it by ${total - maximum} min to stay within $maximum min."
    }
}
