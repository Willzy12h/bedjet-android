package io.github.willzy12h.nocturne.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.store.BugTrace
import kotlinx.coroutines.delay

@Composable
internal fun BugTraceControls(model: AppViewModel) {
    val trace = model.bugTrace
    var state by remember(trace) { mutableStateOf(trace.state()) }
    // Persist only the token across recreation. The actual review is in process memory.
    var token by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var expired by remember { mutableStateOf(false) }
    LaunchedEffect(trace, state) {
        trace.remainingMillis()?.let { delay(it + 1); state = trace.state() }
    }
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
    Text(stringResource(R.string.trace_help))
    if (expired) Text(stringResource(R.string.trace_not_written))
    when (state) {
        BugTrace.State.OFF -> NocturneOutlinedButton(onClick = { model.startBugTrace(); state = trace.state() }) {
            Text(stringResource(R.string.trace_start))
        }
        BugTrace.State.RECORDING -> NocturneOutlinedButton(onClick = { model.stopBugTrace(); state = trace.state() }) {
            Text(stringResource(R.string.trace_stop))
        }
        BugTrace.State.STOPPED -> {
            NocturneOutlinedButton(onClick = { expired = false; token = trace.review()?.token }) {
                Text(stringResource(R.string.trace_review))
            }
            NocturneTextButton(onClick = { model.deleteBugTrace(); token = null; state = trace.state() }) {
                Text(stringResource(R.string.trace_delete))
            }
        }
    }
    trace.reviewed(token)?.takeUnless { picking || state != BugTrace.State.STOPPED }?.let { review ->
        val dismiss = { trace.cancel(token); token = null }
        AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.trace_review)) },
            text = { Text(review.text, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = { NocturneTextButton(onClick = { picking = true; picker.launch("nocturne-bug-trace.txt") }) {
                Text(stringResource(R.string.diagnostics_save))
            } },
            dismissButton = { NocturneTextButton(onClick = dismiss) { Text(stringResource(R.string.feature_cancel)) } })
    }
}
