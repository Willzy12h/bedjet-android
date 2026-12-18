package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.StageFanChange
import io.github.willzy12h.nocturne.core.plan.*
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import java.time.Duration
import java.time.ZonedDateTime
import kotlin.math.roundToInt

/** Keep a selection only when starting the same reviewed programme on the same unit. */
internal data class VisibleProgramme(val profile: String, val target: String?, val plan: Plan, val number: Int) {
    fun matches(night: ActiveNight, started: Plan): Boolean {
        if (target != night.deviceId || profile != night.profileId || night.isNap || night.isTestRun || night.isQuickPreset ||
            plan.wake.toInstant() != started.wake.toInstant() || plan.steps.size != started.steps.size) return false
        return plan.steps.zip(started.steps).all { (a, b) ->
            a.block == b.block && a.step.mode == b.step.mode && a.fanPercent == b.fanPercent &&
                a.targetTemperature == b.targetTemperature
        }
    }
}

@Composable
internal fun ReviewHeader(plan: Plan, profile: String, night: ActiveNight?, settings: Settings,
    evidence: TonightRunningEvidence, status: String?, source: String, startLabel: String, startEnabled: Boolean,
    start: () -> Unit, end: () -> Unit,
    cancel: (() -> Unit)?, pendingOff: (() -> Unit)?) {
    val tokens = paletteTokens
    val current = evidence.stepIndex.takeIf { evidence.confirmedPlan == plan }
    val idle = night == null
    val index = if (idle) 0 else current
    val entry = index?.let { plan.steps.getOrNull(it) }
    val wake = plan.airflowWake()
    val next = index?.let { plan.steps.getOrNull(it + 1) }
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).testTag("tonight-summary"),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(profile, Modifier.semantics { heading() }.testTag("tonight-profile-name"),
                color = tokens.ink, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleLarge)
            Row(Modifier.heightIn(min = 25.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.review_wake), color = tokens.ink2, style = MaterialTheme.typography.labelMedium)
                Text(Format.clock(wake), Modifier.testTag("tonight-hero-wake"),
                    style = MaterialTheme.typography.labelLarge, color = tokens.ink)
                Text(stringResource(R.string.review_off, Format.clock(plan.end)), Modifier.testTag("tonight-hero-off"),
                    style = MaterialTheme.typography.labelMedium, color = tokens.ink2)
            }
        }
        val primary = Modifier.width(125.dp).heightIn(min = 56.dp)
        val padding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
        if (idle) NocturneButton(enabled = startEnabled, modifier = primary.testTag("tonight-start"), contentPadding = padding,
            onClick = start) { Text(startLabel, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        else NocturneButton(onClick = end, modifier = primary.testTag("tonight-end-night"), contentPadding = padding,
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = if (tokens.dark) androidx.compose.ui.graphics.Color(0xFF552A3A) else androidx.compose.ui.graphics.Color(0xFFFFE3E3),
                contentColor = if (tokens.dark) androidx.compose.ui.graphics.Color(0xFFFFDED9) else androidx.compose.ui.graphics.Color(0xFF712431))) {
            Text(stringResource(R.string.parity_end_night), style = MaterialTheme.typography.labelLarge)
        }
    }
    HorizontalDivider(color = tokens.hairline)
    // A pending start replaces the same two-line slot. Never insert a new row above the programme.
    if (cancel != null || pendingOff != null) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .testTag("tonight-step-slot"), verticalAlignment = Alignment.CenterVertically) {
        Text(status ?: source, Modifier.weight(1f).testTag("tonight-hero-status")
            .semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelMedium, color = tokens.ink)
        if (cancel != null) NocturneTextButton(onClick = cancel, modifier = Modifier.testTag("tonight-cancel")) {
            Text(stringResource(android.R.string.cancel))
        }
        if (pendingOff != null) NocturneTextButton(onClick = pendingOff, modifier = Modifier.testTag("tonight-pending-off")) {
            Text(stringResource(R.string.runtime_command_off))
        }
    } else Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("tonight-step-slot"),
        verticalArrangement = Arrangement.Center) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(status ?: stringResource(R.string.review_ready),
                    Modifier.testTag("tonight-hero-status").weight(1f, false).semantics { liveRegion = LiveRegionMode.Polite },
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (current != null) tokens.readableText(tokens.connected, tokens.surface) else tokens.ink,
                    style = MaterialTheme.typography.labelLarge)
                if (index != null && entry != null) Text(stringResource(R.string.review_step, plan.firstStageNumber + index),
                    Modifier.testTag("tonight-hero-step"), style = MaterialTheme.typography.labelMedium, color = tokens.ink)
            }
            if (entry != null) Text(outputSummary(entry, settings.fahrenheit), Modifier.testTag("home-run-status"),
                maxLines = 1, style = MaterialTheme.typography.labelMedium, color = tokens.ink)
        }
        val hint = when {
            next != null -> stringResource(R.string.review_next, Format.clock(next.startsAt), outputSummary(next, settings.fahrenheit))
            entry != null -> stringResource(R.string.studio_off_at, Format.clock(plan.end))
            else -> source
        }
        Text(hint, Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, color = tokens.ink2)
    }
}

