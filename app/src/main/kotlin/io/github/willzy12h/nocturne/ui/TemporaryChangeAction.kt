package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.ProfileLimits
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.ActionPreset
import kotlin.math.roundToInt
import io.github.willzy12h.nocturne.core.store.QuickDefaults
import io.github.willzy12h.nocturne.night.CommandRequest

/** Entry shared by Tonight and Remote. A preview captures the unit and night and has no hardware effect. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TemporaryChangeAction(model: AppViewModel, modifier: Modifier = Modifier, compact: Boolean = false) {
    val night by model.activeNight.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val running = night ?: return
    val context = LocalContext.current
    var captures by remember(running.identity) { mutableStateOf<Map<Mode, CommandRequest>?>(null) }
    var mode by remember(captures) { mutableStateOf(Mode.COOL) }
    var minutes by remember(captures) { mutableIntStateOf(15) }
    var reviewing by remember(captures) { mutableStateOf(false) }
    val open: () -> Unit = {
        captures = QuickDefaults.modes.associateWith {
            model.graph.actions.captureTemporary(QuickDefaults.resolve(settings, it))
        }
    }
    val button = modifier.testTag("temporary-change-open")
    if (compact) NocturneTextButton(enabled = !busy, modifier = button, onClick = open) {
        Text(stringResource(R.string.temporary_change_heading))
    } else NocturneOutlinedButton(enabled = !busy, modifier = button,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 4.dp), onClick = open) {
        Text(stringResource(R.string.temporary_change_heading))
    }
    val captured = captures?.get(mode) ?: return
    val maximum = if (mode == Mode.TURBO) 10 else 120
    val duration = minutes.coerceIn(1, maximum)
    var targets by remember(captures) { mutableStateOf(emptyMap<Mode, ActionPreset>()) }
    val value = targets[mode] ?: requireNotNull(captured.actionPreset)
    val request = captured.copy(actionPreset = value.copy(minutes = duration))
    val preview = model.graph.actions.previewTemporary(request)
    AlertDialog(
        onDismissRequest = { captures = null },
        title = { Text(stringResource(if (reviewing) R.string.temporary_confirm else R.string.temporary_change_heading)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!reviewing) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.testTag("temporary-change-mode")) {
                        QuickDefaults.modes.forEach { option ->
                            FilterChip(mode == option, { mode = option }, label = { Text(modeName(option)) },
                                modifier = Modifier.testTag("temporary-change-mode-$option"),
                                colors = nocturneFilterChipColors())
                        }
                    }
                    TemporaryTargets(value, running.profile?.limits, settings.fahrenheit) { edit ->
                        targets = targets + (mode to edit)
                    }
                    Segmented((if (mode == Mode.TURBO) listOf(1, 5, 10) else listOf(5, 15, 30, 60))
                        .map { it to durationText(it) }, duration, tag = "temporary-change-minutes") { minutes = it }
                    val label = stringResource(R.string.slider_minutes)
                    StageControl(label, durationText(duration)) {
                        NocturneSlider(duration.toFloat(), { minutes = it.roundToInt() },
                            valueRange = 1f..maximum.toFloat(), steps = maximum - 2,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("temporary-minutes")
                                .sliderSemantics(label, spokenMinutes(duration)), colors = amountSliderColors())
                    }
                }
                temporaryDetails(context, request, preview, settings.fahrenheit).forEach { Text(it) }
                temporaryReturn(context, preview)?.let { Text(it) }
                Text(stringResource(R.string.temporary_resume_profile, running.profile?.name ?: stringResource(R.string.tonights_night)))
                preview.refusal?.let { Text(it) }
            }
        },
        confirmButton = {
            NocturneTextButton(enabled = !busy && preview.plan != null, onClick = {
                if (reviewing) {
                    captures = null
                    model.runCaptured(request)
                } else reviewing = true
            }) { Text(stringResource(if (reviewing) R.string.temporary_confirm else R.string.temporary_review_change)) }
        },
        dismissButton = {
            NocturneTextButton(onClick = { captures = null }) { Text(stringResource(R.string.feature_cancel)) }
        },
    )
}

/** Edit a copy of the reviewed action. Only the existing confirmation can apply it. */
@Composable
internal fun TemporaryTargets(value: ActionPreset, limits: ProfileLimits?, fahrenheit: Boolean, change: (ActionPreset) -> Unit) {
    val bounds = limits ?: ProfileLimits()
    val mode = value.mode
    val low = maxOf(bounds.minTemp, mode.temperatureRange.first)
    val high = minOf(bounds.maxTemp, mode.temperatureRange.last)
    if (mode.usesTemperature && low < high) {
        val label = stringResource(R.string.slider_temp)
        val shown = value.temperature.coerceIn(low, high)
        StageControl(label, tempText(shown, fahrenheit)) {
            NocturneSlider(shown.toFloat(), { change(value.copy(temperature = it.roundToInt().coerceIn(low, high))) },
                valueRange = low.toFloat()..high.toFloat(), steps = high - low - 1,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("temporary-temperature")
                    .sliderSemantics(label, spokenTemp(shown, fahrenheit)), colors = fanSliderColors(mode))
        }
    }
    val minimum = (maxOf(5, bounds.minFan) + 4) / 5 * 5
    val maximum = minOf(100, bounds.maxFan) / 5 * 5
    if (mode.usesFan && minimum < maximum) {
        val label = stringResource(R.string.slider_fan)
        val shown = ((value.fanPercent / 5f).roundToInt() * 5).coerceIn(minimum, maximum)
        StageControl(label, stringResource(R.string.midnight_fan_percent, shown)) {
            NocturneSlider(shown.toFloat(), {
                change(value.copy(fanPercent = ((it / 5).roundToInt() * 5).coerceIn(minimum, maximum)))
            }, valueRange = minimum.toFloat()..maximum.toFloat(), steps = (maximum - minimum) / 5 - 1,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("temporary-fan")
                    .sliderSemantics(label, spokenPercent(shown)), colors = fanSliderColors(mode))
        }
    }
}
