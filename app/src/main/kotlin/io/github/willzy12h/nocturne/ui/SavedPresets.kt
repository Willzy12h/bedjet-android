package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.plan.QuickPreset
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.QuickDefaults
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.night.NightActions
import java.util.UUID

internal data class PresetSheetRequest(val reviewId: String?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SavedPresets(model: AppViewModel, settings: Settings, seen: DeviceStatus?, guard: NightGuard, canRequest: Boolean) {
    var open by rememberSaveable { mutableStateOf(false) }
    var editingDefaults by rememberSaveable { mutableStateOf(false) }
    var initial by rememberSaveable { mutableStateOf<String?>(null) }
    var replacement by remember { mutableStateOf<NightActions.QuickStart?>(null) }
    val sending = rememberPresetSending()
    var editMode by rememberSaveable { mutableStateOf<Mode?>(null) }
    var editBoost by rememberSaveable { mutableStateOf(false) }
    val requested by model.presetSheetRequest.collectAsStateWithLifecycle()
    var reviewId by rememberSaveable { mutableStateOf<String?>(null) }
    val example = stringResource(R.string.quick_sequence_example_name)
    LaunchedEffect(requested) {
        requested?.let { request ->
            initial = null
            replacement = null
            editMode = null
            editBoost = false
            reviewId = request.reviewId
            open = true
            model.presetSheetRequest.compareAndSet(request, null)
        }
    }
    val tokens = paletteTokens
    if (!open) Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.quick_sequences), Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleLarge, color = tokens.ink)
            NocturneTextButton({ reviewId = null; open = true }, Modifier.testTag("remote-saved-presets")) {
                Text(stringResource(R.string.studio_manage), color = tokens.readableText(tokens.accent, tokens.ground))
            }
        }
        if (settings.customPresets.isEmpty()) {
            NocturneOutlinedButton({
                reviewId = null
                initial = QuickPreset(UUID.randomUUID().toString(), "", listOf(QuickPreset.defaultStep(Mode.COOL))).encoded()
                open = true
            }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Text(stringResource(R.string.quick_sequence_new))
            }
        } else BoxWithConstraints(Modifier.fillMaxWidth().testTag("remote-preset-rail")) {
            val slot = ((maxWidth - 16.dp) / 3).coerceIn(100.dp, 138.dp)
            val small = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 820
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                settings.customPresets.forEach { preset ->
                    val mode = preset.steps.firstOrNull()?.mode
                    val ink = tokens.modeTileInk(mode)
                    Column(Modifier.width(slot).heightIn(min = if (small) 58.dp else 67.dp)
                        .modeTileSurface(tokens, ink, false, RoundedCornerShape(16.dp))
                        .nocturneFocusRing(16.dp, inside = true).testTag("rail-preset-${preset.id}")
                        .clickable(role = Role.Button) { reviewId = preset.id; open = true }.padding(horizontal = 5.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(preset.name, style = MaterialTheme.typography.labelLarge, color = tokens.ink)
                        if (mode != null && preset.problem() == null) Text(
                            durationText(preset.steps.sumOf { it.minutes }) + " · " + quickStepName(mode),
                            style = MaterialTheme.typography.bodySmall, color = tokens.readableText(ink, tokens.surface))
                    }
                }
            }
        }
    }
    if (!open) return
    var confirmation by remember(settings.deviceId()) { mutableIntStateOf(0) }
    val onSaved: () -> Unit = { confirmation++ }
    val draft = initial
    if (draft != null) {
        val original = remember(draft) { decodeQuickPreset(draft) }
        val existing = rememberSaveable(draft) { settings.customPresets.any { it.id == original.id } }
        CustomPresetEditor(draft, existing, settings.fahrenheit, onSave = { preset ->
            model.saveWithReceipt(onSaved) { saved ->
                val list = if (existing) saved.customPresets.map { if (it == original) preset else it } else saved.customPresets + preset
                saved.copy(customPresets = list)
            }
            initial = null
        }, onDelete = {
            model.updateSettings { it.copy(customPresets = it.customPresets - original) }
            initial = null
        }, onClose = { initial = null })
        return
    }
    val captured = replacement
    if (captured != null) {
        // The review names the captured owner. A later programme must be reviewed separately.
        AlertDialog(onDismissRequest = { replacement = null }, title = { Text(stringResource(R.string.quick_sequence_replace, captured.preset.name)) },
            text = { Text(stringResource(R.string.quick_sequence_end_current, captured.ownerLabel)) },
            confirmButton = { NocturneTextButton({
                replacement = null; open = false
                model.runQuickPreset(captured, replace = true)
            }) { Text(stringResource(R.string.quick_sequence_replace_action)) } },
            dismissButton = { NocturneTextButton({ replacement = null }) { Text(stringResource(R.string.quick_sequence_keep)) } })
        return
    }
    ModalBottomSheet(onDismissRequest = { open = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val reviewed = reviewId
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(if (reviewed == null) R.string.quick_sequences else R.string.widget_review_title),
                    Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                ConfirmationMark(confirmation, "preset-saved", saved = true)
            }
            if (reviewed == null) {
                Text(stringResource(R.string.quick_sequence_mine), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                NocturneOutlinedButton({ initial = QuickPreset(UUID.randomUUID().toString(), "", listOf(QuickPreset.defaultStep(Mode.COOL))).encoded() }) {
                    Text(stringResource(R.string.quick_sequence_new))
                }
                if (settings.customPresets.isEmpty()) NocturneTextButton({
                    initial = QuickPreset(UUID.randomUUID().toString(), example,
                        listOf(Mode.TURBO, Mode.COOL).map(QuickPreset.Companion::defaultStep)).encoded()
                }) { Text(stringResource(R.string.quick_sequence_example)) }
            }
            val shownPresets = settings.customPresets.filter { reviewed == null || (it.id == reviewed && it.problem() == null) }
            if (reviewed != null && shownPresets.isEmpty()) Text(stringResource(R.string.widget_preset_unavailable))
            if (reviewed != null && shownPresets.isNotEmpty() && (seen?.extra == null || !canRequest)) {
                Text(stringResource(R.string.widget_preset_wait_for_report))
            }
            shownPresets.forEach { preset ->
                HorizontalDivider()
                Text(preset.name, style = MaterialTheme.typography.titleMedium)
                val steps = preset.steps.map { phase ->
                    val mode = quickStepName(if (phase.fanPercent == 0) Mode.WAIT else phase.mode)
                    "$mode ${durationText(phase.minutes)}"
                }
                Text(steps.joinToString(" → "), style = MaterialTheme.typography.bodyMedium)
                FlowActions {
                    NocturneTextButton({ initial = preset.encoded() }) { Text(stringResource(R.string.uat_quick_edit, preset.name)) }
                    NocturneOutlinedButton({
                        val start = model.graph.actions.captureQuickPreset(preset, seen)
                        if (start.request.deviceId == settings.deviceId()) {
                            if (start.requiresReview) replacement = start else {
                                open = false
                                model.runQuickPreset(start, replace = false)
                            }
                        }
                    }, enabled = canRequest && seen?.extra != null && preset.problem() == null) {
                        Text(stringResource(R.string.quick_sequence_run, preset.name))
                    }
                }
            }
            if (reviewed == null) {
                HorizontalDivider()
                val builtInGuard = NightGuard { what, temporary, resume, action ->
                    open = false
                    when {
                        resume -> guard.resume(what, action)
                        temporary != null -> guard.confirm(what, temporary, action)
                        else -> guard.confirm(what, action)
                    }
                }
                QuickPresets(model, builtInGuard, sending, onEdit = { editingDefaults = !editingDefaults },
                    onEditPreset = { editMode = it }, onEditBoost = { editBoost = true },
                    title = stringResource(R.string.quick_sequence_built_in))
                if (editingDefaults) CompositionLocalProvider(LocalSettingSaved provides onSaved) {
                    QuickDefaultsSection(model, settings)
                }
            }
            NocturneTextButton({ open = false }, Modifier.testTag("saved-presets-close")) { Text(stringResource(R.string.remote_close)) }
        }
    }
    CompositionLocalProvider(LocalSettingSaved provides onSaved) {
        editMode?.let { QuickPresetEditor(model, settings, QuickDefaults.resolve(settings, it)) { editMode = null } }
        if (editBoost) BoostEditor(model, settings) { editBoost = false }
    }

}

@Composable
internal fun RemoteProgrammeStatus(model: AppViewModel, settings: Settings, night: ActiveNight) {
    val state by model.nightStatus.collectAsStateWithLifecycle()
    val evidence = rememberTonightRunningEvidence(model, night, state, settings, model.now())
    val label = night.profile?.name ?: stringResource(R.string.tonights_night)
    RemoteCard(label) {
        val index = evidence.stepIndex
        val step = index?.let { evidence.confirmedPlan?.steps?.getOrNull(it) }
        if (step == null) Text(stringResource(R.string.quick_sequence_unknown)) else {
            Text(stringResource(R.string.quick_sequence_live_step, evidence.confirmedPlan!!.firstStageNumber + index,
                evidence.confirmedPlan.firstStageNumber + evidence.confirmedPlan.steps.lastIndex, quickStepName(step.step.mode)))
            val until = stringResource(R.string.quick_sequence_until, Format.clock(step.endsAt))
            Text(if (step.step.mode.usesFan) stringResource(R.string.quick_sequence_value, spokenPercent((step.step.fanStep + 1) * 5), until) else until)
        }
        if (!night.isQuickPreset) TemporaryChangeAction(model)
    }
}
