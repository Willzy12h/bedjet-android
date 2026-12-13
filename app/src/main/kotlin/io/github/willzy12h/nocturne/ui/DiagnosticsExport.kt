package io.github.willzy12h.nocturne.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.willzy12h.nocturne.R
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiagnosticsExport(model: AppViewModel, statusPreview: Boolean = false) {
    val context = LocalContext.current
    var includeAlarmTimes by rememberSaveable { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(false) }
    // Android may recreate the activity while its document picker is in front.
    var reviewedReport by rememberSaveable { mutableStateOf<String?>(null) }
    var summary by rememberSaveable { mutableStateOf(false) }
    var choosingFile by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(CreateExportDocument(if (statusPreview) "text/plain" else "application/json")) { uri ->
        choosingFile = false
        if (uri != null) {
            reviewedReport?.let { model.exportReviewedDiagnostics(uri, it) }
            reviewedReport = null
        }
    }

    Text(stringResource(R.string.settings_diagnostics_help), style = MaterialTheme.typography.bodySmall)
    SwitchRow(stringResource(R.string.diagnostics_times), stringResource(R.string.diagnostics_times_help), includeAlarmTimes,
        enabled = !preparing) { includeAlarmTimes = it }
    NocturneOutlinedButton(onClick = {
        preparing = true
        scope.launch {
            try { summary = false; reviewedReport = model.diagnosticsPreview(includeAlarmTimes) }
            finally { preparing = false }
        }
    }, enabled = !preparing) {
        Text(stringResource(if (preparing) R.string.diagnostics_preparing else R.string.settings_diagnostics_export))
    }

    reviewedReport?.takeUnless { choosingFile }?.let { full ->
        val short = remember(full) { if (statusPreview) supportSummary(full) else null }
        val report = if (summary && short != null) short else full
        AlertDialog(onDismissRequest = { reviewedReport = null },
            title = { Text(stringResource(R.string.diagnostics_preview)) },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.lake_privacy), style = MaterialTheme.typography.bodySmall)
                    if (short != null) NocturneTextButton({ summary = !summary },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("diagnostics-short")) {
                        Text(stringResource(if (summary) R.string.lake_full_report else R.string.lake_short_report))
                    }
                    Text(report, Modifier.fillMaxWidth().testTag("diagnostics-preview-content"),
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                // Material places a two-line action group and a shorter dismiss action on
                // overlapping rows at large text. Let one layout measure all three targets.
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    if (statusPreview) NocturneTextButton(onClick = {
                        val clip = ClipData.newPlainText("Nocturne diagnostics", report)
                        clip.description.extras = PersistableBundle().apply {
                            putBoolean("android.content.extra.IS_SENSITIVE", true)
                        }
                        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
                    }, modifier = Modifier.testTag("diagnostics-copy")) {
                        Text(stringResource(R.string.diagnostics_copy_clipboard))
                    }
                    if (!summary) NocturneTextButton(onClick = {
                        choosingFile = true
                        val extension = if (statusPreview) "txt" else "json"
                        picker.launch("nocturne-diagnostics-${model.now().toLocalDate()}.$extension")
                    }, modifier = Modifier.testTag("diagnostics-save")) {
                        Text(stringResource(if (statusPreview) R.string.diagnostics_save_txt else R.string.diagnostics_save))
                    }
                    NocturneTextButton(onClick = { reviewedReport = null }) {
                        Text(stringResource(R.string.feature_cancel))
                    }
                }
            })
    }
}

/** Derive from the frozen review only. Never truncate arbitrary JSON or copy an unreviewed suffix. */
internal fun supportSummary(snapshot: String): String? = runCatching {
    val data = Json.parseToJsonElement(snapshot).jsonObject
    val alarm = data.getValue("alarm").jsonObject
    buildJsonObject {
        for (key in listOf("version", "linkState", "nightConfidence", "hasRuntimeReason"))
            data[key]?.let { put(key, it.jsonPrimitive) }
        putJsonObject("alarm") {
            for (key in listOf("reason", "wakeState", "wakeOrigin", "sourceAccepted", "matchesSavedWake"))
                alarm[key]?.let { put(key, it.jsonPrimitive) }
        }
        putJsonArray("events") {
            data.getValue("events").jsonArray.take(5).forEach { event ->
                add(buildJsonObject {
                    for (key in listOf("kind", "minutesAgo")) event.jsonObject[key]?.let { put(key, it.jsonPrimitive) }
                })
            }
        }
    }.toString()
}.getOrNull()
