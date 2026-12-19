package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.night.RemoteGesture
import io.github.willzy12h.nocturne.night.nearestHeatSetting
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
private val allScaleEnds = Mode.entries.filter { it.usesTemperature }.flatMap { it.temperatureRange }.distinct()

@Composable
internal fun RemoteAdjustments(model: AppViewModel, status: DeviceStatus, device: String, expectedNight: NightIdentity?,
    fahrenheit: Boolean, enabled: Boolean, current: Boolean) {
    val tokens = paletteTokens
    val mode = status.mode
    val turbo = mode == Mode.TURBO
    val allowed = status.remoteTemperatureRange(current)
    val usable = status.isRunning && mode.usesTemperature
    val tone = if (mode.usesFan) tokens.modeTileInk(mode) else tokens.ink3
    val label = stringResource(R.string.slider_temp)
    if (turbo) {
        ControlHeading(label, if (current) tempText(mode.temperatureRange.first, fahrenheit) else "—", tone)
        Box(Modifier.fillMaxWidth().height(8.dp).background(tokens.visible(tone), CircleShape))
        Text(stringResource(R.string.remote_fixed_turbo), color = tokens.ink2, style = MaterialTheme.typography.bodyMedium)
    } else if (usable && current && allowed == null) {
        ControlHeading(label, "—", tone)
        Text(stringResource(R.string.remote_control_unavailable), Modifier.testTag("temperature-unavailable"),
            color = tokens.ink2, style = MaterialTheme.typography.bodyMedium)
    } else {
        val scale = allowed ?: if (usable) mode.temperatureRange else idleScale
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val track = remember(scale, rtl) {
            val colours = scale.map(::remoteTemperatureInk)
            if (colours.size == 1) Brush.horizontalGradient(listOf(colours.first(), colours.first()))
            else Brush.horizontalGradient(if (rtl) colours.asReversed() else colours)
        }
        RemoteLevel(model, status, device, expectedNight, fahrenheit, true, scale,
            enabled && allowed != null && allowed.first < allowed.last, current && allowed != null, tone, track)
        val reason = when {
            !status.isRunning -> stringResource(R.string.remote_choose_mode_first)
            !mode.usesTemperature -> stringResource(R.string.remote_temperature_unused, modeName(mode))
            allowed == null -> stringResource(R.string.remote_control_unavailable)
            else -> null
        }
        reason?.let {
            val modifier = if (usable && allowed == null) Modifier.testTag("temperature-unavailable") else Modifier
            Text(it, modifier, color = tokens.ink2, style = MaterialTheme.typography.bodyMedium)
        }
    }
    RemoteLevel(model, status, device, expectedNight, fahrenheit, false, 5..100, enabled && mode.usesFan,
        current && mode.usesFan, tone)
}

private data class HeatOffer(val gesture: RemoteGesture, val level: Int?)

/** Both Remote and Bedside use this release path. A drag is a local preview, even
 * when it is interrupted by a scroll, a mode change or the loss of a connection. */
