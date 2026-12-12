package io.github.willzy12h.nocturne.ui

import android.app.TimePickerDialog
import android.view.ContextThemeWrapper
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.night.manualRuntimeMaximum
import io.github.willzy12h.nocturne.night.manualMinutesUntil
import io.github.willzy12h.nocturne.night.nextManualFinish
import java.time.LocalTime

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemoteRunDuration(model: AppViewModel, s: DeviceStatus, device: String, canControl: Boolean, guard: NightGuard) {
    val tokens = paletteTokens
    val context = LocalContext.current
    val timerSet = stringResource(R.string.remote_timer_set)
    var finishError by remember(s.mode, canControl) { mutableStateOf(false) }
    var customDuration by remember(s.mode) { mutableStateOf<CapturedDuration?>(null) }
    var finishPicker by remember { mutableStateOf<TimePickerDialog?>(null) }
    DisposableEffect(canControl, device, s.mode) {
        onDispose { finishPicker?.dismiss(); finishPicker = null }
    }
    fun runDuration(captured: CapturedDuration) {
        val words = Format.Words { id, args -> context.getString(id, *args) }
        val what = context.getString(R.string.remote_custom_action, Format.duration(captured.request.actionPreset!!.minutes, words))
        guard.confirm(what, captured.temporary()) { model.remoteDuration(timerSet, captured.request) }
    }
    LaunchedEffect(canControl) { if (!canControl) customDuration = null }
    customDuration?.takeIf { canControl }?.let { captured ->
        CustomRunDuration(captured, model::now, onDismiss = { customDuration = null }, onConfirm = {
            customDuration = null
            runDuration(it)
        })
    }

    val maximumMinutes = if (s.isRunning) manualRuntimeMaximum(s) else 0
    val timerChoices = listOf(10, 30, 60, 120, 240).filter { it <= maximumMinutes }
    RemoteCard(stringResource(R.string.remote_run_duration), action = {
        if (s.isRunning && canControl) Text(stringResource(R.string.remote_reported_remaining,
            durationText((s.remainingSeconds + 59) / 60)), color = tokens.ink, style = MaterialTheme.typography.titleMedium)
    }) {
        if (s.mode == Mode.TURBO) {
            Text(stringResource(R.string.runtime_turbo), style = MaterialTheme.typography.bodyMedium, color = tokens.ink2)
            return@RemoteCard
        }
        if (s.isRunning && canControl && device.startsWith("ble:") && s.extra?.programStep == 0)
            Text(stringResource(R.string.lake_timer_memory), style = MaterialTheme.typography.bodySmall, color = tokens.ink2)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            timerChoices.forEach { minutes ->
                AssistChip({ runDuration(captureDuration(model.graph, s, minutes, device)) }, enabled = canControl,
                    modifier = if (minutes == maximumMinutes) Modifier.testTag("remote-run-max") else Modifier,
                    label = {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (minutes == maximumMinutes) Text(stringResource(R.string.remote_duration_max_prefix))
                            Text(durationText(minutes))
                        }
                    })
            }
            if (maximumMinutes > 0 && maximumMinutes !in timerChoices) AssistChip(
                { runDuration(captureDuration(model.graph, s, maximumMinutes, device)) }, enabled = canControl,
                label = { Text(stringResource(R.string.remote_run_max, durationText(spokenMaximum(maximumMinutes)))) },
                modifier = Modifier.testTag("remote-run-max"))
            AssistChip(onClick = {
                val now = model.now()
                val proposed = now.plusSeconds(s.remainingSeconds.toLong())
                val captured = captureDuration(model.graph, s, 1, device)
                val themed = ContextThemeWrapper(context, if (tokens.dark)
                    android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
                finishPicker = TimePickerDialog(themed, { _, hour, minute ->
                    val end = nextManualFinish(model.now(), LocalTime.of(hour, minute))
                    finishError = end == null || manualMinutesUntil(
                        model.now().toInstant(), end, captured.maximumMinutes) == null
                    if (!finishError && end != null) {
                        val label = context.getString(R.string.finish_time_result, Format.clock(end.atZone(now.zone)))
                        guard.confirm(label) { model.remoteDuration(label, captured.request, end) }
                    }
                }, proposed.hour, proposed.minute, Format.twentyFourHour).apply { show(); styleNativeDialog(this, tokens) }
            }, enabled = canControl && maximumMinutes > 0 && s.extra?.programStep == 0,
                label = { Text(stringResource(R.string.finish_time_button)) })
            AssistChip({ customDuration = captureDuration(model.graph, s,
                ((s.remainingSeconds + 59) / 60).coerceIn(1, maximumMinutes), device) }, enabled = canControl && maximumMinutes > 0,
                label = { Text(stringResource(R.string.remote_custom)) })
        }
        if (finishError) Text(stringResource(R.string.finish_time_limit, durationText(maximumMinutes)),
            color = MaterialTheme.colorScheme.error)
    }
}
