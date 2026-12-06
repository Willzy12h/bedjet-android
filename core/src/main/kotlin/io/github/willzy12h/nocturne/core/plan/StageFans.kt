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
data class TonightStageFans(val signature: String, val values: Map<Int, Int>) {
    companion object {
        fun signature(plan: Plan, profile: Profile, settings: Settings): String {
            val identity = buildString {
                append(BackupCodec.json.encodeToString(Profile.serializer(), profile))
                append('|').append(plan.wake.toInstant()).append('|').append(settings.deviceId())
                for (entry in plan.steps) {
                    val original = entry.fanSource ?: entry.step
                    append('|').append(entry.block).append('/').append(original.mode)
                        .append('/').append(original.temperature).append('/').append(original.fanStep)
                }
            }
            return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    fun applyTo(plan: Plan, profile: Profile, settings: Settings): Plan {
        if (signature != signature(plan, profile, settings)) return plan
        return plan.copy(steps = plan.steps.mapIndexed { i, entry ->
            values[i]?.let { entry.withFan(it, profile.limits) } ?: entry
        })
    }
}

fun PlannedStep.withFan(percent: Int, limits: ProfileLimits): PlannedStep {
    val source = fanSource ?: step
    if (!source.mode.usesFan || percent !in 0..100 || percent % 5 != 0 ||
        (percent != 0 && percent !in limits.minFan..limits.maxFan))
        throw PlanException("Outside the fan limits for this step.")
    if (percent > 0 && PlanCompiler.temperatureFor(source.mode, source.temperature, limits) != source.temperature)
        throw PlanException("Outside the temperature limits for this step.")
    val changed = if (percent == 0) step.copy(mode = Mode.WAIT, temperature = 80, fanStep = 0)
        else step.copy(mode = source.mode, temperature = source.temperature, fanStep = percent / 5 - 1)
    if (minutes > changed.longestMinutes || !changed.fitsUnitLimits)
        throw PlanException("This step is too long for that fan speed.")
    return copy(step = changed, fanSource = source)
}
