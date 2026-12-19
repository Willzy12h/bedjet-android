package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.restoreStages
import io.github.willzy12h.nocturne.core.plan.*
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import java.time.ZonedDateTime

/** The sheet has its own scroll position. Opening it never displaces Tonight or the selected step. */
@Composable
internal fun ProgrammeDetails(plan: Plan, settings: Settings, now: ZonedDateTime, canRehearse: Boolean,
    dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    var preview by rememberSaveable { mutableStateOf(false) }
    val rehearse = canRehearse && preview
    val close = { if (rehearse) preview = false else dismiss() }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.widthIn(max = 580.dp).fillMaxWidth().fillMaxHeight(.9f).testTag("programme-details"),
            shape = RoundedCornerShape(24.dp), color = paletteTokens.surface, contentColor = paletteTokens.ink) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(if (rehearse) R.string.motion_rehearse else R.string.motion_details_title),
                        Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    NocturneTextButton(onClick = close, modifier = Modifier.testTag("programme-close")) {
                        Text(stringResource(if (rehearse) R.string.motion_back else R.string.remote_close))
                    }
                }
                val list = rememberScrollState()
                val simulation = rememberScrollState()
                Column(Modifier.fillMaxWidth().verticalScroll(if (rehearse) simulation else list)
                    .padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (rehearse) Rehearsal(plan, settings.fahrenheit, now)
                    else {
                        if (canRehearse) NocturneOutlinedButton(onClick = { preview = true },
                            modifier = Modifier.fillMaxWidth().testTag("programme-rehearse")) {
                            Text(stringResource(R.string.motion_rehearse))
                        }
                        content()
                    }
                }
            }
        }
    }
}

/** Never let a confirmation survive a different unit, programme, revision, or active step. */
@Composable
internal fun ProgrammeResetControls(model: AppViewModel, plan: Plan, settings: Settings, profile: Profile?,
    night: ActiveNight?, evidence: TonightRunningEvidence, selected: Int?, now: ZonedDateTime,
    enabled: Boolean, onDone: () -> Unit) {
    val device = settings.deviceId()
    val reviewed = settings.tonightStageFans
    val current = if (night == null) 0 else evidence.stepIndex?.takeIf { evidence.confirmedPlan == plan } ?: return
    if (night == null && (profile == null || reviewed?.appliesTo(plan, profile, settings) != true)) return
    if (night != null && (night.deviceId != device || !now.isBefore(plan.steps[current].endsAt.minusMinutes(1)))) return
    val changed = plan.steps.indices.filter { i ->
        i >= current && plan.steps[i].fanSource?.mode?.usesFan == true &&
            (night == null || night.restoreStages(current, i) != null)
    }
    val existingLimit = plan.quietLimit?.takeIf {
        night == null || now.isBefore(plan.wake) && night.restoreStages(current)?.changeQuiet == 0
    }
    if (changed.isEmpty() && existingLimit == null) return
    if (existingLimit != null) Note(stringResource(R.string.motion_previous_limit, existingLimit))
    val edits = model.stageFans
    val live by edits.runningDraft.collectAsStateWithLifecycle()
    val planned by edits.plannedDraft.collectAsStateWithLifecycle()
    val target by edits.targetDraft.collectAsStateWithLifecycle()
    val ready = enabled && live == null && planned == null && target == null
    val single = selected?.takeIf { it in changed } ?: changed.singleOrNull()
    var confirm by remember(night?.identity, current, reviewed, device, profile, plan.wake, changed, selected) {
        mutableStateOf(false)
    }
    fun reset(index: Int?) {
        if (!ready || edits.runningDraft.value != null || edits.plannedDraft.value != null ||
            edits.targetDraft.value != null || model.busy.value) return
        if (night != null) {
            if (model.activeNight.value?.identity != night.identity ||
                !model.graph.now().isBefore(plan.steps[current].endsAt.minusMinutes(1))) return
            edits.running(night.restoreStages(current, index) ?: return)
        } else if (profile != null && reviewed != null) {
            val remove = if (index == null) changed else listOf(index)
            model.updateSettings { saved ->
                if (saved.deviceId() != device || model.activeNight.value != null ||
                    saved.tonightStageFans != reviewed || !reviewed.appliesTo(plan, profile, saved)) saved
                else {
                    val next = reviewed.copy(values = reviewed.values - remove, temperatures = reviewed.temperatures - remove,
                        restoreFans = reviewed.restoreFans - remove, quietLimit = reviewed.quietLimit.takeIf { index != null })
                    saved.copy(tonightStageFans = next.takeIf {
                        it.values.isNotEmpty() || it.temperatures.isNotEmpty() || it.quietLimit != null
                    })
                }
            }
        } else return
        edits.rememberUndo(null)
        onDone()
    }
    if (confirm) {
        Text(stringResource(if (night == null) R.string.motion_reset_pre else R.string.motion_reset_help),
            style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            NocturneTextButton(onClick = { confirm = false }, modifier = Modifier.weight(1f).testTag("stage-reset-cancel")) {
                Text(stringResource(android.R.string.cancel))
            }
            NocturneButton(onClick = { reset(null) }, enabled = ready, modifier = Modifier.weight(1f).testTag("stage-reset-confirm")) {
                Text(stringResource(R.string.motion_confirm_reset))
            }
        }
    } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (single != null) NocturneOutlinedButton(onClick = { reset(single) }, enabled = ready,
            modifier = Modifier.weight(1f).testTag("stage-revert")) {
            Text(stringResource(R.string.motion_revert_one, plan.firstStageNumber + single))
        }
        if (night?.isNap != true && night?.isQuickPreset != true)
            NocturneTextButton(onClick = { confirm = true }, enabled = ready, modifier = Modifier.weight(1f).testTag("stage-reset")) {
                Text(stringResource(if (night == null) R.string.lake_reset_tonight else R.string.motion_remaining))
            }
    }
}
