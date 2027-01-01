package io.github.willzy12h.nocturne.night

import android.content.Context
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.night.WakeOrigin
import io.github.willzy12h.nocturne.core.plan.AlarmPolicy
import io.github.willzy12h.nocturne.core.plan.NightPreview
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.core.plan.WakeChoice
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.WakePreference
import io.github.willzy12h.nocturne.core.store.deviceId
import java.time.ZonedDateTime
import io.github.willzy12h.nocturne.ui.Format

/** ELIGIBLE describes the current candidate, never proof that a running BedJet has applied it. */
enum class AlarmReason { ELIGIBLE, NO_ALARM, UNKNOWN_SOURCE, SOURCE_NOT_ALLOWED, OUTSIDE_GUARDED_WAKE, OUTSIDE_WINDOW, PROFILE_ALARMS_OFF, OVERRIDE, NO_PROFILE, TEST_RUN, AUTO_START,
    ALARMS_OFF, PHONE_SUGGESTION, SCHEDULE }
enum class WakeExplanationState { PREVIEW, SAVED, PENDING, FAILED, UNKNOWN, MANUAL }
enum class AlarmSettingsTarget { ALARM_SOURCES, PROFILE_WAKE, TONIGHT_WAKE,
    /** Nocturne can't see the person's alarm: explain why, and offer tonight's wake or a fixed profile wake. */
    MISSING_ALARM }

