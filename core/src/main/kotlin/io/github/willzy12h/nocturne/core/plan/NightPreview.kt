package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.WakePreference
import io.github.willzy12h.nocturne.core.night.WakeOrigin
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.ZonedDateTime

@Serializable data class TonightOverride(val wakeAt: String, val setAt: String) {
    /** When it lapses by itself: at its own wake time (see Settings.resolveWakeOverride), for the UI's expiry note. */
    val expiresAt: String get() = wakeAt
}
@Serializable data class TonightChoice(val profileId: String, val expiresAt: String)

/** Attribution and window shared by start and re-time. An alarm is accepted from [WakeResolver.earliestAlarm]
 * (1 h after the start) up to exactly 18 h after the start.
 * [shortestMinutes] is a window an auto-started night saved by 1.1.0-beta.3 or beta.4 agreed: it can only make the
 * earliest point sooner, never later, so a night running across the upgrade is not stricter than any other. */
class AlarmPolicy(private val settings: Settings = Settings()) {
    fun acceptsSource(origin: String?): Boolean = when {
        settings.alarmApps == io.github.willzy12h.nocturne.core.store.AlarmApps.NONE -> false
        // The retired flag still answers for core callers that state it; the app always saves it off.
        origin == null -> settings.unnamedAlarms == io.github.willzy12h.nocturne.core.store.UnnamedAlarms.ALWAYS ||
            settings.acceptUnknownAlarmSource
        else -> origin in settings.alarmPackages
    }
    fun accept(alarm: ZonedDateTime?, origin: String?, nightStart: ZonedDateTime, shortestMinutes: Int? = null): Boolean =
        alarm != null && acceptsSource(origin) && inWindow(alarm, nightStart, shortestMinutes)
    val hasGlobalProtection: Boolean get() = settings.validWakeProtection() != null

    fun usualWake(start: ZonedDateTime): ZonedDateTime? {
        val date = settings.wakingDate(start)
        val minute = settings.validWakeProtection()?.rule(date.dayOfWeek)?.usualMinute ?: return null
        return date.atStartOfDay().plusMinutes(minute.toLong()).atZone(start.zone)
    }

    val followsPhone: Boolean get() = settings.wakePreference == WakePreference.FOLLOW_PHONE

    fun asksAboutPhone(profile: Profile): Boolean =
        profile.wakeSource.useAlarm && settings.wakePreference == WakePreference.CONFIRM_PHONE

    fun requiresWakeConfirmation(profile: Profile): Boolean =
        asksAboutPhone(profile) || (followsPhone && profile.wakeSource.useAlarm &&
            (hasGlobalProtection || profile.wakeSource.usesWakeGuard))

    /** A preference cannot make an otherwise ineligible phone event a usable wake. */
    fun eligiblePhone(profile: Profile, start: ZonedDateTime, alarm: ZonedDateTime?, origin: String?,
        shortestMinutes: Int? = null): ZonedDateTime? = alarm?.takeIf {
        profile.wakeSource.useAlarm && settings.wakePreference != WakePreference.SCHEDULE &&
            accept(it, origin, start, shortestMinutes) && acceptsGuardedWake(it, profile, start)
    }

    fun acceptsGuardedWake(alarm: ZonedDateTime, profile: Profile, start: ZonedDateTime? = null): Boolean {
        settings.validWakeProtection()?.let { protection ->
            val at = start ?: return false
            val date = settings.wakingDate(at)
            val local = alarm.withZoneSameInstant(at.zone)
            if (local.toLocalDate() != date) return false
            val rule = protection.rule(date.dayOfWeek)
            val temporary = settings.wakeWindow(at)
            val first = date.atStartOfDay().plusMinutes((temporary?.firstMinute ?: rule.firstMinute).toLong())
            val last = date.atStartOfDay().plusMinutes((temporary?.lastMinute ?: rule.lastMinute).toLong())
            return local.toLocalDateTime() in first..last
        }
        if (!profile.wakeSource.usesWakeGuard) return true
        val day = alarm.toLocalDate()
        return (-1L..1L).any { shift ->
            val center = day.plusDays(shift).atStartOfDay().plusMinutes(profile.wakeSource.defaultWakeMinute.toLong())
            Duration.between(center, alarm.toLocalDateTime()).abs() <= Duration.ofHours(2)
        }
    }
    fun inWindow(alarm: ZonedDateTime, nightStart: ZonedDateTime, shortestMinutes: Int? = null): Boolean =
        !alarm.isBefore(earliest(nightStart, shortestMinutes)) &&
            Duration.between(nightStart, alarm) <= WakeResolver.MAX_NIGHT
    fun earliest(nightStart: ZonedDateTime, shortestMinutes: Int? = null): ZonedDateTime =
        WakeResolver.earliestAlarm(nightStart).let { usual ->
            shortestMinutes?.let { minOf(usual, nightStart.plusMinutes(it.toLong())) } ?: usual
        }
}

