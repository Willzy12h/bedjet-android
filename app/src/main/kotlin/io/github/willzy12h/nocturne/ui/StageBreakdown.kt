package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.unit.dp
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
    var previous by remember(number, original.mode) { mutableStateOf<Pair<Int, Int>?>(null) }
    val initial = remember(number, original.mode) { inherited to original.temperature }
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
        previous = if (undo) null else baseFan to baseTemp
    }

    Column(Modifier.fillMaxWidth().testTag("stage-breakdown")) {
        val fan = stringResource(R.string.quick_sequence_fan)
        val temp = stringResource(R.string.parity_temperature)
        val label = stringResource(R.string.stage_fan_slider, number, blockName(entry.block))
        val description = stringResource(R.string.midnight_fan_percent, value)
        val name = if (value == 0) stringResource(R.string.step_skipped) else modeName(original.mode)
        HorizontalDivider(color = paletteTokens.hairline)
        Row(Modifier.fillMaxWidth().heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.step_chosen, number, name), Modifier.weight(1f), color = paletteTokens.ink,
                style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.step_interval, Format.clock(entry.startsAt), Format.clock(entry.endsAt)),
                color = paletteTokens.ink2, style = MaterialTheme.typography.labelMedium)
        }
        val status = when {
            invalid -> R.string.stage_fan_limit
            ended -> null
            locked -> R.string.stage_fan_unavailable
            lastMinute -> R.string.step_last_minute
            night != null && current == null && owned == null -> R.string.stage_fan_check
            else -> null
        }
        val next = plan.steps.drop(index + 1).firstOrNull { it.step.mode.usesFan }
        when {
            !original.mode.usesFan -> PauseReadout(next?.step?.mode, Format.clock(next?.startsAt ?: plan.end), "stage")
            !adjustable -> {
                StageFact(fan, if (ended) stringResource(R.string.lake_finished, description) else description)
                StageFact(temp, if (value == 0) stringResource(R.string.stage_off)
                    else stageTarget(original.mode, baseTemp, settings.fahrenheit))
            }
            else -> {
                fun snapFan(raw: Int): Int = when {
                    fixedTurbo -> if (raw * 2 < inherited) 0 else inherited
                    raw < minimum -> if (raw * 2 < minimum) 0 else minimum
                    else -> raw.coerceAtMost(maximum)
                }
                val down = if (value <= minimum || fixedTurbo) 0 else value - 5
                val up = when { fixedTurbo -> inherited; value == 0 -> minimum; else -> value + 5 }
                StepAdjustHeader(fan, description, enabled && value > 0, enabled && value < maximum,
                    { commit(down) }, { commit(up) })
                NocturneSlider(value.coerceIn(0, maximum).toFloat(), onValueChange = { raw ->
                    fanDraft = snapFan((raw / 5).roundToInt() * 5)
                }, enabled = enabled, retainColour = !open,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("stage-slider-$number")
                        .semantics { contentDescription = label; stateDescription = description },
                    valueRange = 0f..maximum.toFloat(), steps = if (fixedTurbo) 0 else maximum / 5 - 1,
                    colors = sliderColors(paletteTokens.stepColor(original.mode, original.temperature)),
                    onCancel = { fanDraft = null },
                    onValueChangeFinished = {
                        val final = fanDraft
                        fanDraft = null
                        if (final != null) commit(final)
                    })
                if (original.mode.usesTemperature && value > 0 && high > low) {
                    val spoken = spokenTemp(temperature, settings.fahrenheit)
                    StepAdjustHeader(temp, tempText(temperature, settings.fahrenheit),
                        enabled && temperature > low, enabled && temperature < high,
                        { commit(baseFan, temperature - 1) }, { commit(baseFan, temperature + 1) })
                    NocturneSlider(temperature.coerceIn(low, high).toFloat(), { tempDraft = it.roundToInt().coerceIn(low, high) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("stage-temp-$number")
                            .semantics { contentDescription = "$number. $temp"; stateDescription = spoken },
                        enabled = enabled, retainColour = !open, valueRange = low.toFloat()..high.toFloat(), steps = high - low - 1,
                        colors = sliderColors(paletteTokens.stepColor(original.mode, temperature)),
                        onCancel = { tempDraft = null },
                        onValueChangeFinished = {
                            val final = tempDraft
                            tempDraft = null
                            if (final != null) commit(baseFan, final)
                        })
                } else {
                    StageFact(temp, if (value == 0) stringResource(R.string.stage_off)
                        else stageTarget(original.mode, baseTemp, settings.fahrenheit))
                    Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.fillMaxWidth().height(6.dp).background(paletteTokens.hairline, CircleShape))
                    }
                }
                val cap = plan.quietLimit?.takeIf { entry.startsAt.isBefore(plan.wake) && value > it }
                val hint = when {
                    value == 0 && next != null -> stringResource(R.string.step_returns, Format.clock(next.startsAt))
                    value == 0 -> stringResource(R.string.step_no_return, Format.clock(plan.end))
                    cap != null -> stringResource(R.string.step_capped, cap)
                    current == index -> stringResource(R.string.step_current, blockName(entry.block))
                    else -> stringResource(R.string.step_begins, Format.clock(entry.startsAt), blockName(entry.block))
                }
                Text(hint, Modifier.heightIn(min = 24.dp), color = paletteTokens.ink2, style = MaterialTheme.typography.bodySmall)
                val restoreFan = entry.restorePercent ?: previous?.first?.takeIf { it > 0 } ?: inherited
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = enabled, onClick = { commit(if (baseFan == 0) restoreFan else 0) },
                        modifier = Modifier.testTag("stage-skip-$number")) {
                        Text(if (value == 0) stringResource(R.string.step_restore, restoreFan) else stringResource(R.string.step_skip))
                    }
                    TextButton(enabled = enabled && previous != null, onClick = {
                        previous?.let { commit(it.first, it.second, undo = true) }
                    }) { Text(stringResource(R.string.step_undo)) }
                    TextButton(enabled = enabled && initial != (baseFan to baseTemp),
                        onClick = { commit(initial.first, initial.second) }) { Text(stringResource(R.string.step_revert)) }
                }
            }
        }
        if (status != null) Text(stringResource(status), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = paletteTokens.ink2, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun StepAdjustHeader(label: String, value: String, down: Boolean, up: Boolean,
    decrease: () -> Unit, increase: () -> Unit) {
    val less = stringResource(R.string.step_less, label)
    val more = stringResource(R.string.step_more, label)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = paletteTokens.ink, style = MaterialTheme.typography.labelLarge)
        IconButton(onClick = decrease, enabled = down, modifier = Modifier.semantics { contentDescription = less }) { Text("−") }
        Text(value, Modifier.widthIn(min = 70.dp), textAlign = TextAlign.Center, color = paletteTokens.ink,
            style = MaterialTheme.typography.titleMedium)
        IconButton(onClick = increase, enabled = up, modifier = Modifier.semantics { contentDescription = more }) { Text("+") }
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
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 248.dp * LocalDensity.current.fontScale) {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), style = style, color = colours.ink2)
                    Text(value, style = number, color = colours.ink)
                }
                content()
            }
        } else Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.width(81.dp), style = style, color = colours.ink2)
            Box(Modifier.weight(1f)) { content() }
            Text(value, Modifier.width(56.dp), style = number, color = colours.ink, textAlign = TextAlign.End)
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