/** One assessment supplies Tonight and diagnostics. Saved wake provenance never comes from a current alarm. */
data class AlarmExplanation(
    val reason: AlarmReason,
    val state: WakeExplanationState,
    val wakeAt: ZonedDateTime?,
    val wakeOrigin: WakeOrigin?,
    val alarm: AlarmSource.NextAlarm?,
    val nightStart: ZonedDateTime,
    /** The earliest an alarm could end this night; see [AlarmPolicy.earliest]. */
    val earliestAlarm: ZonedDateTime,
    val requestedWakeAt: ZonedDateTime?,
    val sourceAccepted: Boolean?,
    val matchesSavedWake: Boolean,
    val target: AlarmSettingsTarget,
    /** With "Ask each night", the unnamed alarm that can be used for this night only with one tap; see [UnnamedAlarms]. */
    val unnamedOffer: ZonedDateTime? = null,
    val usualWakeToConfirm: Boolean = false,
) {
    companion object {
        fun resolve(settings: Settings, profile: Profile?, now: ZonedDateTime, alarm: AlarmSource.NextAlarm?,
            night: ActiveNight? = null, runtime: RuntimeState = RuntimeState(), status: NightStatus? = null,
            previewWake: WakeChoice? = null): AlarmExplanation {
            val effectiveProfile = night?.profile ?: profile
            val start = night?.startedAt?.parseTime() ?: now
            val policy = AlarmPolicy(settings)
            // A short auto-start keeps the night length it agreed when the alarm later moves (see NightRunner).
            val shortest = night?.shortAlarmNightMinutes
            val preview = if (night == null && effectiveProfile != null) previewWake ?: NightPreview.forStartNow(
                effectiveProfile, now, alarm?.time, settings.resolveWakeOverride(now), settings, alarm?.creator).wake else null
            val wake = night?.wakeAt?.parseTime() ?: preview?.time
            val origin = night?.wakeOrigin ?: preview?.origin
            val sourceAccepted = alarm?.let { policy.acceptsSource(it.creator) }
            val reason = when {
                night?.isTestRun == true -> AlarmReason.TEST_RUN
                origin == WakeOrigin.OVERRIDE -> AlarmReason.OVERRIDE
                origin == WakeOrigin.AUTO_START && night?.autoFollowAlarm != true -> AlarmReason.AUTO_START
                effectiveProfile == null -> AlarmReason.NO_PROFILE
                !(night?.autoFollowAlarm ?: effectiveProfile.wakeSource.useAlarm) -> AlarmReason.PROFILE_ALARMS_OFF
                night == null && settings.wakePreference == WakePreference.SCHEDULE -> AlarmReason.SCHEDULE
                settings.alarmApps == io.github.willzy12h.nocturne.core.store.AlarmApps.NONE -> AlarmReason.ALARMS_OFF
                alarm == null -> AlarmReason.NO_ALARM
                sourceAccepted == false && alarm.creator == null -> AlarmReason.UNKNOWN_SOURCE
                sourceAccepted == false -> AlarmReason.SOURCE_NOT_ALLOWED
                !policy.accept(alarm.time, alarm.creator, start, shortest) -> AlarmReason.OUTSIDE_WINDOW
                !policy.acceptsGuardedWake(alarm.time, effectiveProfile, start) -> AlarmReason.OUTSIDE_GUARDED_WAKE
                night == null && policy.asksAboutPhone(effectiveProfile) -> AlarmReason.PHONE_SUGGESTION
                else -> AlarmReason.ELIGIBLE
            }
            val targetDevice = settings.deviceId()
            val pendingRetime = runtime.retime?.takeIf { night != null && night.deviceId == targetDevice &&
                it.expected == night.identity && it.deviceId == targetDevice }
            val observationPending = night != null && night.deviceId == targetDevice && runtime.alarmInbox?.let {
                it.nightId == night.recordId && it.deviceId == targetDevice
            } == true
            val confidence = when {
                night?.confidence != Confidence.CONFIRMED -> night?.confidence
                status?.confidence != null && status.confidence != Confidence.CONFIRMED -> status.confidence
                pendingRetime != null || observationPending -> Confidence.PENDING
                else -> Confidence.CONFIRMED
            }
            val state = when {
                night == null -> WakeExplanationState.PREVIEW
                confidence == Confidence.PENDING -> WakeExplanationState.PENDING
                confidence == Confidence.FAILED -> WakeExplanationState.FAILED
                confidence != Confidence.CONFIRMED -> WakeExplanationState.UNKNOWN
                night.trackingManual -> WakeExplanationState.MANUAL
                else -> WakeExplanationState.SAVED
            }
            val canChooseWake = state == WakeExplanationState.PREVIEW || state == WakeExplanationState.SAVED
            val target = when {
                reason in setOf(AlarmReason.OVERRIDE, AlarmReason.OUTSIDE_WINDOW, AlarmReason.OUTSIDE_GUARDED_WAKE) && canChooseWake -> AlarmSettingsTarget.TONIGHT_WAKE
                // Some apps' alarms never reach Android's next-alarm slot, or reach it unnamed (seen on Honor phones).
                reason in setOf(AlarmReason.NO_ALARM, AlarmReason.UNKNOWN_SOURCE) && canChooseWake -> AlarmSettingsTarget.MISSING_ALARM
                reason in setOf(AlarmReason.PROFILE_ALARMS_OFF, AlarmReason.NO_ALARM) -> AlarmSettingsTarget.PROFILE_WAKE
                else -> AlarmSettingsTarget.ALARM_SOURCES
            }
            // Only offered while the wake can still change, and only for an alarm the window would allow.
            val unnamedOffer = alarm?.time?.takeIf {
                reason == AlarmReason.UNKNOWN_SOURCE && canChooseWake && policy.followsPhone &&
                    settings.unnamedAlarms == io.github.willzy12h.nocturne.core.store.UnnamedAlarms.ASK &&
                    it.isAfter(now) && policy.inWindow(it, start, shortest) &&
                    (!policy.hasGlobalProtection || policy.acceptsGuardedWake(it, effectiveProfile ?: return@takeIf false, start))
            }
            return AlarmExplanation(reason, state, wake, origin, alarm, start,
                policy.earliest(start, shortest),
                (night?.pending?.requestedWake ?: pendingRetime?.requestedWakeAt ?: pendingRetime?.alarmAt)?.parseTime(), sourceAccepted,
                state == WakeExplanationState.SAVED && origin == WakeOrigin.ALARM && alarm != null && wake != null &&
                    wake?.toInstant() == alarm?.time?.toInstant(), target, unnamedOffer,
                usualWakeToConfirm = night == null && effectiveProfile != null && origin == WakeOrigin.PROFILE_DEFAULT &&
                    (policy.asksAboutPhone(effectiveProfile) || (policy.hasGlobalProtection && policy.requiresWakeConfirmation(effectiveProfile))))
        }
    }
}

/** An alarm set by a calendar app that was not chosen in Settings: Tonight ignores it silently. An alarm from any
 * other app that isn't chosen (a white-noise or sleep app, say) gets its line naming the app, so it is easy to add. */
fun AlarmExplanation.isStrayAlarm(clockApps: List<ClockApps.App>, calendarApps: Set<String> = emptySet()): Boolean {
    val creator = alarm?.identifiedCreator ?: return false
    return reason == AlarmReason.SOURCE_NOT_ALLOWED && creator !in samsungClockPackages &&
        creator != "com.google.android.deskclock" && clockApps.none { it.packageName == creator } &&
        (creator in calendarApps || "calendar" in creator.lowercase())
}

