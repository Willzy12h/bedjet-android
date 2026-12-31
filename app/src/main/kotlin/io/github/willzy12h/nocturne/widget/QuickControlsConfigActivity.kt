package io.github.willzy12h.nocturne.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.ui.MainActivity
import io.github.willzy12h.nocturne.ui.NocturneTheme
import io.github.willzy12h.nocturne.ui.ThemeDuePrompt
import io.github.willzy12h.nocturne.ui.WidgetDestination
import io.github.willzy12h.nocturne.ui.WidgetStudio
import io.github.willzy12h.nocturne.ui.rememberThemePresentation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Opens Nocturne's quick preset editor, where the temperatures, times and fan of the presets are set. */
internal fun editPresetsIntent(context: Context, presetId: String? = null): Intent =
    Intent(context, MainActivity::class.java)
        .putExtra(MainActivity.EXTRA_EDIT_PRESETS, true)
        .apply {
            if (presetId != null) {
                // Distinct widget PendingIntents must stay tied to the right preset.
                data = android.net.Uri.Builder().scheme("nocturne").authority("saved-preset").appendPath(presetId).build()
                putExtra(MainActivity.EXTRA_REVIEW_PRESET, presetId)
            }
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

/** The "Edit presets in Nocturne" button and the line saying the presets themselves are set in the app. */
@Composable
internal fun EditPresetsInApp(context: Context) {
    Text(stringResource(R.string.widget_presets_in_app), style = MaterialTheme.typography.bodyMedium)
    OutlinedButton({ context.startActivity(editPresetsIntent(context)) }, Modifier.fillMaxWidth().testTag("edit-presets")) {
        Text(stringResource(R.string.widget_edit_presets))
    }
}

class QuickControlsConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureWidget(single = false)
    }
}

/** Saved choices belong to the exact provider and placement. A preview never sends a command. */
internal fun ComponentActivity.configureWidget(single: Boolean) {
    val id = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        ?: AppWidgetManager.INVALID_APPWIDGET_ID
    val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
    setResult(android.app.Activity.RESULT_CANCELED, result)
    val provider = ComponentName(this, if (single) SingleActionReceiver::class.java else QuickControlsReceiver::class.java)
    fun valid() = id > 0 && AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider == provider
    if (!valid()) { finish(); return }
    val host = this
    var initial by mutableStateOf<WidgetDraft?>(null)
    var saving by mutableStateOf(false)
    var failed by mutableStateOf(false)
    val destination = if (single) WidgetDestination.SHORTCUT else WidgetDestination.CONTROLS
    val widget = if (single) SingleActionWidget() else QuickControlsWidget()
    fun save(draft: WidgetDraft) {
        if (saving) return
        if (!valid()) { failed = true; return }
        saving = true
        failed = false
        lifecycleScope.launch {
            try {
                val glanceId = GlanceAppWidgetManager(host).getGlanceIdBy(id)
                updateAppWidgetState(host, glanceId) { prefs ->
                    check(valid())
                    if (single) {
                        val action = requireNotNull(widgetPreset(host, draft.single))
                        prefs[SingleActionWidget.KEY_PRESET] = action.key
                        val command = action.command
                        if (command == null) prefs.remove(SingleActionWidget.KEY_COMMAND)
                        else prefs[SingleActionWidget.KEY_COMMAND] = command.name
                        prefs[SingleActionWidget.KEY_LABEL] = action.label
                        if (action.profileId != null) prefs[SingleActionWidget.KEY_PROFILE] = action.profileId
                        else prefs.remove(SingleActionWidget.KEY_PROFILE)
                        prefs[QuickControlsWidget.KEY_SKIN] = draft.skin.name
                    } else {
                        check(draft.buttons.all { widgetPreset(host, it) != null })
                        draft.writePin(prefs)
                    }
                }
                if (valid()) {
                    val at = host.graph.activityMeter.visibility()
                    if (single) host.graph.widgetPush.invalidateTile(id)
                    widget.update(host, glanceId)
                    WidgetMetrics.pushed(host, 1, automatic = false,
                        reason = io.github.willzy12h.nocturne.diagnostics.ActivityField.DESIGN, at = at)
                    setResult(android.app.Activity.RESULT_OK, result)
                }
                finish()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                failed = true
                saving = false
            }
        }
    }
    setContent {
        val settings by graph.repository.settings.collectAsStateWithLifecycle()
        val theme = rememberThemePresentation(settings, graph::now)
        NocturneTheme(settings, theme.at, paletteOverride = theme.palette) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                val draft = initial
                if (draft == null) Column(Modifier.systemBarsPadding().padding(16.dp)) {
                    Text(stringResource(if (single) R.string.widget_tile_config else R.string.widget_controls_config),
                        style = MaterialTheme.typography.titleLarge)
                    if (failed) Text(stringResource(R.string.widget_editor_failed))
                } else WidgetStudio(draft, destination, Modifier.systemBarsPadding(), back = { finish() },
                    saving = saving, failed = failed, save = ::save)
                ThemeDuePrompt(theme)
            }
        }
    }
    lifecycleScope.launch {
        try {
            val glanceId = GlanceAppWidgetManager(host).getGlanceIdBy(id)
            val prefs = getAppWidgetState(host, PreferencesGlanceStateDefinition, glanceId)
            initial = if (single) {
                val base = WidgetDraft.defaults(host).copy(columns = 1, rows = 1)
                val saved = prefs[SingleActionWidget.KEY_PRESET] ?: prefs[SingleActionWidget.KEY_COMMAND]?.let { tileAction(host, prefs).key }
                if (saved == null) base else base.copy(single = saved, skin = WidgetSkin.from(prefs[QuickControlsWidget.KEY_SKIN]))
            } else WidgetDraft.fromPin(host, prefs)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        }
    }
}
