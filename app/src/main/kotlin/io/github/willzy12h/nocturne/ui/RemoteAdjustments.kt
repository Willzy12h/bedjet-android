package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.NightIdentity
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.remoteTemperatureRange
import io.github.willzy12h.nocturne.core.store.ActionPreset
import kotlin.math.roundToInt

// Protocol quantities are half-degrees Celsius. Both temperature inputs use the same live limits.
private val temperatureStops = listOf(
    38 to Color(0xFF558EE8), 52 to Color(0xFF91D3FF), 60 to Color(0xFFF0B27C),
    68 to Color(0xFFFF8257), 76 to Color(0xFFF45A40), 86 to Color(0xFFC0202E),
)

internal fun remoteTemperatureInk(halfDegrees: Int): Color {
    val target = halfDegrees.coerceIn(temperatureStops.first().first, temperatureStops.last().first)
    val index = temperatureStops.indexOfFirst { it.first >= target }
    if (index == 0) return temperatureStops.first().second
    val (low, cool) = temperatureStops[index - 1]
    val (high, warm) = temperatureStops[index]
    return lerp(cool, warm, (target - low).toFloat() / (high - low))
}

private val idleScale = Mode.COOL.temperatureRange.first..Mode.HEAT.temperatureRange.last
private val allScaleEnds = (Mode.entries.filter { it.usesTemperature }.flatMap {
    listOf(it.temperatureRange.first, it.temperatureRange.last)
} + listOf(idleScale.first, idleScale.last)).distinct()

@Composable
internal fun RemoteAdjustments(model: AppViewModel, status: DeviceStatus, device: String, expectedNight: NightIdentity?,
    fahrenheit: Boolean, enabled: Boolean, current: Boolean) {
    val tokens = paletteTokens
    key(status.mode) {
        val mode = status.mode
        val turbo = mode == Mode.TURBO
        val usable = status.isRunning && mode.usesTemperature
        val allowed = status.remoteTemperatureRange(current)
        val scale = if (mode == Mode.COOL) allowed ?: idleScale else if (usable) mode.temperatureRange else idleScale
        val adjustable = enabled && allowed != null
        var dragging by remember { mutableStateOf(false) }
        var temp by remember { mutableFloatStateOf(status.targetTemperature.toFloat()) }
        var limitedTo by remember { mutableStateOf<Int?>(null) }
        LaunchedEffect(status.targetTemperature) { if (!dragging) temp = status.targetTemperature.toFloat() }
        val setTemperature = stringResource(R.string.remote_temperature_set)
        fun submitTemperature(wanted: Int) {
            if (!adjustable) return
            val target = wanted.coerceIn(allowed ?: return)
            limitedTo = target.takeIf { it != wanted }
            temp = target.toFloat()
            model.adjustRemoteControl(setTemperature, mode, device, expectedNight, temperature = target) {
                if (!dragging) model.status.value?.let { temp = it.targetTemperature.toFloat() }
            }
        }
        val shown = if (turbo) mode.temperatureRange.first else temp.roundToInt().let { if (mode == Mode.COOL && allowed != null) it.coerceIn(allowed) else it }
        val colour = if (usable || turbo) tokens.modeTileInk(mode) else tokens.ink3
        val title = stringResource(R.string.slider_temp)
        ControlHeading(title, if (mode != Mode.COOL && (usable || turbo) || mode == Mode.COOL && allowed != null) tempText(shown, fahrenheit) else "—", colour)
        if (turbo) {
            Box(Modifier.fillMaxWidth().height(8.dp).background(tokens.visible(colour), CircleShape))
            Text(stringResource(R.string.remote_fixed_turbo), color = tokens.ink2, style = MaterialTheme.typography.bodyMedium)
        } else if (mode == Mode.COOL && allowed == null) {
            Text(stringResource(R.string.remote_control_unavailable), Modifier.testTag("temperature-unavailable"),
                color = tokens.ink2, style = MaterialTheme.typography.bodyMedium)
        } else {
            val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            val track = remember(scale, rtl) {
                val colours = scale.map(::remoteTemperatureInk)
                if (colours.size == 1) Brush.horizontalGradient(listOf(colours.first(), colours.first()))
                else Brush.horizontalGradient(if (rtl) colours.asReversed() else colours)
            }
            ScaledSlider(temp.coerceIn(scale.first.toFloat(), scale.last.toFloat()),
                { dragging = true; temp = it; limitedTo = null }, scale.first.toFloat()..scale.last.toFloat(),
                steps = (scale.last - scale.first - 1).coerceAtLeast(0), enabled = adjustable,
                modifier = Modifier.sliderSemantics(stringResource(R.string.slider_temp),
                    if (allowed != null) spokenTemp(shown, fahrenheit) else stringResource(R.string.remote_control_unavailable)),
                ticks = temperatureTicks(scale, fahrenheit), tag = "temperature",
                edgeLabels = allScaleEnds.map { tempText(it, fahrenheit) }, colors = sliderColors(colour),
                retainColour = current && allowed != null, trackBrush = track, onValueChangeFinished = { dragging = false; submitTemperature(temp.roundToInt()) })
            val reason = when {
                !status.isRunning -> stringResource(R.string.remote_choose_mode_first)
                !mode.usesTemperature -> stringResource(R.string.remote_temperature_unused, modeName(mode))
                allowed == null -> stringResource(R.string.remote_control_unavailable)
                limitedTo != null -> stringResource(R.string.remote_temperature_limited, tempText(allowed.first, fahrenheit),
                    tempText(allowed.last, fahrenheit), modeName(mode), tempText(requireNotNull(limitedTo), fahrenheit))
                else -> null
            }
            reason?.let { Text(it, color = tokens.ink2, style = MaterialTheme.typography.bodyMedium) }
        }
        val usesFan = status.isRunning && mode.usesFan
        val fanEnabled = enabled && usesFan
        var fanDragging by remember { mutableStateOf(false) }
        var fan by remember { mutableFloatStateOf(status.fanPercent.toFloat()) }
        LaunchedEffect(status.fanStep) { if (!fanDragging) fan = status.fanPercent.toFloat() }
        val fanSet = stringResource(R.string.remote_fan_set)
        fun submitFan(percent: Int) {
            if (!fanEnabled) return
            val step = (percent / 5 - 1).coerceIn(0, 19)
            fan = ((step + 1) * 5).toFloat()
            model.adjustRemoteControl(fanSet, mode, device, expectedNight, fanStep = step) {
                if (!fanDragging) model.status.value?.let { fan = it.fanPercent.toFloat() }
            }
        }
        val percent = ((fan / 5).roundToInt() * 5).coerceIn(5, 100)
        val fanTitle = stringResource(R.string.slider_fan)
        ControlHeading(fanTitle, if (usesFan) stringResource(R.string.remote_percent_tick, percent) else "—", colour)
        ScaledSlider(fan, { fanDragging = true; fan = it.coerceAtLeast(5f) }, range = 5f..100f, steps = 18,
            enabled = fanEnabled, retainColour = current && usesFan, modifier = Modifier.sliderSemantics(fanTitle, spokenPercent(percent)),
            ticks = fanTicks(), tag = "fan", colors = sliderColors(colour),
            onValueChangeFinished = { fanDragging = false; submitFan((fan / 5).roundToInt() * 5) })
    }
}