private fun String.parseTime(): ZonedDateTime? = runCatching { ZonedDateTime.parse(this) }.getOrNull()
private fun ZonedDateTime?.clock(): String = this?.let(io.github.willzy12h.nocturne.ui.Format::clock) ?: "--:--"

/** App-facing words stay in resources; packages other than the two built-in clock sources remain identifiable. */
fun alarmSourceName(context: Context, creator: String?): String = when (creator) {
    in samsungClockPackages -> context.getString(R.string.alarm_source_samsung_clock)
    "com.google.android.deskclock" -> context.getString(R.string.alarm_source_google_clock)
    null, "", "android" -> context.getString(R.string.uat_alarm_unidentified)
    // The app's own name where Android lets us see it (clock and calendar apps are declared in the manifest).
    else -> runCatching {
        context.packageManager.run { getApplicationLabel(getApplicationInfo(creator, 0)).toString() }.ifBlank { creator }
    }.getOrDefault(creator)
}

fun AlarmExplanation.description(context: Context, includeActionHint: Boolean = true): String {
    fun text(id: Int, vararg args: Any) = context.getString(id, *args)
    val wake = if (wakeOrigin == WakeOrigin.ALARM) wakeAt?.let(Format::alarmClock) ?: "--:--" else wakeAt.clock()
    val next = alarm?.time?.let(Format::alarmClock) ?: "--:--"
    val source = alarmSourceName(context, alarm?.identifiedCreator)
    // "Ask each night": the unnamed alarm isn't ignored outright, it waits for a tap.
    fun ignored(): String = if (unnamedOffer != null) text(R.string.alarm_source_unnamed_offer, next)
        else text(if (includeActionHint) R.string.alarm_source_ignored else R.string.alarm_source_ignored_details, next, when (reason) {
        AlarmReason.UNKNOWN_SOURCE -> text(R.string.alarm_source_reason_unknown)
        // Name the app, so a stray alarm from a calendar or reminder app is easy to place.
        AlarmReason.SOURCE_NOT_ALLOWED -> text(R.string.alarm_source_reason_other_app, source)
        AlarmReason.ALARMS_OFF -> text(R.string.alarm_source_reason_alarms_off)
        AlarmReason.OUTSIDE_GUARDED_WAKE -> text(R.string.guard_outside_manual_window)
        AlarmReason.OUTSIDE_WINDOW -> text(if (alarm!!.time.isBefore(earliestAlarm))
            R.string.alarm_source_reason_too_soon else R.string.alarm_source_reason_too_late)
        AlarmReason.PROFILE_ALARMS_OFF -> text(R.string.alarm_source_reason_profile_off)
        AlarmReason.OVERRIDE -> text(R.string.alarm_source_reason_override)
        else -> error("Only a rejected candidate has an ignored-alarm description")
    })
    if (usualWakeToConfirm && state == WakeExplanationState.PREVIEW &&
        reason in setOf(AlarmReason.NO_ALARM, AlarmReason.ALARMS_OFF)) {
        return text(if (reason == AlarmReason.NO_ALARM) R.string.wake_no_alarm_confirm_usual
            else R.string.wake_alarms_off_confirm_usual, wakeAt?.let(Format::dayClock) ?: wake)
    }
    if (state == WakeExplanationState.PREVIEW) return when (reason) {
        AlarmReason.ELIGIBLE -> text(R.string.alarm_source_used, next, source)
        AlarmReason.PHONE_SUGGESTION -> {
            val time = requireNotNull(alarm).time
            val usual = requireNotNull(wakeAt)
            if (time.isEqual(usual)) text(R.string.wake_same_time, source, wake)
            else text(R.string.wake_suggestion, Format.phoneChoice(time, usual), source, wake)
        }
        AlarmReason.SCHEDULE -> text(R.string.wake_schedule_preview, wake)
        AlarmReason.NO_ALARM -> text(R.string.alarm_source_no_alarm, wakeAt?.let(Format::dayClock) ?: wake)
        AlarmReason.PROFILE_ALARMS_OFF -> if (alarm == null) text(R.string.alarm_source_profile_only, wake) else ignored()
        AlarmReason.ALARMS_OFF -> if (alarm == null) text(R.string.alarm_source_alarms_off, wake) else ignored()
        AlarmReason.OVERRIDE -> text(R.string.alarm_source_override, wake)
        AlarmReason.NO_PROFILE -> text(R.string.alarm_source_no_profile)
        else -> ignored()
    }
    val saved = text(when (state) {
        WakeExplanationState.PENDING -> R.string.alarm_source_saved_pending
        WakeExplanationState.FAILED -> R.string.alarm_source_saved_failed
        WakeExplanationState.UNKNOWN -> R.string.alarm_source_saved_unknown
        WakeExplanationState.MANUAL -> R.string.alarm_source_manual
        else -> when (wakeOrigin) {
            WakeOrigin.ALARM -> R.string.alarm_source_saved_alarm
            WakeOrigin.OVERRIDE -> R.string.alarm_source_saved_override
            WakeOrigin.AUTO_START -> R.string.auto_start_saved_wake
            else -> R.string.alarm_source_saved_profile
        }
    }, wake)
    if (reason == AlarmReason.TEST_RUN) return if (state == WakeExplanationState.SAVED)
        text(R.string.short_test_saved, wake) else text(R.string.short_test_state, saved)
    // An override needs no current alarm; keep the saved state's confidence wording.
    if (reason == AlarmReason.OVERRIDE && alarm == null) return saved
    if (reason == AlarmReason.AUTO_START) return if (alarm == null) saved else
        text(R.string.alarm_source_saved_and_current, saved, text(R.string.alarm_source_current, next, source))
    val current = when {
        alarm == null -> text(R.string.alarm_source_none)
        // Manual/uncertain states can describe a current candidate, but cannot declare it applied or unapplied.
        reason == AlarmReason.ELIGIBLE -> text(when {
            matchesSavedWake -> R.string.alarm_source_current_matches
            state == WakeExplanationState.SAVED -> R.string.alarm_source_current_not_applied
            else -> R.string.alarm_source_current
        }, next, source)
        reason == AlarmReason.NO_PROFILE -> text(R.string.alarm_source_current, next, source)
        else -> ignored()
    }
    return text(R.string.alarm_source_saved_and_current, saved, current)
}

