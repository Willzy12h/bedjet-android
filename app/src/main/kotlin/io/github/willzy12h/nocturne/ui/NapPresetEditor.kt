package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.core.plan.NapPreset
import io.github.willzy12h.nocturne.core.plan.NapProgramme
import io.github.willzy12h.nocturne.core.plan.Phase
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.core.plan.ProfileLimits
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.night.planMessage
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val napDraftSaver = Saver<NapPreset, String>(
    save = { Json.encodeToString(it) },
    restore = { runCatching { Json.decodeFromString<NapPreset>(it) }.getOrNull() },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NapPresetEditor(preset: NapPreset, selectedProfile: Profile?, fahrenheit: Boolean, now: ZonedDateTime,
    onSave: (NapPreset) -> Unit, onDismiss: () -> Unit, oneOff: Boolean = false) {
    var draft by rememberSaveable(preset, stateSaver = napDraftSaver) { mutableStateOf(preset) }
    var hours by rememberSaveable(preset) { mutableStateOf((preset.durationMinutes / 60).toString()) }
    var minutes by rememberSaveable(preset) { mutableStateOf((preset.durationMinutes % 60).toString()) }
    var revision by rememberSaveable(preset) { mutableIntStateOf(0) }
    var adding by rememberSaveable(preset) { mutableStateOf<Block?>(null) }
    var focused by remember { mutableStateOf<EditorPhaseSelection?>(null) }
    var focusRequest by remember { mutableIntStateOf(0) }
    val h = hours.toIntOrNull() ?: 0
    val m = minutes.toIntOrNull() ?: 0
    val duration = (h * 60 + m).takeIf { m < 60 && it in 1..NapProgramme.MAX_MINUTES }
    val candidate = remember(draft, duration) { duration?.let {
        val entered = draft.copy(durationMinutes = it)
        if (NapProgramme.needsReview(entered)) entered.copy(afterWake = emptyList()) else entered
    } }
    val preview = remember(candidate, now.toEpochSecond() / 60, selectedProfile) {
        candidate?.let { runCatching { NapProgramme.plan(it.copy(afterWake = emptyList()), now, selectedProfile = selectedProfile) } }
    }
    val context = LocalContext.current
    val plan = preview?.getOrNull()
    val problem = when {
        duration == null -> stringResource(R.string.nap_editor_duration_invalid)
        plan == null -> preview?.exceptionOrNull()?.planMessage(context) ?: stringResource(R.string.nap_editor_invalid)
        else -> null
    }
    var discarding by rememberSaveable { mutableStateOf(false) }
    val dismiss: () -> Unit = {
        if (candidate != preset) discarding = true else onDismiss()
    }
    if (discarding) AlertDialog(onDismissRequest = { discarding = false },
        title = { Text(stringResource(R.string.lake_discard_nap)) },
        confirmButton = { NocturneTextButton(onClick = { discarding = false; onDismiss() }) {
            Text(stringResource(R.string.editor_discard))
        } },
        dismissButton = { NocturneTextButton(onClick = { discarding = false }) {
            Text(stringResource(R.string.editor_keep_editing))
        } })
    val heading = stringResource(if (oneOff) R.string.motion_nap_edit_steps else R.string.nap_editor_title)
    AlertDialog(onDismissRequest = dismiss, title = { Text(heading) },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 12.dp).widthIn(max = 520.dp).fillMaxWidth(),
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (NapProgramme.needsReview(preset)) Note(stringResource(R.string.motion_nap_repair))
                else if (!oneOff) Text(stringResource(R.string.lake_saved_nap), style = MaterialTheme.typography.bodySmall)
                EditorGroupHeader(stringResource(R.string.nap_editor_duration), null)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(hours, { hours = it.filter(Char::isDigit).take(3) },
                        Modifier.weight(1f).testTag("nap-hours"), label = { Text(stringResource(R.string.parity_hours)) },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(2) },
                        Modifier.weight(1f).testTag("nap-minutes"), label = { Text(stringResource(R.string.parity_minutes)) },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                if (plan != null) {
                    Column(Modifier.fillMaxWidth().testTag("nap-preview")) {
                        val snapshot = NapProgramme.snapshot(heading, draft, selectedProfile)
                        SavedStageControls(plan, snapshot, fahrenheit, byDuration = false, revision = revision, nap = draft,
                            onSkip = { index, skip ->
                                draft = draft.copy(skippedOpenings = if (skip) draft.skippedOpenings + index else draft.skippedOpenings - index)
                            },
                            onChange = { source, phase ->
                                if (!draft.useProfileOpening) {
                                    draft = when (source.block) {
                                        Block.MIDDLE -> draft.copy(untilWake = phase.copy(minutes = 1))
                                        Block.START -> draft.withOpening(draft.opening.mapIndexed { i, old ->
                                            if (i == source.index) phase else old })
                                        else -> draft
                                    }
                                }
                            }, onAdvanced = { source ->
                                if (source.block == Block.START && !draft.useProfileOpening) {
                                    focused = source
                                    focusRequest++
                                }
                            }, onAdd = { adding = Block.START }, onRemove = { source ->
                                if (!draft.useProfileOpening) {
                                    draft = when (source.block) {
                                        Block.MIDDLE -> draft.copy(untilWake = null)
                                        Block.START -> draft.withOpening(draft.opening.filterIndexed { i, _ -> i != source.index })
                                        else -> draft
                                    }
                                    focused = null
                                    revision++
                                }
                            })
                    }
                    fun time(at: ZonedDateTime) = if (at.toLocalDate() == now.toLocalDate()) Format.clock(at)
                        else at.format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT))
                    Text(if (plan.end == plan.wake) stringResource(R.string.nap_editor_finishes, time(plan.end))
                        else stringResource(R.string.nap_editor_clock_preview, time(plan.wake), time(plan.end)))
                    val opening = if (draft.useProfileOpening) selectedProfile?.start.orEmpty() else draft.opening
                    if (duration != null && opening.sumOf { it.minutes } > duration)
                        Text(stringResource(R.string.nap_editor_duration_clipped))
                } else if (problem != null) Text(problem, color = paletteTokens.readableText(paletteTokens.bad))
                SwitchRow(stringResource(R.string.nap_editor_opening_only), stringResource(R.string.nap_editor_opening_detail),
                    draft.useProfileOpening, enabled = selectedProfile != null || draft.useProfileOpening) {
                    draft = draft.copy(useProfileOpening = it)
                }
                if (!draft.useProfileOpening) {
                    PhaseList(Block.START, stringResource(R.string.parity_group_start), draft.opening, fahrenheit, plan,
                        focused, focusRequest, ProfileLimits(), onAdd = { adding = Block.START }) {
                        revision++
                        draft = draft.withOpening(it)
                    }
                    NapUntilWake(draft.untilWake, fahrenheit) { draft = draft.copy(untilWake = it) }
                    if (!oneOff) NapCooling(draft.cooling, fahrenheit) { draft = draft.copy(cooling = it) }

                }
            }
        },
        confirmButton = {
            NocturneTextButton(onClick = { candidate?.let(onSave) }, enabled = plan != null,
                modifier = Modifier.testTag("save-nap-preset")) { Text(stringResource(if (oneOff) R.string.motion_nap_template else R.string.editor_save)) }
        },
        dismissButton = { NocturneTextButton(onClick = dismiss) { Text(stringResource(R.string.feature_cancel)) } })
    adding?.let { block ->
        ModalBottomSheet(onDismissRequest = { adding = null }, containerColor = paletteTokens.sheet,
            scrimColor = MaterialTheme.colorScheme.scrim.copy(alpha = .48f),
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            AddStepContent(block, fahrenheit, onCancel = { adding = null }, groups = listOf(Block.START)) { group, phase ->
                val phases = draft.opening
                revision++
                draft = draft.copy(opening = phases + phase)
                focused = EditorPhaseSelection(group, phases.size)
                focusRequest++
                adding = null
            }
        }
    }
}

