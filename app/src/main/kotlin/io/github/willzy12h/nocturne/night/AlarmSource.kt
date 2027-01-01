package io.github.willzy12h.nocturne.night

import android.app.AlarmManager
import android.content.Context
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.core.plan.WakeResolver
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.BugTrace
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/** The next exposed alarm-clock event only. Display identification never widens acceptance. */
object AlarmSource {
    data class NextAlarm(val time: ZonedDateTime, val creator: String?, val counts: Boolean,
        val identifiedCreator: String? = creator, val creatorUid: Int? = null)

    fun describe(context: Context, settings: Settings): NextAlarm? {
        val info = context.getSystemService(AlarmManager::class.java)?.nextAlarmClock ?: return null
        val show = info.showIntent
        val creator = show?.creatorPackage
        val uid = show?.creatorUid
        val counts = io.github.willzy12h.nocturne.core.plan.AlarmPolicy(settings).acceptsSource(creator)
        val identified = identifyAlarmCreator(context, creator, uid)
        // Remembered for the alarm-app list, which can then offer an app such as a white-noise app by name.
        SeenAlarmApps.record(context, identified)
        return NextAlarm(Instant.ofEpochMilli(info.triggerTime).atZone(ZoneId.systemDefault()), creator, counts,
            identified, uid)
    }

    fun traceCandidate(trace: BugTrace, alarm: NextAlarm?, now: ZonedDateTime) {
        if (trace.state() != BugTrace.State.RECORDING) return
        if (alarm == null) {
            trace.record(BugTrace.Event.NO_CANDIDATE)
            return
        }
        val source = when (alarm.creator) {
            in samsungClockPackages -> BugTrace.Source.SAMSUNG_CLOCK
            "com.google.android.deskclock" -> BugTrace.Source.GOOGLE_CLOCK
            null, "", "android" -> BugTrace.Source.UNKNOWN
            else -> BugTrace.Source.OTHER
        }
        trace.record(BugTrace.Event.CANDIDATE, source, java.time.Duration.between(now, alarm.time).toMinutes())
    }

    fun sameCandidate(first: NextAlarm, second: NextAlarm?): Boolean =
        second != null && first.time.isEqual(second.time) && first.creator == second.creator && first.creatorUid == second.creatorUid

    /** Re-read the platform event at the owner and again before upload. Approval is one-shot. */
    fun canConfirm(reviewed: NextAlarm, current: NextAlarm?, profile: Profile, settings: Settings,
        now: ZonedDateTime): Boolean {
        val policy = io.github.willzy12h.nocturne.core.plan.AlarmPolicy(settings)
        return policy.asksAboutPhone(profile) && settings.resolveWakeOverride(now) == null &&
            sameCandidate(reviewed, current) && current != null &&
            policy.eligiblePhone(profile, now, current.time, current.creator) != null
    }

    fun next(context: Context, settings: Settings): ZonedDateTime? = describe(context, settings)?.takeIf { it.counts }?.time

    /** Export raw provenance and the separate display inference without querying or launching the show intent. */
    fun diagnostics(context: Context, settings: Settings, profile: Profile?, night: ActiveNight?, runtime: RuntimeState,
        status: NightStatus, now: ZonedDateTime): JsonObject {
        val explanation = AlarmExplanation.resolve(settings, profile, now, describe(context, settings), night, runtime, status)
        return buildJsonObject {
            put("reason", JsonPrimitive(explanation.reason.name))
            put("wakeState", JsonPrimitive(explanation.state.name))
            put("isTestRun", JsonPrimitive(night?.isTestRun == true))
            put("explanation", JsonPrimitive(explanation.description(context)))
            put("wakeAt", JsonPrimitive(explanation.wakeAt?.toString()))
            put("wakeOrigin", JsonPrimitive(explanation.wakeOrigin?.name))
            put("alarmAt", JsonPrimitive(explanation.alarm?.time?.toString()))
            put("creatorPackage", JsonPrimitive(explanation.alarm?.creator))
            put("creatorUid", explanation.alarm?.creatorUid?.let(::JsonPrimitive) ?: JsonNull)
            put("identifiedCreatorPackage", JsonPrimitive(explanation.alarm?.identifiedCreator))
            put("sourceAccepted", explanation.sourceAccepted?.let(::JsonPrimitive) ?: JsonNull)
            put("nightStart", JsonPrimitive(explanation.nightStart.toString()))
            put("windowStart", JsonPrimitive(explanation.earliestAlarm.toString()))
            put("windowEnd", JsonPrimitive(explanation.nightStart.plus(WakeResolver.MAX_NIGHT).toString()))
            put("requestedWakeAt", JsonPrimitive(explanation.requestedWakeAt?.toString()))
            put("matchesSavedWake", JsonPrimitive(explanation.matchesSavedWake))
            put("settingsTarget", JsonPrimitive(explanation.target.name))
            put("onlyNextAlarmExposed", JsonPrimitive(true))
            put("unnamedAlarms", JsonPrimitive(settings.unnamedAlarms.name))
            put("unnamedOffer", JsonPrimitive(explanation.unnamedOffer?.toString()))
        }
    }
}


internal fun AlarmSource.NextAlarm.napWakeMinute(): ZonedDateTime =
    time.withSecond(0).withNano(0)
