package io.github.willzy12h.nocturne.core.store

import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.core.plan.TonightChoice
import io.github.willzy12h.nocturne.core.plan.TonightWakeWindow
import io.github.willzy12h.nocturne.core.plan.WakeProtection
import io.github.willzy12h.nocturne.core.plan.TonightOverride
import io.github.willzy12h.nocturne.core.protocol.Mode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import io.github.willzy12h.nocturne.core.plan.NapPreset
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** A button on the wake-up notification. */
@Serializable
enum class WakeAction { SNOOZE_WARM, SNOOZE_COOL, EXTEND_WARM, EXTEND_COOL, OFF }

/** What a quick action runs: a mode at a temperature (half °C) and fan for a number of minutes. */
@Serializable
data class ActionPreset(val mode: Mode, val temperature: Int, val fanPercent: Int, val minutes: Int)

/** Which palette the app and widgets use. SYSTEM follows the phone's dark theme setting. */
@Serializable
enum class ThemeMode { SYSTEM, DARK, LIGHT, SCHEDULED }

/** The redesign's seven palettes. Any of them can be chosen for night or day; only Overcast is light. */
@Serializable
enum class Palette(val dark: Boolean) {
    MIDNIGHT_INK(true), FOREST(true), GRAPHITE(true), PLUM(true), AUTUMN_RUST(true), WINTER_STORM(true), OVERCAST(false)
}

/** What to do with an alarm Android reports without naming the app that set it. */
@Serializable
enum class UnnamedAlarms {
    /** Never used. */
    IGNORE,
    /** Never used by itself; Tonight and the bedtime reminder offer it for that night only. */
    ASK,
    /** Used like an alarm from a ticked app. */
    ALWAYS,
}

/** How a normal night may use the one alarm-clock event Android exposes. Independent of the app allow-list. */
@Serializable
enum class WakePreference { FOLLOW_PHONE, CONFIRM_PHONE, SCHEDULE }

/** Where wake-up alarms may come from. Alarms from calendars, reminders and other apps are never used. */
@Serializable
enum class AlarmApps {
    /** Any clock app on the phone; [Settings.alarmPackages] holds the clock apps found on it. */
    CLOCK_APPS,
    /** Only the one clock app in [Settings.alarmPackages]. */
    ONE_APP,
    /** Exclude all phone sources. The shared usual wake still applies to alarm-enabled profiles. */
    NONE,
}