/** A normal-sized target for each clock action without overlapping the heading or the run button. */
@Composable
internal fun ReviewWakeRow(wake: String, source: String, details: (() -> Unit)?, pick: (() -> Unit)?,
    clear: (() -> Unit)?, planned: Boolean) {
    val tokens = paletteTokens
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (details != null) Box(Modifier.weight(1f).heightIn(min = 48.dp).testTag("tonight-wake-source")
            .nocturneFocusRing().clickable(role = Role.Button, onClickLabel = stringResource(R.string.wake_details),
                onClick = details), contentAlignment = Alignment.CenterStart) {
            Text(source, style = MaterialTheme.typography.labelMedium, color = tokens.ink)
        }
        Box(Modifier.weight(1.2f).heightIn(min = 48.dp).testTag("tonight-fixed-wake")
            .then(if (pick == null) Modifier else Modifier.nocturneFocusRing().clickable(role = Role.Button,
                onClickLabel = stringResource(R.string.parity_change_wake), onClick = pick)),
            contentAlignment = if (details == null) Alignment.CenterStart else Alignment.CenterEnd) {
            Column {
                if (planned) Text(stringResource(R.string.quiet_planned), style = MaterialTheme.typography.labelSmall, color = tokens.ink2)
                Text(stringResource(R.string.parity_wake, wake), style = MaterialTheme.typography.labelMedium,
                    color = if (pick == null) tokens.ink2 else tokens.readableText(tokens.accent, tokens.surface))
            }
        }
        if (details == null) Text(source, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = tokens.ink2)
        if (clear != null) NocturneTextButton(onClick = clear, modifier = Modifier.testTag("tonight-clear-wake")) {
            Text(stringResource(R.string.quiet_clear))
        }
    }
}

internal fun Plan.airflowWake(): ZonedDateTime = steps.firstOrNull { it.block == Block.AFTER_WAKE }?.startsAt
    ?: minOf(end, wake)

@Composable
private fun outputSummary(entry: PlannedStep, fahrenheit: Boolean): String =
    if (!entry.step.mode.usesFan) stringResource(R.string.review_no_air)
    else listOfNotNull(modeName(entry.step.mode), entry.targetTemperature?.let { tempText(it, fahrenheit) },
        stringResource(R.string.midnight_fan_percent, entry.fanPercent)).joinToString(" · ")

