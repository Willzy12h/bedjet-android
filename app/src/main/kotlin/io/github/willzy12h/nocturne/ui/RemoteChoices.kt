package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.ActionPreset
import io.github.willzy12h.nocturne.core.store.QuickDefaults
import io.github.willzy12h.nocturne.night.RemoteGesture

@Composable
internal fun RemoteMemory(model: AppViewModel, device: String, status: DeviceStatus, enabled: Boolean) {
    val edit by model.unsavedRemote.collectAsStateWithLifecycle()
    val save = edit != (device to status.mode)
    val changing by model.graph.actions.fanTarget.collectAsStateWithLifecycle()
    val ramp = changing?.takeIf { it.device == device && it.mode == status.mode }
    var expanded by remember(device, status.mode, enabled) { mutableStateOf(false) }
    val pad = PaddingValues(horizontal = 9.dp, vertical = 3.dp)
    if (ramp != null) {
        NocturneOutlinedButton(onClick = { model.graph.actions.keepFan(ramp) },
            modifier = Modifier.testTag("remote-keep-fan"), contentPadding = pad) {
            Text(stringResource(R.string.motion_keep, status.fanPercent), style = MaterialTheme.typography.labelMedium)
        }
        return
    }
    Box {
        NocturneOutlinedButton(onClick = { expanded = true }, enabled = enabled,
            modifier = Modifier.testTag("remote-memory"), contentPadding = pad) {
            Text(stringResource(if (save) R.string.motion_memory else R.string.motion_once),
                style = MaterialTheme.typography.labelMedium)
            Icon(painterResource(R.drawable.ic_nc_chevron_down), null, modifier = Modifier.size(17.dp))
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            for (choice in listOf(true, false)) {
                DropdownMenuItem(text = { Text(stringResource(if (choice) R.string.motion_memory else R.string.motion_once)) },
                    modifier = Modifier.testTag("remote-remember-$choice"),
                    onClick = {
                        expanded = false
                        if (enabled) model.rememberRemoteEdits(device, status.mode, choice)
                    })
            }
        }
    }
}

@Composable
internal fun CompareCool(model: AppViewModel, device: String, status: DeviceStatus, draft: ActionPreset,
    fahrenheit: Boolean, enabled: Boolean, copy: (ActionPreset) -> Unit) {
    var reviewing by remember(device, enabled) { mutableStateOf<RemoteGesture?>(null) }
    var copied by remember(device, status.targetTemperature, status.fanStep) { mutableStateOf(false) }
    NocturneTextButton(onClick = { reviewing = RemoteGesture.begin(model.graph, device, status) }, enabled = enabled,
        modifier = Modifier.fillMaxWidth().testTag("remote-compare-cool")) {
        Text(stringResource(if (copied) R.string.motion_compare_copied else R.string.motion_compare))
    }
    val snapshot = reviewing ?: return
    val wanted = ActionPreset(Mode.COOL, status.targetTemperature, status.fanPercent, (status.remainingSeconds + 59) / 60)
    val valid = enabled && snapshot.valid(model.graph) && QuickDefaults.valid(wanted)
    @Composable fun value(label: String, item: ActionPreset) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Text(listOf(tempText(item.temperature, fahrenheit), stringResource(R.string.remote_percent_tick, item.fanPercent),
            durationText(item.minutes)).joinToString(" · "))
    }
    AlertDialog(onDismissRequest = { reviewing = null }, title = { Text(stringResource(R.string.motion_compare)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                value(stringResource(R.string.motion_live), wanted)
                value(stringResource(R.string.motion_draft), draft)
                Text(stringResource(if (valid) R.string.motion_draft_compare else R.string.motion_remote_changed))
            }
        },
        confirmButton = {
            NocturneTextButton(onClick = {
                if (snapshot.valid(model.graph) && model.status.value == status && valid) {
                    copy(wanted)
                    copied = true
                }
                reviewing = null
            }, enabled = valid, modifier = Modifier.testTag("remote-copy-cool")) {
                Text(stringResource(R.string.motion_compare_copy))
            }
        }, dismissButton = {
            NocturneTextButton(onClick = { reviewing = null }) { Text(stringResource(android.R.string.cancel)) }
        })
}

@Composable
internal fun RemoteTiming(status: DeviceStatus, now: java.time.ZonedDateTime, enabled: Boolean, onTimer: () -> Unit) {
    val left = (status.remainingSeconds + 59) / 60
    if (left <= 0) return
    RemoteDurationRow(left, enabled, if (status.mode == Mode.TURBO) null else onTimer)
    Text(stringResource(R.string.motion_off_at, Format.dayClock(now.plusSeconds(status.remainingSeconds.toLong()))),
        style = MaterialTheme.typography.bodySmall, color = paletteTokens.ink2)
}

@Composable
internal fun RemoteDurationRow(minutes: Int, enabled: Boolean, onTimer: (() -> Unit)?, draft: Boolean = false) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(if (draft) R.string.nap_end_duration else R.string.motion_run_left),
            Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        if (onTimer == null) Text(durationText(minutes))
        else NocturneOutlinedButton(onClick = onTimer, enabled = enabled,
            modifier = Modifier.testTag(if (draft) "draft-cool-duration" else "remote-change-timer"),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
            Text(durationText(minutes))
            Icon(painterResource(R.drawable.ic_nc_chevron_down), null, Modifier.size(17.dp))
        }
    }
}
