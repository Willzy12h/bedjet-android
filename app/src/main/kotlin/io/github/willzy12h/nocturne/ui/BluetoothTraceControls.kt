package io.github.willzy12h.nocturne.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.diagnostics.BluetoothTrace.State
import io.github.willzy12h.nocturne.graph
import kotlinx.coroutines.delay

/** One separate, opt-in file. No recording is included in a normal diagnostics or backup export. */
@Composable
internal fun BluetoothTraceControls(model: AppViewModel) {
    val trace = LocalContext.current.graph.bluetoothTrace
    var open by rememberSaveable { mutableStateOf(false) }
    var state by remember(trace) { mutableStateOf(trace.state()) }
    var clock by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var expired by remember { mutableStateOf(false) }
    // Only a random token goes in Android saved state, never the reviewed text.
    var token by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(CreateExportDocument("text/plain")) { uri ->
        picking = false
        if (uri == null) trace.cancel(token)
        else {
            val content = trace.takeReviewed(token)
            expired = content == null
            if (content != null) model.exportReviewedDiagnostics(uri, content)
        }
        token = null
        state = trace.state()
    }
    NocturneOutlinedButton({
        clock = false
        confirm = false
        expired = false
        state = trace.state()
        open = true
    }, Modifier.fillMaxWidth().testTag("ble-activity")) {
        Text(stringResource(R.string.ble_activity_open))
    }
    if (!open || picking) return
    LifecycleResumeEffect(trace) {
        state = trace.state()
        onPauseOrDispose { }
    }
    // Just one UI expiry boundary while the window is open. Never schedule a wakeup or poll.
    LaunchedEffect(trace, state) {
        trace.remaining()?.let { delay(it + 1); state = trace.state() }
    }
    val storageProblem by trace.storageProblem.collectAsState()
    val review = trace.reviewed(token)
    val dismiss: () -> Unit = {
        when {
            confirm -> confirm = false
            token != null -> { trace.cancel(token); token = null }
            else -> open = false
        }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.ble_activity_open)) },
        text = {
            if (review != null) {
                val lines = remember(review.token) { review.text.lines() }
                LazyColumn(Modifier.fillMaxWidth().testTag("ble-report"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { Text(stringResource(R.string.ble_activity_before_save)) }
                    items(lines) { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            } else key(state, confirm) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (expired || token != null) Text(stringResource(R.string.trace_not_written))
                    if (storageProblem) Text(stringResource(R.string.ble_activity_storage))
                    if (confirm && state != State.OFF) {
                        Text(stringResource(R.string.ble_activity_confirm))
                        NocturneButton({
                            trace.delete()
                            confirm = false
                            clock = false
                            state = trace.state()
                        }, Modifier.testTag("ble-delete-confirm")) {
                            // The dialog body sets a muted text colour. Keep the label legible on the filled button.
                            Text(stringResource(R.string.settings_delete), color = MaterialTheme.colorScheme.onPrimary)
                        }
                    } else {
                        Text(stringResource(when (state) {
                            State.OFF -> R.string.ble_activity_help
                            State.RECORDING -> R.string.ble_activity_live
                            State.STOPPED -> R.string.ble_activity_stopped
                        }))
                        Text(stringResource(R.string.ble_activity_privacy), style = MaterialTheme.typography.bodySmall)
                        when (state) {
                            State.OFF -> {
                                SwitchRow(stringResource(R.string.ble_activity_clock), stringResource(R.string.ble_activity_clock_note),
                                    clock, enabled = true) { clock = it }
                                NocturneOutlinedButton({
                                    expired = false
                                    token = null
                                    trace.start(clock)
                                    clock = false
                                    state = trace.state()
                                }, Modifier.testTag("ble-start")) { Text(stringResource(R.string.ble_activity_start)) }
                            }
                            State.RECORDING -> NocturneOutlinedButton({
                                trace.stop()
                                state = trace.state()
                            }, Modifier.testTag("ble-stop")) { Text(stringResource(R.string.trace_stop)) }
                            State.STOPPED -> NocturneOutlinedButton({
                                expired = false
                                token = trace.review()?.token
                                state = trace.state()
                            }, Modifier.testTag("ble-review")) { Text(stringResource(R.string.ble_activity_review)) }
                        }
                        if (state != State.OFF || storageProblem) NocturneTextButton({
                            if (state == State.OFF) trace.delete() else confirm = true
                        }, Modifier.testTag("ble-delete")) {
                            Text(stringResource(R.string.ble_activity_delete))
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (review != null) NocturneTextButton(dismiss, Modifier.testTag("ble-back")) {
                Text(stringResource(R.string.motion_back))
            }
        },
        confirmButton = {
            if (review != null) NocturneTextButton({
                picking = true
                picker.launch("nocturne-bluetooth.txt")
            }, Modifier.testTag("ble-save")) { Text(stringResource(R.string.diagnostics_save_txt)) }
            else NocturneTextButton(dismiss, Modifier.testTag("ble-close")) {
                Text(stringResource(if (confirm) R.string.feature_cancel else R.string.lake_close))
            }
        })
}
