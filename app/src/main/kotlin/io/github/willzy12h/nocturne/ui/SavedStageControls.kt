package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.*
import io.github.willzy12h.nocturne.core.protocol.Mode
import java.time.Duration
import kotlin.math.roundToInt

/** Edits a source phase. A compiled step can be just one part of a ramp, split Turbo or trimmed Wake. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SavedStageControls(
    plan: Plan,
    profile: Profile,
    fahrenheit: Boolean,
    byDuration: Boolean,
    revision: Int,
    nap: NapPreset? = null,
    onSkip: ((Int, Boolean) -> Unit)? = null,
    onChange: (EditorPhaseSelection, Phase) -> Unit,
    onAdvanced: (EditorPhaseSelection) -> Unit,
    onAdd: (Block) -> Unit,
    onRemove: (EditorPhaseSelection) -> Unit,
) {
    val prefix = if (nap == null) "saved" else "nap"
    val phases = remember(profile, plan) { plan.steps.map { editorPhaseSelection(profile, plan, it.block, it.startsAt) } }
    // Never reuse a compiled ordinal for another phase after a list reorder or a changed trim.
    var selection by rememberSaveable(profile.id, nap?.useProfileOpening, revision) { mutableStateOf<String?>(null) }
    fun keyAt(i: Int): String? {
        val origin = phases.getOrNull(i) ?: return null
        return "${origin.block.name}:${origin.index}:" + phases.take(i).count { it == origin }
    }
    val index = selection?.let { selected -> phases.indices.firstOrNull { keyAt(it) == selected } }
    val tokens = paletteTokens
    val selected = index?.let { phases[it] }
    val open: (Int) -> Unit = { i -> selection = keyAt(i).takeUnless { it == selection } }
    val edit: (Int) -> Unit = { i ->
        if (nap?.useProfileOpening == true || nap != null && phases.getOrNull(i)?.block == Block.MIDDLE) open(i)
        else phases.getOrNull(i)?.let(onAdvanced)
    }
    if (byDuration) {
        // Keep the original proportional plot, including tap, long press and TalkBack actions.
        NightCurve(plan, phaseInteraction = true, stepped = true, byDuration = true,
            onEditPhase = { step -> edit(plan.steps.indexOf(step)) }, onSelectStep = open)
    }
    StageRibbon(plan, index, fahrenheit, prefix, byDuration, open, edit)
    if (index == null || selected == null) return
    val section = selected.block
    val pos = selected.index
    if (nap != null && section == Block.AFTER_WAKE) {
        val cool = plan.steps[index]
        StageFact(stringResource(R.string.motion_cool_for), stringResource(R.string.motion_nap_after,
            tempText(cool.step.temperature, fahrenheit), cool.fanPercent))
        return
    }
    val middle = section == Block.MIDDLE
    val phase = when (section) {
        Block.START -> profile.start.getOrNull(pos)
        Block.WAKE -> profile.wake.getOrNull(pos)
        Block.AFTER_WAKE -> profile.afterWake.getOrNull(pos)
        Block.MIDDLE -> nap?.untilWake ?: profile.middle.let { m ->
            Phase(m.mode, m.tempStart, m.fanStart, plan.steps.filter { it.block == section }.sumOf { it.minutes })
        }
        Block.TEMPORARY -> null
    } ?: return
    val entry = plan.steps[index]
    val original = entry.step
    val mode = phase.mode
    val curve = middle && nap == null && (profile.middle.quietFan != null ||
        profile.middle.fanStart != profile.middle.fanEnd || profile.middle.tempStart != profile.middle.tempEnd)
    val limits = profile.limits
    val next = plan.steps.getOrNull(index + 1)
    val inherited = nap?.useProfileOpening == true
    val canRemove = !inherited && when {
        nap == null -> !middle
        middle -> nap.opening.isNotEmpty()
        else -> nap.opening.size > 1 || nap.untilWake != null
    }
    val label = if (entry.skippedControls != null) stringResource(R.string.step_skipped) else modeName(original.mode)
    val description = if (original.mode.usesTemperature || original.mode == Mode.TURBO)
        stringResource(R.string.ux_curve_phase_target, label, Format.clock(entry.startsAt),
            Format.clock(entry.endsAt), tempText(original.temperature, fahrenheit))
    else stringResource(R.string.ux_curve_phase_without_target, label, Format.clock(entry.startsAt), Format.clock(entry.endsAt))
    val titleStyle = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
    val pad = PaddingValues(horizontal = 5.dp, vertical = 4.dp)
    val update = { updated: Phase -> onChange(selected, updated) }
    Column(Modifier.fillMaxWidth().testTag("$prefix-controls").clip(RoundedCornerShape(16.dp))
        .background(tokens.surface).padding(horizontal = 9.dp)) {
        Text(description,
            Modifier.fillMaxWidth().testTag("curve-phase-detail").heightIn(min = 30.dp).wrapContentHeight(),
            style = titleStyle, color = tokens.ink2)
        if (inherited) {
            Text(stringResource(R.string.nap_editor_opening_detail), style = titleStyle, color = tokens.ink2)
            return@Column
        }
        key(selected, index) {
            var chooseMode by remember { mutableStateOf(false) }
            var time by rememberSaveable { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    NocturneOutlinedButton({ chooseMode = true }, Modifier.fillMaxWidth().testTag("$prefix-mode"),
                        contentPadding = pad) {
                        Text(modeName(mode), textAlign = TextAlign.Center)
                        androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_nc_chevron_down),
                            contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    DropdownMenu(expanded = chooseMode, onDismissRequest = { chooseMode = false },
                        containerColor = tokens.menu) {
                        ADD_STEP_CHOICES.filter { item ->
                            nap == null || !middle || item.mode !in setOf(Mode.WAIT, Mode.TURBO)
                        }.forEach { choice ->
                            val option = choice.mode
                            DropdownMenuItem(text = { Text(modeName(option), color = tokens.ink) },
                                modifier = Modifier.testTag("$prefix-mode-${option.name}").semantics { this.selected = option == mode },
                                onClick = {
                                    chooseMode = false
                                    if (option != mode) update(phase.withEditorMode(option))
                                })
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
                if (!middle && mode != Mode.TURBO) {
                    NocturneOutlinedButton({ time = true }, Modifier.weight(1f).testTag("$prefix-duration"),
                        contentPadding = pad) { Text(compactDuration(phase.minutes)) }
                } else Text(compactDuration(if (middle) plan.steps.filter { it.block == section }.sumOf { it.minutes } else phase.minutes), Modifier.weight(1f), style = titleStyle,
                    color = tokens.ink2, textAlign = TextAlign.Center)
            }
            if (time) TypeTimeDialog(phase.minutes, { time = false }) { length ->
                time = false
                update(phase.copy(minutes = length))
            }
            val temp = stringResource(R.string.parity_temperature)
            val fan = stringResource(R.string.quick_sequence_fan)
            val skippable = nap != null && section == Block.START && onSkip != null && !inherited
            val skipped = skippable && pos in nap!!.skippedOpenings
            val fanValue = if (skipped) 0 else phase.fanPercent
            val fanText = stringResource(R.string.midnight_fan_percent, fanValue)
            val low = maxOf(mode.temperatureRange.first, limits.minTemp)
            val high = minOf(mode.temperatureRange.last, limits.maxTemp)
            val minFan = ((limits.minFan + 4) / 5 * 5).coerceIn(5, 100)
            val maxFan = (limits.maxFan / 5 * 5).coerceIn(5, 100)
            if (!mode.usesFan) {
                PauseReadout(next?.step?.mode, Format.clock(entry.endsAt), prefix)
            } else if (curve) {
                val ramp = profile.middle
                val range = if (mode.usesTemperature) listOf(tempText(ramp.tempStart, fahrenheit),
                    tempText(ramp.tempEnd, fahrenheit)).distinct().joinToString(" → ") else modeName(mode)
                StageFact(temp, range)
                StageFact(fan, if (ramp.quietFan != null) stringResource(R.string.fan_shape_quiet)
                    else "${ramp.fanStart}% → ${ramp.fanEnd}%")
            } else {
                // Restore occupies the temperature track. Keep the fan and the actions
                // below it in place when crossing zero, including with enlarged text.
                if (skipped) StageControl(temp, stringResource(R.string.stage_off)) {
                    NocturneTextButton({ onSkip?.invoke(pos, false) },
                        modifier = Modifier.fillMaxWidth().testTag("nap-restore"),
                        contentPadding = PaddingValues(horizontal = 2.dp)) {
                        Text(stringResource(R.string.motion_nap_reset, phase.fanPercent),
                            style = MaterialTheme.typography.labelMedium)
                    }
                } else if (mode.usesTemperature && high > low) {
                    StageControl(temp, tempText(phase.temperature, fahrenheit)) {
                        NocturneSlider(phase.temperature.coerceIn(low, high).toFloat(), {
                            update(phase.copy(temperature = it.roundToInt().coerceIn(low, high)))
                        }, valueRange = low.toFloat()..high.toFloat(), steps = high - low - 1,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("$prefix-temp")
                                .sliderSemantics(temp, spokenTemp(phase.temperature, fahrenheit)),
                            colors = sliderColors(tokens.stepColor(mode, phase.temperature)))
                    }
                } else StageFact(temp, stageTarget(mode, original.temperature, fahrenheit))
                val min = if (skippable) 0 else minFan
                val fixed = mode == Mode.TURBO
                if ((fixed && !skippable) || min >= maxFan) StageFact(fan, fanText)
                else StageControl(fan, fanText) {
                    NocturneSlider(fanValue.coerceIn(min, maxFan).toFloat(), {
                        val speed = if (fixed) (if (it < 50f) 0 else 100) else ((it / 5).roundToInt() * 5).coerceIn(min, maxFan)
                        if (skippable && (speed == 0) != skipped) onSkip?.invoke(pos, speed == 0)
                        if (speed != 0 && speed != phase.fanPercent) update(phase.copy(fanPercent = speed))
                    }, valueRange = min.toFloat()..maxFan.toFloat(), steps = if (fixed) 0 else (maxFan - min) / 5 - 1,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("$prefix-fan")
                            .sliderSemantics(fan, spokenPercent(fanValue)),
                        colors = sliderColors(if (skipped) tokens.ink2 else tokens.stepColor(mode, phase.temperature)),
                        limitFeedback = skippable)
                }
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            NocturneTextButton({ onAdd(if (middle) Block.START else section) },
                Modifier.testTag("$prefix-add"), contentPadding = pad) { Text(stringResource(R.string.parity_add_step)) }
            if (!middle || nap == null) NocturneTextButton({ onAdvanced(selected) },
                Modifier.testTag("$prefix-advanced"), contentPadding = pad) { Text(stringResource(R.string.lake_advanced)) }
            NocturneTextButton({
                selection = null
                onRemove(selected)
            }, Modifier.testTag("$prefix-remove"), enabled = canRemove, contentPadding = pad) {
                Text(stringResource(R.string.lake_remove))
            }
        }
    }
}

/** One touch and accessibility target per step. A proportional chart keeps its original legend.
 * When all columns do not fit, scroll this row rather than shrinking touch bounds or role labels.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun StageRibbon(plan: Plan, selected: Int?, fahrenheit: Boolean, prefix: String, proportional: Boolean,
    onSelect: (Int) -> Unit, onEdit: (Int) -> Unit) {
    val tokens = paletteTokens
    val bars = remember(plan, tokens) { tonightBarSegments(plan, tokens) }
    val textStyle = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum", fontSize = 12.sp,
        lineHeight = 16.sp)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val labels = bars.map { bar ->
        if (prefix == "nap") stringResource(R.string.lake_elapsed,
            Duration.between(plan.start, bar.planned.startsAt).toMinutes())
        else Format.clock(bar.planned.startsAt)
    }
    val skip = stringResource(R.string.step_skipped)
    val modes = bars.map { if (it.planned.skippedControls != null) skip else modeName(it.planned.step.mode) }
    val originals = bars.map { modeName((it.planned.skippedControls ?: it.planned.step).mode) }
    val density = LocalDensity.current
    val longest = (modes + labels + originals).maxOfOrNull { measurer.measure(it, textStyle, maxLines = 1).size.width } ?: 0
    val minPixels = with(density) { maxOf(48.dp.roundToPx(), longest + 10.dp.roundToPx()) }
    val open = stringResource(R.string.lake_advanced)
    val scroll = rememberScrollState()
    val style = RoundedCornerShape(12.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Use adjacent, disjoint touch slots. Trim the ink inside each cell so the vertical
        // centre of an even-sized chart is still reachable by a long press.
        // Share whole pixels so the last slot is never clipped by accumulated rounding.
        val count = bars.size.coerceAtLeast(1)
        val base = constraints.maxWidth / count
        val remainder = constraints.maxWidth % count
        Row(Modifier.fillMaxWidth().horizontalScroll(scroll).selectableGroup()
            .testTag(if (proportional || prefix == "nap") "$prefix-ribbon" else "night-curve"),
            horizontalArrangement = Arrangement.Start) {
            bars.forEachIndexed { i, bar ->
                val cell = with(density) { maxOf(minPixels, base + if (i < remainder) 1 else 0).toDp() }
                val isSelected = selected == bar.index
                val phase = bar.planned
                val tone = tokens.readableText(if (tokens.dark) tokens.modeTileInk(phase.step.mode) else bar.colour, tokens.surface)
                val description = stringResource(R.string.lake_stage_read, plan.firstStageNumber + bar.index, labels[i],
                    if (phase.step.mode.usesFan) stepText(phase.step, fahrenheit)
                    else if (phase.skippedControls != null) skip else stringResource(R.string.quiet_waiting), bar.fanPercent)
                Column(Modifier.width(cell).heightIn(min = 48.dp).testTag("$prefix-select-${plan.firstStageNumber + bar.index}")
                    .nocturneFocusRing(12.dp, inside = true)
                    .combinedClickable(onClick = { onSelect(bar.index) }, role = Role.Button,
                        onLongClickLabel = open, onLongClick = { onEdit(bar.index) })
                    .clearAndSetSemantics { this.selected = isSelected; contentDescription = description }
                    .padding(horizontal = 1.5.dp)
                    .clip(style).background(if (isSelected) tokens.accent.copy(alpha = .10f) else tokens.surface)
                    .border(if (isSelected) 2.dp else 1.dp, if (isSelected) tokens.accent else tokens.hairline, style)
                    .padding(vertical = 5.dp, horizontal = 2.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(labels[i], color = tokens.ink2, style = textStyle)
                    if (!proportional) Box(Modifier.fillMaxWidth().height(41.dp).padding(horizontal = 3.dp, vertical = 3.dp),
                        contentAlignment = Alignment.BottomCenter) {
                        if (bar.fanPercent > 0) Box(Modifier.fillMaxWidth().fillMaxHeight(bar.heightFraction)
                            .background(Brush.verticalGradient(listOf(tone, bar.colour)), RoundedCornerShape(4.dp)))
                        else Box(Modifier.fillMaxWidth().height(1.dp).background(tokens.ink2))
                    }
                    Text(modes[i], color = tone, style = textStyle)
                }
            }
        }
    }
}

/** The compact and advanced editors use exactly the same mode normalisation. */
internal fun Phase.withEditorMode(newMode: Mode): Phase = when {
    newMode == mode -> this
    newMode == Mode.TURBO -> copy(mode = newMode, temperature = 86, fanPercent = 100, minutes = 10)
    mode == Mode.TURBO -> ADD_STEP_CHOICES.first { it.mode == newMode }
    else -> copy(mode = newMode, temperature = temperature.coerceIn(newMode.temperatureRange))
}
