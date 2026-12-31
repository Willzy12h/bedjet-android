package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import java.time.ZonedDateTime
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.ChangeKind
import io.github.willzy12h.nocturne.core.night.StageFanChange
import io.github.willzy12h.nocturne.core.plan.*
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StageBreakdown(model: AppViewModel, plan: Plan, profile: Profile?, night: ActiveNight?,
    evidence: TonightRunningEvidence, settings: Settings, index: Int, allowPlanned: Boolean, open: Boolean) {
    val selected = if (night == null) profile else night.profile
    val targetDraft by model.stageFans.targetDraft.collectAsStateWithLifecycle()
    val plannedDraft by model.stageFans.plannedDraft.collectAsStateWithLifecycle()
    val runDraft by model.stageFans.runningDraft.collectAsStateWithLifecycle()
    val flight by model.stageFans.flight.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val signature = remember(plan, profile, settings.deviceId(), night == null) {
        if (night == null && profile != null) TonightStageFans.signature(plan, profile, settings) else null
    }
    val current = evidence.stepIndex.takeIf { evidence.confirmedPlan == plan }
    val owned = flight?.takeIf { it.expected == night?.identity && it.deviceId == settings.deviceId() &&
        (current == it.activeIndex || night?.pending?.kind == ChangeKind.STAGE_FAN) }
    // Row availability can continue while our own transaction awaits confirmation. Only a fresh,
    // matching report paints Active; a slider draft never replaces device evidence on the chart.
    val editableFrom = current ?: owned?.activeIndex
    val limits = selected?.limits ?: ProfileLimits()

    val entry = plan.steps.getOrNull(index) ?: return
    val number = plan.firstStageNumber + index
    val original = entry.fanSource ?: entry.step
    val restore = entry.skippedControls ?: original
    val now = model.graph.now()
    val temporary = night?.temporary
    val locked = night != null && (night.trackingManual || night.isTestRun ||
        temporary != null && (current == null || plan.steps[current].block == Block.TEMPORARY ||
            now.isBefore(ZonedDateTime.parse(temporary.until))))
    val ended = current != null && index < current
    val lastMinute = current != null && !now.isBefore(plan.steps[current].endsAt.minusMinutes(1))
    val adjustable = selected != null && original.mode.usesFan && !locked && !ended && !lastMinute &&
        (if (night == null) allowPlanned else editableFrom != null && index >= editableFrom)
    val enabled = open && adjustable && (!busy || owned != null)
    val pending = runDraft?.takeIf { it.expected == night?.identity && it.deviceId == settings.deviceId() }
    val saved = if (night == null) plannedDraft?.takeIf { it.first == signature }?.second?.get(index)
        else pending?.values?.get(index)
    val savedTarget = if (night == null) targetDraft?.takeIf { it.first == signature }?.second?.get(index)
        else pending?.temperatures?.get(index)
    val baseFan = saved ?: entry.beforeQuiet ?: entry.fanPercent
    val baseTemp = savedTarget ?: entry.targetTemperature ?: restore.temperature
    val fixedTurbo = (night?.isNap == true || night?.isQuickPreset == true) && original.mode == Mode.TURBO
    val inherited = (original.fanStep + 1) * 5
    val low = maxOf(original.mode.temperatureRange.first, limits.minTemp)
    val high = minOf(original.mode.temperatureRange.last, limits.maxTemp)
    val minimum = ((limits.minFan.coerceAtLeast(5) + 4) / 5) * 5
    val maximum = if (fixedTurbo) inherited else (limits.maxFan.coerceIn(5, 100) / 5) * 5
    val undo by model.stageFans.undo.collectAsStateWithLifecycle()
    val undoOwner = night?.let { it.recordId + "/" + it.deviceId + "/" + it.wakeAt } ?: signature.orEmpty()
    val initial = inherited to original.temperature
    val previous = undo?.takeIf { it.owner == undoOwner && it.number == number && it.original == initial &&
        it.after == (baseFan to baseTemp) }?.before
    var invalid by remember(signature, night?.identity, index) { mutableStateOf(false) }
    var fanDraft by remember(signature, night?.identity, index, enabled, editableFrom) { mutableStateOf<Int?>(null) }
    var tempDraft by remember(signature, night?.identity, index, enabled, editableFrom) { mutableStateOf<Int?>(null) }
    val value = fanDraft ?: baseFan
    val temperature = tempDraft ?: baseTemp

    fun commit(percent: Int, target: Int = baseTemp, undo: Boolean = false) {
        if (!enabled || (percent == baseFan && target == baseTemp)) return
        val fanChange = percent.takeIf { it != baseFan }
        val targetChange = target.takeIf { original.mode.usesTemperature && it != baseTemp }
        invalid = (fixedTurbo && percent != 0 && percent != inherited) ||
            runCatching { entry.withStageValues(percent, targetChange, limits) }.isFailure
        if (invalid) return
        if (night != null && editableFrom != null) {
            if (!model.graph.now().isBefore(plan.steps[editableFrom].endsAt.minusMinutes(1))) return
            model.stageFans.running(StageFanChange(night.identity, night.deviceId, editableFrom,
                fanChange?.let { mapOf(index to it) }.orEmpty(), targetChange?.let { mapOf(index to it) }.orEmpty()))
        } else if (profile != null && signature != null) {
            fanChange?.let { model.stageFans.planned(profile, settings.deviceId(), signature, index, it) }
            targetChange?.let { model.stageFans.planned(profile, settings.deviceId(), signature, index, it, true) }
        } else return
        model.stageFans.rememberUndo(if (undo) null else StageFanEdits.Undo(undoOwner, number, initial,
            baseFan to baseTemp, percent to target))
    }

    Column(Modifier.fillMaxWidth().testTag("stage-breakdown")) {
        val fan = stringResource(R.string.motion_fan_speed)
        val temp = stringResource(R.string.parity_temperature)
        val label = stringResource(R.string.stage_fan_slider, number, blockName(entry.block))
        val description = stringResource(R.string.midnight_fan_percent, value)
        val name = if (value == 0 && original.mode.usesFan) stringResource(R.string.step_skipped) else modeName(original.mode)
        val next = plan.steps.drop(index + 1).firstOrNull { it.step.mode.usesFan }
        HorizontalDivider(color = paletteTokens.hairline)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            val editing = night != null && adjustable && current != null
            val selection = if (editing) stringResource(R.string.review_edit_stage, name) else name
            Text(stringResource(R.string.motion_stage_timing, selection, Format.clock(entry.startsAt), Format.clock(entry.endsAt)),
                Modifier.weight(1f).wrapContentWidth(Alignment.Start).timeHighlight(plan.wake, "${Format.clock(entry.startsAt)}–${Format.clock(entry.endsAt)}", index),
                color = if (editing) paletteTokens.readableText(paletteTokens.accent, paletteTokens.surface)
                    else paletteTokens.ink, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
            if (previous != null && enabled) NocturneTextButton({ commit(previous.first, previous.second, undo = true) },
                modifier = Modifier.testTag("stage-undo"), contentPadding = PaddingValues(horizontal = 5.dp)) {
                Text(stringResource(R.string.step_undo))
            }
        }
        val status = when {
            invalid -> R.string.stage_fan_limit
            ended -> null
            locked -> R.string.stage_fan_unavailable
            lastMinute -> R.string.step_last_minute
            night != null && current == null && owned == null -> R.string.stage_fan_check
            else -> null
        }
        val hue = if (value == 0) paletteTokens.ink2 else paletteTokens.stepColor(original.mode, temperature)
        if (!original.mode.usesFan) {
            MotionMeter(fan, stringResource(R.string.quiet_waiting), "stage-static-fan")
            MotionMeter(stringResource(if (next == null) R.string.lake_finish else R.string.lake_next),
                if (next == null) Format.clock(plan.end) else stringResource(R.string.lake_next_time,
                    modeName(next.step.mode), Format.clock(next.startsAt)), "stage-next")
        } else if (!adjustable) {
            MotionMeter(fan, if (ended) stringResource(R.string.lake_finished, description) else description)
            MotionMeter(temp, if (value == 0) stringResource(R.string.stage_off)
                else stageTarget(original.mode, baseTemp, settings.fahrenheit))
        } else {
            fun snapFan(raw: Int): Int = when {
                fixedTurbo -> if (raw * 2 < inherited) 0 else inherited
                raw < minimum -> if (raw * 2 < minimum) 0 else minimum
                else -> raw.coerceAtMost(maximum)
            }
            MotionMeter(fan, description) {
                NocturneSlider(value.coerceIn(0, maximum).toFloat(), onValueChange = { raw ->
                    fanDraft = snapFan((raw / 5).roundToInt() * 5)
                }, enabled = enabled, retainColour = !open,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("stage-slider-$number")
                        .semantics { contentDescription = label; stateDescription = description },
                    valueRange = 0f..maximum.toFloat(), steps = if (fixedTurbo) 0 else maximum / 5 - 1,
                    colors = sliderColors(hue), onCancel = { fanDraft = null },
                    onValueChangeFinished = {
                        val final = fanDraft
                        fanDraft = null
                        if (final != null) commit(final)
                    })
            }
            if (value == 0) {
                val restoreFan = entry.restorePercent ?: previous?.first?.takeIf { it > 0 } ?: inherited
                MotionMeter(stringResource(R.string.motion_air_off), if (next == null)
                    stringResource(R.string.motion_off_time, Format.clock(plan.end))
                    else stringResource(R.string.motion_resume_at, Format.clock(next.startsAt)), timeAnchor = plan.wake) {
                    NocturneTextButton({ commit(restoreFan) }, Modifier.fillMaxWidth().testTag("stage-skip-$number"),
                        enabled = enabled && baseFan == 0,
                        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(
                            containerColor = paletteTokens.accent.copy(alpha = .12f),
                            contentColor = paletteTokens.readableText(paletteTokens.accent, paletteTokens.surface))) {
                        Text(stringResource(R.string.motion_restore_fan, restoreFan))
                    }
                }
            } else if (original.mode.usesTemperature && high > low) {
                val spoken = spokenTemp(temperature, settings.fahrenheit)
                MotionMeter(temp, tempText(temperature, settings.fahrenheit)) {
                    NocturneSlider(temperature.coerceIn(low, high).toFloat(), { tempDraft = it.roundToInt().coerceIn(low, high) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("stage-temp-$number")
                            .semantics { contentDescription = "$number. $temp"; stateDescription = spoken },
                        enabled = enabled, retainColour = !open, valueRange = low.toFloat()..high.toFloat(), steps = high - low - 1,
                        colors = sliderColors(hue), onCancel = { tempDraft = null },
                        onValueChangeFinished = {
                            val final = tempDraft
                            tempDraft = null
                            if (final != null) commit(baseFan, final)
                        })
                }
            } else MotionMeter(temp, stageTarget(original.mode, baseTemp, settings.fahrenheit))
        }
        if (status != null) Text(stringResource(status), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = paletteTokens.ink2, style = MaterialTheme.typography.bodySmall)
    }
}

/** A fixed track slot prevents a paused, fixed or read-only step shifting nearby controls. */
@Composable
internal fun MotionMeter(label: String, value: String, valueTag: String? = null,
    timeAnchor: ZonedDateTime? = null, control: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = paletteTokens.ink2,
            style = MaterialTheme.typography.labelMedium.copy(lineHeight = 20.sp))
        val valueModifier = if (valueTag != null) Modifier.testTag(valueTag) else Modifier
        Text(value, if (timeAnchor != null) valueModifier.timeHighlight(timeAnchor, value) else valueModifier,
            color = paletteTokens.ink, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold, lineHeight = 20.sp))
    }
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        if (control == null) Box(Modifier.fillMaxWidth().height(6.dp).background(paletteTokens.hairline, CircleShape))
        else control()
    }
}

