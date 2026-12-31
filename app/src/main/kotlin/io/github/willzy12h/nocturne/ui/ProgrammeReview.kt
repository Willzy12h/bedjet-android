package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.WakeOrigin
import io.github.willzy12h.nocturne.core.plan.*
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import java.time.Duration
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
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

// Leave ink-to-edge space even when no change is being animated. This keeps inline
// times, their neighbours and the source action fixed through the entire transition.
private fun Modifier.wakeTimePadding(): Modifier = padding(horizontal = 6.dp, vertical = 1.dp)

@Composable
internal fun ReviewHeader(plan: Plan, profile: String, night: ActiveNight?, settings: Settings,
    evidence: TonightRunningEvidence, status: String?, source: String, startLabel: String, startEnabled: Boolean,
    start: () -> Unit, end: () -> Unit,
    cancel: (() -> Unit)?, pendingOff: (() -> Unit)?, newNight: Boolean, sourceDetails: (() -> Unit)? = null) {
    val tokens = paletteTokens
    val current = evidence.stepIndex.takeIf { evidence.confirmedPlan == plan }
    val idle = night == null
    val index = if (idle) 0 else current
    val entry = index?.let { plan.steps.getOrNull(it) }
    val wake = plan.airflowWake()
    val next = index?.let(plan::nextOutputIndex)?.let { plan.steps[it] }
    val quiet = !idle && current != null && entry != null && !entry.step.mode.usesFan && entry.restorePercent == null
    val compactWidth = LocalConfiguration.current.screenWidthDp < 390
    val slim = compactWidth || LocalDensity.current.fontScale > 1.05f
    val sameFinish = wake.toInstant() == plan.end.toInstant()
    Row(Modifier.fillMaxWidth().heightIn(min = if (slim) 70.dp else 64.dp).testTag("tonight-summary"),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        val detailLabel = stringResource(R.string.wake_details)
        Box(Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalArrangement = Arrangement.Center) {
                Text(profile, Modifier.semantics { heading() }.testTag("tonight-profile-name"),
                    color = tokens.ink, fontWeight = FontWeight.Bold, maxLines = if (slim) 3 else 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = if (slim) 17.sp else 19.sp, lineHeight = if (slim) 20.sp else 22.sp))
                val numerals = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
                val small = MaterialTheme.typography.labelMedium
                val wakeLabel = stringResource(when {
                    newNight && sameFinish -> R.string.review_new_wake_end
                    newNight -> R.string.review_new_wake
                    sameFinish -> R.string.review_wake_end
                    else -> R.string.review_wake
                }).trim()
                // Give Off the same wrapping point before and after a Resume offer. Reserve the
                // label difference after the wake time, keeping each label next to its own value.
                val reserve = if (sameFinish || newNight) 0.dp else {
                    val measurer = rememberTextMeasurer()
                    val longer = stringResource(R.string.review_new_wake)
                    with(LocalDensity.current) {
                        (measurer.measure(longer, small).size.width -
                            measurer.measure(wakeLabel, small).size.width).coerceAtLeast(0).toDp()
                    }
                }
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(Modifier.heightIn(min = 25.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.padding(end = reserve), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (sameFinish) 4.dp else 2.dp)) {
                        Text(wakeLabel,
                            modifier = if (newNight) Modifier.testTag("tonight-new-wake") else Modifier,
                            color = tokens.ink2, style = small)
                        Text(Format.clock(wake), Modifier.testTag("tonight-hero-wake")
                            .timeHighlight(plan.wake, Format.clock(wake), profile).wakeTimePadding(),
                            style = numerals, color = tokens.ink)
                    }
                    if (!sameFinish) Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.heightIn(min = 22.dp)) {
                        Text(stringResource(R.string.stage_off), style = small, color = tokens.ink2)
                        Text(Format.clock(plan.end), Modifier.testTag("tonight-hero-off")
                            .timeHighlight(plan.wake, Format.clock(plan.end), profile).wakeTimePadding(),
                            style = small.copy(fontFeatureSettings = "tnum"), color = tokens.ink2)
                    }
                }
            }
            if (sourceDetails != null) Box(Modifier.matchParentSize().testTag("tonight-wake-source")
                .nocturneFocusRing().clickable(role = Role.Button, onClickLabel = detailLabel, onClick = sourceDetails)
                .semantics { contentDescription = detailLabel; stateDescription = source })
        }
        val primary = Modifier.padding(vertical = LakeControls.gutter)
            .width(116.dp).heightIn(min = LakeControls.target)
            .motionHighlight(idle, tokens.ink, RoundedCornerShape(50), foreground = true)
        val padding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
        if (idle) NocturneButton(enabled = startEnabled, modifier = primary.testTag("tonight-start"), contentPadding = padding,
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = tokens.primary, contentColor = tokens.onPrimary),
            onClick = start) { Text(startLabel, fontWeight = FontWeight.Bold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        else NocturneButton(onClick = end, modifier = primary.testTag("tonight-end-night"), contentPadding = padding,
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = if (tokens.dark) Color(0xFF552A3A) else Color(0xFFFFE3E3),
                contentColor = if (tokens.dark) Color(0xFFFFDED9) else Color(0xFF712431))) {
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
                    color = motionTint(if (current != null) tokens.readableText(tokens.connected, tokens.surface) else tokens.ink),
                    style = MaterialTheme.typography.labelLarge)
                if (index != null && entry != null) Text(stringResource(R.string.review_step, plan.firstStageNumber + index),
                    Modifier.testTag("tonight-hero-step"), style = MaterialTheme.typography.labelMedium, color = tokens.ink)
            }
            if (entry != null) Text(if (quiet) stringResource(R.string.review_air_off) else outputSummary(entry, settings.fahrenheit),
                Modifier.testTag("home-run-status"),
                maxLines = 1, style = MaterialTheme.typography.labelMedium, color = tokens.ink)
        }
        val hint = when {
            next != null -> stringResource(if (quiet && next.step.mode.usesFan && next.restorePercent == null)
                R.string.review_next_air else R.string.review_next, Format.clock(next.startsAt), outputSummary(next, settings.fahrenheit))
            entry != null -> stringResource(R.string.studio_off_at, Format.clock(plan.end))
            else -> source
        }
        Text(hint, Modifier.fillMaxWidth().testTag("tonight-next-output"), style = MaterialTheme.typography.labelMedium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, color = tokens.ink2)
    }
}

