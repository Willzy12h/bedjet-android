package io.github.willzy12h.nocturne.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.widget.WidgetMetrics
import io.github.willzy12h.nocturne.widget.WidgetRefresh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun WidgetCount(label: Int, count: Long, tag: String) {
    Row(Modifier.fillMaxWidth().testTag("widget-count-$tag").semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Text(count.toString(), fontWeight = FontWeight.SemiBold, color = paletteTokens.ink)
    }
}

/** Phone-wide controls, outside the per-pin design draft. Viewing or resetting the snapshot does no widget work. */
@Composable
internal fun WidgetActivityButton() {
    val context = LocalContext.current
    WidgetActivityPanel { reset ->
        withContext(Dispatchers.IO) {
            if (reset) WidgetMetrics.reset(context)
            WidgetMetrics.snapshot(context)
        }
    }
}

@Composable
internal fun WidgetActivityPanel(read: suspend (reset: Boolean) -> WidgetMetrics.Counts) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    NocturneOutlinedButton({ open = true }, Modifier.fillMaxWidth().testTag("widget-activity")) {
        Text(stringResource(R.string.widget_activity))
    }
    if (!open) return
    var enabled by remember { mutableStateOf(WidgetRefresh.checksEnabled(context)) }
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<WidgetMetrics.Counts?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    suspend fun load(reset: Boolean) {
        try {
            snapshot = read(reset)
            failed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            busy = false
        }
    }
    fun reload(reset: Boolean) {
        if (busy) return
        confirmReset = false
        busy = true
        scope.launch { load(reset) }
    }
    LaunchedEffect(Unit) { load(reset = false) }
    // Open once the first snapshot is ready. Keep the last full set of counts during a refresh.
    val counts = snapshot
    val unavailable = failed
    if (counts == null && !unavailable) return

    AlertDialog(onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.widget_activity)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.widget_updates_explain))
                SwitchRow(stringResource(R.string.widget_checks), stringResource(R.string.widget_checks_help),
                    enabled, Modifier.testTag("widget-checks")) {
                    WidgetRefresh.setChecksEnabled(context, it)
                    enabled = WidgetRefresh.checksEnabled(context)
                }
                if (unavailable) Text(stringResource(R.string.daily_unavailable))
                else if (counts != null) {
                    val since = DateUtils.formatDateTime(context, counts.since, DateUtils.FORMAT_SHOW_DATE or
                        DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_TIME)
                    Text(stringResource(R.string.widget_counts_since, since), style = MaterialTheme.typography.titleMedium)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        WidgetCount(R.string.widget_counts_pushes, counts.pushes, "pushes")
                        WidgetCount(R.string.widget_counts_idle, counts.idle, "idle")
                        WidgetCount(R.string.widget_counts_dark, counts.idleScreenOff, "dark")
                        WidgetCount(R.string.widget_counts_system, counts.android, "system")
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        WidgetCount(R.string.widget_counts_scheduled, counts.scheduled, "scheduled")
                        WidgetCount(R.string.widget_counts_nearby, counts.nearby, "nearby")
                        WidgetCount(R.string.widget_counts_replies, counts.answered, "replies")
                    }
                    Text(stringResource(R.string.widget_counts_explain), style = MaterialTheme.typography.bodySmall)
                }
                NocturneTextButton({ reload(reset = false) }, Modifier.testTag("widget-counts-reload"), enabled = !busy) {
                    Text(stringResource(R.string.widget_counts_reload))
                }
            }
        },
        dismissButton = {
            if (!unavailable) NocturneTextButton({
                if (confirmReset) reload(reset = true) else confirmReset = true
            }, Modifier.testTag("widget-counts-reset"), enabled = !busy) {
                Text(stringResource(if (confirmReset) R.string.widget_counts_confirm else R.string.widget_counts_reset))
            }
        },
        confirmButton = {
            NocturneTextButton({ open = false }, Modifier.testTag("widget-activity-done")) { Text(stringResource(R.string.lake_close)) }
        })
}
