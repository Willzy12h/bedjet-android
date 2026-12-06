package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.night.CommandRequest
import io.github.willzy12h.nocturne.night.NightActions.Command
import io.github.willzy12h.nocturne.night.reviewedProfileHash
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NapRunningHero(model: AppViewModel, night: ActiveNight, profile: Profile?,
    evidence: TonightRunningEvidence, busy: Boolean) {
    var replace by remember(night.identity) { mutableStateOf<CommandRequest?>(null) }
    val target = model.graph.actions.capture(Command.END_NIGHT, requireIdentity = true).copy(expected = night.identity)
    LakePanel {
        Text(stringResource(R.string.nap_title), style = MaterialTheme.typography.labelLarge)
        Text(stringResource(if (evidence.stepIndex != null) R.string.nap_running else R.string.nap_status_unknown),
            style = MaterialTheme.typography.headlineLarge, modifier = Modifier.testTag("nap-running-state"))
        Text(stringResource(if (night.wakeFromAlarm) R.string.nap_chosen_alarm else R.string.nap_planned_end,
            Format.dayClock(night.wakeAt)), modifier = Modifier.testTag("tonight-fixed-wake"))
        if (night.endsAt != night.wakeAt)
            Note(stringResource(R.string.nap_editor_finishes, Format.dayClock(night.endsAt)))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NocturneOutlinedButton(onClick = { model.runCaptured(target.copy(replacementConfirmed = true)) },
                enabled = !busy && target.deviceId == night.deviceId, modifier = Modifier.testTag("tonight-end-night")) {
                Text(stringResource(R.string.nap_end))
            }
            NocturneTextButton(onClick = {
                profile?.let { replace = model.graph.actions.capture(Command.START_NIGHT, it.id, requireIdentity = true)
                    .copy(expected = night.identity, reviewedProfileHash = reviewedProfileHash(it)) }
            }, enabled = !busy && target.deviceId == night.deviceId && profile != null && model.startPreview(profile).plan != null,
                modifier = Modifier.testTag("nap-switch-tonight")) { Text(stringResource(R.string.nap_switch)) }
        }
    }
    replace?.let { request ->
        AlertDialog(onDismissRequest = { replace = null }, title = { Text(stringResource(R.string.nap_switch_title)) },
            text = { Text(stringResource(R.string.nap_switch_detail)) },
            confirmButton = { NocturneTextButton(onClick = {
                replace = null
                model.withConfirmedNight(night.identity) { model.runCaptured(request.copy(replacementConfirmed = true)) }
            }) { Text(stringResource(R.string.nap_switch_confirm)) } },
            dismissButton = { NocturneTextButton(onClick = { replace = null }) { Text(stringResource(R.string.nap_switch_keep)) } })
    }
}