@Composable
private fun ControlHeading(title: String, value: String, colour: Color) {
    val tokens = paletteTokens
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = tokens.ink)
        Text(value, color = tokens.readableText(colour, tokens.surface), style = MaterialTheme.typography.titleLarge)
    }
}

/** Local planning only. The selected unit supplies live limits after confirming Cool. */
@Composable
internal fun CoolDraft(draft: ActionPreset, fahrenheit: Boolean, enabled: Boolean, retainColour: Boolean = false, update: (ActionPreset) -> Unit) {
    val tone = paletteTokens.modeTileInk(Mode.COOL)
    val scale = Mode.COOL.temperatureRange
    val temperature = stringResource(R.string.slider_temp)
    val fan = stringResource(R.string.slider_fan)
    ControlHeading(temperature, tempText(draft.temperature, fahrenheit), tone)
    NocturneSlider(draft.temperature.toFloat(), {
        update(draft.copy(temperature = it.roundToInt().coerceIn(scale)))
    }, Modifier.fillMaxWidth().testTag("draft-cool-temperature")
        .sliderSemantics(temperature, spokenTemp(draft.temperature, fahrenheit)), enabled,
        scale.first.toFloat()..scale.last.toFloat(), steps = scale.last - scale.first - 1, colors = sliderColors(tone), retainColour = retainColour)
    ControlHeading(fan, stringResource(R.string.remote_percent_tick, draft.fanPercent), tone)
    NocturneSlider(draft.fanPercent.toFloat(), {
        update(draft.copy(fanPercent = ((it / 5).roundToInt() * 5).coerceIn(5, 100)))
    }, Modifier.fillMaxWidth().testTag("draft-cool-fan")
        .sliderSemantics(fan, spokenPercent(draft.fanPercent)), enabled,
        5f..100f, steps = 18, colors = sliderColors(tone), retainColour = retainColour)
    Text(stringResource(R.string.studio_mode_first), style = MaterialTheme.typography.labelSmall, color = paletteTokens.ink2)
}
