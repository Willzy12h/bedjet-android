package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.protocol.Limits
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.ZoneOffset
import java.time.ZonedDateTime

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
data class NapPreset(
    val durationMinutes: Int = 90,
    val opening: List<Phase> = listOf(Phase(Mode.TURBO, 86, 100, 10), Phase(Mode.HEAT, 70, 30, 30)),
    val untilWake: Phase? = Phase(Mode.COOL, 44, 40, 1),
    val afterWake: List<Phase> = listOf(Phase(Mode.COOL, 44, 80, 10)),
    val useProfileOpening: Boolean = false,
    /** Explicit, user-selected tail. Historical afterWake data was not used by Quick nap. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val cooling: Phase? = null,
    /** Retain the original controls underneath a timed skip. */
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val skippedOpenings: Set<Int> = emptySet(),
)

object NapProgramme {
    const val MAX_MINUTES = 10 * 60
    private const val PROGRAMME_LIMIT = Limits.STEPS_PER_PROGRAM * Limits.MAX_STEP_MINUTES
    private val previewStart = ZonedDateTime.of(2026, 1, 1, 12, 0, 0, 0, ZoneOffset.UTC)

    val coolingMinutes = listOf(0, 5, 10, 15, 20, 30)

    private class NeedsReview(message: String) : PlanException(message)

    /** Old files may contain a formerly valid Turbo sequence or an unused after-wake tail.
     * Keep its exact data for repair. A reviewable preset is never a valid start request. */
    private fun problem(preset: NapPreset): PlanException? = try {
        checkFields(preset)
        if (!preset.useProfileOpening) compile(preset, previewStart, null, null, preset.cooling?.minutes ?: 0)
        null
    } catch (e: PlanException) { e }

    /** Keep the compatibility contract for long backups. A shorter alarm or duration
     * override must never authorise an unreviewed preset for actual use. */
    fun validate(preset: NapPreset): String? = problem(preset)?.message
    fun canStart(preset: NapPreset): Boolean = preset.durationMinutes <= MAX_MINUTES && problem(preset) == null
    fun needsReview(preset: NapPreset): Boolean = problem(preset).let {
        it is NeedsReview || (it == null && preset.durationMinutes > MAX_MINUTES)
    }
    internal fun portable(preset: NapPreset): Boolean = problem(preset).let { it == null || it is NeedsReview }

    fun plan(preset: NapPreset, start: ZonedDateTime, wake: ZonedDateTime? = null, selectedProfile: Profile? = null,
        coolMinutes: Int = preset.cooling?.minutes ?: 0): Plan {
        checkFields(preset)
        val end = wake ?: start.plusMinutes(preset.durationMinutes.toLong())
        if (preset.durationMinutes > MAX_MINUTES || end.isAfter(start.plusMinutes(MAX_MINUTES.toLong())))
            throw PlanException("Naps can run for up to 10 hours.")
        if (coolMinutes !in coolingMinutes) throw PlanException("Choose an available after-wake duration.")
        return compile(preset, start, wake, selectedProfile, coolMinutes)
    }

    private fun checkFields(preset: NapPreset) {
        if (preset.durationMinutes !in 1..PROGRAMME_LIMIT) throw PlanException("Choose a nap duration within the BedJet’s programme limits.")
        if (preset.opening.size > Limits.STEPS_PER_PROGRAM || preset.afterWake.size > Limits.STEPS_PER_PROGRAM)
            throw PlanException("A BedJet programme holds up to 32 steps.")
        if (preset.untilWake?.mode in setOf(Mode.TURBO, Mode.STANDBY, Mode.WAIT))
            throw PlanException("Choose Heat, Long heat, Cool or Dry for the stage that runs until wake.")
        if (preset.skippedOpenings.any { it !in preset.opening.indices || !preset.opening[it].mode.usesFan })
            throw PlanException("Check the skipped nap steps.")
        if (preset.cooling?.let { it.mode != Mode.COOL || it.minutes <= 0 || it.minutes !in coolingMinutes } == true)
            throw PlanException("Choose an available Cool duration.")
        for (phase in preset.opening + listOfNotNull(preset.untilWake, preset.cooling) + preset.afterWake) {
            if (phase.mode == Mode.TURBO && (phase.temperature != 86 || phase.fanPercent != 100 || phase.minutes > Limits.TURBO_MINUTES))
                throw PlanException("Turbo runs at 43 °C and 100% fan for up to ten minutes.")
            if (phase.minutes !in 1..PROGRAMME_LIMIT || phase.fanPercent !in 5..100 || phase.fanPercent % 5 != 0 ||
                phase.mode == Mode.STANDBY || (phase.mode.usesFan && phase.temperature !in phase.mode.temperatureRange) ||
                (!phase.mode.usesFan && phase.temperature !in 38..86))
                throw PlanException("A nap stage has settings outside the BedJet’s limits.")
        }
    }