@Composable
private fun NapUntilWake(phase: Phase?, fahrenheit: Boolean, onChange: (Phase?) -> Unit) {
    SwitchRow(stringResource(R.string.nap_editor_fill), stringResource(R.string.nap_editor_fill_help), phase != null) { enabled ->
        onChange(if (enabled) Phase(Mode.COOL, 44, 40, 1) else null)
    }
    if (phase == null) return
    val modes = listOf(Mode.HEAT, Mode.EXTENDED_HEAT, Mode.COOL, Mode.DRY)
    Segmented(modes.map { it to modeName(it) }, phase.mode, tag = "nap-fill-mode") { mode ->
        onChange(phase.copy(mode = mode, temperature = phase.temperature.coerceIn(mode.temperatureRange)))
    }
    val temperature = stringResource(R.string.parity_temperature)
    TemperatureSlider(phase.mode, phase.temperature, temperature, temperature, fahrenheit, "nap-fill-temperature",
        Modifier.fillMaxWidth()) { onChange(phase.copy(temperature = it)) }
    EditorGroupHeader(stringResource(R.string.parity_fan), spokenPercent(phase.fanPercent))
    FanSlider(phase.fanPercent, stringResource(R.string.slider_fan), mode = phase.mode) { onChange(phase.copy(fanPercent = it)) }
}
