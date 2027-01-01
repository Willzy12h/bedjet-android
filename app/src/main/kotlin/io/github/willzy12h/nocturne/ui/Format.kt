package io.github.willzy12h.nocturne.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.protocol.Mode
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

object Format {
    /**
     * Reads a string resource with its arguments. Screens pass one backed by resources ([rememberWords]); the
     * default `null` keeps the built-in English, for code and plain JVM tests that have no Context.
     */
    fun interface Words {
        fun text(@StringRes id: Int, vararg args: Any): String
    }

    /**
     * Whether times read as 22:30 or 10:30 pm. It follows the phone's own setting ([followPhoneClock]); every time the
     * app shows, on screens, notifications and widgets alike, goes through [clock] so they all agree.
     */
    @Volatile var twentyFourHour: Boolean = true
        private set

    /** Reads the phone's 12- or 24-hour setting: at start-up, when a screen opens and when the setting changes. */
    fun followPhoneClock(context: android.content.Context) {
        twentyFourHour = android.text.format.DateFormat.is24HourFormat(context)
    }

    private val formats = java.util.concurrent.ConcurrentHashMap<String, DateTimeFormatter>()
    private fun format(pattern: String): DateTimeFormatter {
        val locale = java.util.Locale.getDefault()
        return formats.getOrPut("$pattern|$locale") { DateTimeFormatter.ofPattern(pattern, locale) }
    }

    fun clock(time: java.time.temporal.TemporalAccessor): String = format(if (twentyFourHour) "HH:mm" else "h:mm a").format(time)
    fun clock(iso: String): String = runCatching { clock(ZonedDateTime.parse(iso)) }.getOrDefault("--:--")
    fun clockOfDay(minuteOfDay: Int): String = clock(java.time.LocalTime.of(minuteOfDay / 60 % 24, minuteOfDay % 60))
    /** A short day name and the time: "Wed 07:00". */
    fun dayClock(time: ZonedDateTime): String = "${format("EEE").format(time)} ${clock(time)}"
    fun dayClock(iso: String): String = runCatching { dayClock(ZonedDateTime.parse(iso)) }.getOrDefault("--:--")
    /** A saved moment, on the phone's clock: "Sun 9 Nov 2026, 20:13". The raw text if it cannot be read. */
    fun savedAt(iso: String): String = runCatching {
        val time = ZonedDateTime.parse(iso).withZoneSameInstant(java.time.ZoneId.systemDefault())
        "${format("EEE d MMM yyyy").format(time)}, ${clock(time)}"
    }.getOrDefault(iso)
    /** The short day name alone, in the phone's language. */
    fun shortDay(time: java.time.temporal.TemporalAccessor): String = format("EEE").format(time)
    /** Round only the displayed phone alarm, keeping scheduling and comparisons on the original instant. */
    fun alarmDisplayTime(time: ZonedDateTime): ZonedDateTime =
        time.plusSeconds(30).truncatedTo(java.time.temporal.ChronoUnit.MINUTES)

    fun alarmClock(time: ZonedDateTime): String = clock(alarmDisplayTime(time))
    fun exactAlarmClock(time: ZonedDateTime): String = format(if (twentyFourHour) "HH:mm:ss" else "h:mm:ss a").format(time)
    fun alarmDayClock(time: ZonedDateTime): String = dayClock(alarmDisplayTime(time))

    /** A choice between two distinct times must not offer a pair of identical rounded labels. */
    fun phoneChoice(time: ZonedDateTime, usual: ZonedDateTime): String =
        if (!time.isEqual(usual) && alarmClock(time) == clock(usual)) exactAlarmClock(time) else alarmClock(time)

    /** The time with its UTC offset, where the zone matters: "07:00 +01:00". */
    fun clockWithOffset(time: ZonedDateTime): String = "${clock(time)} ${format("XXX").format(time)}"

    fun duration(minutes: Int, words: Words? = null): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> words?.text(R.string.minutes_short, m) ?: "$m min"
            m == 0 -> words?.text(R.string.duration_hours, h) ?: "$h h"
            else -> words?.text(R.string.duration_hours_minutes, h, m) ?: "$h h $m min"
        }
    }

    /** Half-degrees Celsius as the person likes to read them. */
    fun temp(halfCelsius: Int, fahrenheit: Boolean, words: Words? = null): String {
        val celsius = halfCelsius / 2.0
        if (fahrenheit) {
            // Adjacent half-degrees are 0.9°F apart. Only the two colliding labels need a decimal.
            val tenths = halfCelsius * 9 + 320
            val rounded = (tenths / 10.0).roundToInt()
            val degrees = if (Math.floorMod(tenths, 10) in 4..5) (tenths / 10.0).toString() else rounded.toString()
            return words?.text(R.string.temp_fahrenheit, degrees) ?: "$degrees°F"
        }
        val number = if (halfCelsius % 2 == 0) celsius.roundToInt().toString() else celsius.toString()
        return words?.text(R.string.temp_celsius, number) ?: "$number°C"
    }

    /** The mode's name as a resource, for surfaces outside Compose such as widgets. */
    @StringRes
    fun modeNameRes(mode: Mode): Int = when (mode) {
        Mode.STANDBY -> R.string.mode_off
        Mode.HEAT -> R.string.mode_heat
        Mode.TURBO -> R.string.mode_turbo
        Mode.EXTENDED_HEAT -> R.string.mode_long_heat
        Mode.COOL -> R.string.mode_cool
        Mode.DRY -> R.string.mode_dry
        Mode.WAIT -> R.string.mode_pause
    }

    /** The mode's name: the mode_* resource through [words], else the same words in English for Context-free callers. */
    fun modeName(mode: Mode, words: Words? = null): String = words?.text(modeNameRes(mode)) ?: when (mode) {
        Mode.STANDBY -> "Off"
        Mode.HEAT -> "Heat"
        Mode.TURBO -> "Turbo"
        Mode.EXTENDED_HEAT -> "Long heat"
        Mode.COOL -> "Cool"
        Mode.DRY -> "Dry"
        Mode.WAIT -> "Pause"
    }
}

/** The mode's name from resources, for screens. */
@Composable
fun modeName(mode: Mode): String = stringResource(Format.modeNameRes(mode))

/** [Format.Words] backed by this screen's resources; refreshed when the configuration (and so the locale) changes. */
@Composable
fun rememberWords(): Format.Words {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(context, configuration) { Format.Words { id, args -> context.getString(id, *args) } }
}

/** [Format.temp] in the screen's resources. */
@Composable
fun tempText(halfCelsius: Int, fahrenheit: Boolean): String = Format.temp(halfCelsius, fahrenheit, rememberWords())

/** [Format.duration] in the screen's resources. */
@Composable
fun durationText(minutes: Int): String = Format.duration(minutes, rememberWords())
