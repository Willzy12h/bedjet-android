package io.github.willzy12h.nocturne.widget

import android.content.Context
import android.os.SystemClock
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.link.LinkState
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.ui.READING_RECENT_MS
import io.github.willzy12h.nocturne.ui.tonightRunningEvidence
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.night.CommandRequest
import io.github.willzy12h.nocturne.night.compactBoostLabel
import io.github.willzy12h.nocturne.ui.captureQuickAction

fun widgetRequest(context: Context, action: WidgetAction): CommandRequest {
    // A quick preset carries its saved run; the shared capture recaptures it at each render, as the app does.
    val request = context.graph.actions.capture(requireNotNull(action.command), action.profileId, requireIdentity = true)
        .copy(origin = io.github.willzy12h.nocturne.night.CommandOrigin.WIDGET, actionPreset = action.preset)
    // Preserve the original End preset. The shared dialog derives its separately capped Temporary copy.
    // Idle actions retain the same behaviour as the other quick entries, which do not show this choice.
    return request.copy(actionPreset = captureQuickAction(context.graph, request)?.end?.actionPreset)
}
fun configuredWidgetAction(context: Context, command: io.github.willzy12h.nocturne.night.NightActions.Command,
    label: String, profile: String?): WidgetAction {
    val saved = profile?.let { context.graph.repository.profile(it) }
    val shown = when {
        profile != null && saved == null -> context.getString(io.github.willzy12h.nocturne.R.string.feature_deleted_profile)
        saved != null -> context.getString(io.github.willzy12h.nocturne.R.string.feature_start_profile, saved.name)
        command == io.github.willzy12h.nocturne.night.NightActions.Command.BOOST ->
            compactBoostLabel(context, context.graph.repository.settings.value.boostMinutes)
        command == io.github.willzy12h.nocturne.night.NightActions.Command.TURBO ->
            context.getString(io.github.willzy12h.nocturne.R.string.widget_turbo_duration, 10)
        else -> label
    }
    return WidgetAction(shown, command, profile)
}

fun widgetWake(context: Context, night: io.github.willzy12h.nocturne.core.night.ActiveNight?,
    runtime: io.github.willzy12h.nocturne.night.RuntimeState = context.graph.repository.runtime.value): String {
    if (night == null) return context.getString(io.github.willzy12h.nocturne.R.string.feature_no_wake)
    when (widgetConfidence(context, night, runtime)) {
        io.github.willzy12h.nocturne.core.night.Confidence.UNKNOWN -> return context.getString(io.github.willzy12h.nocturne.R.string.widget_wake_unknown)
        io.github.willzy12h.nocturne.core.night.Confidence.FAILED -> return context.getString(io.github.willzy12h.nocturne.R.string.widget_wake_failed)
        io.github.willzy12h.nocturne.core.night.Confidence.PENDING -> return context.getString(io.github.willzy12h.nocturne.R.string.feature_pending_wake)
        io.github.willzy12h.nocturne.core.night.Confidence.CONFIRMED -> Unit
    }
    if (night.pending != null || context.graph.actions.wakeChangePending(night, runtime))
        return context.getString(io.github.willzy12h.nocturne.R.string.feature_pending_wake)
    // A kept manual run has no wake programme; it runs until its own end.
    if (night.trackingManual) return if (!java.time.ZonedDateTime.parse(night.endsAt).isAfter(context.graph.now()))
        context.getString(io.github.willzy12h.nocturne.R.string.feature_no_wake)
        else context.getString(io.github.willzy12h.nocturne.R.string.feature_manual_until,
            io.github.willzy12h.nocturne.ui.Format.dayClock(java.time.ZonedDateTime.parse(night.endsAt)))
    if (!java.time.ZonedDateTime.parse(night.wakeAt).isAfter(context.graph.now()))
        return context.getString(io.github.willzy12h.nocturne.R.string.feature_no_wake)
    return context.getString(io.github.willzy12h.nocturne.R.string.feature_wake,
        io.github.willzy12h.nocturne.ui.Format.dayClock(java.time.ZonedDateTime.parse(night.wakeAt)))
}
fun widgetMode(context: Context, observation: io.github.willzy12h.nocturne.platform.DeviceObservation?): String {
    if (observation == null || observation.device != context.graph.repository.settings.value.deviceId()) return context.getString(io.github.willzy12h.nocturne.R.string.feature_unknown)
    val age=java.time.Duration.between(java.time.ZonedDateTime.parse(observation.at),context.graph.now()).toMinutes().coerceAtLeast(0)
    // The observation keeps the enum's name; the caption shows the mode in words, or Unknown for a name this version lacks.
    val mode=runCatching { io.github.willzy12h.nocturne.core.protocol.Mode.valueOf(observation.mode) }.getOrNull()
        ?: return context.getString(io.github.willzy12h.nocturne.R.string.feature_unknown)
    return context.getString(io.github.willzy12h.nocturne.R.string.feature_mode_age,
        context.getString(io.github.willzy12h.nocturne.ui.Format.modeNameRes(mode)),age,java.time.ZonedDateTime.parse(observation.at).let { "${io.github.willzy12h.nocturne.ui.Format.shortDay(it)} ${io.github.willzy12h.nocturne.ui.Format.clockWithOffset(it)}" })
}


