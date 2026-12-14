package io.github.willzy12h.nocturne.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.widget.*

internal enum class WidgetSample(val label: Int) {
    CURRENT(R.string.widget_editor_current), OFF(R.string.feature_off),
    NIGHT(R.string.widget_editor_night), OFFLINE(R.string.widget_editor_lost)
}

/** The preview is deliberately read-only with respect to the device. Live data comes only from
 * the same selected-unit status as the real widget. An example cannot set or send a preset. */
internal data class WidgetSampleContent(
    val title: String, val stamp: String, val programme: String?, val whenText: String?,
    val fan: Boolean, val night: Boolean, val offline: Boolean, val steps: List<Mode>,
)

@Composable
internal fun widgetSample(sample: WidgetSample, settings: Settings): WidgetSampleContent {
    val context = LocalContext.current
    val graph = context.graph
    val repo = graph.repository
    val active by repo.activeNight.collectAsStateWithLifecycle()
    val runtime by repo.runtime.collectAsStateWithLifecycle()
    val profiles by repo.profiles.collectAsStateWithLifecycle()
    // Observe only existing reports. Do not acquire a link or schedule a refresh for a preview.
    val reportAt by graph.statusReadAt.collectAsStateWithLifecycle()
    val link = widgetLink(context)
    val reading = widgetReading(context, active, link)
    val report = reading.fresh
    val live = sample == WidgetSample.CURRENT
    val profile = repo.tonightsProfile() ?: profiles.firstOrNull()
    val offline = sample == WidgetSample.OFFLINE || live && link != WidgetLinkState.AWAKE
    val night = sample == WidgetSample.NIGHT || live && active != null
    val current = if (live && active != null) nightSummary(context, active, reading, runtime) else null
    val title = when {
        offline -> stringResource(R.string.widget_editor_offline)
        sample == WidgetSample.OFF -> stringResource(R.string.feature_off)
        sample == WidgetSample.NIGHT -> stringResource(R.string.widget_editor_night)
        report == null -> stringResource(R.string.widget_no_report)
        else -> tempText(report.ambientTemperature, settings.fahrenheit) + " · " + stringResource(Format.modeNameRes(report.mode))
    }
    val stamp = if (live && reading.last != null && reportAt != null)
        widgetReadAge(context, long = true).orEmpty() else stringResource(R.string.widget_editor_preview_only)
    val modes = if (sample == WidgetSample.NIGHT && profile != null)
        profile.start.map { it.mode } + profile.middle.mode + profile.wake.map { it.mode } + profile.afterWake.map { it.mode }
    else if (live && reading.step != null)
        active?.applied?.programSteps?.map { it.mode }.orEmpty() else emptyList()
    return WidgetSampleContent(title, stamp,
        if (offline) stringResource(R.string.widget_tap_reconnect) else current?.name ?: profile?.name,
        if (offline) null else current?.time ?: if (sample == WidgetSample.NIGHT && profile != null)
            stringResource(R.string.widget_editor_sample_wake, Format.clockOfDay(profile.wakeSource.defaultWakeMinute))
            else stringResource(R.string.widget_night_tonight),
        live && !offline && report?.mode?.usesFan == true, night, offline, modes)
}

@Composable
private fun SampleText(value: String, color: Color, modifier: Modifier = Modifier, strong: Boolean = false) =
    Text(value, modifier, color, maxLines = 1, overflow = TextOverflow.Ellipsis,
        style = if (strong) MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
            else MaterialTheme.typography.labelMedium)

