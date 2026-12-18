package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.link.LinkState
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.ChangeKind
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.night.WakeOrigin
import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.night.NightStatus
import io.github.willzy12h.nocturne.night.RuntimeState
import java.time.ZonedDateTime

internal data class TonightRunningEvidence(
    val confirmedPlan: Plan? = null,
    val stepIndex: Int? = null,
    val currentReading: DeviceStatus? = null,
    val markerAt: ZonedDateTime? = null,
) {
    val confirmedPause: Boolean get() = currentReading?.mode == Mode.WAIT &&
        stepIndex?.let { confirmedPlan?.steps?.getOrNull(it)?.step?.mode } == Mode.WAIT
}

/** Only a matching live report can place the current step on a previously confirmed programme. */
internal fun tonightRunningEvidence(night: ActiveNight?, confidence: Confidence?, target: String?,
    currentReport: DeviceStatus?, now: ZonedDateTime): TonightRunningEvidence {
    val plan = night?.takeIf {
        it.actualEnd == null && !it.trackingManual && it.pending == null && it.confidence == Confidence.CONFIRMED &&
            confidence == Confidence.CONFIRMED && DeviceId.same(it.deviceId, target)
    }?.appliedPlan()
    val stepIndex = if (plan != null && currentReport != null) reportedStepIndex(plan, currentReport, now) else null
    return TonightRunningEvidence(plan, stepIndex, currentReport.takeIf { stepIndex != null }, now.takeIf { stepIndex != null })
}

@Composable
internal fun rememberTonightRunningEvidence(model: AppViewModel, night: ActiveNight?, status: NightStatus,
    settings: Settings, now: ZonedDateTime): TonightRunningEvidence {
    if (night == null) return TonightRunningEvidence()
    val reading by model.status.collectAsStateWithLifecycle()
    val live by model.hasLiveStatus.collectAsStateWithLifecycle()
    val link by model.linkState.collectAsStateWithLifecycle()
    val fresh by model.readingFresh.collectAsStateWithLifecycle()
    val current = reading.takeIf { live && link == LinkState.READY && (settings.demoMode || fresh) }
    // Reports can arrive immediately at a transition, between Tonight's clock ticks.
    return tonightRunningEvidence(night, status.confidence, settings.deviceId(), current, if (current != null) model.now() else now)
}

/** The mode is only supplied by the matching report or its bounded, display-only hold. */
internal fun tonightHeroTitle(mode: Mode?, confidence: Confidence, change: ChangeKind?,
    refresh: TonightRefreshState?): Int = when {
    confidence == Confidence.PENDING && change == ChangeKind.START -> R.string.lake_starting
    confidence == Confidence.PENDING && change == ChangeKind.RESUME -> R.string.lake_resuming
    // The app already accepted the edit. This is not a routine foreground refresh.
    confidence == Confidence.PENDING && (change == ChangeKind.REAPPLY || change == ChangeKind.STAGE_FAN) ->
        R.string.quiet_change_pending
    confidence == Confidence.FAILED && change == ChangeKind.START -> R.string.lake_start_failed
    confidence == Confidence.FAILED && change == ChangeKind.RESUME -> R.string.lake_resume_failed
    confidence == Confidence.UNKNOWN || confidence == Confidence.FAILED ||
        refresh == TonightRefreshState.UNAVAILABLE -> R.string.tonight_refresh_unavailable
    confidence == Confidence.PENDING || refresh == TonightRefreshState.CHECKING -> R.string.tonight_refresh_checking
    mode == Mode.WAIT -> R.string.tonight_planned_pause
    mode?.usesFan == true -> R.string.lake_running
    else -> R.string.tonight_refresh_unavailable
}

internal data class TonightPendingWakeChange(
    val requestedWake: ZonedDateTime?,
    val isPhoneAlarm: Boolean,
    val lastConfirmedPlan: Plan?,
)

internal fun pendingTonightWakeChange(night: ActiveNight, status: NightStatus, runtime: RuntimeState, target: String?,
    acceptedAlarm: ZonedDateTime?): TonightPendingWakeChange? {
    if (night.actualEnd != null || night.isNap || night.isTestRun || night.trackingManual ||
        !DeviceId.same(night.deviceId, target) || status.confidence !in setOf(Confidence.CONFIRMED, Confidence.PENDING)) return null
    val write = night.pending?.takeIf {
        it.expected == night.identity && (it.kind == ChangeKind.RETIME ||
            (it.kind == ChangeKind.REAPPLY && it.requestedWake != night.wakeAt && it.requestedWake != null))
    }
    val priorProgramme = night.confidence == Confidence.CONFIRMED ||
        (night.confidence == Confidence.PENDING && write != null)
    if (!priorProgramme) return null
    val queued = runtime.retime?.takeIf { it.expected == night.identity && DeviceId.same(it.deviceId, target) }
    val observed = runtime.alarmInbox?.let { it.nightId == night.recordId && DeviceId.same(it.deviceId, target) } == true
    if (write == null && queued == null && !observed) return null
    val requested = (write?.requestedWake ?: queued?.requestedWakeAt ?: queued?.alarmAt).parsedTime()
    val alarm = acceptedAlarm?.takeUnless { night.wakeAt.parsedTime()?.isEqual(it) == true }
    val wake = requested ?: alarm.takeIf { observed && write == null && queued == null }
    return TonightPendingWakeChange(wake, wake != null && alarm?.isEqual(wake) == true, night.appliedPlan())
}

