package io.github.willzy12h.nocturne.ui

import android.app.TimePickerDialog
import android.view.ContextThemeWrapper
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.night.manualRuntimeMaximum
import io.github.willzy12h.nocturne.night.manualMinutesUntil
import io.github.willzy12h.nocturne.night.nextManualFinish
import java.time.LocalTime

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemoteRunDuration(model: AppViewModel, s: DeviceStatus, device: String, canControl: Boolean, guard: NightGuard, dismiss: () -> Unit) {
    val tokens = paletteTokens
    val context = LocalContext.current
    if (s.mode == Mode.TURBO) {
        Text(stringResource(R.string.runtime_turbo), style = MaterialTheme.typography.bodyMedium, color = tokens.ink2)
        return
    }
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
        dismiss()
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
    val choices = listOf(10, 30, 60, 120, 150, 240, 480, maximumMinutes).filter { it in 1..maximumMinutes }.distinct()
    var chosen by remember(s.mode, s.targetTemperature, s.fanPercent, device, maximumMinutes, canControl) {
        mutableStateOf<CapturedDuration?>(null)
    }
    if (customDuration != null) return
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 460.dp).fillMaxWidth().padding(12.dp).testTag("mode-timer-dialog"),
            shape = RoundedCornerShape(24.dp), color = tokens.surface, contentColor = tokens.ink) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.studio_timer_mode, stringResource(R.string.remote_run_duration), modeName(s.mode)),
                    style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.studio_timer_limit, durationText(maximumMinutes)),
                    color = tokens.ink2, style = MaterialTheme.typography.bodyMedium)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f) 2 else 4) {
                    choices.forEach { minutes ->
                        val picked = chosen?.request?.actionPreset?.minutes == minutes
                        NocturneOutlinedButton({
                            chosen = captureDuration(model.graph, s, minutes, device)
                            finishError = false
                        }, enabled = canControl, modifier = Modifier.weight(1f).widthIn(min = if (minutes >= 150) 98.dp else 64.dp)
                            .semantics { selected = picked }
                            .testTag(if (minutes == maximumMinutes) "remote-run-max" else "timer-$minutes"),
                            colors = if (picked) ButtonDefaults.outlinedButtonColors(containerColor = tokens.accent,
                                contentColor = tokens.ground) else ButtonDefaults.outlinedButtonColors(),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)) {
                            if (minutes == maximumMinutes && minutes !in listOf(10, 30, 60, 120, 150, 240, 480))
                                Text(stringResource(R.string.remote_run_max, durationText(maximumMinutes)), textAlign = TextAlign.Center)
                            else Text(durationText(minutes), textAlign = TextAlign.Center)
                        }
                    }
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NocturneOutlinedButton({
                        customDuration = captureDuration(model.graph, s, ((s.remainingSeconds + 59) / 60).coerceIn(1, maximumMinutes), device)
                    }, enabled = canControl && maximumMinutes > 0) { Text(stringResource(R.string.remote_custom)) }
                    NocturneOutlinedButton(onClick = {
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
                                dismiss()
                                guard.confirm(label) { model.remoteDuration(label, captured.request, end) }
                            }
                        }, proposed.hour, proposed.minute, Format.twentyFourHour).apply { show(); styleNativeDialog(this, tokens) }
                    }, enabled = canControl && maximumMinutes > 0 && s.extra?.programStep == 0) {
                        Text(stringResource(R.string.finish_time_button))
                    }
                }
                if (finishError) Text(stringResource(R.string.finish_time_limit, durationText(maximumMinutes)),
                    color = MaterialTheme.colorScheme.error)
                if (s.isRunning && canControl && device.startsWith("ble:") && s.extra?.programStep == 0)
                    Text(stringResource(R.string.lake_timer_memory), style = MaterialTheme.typography.bodySmall, color = tokens.ink2)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NocturneButton(onClick = { chosen?.let(::runDuration) }, enabled = canControl && chosen != null,
                        modifier = Modifier.testTag("timer-confirm")) { Text(stringResource(R.string.studio_timer_change)) }
                    NocturneTextButton(onClick = dismiss, modifier = Modifier.testTag("timer-cancel")) {
                        Text(stringResource(R.string.feature_cancel))
                    }
                }
            }
        }
    }
}
