package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
    var invalid by remember(signature, night?.identity, index) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("stage-breakdown")) {
        val number = plan.firstStageNumber + index
        val original = entry.fanSource ?: entry.step
        val actual = if (entry.step.mode.usesFan) 5 * (entry.step.fanStep + 1) else 0
        val draft = if (night == null) plannedDraft?.takeIf { it.first == signature }?.second?.get(index)
            else runDraft?.takeIf { it.expected == night.identity && it.deviceId == settings.deviceId() }?.values?.get(index)
        val value = draft ?: actual
        val name = blockName(entry.block)
        val label = stringResource(R.string.stage_fan_slider, number, name)
        val description = stringResource(R.string.midnight_fan_percent, value)
        val state = if (value == 0) stringResource(R.string.stage_fan_off_value) else description
        val adjustable = selected != null && original.mode.usesFan && ((night == null && allowPlanned) || (night != null && editableFrom != null && index >= editableFrom &&
            night.temporary == null && !night.trackingManual && !night.isTestRun))

        val locked = night?.let { it.trackingManual || it.temporary != null || it.isTestRun } == true
        val status = when {
            invalid -> R.string.stage_fan_limit
            locked -> R.string.stage_fan_unavailable
            night != null && current == null && owned == null -> R.string.stage_fan_check
            else -> null
        }
        val fan = stringResource(R.string.quick_sequence_fan)
        val temp = stringResource(R.string.parity_temperature)
        val ended = current != null && index < current
        val next = plan.steps.getOrNull(index + 1)
        when {
            !original.mode.usesFan -> PauseReadout(next?.step?.mode, Format.clock(entry.endsAt), "stage")
            !adjustable -> {
                StageFact(temp, stageTarget(original.mode, entry.step.temperature, settings.fahrenheit))
                StageFact(fan, if (ended) stringResource(R.string.lake_finished, description) else description)
            }
            else -> {
                val low = maxOf(original.mode.temperatureRange.first, limits.minTemp)
                val high = minOf(original.mode.temperatureRange.last, limits.maxTemp)
                if (original.mode.usesTemperature && value > 0 && high > low) {
                    val currentTarget = if (entry.step.mode.usesTemperature) entry.step.temperature else original.temperature
                    var preview by remember(signature, night?.identity, index, currentTarget) { mutableStateOf<Int?>(null) }
                    val pending = if (night == null) targetDraft?.takeIf { it.first == signature }?.second?.get(index)
                        else runDraft?.takeIf { it.expected == night.identity && it.deviceId == settings.deviceId() }?.temperatures?.get(index)
                    val shown = preview ?: pending ?: currentTarget
                    val title = stringResource(R.string.parity_temperature)
                    val tempTextForSpeech = spokenTemp(shown, settings.fahrenheit)

                    StageControl(title, tempText(shown, settings.fahrenheit)) {
                        NocturneSlider(shown.coerceIn(low, high).toFloat(), { preview = it.roundToInt().coerceIn(low, high) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("stage-temp-$number")
                                .semantics { contentDescription = "$number. $title"; stateDescription = tempTextForSpeech },
                            enabled = open && (!busy || owned != null), retainColour = !open, valueRange = low.toFloat()..high.toFloat(), steps = high - low - 1,
                            colors = sliderColors(paletteTokens.stepColor(original.mode, shown)),
                            onValueChangeFinished = {
                                val target = preview
                                preview = null
                                if (open && target != null && target != currentTarget) {
                                    invalid = runCatching { entry.withStageValues(value, target, limits) }.isFailure
                                    if (!invalid) {
                                        if (night != null && editableFrom != null)
                                            model.stageFans.running(StageFanChange(night.identity, night.deviceId, editableFrom,
                                                emptyMap(), mapOf(index to target)))
                                        else if (profile != null && signature != null)
                                            model.stageFans.planned(profile, settings.deviceId(), signature, index, target, true)
                                    }
                                }
                            })
                    }
                } else if (value == 0) {
                    StageFact(temp, stringResource(R.string.lake_paused))
                } else {
                    StageFact(temp, stageTarget(original.mode, entry.step.temperature, settings.fahrenheit))
                }
                val maximum = (limits.maxFan.coerceIn(5, 100) / 5) * 5
                StageControl(fan, if (value == 0) stringResource(R.string.stage_off) else description) {
                    NocturneSlider(value.toFloat(), onValueChange = { raw ->
                        val rounded = (raw / 5).roundToInt() * 5
                        val fan = if (rounded in 1 until limits.minFan) {
                            if (value == 0) (limits.minFan + 4) / 5 * 5 else 0
                        } else rounded
                        val fixedTurbo = (night?.isNap == true || night?.isQuickPreset == true) && original.mode == Mode.TURBO
                        val allowed = (!fixedTurbo || fan in listOf(0, 100)) && (if (night == null)
                            runCatching { entry.withFan(fan, limits) }.isSuccess else true)
                        invalid = !allowed
                        if (open && allowed && value != fan) {
                            if (night != null && editableFrom != null)
                                model.stageFans.running(StageFanChange(night.identity, night.deviceId, editableFrom, mapOf(index to fan)))
                            else if (profile != null && signature != null)
                                model.stageFans.planned(profile, settings.deviceId(), signature, index, fan)
                        }
                    }, enabled = open && (!busy || owned != null), retainColour = !open,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("stage-slider-$number")
                            .semantics { contentDescription = label; stateDescription = state },
                        valueRange = 0f..maximum.toFloat(), steps = maximum / 5 - 1,
                        colors = sliderColors(paletteTokens.stepColor(original.mode, original.temperature)))
                }
            }
        }
        if (status != null) Text(stringResource(status), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = paletteTokens.ink2, style = MaterialTheme.typography.bodySmall)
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