private fun ActiveNight.appliedPlan(): Plan? =
    runCatching { applied.plan() }.getOrNull()?.takeIf { it.steps.isNotEmpty() }

private fun String?.parsedTime(): ZonedDateTime? = this?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }

@Composable
internal fun TonightRunningStatus(night: ActiveNight, status: NightStatus, runtime: RuntimeState, settings: Settings,
    profileName: String, phoneAlarm: ZonedDateTime?, evidence: TonightRunningEvidence, now: ZonedDateTime, showReading: Boolean = true,
    refreshState: TonightRefreshState? = null, heroShowsStatus: Boolean = false, compact: Boolean = false, editScope: String? = null,
    nameInHeader: Boolean = false) {
    val sameTarget = DeviceId.same(night.deviceId, settings.deviceId())
    val confidence = (status.confidence ?: night.confidence).takeIf { sameTarget } ?: Confidence.UNKNOWN
    val pendingWake = pendingTonightWakeChange(night, status, runtime, settings.deviceId(), phoneAlarm)
    val pendingStart = confidence == Confidence.PENDING && night.pending?.kind == ChangeKind.START
    val pendingResume = confidence == Confidence.PENDING && night.pending?.kind == ChangeKind.RESUME
    val current = evidence.currentReading
    val headline = when {
        pendingStart -> R.string.tonight_running_start_pending
        pendingResume -> R.string.tonight_resume_checking
        pendingWake?.isPhoneAlarm == true -> R.string.tonight_running_alarm_pending
        pendingWake != null -> R.string.tonight_running_wake_pending
        refreshState == TonightRefreshState.UNAVAILABLE -> R.string.tonight_refresh_unavailable
        refreshState == TonightRefreshState.CHECKING -> R.string.tonight_refresh_checking
        refreshState == TonightRefreshState.HOLDING -> R.string.midnight_night_programme
        evidence.confirmedPause -> R.string.tonight_pause_confirmed
        current != null -> R.string.tonight_running_confirmed
        confidence == Confidence.PENDING -> R.string.tonight_state_pending
        confidence == Confidence.FAILED -> R.string.tonight_state_failed
        confidence == Confidence.UNKNOWN -> R.string.tonight_state_unknown
        night.trackingManual -> R.string.tonight_state_manual
        evidence.confirmedPlan?.start?.isAfter(now) == true -> R.string.tonight_running_scheduled
        else -> R.string.tonight_running_awaiting_status
    }
    val tokens = paletteTokens
    if (!heroShowsStatus || pendingWake != null || night.trackingManual || headline == R.string.tonight_running_scheduled) Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Dot(tokens.visible(if (current != null) tokens.accent else tokens.warn, tokens.surface), sizeDp = 8)
        Text(stringResource(headline), Modifier.testTag("tonight-running-state"), color = tokens.ink,
            style = MaterialTheme.typography.labelLarge)
    }
    val name = if (pendingStart) night.pending?.intended?.profile?.name ?: profileName else profileName
    if (!nameInHeader) Column(Modifier.then(if (compact) Modifier.heightIn(min = 48.dp) else Modifier),
        verticalArrangement = Arrangement.Center) {
        Text(name, Modifier.semantics { heading() }, color = tokens.ink,
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (editScope != null) Text(editScope, color = tokens.ink2, style = MaterialTheme.typography.labelSmall)
    }
    if (current != null && showReading) {
        val plan = requireNotNull(evidence.confirmedPlan)
        val step = requireNotNull(evidence.stepIndex)
        val next = nextReportedStep(plan, current, step, requireNotNull(evidence.markerAt))
        val summary = observedMode(current, current = true, boost = false)
        Text(listOfNotNull(summary, next?.let { nextChange(current, it.step, it.startsAt, settings.fahrenheit) }).joinToString("\n"),
            Modifier.testTag("home-run-status"), color = tokens.ink2, style = MaterialTheme.typography.bodyMedium)
    }
    if (pendingStart && !heroShowsStatus) Note(stringResource(R.string.tonight_running_start_waiting))
    if (pendingWake != null) {
        pendingWake.requestedWake?.let {
            TonightRunningFact(if (pendingWake.isPhoneAlarm) R.string.tonight_running_phone_alarm else R.string.tonight_running_requested_wake,
                if (pendingWake.isPhoneAlarm) Format.alarmDayClock(it) else Format.dayClock(it))
        }
        pendingWake.lastConfirmedPlan?.let {
            TonightRunningFact(R.string.tonight_running_last_wake, Format.dayClock(it.wake))
            TonightRunningFact(R.string.tonight_running_last_off, Format.dayClock(it.end))
        }
        Note(stringResource(R.string.tonight_running_wake_waiting))
    }
    status.reason?.takeIf { sameTarget && confidence != Confidence.CONFIRMED }?.let { Note(it) }
}

