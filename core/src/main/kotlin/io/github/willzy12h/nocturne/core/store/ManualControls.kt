package io.github.willzy12h.nocturne.core.store

import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlinx.serialization.Serializable
import io.github.willzy12h.nocturne.core.protocol.ProgramStep

/** Only values explicitly changed by the person and confirmed by this real BedJet. */
@Serializable
data class ManualControls(val device: String, val mode: Mode, val temperature: Int? = null, val fanStep: Int? = null,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val minutes: Int? = null) {
    fun valid(): Boolean = device.matches(ADDRESS) && mode.usesFan && (temperature != null || fanStep != null || minutes != null) &&
        (minutes == null || mode != Mode.TURBO && minutes in 1..io.github.willzy12h.nocturne.core.protocol.Limits.MAX_STEP_MINUTES) &&
        (temperature == null || mode.usesTemperature && temperature in mode.temperatureRange) &&
        (fanStep == null || fanStep in 0..19)

    /** If a remembered value is absent, only promise a timer that fits all its possible live values. */
    val guaranteedMinutes: Int get() {
        if (mode != Mode.HEAT) return ProgramStep.longestMinutes(mode, temperature ?: 0, fanStep ?: 0)
        val temperatures = temperature?.let { it..it } ?: mode.temperatureRange
        val fans = fanStep?.let { it..it } ?: (0..19)
        return temperatures.minOf { t -> fans.minOf { f -> ProgramStep.longestMinutes(mode, t, f) } }
    }
    val needsReview: Boolean get() = !valid() || minutes != null && minutes > guaranteedMinutes

    fun repairs(): List<ManualControls> {
        if (!valid() || !needsReview || minutes == null) return emptyList()
        return listOfNotNull(
            copy(minutes = guaranteedMinutes),
            temperature?.let { (it - 1 downTo mode.temperatureRange.first).map { t -> copy(temperature = t) }.firstOrNull { s -> !s.needsReview } },
            fanStep?.let { (it - 1 downTo 0).map { f -> copy(fanStep = f) }.firstOrNull { s -> !s.needsReview } },
        ).filter { !it.needsReview }
    }

    companion object {
        private val ADDRESS = Regex("ble:(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}")
        const val MAX_ENTRIES = 80 // Sixteen remembered units with five running modes each.
    }
}

fun Settings.manualFor(device: String?, mode: Mode) = manualControls.firstOrNull { device != null && DeviceId.same(it.device, device) && it.mode == mode }

fun Settings.rememberManual(change: ManualControls): Settings {
    if (!change.valid()) return this
    val old = manualFor(change.device, change.mode)
    val combined = change.copy(temperature = change.temperature ?: old?.temperature, fanStep = change.fanStep ?: old?.fanStep,
        minutes = change.minutes ?: old?.minutes)
    return copy(manualControls = (listOf(combined) + manualControls.filterNot { it == old }).take(ManualControls.MAX_ENTRIES))
}