internal fun widgetHeadline(context: Context, observation: io.github.willzy12h.nocturne.platform.DeviceObservation?): String {
    val mode = observation?.takeIf { it.device == context.graph.repository.settings.value.deviceId() }
        ?.mode?.let { runCatching { io.github.willzy12h.nocturne.core.protocol.Mode.valueOf(it) }.getOrNull() }
        ?: return context.getString(io.github.willzy12h.nocturne.R.string.feature_unknown)
    return context.getString(io.github.willzy12h.nocturne.R.string.widget_last_mode,
        context.getString(io.github.willzy12h.nocturne.ui.Format.modeNameRes(mode)))
}

internal fun widgetReportTime(context: Context, observation: io.github.willzy12h.nocturne.platform.DeviceObservation?): String {
    val at = observation?.takeIf { it.device == context.graph.repository.settings.value.deviceId() }?.at
        ?.let { runCatching { java.time.ZonedDateTime.parse(it) }.getOrNull() }
        ?: return context.getString(io.github.willzy12h.nocturne.R.string.widget_no_report)
    return context.getString(io.github.willzy12h.nocturne.R.string.widget_report_time,
        "${io.github.willzy12h.nocturne.ui.Format.shortDay(at)} ${io.github.willzy12h.nocturne.ui.Format.clockWithOffset(at)}")
}

internal fun widgetTemperature(context: Context, compact: Boolean = false): String {
    val graph = context.graph
    val settings = graph.repository.settings.value
    val report = graph.link.latestSourcedStatus()?.takeIf { it.isFrom(settings.deviceId()) }
        ?: return context.getString(if (compact) io.github.willzy12h.nocturne.R.string.widget_temperature_unknown_short
            else io.github.willzy12h.nocturne.R.string.widget_temperature_unknown)
    return context.getString(if (compact) io.github.willzy12h.nocturne.R.string.widget_room_temperature_short
        else io.github.willzy12h.nocturne.R.string.widget_room_temperature,
        io.github.willzy12h.nocturne.ui.Format.temp(report.status.ambientTemperature, settings.fahrenheit,
            io.github.willzy12h.nocturne.ui.Format.Words { id, args -> context.getString(id, *args) }))
}

/** A retained receipt can downgrade only its exact night/target; a new pending command remains pending. */
private fun widgetConfidence(context: Context, night: io.github.willzy12h.nocturne.core.night.ActiveNight,
    runtime: io.github.willzy12h.nocturne.night.RuntimeState): io.github.willzy12h.nocturne.core.night.Confidence =
    if (night.confidence == io.github.willzy12h.nocturne.core.night.Confidence.CONFIRMED &&
        context.graph.actions.hasProgrammeUncertainty(night)) io.github.willzy12h.nocturne.core.night.Confidence.UNKNOWN
    else runtime.unresolvedSlotWrite?.takeIf { it.displaced == night.identity }?.confidence ?: night.confidence