    private fun compile(preset: NapPreset, start: ZonedDateTime, wake: ZonedDateTime?, selectedProfile: Profile?,
        coolMinutes: Int = 0): Plan {
        val requestedWake = wake ?: start.plusMinutes(preset.durationMinutes.toLong())
        if (wake != null && (wake.second != 0 || wake.nano != 0))
            throw PlanException("The BedJet clock uses whole minutes. Choose a nap wake time, or start for the saved duration.")
        val planStart = if (wake == null) start else start.withSecond(0).withNano(0)
        if (wake != null && !wake.isAfter(start))
            throw PlanException("Choose a nap wake time in the future.")
        val available = Duration.between(planStart, requestedWake).toMinutes()
        if (available !in 1..PROGRAMME_LIMIT.toLong()) throw PlanException("Choose a future nap wake time within the BedJet’s programme limits.")
        val profile = if (preset.useProfileOpening) selectedProfile ?: throw PlanException("Choose a regular profile with an opening stage.")
            else null
        val limits = profile?.limits ?: ProfileLimits()
        val chain = profile?.turboChain ?: TurboChain.TURBO_THEN_HEAT
        var cursor = planStart
        val steps = mutableListOf<PlannedStep>()
        val heat = HeatingRun()
        var review: String? = null
        fun append(block: Block, phase: Phase, skip: Boolean = false) {
            if (phase.minutes !in 1..PROGRAMME_LIMIT) throw PlanException("A nap stage exceeds the BedJet’s programme limits.")
            for (step in PlanCompiler.phaseSteps(phase, limits, chain)) {
                val raw = PlannedStep(block, step, cursor, step.durationMinutes)
                val row = if (skip) raw.withFan(0, limits) else raw
                if (profile == null) heat.append(row.step, row.minutes.toLong())?.let { message ->
                    if (step.mode != Mode.TURBO) throw PlanException(message)
                    review = message
                }
                if (steps.size == Limits.STEPS_PER_PROGRAM) throw PlanException("A BedJet programme holds up to 32 steps.")
                steps += row
                cursor = cursor.plusMinutes(step.durationMinutes.toLong())
            }
        }
        var remaining = available.toInt()
        for ((index, opening) in (profile?.start ?: preset.opening).withIndex()) {
            if (remaining == 0) break
            val take = minOf(remaining, opening.minutes)
            append(Block.START, opening.copy(minutes = take), profile == null && index in preset.skippedOpenings)
            remaining -= take
        }
        if (profile == null && remaining > 0) {
            if (preset.untilWake != null) append(Block.MIDDLE, preset.untilWake.copy(minutes = remaining))
            else if (preset.afterWake.isNotEmpty() && coolMinutes == 0)
                review = "Review the saved after-wake stage. The opening ends before the chosen wake."
        }
        if (steps.isEmpty()) throw PlanException("Add an opening or until-wake stage before starting this nap.")
        val actualWake = cursor
        val last = steps.last()
        if (wake != null) {
            if (!actualWake.isEqual(wake))
                throw PlanException("The opening ends before that wake time. Choose an earlier time or start for the opening’s duration.")
            val clock = planStart.toLocalTime().plusMinutes(available)
            steps[steps.lastIndex] = last.copy(step = last.step.copy(hours = clock.hour, minutes = clock.minute, endsAtClockTime = true))
        }
        if (coolMinutes > 0) {
            // This one-off choice is attached to the actual end of the opening, never the duration cap.
            val cool = preset.cooling ?: Phase(Mode.COOL, 44, 40, coolMinutes)
            append(Block.AFTER_WAKE, cool.copy(minutes = coolMinutes))
        } else if (profile == null) preset.afterWake.forEach { append(Block.AFTER_WAKE, it) }
        review?.let { throw NeedsReview(it) }
        return Plan(planStart, actualWake, steps)
    }

    fun snapshot(name: String, preset: NapPreset, selectedProfile: Profile?): Profile {
        val opening = selectedProfile.takeIf { preset.useProfileOpening }
        val steady = preset.untilWake ?: Phase(Mode.COOL, 44, 40, 1)
        return Profile(id = "nocturne-quick-nap", name = name, start = opening?.start ?: preset.opening,
            middle = Middle(steady.mode, steady.fanPercent, steady.fanPercent, steady.temperature, steady.temperature),
            wake = emptyList(), afterWake = if (opening == null) preset.afterWake else emptyList(),
            limits = opening?.limits ?: ProfileLimits(), turboChain = opening?.turboChain ?: TurboChain.TURBO_THEN_HEAT,
            wakeSource = WakeSource(useAlarm = false))
    }
}
