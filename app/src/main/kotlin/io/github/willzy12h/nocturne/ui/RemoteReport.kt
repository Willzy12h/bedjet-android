package io.github.willzy12h.nocturne.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import kotlinx.coroutines.flow.mapNotNull

/** Persist the last sensor time for this target so a disconnected report can be dated. */
@Composable
internal fun BedJetReportDialog(model: AppViewModel, visible: Boolean, onDismiss: () -> Unit) {
    val settings by model.settings.collectAsStateWithLifecycle()
    key(settings.deviceId()) { DeviceReportForTarget(model, settings, visible, onDismiss) }
}

@Composable
private fun DeviceReportForTarget(model: AppViewModel, settings: Settings, visible: Boolean, onDismiss: () -> Unit) {
    val status by model.status.collectAsStateWithLifecycle()
    val target = settings.deviceId()
    val selectedLink = model.graph.link
    val measurementTimes = remember(target, selectedLink) {
        selectedLink.sourcedStatus.mapNotNull { it?.takeIf { report -> report.isFrom(target) }?.measuredAtElapsedMs }
    }
    // A disconnect clears the live packet. Keep its last sensor time only for the same selected unit.
    val stamp by measurementTimes.collectAsStateWithLifecycle(initialValue = null)
    val guard = rememberNightGuard(model)
    if (visible) {
        val state by model.linkState.collectAsStateWithLifecycle()
        val live by model.hasLiveStatus.collectAsStateWithLifecycle()
        val recent by model.readingFresh.collectAsStateWithLifecycle()
        val released by model.graph.sessions.released.collectAsStateWithLifecycle()
        val bluetoothOff by model.bluetoothOff.collectAsStateWithLifecycle()
        val current = remoteReportIsCurrent(state, live, settings.demoMode, recent, released, bluetoothOff)
        val canRequest = canRequestBedJet(model)
        val offLabel = stringResource(R.string.guard_turn_off)
        val time = remember(settings.deviceId(), stamp) {
            stamp?.let { SystemClock.elapsedRealtime() - it }?.takeIf { it >= 0 }?.let { model.now().minusNanos(it * 1_000_000L) }
        }
        AlertDialog(onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.remote_device_report)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusLine(model)
                    BedJetReadings(model, settings, "remote-details", current = current, compact = true)
                    status?.takeIf { it.isRunning && (it.mode.usesTemperature || it.mode == Mode.TURBO) }?.let {
                        Text(stringResource(if (current) R.string.remote_report_target else R.string.remote_last_target,
                            tempText(it.targetTemperature, settings.fahrenheit)))
                    }
                    if (time != null) Text(stringResource(R.string.remote_report_age, Format.dayClock(time)))
                    else if (!settings.demoMode) Text(stringResource(R.string.remote_report_age_unavailable))
                    HorizontalDivider()
                    DiagnosticsExport(model, statusPreview = true)
                }
            },
            confirmButton = { NocturneTextButton(onDismiss) { Text(stringResource(R.string.remote_close)) } },
            dismissButton = { NocturneTextButton({
                val request = model.graph.actions.capture(io.github.willzy12h.nocturne.night.NightActions.Command.OFF, requireIdentity = true)
                onDismiss()
                guard.confirm(offLabel) { model.runCaptured(request.copy(replacementConfirmed = request.expected != null)) }
            }, enabled = canRequest) {
                Text(stringResource(R.string.mode_off))
            } })
    }
}