internal fun Plan.airflowWake(): ZonedDateTime = steps.firstOrNull { it.block == Block.AFTER_WAKE }?.startsAt
    ?: minOf(end, wake)

@Composable
private fun outputSummary(entry: PlannedStep, fahrenheit: Boolean): String =
    if (entry.restorePercent != null) stringResource(R.string.review_no_air)
    else listOfNotNull(modeName(entry.step.mode), entry.targetTemperature?.let { tempText(it, fahrenheit) },
        stringResource(R.string.midnight_fan_percent, entry.fanPercent)).joinToString(" · ")

@Composable
internal fun ProgrammeTools(model: AppViewModel, plan: Plan, night: ActiveNight?, enabled: Boolean,
    setTonight: () -> Unit, pickWake: (() -> Unit)?, planned: Boolean, @androidx.annotation.StringRes wakeLabel: Int) {
    val padding = LakeControls.padding
    val pairedStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LakeControls.gutter),
        verticalAlignment = Alignment.CenterVertically) {
        if (night == null) NocturneOutlinedButton(modifier = Modifier.weight(1f).testTag("tonight-change"), shape = LakeControls.outline,
            onClick = setTonight, enabled = enabled, contentPadding = padding) {
            Text(stringResource(R.string.review_set), style = pairedStyle)
        } else TemporaryChangeAction(model, modifier = Modifier.weight(1.1f))
        val wake = stringResource(wakeLabel, Format.clock(plan.airflowWake()))
        if (pickWake == null) Box(Modifier.weight(1f).heightIn(min = 48.dp).testTag("tonight-fixed-wake"),
            contentAlignment = Alignment.Center) {
            if (planned) Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(stringResource(R.string.quiet_planned), color = paletteTokens.ink2)
                Text(Format.clock(plan.airflowWake()), color = paletteTokens.ink)
            } else Text(wake, color = paletteTokens.ink2)
        } else NocturneOutlinedButton(modifier = Modifier.weight(1f).testTag("tonight-fixed-wake"),
            onClick = pickWake, enabled = enabled, shape = LakeControls.outline, contentPadding = padding) {
            androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_nc_alarm), null,
                Modifier.size(18.dp), tint = paletteTokens.readableText(paletteTokens.accent, paletteTokens.surface))
            Spacer(Modifier.width(5.dp))
            val label = if (planned) stringResource(R.string.parity_wake, Format.clock(plan.airflowWake())) else wake
            Text(label, Modifier.timeHighlight(plan.wake, label).wakeTimePadding(), style = pairedStyle,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
internal fun Rehearsal(plan: Plan, fahrenheit: Boolean, now: ZonedDateTime) {
    val total = Duration.between(plan.start, plan.end).toMinutes().toInt().coerceAtLeast(1)
    fun offset(time: ZonedDateTime) = Duration.between(plan.start, time).toMinutes().toInt().coerceIn(0, total)
    val current = offset(now)
    var minute by remember(plan.wake, plan.firstStageNumber) { mutableIntStateOf(current) }
    val value = minute.coerceIn(0, total)
    val cursor = plan.moment(if (value == total) plan.end else plan.start.plusMinutes(value.toLong()))
    val row = cursor.row
    val index = cursor.number?.minus(plan.firstStageNumber)
    val next = index?.let(plan::nextOutputIndex)?.let { plan.steps[it] }
    val time = Format.clock(cursor.at)
    val output = row?.let { outputSummary(it, fahrenheit) } ?: stringResource(R.string.stage_off)
    val description = stringResource(R.string.review_cursor, time, output)
    val steps = plan.steps.map { offset(it.startsAt) } + total
    val changes = listOf(0) + plan.steps.indices.mapNotNull { plan.nextOutputIndex(it)?.let(steps::get) }.distinct() + total
    val skipped = plan.steps.filter { !it.step.mode.usesFan }.map { offset(it.startsAt) }
    val skip = skipped.firstOrNull { it > value } ?: skipped.firstOrNull()
    Column(Modifier.fillMaxWidth().testTag("rehearsal"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.review_read_only), color = paletteTokens.ink2, style = MaterialTheme.typography.bodySmall)
        Text(description, Modifier.testTag("rehearse-output"), color = paletteTokens.ink, style = MaterialTheme.typography.titleMedium)
        Text(when {
            cursor.nextAir != null -> stringResource(R.string.step_returns, Format.clock(requireNotNull(cursor.nextAir)))
            next != null -> stringResource(R.string.review_next, Format.clock(next.startsAt), outputSummary(next, fahrenheit))
            else -> stringResource(R.string.studio_off_at, Format.clock(plan.end))
        }, Modifier.testTag("rehearse-next"), color = paletteTokens.ink2, style = MaterialTheme.typography.labelMedium)
        TonightProgrammeBar(plan, null, fahrenheit, true, selected = index, prefix = "rehearsal", captionBelow = true,
            onChoose = { minute = steps[it] })
        NocturneSlider(value.toFloat(), { minute = it.roundToInt() }, Modifier.fillMaxWidth()
            .testTag("rehearse-minute").semantics { stateDescription = description },
            valueRange = 0f..total.toFloat(), steps = total - 1)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val jumps = listOf(R.string.motion_now to current, R.string.motion_skip_jump to skip,
                R.string.motion_wake to offset(plan.airflowWake()), R.string.motion_off to total)
            jumps.forEachIndexed { i, (label, at) ->
                NocturneOutlinedButton(onClick = { if (at != null) minute = at }, enabled = at != null,
                    modifier = Modifier.weight(1f).testTag("rehearse-jump-$i"),
                    contentPadding = PaddingValues(3.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
                        if (at != null) Text(Format.clock(plan.start.plusMinutes(at.toLong())), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        for ((isStep, stops) in listOf(true to steps, false to changes)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                NocturneTextButton(onClick = { minute = stops.lastOrNull { it < value } ?: 0 },
                    modifier = Modifier.weight(1f).testTag("rehearse-prev-$isStep"), enabled = value > 0) {
                    Text(stringResource(if (isStep) R.string.review_previous else R.string.motion_prev_move))
                }
                NocturneTextButton(onClick = { minute = stops.firstOrNull { it > value } ?: total },
                    modifier = Modifier.weight(1f).testTag("rehearse-next-$isStep"), enabled = value < total) {
                    Text(stringResource(if (isStep) R.string.review_next_button else R.string.motion_next_move))
                }
            }
        }
    }
}

/** Keep the last confirmed change for this programme, even when a retime temporarily
 * has no displayable plan. A transient or failed command never becomes the comparison. */
@Composable
internal fun rememberWakeChange(plan: Plan?, profileId: String?, target: String?, owner: String): Plan? {
    var previous by remember(profileId, target, owner) { mutableStateOf<Plan?>(null) }
    var changedFrom by remember(profileId, target, owner) { mutableStateOf<Plan?>(null) }
    SideEffect {
        if (plan != null) {
            val prior = previous
            if (prior != null && !prior.wake.isEqual(plan.wake)) changedFrom = prior
            if (previous != plan) previous = plan
        }
    }
    return changedFrom
}

@Composable
internal fun WakeChangeSummary(old: Plan, plan: Plan) {
    val tokens = paletteTokens
    val skipped = plan.steps.count { it.restorePercent != null }
    Column(Modifier.fillMaxWidth().testTag("programme-change").semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(stringResource(R.string.review_moved, Format.clock(old.airflowWake()), Format.clock(plan.airflowWake()),
            Format.clock(old.end), Format.clock(plan.end)), color = tokens.ink, style = MaterialTheme.typography.labelMedium)
        if (skipped > 0) Text(stringResource(R.string.motion_retained, skipped), color = tokens.ink2,
            style = MaterialTheme.typography.bodySmall)
    }
}

/** The Android alarm keeps its seconds when the user chooses either neighbouring airflow minute. */
internal fun Plan.hasMinuteChoice(alarm: ZonedDateTime, origin: WakeOrigin): Boolean {
    if (alarm.second == 0 && alarm.nano == 0) return false
    if (wake.isEqual(alarm)) return true
    if (origin != WakeOrigin.OVERRIDE) return false
    val earlier = alarm.truncatedTo(ChronoUnit.MINUTES)
    return wake.isEqual(earlier) || wake.isEqual(earlier.plusMinutes(1))
}

@Composable
internal fun WakeReview(model: AppViewModel, profile: Profile, plan: Plan, night: ActiveNight?, settings: Settings,
    alarm: ZonedDateTime, now: ZonedDateTime, enabled: Boolean) {
    val tokens = paletteTokens
    val earlier = alarm.truncatedTo(ChronoUnit.MINUTES)
    val later = earlier.plusMinutes(1)
    val alternative = if (plan.wake.isEqual(later)) earlier else later
    val offer = remember(plan, alarm, profile, settings, night, now.truncatedTo(ChronoUnit.MINUTES)) {
        if (night == null) NightPreview.forStartNow(profile, now, alarm,
            TonightOverride(alternative.toString(), now.toString()), settings, tonightFans = true)
            .plan?.takeIf { it.wake.isEqual(alternative) }
        else (model.graph.runner().prepareWakeOverride(night, profile, night.identity, alternative) as?
            io.github.willzy12h.nocturne.core.night.Preparation.Ready)?.change?.plan
    }
    Text(stringResource(R.string.review_alarm_seconds, Format.exactAlarmClock(alarm),
        Format.clock(plan.airflowWake()), Format.clock(plan.end)), Modifier.testTag("alarm-with-seconds"),
        color = tokens.ink2, style = MaterialTheme.typography.bodySmall)
    if (offer != null) NocturneTextButton(onClick = {
        model.setTonightWake(alternative, night?.identity, settings.deviceId())
    }, enabled = enabled, modifier = Modifier.testTag(
        if (alternative == later) "alarm-next-minute" else "alarm-earlier-minute")) {
        Text(stringResource(R.string.review_use_time, Format.clock(offer.airflowWake())) +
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
