package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.NapPreset
import io.github.willzy12h.nocturne.core.plan.NapProgramme
import io.github.willzy12h.nocturne.core.plan.Phase
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlin.math.roundToInt

/** A single editor is used by both a one-off booking and the reusable Quick nap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NapCooling(value: Phase?, fahrenheit: Boolean, change: (Phase?) -> Unit) {
    EditorGroupHeader(stringResource(R.string.motion_cool_for), null)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        NapProgramme.coolingMinutes.forEach { minutes ->
            FilterChip(selected = (value?.minutes ?: 0) == minutes,
                onClick = {
                    change(if (minutes == 0) null else value?.copy(minutes = minutes) ?: Phase(Mode.COOL, 44, 40, minutes))
                }, label = {
                    Text(if (minutes == 0) stringResource(R.string.nap_cool_none)
                        else stringResource(R.string.nap_minutes_label, minutes))
                }, modifier = Modifier.testTag("nap-cool-$minutes"), colors = nocturneFilterChipColors())
        }
    }
    if (value == null) return
    val colour = sliderColors(paletteTokens.modeColor(Mode.COOL))
    val temperature = stringResource(R.string.motion_nap_cooling_temp)
    val fan = stringResource(R.string.motion_nap_cooling_fan)
    val range = Mode.COOL.temperatureRange
    StageControl(temperature, tempText(value.temperature, fahrenheit)) {
        NocturneSlider(value.temperature.toFloat(), { change(value.copy(temperature = it.roundToInt().coerceIn(range))) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("nap-cool-temp")
                .sliderSemantics(temperature, spokenTemp(value.temperature, fahrenheit)),
            valueRange = range.first.toFloat()..range.last.toFloat(), steps = range.last - range.first - 1, colors = colour)
    }
    StageControl(fan, stringResource(R.string.midnight_fan_percent, value.fanPercent)) {
        NocturneSlider(value.fanPercent.toFloat(), { change(value.copy(fanPercent = (it / 5).roundToInt().coerceIn(1, 20) * 5)) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("nap-cool-fan")
                .sliderSemantics(fan, spokenPercent(value.fanPercent)),
            valueRange = 5f..100f, steps = 18, colors = colour)
    }
}

/** Drag and removal keep the skip attached to its original phase, including identical neighbours. */
internal fun NapPreset.withOpening(phases: List<Phase>): NapPreset {
    val skipped = skippedOpenings.mapNotNull { index ->
        val old = opening.getOrNull(index) ?: return@mapNotNull null
        val next = phases.indexOfFirst { it === old }.takeIf { it >= 0 }
            ?: index.takeIf { opening.size == phases.size && phases[index].mode == old.mode }
        next?.takeIf { phases[it].mode.usesFan }
    }.toSet()
    return copy(opening = phases, skippedOpenings = skipped)
}
