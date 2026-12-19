package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.BackupCodec
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import java.security.MessageDigest
import kotlinx.serialization.Serializable

/** A Tonight override is tied to a dated wake, the selected device, the saved profile and
 * the compiled step sequence. Clock ticks may resize the Middle without changing its steps. */
@Serializable
data class TonightStageFans(val signature: String, val values: Map<Int, Int>,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val temperatures: Map<Int, Int> = emptyMap(),
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val quietLimit: Int? = null,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val restoreFans: Map<Int, Int> = emptyMap(),
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val originalWake: String? = null,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val evening: String? = null,
) {
    companion object {
        fun signature(plan: Plan, profile: Profile, settings: Settings): String {
            val identity = buildString {
                append(BackupCodec.json.encodeToString(Profile.serializer(), profile))
                append('|').append(plan.wake.toInstant()).append('|').append(settings.deviceId())
                for (entry in plan.steps) {
                    val original = entry.fanSource ?: entry.withoutQuiet().step
                    append('|').append(entry.block).append('/').append(original.mode)
                        .append('/').append(original.temperature).append('/').append(original.fanStep)
                }
            }
            return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    /** A moved alarm may reuse edits only on this evening, for the identical profile, device and step sequence. */
    fun appliesTo(plan: Plan, profile: Profile, settings: Settings): Boolean {
        if (evening != null && evening != settings.manualNightDate(plan.start).toString()) return false
        if (signature == signature(plan, profile, settings)) return true
        if (originalWake == null || evening == null) return false
        val previous = runCatching { java.time.ZonedDateTime.parse(originalWake) }.getOrNull() ?: return false
        return previous.zone == plan.wake.zone && signature == signature(plan.copy(wake = previous), profile, settings)
    }

    fun applyTo(plan: Plan, profile: Profile, settings: Settings): Plan {
        if (!appliesTo(plan, profile, settings)) return plan
        return plan.copy(steps = plan.steps.mapIndexed { i, entry ->
            val updated = entry.withoutQuiet().withStageValues(values[i], temperatures[i], profile.limits)
            val restore = restoreFans[i]
            if (updated.skippedControls != null && restore != null && restore in profile.limits.minFan..profile.limits.maxFan &&
                restore in 5..100 && restore % 5 == 0) {
                val prior = updated.skippedControls.copy(fanStep = restore / 5 - 1)
                if (!prior.fitsUnitLimits) throw PlanException("The previous fan setting exceeds the step limits.")
                updated.copy(skippedControls = prior)
            } else updated
        }).withQuietLimit(quietLimit, profile.limits)
    }
}

fun PlannedStep.withFan(percent: Int, limits: ProfileLimits): PlannedStep = withStageValues(percent, null, limits)

/** Keep the planning fingerprint anchored to the unedited source. In a running programme
 * the last applied setpoint must survive a fan-only pause and subsequent unpause. */
fun PlannedStep.withStageValues(fan: Int?, target: Int?, limits: ProfileLimits): PlannedStep {
    if (fan == null && target == null) return this
    val percent = fan ?: if (step.mode.usesFan) 5 * (step.fanStep + 1) else 0
    val source = fanSource ?: step
    if (!source.mode.usesFan || percent !in 0..100 || percent % 5 != 0 ||
        (percent != 0 && percent !in limits.minFan..limits.maxFan))
        throw PlanException("Outside the fan limits for this step.")
    val previous = if (step.mode.usesFan) step else skippedControls ?: source
    val temperature = target ?: if (step.mode.usesTemperature) step.temperature else previous.temperature
    if ((target != null && !source.mode.usesTemperature) ||
        (percent > 0 || target != null) && PlanCompiler.temperatureFor(source.mode, temperature, limits) != temperature)
        throw PlanException("Outside the temperature limits for this step.")
    val changed = if (percent == 0) step.copy(mode = Mode.WAIT, temperature = 80, fanStep = 0)
        else step.copy(mode = source.mode, temperature = temperature, fanStep = percent / 5 - 1)
    if (minutes > changed.longestMinutes || !changed.fitsUnitLimits)
        throw PlanException("This step is too long for that fan speed.")
    // Keep the original controls separate from the most recent non-zero setting.
    // Reverting a temperature must not revert timing or a previous alarm change.
    val unchanged = changed.mode == source.mode && changed.temperature == source.temperature && changed.fanStep == source.fanStep
    if (!source.fitsUnitLimits) throw PlanException("This temperature would exceed the step limits.")
    return copy(step = changed, fanSource = source.takeUnless { unchanged }, beforeQuiet = null,
        skippedControls = if (percent == 0) previous.copy(temperature = temperature) else null)
}
