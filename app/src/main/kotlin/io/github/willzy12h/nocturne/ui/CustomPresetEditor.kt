package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.Phase
import io.github.willzy12h.nocturne.core.plan.QuickPreset
import io.github.willzy12h.nocturne.core.protocol.Limits
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.BackupCodec
import kotlin.math.roundToInt

internal fun QuickPreset.encoded(): String = BackupCodec.json.encodeToString(QuickPreset.serializer(), this)
internal fun decodeQuickPreset(value: String): QuickPreset = BackupCodec.json.decodeFromString(QuickPreset.serializer(), value)

@Composable
internal fun quickStepName(mode: Mode): String =
    if (mode == Mode.WAIT) stringResource(R.string.quick_sequence_fan_off) else modeName(mode)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CustomPresetEditor(initial: String, existing: Boolean, fahrenheit: Boolean,
    onSave: (QuickPreset) -> Unit, onDelete: () -> Unit, onClose: () -> Unit) {
    var encoded by rememberSaveable(initial) { mutableStateOf(initial) }
    val preset = remember(encoded) { decodeQuickPreset(encoded) }
    var selected by rememberSaveable(initial) { mutableIntStateOf(0) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    fun saveSteps(steps: List<Phase>) { encoded = preset.copy(steps = steps).encoded() }
    fun replace(index: Int, phase: Phase) { saveSteps(preset.steps.toMutableList().apply { set(index, phase) }) }
    fun move(index: Int, delta: Int) {
        saveSteps(preset.steps.toMutableList().apply { add(index + delta, removeAt(index)) })
        selected = index + delta
    }
    val error = preset.problem()
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(if (existing) R.string.quick_sequence_edit else R.string.quick_sequence_new),
                Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            OutlinedTextField(preset.name, { encoded = preset.copy(name = it.take(60)).encoded() },
                Modifier.fillMaxWidth().testTag("custom-preset-name"), singleLine = true,
                label = { Text(stringResource(R.string.quick_sequence_name)) }, colors = nocturneTextFieldColors())
            preset.steps.forEachIndexed { index, phase ->
                val title = quickStepName(if (phase.fanPercent == 0) Mode.WAIT else phase.mode)
                HorizontalDivider()
                NocturneTextButton({ selected = if (selected == index) -1 else index },
                    Modifier.fillMaxWidth().testTag("custom-preset-step-$index")) {
                    Text(stringResource(R.string.quick_sequence_step, index + 1, title, durationText(phase.minutes)))
                }
                if (selected == index) {
                    CustomStepFields(phase, fahrenheit) { replace(index, it) }
                    FlowActions {
                        if (index > 0) NocturneTextButton({ move(index, -1) }) { Text(stringResource(R.string.quick_sequence_up)) }
                        if (index < preset.steps.lastIndex) NocturneTextButton({ move(index, 1) }) { Text(stringResource(R.string.quick_sequence_down)) }
                        if (preset.steps.size > 1) NocturneTextButton({
                            saveSteps(preset.steps.toMutableList().apply { removeAt(index) })
                            selected = index.coerceAtMost(preset.steps.lastIndex - 1)
                        }) { Text(stringResource(R.string.quick_sequence_remove)) }
                    }
                }
            }
            NocturneOutlinedButton({
                saveSteps(preset.steps + QuickPreset.defaultStep(Mode.COOL))
                selected = preset.steps.size
            }, enabled = preset.steps.size < Limits.STEPS_PER_PROGRAM) { Text(stringResource(R.string.quick_sequence_add)) }
            Text(error ?: stringResource(R.string.quick_sequence_total, durationText(preset.steps.sumOf { it.minutes })))
            FlowActions {
                NocturneTextButton(onClose) { Text(stringResource(R.string.feature_cancel)) }
                Button({ onSave(preset.copy(name = preset.name.trim())) }, enabled = error == null) {
                    Text(stringResource(R.string.quick_sequence_save))
                }
            }
            if (existing) NocturneTextButton({ deleting = true }) { Text(stringResource(R.string.quick_sequence_delete)) }
        }
    }
    if (deleting) AlertDialog(onDismissRequest = { deleting = false },
        title = { Text(stringResource(R.string.quick_sequence_delete_title, preset.name)) },
        confirmButton = { NocturneTextButton(onDelete, Modifier.testTag("confirm-delete-custom-preset")) { Text(stringResource(R.string.quick_sequence_delete)) } },
        dismissButton = { NocturneTextButton({ deleting = false }) { Text(stringResource(R.string.feature_cancel)) } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlowActions(content: @Composable () -> Unit) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomStepFields(phase: Phase, fahrenheit: Boolean, onChange: (Phase) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val columns = (maxWidth.value / LocalDensity.current.fontScale / 96f).toInt().coerceIn(1, 3)
        val modes = listOf(Mode.TURBO, Mode.HEAT, Mode.EXTENDED_HEAT, Mode.COOL, Mode.DRY, Mode.WAIT)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            modes.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { mode ->
                        RemoteModeTile(mode, phase.mode == mode, true, fahrenheit, Modifier.weight(1f), editor = true) {
                            if (phase.mode != mode) onChange(phase.switchMode(mode))
                        }
                    }
                }
            }
        }
    }
    if (phase.mode.usesTemperature) {
        val low = (phase.mode.temperatureRange.first + 1) / 2
        val high = phase.mode.temperatureRange.last / 2
        val target = stringResource(R.string.quick_sequence_temp)
        Text(stringResource(R.string.quick_sequence_value, target, tempText(phase.temperature, fahrenheit)))
        NocturneSlider(phase.temperature / 2f, { onChange(phase.copy(temperature = it.roundToInt() * 2)) },
            modifier = Modifier.sliderSemantics(target, spokenTemp(phase.temperature, fahrenheit)).testTag("custom-preset-temp"),
            valueRange = low.toFloat()..high.toFloat(), steps = high - low - 1,
            colors = sliderColors(paletteTokens.stepColor(phase.mode, phase.temperature)))
        val fan = stringResource(R.string.quick_sequence_fan)
        Text(stringResource(R.string.quick_sequence_value, fan, spokenPercent(phase.fanPercent)))
        NocturneSlider(phase.fanPercent.toFloat(), { onChange(phase.copy(fanPercent = (it / 5).roundToInt() * 5)) },
            modifier = Modifier.sliderSemantics(fan, spokenPercent(phase.fanPercent)).testTag("custom-preset-fan"),
            valueRange = 0f..100f, steps = 19)
    }
    if (phase.mode != Mode.TURBO) OutlinedTextField(phase.minutes.takeIf { it > 0 }?.toString().orEmpty(),
        { if (it.all(Char::isDigit)) onChange(phase.copy(minutes = it.toIntOrNull() ?: 0)) },
        Modifier.fillMaxWidth().testTag("custom-preset-minutes"), singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), colors = nocturneTextFieldColors(),
        label = { Text(stringResource(R.string.quick_sequence_minutes)) })
}

private fun Phase.switchMode(next: Mode): Phase {
    val default = QuickPreset.defaultStep(next)
    if (next == Mode.TURBO) return default
    if (next == Mode.WAIT || mode == Mode.WAIT) return default.copy(minutes = minutes)
    val low = (next.temperatureRange.first + 1) / 2 * 2
    val high = next.temperatureRange.last / 2 * 2
    return default.copy(minutes = minutes, fanPercent = fanPercent, temperature = temperature.coerceIn(low, high))
}
