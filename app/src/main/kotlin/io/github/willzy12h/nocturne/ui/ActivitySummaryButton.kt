package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.diagnostics.ActivityCounts
import io.github.willzy12h.nocturne.diagnostics.ActivityField.*
import io.github.willzy12h.nocturne.diagnostics.ActivityFilter
import io.github.willzy12h.nocturne.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** No live subscription. Read once when asked and keep the same snapshot across all three filters. */
@Composable
internal fun ActivitySummaryButton() {
    val meter = LocalContext.current.graph.activityMeter
    ActivitySummaryPanel { clear ->
        withContext(Dispatchers.IO) {
            if (clear) meter.reset(dayOnly = true)
            meter.day()
        }
    }
}

@Composable
internal fun ActivitySummaryPanel(read: suspend (clear: Boolean) -> ActivityCounts) {
    var open by rememberSaveable { mutableStateOf(false) }
    NocturneOutlinedButton({ open = true }, Modifier.fillMaxWidth().testTag("daily-activity")) {
        Text(stringResource(R.string.daily_activity))
    }
    if (!open) return
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<ActivityCounts?>(null) }
    var problem by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var confirm by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(ActivityFilter.ALL) }
    suspend fun load(clear: Boolean) {
        try {
            summary = read(clear)
            problem = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            problem = true
        } finally {
            busy = false
        }
    }
    fun reload(clear: Boolean) {
        if (busy) return
        confirm = false
        busy = true
        scope.launch { load(clear) }
    }
    LaunchedEffect(Unit) { load(clear = false) }
    // Open one complete window. The first asynchronous result must be observed by the parent,
    // even if it arrives while a dialog would still be attaching its own composition.
    val snapshot = summary
    val unavailable = problem
    if (snapshot == null && !unavailable) return

    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.daily_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (unavailable) Text(stringResource(R.string.daily_unavailable))
                else snapshot?.let { totals ->
                    ActivityFilters(filter) { filter = it; confirm = false }
                    if (totals.hasUnclassified()) Text(stringResource(R.string.daily_earlier),
                        style = MaterialTheme.typography.bodySmall)
                    DailyActivity(totals, filter)
                    Text(stringResource(if (confirm) R.string.daily_confirm_note else R.string.daily_scope),
                        style = MaterialTheme.typography.bodySmall)
                    NocturneTextButton({
                        if (confirm) reload(clear = true) else confirm = true
                    }, Modifier.testTag("daily-clear"), enabled = !busy) {
                        Text(stringResource(if (confirm) R.string.daily_confirm else R.string.daily_clear))
                    }
                }
            }
        },
        dismissButton = {
            NocturneTextButton({ reload(clear = false) }, Modifier.testTag("daily-refresh"), enabled = !busy) {
                Text(stringResource(R.string.daily_refresh))
            }
        },
        confirmButton = {
            NocturneTextButton({ open = false }, Modifier.testTag("daily-close")) { Text(stringResource(R.string.lake_close)) }
        })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityFilters(current: ActivityFilter, select: (ActivityFilter) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (option in ActivityFilter.entries) {
            val title = when (option) {
                ActivityFilter.ALL -> R.string.daily_all
                ActivityFilter.FOREGROUND -> R.string.daily_foreground
                ActivityFilter.BACKGROUND -> R.string.daily_background
            }
            FilterChip(selected = option == current, onClick = { select(option) },
                label = { Text(stringResource(title), style = MaterialTheme.typography.labelMedium) },
                modifier = Modifier.testTag("daily-${option.name.lowercase()}").heightIn(min = 48.dp).widthIn(min = 48.dp),
                colors = nocturneFilterChipColors())
        }
    }
    Text(stringResource(R.string.daily_visibility), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun DailyActivity(counts: ActivityCounts, filter: ActivityFilter) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Text(stringResource(R.string.daily_widgets), style = MaterialTheme.typography.titleMedium, color = paletteTokens.ink)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        WidgetCount(R.string.widget_counts_pushes, counts[PUSH, filter], "daily-pushes")
        WidgetCount(R.string.widget_counts_idle, counts[IDLE, filter], "daily-idle")
        WidgetCount(R.string.widget_counts_dark, counts[DARK, filter], "daily-dark")
        WidgetCount(R.string.widget_counts_system, counts[HOST, filter], "daily-host")
    }
    Text(stringResource(R.string.daily_idle_help), style = MaterialTheme.typography.bodySmall)
    NocturneTextButton({ expanded = !expanded }, Modifier.testTag("daily-reasons")) {
        Text(stringResource(if (expanded) R.string.daily_hide else R.string.daily_show))
    }
    if (expanded) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            WidgetCount(R.string.daily_initial, counts[INITIAL, filter], "daily-initial")
            WidgetCount(R.string.daily_action, counts[TAP, filter], "daily-action")
            WidgetCount(R.string.daily_clock, counts[CLOCK, filter], "daily-clock")
            WidgetCount(R.string.daily_plan, counts[PLAN, filter], "daily-plan")
            WidgetCount(R.string.daily_status, counts[STATUS, filter], "daily-status")
            WidgetCount(R.string.daily_readout, counts[READOUT, filter], "daily-readout")
            WidgetCount(R.string.daily_link, counts[LINK, filter], "daily-link")
            WidgetCount(R.string.daily_design, counts[DESIGN, filter], "daily-design")
        }
        Text(stringResource(R.string.daily_reasons_note), style = MaterialTheme.typography.bodySmall)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            WidgetCount(R.string.daily_filtered, counts[FILTERED, filter], "daily-filtered")
            WidgetCount(R.string.daily_spared, counts[SPARED, filter], "daily-spared")
            WidgetCount(R.string.daily_missed, counts[MISSED_UPDATE, filter], "daily-missed")
        }
    }
    HorizontalDivider()
    Text(stringResource(R.string.daily_checks), style = MaterialTheme.typography.titleMedium, color = paletteTokens.ink)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        WidgetCount(R.string.widget_counts_scheduled, counts[SCHEDULED, filter], "daily-scheduled")
        WidgetCount(R.string.widget_counts_nearby, counts[NEARBY, filter], "daily-nearby")
        WidgetCount(R.string.widget_counts_replies, counts[REPLY, filter], "daily-replies")
    }
    HorizontalDivider()
    Text(stringResource(R.string.daily_bluetooth), style = MaterialTheme.typography.titleMedium, color = paletteTokens.ink)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        WidgetCount(R.string.daily_ready, counts[CONNECTED, filter], "daily-connected")
        WidgetCount(R.string.daily_reconnected, counts[RECONNECTED, filter], "daily-reconnected")
        WidgetCount(R.string.daily_failed, counts[FAILED, filter], "daily-failed")
        WidgetCount(R.string.daily_retries, counts[RETRY, filter], "daily-retry")
    }
    if (expanded) Text(stringResource(R.string.daily_radio_help), style = MaterialTheme.typography.bodySmall)
}
