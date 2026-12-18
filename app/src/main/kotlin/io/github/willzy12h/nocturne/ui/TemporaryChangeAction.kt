package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.QuickDefaults
import io.github.willzy12h.nocturne.night.CommandRequest

/** Entry shared by Tonight and Remote. A preview captures the unit and night and has no hardware effect. */
@Composable
internal fun TemporaryChangeAction(model: AppViewModel, compact: Boolean = false) {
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
        captures = listOf(Mode.COOL, Mode.HEAT).associateWith {
            model.graph.actions.captureTemporary(QuickDefaults.resolve(settings, it))
        }
    }
    val button = Modifier.testTag("temporary-change-open")
    if (compact) NocturneTextButton(enabled = !busy, modifier = button, onClick = open) {
        Text(stringResource(R.string.temporary_change_heading))
    } else NocturneOutlinedButton(enabled = !busy, modifier = button, onClick = open) {
        Text(stringResource(R.string.temporary_change_heading))
    }
    val captured = captures?.get(mode) ?: return
    val request = captured.copy(actionPreset = requireNotNull(captured.actionPreset).copy(minutes = minutes))
    val preview = model.graph.actions.previewTemporary(request)
    AlertDialog(
        onDismissRequest = { captures = null },
        title = { Text(stringResource(if (reviewing) R.string.temporary_confirm else R.string.temporary_change_heading)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!reviewing) {
                    Segmented(listOf(Mode.COOL to modeName(Mode.COOL), Mode.HEAT to modeName(Mode.HEAT)), mode,
                        tag = "temporary-change-mode") { mode = it }
                    Segmented(listOf(5, 15, 30, 60).map { it to durationText(it) }, minutes,
                        tag = "temporary-change-minutes") { minutes = it }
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
