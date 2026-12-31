package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.RangeSliderState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import io.github.willzy12h.nocturne.core.protocol.Mode
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import io.github.willzy12h.nocturne.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Endpoint text reserves its own width; all three centres follow the actual notches, including at 200% text. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScaledSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    modifier: Modifier,
    ticks: List<Pair<Float, String>>,
    tag: String,
    onValueChangeFinished: () -> Unit,
    colors: SliderColors = amountSliderColors(),
    /** Labels the ends must have room for besides today's, so a different end label never resizes the bar. */
    edgeLabels: List<String> = emptyList(),
    onCancel: (() -> Unit)? = null,
    trackBrush: Brush? = null,
    // Keep the last confirmed colours while a command is in flight. Touch and accessibility
    // are still gated by enabled, never by this paint-only hint.
    retainColour: Boolean = false,
    limitFeedback: Boolean = onCancel != null,
) {
    val style = MaterialTheme.typography.labelMedium
    if (!value.isFinite() || !range.start.isFinite() || !range.endInclusive.isFinite() ||
        range.start > range.endInclusive || ticks.isEmpty() || ticks.any { !it.first.isFinite() } || steps < 0) {
        Text(stringResource(R.string.remote_control_unavailable), style = style,
            modifier = modifier.fillMaxWidth().testTag("$tag-unavailable"))
        return
    }
    if (range.start == range.endInclusive) {
        // A unit may report one permitted value. There is no adjustable range or three distinct notches.
        Text(ticks[ticks.size / 2].second, style = style, textAlign = TextAlign.Center,
            modifier = modifier.fillMaxWidth().testTag("$tag-tick-1"))
        return
    }
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val widths = ticks.map { measurer.measure(AnnotatedString(it.second), style).size.width }
    val thumbRadius = with(density) { (SLIDER_THUMB / 2).toPx() }
    val reserved = remember(measurer, edgeLabels, style, density) {
        edgeLabels.maxOfOrNull { measurer.measure(AnnotatedString(it), style).size.width } ?: 0
    }
    val edge = maxOf(thumbRadius, (maxOf(widths.first(), widths.last(), reserved) + 1) / 2f)
    val inset = with(density) { (edge - thumbRadius).toDp() }
    Column(Modifier.fillMaxWidth()) {
        NocturneSlider(value, onValueChange, modifier = modifier.fillMaxWidth().padding(horizontal = inset),
            valueRange = range, steps = steps, enabled = enabled, onValueChangeFinished = onValueChangeFinished, colors = colors,
            trackBrush = trackBrush, retainColour = retainColour, onCancel = onCancel, limitFeedback = limitFeedback)
        // A range of two half-degree values has no separate midpoint. Keep each endpoint's tag.
        val positions = ticks.indices.distinctBy { ticks[it].first }
        Layout(content = {
            positions.forEach { index ->
                Text(ticks[index].second, style = style, modifier = Modifier.testTag("$tag-tick-$index"))
            }
        }, modifier = Modifier.fillMaxWidth()) { children, constraints ->
            val labels = children.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
            layout(constraints.maxWidth, labels.maxOf { it.height }) {
                labels.forEachIndexed { index, label ->
                    val fraction = ((ticks[positions[index]].first - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
                    val centre = edge + fraction * (constraints.maxWidth - 2 * edge)
                    label.placeRelative((centre - label.width / 2f).roundToInt(), 0)
                }
            }
        }
    }
}

/** A limit is a physical stop, never a send receipt. Do not replay it on a held
 * edge, an unchanged value, keyboard input or a slight wobble at the end. */
internal class SliderStop {
    private var last: Float? = null
    private var pulseAt = 0L
    fun begin(initial: Float) {
        last = initial
        pulseAt = -90L
    }
    fun end() { last = null }
    fun enter(value: Float, edge: Boolean, now: Long): Boolean {
        val previous = last ?: return false
        last = value
        if (!edge || value == previous || now - pulseAt < 90L) return false
        pulseAt = now
        return true
    }
}

private val SLIDER_THUMB = 26.dp
private val SLIDER_TRACK = 10.dp

/** The thumb's light ring: the palette's ink on dark grounds, white on Lake Mist. */
@Composable
private fun thumbRing() = if (paletteTokens.dark) paletteTokens.ink else Color.White

@Composable
private fun SliderThumb(colour: Color, atLimit: Boolean = false) {
    val halo = motionTint(colour.copy(alpha = if (atLimit) .7f else 0f), 75)
    Box(Modifier.width(SLIDER_THUMB).height(48.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(SLIDER_THUMB).background(thumbRing(), CircleShape)
            .border(2.dp, halo, CircleShape).padding(4.dp).background(colour, CircleShape))
    }
}

/**
 * The app's one slider shape (approved slider design): a 10dp track filled in [colors]' active colour over a
 * tint of it, and a 26dp thumb in the same colour with a light ring. Colour by role with [sliderColors].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NocturneSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: SliderColors = sliderColors(paletteTokens.accent),
    trackBrush: Brush? = null,
    // Keep the last confirmed colours while a command is in flight. Touch and accessibility
    // are still gated by enabled, never by this paint-only hint.
    retainColour: Boolean = false,
    onCancel: (() -> Unit)? = null,
    limitFeedback: Boolean = onCancel != null,
) {
    val interaction = remember { MutableInteractionSource() }
    val cancel by rememberUpdatedState(onCancel)
    val view = LocalView.current
    val stop = remember(valueRange, enabled) { SliderStop() }
    val liveValue by rememberUpdatedState(value)
    val motion = LocalMotion.current == true
    var endpoint by remember(valueRange, enabled) { mutableStateOf<Float?>(null) }
    var touched by remember { mutableStateOf(false) }
    var cancelled by remember { mutableStateOf(false) }
    fun abort() {
        if (cancelled) return
        touched = false
        stop.end()
        endpoint = null
        cancelled = true
        cancel?.invoke()
    }
    // An Android ACTION_CANCEL ends a Compose gesture with a consumed up.
    // Observe it before the draggable handles that up. The asynchronous drag
    // interaction alone can arrive after Material's finish callback.
    val touchGuard = if (!enabled || (onCancel == null && !limitFeedback)) Modifier else Modifier.pointerInput(stop) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (limitFeedback && down.type == PointerType.Touch) stop.begin(liveValue)
            cancelled = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.none { it.pressed }) {
                    if (event.changes.none { it.previousPressed && !it.isConsumed }) abort()
                    stop.end()
                    break
                }
            } while (true)
        }
    }
    LaunchedEffect(interaction) {
        interaction.interactions.collect { event ->
            when (event) {
                is PressInteraction.Press, is DragInteraction.Start -> {
                    touched = true
                    cancelled = false
                }
                is DragInteraction.Cancel -> abort()
                is PressInteraction.Release, is DragInteraction.Stop -> touched = false
            }
        }
    }
    LaunchedEffect(endpoint, touched) {
        if (endpoint != null && !touched) {
            kotlinx.coroutines.delay(140)
            endpoint = null
        }
    }
    val paintActive = enabled || retainColour
    Slider(value, { next ->
        cancelled = false
        val edge = next.takeIf { limitFeedback && (it == valueRange.start || it == valueRange.endInclusive) }
        val reached = stop.enter(next, edge != null, android.os.SystemClock.uptimeMillis())
        if (edge == null) endpoint = null else if (reached) {
            endpoint = edge
            if (motion) view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        }
        onValueChange(next)
    }, modifier.then(touchGuard), enabled = enabled, valueRange = valueRange, steps = steps,
        onValueChangeFinished = { if (!cancelled) onValueChangeFinished?.invoke() },
        colors = colors, interactionSource = interaction,
        thumb = { SliderThumb(if (paintActive) colors.thumbColor else colors.disabledThumbColor, endpoint != null) },
        track = { state ->
            if (paintActive && trackBrush != null) {
                Box(Modifier.fillMaxWidth().height(SLIDER_TRACK).background(trackBrush, CircleShape))
            } else SliderDefaults.Track(state, Modifier.height(SLIDER_TRACK), enabled = paintActive, colors = colors,
                drawStopIndicator = null, thumbTrackGapSize = 0.dp, trackInsideCornerSize = SLIDER_TRACK / 2)
        })
}

/**
 * A two-thumb range in the same shape. The fill blends from [startColour] to [endColour] and each thumb takes
 * its own end's colour, so a temperature range reads coolest to hottest.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NocturneRangeSlider(
    value: ClosedFloatingPointRange<Float>,
    onValueChange: (ClosedFloatingPointRange<Float>) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    startColour: Color,
    endColour: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val tokens = paletteTokens
    val start = if (enabled) tokens.visible(startColour) else tokens.ink3
    val end = if (enabled) tokens.visible(endColour) else tokens.ink3
    val rest = tokens.ink3.copy(alpha = if (tokens.dark) .25f else .3f)
    RangeSlider(value, onValueChange, modifier, enabled = enabled, valueRange = valueRange, steps = steps,
        startThumb = { SliderThumb(start) }, endThumb = { SliderThumb(end) },
        track = { state: RangeSliderState ->
            Canvas(Modifier.fillMaxWidth().height(SLIDER_TRACK)) {
                val radius = CornerRadius(size.height / 2)
                drawRoundRect(rest, cornerRadius = radius)
                val span = state.valueRange.endInclusive - state.valueRange.start
                if (span > 0f) {
                    val from = (state.activeRangeStart - state.valueRange.start) / span * size.width
                    val to = (state.activeRangeEnd - state.valueRange.start) / span * size.width
                    drawRoundRect(Brush.horizontalGradient(listOf(start, end), from, to), Offset(from, 0f),
                        Size((to - from).coerceAtLeast(size.height), size.height), radius)
                }
            }
        })
}

/** What a slider sets decides its colour; see the approved slider map. */
@Composable
internal fun sliderColors(role: Color): SliderColors {
    val tokens = paletteTokens
    val colour = tokens.visible(role)
    // Lake Mist's light track needs a stronger tint to stay visible against its pale surfaces.
    val tint = if (tokens.dark) .22f else .3f
    return SliderDefaults.colors(
        thumbColor = colour, activeTrackColor = colour, inactiveTrackColor = colour.copy(alpha = tint),
        activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
        disabledThumbColor = tokens.ink3, disabledActiveTrackColor = tokens.ink3.copy(alpha = .5f),
        disabledInactiveTrackColor = tokens.ink3.copy(alpha = .2f),
    )
}

/** Temperatures take the value's own colour: Ember when heating, Cool blue or Dry sand. */
@Composable
internal fun temperatureSliderColors(mode: Mode, temperature: Int) = sliderColors(paletteTokens.stepColor(mode, temperature))

/** A fan speed takes the colour of the mode it belongs to. */
@Composable
internal fun fanSliderColors(mode: Mode) = sliderColors(paletteTokens.modeColor(mode))

/** Minutes, counts, steps and offsets use the palette's accent, so they follow the chosen theme. */
@Composable
internal fun amountSliderColors() = sliderColors(paletteTokens.accent)

/** Three labelled marks: both ends and the middle, rounded to whole units. */
@Composable
internal fun temperatureTicks(range: IntRange, fahrenheit: Boolean): List<Pair<Float, String>> =
    listOf(range.first, (range.first + range.last) / 2, range.last).map { it.toFloat() to tempText(it, fahrenheit) }

@Composable
internal fun fanTicks(): List<Pair<Float, String>> =
    listOf(5, 50, 100).map { it.toFloat() to stringResource(R.string.remote_percent_tick, it) }

@Composable
internal fun minuteTicks(minimum: Int, maximum: Int): List<Pair<Float, String>> =
    listOf(minimum, (minimum + maximum) / 2, maximum).map { it.toFloat() to durationText(it) }
