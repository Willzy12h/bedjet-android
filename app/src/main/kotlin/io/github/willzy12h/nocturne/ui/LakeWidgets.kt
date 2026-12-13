package io.github.willzy12h.nocturne.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.widget.*

/** Inert palette preview. Existing widget configuration remains the only writer of per-pin choices. */
@Composable
internal fun LakeWidgetPreview(demo: Boolean, standalone: Boolean = false) {
    var open by rememberSaveable { mutableStateOf(false) }
    var columns by rememberSaveable { mutableIntStateOf(4) }
    var rows by rememberSaveable { mutableIntStateOf(3) }
    var wallpaper by rememberSaveable { mutableStateOf(true) }
    if (!standalone) NocturneTextButton(onClick = { open = !open }, modifier = Modifier.testTag("lake-widgets")) {
        Text(stringResource(R.string.lake_widgets))
    }
    LakeDisclosure(standalone || open) {
        val context = LocalContext.current
        val tokens = paletteTokens
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.lake_widgets_sample), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.lake_size, columns, rows), Modifier.testTag("sample-size"))
            // ControlsLayout.arrange reserves the final slot for Off.
            val keys = listOf(PRESET_START, "HEAT", "COOL", "BOOST", "DRY")
            val grid = ControlsLayout.of(78f * columns, 90f * rows, LocalDensity.current.fontScale, false, keys.size)
            val cells = if (columns == 1 || rows == 1 || grid.rows == 0)
                (keys.take(columns * rows - 1) + PRESET_OFF).chunked(columns) else grid.arrange(keys)
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(tokens.ground),
                contentAlignment = Alignment.Center) {
                if (wallpaper) Image(painterResource(R.drawable.midnight_lake), null, Modifier.matchParentSize(),
                    contentScale = ContentScale.Crop)
                Column(Modifier.padding(12.dp).fillMaxWidth(columns / 4f)
                    .clip(RoundedCornerShape(18.dp)).background(tokens.ground.copy(alpha = .84f)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    cells.forEach { line ->
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            line.forEach { key ->
                                val action = key?.let { widgetPreset(context, it) }
                                if (action == null) Spacer(Modifier.weight(1f))
                                else {
                                    val preset = action.preset
                                    val ink = studioWidgetInk(tokens, action.command, preset)
                                    val icon = preset?.let { modeIcon(it.mode) } ?: when (key) {
                                        PRESET_OFF -> R.drawable.ic_nc_off
                                        "BOOST" -> R.drawable.ic_nc_ramp
                                        else -> R.drawable.ic_nc_moon
                                    }
                                    val base = tokens.surface.compositeOver(tokens.ground)
                                    val fill = tokens.tint(ink, TintLevel.TILE).compositeOver(base)
                                    Row(Modifier.weight(1f).height(if (rows >= 3) 68.dp else 52.dp)
                                        .testTag("widget-sample-$key")
                                        .modeTileSurface(tokens, ink, false, RoundedCornerShape(14.dp)),
                                        verticalAlignment = Alignment.CenterVertically) {
                                        BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                            val space = maxWidth / LocalDensity.current.fontScale
                                            val name = if (key == PRESET_START) stringResource(R.string.wake_tonight_heading) else action.label
                                            if (space >= 78.dp) {
                                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Icon(painterResource(icon), null, Modifier.size(18.dp), tint = tokens.visible(ink, fill))
                                                    Text(name, style = MaterialTheme.typography.titleSmall, color = tokens.readableText(ink, fill))
                                                }
                                            } else Icon(painterResource(icon), action.label, tint = tokens.visible(ink, fill))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Dimensions(R.string.lake_columns, "columns", columns) { columns = it }
            Dimensions(R.string.lake_rows, "rows", rows) { rows = it }
            SwitchRow(stringResource(R.string.lake_wallpaper), null, wallpaper, Modifier.testTag("widget-wallpaper")) { wallpaper = it }
            if (!demo) {
                val manager = AppWidgetManager.getInstance(context)
            // Launcher placements can change while Settings is in the background.
            var refresh by remember { mutableIntStateOf(0) }
            androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
                val providers = listOf(
                    Triple(QuickControlsReceiver::class.java, QuickControlsConfigActivity::class.java, R.string.lake_controls),
                    Triple(SingleActionReceiver::class.java, SingleActionConfigActivity::class.java, R.string.lake_single))
                var count = 0
                for ((provider, page, label) in providers) {
                    val ids = remember(manager, provider, refresh) { manager.getAppWidgetIds(ComponentName(context, provider)).sorted() }
                    count += ids.size
                    ids.forEachIndexed { i, id ->
                        NocturneTextButton(onClick = {
                            context.startActivity(Intent(context, page).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                        }) { Text(stringResource(label, i + 1)) }
                    }
                }
                if (count == 0) Text(stringResource(R.string.lake_widget_help))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Dimensions(label: Int, tag: String, selected: Int, choose: (Int) -> Unit) {
    Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (n in 1..(if (tag == "rows") 5 else 4)) FilterChip(selected == n, { choose(n) }, label = { Text(n.toString()) },
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag("widget-$tag-$n"),
            colors = nocturneFilterChipColors())
    }
}