@Composable
internal fun TonightRunningWake(night: ActiveNight, evidence: TonightRunningEvidence, now: ZonedDateTime, onWake: (() -> Unit)?) {
    val plan = evidence.confirmedPlan?.takeIf { it.end.isAfter(now) } ?: return
    if (night.isTestRun) return
    val wakeSource = when {
        night.isNap -> null
        night.wakeOrigin == WakeOrigin.ALARM -> R.string.tonight_running_phone_alarm
        night.wakeOrigin == WakeOrigin.OVERRIDE -> R.string.gpt12_wake_override
        night.wakeOrigin == WakeOrigin.AUTO_START -> R.string.wake_origin_auto_start
        else -> R.string.gpt12_wake_profile_fallback
    }
    val wake = if (!night.isNap && night.wakeOrigin == WakeOrigin.ALARM &&
        night.wakeAt.parsedTime()?.isEqual(plan.wake) == true) Format.alarmDayClock(plan.wake) else Format.dayClock(plan.wake)
    TonightRunningFact(if (night.isNap) R.string.nap_wake else R.string.tonight_running_wake,
        if (wakeSource == null) wake else stringResource(R.string.tonight_running_wake_source, wake, stringResource(wakeSource)),
        Modifier.testTag("tonight-fixed-wake").then(if (onWake == null) Modifier else
            Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.parity_change_wake), onClick = onWake)
                .heightIn(min = 48.dp)))
}

@Composable
internal fun TonightAfterWake(night: ActiveNight, evidence: TonightRunningEvidence, settings: Settings, now: ZonedDateTime) {
    val plan = evidence.confirmedPlan?.takeIf { it.end.isAfter(now) } ?: return
    if (night.isTestRun) return
    val afterWake = plan.steps.filter { it.block == Block.AFTER_WAKE }
    if (afterWake.isEmpty()) return
    val first = afterWake.first().step
    val mode = first.mode.takeIf { mode -> afterWake.all { it.step.mode == mode } }
    val off = Format.dayClock(plan.end)
    TonightRunningFact(R.string.tonight_running_after_wake, if (mode == null)
        stringResource(R.string.run_status_planned_off, off)
        else {
            val target = first.temperature.takeIf { mode.usesTemperature && afterWake.all { it.step.temperature == first.temperature } }
            val action = if (target == null) modeName(mode) else "${modeName(mode)} ${tempText(target, settings.fahrenheit)}"
            stringResource(R.string.tonight_running_after_wake_mode, action, off)
        })
}

@Composable
private fun TonightRunningFact(label: Int, value: String, modifier: Modifier = Modifier) {
    val tokens = paletteTokens
    Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.weight(1f), color = tokens.ink2, style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(1f), color = tokens.ink, style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
    }
}

/** A reported step occupies the same slot as the idle Nap row.
 * Never synthesize an active step from elapsed wall time, including during reconnect.
 */
@Composable
internal fun TonightStepSummary(plan: Plan?, evidence: TonightRunningEvidence, fahrenheit: Boolean) {
    val index = evidence.stepIndex
    val current = evidence.currentReading
    val tokens = paletteTokens
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("tonight-step-slot"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (plan != null && index != null && current != null && evidence.confirmedPlan == plan) {
            val next = nextReportedStep(plan, current, index, requireNotNull(evidence.markerAt))
            Text(stringResource(R.string.bedside_running_step, plan.firstStageNumber + index,
                plan.firstStageNumber + plan.steps.lastIndex), Modifier.testTag("tonight-hero-step"),
                style = MaterialTheme.typography.labelLarge, color = tokens.ink)
            val summary = if (evidence.confirmedPause) stringResource(R.string.quiet_waiting)
                else observedMode(current, current = true, boost = false)
            Text(listOfNotNull(summary, next?.let { nextChange(current, it.step, it.startsAt, fahrenheit) }).joinToString("\n"),
                Modifier.weight(1f).testTag("home-run-status"), color = tokens.ink2,
                style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End)
        } else if (plan != null) {
            Text(stringResource(R.string.midnight_planned_programme), color = tokens.ink2, style = MaterialTheme.typography.labelMedium)
        }
    }
}
