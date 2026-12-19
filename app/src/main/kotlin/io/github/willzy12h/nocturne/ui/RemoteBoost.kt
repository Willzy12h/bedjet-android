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
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.ActionPreset
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.night.NightActions.Command

@Composable
internal fun RemoteBoost(model: AppViewModel, settings: Settings, guard: NightGuard, canRequest: Boolean, modifier: Modifier = Modifier,
    stopping: io.github.willzy12h.nocturne.night.ConnectingCommand? = null) {
    val tokens = paletteTokens
    val context = LocalContext.current
    var reviewed by remember { mutableStateOf<CapturedQuickAction?>(null) }
    var edit by remember { mutableStateOf(false) }
    var confirmed by remember { mutableIntStateOf(0) }
    Row(modifier.heightIn(min = 48.dp).testTag("remote-boost-details").nocturneFocusRing(16.dp)
        .modeTileSurface(tokens, tokens.accent, false, androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.remote_boost_details)) {
            fun review() { reviewed = model.quickAction(Command.BOOST).takeIf { it.end.deviceId == settings.deviceId() } }
            val target = settings.deviceId()
            if (stopping != null && target != null) model.selectAfterOff(stopping, target, context.getString(R.string.shortcut_boost)) { review() }
            else review()
        }.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Box(Modifier.size(20.dp)) {
            Icon(painterResource(R.drawable.ic_nc_ramp), null, Modifier.size(20.dp), tint = tokens.visible(tokens.accent))
            ConfirmationMark(confirmed, "boost-saved", cover = true, saved = true)
        }
        Text(stringResource(R.string.shortcut_boost), color = tokens.readableText(tokens.accent, tokens.surface),
            style = MaterialTheme.typography.labelLarge)
    }
    if (edit) BoostEditor(model, settings, onSaved = { confirmed++ }) { edit = false }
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