/** Fixed target and pause rows occupy the very same two slots as adjustable steps. */
@Composable
internal fun stageTarget(mode: Mode, target: Int, fahrenheit: Boolean) = when {
    mode.usesTemperature -> tempText(target, fahrenheit)
    mode == Mode.TURBO -> stringResource(R.string.lake_fixed_temp, tempText(mode.temperatureRange.first, fahrenheit))
    else -> stringResource(R.string.lake_mode_set, modeName(mode))
}

@Composable
internal fun PauseReadout(next: Mode?, end: String, prefix: String) {
    StageFact(stringResource(R.string.parity_fan), stringResource(R.string.quiet_waiting),
        "$prefix-static-fan")
    StageFact(stringResource(if (next == null) R.string.lake_finish else R.string.lake_next),
        if (next == null) end else stringResource(R.string.lake_next_time, modeName(next), end),
        "$prefix-next")
}

@Composable
internal fun StageFact(label: String, value: String, valueTag: String? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), color = paletteTokens.ink2, style = MaterialTheme.typography.labelMedium)
        val valueModifier = if (valueTag == null) Modifier else Modifier.testTag(valueTag)
        Text(value, valueModifier.weight(1.4f), color = paletteTokens.ink, textAlign = TextAlign.End,
            style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun StageControl(label: String, value: String, content: @Composable () -> Unit) {
    val colours = paletteTokens
    val style = MaterialTheme.typography.labelMedium
    val number = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum")
    // Share the same columns across temperature, fan and Restore. Measuring the current
    // reading instead would move the track under the finger when crossing 100 degrees.
    val density = LocalDensity.current
    val measure = rememberTextMeasurer()
    val caption = stringResource(R.string.parity_temperature)
    val reading = stringResource(R.string.temp_fahrenheit, "100.4")
    val labelWidth = with(density) { measure.measure(caption, style, maxLines = 1).size.width.toDp() + 1.dp }
    val valueWidth = with(density) { measure.measure(reading, number, maxLines = 1).size.width.toDp() + 1.dp }
    val gap = 8.dp
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val trackWidth = maxWidth - labelWidth - valueWidth - gap * 2
        if (trackWidth < 96.dp * density.fontScale) {
            val separateLines = maxWidth < labelWidth + valueWidth + gap
            Column(Modifier.fillMaxWidth()) {
                if (separateLines) {
                    Text(label, style = style, color = colours.ink2)
                    Text(value, Modifier.align(Alignment.End), style = number, color = colours.ink)
                } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Text(label, Modifier.weight(1f), style = style, color = colours.ink2)
                    Text(value, style = number, color = colours.ink)
                }
                content()
            }
        } else Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap)) {
            Text(label, Modifier.width(labelWidth), style = style, color = colours.ink2)
            Box(Modifier.weight(1f)) { content() }
            Text(value, Modifier.width(valueWidth), style = number, color = colours.ink, textAlign = TextAlign.End)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StageWidthOptions(model: AppViewModel, settings: Settings) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((duration, label) in listOf(false to R.string.stage_equal_width, true to R.string.stage_duration_width))
            FilterChip(selected = duration == settings.stageBarsByDuration,
                onClick = { model.updateSettings { it.copy(stageBarsByDuration = duration) } },
                label = { Text(stringResource(label)) })
    }
}
