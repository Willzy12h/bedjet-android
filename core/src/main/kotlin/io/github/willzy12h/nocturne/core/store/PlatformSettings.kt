package io.github.willzy12h.nocturne.core.store

import kotlinx.serialization.Serializable

@Serializable
enum class AutoStartMode { FIXED, BEFORE_WAKE }

/** INHERIT keeps schedules saved before 2.1 working, including alarm-relative starts. */
@Serializable
enum class ScheduledWake { INHERIT, ALARM, USUAL, TIME }

/** Explicit automatic-control consent is tied to one real unit and one selected profile. */
@Serializable
data class AutoStartSettings(
    val enabled: Boolean = false,
    val mode: AutoStartMode = AutoStartMode.FIXED,
    val fixedMinute: Int = 22 * 60 + 30,
    val minutesBeforeWake: Int = 8 * 60,
    val profileId: String? = null,
    val deviceId: String? = null,
    val onlyIfCharging: Boolean = false,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val fixedByDay: Map<String, Int> = emptyMap(),
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val wakeMode: ScheduledWake = ScheduledWake.INHERIT,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val skipIfMissing: Boolean = true,
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val specificWakeMinute: Int = 7 * 60,
) {
    /** The day is the local start date, distinct from the morning's wake-protection day.
     * Recompute tomorrow's rule if today's time has passed, including clock changes. */
    fun nextFixedStart(after: java.time.ZonedDateTime): java.time.ZonedDateTime {
        val minute = fixedByDay[after.dayOfWeek.name] ?: fixedMinute
        val candidate = io.github.willzy12h.nocturne.core.plan.WakeResolver.nextOccurrence(minute, after)
        if (candidate.toLocalDate() == after.toLocalDate()) return candidate
        val tomorrow = after.toLocalDate().plusDays(1).atStartOfDay(after.zone)
        return io.github.willzy12h.nocturne.core.plan.WakeResolver.nextOccurrence(
            fixedByDay[tomorrow.dayOfWeek.name] ?: fixedMinute, tomorrow)
    }

    /** Diagnostic codes; the Android UI supplies the resource-backed explanation. */
    fun validationErrors(): List<String> = buildList {
        if (fixedMinute !in 0..1439 || specificWakeMinute !in 0..1439 || fixedByDay.any { (day, minute) ->
                minute !in 0..1439 || java.time.DayOfWeek.entries.none { it.name == day }
            }) add("AUTO_START_TIME")
        if (minutesBeforeWake !in 60..1080) add("AUTO_START_OFFSET")
        if ((enabled && profileId == null) || profileId?.let { it.isBlank() || it.length > 128 } == true)
            add("AUTO_START_PROFILE")
        if ((enabled && deviceId == null) || deviceId?.let { !REAL_BEDJET.matches(it) } == true)
            add("AUTO_START_DEVICE")
    }
    companion object {
        private val REAL_BEDJET = Regex("ble:(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}")
    }
}

@Serializable
data class PlatformSettings(
    val bedtimeReminder: Boolean = false,
    val reminderMinutes: Int = 30,
    val chargerAutoStart: Boolean = false,
    /** Explicit opt-in is tied to the selected real unit. Changing target cannot transfer authorisation. */
    val chargerDevice: String? = null,
    val healthSleepOverlay: Boolean = false,
    /** Retired: earlier versions could write BedJet programmes to Health Connect. Kept so old backups still read; always false. */
    val healthSleepExport: Boolean = false,
    /** Null reads the legacy charging-only opt-in until its one-time local migration. */
    val autoStart: AutoStartSettings? = null,
    val scheduledStartReminder: Boolean = false,
) {
    fun validationErrors(): List<String> = buildList {
        if (reminderMinutes !in 0..120) add("Bedtime reminder must be 0–120 minutes before bedtime.")
        if (chargerDevice != null && !Regex("ble:(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}").matches(chargerDevice))
            add("Automatic start needs a valid selected BedJet.")
        addAll(autoStart?.validationErrors().orEmpty())
    }
}