@Serializable
data class Settings(
    /** BedJet slot (0-based) that tonight's plan is written into. */
    val workingSlot: Int = 2,
    /** v1 read bridge; migrate once with an injected clock before saving or resolving. */
    val selectedProfileId: String? = null,
    val tonightChoice: TonightChoice? = null,
    val tonightOverride: TonightOverride? = null,
    /**
     * Android sometimes omits the alarm creator. Retired in 0.3.0-acceptance.3: the app turns it off on load and on
     * every save, because an alarm from an unidentified app moved a night to a calendar reminder. Kept so older
     * settings and backups still read, and so a core caller can still state it.
     */
    val acceptUnknownAlarmSource: Boolean = true,
    /** Up to three, in the order they appear on the notification. */
    val notificationActions: List<WakeAction> = listOf(WakeAction.SNOOZE_WARM, WakeAction.EXTEND_COOL, WakeAction.OFF),
    val snoozeWarm: ActionPreset = ActionPreset(Mode.HEAT, 66, 40, 10),
    val snoozeCool: ActionPreset = ActionPreset(Mode.COOL, 44, 50, 10),
    val extendWarm: ActionPreset = ActionPreset(Mode.HEAT, 64, 30, 30),
    val extendCool: ActionPreset = ActionPreset(Mode.COOL, 44, 40, 30),
    /** Boost: Turbo for its 10 minutes, then Heat for the rest. */
    val boostMinutes: Int = 15,
    val fahrenheit: Boolean = false,
    val demoMode: Boolean = false,
    /** The real BedJet chosen by the person, as a [DeviceId] (`ble:<MAC>`). Null until one is chosen. */
    val targetDevice: String? = null,
    /** Real units explicitly chosen on this phone, newest first. Never includes the simulator. */
    val rememberedBedJets: List<String> = emptyList(),
    /** A discarded legacy demo choice must not silently adopt an old Bluetooth preference. */
    val demoTargetMigrated: Boolean = false,
    /** Local supervised fan check for this exact real BedJet; never inferred from a backup. */
    val setupFanCheckedDevice: String? = null,
    /** Alarms set by these apps move the wake-up; others (calendar reminders, timers) don't. */
    val alarmPackages: Set<String> = setOf("com.google.android.deskclock", "com.sec.android.app.clockpackage"),
    /** Which apps' alarms count; see [AlarmApps]. */
    val alarmApps: AlarmApps = AlarmApps.CLOCK_APPS,
    /** True once the person has chosen [alarmApps] themselves, in setup or Settings. */
    val alarmAppsChosen: Boolean = false,
    /** Alarms from an app Android doesn't name; see [UnnamedAlarms]. Replaces the retired [acceptUnknownAlarmSource]. */
    val unnamedAlarms: UnnamedAlarms = UnnamedAlarms.ASK,
    // Appearance. Defaults keep older saved settings and backups loading unchanged.
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** The palette used while [themeMode] means dark, and while it means light. */
    val nightPalette: Palette = Palette.MIDNIGHT_INK,
    val dayPalette: Palette = Palette.OVERCAST,
    /** Local clock times. Equal boundaries mean always dark. */
    val scheduledDarkMinute: Int = 22 * 60,
    val scheduledLightMinute: Int = 7 * 60,
    /** Retired (UX-04): kept only so older backups and settings still read; nothing displays it. */
    val simpleView: Boolean = true,
    val quickControlsCollapsed: Boolean = false,
    /** Explicit mode overrides; absent entries retain legacy Warm/Cool values losslessly. */
    val quickDefaults: List<ActionPreset> = emptyList(),
    val manualControls: List<ManualControls> = emptyList(),
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val gradualFan: Boolean = false,
    val setupChecklistCompleted: Boolean = false,
    val setupDismissedOptional: Set<String> = emptySet(),
    /** Collapsing content never removes the section's accessible header. */
    val collapsedTonightSections: Set<String> = emptySet(),
    /** Stable section IDs; unknown, repeated and missing IDs are normalised when displayed. */
    val tonightSectionOrder: List<String> = listOf("night", "wake", "connection"),
    val allowLockedOff: Boolean = false,
    val quietNightNotification: Boolean = false,
    /** Stable Sleep page section IDs, normalised like [tonightSectionOrder]. */
    val sleepSectionOrder: List<String> = SLEEP_SECTIONS,
    /** The Sleep page's range: 7, 30 or 90 days. */
    val sleepRangeDays: Int = 7,
    /** How many days of nights this phone keeps; see [History.KEEP_OPTIONS]. */
    val historyKeepDays: Int = History.DEFAULT_KEEP_DAYS,
    val cooldownOfferAnswered: Boolean = false,
    val platform: PlatformSettings = PlatformSettings(),
    val napPreset: NapPreset = NapPreset(),
    /** Null until the library's legacy day choices and first-profile fallback have been migrated. */
    val weeklySchedule: WeeklySchedule? = null,
    val stageBarsByDuration: Boolean = false,
    val tonightStageFans: io.github.willzy12h.nocturne.core.plan.TonightStageFans? = null,
    // Keep backups made without wake protection readable by earlier schema-5 versions.
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val wakeProtection: WakeProtection? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val tonightWakeWindow: TonightWakeWindow? = null,
    val customPresets: List<io.github.willzy12h.nocturne.core.plan.QuickPreset> = emptyList(),
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val wakePreference: WakePreference = WakePreference.FOLLOW_PHONE,
) {
    fun normalisedRememberedBedJets(): List<String> = (listOfNotNull(targetDevice) + rememberedBedJets)
        .mapNotNull { id -> DeviceId.address(id)?.takeIf { it.matches(Regex("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}")) }?.let(DeviceId::ble) }
        .distinct().take(16)

    fun normalisedTonightOrder(): List<String> {
        val known = listOf("night", "wake", "connection")
        val saved = tonightSectionOrder.filter { it in known }.distinct()
        return saved + known.filterNot { it in saved }
    }

    fun normalisedSleepOrder(): List<String> {
        val saved = sleepSectionOrder.filter { it in SLEEP_SECTIONS }.distinct()
        return saved + SLEEP_SECTIONS.filterNot { it in saved }
    }

    fun normalisedSleepRange(): Int = sleepRangeDays.takeIf { it in SLEEP_RANGES } ?: SLEEP_RANGES.first()

    /** The palette to draw with at [at]: [nightPalette] while the theme means dark, otherwise [dayPalette]. */
    fun palette(at: ZonedDateTime, systemDark: Boolean): Palette = if (isDarkTheme(at, systemDark)) nightPalette else dayPalette

    fun isDarkTheme(at: ZonedDateTime, systemDark: Boolean): Boolean = when (themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SCHEDULED -> {
            val minute = at.hour * 60 + at.minute
            when {
                scheduledDarkMinute == scheduledLightMinute -> true
                scheduledDarkMinute < scheduledLightMinute -> minute in scheduledDarkMinute until scheduledLightMinute
                else -> minute >= scheduledDarkMinute || minute < scheduledLightMinute
            }
        }
    }
    /** Alarms from an app Android does not name are never used (see [acceptUnknownAlarmSource]). */
    fun withoutUnidentifiedAlarms(): Settings = (if (acceptUnknownAlarmSource) copy(acceptUnknownAlarmSource = false) else this)
        // Nocturne no longer writes to Health Connect; a choice saved by an earlier version is switched off.
        .let { if (it.platform.healthSleepExport) it.copy(platform = it.platform.copy(healthSleepExport = false)) else it }
    fun setWakeOverride(wakeAt: ZonedDateTime, at: ZonedDateTime): Settings =
        copy(tonightOverride = TonightOverride(wakeAt.toString(), at.toString()))
    fun clearWakeOverride(): Settings = copy(tonightOverride = null, tonightWakeWindow = null)
    fun wakingDate(start: ZonedDateTime): LocalDate = manualNightDate(start).plusDays(1)

    fun wakeWindow(start: ZonedDateTime): TonightWakeWindow? = tonightWakeWindow?.takeIf {
        it.valid() && it.wakingDate == wakingDate(start).toString()
    }

    fun validWakeProtection(): WakeProtection? = wakeProtection?.takeIf { it.default.valid() }

    fun resolveWakeOverride(at: ZonedDateTime): TonightOverride? =
        tonightOverride?.takeIf { at.isBefore(ZonedDateTime.parse(it.wakeAt)) }
    /** Today's bedtime window ends at the next noon, including the morning after midnight. */
    fun chooseTonight(profileId: String, at: ZonedDateTime): Settings {
        val noon = at.toLocalDate().atTime(12, 0).atZone(at.zone)
        val end = if (at.isBefore(noon)) noon else noon.plusDays(1)
        return copy(selectedProfileId = null, tonightChoice = TonightChoice(profileId, end.toString()))
    }
    fun followSchedule(): Settings = copy(selectedProfileId = null, tonightChoice = null)
    /** Call once on load and persist: repeatedly migrating v1 would extend its expiry. */
    fun migrateTonightChoice(at: ZonedDateTime): Settings =
        if (tonightChoice == null && selectedProfileId != null) chooseTonight(selectedProfileId, at) else copy(selectedProfileId = null)
    fun resolveTonightChoice(at: ZonedDateTime): TonightChoice? =
        tonightChoice?.takeIf { at.isBefore(ZonedDateTime.parse(it.expiresAt)) }

    fun effectiveWeeklySchedule(profiles: List<Profile>): WeeklySchedule = weeklySchedule ?: WeeklySchedule.fromLegacy(profiles)

    fun migrateWeeklySchedule(profiles: List<Profile>): Settings =
        if (weeklySchedule == null) copy(weeklySchedule = effectiveWeeklySchedule(profiles)) else this

    /** A manual night belongs to its starting evening until local noon. Schedules use the calendar date. */
    fun manualNightDate(at: ZonedDateTime): LocalDate =
        if (at.hour < 12) at.toLocalDate().minusDays(1) else at.toLocalDate()

    fun resolveScheduledProfile(profiles: List<Profile>, at: ZonedDateTime): Profile? =
        profileForDay(profiles, at.dayOfWeek)

    private fun profileForDay(profiles: List<Profile>, day: DayOfWeek): Profile? {
        val schedule = effectiveWeeklySchedule(profiles)
        val assignedId = schedule.profileIdFor(day)
        return profiles.firstOrNull { it.id == assignedId } ?: profiles.firstOrNull { it.id == schedule.fallbackProfileId }
    }

    private fun chosenProfile(profiles: List<Profile>, at: ZonedDateTime): Profile? =
        resolveTonightChoice(at)?.profileId?.let { id -> profiles.firstOrNull { it.id == id } }

    fun resolveProfile(profiles: List<Profile>, at: ZonedDateTime): Profile? =
        chosenProfile(profiles, at) ?: profileForDay(profiles, manualNightDate(at).dayOfWeek)

    /** A bedtime reminder or pre-migration schedule honours its existing choice and uses the calendar weekday. */
    fun resolveBedtimeProfile(profiles: List<Profile>, at: ZonedDateTime): Profile? =
        chosenProfile(profiles, at) ?: resolveScheduledProfile(profiles, at)

    /**
     * The controls back to how a new install has them: the wake notification's buttons, Snooze and Extend, Boost and
     * every Remote quick setting. Theme, the BedJet, alarms and everything else stay as they are.
     */
    fun withDefaultControls(): Settings {
        val defaults = Settings()
        return copy(
            notificationActions = defaults.notificationActions,
            allowLockedOff = false,
            snoozeWarm = defaults.snoozeWarm, snoozeCool = defaults.snoozeCool,
            extendWarm = defaults.extendWarm, extendCool = defaults.extendCool,
            boostMinutes = defaults.boostMinutes,
            // As a new install has them: none saved, so each is its built-in (Extend is back to its default too).
            quickDefaults = defaults.quickDefaults,
            manualControls = emptyList(),
            gradualFan = defaults.gradualFan,
        )
    }

    /** True when [withDefaultControls] would change nothing. */
    val controlsAreDefault: Boolean get() = withDefaultControls() == this
}

/** The BedJet commands go to: the demo unit, the chosen real one, or null when none is chosen yet. */
fun Settings.deviceId(): String? = if (demoMode) DeviceId.DEMO else targetDevice

/** The Sleep page's movable sections, in their default order. */
val SLEEP_SECTIONS = listOf("trend", "nights", "stages", "figures", "compare", "noticed", "timeline", "history")
val SLEEP_RANGES = listOf(7, 30, 90)