/** Reserve the outer frame first. Resizing changes only the contents of this slot. */
@Composable
internal fun WidgetCanvas(draft: WidgetDraft, board: WidgetBoard, sample: WidgetSampleContent, settings: Settings,
    editing: Boolean, selected: String?, onTap: (String) -> Unit, onSwap: (String, String) -> Unit) {
    val single = draft.columns == 1
    val tokens = when (draft.skin) {
        WidgetSkin.APP -> paletteTokens
        WidgetSkin.DARK -> draft.skin.applyTo(settings).nightPalette.tokens
        WidgetSkin.LIGHT -> draft.skin.applyTo(settings).dayPalette.tokens
    }
    val frame = RoundedCornerShape(20.dp)
    val font = LocalDensity.current.fontScale
    val compact = font > 1.32f
    val title = when {
        single -> R.string.widget_editor_shortcut
        board.remote -> R.string.widget_editor_remote
        else -> R.string.widget_editor_multi
    }
    Box(Modifier.fillMaxWidth().height(if (compact) 386.dp else 360.dp).testTag("widget-frame")
        .clip(frame).background(paletteTokens.surface2)) {
        if (draft.wallpaper) Image(painterResource(R.drawable.midnight_lake), null,
            Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        Column(Modifier.matchParentSize().background(if (draft.wallpaper) Color(0x55070c1e) else Color.Transparent)
            .padding(horizontal = 8.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().height(if (compact) 42.dp else 30.dp).padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val colour = if (draft.wallpaper) Color.White else paletteTokens.ink
                SampleText(stringResource(R.string.lake_size, draft.columns, draft.rows), colour, Modifier.testTag("sample-size"), true)
                Spacer(Modifier.weight(1f))
                SampleText(stringResource(title), colour, Modifier.weight(2.5f, fill = false))
            }
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                val width = if (single) .34f else if (draft.columns == 2) .62f else if (draft.columns == 3) .81f else 1f
                val height = if (single) 94.dp else when (draft.rows) {
                    1 -> 84.dp
                    2 -> 158.dp
                    3 -> if (draft.columns == 2) 232.dp else 224.dp
                    4 -> 278.dp
                    else -> 318.dp
                }
                val radius = RoundedCornerShape(18.dp)
                Column(Modifier.fillMaxWidth(width).height(height).testTag("widget-face")
                    .clip(radius).background(tokens.ground).border(1.dp, tokens.outline, radius)
                    .padding(if (single) 4.dp else 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val strip = board.layout.rows == 0
                    if (!single) Row(Modifier.fillMaxWidth().then(if (strip) Modifier.weight(1f) else Modifier.height(43.dp))
                        .testTag("widget-preview-header"), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(8.dp).background(tokens.visible(when {
                            sample.offline -> tokens.bad
                            sample.fan -> tokens.connected
                            else -> tokens.ink3
                        }), RoundedCornerShape(8.dp)))
                        Column(Modifier.weight(1f)) {
                            SampleText(sample.title, tokens.ink, strong = true)
                            if (!compact) SampleText(sample.stamp, tokens.ink2)
                        }
                        if (strip) PreviewFace(PRESET_OFF, tokens, false, Modifier.width(58.dp).fillMaxHeight())
                        else Icon(painterResource(R.drawable.ic_nc_remote), null, Modifier.size(18.dp), tint = tokens.ink2)
                    }
                    if (!single && !strip && board.layout.card != NightCard.NONE && sample.programme != null) {
                        Column(Modifier.fillMaxWidth().height(39.dp).testTag("widget-preview-programme")
                            .background(tokens.surface.compositeOver(tokens.ground), RoundedCornerShape(10.dp))
                            .padding(horizontal = 7.dp), verticalArrangement = Arrangement.Center) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                SampleText(sample.programme, tokens.ink, Modifier.weight(1f), true)
                                if (!compact && draft.columns > 2 && sample.whenText != null) SampleText(sample.whenText, tokens.ink2)
                            }
                            if (sample.steps.isNotEmpty() && !compact && !sample.offline) {
                                Spacer(Modifier.height(3.dp))
                                Row(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                    sample.steps.forEach { mode ->
                                        Spacer(Modifier.weight(1f).fillMaxHeight().background(tokens.modeTileInk(mode)))
                                    }
                                }
                            }
                        }
                    }
                    if (!single && !strip && board.remote) Row(Modifier.fillMaxWidth().height(31.dp).testTag("widget-preview-fan"),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        for (id in listOf(R.string.widget_fan_minus, R.string.widget_fan_plus)) {
                            Box(Modifier.weight(1f).fillMaxHeight().background(tokens.surface2, RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center) { SampleText(stringResource(id), tokens.ink) }
                        }
                    }
                    if (single) PreviewFace(draft.single, tokens, false, Modifier.fillMaxSize())
                    else if (!strip) PreviewGrid(board.rows, tokens, editing, selected, onTap, onSwap, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PreviewGrid(rows: List<List<String>>, tokens: PaletteTokens, editing: Boolean,
    selected: String?, onTap: (String) -> Unit, onSwap: (String, String) -> Unit, modifier: Modifier) {
    val motion = rememberMotionAllowed()
    val currentSwap by rememberUpdatedState(onSwap)
    val bounds = remember(rows) { mutableMapOf<String, Rect>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var carried by remember(rows, editing) { mutableStateOf<String?>(null) }
    var cursor by remember(rows, editing) { mutableStateOf(Offset.Zero) }
    var delta by remember(rows, editing) { mutableStateOf(Offset.Zero) }
    fun hit(at: Offset) = bounds.entries.firstOrNull { it.value.contains(at) }?.key
    fun clear() { carried = null; delta = Offset.Zero }
    // Measure untransformed slots. The tile follows the pointer without moving any hit rectangle.
    BoxWithConstraints(modifier.fillMaxWidth().onGloballyPositioned { origin = it.positionInRoot() }) {
        val cols = rows.maxOf { it.size }
        val targets = editing && maxHeight >= (52 * rows.size - 4).dp && maxWidth >= (52 * cols - 4).dp
        val gesture = if (!targets) Modifier else Modifier.pointerInput(rows) {
            detectDragGesturesAfterLongPress(
                onDragStart = { at ->
                    cursor = origin + at
                    carried = hit(cursor)
                    delta = Offset.Zero
                },
                onDrag = { change, distance ->
                    if (carried != null) {
                        change.consume()
                        cursor += distance
                        delta += distance
                    }
                },
                onDragEnd = {
                    val from = carried
                    val to = hit(cursor)
                    clear()
                    if (from != null && to != null && from != to) currentSwap(from, to)
                },
                onDragCancel = ::clear,
            )
        }
        val hover = carried?.let { hit(cursor) }
        Column(Modifier.fillMaxSize().then(gesture), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            rows.forEach { row ->
                Row(Modifier.weight(1f).fillMaxWidth().zIndex(if (carried in row) 1f else 0f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { item ->
                        key(item) {
                            val held = item == carried
                            val highlight = selected == item || item == hover
                            val lift by animateFloatAsState(if (held) 1f else 0f,
                                animationSpec = if (motion) tween(105) else snap(), label = "Lift widget button")
                            val choose = if (targets) Modifier.clickable(
                                onClickLabel = stringResource(R.string.widget_editor_select), role = Role.Button
                            ) { onTap(item) } else Modifier
                            PreviewFace(item, tokens, highlight, Modifier.weight(1f).fillMaxHeight()
                                .onGloballyPositioned { position ->
                                    val top = position.positionInRoot()
                                    bounds[item] = Rect(top, top + Offset(position.size.width.toFloat(), position.size.height.toFloat()))
                                }
                                .zIndex(if (held) 1f else 0f)
                                .graphicsLayer {
                                    translationX = if (held) delta.x else 0f
                                    translationY = if (held) delta.y else 0f
                                    shadowElevation = lift * 8.dp.toPx()
                                    shape = RoundedCornerShape(13.dp)
                                }.then(choose))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewFace(key: String, tokens: PaletteTokens, active: Boolean, modifier: Modifier) {
    val action = widgetPreset(LocalContext.current, key)
    val label = action?.label ?: stringResource(R.string.widget_editor_unavailable)
    val ink = studioWidgetInk(tokens, action?.command, action?.preset)
    val face = tokens.tint(ink, TintLevel.TILE).compositeOver(tokens.surface.compositeOver(tokens.ground))
    val edge = if (active) Modifier.border(2.dp, tokens.visible(ink, face), RoundedCornerShape(12.dp)) else Modifier
    val icon = action?.preset?.let { modeIcon(it.mode) } ?: when (key) {
        PRESET_OFF -> R.drawable.ic_nc_off
        "BOOST" -> R.drawable.ic_nc_ramp
        else -> R.drawable.ic_nc_moon
    }
    BoxWithConstraints(modifier.testTag("widget-sample-$key").semantics {
        contentDescription = label
        selected = active
    }.clip(RoundedCornerShape(12.dp)).background(face).then(edge)) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(ink))
        val space = maxWidth / LocalDensity.current.fontScale
        val labelHeight = maxHeight / LocalDensity.current.fontScale
        val visible = when {
            key == PRESET_START -> stringResource(R.string.widget_start_short)
            key == "LONG_HEAT" && space < 120.dp -> stringResource(R.string.parity_long)
            else -> label
        }
        Row(Modifier.fillMaxSize().padding(start = 9.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
            if (space >= 64.dp && labelHeight >= 21.dp) {
                SampleText(visible, tokens.readableText(tokens.ink, face), Modifier.weight(1f), true)
            }
            if (space >= 86.dp || space < 64.dp || labelHeight < 21.dp) {
                Icon(painterResource(icon), null, Modifier.size(16.dp), tint = tokens.visible(ink, face))
            }
        }
    }
}
