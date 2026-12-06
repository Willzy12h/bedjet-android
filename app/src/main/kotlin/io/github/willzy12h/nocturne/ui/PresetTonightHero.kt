package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.night.NightActions.Command
import io.github.willzy12h.nocturne.night.reviewedProfileHash

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PresetTonightHero(model: AppViewModel, preset: ActiveNight, next: Profile?,
    evidence: TonightRunningEvidence, guard: NightGuard, busy: Boolean) {
    val tokens = paletteTokens
    LakePanel {
        val index = evidence.stepIndex
        val plan = evidence.confirmedPlan
        Text(if (index != null && plan != null) stringResource(R.string.bedside_preset_step,
            plan.firstStageNumber + index, plan.firstStageNumber + plan.steps.lastIndex)
            else stringResource(R.string.bedside_preset_unknown), style = MaterialTheme.typography.labelLarge, color = tokens.ink2)
        preset.profile?.let { Text(it.name, style = MaterialTheme.typography.headlineLarge, color = tokens.ink) }
        if (index == null) Text(stringResource(R.string.tonight_running_awaiting_status),
            style = MaterialTheme.typography.bodyMedium, color = tokens.ink2)
        else evidence.currentReading?.let {
            Text(observedMode(it, current = true, boost = false), style = MaterialTheme.typography.bodyLarge, color = tokens.ink)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val off = stringResource(R.string.guard_turn_off)
            NocturneButton(onClick = {
                val end = model.graph.actions.capture(Command.END_NIGHT, requireIdentity = true)
                if (end.expected == preset.identity && end.deviceId == preset.deviceId) guard.confirm(off) { model.runCaptured(end.copy(replacementConfirmed = true)) }
            }) { Text(stringResource(R.string.bedside_end_preset)) }
            next?.let { profile ->
                val replace = stringResource(R.string.bedside_replace_preset)
                NocturneOutlinedButton(onClick = {
                    val start = model.graph.actions.capture(Command.START_NIGHT, profile.id, requireIdentity = true)
                        .copy(reviewedProfileHash = reviewedProfileHash(profile))
                    if (start.expected == preset.identity && start.deviceId == preset.deviceId) guard.confirm(replace) {
                        model.runCaptured(start.copy(replacementConfirmed = true))
                    }
                }, enabled = !busy && model.startPreview(profile).plan != null) {
                    Text(stringResource(R.string.runtime_command_start_night))
                }
            }
        }
    }
}
