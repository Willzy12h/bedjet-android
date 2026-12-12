package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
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
    evidence: TonightRunningEvidence, settings: Settings, editSaved: (() -> Unit)? = null) {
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
    var invalid by remember(signature, night?.identity) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("stage-breakdown"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.lake_this_run), Modifier.weight(1f), color = paletteTokens.ink,
                style = MaterialTheme.typography.titleSmall)
            if (editSaved != null) androidx.compose.material3.TextButton(editSaved,
                Modifier.heightIn(min = 48.dp).testTag("lake-edit-saved")) { Text(stringResource(R.string.lake_saved)) }
        }
        StageWidthOptions(model, settings)
        val message = when {
            invalid -> R.string.stage_fan_limit
            runDraft?.expected != null && runDraft?.expected == night?.identity -> R.string.stage_fan_updating
            night?.trackingManual == true || night?.temporary != null || night?.isTestRun == true -> R.string.stage_fan_unavailable
            night != null && current == null -> R.string.stage_fan_check
            else -> R.string.stage_fan_off_hint
        }
        Text(stringResource(message), Modifier.semantics { liveRegion = LiveRegionMode.Polite }.heightIn(min = 40.dp),
            color = paletteTokens.ink2, style = MaterialTheme.typography.bodySmall)
        plan.steps.forEachIndexed { index, entry ->
            val number = plan.firstStageNumber + index
            val original = entry.fanSource ?: entry.step
            val actual = if (entry.step.mode.usesFan) 5 * (entry.step.fanStep + 1) else 0
            val draft = if (night == null) plannedDraft?.takeIf { it.first == signature }?.second?.get(index)
                else runDraft?.takeIf { it.expected == night.identity && it.deviceId == settings.deviceId() }?.values?.get(index)
            val value = draft ?: actual
            val name = blockName(entry.block)
            val label = stringResource(R.string.stage_fan_slider, number, name)
            val title = "$number. $name"
            val description = stringResource(R.string.midnight_fan_percent, value)
            val state = if (value == 0) stringResource(R.string.stage_fan_off_value) else description
            val adjustable = selected != null && original.mode.usesFan && (night == null || (editableFrom != null && index >= editableFrom &&
                night.temporary == null && !night.trackingManual && !night.isTestRun))
            val output = if (entry.step.mode.usesFan) stepText(entry.step, settings.fahrenheit) else stringResource(R.string.stage_off)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (current == index) stringResource(R.string.midnight_active_phase, title) else title,
                        color = paletteTokens.ink, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Text("${Format.clock(entry.startsAt)}–${Format.clock(entry.endsAt)} · $output",
                        color = paletteTokens.ink2, style = MaterialTheme.typography.bodySmall)
                }
                Text(description, color = paletteTokens.ink, style = MaterialTheme.typography.labelLarge)
            }
            if (adjustable) {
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
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NocturneSlider(shown.coerceIn(low, high).toFloat(), { preview = it.roundToInt().coerceIn(low, high) },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("stage-temp-$number")
                                .semantics { contentDescription = "$number. $title"; stateDescription = tempTextForSpeech },
                            enabled = !busy || owned != null, valueRange = low.toFloat()..high.toFloat(), steps = high - low - 1,
                            colors = sliderColors(paletteTokens.stepColor(original.mode, shown)),
                            onValueChangeFinished = {
                                val target = preview
                                preview = null
                                if (target != null && target != currentTarget) {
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
                        Text(tempText(shown, settings.fahrenheit), Modifier.widthIn(min = 56.dp), color = paletteTokens.ink,
                            style = MaterialTheme.typography.labelLarge)
                    }
                }
                val maximum = (limits.maxFan.coerceIn(5, 100) / 5) * 5
                NocturneSlider(value.toFloat(), onValueChange = { raw ->
                    val rounded = (raw / 5).roundToInt() * 5
                    val fan = if (rounded in 1 until limits.minFan) {
                        if (value == 0) (limits.minFan + 4) / 5 * 5 else 0
                    } else rounded
                    val fixedTurbo = (night?.isNap == true || night?.isQuickPreset == true) && original.mode == Mode.TURBO
                    val allowed = (!fixedTurbo || fan in listOf(0, 100)) && (if (night == null)
                        runCatching { entry.withFan(fan, limits) }.isSuccess else true)
                    invalid = !allowed
                    if (allowed && value != fan) {
                        if (night != null && editableFrom != null)
                            model.stageFans.running(StageFanChange(night.identity, night.deviceId, editableFrom, mapOf(index to fan)))
                        else if (profile != null && signature != null)
                            model.stageFans.planned(profile, settings.deviceId(), signature, index, fan)
                    }
                }, enabled = !busy || owned != null,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("stage-slider-$number")
                        .semantics { contentDescription = label; stateDescription = state },
                    valueRange = 0f..maximum.toFloat(), steps = maximum / 5 - 1,
                    colors = sliderColors(paletteTokens.stepColor(original.mode, original.temperature)))
            } else Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.CenterStart) {
                Box(Modifier.fillMaxWidth().height(4.dp).background(paletteTokens.outline, CircleShape))
                Box(Modifier.fillMaxWidth(actual / 100f).height(4.dp)
                    .background(paletteTokens.stepColor(entry.step.mode, entry.step.temperature), CircleShape))
            }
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
