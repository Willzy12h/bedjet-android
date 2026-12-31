package io.github.willzy12h.nocturne.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.widget.*

internal enum class WidgetDestination { DEFAULTS, CONTROLS, SHORTCUT }
private enum class WidgetSection(val label: Int) {
    SIZE(R.string.widget_editor_size), BUTTONS(R.string.widget_editor_buttons), STYLE(R.string.widget_editor_style)
}

@Composable
internal fun LakeWidgetPreview(demo: Boolean, modifier: Modifier = Modifier, back: (() -> Unit)? = null) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    if (back == null) NocturneTextButton(onClick = { open = !open }, modifier = Modifier.testTag("lake-widgets")) {
        Text(stringResource(R.string.lake_widgets))
    }
    val initial = remember(demo, open) { WidgetDraft.defaults(context, demo) }
    if (back != null || open) {
        WidgetStudio(initial, WidgetDestination.DEFAULTS, modifier, back = back,
            save = { it.saveDefaults(context, demo) })
    }
}

@Composable
internal fun WidgetStudio(initial: WidgetDraft, destination: WidgetDestination, modifier: Modifier,
    back: (() -> Unit)?, saving: Boolean = false, failed: Boolean = false, save: (WidgetDraft) -> Unit) {
    val context = LocalContext.current
    val repository = context.graph.repository
    val settings by repository.settings.collectAsStateWithLifecycle()
    val profiles by repository.profiles.collectAsStateWithLifecycle()
    val choices = remember(profiles, settings) {
        (widgetPresetChoices(context) + listOfNotNull(widgetPreset(context, "LONG_HEAT"))).associateBy { it.key }
    }
    var draft by rememberSaveable(stateSaver = WidgetDraft.Saver) { mutableStateOf(initial) }
    var baseline by rememberSaveable(stateSaver = WidgetDraft.Saver) { mutableStateOf(initial) }
    var saved by rememberSaveable { mutableStateOf(false) }
    var section by rememberSaveable { mutableStateOf(if (destination == WidgetDestination.SHORTCUT)
        WidgetSection.BUTTONS else WidgetSection.SIZE) }
    var sample by rememberSaveable { mutableStateOf(WidgetSample.CURRENT) }
    var selected by remember { mutableStateOf<String?>(null) }
    var discard by remember { mutableStateOf(false) }
    val single = draft.columns == 1
    val compact = LocalDensity.current.fontScale > 1.2f
    val content = widgetSample(sample, settings)
    val buttons = draft.buttons.filter { choices.containsKey(it) }
    val missing = (destination != WidgetDestination.SHORTCUT && buttons.size != draft.buttons.size) ||
        (destination != WidgetDestination.CONTROLS && draft.single !in choices)
    val w = 73f * draft.columns
    val h = 92f * draft.rows
    val shown = if (draft.legacy && !WidgetBoard.remoteAt(w, h)) buttons - "LONG_HEAT" else buttons
    val board = WidgetBoard.measure(w, h, LocalDensity.current.fontScale, content.night, content.offline, shown, draft.six, draft.legacy)
    val editing = section == WidgetSection.BUTTONS && !single
    val hidden = if (single) emptyList() else
        buttons.filter { it != PRESET_OFF && board.rows.none { row -> it in row } }
    fun change(value: WidgetDraft) {
        saved = false
        draft = value
        selected = null
    }
    fun swap(a: String, b: String) = change(draft.swap(a, b))
    fun select(id: String) {
        val start = selected
        if (start != null && start != id) swap(start, id)
        else selected = id.takeUnless { it == start }
    }
    fun leave() {
        if (saving) return
        if (baseline != draft) discard = true else back?.invoke()
    }
    BackHandler(enabled = back != null) { leave() }
    if (discard) AlertDialog(onDismissRequest = { discard = false },
        title = { Text(stringResource(R.string.widget_editor_discard)) },
        dismissButton = { NocturneTextButton({ discard = false }) { Text(stringResource(R.string.widget_editor_keep)) } },
        confirmButton = { NocturneTextButton({ discard = false; back?.invoke() }) {
            Text(stringResource(R.string.widget_editor_discard_yes)) } })

    @Composable fun Heading() {
        if (back != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val title = when (destination) {
                WidgetDestination.DEFAULTS -> R.string.studio_widgets
                WidgetDestination.CONTROLS -> R.string.widget_controls_config
                WidgetDestination.SHORTCUT -> R.string.widget_tile_config
            }
            Text(stringResource(title), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            NocturneTextButton(::leave, Modifier.testTag("settings-back")) {
                Text(stringResource(if (baseline == draft) R.string.lake_close else R.string.feature_cancel))
            }
        }
        WidgetCanvas(draft, board, content, settings, editing, selected, ::select, ::swap)
        Options(WidgetSection.entries, section, "widget-section", { stringResource(it.label) }) {
            section = it
            selected = null
        }
    }

    @Composable fun Body(bodyModifier: Modifier) {
        Column(bodyModifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (failed || missing) Text(stringResource(if (missing) R.string.widget_editor_unavailable else
                R.string.widget_editor_failed), color = paletteTokens.readableText(paletteTokens.bad))
            when (section) {
                WidgetSection.SIZE -> {
                    if (destination != WidgetDestination.SHORTCUT) {
                        Dimensions(R.string.lake_columns, "columns", draft.columns,
                            if (destination == WidgetDestination.CONTROLS) 2..4 else 1..4) { change(draft.copy(columns = it)) }
                        Dimensions(R.string.lake_rows, "rows", draft.rows, 1..5) { change(draft.copy(rows = it)) }
                    }
                    if (single) Text(stringResource(R.string.widget_editor_single_help), style = MaterialTheme.typography.bodyMedium)
                    else {
                        Text(stringResource(R.string.widget_editor_sample), style = MaterialTheme.typography.labelLarge)
                        Options(WidgetSample.entries, sample, "widget-state", { stringResource(it.label) }) {
                            sample = it; selected = null
                        }
                    }
                    SwitchRow(stringResource(R.string.lake_wallpaper), null, draft.wallpaper, Modifier.testTag("widget-wallpaper")) {
                        change(draft.copy(wallpaper = it))
                    }
                    if (destination == WidgetDestination.DEFAULTS && !settings.demoMode) PinnedWidgets()
                    if (!single && draft.columns == 2 && draft.rows == 3) {
                        Text(stringResource(R.string.widget_layout_title), style = MaterialTheme.typography.titleMedium)
                        Options(listOf(false, true), draft.six, "widget-layout", {
                            stringResource(if (it) R.string.widget_layout_six else R.string.widget_layout_night)
                        }) { change(draft.copy(six = it)) }
                    }
                    Text(stringResource(R.string.widget_editor_preview), style = MaterialTheme.typography.bodySmall)
                }
                WidgetSection.BUTTONS -> {
                    if (!single) {
                        Text(selected?.let { stringResource(R.string.widget_editor_selected, choices[it]?.label.orEmpty()) }
                            ?: stringResource(R.string.widget_editor_drag), style = MaterialTheme.typography.bodyMedium)
                    }
                    ButtonList(draft, choices, single, selected, ::select, ::change)
                    if (!single) Text(stringResource(R.string.widget_editor_button_hint), style = MaterialTheme.typography.bodySmall)
                    if (destination != WidgetDestination.DEFAULTS) EditPresetsInApp(context)
                }
                WidgetSection.STYLE -> {
                    Options(WidgetSkin.entries, draft.skin, "widget-skin", { stringResource(when (it) {
                        WidgetSkin.APP -> R.string.widget_editor_follow
                        WidgetSkin.DARK -> R.string.widget_editor_dark
                        WidgetSkin.LIGHT -> R.string.widget_editor_light
                    }) }) { change(draft.copy(skin = it)) }
                    SwitchRow(stringResource(R.string.lake_wallpaper), null, draft.wallpaper, Modifier.testTag("widget-wallpaper")) {
                        change(draft.copy(wallpaper = it))
                    }
                    NocturneOutlinedButton({ change(WidgetDraft(columns = if (destination == WidgetDestination.SHORTCUT) 1 else 4)) }) {
                        Text(stringResource(R.string.widget_editor_reset))
                    }
                }
            }
            if (section != WidgetSection.STYLE && hidden.isNotEmpty()) {
                Text(stringResource(R.string.widget_editor_hidden, hidden.mapNotNull { choices[it]?.label }.joinToString(", ")),
                    style = MaterialTheme.typography.bodySmall, color = paletteTokens.ink2)
            }
            Text(stringResource(when {
                destination != WidgetDestination.DEFAULTS -> R.string.widget_editor_pin
                settings.demoMode -> R.string.widget_editor_demo
                else -> R.string.widget_editor_defaults
            }), style = MaterialTheme.typography.bodySmall, color = paletteTokens.ink2)
        }
    }

    @Composable fun Footer() {
        NocturneButton({
            if (!saving && !missing) {
                save(draft)
                if (destination == WidgetDestination.DEFAULTS) { baseline = draft; saved = true }
                selected = null
            }
        }, Modifier.fillMaxWidth().testTag("controls-save"), enabled = !saving && !missing) {
            Text(stringResource(if (saved) R.string.widget_editor_saved else R.string.widget_editor_save))
        }
    }

    if (back == null) {
        Heading()
        Body(Modifier.fillMaxWidth())
        Footer()
    } else BoxWithConstraints(modifier.fillMaxSize()) {
        // On short or scaled displays the entire editor scrolls instead of trapping any option.
        val docked = maxHeight >= 648.dp && maxWidth >= 335.dp && !compact
        val scroll = rememberScrollState()
        val scrollBody = key(section) { rememberScrollState() }
        Column(Modifier.fillMaxSize().then(if (docked) Modifier else Modifier.verticalScroll(scroll))
            .padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Heading()
            Body(if (docked) Modifier.weight(1f).verticalScroll(scrollBody) else Modifier.fillMaxWidth())
            Footer()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Options(values: List<T>, current: T, tag: String, label: @Composable (T) -> String, choose: (T) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        values.forEach { value ->
            FilterChip(value == current, { choose(value) }, label = { Text(label(value)) },
                modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag("$tag-$value"),
                colors = nocturneFilterChipColors())
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Dimensions(label: Int, tag: String, selected: Int, values: IntRange, choose: (Int) -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.Center) {
        Text(stringResource(label), Modifier.align(Alignment.CenterVertically).widthIn(min = 62.dp), style = MaterialTheme.typography.labelLarge)
        values.forEach { n ->
            val chosen = n == selected
            val shape = RoundedCornerShape(18.dp)
            Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag("widget-$tag-$n")
                .nocturneFocusRing().selectable(chosen, role = Role.RadioButton) { choose(n) }
                .padding(vertical = 5.dp).background(if (chosen) paletteTokens.ink else paletteTokens.surface2, shape)
                .padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                Text(n.toString(), color = if (chosen) paletteTokens.ground else paletteTokens.ink,
                    style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

@Composable
private fun ButtonList(draft: WidgetDraft, choices: Map<String, WidgetAction>, single: Boolean, selected: String?,
    select: (String) -> Unit, change: (WidgetDraft) -> Unit) {
    val all = if (single) choices.keys.toList() else (draft.buttons + choices.keys).distinct()
    all.forEach { id ->
        val action = choices[id]
        val label = action?.label ?: stringResource(R.string.widget_editor_unavailable)
        val index = draft.buttons.indexOf(id)
        val checked = if (single) id == draft.single else index >= 0
        val up = stringResource(R.string.widget_move_up, label)
        val down = stringResource(R.string.widget_move_down, label)
        fun move(delta: Int) = change(draft.swap(id, draft.buttons[index + delta]))
        key(id) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("controls-choice-$id")
                .background(if (selected == id) paletteTokens.accent.copy(alpha = .14f) else paletteTokens.surface,
                    RoundedCornerShape(14.dp)).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (single) RadioButton(checked, onClick = { change(draft.copy(single = id)) }, colors = nocturneRadioColors())
                else Checkbox(checked, { change(draft.toggle(id)) }, enabled = id != PRESET_OFF,
                    colors = nocturneCheckboxColors())
                Row(Modifier.weight(1f).heightIn(min = 48.dp).nocturneFocusRing()
                    .clickable(role = Role.Button) {
                        when {
                            single -> change(draft.copy(single = id))
                            !checked || action == null -> change(draft.toggle(id))
                            else -> select(id)
                        }
                    }
                    .semantics {
                        if (checked && !single) {
                            this.selected = selected == id
                            customActions = listOfNotNull(
                                CustomAccessibilityAction(up) { move(-1); true }.takeIf { index > 0 },
                                CustomAccessibilityAction(down) { move(1); true }.takeIf { index < draft.buttons.lastIndex })
                        }
                    },
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f))
                    if (checked && !single) {
                        Text((index + 1).toString(), style = MaterialTheme.typography.labelLarge, color = paletteTokens.ink2)
                        Icon(painterResource(R.drawable.ic_nc_grip), null,
                            Modifier.padding(end = 6.dp).size(18.dp), tint = paletteTokens.ink2)
                    }
                }
            }
        }
    }
}

@Composable
private fun PinnedWidgets() {
    val context = LocalContext.current
    val manager = AppWidgetManager.getInstance(context)
    // Discover only this app's own providers. Never offer another installation's pins.
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val providers = listOf(
        Triple(QuickControlsReceiver::class.java, QuickControlsConfigActivity::class.java, R.string.lake_controls),
        Triple(SingleActionReceiver::class.java, SingleActionConfigActivity::class.java, R.string.lake_single))
    var count = 0
    for ((provider, page, label) in providers) {
        val ids = remember(manager, provider, refresh) { manager.getAppWidgetIds(ComponentName(context, provider)).sorted() }
        count += ids.size
        ids.forEachIndexed { index, id ->
            NocturneTextButton(onClick = {
                context.startActivity(Intent(context, page).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
            }) { Text(stringResource(label, index + 1)) }
        }
    }
    if (count == 0) Text(stringResource(R.string.lake_widget_help), style = MaterialTheme.typography.bodyMedium)
    WidgetActivityButton()
}