/** One snapshot per redraw. A dated reading may outlive a connection, but never lights a live control. */
internal data class WidgetReading(val last: DeviceStatus?, val fresh: DeviceStatus?, val step: Mode?, val manual: Boolean = false)

internal fun widgetReading(context: Context, active: ActiveNight?, link: WidgetLinkState): WidgetReading =
    quickSurfaceReading(context, active, allowLive = link == WidgetLinkState.AWAKE)

/** Quick Settings has no widget sleep state. Both surfaces still require the same current unit and receipt. */
internal fun quickSurfaceReading(context: Context, active: ActiveNight?, allowLive: Boolean): WidgetReading {
    val graph = context.graph
    val settings = graph.repository.settings.value
    val target = settings.deviceId()
    val report = graph.link.latestSourcedStatus()?.takeIf {
        if (settings.demoMode) it.isFrom(target) else target != null && DeviceId.same(it.source, target)
    } ?: return WidgetReading(null, null, null)
    val age = report.measuredAtElapsedMs?.let { SystemClock.elapsedRealtime() - it }
    val fresh = report.status.takeIf {
        allowLive && graph.link.state.value == LinkState.READY &&
            (settings.demoMode || (age != null && age in 0 until READING_RECENT_MS))
    }
    val tracked = active?.takeIf {
        it.pending == null && it.actualEnd == null && DeviceId.same(it.deviceId, target) &&
            it.confidence == io.github.willzy12h.nocturne.core.night.Confidence.CONFIRMED &&
            widgetConfidence(context, it, graph.repository.runtime.value) == it.confidence
    }
    val step = if (tracked == null || fresh == null) null else
        tonightRunningEvidence(tracked, tracked.confidence, target, fresh, graph.now()).currentReading?.mode
    return WidgetReading(report.status, fresh, step,
        manual = tracked?.trackingManual == true && fresh?.mode?.usesFan == true)
}

internal data class WidgetPhaseText(val title: String, val span: String? = null, val numberedShort: String? = null, val numberOnly: String? = null)

internal fun widgetPhase(context: Context, night: io.github.willzy12h.nocturne.core.night.ActiveNight?): String =
    widgetPhaseText(context, night).let { if (it.span == null) it.title else
        context.getString(io.github.willzy12h.nocturne.R.string.widget_phase_with_span, it.title, it.span) }