data class Preview(val plan: Plan?, val wake: WakeChoice, val refusalReason: String?,
    val durationProblem: NightDurationProblem? = null,
    /** Eligible alternative for explicit review only. It cannot authorise a Start. */
    val phoneSuggestion: ZonedDateTime? = null) {
    /** A review draft is never a start decision. A guarded Start still needs the explicit wake
     * confirmation. Both display and local slider saves must use the same dated, viable plan. */
    fun planForEditing(profile: Profile, now: ZonedDateTime, settings: Settings): Plan? {
        plan?.let { return it }
        if (durationProblem != NightDurationProblem.CONFIRM_WAKE) return null
        val length = Duration.between(now, wake.time)
        if (length < WakeResolver.MIN_NIGHT || length > WakeResolver.MAX_NIGHT) return null
        return try {
            val base = PlanCompiler.compile(profile, now, wake.time)
            settings.tonightStageFans?.applyTo(base, profile, settings) ?: base
        } catch (_: PlanException) { null }
    }
}
object NightPreview {
    /** Nearest compilable whole minute on each side, bounded by the normal night window.
     * Never substitute a suggestion for the user's wake, including when a required stage no longer fits. */
    fun alternatives(profile: Profile, now: ZonedDateTime, requested: ZonedDateTime, settings: Settings): List<Plan> {
        val first = now.plus(WakeResolver.MIN_NIGHT).plusSeconds(59).plusNanos(999_999_999)
            .truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
        val last = now.plus(WakeResolver.MAX_NIGHT).truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
        fun nearest(direction: Long): Plan? {
            var time = requested.withZoneSameInstant(now.zone).truncatedTo(java.time.temporal.ChronoUnit.MINUTES)
            if (time.isEqual(requested) || direction > 0) time = time.plusMinutes(direction)
            time = if (direction < 0) minOf(time, last) else maxOf(time, first)
            while (!time.isBefore(first) && !time.isAfter(last)) {
                val choice = TonightOverride(time.toString(), now.toString())
                val plan = forStartNow(profile, now, null, choice, settings).plan
                if (plan != null) return plan
                time = time.plusMinutes(direction)
            }
            return null
        }
        return listOfNotNull(nearest(-1), nearest(1))
    }

    fun forStartNow(profile: Profile, now: ZonedDateTime, alarm: ZonedDateTime?, override: TonightOverride? = null,
        settings: Settings = Settings(), alarmOrigin: String? = null, scheduledStart: ZonedDateTime? = null, tonightFans: Boolean = false,
        confirmedPhoneWake: ZonedDateTime? = null): Preview {
        // A due automatic occurrence was agreed at its scheduled start. Compile only the time actually left.
        val windowStart = scheduledStart?.takeIf { !it.isAfter(now) && now.isBefore(it.plusMinutes(15)) } ?: now
        val overrideTime = override?.let { ZonedDateTime.parse(it.wakeAt) }?.takeIf { it.isAfter(now) }
        val policy = AlarmPolicy(settings)
        val suggestion = if (overrideTime == null && policy.asksAboutPhone(profile))
            policy.eligiblePhone(profile, windowStart, alarm, alarmOrigin) else null
        val wake = when {
            overrideTime != null -> WakeChoice(overrideTime, false, WakeOrigin.OVERRIDE)
            confirmedPhoneWake != null && suggestion?.isEqual(confirmedPhoneWake) == true -> WakeChoice(suggestion, true)
            else -> WakeResolver.resolve(profile, windowStart, alarm, policy, alarmOrigin)
        }
        if (policy.requiresWakeConfirmation(profile) && overrideTime == null && !wake.fromAlarm)
            return Preview(null, wake, NightDurationProblem.CONFIRM_WAKE.name, NightDurationProblem.CONFIRM_WAKE, suggestion)
        val length = Duration.between(windowStart, wake.time)
        if (!wake.time.isAfter(now) || length < WakeResolver.MIN_NIGHT || length > WakeResolver.MAX_NIGHT) {
            return Preview(null, wake, NightDurationProblem.OUTSIDE_WINDOW.name, NightDurationProblem.OUTSIDE_WINDOW)
        }
        return try {
            val plan = PlanCompiler.compile(profile, now, wake.time)
            val edits = settings.tonightStageFans.takeIf { tonightFans }
            Preview(edits?.applyTo(plan, profile, settings) ?: plan, wake, null)
        }
        catch (e: PlanException) { Preview(null, wake, e.message, (e as? NightDurationException)?.problem) }
    }
}

/** Check both supported night-length extremes, including Heat splitting and Turbo chaining. */
object ProfileValidation {
    fun validate(profile: Profile): List<String> {
        val start = ZonedDateTime.parse("2000-01-01T20:00:00Z")
        return listOf(1L, 18L).mapNotNull { hours ->
            try { PlanCompiler.compile(profile, start, start.plusHours(hours)); null }
            catch (e: PlanException) { e.message }
        }.distinct()
    }
}
