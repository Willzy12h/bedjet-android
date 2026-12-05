package io.github.willzy12h.nocturne.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import kotlinx.coroutines.flow.mapNotNull

@Composable
internal fun RemoteReport(model: AppViewModel, settings: Settings, current: Boolean, canRequest: Boolean, off: () -> Unit) {
    val status by model.status.collectAsStateWithLifecycle()
    val target = settings.deviceId()
    val selectedLink = model.graph.link
    val measurementTimes = remember(target, selectedLink) {
        selectedLink.sourcedStatus.mapNotNull { it?.takeIf { report -> report.isFrom(target) }?.measuredAtElapsedMs }
    }
    // A disconnect clears the live packet. Keep its last sensor time only for the same selected unit.
    val stamp by measurementTimes.collectAsStateWithLifecycle(initialValue = null)
    val tokens = paletteTokens
    var details by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().testTag("remote-report-strip").background(tokens.surface, shape)
        .border(1.dp, tokens.outline, shape).padding(horizontal = 12.dp, vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { StatusLine(model) }
            if (settings.deviceId() != null) IconButton(onClick = { details = true }) {
                Icon(painterResource(R.drawable.ic_nc_info), contentDescription = stringResource(R.string.remote_device_report),
                    tint = tokens.ink2)
            }
        }
        if (status != null) Box(Modifier.padding(bottom = 8.dp)) {
            BedJetReadings(model, settings, "remote", compact = true)
        } else if (settings.deviceId() != null) Text(stringResource(R.string.remote_connect),
            Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = tokens.ink2)
    }
    if (details) {
        val time = remember(settings.deviceId(), stamp) {
            stamp?.let { SystemClock.elapsedRealtime() - it }?.takeIf { it >= 0 }?.let { model.now().minusNanos(it * 1_000_000L) }
        }
        AlertDialog(onDismissRequest = { details = false },
            title = { Text(stringResource(R.string.remote_device_report)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusLine(model)
                    BedJetReadings(model, settings, "remote-details", compact = true)
                    status?.takeIf { it.isRunning && (it.mode.usesTemperature || it.mode == Mode.TURBO) }?.let {
                        Text(stringResource(if (current) R.string.remote_report_target else R.string.remote_last_target,
                            tempText(it.targetTemperature, settings.fahrenheit)))
                    }
                    if (time != null) Text(stringResource(R.string.remote_report_age, Format.dayClock(time)))
                    else if (!settings.demoMode) Text(stringResource(R.string.remote_report_age_unavailable))
                }
            },
            confirmButton = { NocturneTextButton({ details = false }) { Text(stringResource(R.string.remote_close)) } },
            dismissButton = { NocturneTextButton({ details = false; off() }, enabled = canRequest) {
                Text(stringResource(R.string.mode_off))
            } })
    }
}