@Composable
internal fun ProgrammeTools(model: AppViewModel, plan: Plan, profile: Profile?, settings: Settings, night: ActiveNight?,
    evidence: TonightRunningEvidence, now: ZonedDateTime, enabled: Boolean, setWake: (() -> Unit)?) {
    val selected = night?.profile ?: profile ?: return
    val live = evidence.stepIndex.takeIf { evidence.confirmedPlan == plan }
    val editable = night == null || (live != null && now.isBefore(plan.steps[live].endsAt.minusMinutes(1)) &&
        !night.trackingManual && (night.temporary == null || plan.steps[live].block != Block.TEMPORARY))
    val canQuiet = enabled && editable && now.isBefore(plan.wake)
    val activeLimit = plan.quietLimit
    var tool by remember(settings.deviceId(), selected.id, night?.recordId) { mutableStateOf<String?>(null) }
    val first = ((selected.limits.minFan.coerceAtLeast(5) + 4) / 5) * 5
    val last = (selected.limits.maxFan / 5 * 5).coerceAtLeast(first)
    var limit by remember(tool, activeLimit) { mutableIntStateOf((activeLimit ?: 30).coerceIn(first, last)) }
    fun applyLimit(cap: Int) {
        if (!canQuiet) return
        if (night == null) model.plannedQuiet(selected, settings.deviceId(), TonightStageFans.signature(plan, selected, settings), cap)
        else if (live != null) model.stageFans.running(StageFanChange(night.identity, night.deviceId, live, emptyMap(), changeQuiet = cap))
        tool = null
    }
    val padding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (setWake != null && night == null) NocturneOutlinedButton(modifier = Modifier.weight(1f).testTag("tonight-change"),
            onClick = setWake, enabled = enabled, contentPadding = padding) {
            Text(stringResource(R.string.review_set), style = MaterialTheme.typography.labelMedium)
        } else if (setWake != null) Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            TemporaryChangeAction(model, compact = true)
        }
        NocturneOutlinedButton(modifier = Modifier.weight(1f).testTag("programme-quiet"), contentPadding = padding,
            onClick = { tool = if (tool == "limit") null else "limit" }, enabled = canQuiet || tool == "limit") {
            Text(if (activeLimit == null) stringResource(R.string.review_quiet) else stringResource(R.string.review_quiet_active, activeLimit),
                style = MaterialTheme.typography.labelMedium)
        }
        NocturneOutlinedButton(modifier = Modifier.weight(1f).testTag("programme-rehearse"), contentPadding = padding,
            onClick = { tool = if (tool == "clock") null else "clock" }) {
            Text(stringResource(R.string.review_rehearse), style = MaterialTheme.typography.labelMedium)
        }
    }
    when (tool) {
        "limit" -> Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
            Text(stringResource(R.string.review_limit, limit, Format.clock(plan.airflowWake())), color = paletteTokens.ink,
                style = MaterialTheme.typography.labelLarge)
            if (last > first) NocturneSlider(limit.toFloat(), { limit = (it / 5).roundToInt() * 5 },
                Modifier.fillMaxWidth().testTag("quiet-limit"), valueRange = first.toFloat()..last.toFloat(),
                steps = (last - first) / 5 - 1, enabled = canQuiet)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                NocturneTextButton(onClick = { if (activeLimit != null) applyLimit(0) else tool = null },
                    enabled = activeLimit == null || canQuiet, modifier = Modifier.testTag("quiet-clear")) {
                    Text(stringResource(if (activeLimit != null) R.string.review_unlimit else android.R.string.cancel))
                }
                NocturneTextButton(onClick = { applyLimit(limit) }, enabled = canQuiet,
                    modifier = Modifier.testTag("quiet-confirm")) {
                    Text(stringResource(if (night == null) R.string.review_save else R.string.review_apply))
                }
            }
        }
        "clock" -> Rehearsal(plan, settings.fahrenheit)
    }
}

@Composable
private fun Rehearsal(plan: Plan, fahrenheit: Boolean) {
    val total = Duration.between(plan.start, plan.end).toMinutes().toInt().coerceAtLeast(1)
    var minute by remember(plan.wake, plan.firstStageNumber) { mutableIntStateOf(0) }
    val value = minute.coerceIn(0, total)
    val cursor = plan.moment(if (value == total) plan.end else plan.start.plusMinutes(value.toLong()))
    val row = cursor.row
    val time = Format.clock(cursor.at)
    val output = row?.let { outputSummary(it, fahrenheit) } ?: stringResource(R.string.stage_off)
    val description = stringResource(R.string.review_cursor, time, output)
    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp).testTag("rehearsal")) {
        Text(stringResource(R.string.review_read_only), color = paletteTokens.ink2, style = MaterialTheme.typography.bodySmall)
        Text(description, Modifier.testTag("rehearse-output"), color = paletteTokens.ink, style = MaterialTheme.typography.titleSmall)
        NocturneSlider(value.toFloat(), { minute = it.roundToInt() }, Modifier.fillMaxWidth()
            .testTag("rehearse-minute").semantics { stateDescription = description },
            valueRange = 0f..total.toFloat(), steps = total - 1)
        val jump = plan.steps.map { Duration.between(plan.start, it.startsAt).toMinutes().toInt() } + total
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            NocturneTextButton(onClick = { minute = jump.lastOrNull { it < value } ?: 0 }, enabled = value > 0) {
                Text(stringResource(R.string.review_previous))
            }
            Text(when {
                cursor.nextAir != null -> stringResource(R.string.step_returns, Format.clock(requireNotNull(cursor.nextAir)))
                cursor.number != null -> stringResource(R.string.step_chosen, requireNotNull(cursor.number), blockName(requireNotNull(row).block))
                else -> stringResource(R.string.studio_off_at, Format.clock(plan.end))
            }, Modifier.weight(1f), color = paletteTokens.ink2, style = MaterialTheme.typography.labelMedium)
            NocturneTextButton(onClick = { minute = jump.firstOrNull { it > value } ?: total }, enabled = value < total) {
                Text(stringResource(R.string.review_next_button))
            }
        }
    }
}