internal fun widgetPhaseText(context: Context, night: io.github.willzy12h.nocturne.core.night.ActiveNight?, compact: Boolean = false): WidgetPhaseText {
    if (night == null) return WidgetPhaseText(context.getString(io.github.willzy12h.nocturne.R.string.widget_no_tracked_night))
    if (widgetConfidence(context, night, context.graph.repository.runtime.value) != io.github.willzy12h.nocturne.core.night.Confidence.CONFIRMED || night.pending != null)
        return WidgetPhaseText(context.getString(io.github.willzy12h.nocturne.R.string.widget_phase_unknown))
    if (night.trackingManual) return WidgetPhaseText(context.getString(io.github.willzy12h.nocturne.R.string.widget_phase_manual))
    val now = context.graph.now()
    val plan = night.activePlan(context.graph.repository.profile(night.profileId))
        ?: return WidgetPhaseText(context.getString(io.github.willzy12h.nocturne.R.string.widget_phase_unknown))
    val (index, current) = plan.stepAt(now)
        ?: return WidgetPhaseText(context.getString(io.github.willzy12h.nocturne.R.string.widget_phase_unknown))
    val title = when (current.block) {
        io.github.willzy12h.nocturne.core.plan.Block.START -> io.github.willzy12h.nocturne.R.string.block_start
        io.github.willzy12h.nocturne.core.plan.Block.MIDDLE -> io.github.willzy12h.nocturne.R.string.block_middle
        io.github.willzy12h.nocturne.core.plan.Block.WAKE -> io.github.willzy12h.nocturne.R.string.block_wake
        io.github.willzy12h.nocturne.core.plan.Block.AFTER_WAKE -> io.github.willzy12h.nocturne.R.string.block_after_wake
        io.github.willzy12h.nocturne.core.plan.Block.TEMPORARY -> io.github.willzy12h.nocturne.R.string.temporary_block
    }
    val end = current.startsAt.plusMinutes(current.minutes.toLong())
    val span = context.getString(io.github.willzy12h.nocturne.R.string.widget_phase_span,
        current.startsAt.let { "${it.format(java.time.format.DateTimeFormatter.ofPattern("d MMM"))} ${io.github.willzy12h.nocturne.ui.Format.clock(it)}" },
        io.github.willzy12h.nocturne.ui.Format.clock(end))
    val label = when {
        compact -> context.getString(io.github.willzy12h.nocturne.R.string.widget_phase_short, context.getString(title))
        current.block == io.github.willzy12h.nocturne.core.plan.Block.TEMPORARY ->
            context.getString(io.github.willzy12h.nocturne.R.string.widget_phase, context.getString(title))
        else -> context.getString(io.github.willzy12h.nocturne.R.string.widget_phase_numbered,
            plan.firstStageNumber + index, plan.firstStageNumber + plan.steps.lastIndex, context.getString(title))
    }
    val number = if (current.block == io.github.willzy12h.nocturne.core.plan.Block.TEMPORARY) null else
        context.getString(io.github.willzy12h.nocturne.R.string.widget_stage_count, plan.firstStageNumber + index,
            plan.firstStageNumber + plan.steps.lastIndex)
    return WidgetPhaseText(label, span, number?.let { "$it · ${context.getString(title)}" }, number)
}


internal fun widgetActionDescription(context: Context, action: WidgetAction, request: CommandRequest? = null): String = when (action.command) {
    io.github.willzy12h.nocturne.night.NightActions.Command.BOOST ->
        io.github.willzy12h.nocturne.night.boostDescription(context, request?.actionPreset?.minutes ?: context.graph.repository.settings.value.boostMinutes)
    io.github.willzy12h.nocturne.night.NightActions.Command.TURBO -> io.github.willzy12h.nocturne.night.boostDescription(context, request?.actionPreset?.minutes ?: 10)
    else -> action.label
}

/** Short visible labels keep large-font rows readable; the full wording remains in their description. */
internal fun widgetWakeShort(context: Context, night: io.github.willzy12h.nocturne.core.night.ActiveNight?,
    runtime: io.github.willzy12h.nocturne.night.RuntimeState): String {
    val full = widgetWake(context, night, runtime)
    val simple = mapOf(
        io.github.willzy12h.nocturne.R.string.feature_no_wake to io.github.willzy12h.nocturne.R.string.widget_no_wake_short,
        io.github.willzy12h.nocturne.R.string.feature_pending_wake to io.github.willzy12h.nocturne.R.string.widget_wake_pending_short,
        io.github.willzy12h.nocturne.R.string.widget_wake_unknown to io.github.willzy12h.nocturne.R.string.widget_wake_unknown_short,
        io.github.willzy12h.nocturne.R.string.widget_wake_failed to io.github.willzy12h.nocturne.R.string.widget_wake_failed_short)
    simple.entries.firstOrNull { context.getString(it.key) == full }?.let { return context.getString(it.value) }
    night ?: return full
    val at = java.time.ZonedDateTime.parse(if (night.trackingManual) night.endsAt else night.wakeAt)
    return context.getString(if (night.trackingManual) io.github.willzy12h.nocturne.R.string.widget_manual_until_short
        else io.github.willzy12h.nocturne.R.string.widget_wake_short,
        io.github.willzy12h.nocturne.ui.Format.dayClock(at))
}