@Composable
internal fun RemoteLevel(model: AppViewModel, status: DeviceStatus, device: String, expectedNight: NightIdentity?,
    fahrenheit: Boolean, temperature: Boolean, scale: IntRange, enabled: Boolean, current: Boolean,
    tone: Color, track: Brush? = null, bedside: Boolean = false, onInteraction: () -> Unit = {}) {
    val mode = status.mode
    val reported = if (temperature) status.targetTemperature else status.fanPercent
    val selected = if (temperature) R.string.remote_temperature_set else R.string.remote_fan_set
    val message = stringResource(selected)
    val progress by model.graph.actions.fanTarget.collectAsStateWithLifecycle()
    val ramp = progress?.takeIf { !temperature && it.device == device && it.mode == mode && current }
    val title = stringResource(when {
        temperature -> R.string.slider_temp
        ramp != null -> R.string.motion_fan_target
        bedside -> R.string.motion_fan_speed
        else -> R.string.slider_fan
    })
    val words = rememberWords()
    val edgeLabels = remember(words, fahrenheit, temperature) {
        if (temperature) allScaleEnds.map { Format.temp(it, fahrenheit, words) } else emptyList()
    }
    val tag = if (temperature) "temperature" else "fan"
    val stride = if (temperature) 1 else 5
    fun snapped(value: Float) = ((value / stride).roundToInt() * stride).coerceIn(scale)
    var issue by remember(device, mode, expectedNight, enabled) { mutableStateOf<Int?>(null) }
    var dragScale by remember(device, mode, expectedNight, enabled, current) { mutableStateOf<IntRange?>(null) }
    // Replacing the slider on a new allowed range must not lose the reason
    // the held edit was discarded. Idle limit updates remain silent.
    if (dragScale != null && dragScale != scale) SideEffect {
        issue = R.string.remote_limits_changed
        dragScale = null
    }
    var confirmation by remember(device, mode, expectedNight) { mutableIntStateOf(0) }
    var pending by remember(device, mode, expectedNight) { mutableStateOf<Int?>(null) }
    key(mode, device, expectedNight, scale, current) {
        var held by remember { mutableStateOf<RemoteGesture?>(null) }
        var preview by remember { mutableStateOf<Int?>(null) }
        var offer by remember { mutableStateOf<HeatOffer?>(null) }
        var invalidated by remember { mutableStateOf(false) }
        val captured = held
        val obsolete = captured != null && !captured.matches(status, model.graph.actions.elapsedMs() - captured.at)
        LaunchedEffect(obsolete, enabled) {
            // Keep the local value under the finger. Once an independent edit is
            // observed, even a subsequent matching report cannot revive this drag.
            if (obsolete) invalidated = true
            if (!enabled) {
                held = null
                preview = null
                offer = null
            }
        }
        fun submit(gesture: RemoteGesture, wanted: Int) {
            onInteraction()
            offer = null
            if (wanted == reported) return
            if (!enabled || wanted !in scale || !gesture.valid(model.graph) ||
                model.activeNight.value?.identity != expectedNight || model.busy.value) {
                issue = R.string.motion_remote_changed
                return
            }
            val value = if (temperature) wanted else wanted / 5 - 1
            if (mode == Mode.HEAT) {
                val nearest = gesture.report.nearestHeatSetting(value, temperature)
                if (nearest != value) {
                    offer = HeatOffer(gesture, nearest?.let { if (temperature) it else (it + 1) * 5 }?.takeIf { it != reported })
                    return
                }
            }
            pending = wanted
            model.adjustRemoteControl(message, mode, device, expectedNight, temperature = value.takeIf { temperature },
                fanStep = value.takeUnless { temperature }, gesture = gesture, onConfirmed = { confirmation++ }) {
                pending = null
            }
        }
        val shown = (preview ?: pending ?: ramp?.let { (it.fanStep + 1) * 5 } ?: reported).coerceIn(scale)
        // Formatting either side of a preview must never change the composition
        // group that owns the slider between pointer down and pointer up.
        fun format(level: Int) = if (temperature) Format.temp(level, fahrenheit, words)
            else words.text(R.string.remote_percent_tick, level)
        val last = if (current && shown != reported && (preview != null || pending != null || ramp != null))
            format(reported) else null
        ControlHeading(title, if (current) format(shown) else "—", tone, last, confirmation, tag, bedside)
        val unavailable = stringResource(R.string.remote_control_unavailable)
        val spoken = if (!current) unavailable else if (temperature) spokenTemp(shown, fahrenheit) else spokenPercent(shown)
        ScaledSlider(shown.toFloat(), { raw ->
            if (enabled && pending == null) {
                if (preview == null) {
                    // A drag replaces the tick with a preview. Discard the old receipt
                    // so cancelling cannot show it again when the preview closes.
                    confirmation = 0
                    issue = null
                    dragScale = scale
                    held = RemoteGesture.begin(model.graph, device, status)
                    invalidated = held == null
                    offer = null
                }
                preview = snapped(raw)
                onInteraction()
            }
        }, scale.first.toFloat()..scale.last.toFloat(),
            steps = ((scale.last - scale.first) / stride - 1).coerceAtLeast(0),
            enabled = enabled && pending == null, retainColour = current,
            modifier = (if (scale.first == scale.last) Modifier else Modifier.testTag("remote-$tag"))
                .sliderSemantics(title, spoken),
            ticks = if (temperature) temperatureTicks(scale, fahrenheit) else fanTicks(), tag = tag,
            edgeLabels = edgeLabels, colors = sliderColors(tone), trackBrush = track,
            onCancel = { held = null; preview = null; dragScale = null; invalidated = false },
            onValueChangeFinished = {
                val release = held
                val wanted = preview
                dragScale = null
                held = null
                preview = null
                if (wanted != null) {
                    if (release == null || invalidated || obsolete) issue = R.string.motion_remote_changed else submit(release, wanted)
                }
                invalidated = false
            })
        issue?.let { Text(stringResource(it), color = paletteTokens.ink2, style = MaterialTheme.typography.bodySmall) }
        offer?.let { suggestion ->
            val value = suggestion.level
            if (value == null) Text(stringResource(R.string.motion_heat_blocked), style = MaterialTheme.typography.bodySmall)
            else {
                Text(stringResource(R.string.motion_heat_limit, format(value)), style = MaterialTheme.typography.bodySmall)
                NocturneOutlinedButton(onClick = { submit(suggestion.gesture, value) }, enabled = enabled,
                    modifier = Modifier.testTag("remote-$tag-alternative")) {
                    Text(stringResource(R.string.motion_heat_use, format(value)))
                }
            }
        }
    }
}

@Composable
private fun ControlHeading(title: String, value: String, colour: Color, previous: String? = null,
    receipt: Int = 0, tag: String = "draft", bedside: Boolean = false) {
    val tokens = paletteTokens
    val text = if (bedside) colour else tokens.ink
    Row(Modifier.fillMaxWidth().heightIn(min = 22.dp), horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = text)
        if (previous != null) Text("$previous →", style = MaterialTheme.typography.labelMedium,
            color = if (bedside) colour else tokens.ink2)
        else if (tag != "draft") ConfirmationMark(receipt, "$tag-confirmed")
        Text(value, modifier = Modifier.testTag("$tag-level"), color = if (bedside) colour else tokens.readableText(colour, tokens.surface),
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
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
    ScaledSlider(draft.temperature.toFloat(), {
        update(draft.copy(temperature = it.roundToInt().coerceIn(scale)))
    }, scale.first.toFloat()..scale.last.toFloat(), scale.last - scale.first - 1, enabled,
        Modifier.testTag("draft-cool-temperature").sliderSemantics(temperature, spokenTemp(draft.temperature, fahrenheit)),
        temperatureTicks(scale, fahrenheit), "draft-temperature", onValueChangeFinished = {},
        colors = sliderColors(tone), retainColour = retainColour, limitFeedback = true)
    ControlHeading(fan, stringResource(R.string.remote_percent_tick, draft.fanPercent), tone)
    ScaledSlider(draft.fanPercent.toFloat(), {
        update(draft.copy(fanPercent = ((it / 5).roundToInt() * 5).coerceIn(5, 100)))
    }, 5f..100f, 18, enabled,
        Modifier.testTag("draft-cool-fan").sliderSemantics(fan, spokenPercent(draft.fanPercent)),
        fanTicks(), "draft-fan", onValueChangeFinished = {}, colors = sliderColors(tone), retainColour = retainColour, limitFeedback = true)
}