@Composable
internal fun WakeReview(model: AppViewModel, profile: Profile, plan: Plan, night: ActiveNight?, settings: Settings,
    alarm: ZonedDateTime?, now: ZonedDateTime, enabled: Boolean) {
    val tokens = paletteTokens
    val displayed = plan.airflowWake()
    val identifier = night?.recordId ?: settings.manualNightDate(now).toString()
    var previous by remember(profile.id, settings.deviceId(), identifier) { mutableStateOf<Plan?>(null) }
    var changedFrom by remember(profile.id, settings.deviceId(), identifier) { mutableStateOf<Plan?>(null) }
    SideEffect {
        val prior = previous
        if (prior != null && !prior.wake.isEqual(plan.wake)) changedFrom = prior
        if (previous != plan) previous = plan
    }
    changedFrom?.let { old ->
        val skipped = plan.steps.count { it.restorePercent != null }
        val quiet = plan.quietLimit?.let { stringResource(R.string.review_quiet_active, it) }
            ?: stringResource(R.string.review_no_limit)
        Column(Modifier.fillMaxWidth().testTag("programme-change").semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(stringResource(R.string.review_moved, Format.clock(old.airflowWake()), Format.clock(displayed),
                Format.clock(old.end), Format.clock(plan.end)), color = tokens.ink, style = MaterialTheme.typography.labelMedium)
            Text(stringResource(R.string.review_retained, skipped, quiet), color = tokens.ink2,
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (alarm == null || !alarm.isEqual(plan.wake) || alarm.second == 0 && alarm.nano == 0) return
    val up = alarm.truncatedTo(java.time.temporal.ChronoUnit.MINUTES).plusMinutes(1)
    val offer = remember(plan, alarm, profile, settings, night, now.truncatedTo(java.time.temporal.ChronoUnit.MINUTES)) {
        if (night == null) NightPreview.forStartNow(profile, now, alarm, TonightOverride(up.toString(), now.toString()), settings).plan
        else (model.graph.runner().prepareWakeOverride(night, profile, night.identity, up) as?
            io.github.willzy12h.nocturne.core.night.Preparation.Ready)?.change?.plan
    }
    val exact = alarm.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
    Text(stringResource(R.string.review_alarm_seconds, exact, Format.clock(displayed), Format.clock(plan.end)),
        Modifier.testTag("alarm-with-seconds"), color = tokens.ink2, style = MaterialTheme.typography.bodySmall)
    if (offer != null) NocturneTextButton(onClick = {
        model.setTonightWake(up, night?.identity, settings.deviceId())
    }, enabled = enabled, modifier = Modifier.testTag("alarm-next-minute")) {
        Text(stringResource(R.string.review_use_time, Format.clock(up)) +
            stringResource(R.string.review_off, Format.clock(offer.end)))
    }
}

@Composable
internal fun WakeAlternatives(model: AppViewModel, profile: Profile, settings: Settings, now: ZonedDateTime,
    requested: ZonedDateTime, enabled: Boolean) {
    val choices by produceState<List<Plan>>(emptyList(), profile, settings,
        now.truncatedTo(java.time.temporal.ChronoUnit.MINUTES), requested) {
        value = emptyList()
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            NightPreview.alternatives(profile, now, requested, settings)
        }
    }
    for (choice in choices) NocturneTextButton(onClick = {
        model.setTonightWake(choice.wake, null, settings.deviceId())
    }, enabled = enabled) {
        Text(stringResource(R.string.review_wake_fit, Format.dayClock(choice.wake)) +
            stringResource(R.string.review_off, Format.clock(choice.end)))
    }
}
