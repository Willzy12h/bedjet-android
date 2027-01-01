package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.night.WakeOrigin
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime

data class WakeChoice(val time: ZonedDateTime, val fromAlarm: Boolean, val origin: WakeOrigin = if (fromAlarm) WakeOrigin.ALARM else WakeOrigin.PROFILE_DEFAULT)

/** Decides when a night ends: the next alarm when it fits the night, otherwise the profile's own wake time. */
object WakeResolver {
    /** An alarm sooner than this isn't a night's sleep, so the default wake time is used instead. */
    val MIN_NIGHT: Duration = Duration.ofHours(1)
    /** An alarm later than this belongs to another night. */
    val MAX_NIGHT: Duration = Duration.ofHours(18)

    /**
     * The one place a night's wake time is chosen from its alarm and the profile, for previews and real starts alike.
     * [policy] carries the person's alarm-app choices; [alarmOrigin] is the app that set [alarm], when known.
     * [shortestMinutes] is the shorter window a short auto-start agreed (see [AlarmPolicy.earliest]).
     */
    fun resolve(profile: Profile, now: ZonedDateTime, alarm: ZonedDateTime?, policy: AlarmPolicy = AlarmPolicy(),
        alarmOrigin: String? = null, shortestMinutes: Int? = null): WakeChoice {
        // A shared rule only refines profiles which asked to follow an alarm. A fixed profile
        // keeps its own time even if the shared usual wake is different.
        if (profile.wakeSource.useAlarm) {
            if (policy.followsPhone) policy.eligiblePhone(profile, now, alarm, alarmOrigin, shortestMinutes)?.let {
                return WakeChoice(it, true)
            }
            policy.usualWake(now)?.let { return WakeChoice(it, false) }
        }
        return WakeChoice(nextOccurrence(profile.wakeSource.defaultWakeMinute, now.plus(MIN_NIGHT)), fromAlarm = false)
    }

    /**
     * The earliest an alarm can end a night that starts at [nightStart]: [MIN_NIGHT] after the start, whatever the time
     * of day, so a nap can end on its alarm. Bedtime plays no part.
     */
    fun earliestAlarm(nightStart: ZonedDateTime): ZonedDateTime = nightStart.plus(MIN_NIGHT)

    /** A reusable profile preview begins at the next scheduled bedtime. Manual starts use the current instant. */
    fun nextBedtime(profile: Profile, now: ZonedDateTime): ZonedDateTime = nextOccurrence(profile.bedtimeMinute, now)

    /** The first time of day [minuteOfDay] at or after [from]. */
    fun nextOccurrence(minuteOfDay: Int, from: ZonedDateTime): ZonedDateTime {
        val time = LocalTime.of(minuteOfDay / 60 % 24, minuteOfDay % 60)
        val local = from.toLocalDate().atTime(time)
        val first = local.atZone(from.zone)
        if (!first.isBefore(from)) return first
        // The clock may show this time a second time when daylight saving ends.
        val second = first.withLaterOffsetAtOverlap()
        return if (!second.isBefore(from)) second else local.plusDays(1).atZone(from.zone)
    }
}
