package io.github.willzy12h.nocturne.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.store.Bedding
import io.github.willzy12h.nocturne.core.store.EventKind
import io.github.willzy12h.nocturne.core.store.HistoryEvent
import io.github.willzy12h.nocturne.core.store.MorningComfort
import io.github.willzy12h.nocturne.core.store.NightRecord
import io.github.willzy12h.nocturne.ui.NocturneButton as Button
import io.github.willzy12h.nocturne.ui.NocturneTextButton as TextButton

@StringRes
internal fun beddingName(bedding: Bedding?): Int = when (bedding) {
    Bedding.CLOUD_SHEET -> R.string.bedding_cloud_sheet
    Bedding.UNDER_DUVET -> R.string.bedding_under_duvet
    null -> R.string.bedding_skip
}

@Composable
internal fun MorningCheckInAction(model: AppViewModel, night: NightRecord) {
    val active by model.activeNight.collectAsStateWithLifecycle()
    if (night.isTestRun || active?.recordId == night.id ||
        night.events.none { it.kind == EventKind.ENDED || it.kind == EventKind.STOPPED }) return
    val feedback = night.events.lastOrNull { it.kind == EventKind.MORNING_FEEDBACK }
    val settings by model.settings.collectAsStateWithLifecycle()
    val profiles by model.profiles.collectAsStateWithLifecycle()
    var editing by remember(night.id) { mutableStateOf(false) }
    var original by remember(night.id) { mutableStateOf<HistoryEvent?>(null) }
    var comfort by remember(night.id) { mutableStateOf<MorningComfort?>(null) }
    var bedding by remember(night.id) { mutableStateOf<Bedding?>(null) }
    var submitting by remember(night.id) { mutableStateOf(false) }
    var showSuggestion by remember(night.id) { mutableStateOf(false) }
    val availableSuggestion = model.morningCheckIn(night.id)?.suggestion
    AccentLink(stringResource(if (feedback == null) R.string.checkin_button else R.string.checkin_edit), {
        original = feedback
        comfort = feedback?.comfort
        bedding = feedback?.bedding
        editing = true
    }, modifier = Modifier.testTag("morning-check-in-${night.id}"), fontSize = 14.sp)
    if (availableSuggestion != null && !showSuggestion)
        AccentLink(stringResource(R.string.checkin_review), { showSuggestion = true }, fontSize = 14.sp)
    if (editing) AlertDialog(
        onDismissRequest = { if (!submitting) editing = false },
        title = { Text(stringResource(R.string.checkin_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.checkin_help))
                Column(Modifier.selectableGroup()) {
                    MorningComfort.values().forEach { option ->
                        CheckInOption(stringResource(comfortName(option)), comfort == option, !submitting) { comfort = option }
                    }
                }
                Text(stringResource(R.string.bedding_optional))
                Column(Modifier.selectableGroup()) {
                    listOf(null, Bedding.CLOUD_SHEET, Bedding.UNDER_DUVET).forEach { option ->
                        CheckInOption(stringResource(beddingName(option)), bedding == option, !submitting) { bedding = option }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = comfort != null && !submitting, onClick = {
                comfort?.let { selected ->
                    submitting = true
                    model.recordMorningCheckIn(night.id, selected, bedding, original) { result ->
                        submitting = false
                        editing = false
                        showSuggestion = result?.suggestion != null
                    }
                }
            }) { Text(stringResource(R.string.checkin_save)) }
        },
        dismissButton = { TextButton(enabled = !submitting, onClick = { editing = false }) { Text(stringResource(R.string.feature_cancel)) } },
    )
    availableSuggestion?.takeIf { showSuggestion }?.let { proposal ->
        val profile = profiles.firstOrNull { it.id == proposal.profileId }
        AlertDialog(
            onDismissRequest = { showSuggestion = false },
            title = { Text(stringResource(R.string.checkin_change_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val name = profile?.name ?: stringResource(R.string.checkin_this_profile)
                    if (proposal.changesFan) {
                        // Cool or Dry: more fan when too hot, less when too cold.
                        Text(stringResource(R.string.checkin_change_intro_fan, name,
                            stringResource(if (proposal.comfort == MorningComfort.TOO_HOT) R.string.checkin_raise else R.string.checkin_lower)))
                        val oldQuiet = proposal.expectedMiddle.quietFan
                        val newQuiet = proposal.proposedMiddle.quietFan
                        if (proposal.expectedMiddle.fanShape == io.github.willzy12h.nocturne.core.plan.FanShape.QUIET_MIDDLE && oldQuiet != null && newQuiet != null) {
                            val delta = newQuiet.settle - oldQuiet.settle
                            Text(stringResource(R.string.checkin_all_fan_change, if (delta >= 0) "+" else "−", kotlin.math.abs(delta)))
                            Text(stringResource(R.string.checkin_quiet_fan_change, oldQuiet.settle, newQuiet.settle,
                                oldQuiet.asleep, newQuiet.asleep, oldQuiet.rise, newQuiet.rise))
                        } else {
                            Text(stringResource(R.string.checkin_fan_start_change, proposal.expectedMiddle.fanStart, proposal.proposedMiddle.fanStart))
                            Text(stringResource(R.string.checkin_fan_end_change, proposal.expectedMiddle.fanEnd, proposal.proposedMiddle.fanEnd))
                        }
                    } else {
                        Text(stringResource(R.string.checkin_change_intro, name,
                            stringResource(if (proposal.comfort == MorningComfort.TOO_HOT) R.string.checkin_lower else R.string.checkin_raise)))
                        Text(stringResource(R.string.checkin_start_change, tempText(proposal.expectedMiddle.tempStart, settings.fahrenheit),
                            tempText(proposal.proposedMiddle.tempStart, settings.fahrenheit)))
                        Text(stringResource(R.string.checkin_end_change, tempText(proposal.expectedMiddle.tempEnd, settings.fahrenheit),
                            tempText(proposal.proposedMiddle.tempEnd, settings.fahrenheit)))
                    }
                    Text(stringResource(R.string.checkin_future_only))
                }
            },
            confirmButton = {
                // Keep full, multi-line actions separate at large font scales; the dialog's
                // baseline-aligned action flow can overlap these differently sized controls.
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End) {
                    Button(onClick = {
                        model.acceptMorningSuggestion(proposal) { showSuggestion = false }
                    }) { Text(stringResource(R.string.checkin_apply)) }
                    TextButton(onClick = { showSuggestion = false }) { Text(stringResource(R.string.checkin_keep)) }
                }
            },
        )
    }
}

@Composable
private fun CheckInOption(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, enabled = enabled, colors = nocturneRadioColors())
        Text(label, Modifier.padding(start = 10.dp))
    }
}
