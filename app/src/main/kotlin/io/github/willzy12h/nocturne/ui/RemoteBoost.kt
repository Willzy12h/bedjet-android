package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.Phase
import io.github.willzy12h.nocturne.core.plan.PlanCompiler
import io.github.willzy12h.nocturne.core.plan.PlanException
import io.github.willzy12h.nocturne.core.plan.ProfileLimits
import io.github.willzy12h.nocturne.core.plan.TurboChain
import io.github.willzy12h.nocturne.core.protocol.Limits
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.ActionPreset
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.night.NightActions.Command

@Composable
internal fun RemoteBoost(model: AppViewModel, settings: Settings, guard: NightGuard, canRequest: Boolean) {
    val tokens = paletteTokens
    val context = LocalContext.current
    var reviewed by remember { mutableStateOf<CapturedQuickAction?>(null) }
    var edit by remember { mutableStateOf(false) }
    val turbo = minOf(settings.boostMinutes, Limits.TURBO_MINUTES)
    val heat = settings.boostMinutes - turbo
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("remote-boost-details")
        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.remote_boost_details)) {
            reviewed = model.quickAction(Command.BOOST).takeIf { it.end.deviceId == settings.deviceId() }
        }, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_nc_ramp), null, Modifier.size(24.dp), tint = tokens.visible(tokens.modeTileInk(null)))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.shortcut_boost), color = tokens.ink, style = MaterialTheme.typography.titleMedium)
            Text(if (heat > 0) stringResource(R.string.remote_boost_then_heat, durationText(turbo), durationText(heat))
                else stringResource(R.string.remote_boost_then_off, durationText(turbo)),
                color = tokens.ink2, style = MaterialTheme.typography.bodyMedium)
        }
        Text(stringResource(R.string.remote_details), color = tokens.readableText(tokens.accent, tokens.surface))
    }
    if (edit) BoostEditor(model, settings) { edit = false }
    reviewed?.let { captured ->
        val preset = requireNotNull(captured.end.actionPreset)
        val night by model.activeNight.collectAsStateWithLifecycle()
        val profiles by model.profiles.collectAsStateWithLifecycle()
        val limits = (night?.let { n -> n.profile ?: profiles.find { it.id == n.profileId } }
            ?: settings.resolveProfile(profiles, model.now()))?.limits ?: ProfileLimits()
        val stages = remember(preset, limits) {
            try {
                PlanCompiler.phaseSteps(Phase(preset.mode, preset.temperature, preset.fanPercent, preset.minutes),
                    limits, TurboChain.TURBO_THEN_HEAT)
            } catch (_: PlanException) { emptyList() }
        }
        val what = stringResource(R.string.guard_start_boost)
        AlertDialog(onDismissRequest = { reviewed = null }, title = { Text(stringResource(R.string.remote_boost_details)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    stages.forEachIndexed { i, step ->
                        val detail = if (step.mode == Mode.TURBO) stringResource(R.string.temporary_preset_temperature,
                            modeName(step.mode), tempText(step.temperature, settings.fahrenheit), (step.fanStep + 1) * 5,
                            durationText(step.durationMinutes)) else presetDetail(context, ActionPreset(step.mode, step.temperature,
                            (step.fanStep + 1) * 5, step.durationMinutes), settings.fahrenheit)
                        Text(stringResource(if (i == 0) R.string.remote_boost_first else R.string.remote_boost_then, detail))
                    }
                    if (stages.isEmpty()) Text(stringResource(R.string.remote_boost_profile_limit))
                    else Text(stringResource(if (night == null) R.string.remote_boost_finish else R.string.remote_boost_return))
                    NocturneOutlinedButton({ reviewed = null; edit = true }) { Text(stringResource(R.string.settings_boost_edit)) }
                }
            },
            confirmButton = { NocturneTextButton({
                reviewed = null
                guard.confirm(what, captured.temporary) { model.runCaptured(captured.end) }
            }, enabled = canRequest && stages.isNotEmpty()) { Text(stringResource(R.string.remote_boost_start)) } },
            dismissButton = { NocturneTextButton({ reviewed = null }) { Text(stringResource(R.string.remote_close)) } })
    }
}