/** The start-now preview identifies the fallback even when there is a separate, ineligible Android alarm. */
fun AlarmExplanation.startNowDescription(context: Context, suppressAlarmDetails: Boolean = false): String {
    val detail = description(context, includeActionHint = false)
    if (reason == AlarmReason.PHONE_SUGGESTION || reason == AlarmReason.SCHEDULE) return detail
    if (state != WakeExplanationState.PREVIEW || wakeOrigin != WakeOrigin.PROFILE_DEFAULT ||
        alarm == null || wakeAt == null) return detail
    val wake = Format.dayClock(wakeAt)
    if (usualWakeToConfirm) {
        val prompt = context.getString(R.string.guard_confirm_time, wake)
        return if (suppressAlarmDetails) prompt else "$detail. $prompt"
    }
    return if (suppressAlarmDetails) context.getString(R.string.wake_profile_fallback_at, wake)
        else context.getString(R.string.alarm_recheck_fallback, detail, wake)
}

/** An explicit check always reports Android's current answer, even when the selected wake did not change. */
fun AlarmExplanation.recheckDescription(context: Context): String {
    var result = description(context, includeActionHint = false)
    if (reason == AlarmReason.NO_ALARM || reason == AlarmReason.PHONE_SUGGESTION) return result
    if (state == WakeExplanationState.PREVIEW && reason == AlarmReason.ELIGIBLE)
        return context.getString(R.string.wake_recheck_follow, Format.alarmClock(requireNotNull(alarm).time),
            alarmSourceName(context, alarm.identifiedCreator))
    if (state == WakeExplanationState.PREVIEW && reason == AlarmReason.PROFILE_ALARMS_OFF && alarm != null)
        return context.getString(R.string.alarm_recheck_found, Format.alarmClock(alarm.time),
            alarmSourceName(context, alarm.identifiedCreator), context.getString(R.string.alarm_source_profile_only, wakeAt.clock()))
    if (state == WakeExplanationState.PREVIEW && wakeOrigin == WakeOrigin.PROFILE_DEFAULT && alarm != null &&
        reason != AlarmReason.SCHEDULE && reason != AlarmReason.ALARMS_OFF) {
        if (reason == AlarmReason.OUTSIDE_GUARDED_WAKE) result = context.getString(R.string.guard_outside_manual_window)
        result = if (usualWakeToConfirm) context.getString(R.string.wake_recheck_usual, result.trimEnd('.'), wakeAt.clock())
            else context.getString(R.string.alarm_recheck_fallback, result, wakeAt.clock())
    }
    val found = alarm ?: return context.getString(R.string.alarm_recheck_none, result)
    return context.getString(R.string.alarm_recheck_found, Format.alarmClock(found.time), alarmSourceName(context, found.identifiedCreator),
        result)
}
