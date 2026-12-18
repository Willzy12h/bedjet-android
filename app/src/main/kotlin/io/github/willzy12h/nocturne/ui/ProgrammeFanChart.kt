package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.plan.PlannedStep

internal data class BarSegment(val index: Int, val planned: PlannedStep, val colour: Color) {
    val minutes get() = planned.minutes.toLong()
    val fanPercent get() = if (planned.step.mode.usesFan) (planned.step.fanStep + 1) * 5 else 0
    val heightFraction get() = fanPercent / 100f
}

internal fun tonightBarSegments(plan: Plan, tokens: PaletteTokens): List<BarSegment> =
    plan.steps.mapIndexedNotNull { index, step ->
        if (step.minutes <= 0) null else BarSegment(index, step, tokens.stepColor(step.step.mode, step.step.temperature))
    }

internal data class FanStage(val block: Block, val segments: List<BarSegment>) {
    val minutes = segments.sumOf { it.minutes }
    fun contains(stepIndex: Int?) = segments.any { it.index == stepIndex }
}

/** A temporary step can split a phase, so group consecutive steps only. */
internal fun fanStages(segments: List<BarSegment>): List<FanStage> {
    val groups = mutableListOf<MutableList<BarSegment>>()
    for (segment in segments) {
        if (groups.lastOrNull()?.last()?.planned?.block != segment.planned.block) groups.add(mutableListOf())
        groups.last().add(segment)
    }
    return groups.map { FanStage(it.first().planned.block, it) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NightBar(plan: Plan, activeStep: Int?, modifier: Modifier = Modifier, height: Dp = 52.dp,
    fahrenheit: Boolean = LocalTemperatureFahrenheit.current, plotModifier: Modifier = Modifier,
    byDuration: Boolean = false, mini: Boolean = false) {
    val tokens = paletteTokens
    val bars = remember(plan, tokens) { tonightBarSegments(plan, tokens) }
    if (bars.isEmpty()) return
    val weights = bars.map { if (byDuration) it.minutes.toFloat() else 1f }
    val total = weights.sum()
    val caption = androidx.compose.ui.res.pluralStringResource(R.plurals.stage_chart_caption, bars.size, bars.size)
    val labels = spokenStages(plan, bars, activeStep, fahrenheit)
    val description = labels.joinToString(". ")
    Column(modifier.fillMaxWidth().testTag("night-bar"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (!mini) Text(caption, color = tokens.ink2, style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val density = LocalDensity.current
            val axisLabelHeight = with(density) { 14.sp.toDp() }
            val plotHeight = maxOf(if (mini) 38.dp else height, axisLabelHeight * 2 + 8.dp)
            Column(Modifier.height(plotHeight), verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End) {
                for (percent in listOf(100, 0)) Text(stringResource(R.string.midnight_fan_percent, percent),
                    color = tokens.ink2, fontSize = 10.sp, lineHeight = 11.sp)
            }
            Column(Modifier.weight(1f)) {
                Canvas(Modifier.fillMaxWidth().height(plotHeight).then(plotModifier).semantics { contentDescription = description }) {
                    val line = 1.dp.toPx()
                    drawLine(tokens.outline, Offset(0f, size.height - line / 2), Offset(size.width, size.height - line / 2), line)
                    var left = 0f
                    bars.forEachIndexed { index, bar ->
                        val slot = size.width * weights[index] / total
                        val gap = minOf(1.5.dp.toPx(), slot * .12f)
                        val w = slot - gap
                        val h = maxOf(line, size.height * bar.heightFraction)
                        val radius = minOf(5.dp.toPx(), w / 2, h / 2)
                        val alpha = when { bar.index == activeStep -> 1f; activeStep != null -> .64f; else -> .83f }
                        drawRoundRect(bar.colour.copy(alpha = alpha), Offset(left + gap / 2, size.height - h),
                            Size(w, h), CornerRadius(radius))
                        left += slot
                    }
                }
                val marker = bars.indexOfFirst { it.index == activeStep }
                if (marker >= 0) BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val centre = (weights.take(marker).sum() + weights[marker] / 2) / total
                    val diameter = maxOf(22.dp, with(density) { 18.sp.toDp() })
                    Box(Modifier.offset(x = (maxWidth * centre - diameter / 2).coerceIn(0.dp, (maxWidth - diameter).coerceAtLeast(0.dp)))
                        .size(diameter).background(tokens.ink, CircleShape), contentAlignment = Alignment.Center) {
                        Text((plan.firstStageNumber + bars[marker].index).toString(), color = tokens.surface,
                            fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        if (!mini) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // The legend keys each colour to at most three adjacent step numbers.
            val groups = mutableListOf<MutableList<BarSegment>>()
            for (bar in bars) {
                val group = groups.lastOrNull()
                if (group == null || group.size == 3 || group.last().colour != bar.colour ||
                    group.last().planned.step.mode != bar.planned.step.mode) groups.add(mutableListOf(bar))
                else group.add(bar)
            }
            groups.forEach { group ->
                val numbers = group.joinToString("·") { (plan.firstStageNumber + it.index).toString() }
                val step = group.first().planned.step
                val name = if (step.mode.usesFan) modeName(step.mode) else stringResource(R.string.stage_off)
                val label = "$numbers $name"
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Dot(group.first().colour, sizeDp = 6)
                    Text(if (group.any { it.index == activeStep }) stringResource(R.string.midnight_active_phase, label) else label,
                        color = tokens.ink2, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun spokenStages(plan: Plan, bars: List<BarSegment>, activeStep: Int?, fahrenheit: Boolean) =
    bars.map { bar ->
        val step = bar.planned
        val number = plan.firstStageNumber + bar.index
        val label = stringResource(R.string.stage_chart_number, number, blockName(step.block))
        stringResource(R.string.midnight_chart_step,
            if (bar.index == activeStep) stringResource(R.string.midnight_active_phase, label) else label,
            if (step.step.mode.usesFan) stepText(step.step, fahrenheit) else stringResource(R.string.stage_off),
            bar.fanPercent, Format.clock(step.startsAt), Format.clock(step.endsAt))
    }

/** Keep one column per step when it fits. The plot and selector stack at higher densities. */
@Composable
internal fun TonightProgrammeBar(plan: Plan, activeStep: Int?, fahrenheit: Boolean, byDuration: Boolean,
    profileCard: Boolean = false, selected: Int? = null, prefix: String = "stage",
    insetLayout: Boolean = false, captionBelow: Boolean = false, onChoose: ((Int) -> Unit)? = null) {
    val tokens = paletteTokens
    val bars = remember(plan, tokens) { tonightBarSegments(plan, tokens) }
    if (bars.isEmpty()) return
    val separateTargets = byDuration || bars.size > 7 || LocalDensity.current.fontScale > 1.2f
    val labels = spokenStages(plan, bars, activeStep, fahrenheit)
    val style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, lineHeight = if (insetLayout) 15.sp else 16.sp,
        fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold)
    val values = bars.map { bar ->
        val step = bar.planned.step
        listOf(Format.clock(bar.planned.startsAt), modeName(step.mode),
            when {
                step.mode.usesTemperature -> tempText(step.temperature, fahrenheit)
                !step.mode.usesFan -> stringResource(R.string.stage_off)
                else -> durationText(bar.planned.minutes)
            },
            if (step.mode.usesFan) stringResource(R.string.midnight_fan_percent, bar.fanPercent)
            else durationText(bar.planned.minutes))
    }
    if (onChoose != null && prefix == "stage" && !profileCard) {
        ProgrammeStrip(plan, bars, labels, values, activeStep, selected, byDuration, captionBelow, onChoose)
        return
    }
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val targetStyle = style.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val room = constraints.maxWidth / bars.size - with(LocalDensity.current) { 4.dp.roundToPx() }
        fun fits(text: String, target: Boolean = false) =
            measurer.measure(text, if (target) targetStyle else style, maxLines = 1).size.width <= room
        val wrapModes = values.any { !fits(it[1]) }
        if (separateTargets || (onChoose != null && maxWidth < 48.dp * bars.size) || values.any { (start, mode, target, fan) ->
                !fits(start) || !fits(target, true) || !fits(fan) || mode.split(' ').any { !fits(it) }
            }) {
            // Siblings of BoxWithConstraints share the same origin. Stack both pieces explicitly
            // and let the interactive, numbered stage labels serve as the only legend.
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                if (!captionBelow && !profileCard && onChoose != null)
                    Text(androidx.compose.ui.res.pluralStringResource(R.plurals.stage_chart_caption, bars.size, bars.size),
                        color = tokens.ink2, style = MaterialTheme.typography.labelMedium)
                NightBar(plan, activeStep, fahrenheit = fahrenheit, byDuration = byDuration,
                    mini = profileCard || onChoose != null)
                if (onChoose != null) StageIndex(plan, bars, activeStep, selected, prefix, labels, values, onChoose)
            }
            return@BoxWithConstraints
        }
        Column(Modifier.fillMaxWidth().testTag("night-bar"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth().testTag("tonight-stage-values")
                .then(if (onChoose == null) Modifier else Modifier.selectableGroup())) {
                bars.forEachIndexed { i, bar ->
                    val active = bar.index == activeStep
                    val tone = if (tokens.dark && bar.planned.step.mode.usesFan)
                        tokens.modeTileInk(bar.planned.step.mode) else bar.colour
                    val (start, mode, target, fan) = values[i]
                    val cell = if (onChoose == null) Modifier.clearAndSetSemantics { contentDescription = labels[i] }
                        else Modifier.stageButton(prefix, plan.firstStageNumber + bar.index, labels[i], selected == bar.index,
                            tokens.accent) { onChoose(bar.index) }
                    Column(Modifier.weight(1f).then(cell)
                        .then(if (active) Modifier.border(1.dp, tokens.ink, RoundedCornerShape(8.dp)) else Modifier)
                        .padding(vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(start, style = style, color = tokens.ink2)
                        Canvas(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = if (insetLayout) 2.dp else 3.dp)
                            .height(when { profileCard -> 76.dp; insetLayout -> 34.dp; onChoose != null -> 42.dp; else -> 54.dp })) {
                            val line = 1.dp.toPx()
                            for (level in 0..4) {
                                val y = (size.height - line) * level / 4 + line / 2
                                drawLine(tokens.outline.copy(alpha = .45f), Offset(0f, y), Offset(size.width, y), line)
                            }
                            if (bar.fanPercent > 0) {
                                val h = size.height * bar.heightFraction
                                val r = minOf(5.dp.toPx(), h / 2)
                                drawRoundRect(Brush.verticalGradient(listOf(tone, bar.colour.copy(alpha = .76f)),
                                    startY = size.height - h), Offset(0f, size.height - h), Size(size.width, h), CornerRadius(r))
                            }
                        }
                        Text(mode, style = style, color = tokens.readableText(tone, tokens.surface),
                            minLines = if (wrapModes) 2 else 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Text(target, style = targetStyle, color = tokens.ink)
                        Text(fan, style = style, color = tokens.ink2)
                    }
                }
            }
            if (!profileCard && onChoose == null) Text(androidx.compose.ui.res.pluralStringResource(R.plurals.stage_chart_caption, bars.size, bars.size),
                style = MaterialTheme.typography.labelMedium, color = tokens.ink2)
        }
    }
}

/** A single row keeps the chart anchored as its editor opens. Duration weighting shares
 * remaining space only after each stage has a complete touch target. */
@Composable
private fun ProgrammeStrip(plan: Plan, bars: List<BarSegment>, labels: List<String>, values: List<List<String>>,
    active: Int?, selected: Int?, byDuration: Boolean, captionBelow: Boolean, choose: (Int) -> Unit) {
    val tokens = paletteTokens
    val motion = rememberMotionAllowed()
    val font = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold)
    val measure = rememberTextMeasurer(cacheSize = 32)
    val fixed = listOf("100%", stringResource(R.string.step_skipped))
    // A skip keeps the original width. A mode absent from this night need not widen all the bars.
    val modeLabels = bars.mapNotNull { bar ->
        val entry = bar.planned
        val mode = (entry.skippedControls ?: entry.fanSource ?: entry.step).mode
        if (mode.usesFan) modeName(mode) else null
    }
    val longest = (values.map { it[0] } + fixed + modeLabels)
        .maxOf { measure.measure(it, font, maxLines = 1).size.width }
    val minCell = with(LocalDensity.current) { maxOf(48.dp, longest.toDp() + 4.dp) }
    val total = bars.sumOf { it.minutes }.coerceAtLeast(1L)
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxWidth().testTag("night-bar")) {
        if (!captionBelow) Text(androidx.compose.ui.res.pluralStringResource(R.plurals.stage_chart_caption, bars.size, bars.size),
            color = tokens.ink2, style = MaterialTheme.typography.labelMedium)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val available = (maxWidth - minCell * bars.size).coerceAtLeast(0.dp)
            Row(Modifier.fillMaxWidth().horizontalScroll(scroll).selectableGroup().testTag("tonight-stage-values")) {
                bars.forEachIndexed { i, bar ->
                    val tone = if (bar.planned.step.mode.usesFan) tokens.modeTileInk(bar.planned.step.mode) else tokens.ink2
                    val fraction = if (byDuration) bar.minutes.toFloat() / total else 1f / bars.size
                    val h = animateFloatAsState(bar.heightFraction, if (motion) tween(105) else snap(), label = "step-airflow")
                    val chosen = selected == bar.index
                    val live = bar.index == active
                    Column(Modifier.width(minCell + available * fraction)
                        .stageButton("stage", plan.firstStageNumber + bar.index, labels[i], chosen, tokens.accent) { choose(bar.index) }
                        .padding(vertical = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(values[i][0], style = font, color = if (live) tokens.ink else tokens.ink2)
                        Box(Modifier.height(10.dp), contentAlignment = Alignment.Center) {
                            if (live) Box(Modifier.size(7.dp).background(tokens.connected, CircleShape))
                        }
                        Canvas(Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 5.dp)) {
                            for (level in 0..3) {
                                val y = (size.height - 1.dp.toPx()) * level / 3 + .5.dp.toPx()
                                drawLine(tokens.outline.copy(alpha = .42f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                            }
                            val height = (size.height * h.value).coerceAtLeast(2.dp.toPx())
                            drawRoundRect(Brush.verticalGradient(listOf(tone, bar.colour.copy(alpha = .8f)),
                                startY = size.height - height), Offset(0f, size.height - height), Size(size.width, height),
                                CornerRadius(minOf(4.dp.toPx(), height / 2)))
                        }
                        Text(stringResource(R.string.midnight_fan_percent, bar.fanPercent),
                            color = tokens.readableText(tone, tokens.surface), style = font.copy(fontWeight = FontWeight.Bold))
                        Text(if (bar.planned.step.mode.usesFan) values[i][1] else stringResource(R.string.step_skipped),
                            style = font, color = tokens.ink2)
                    }
                }
            }
        }
    }
}

/** Selected means open for editing. Only a fresh device report earns the outline on the active column. */
@Composable
private fun Modifier.stageButton(prefix: String, number: Int, label: String, isOpen: Boolean, tone: Color,
    onSelect: () -> Unit): Modifier {
    val shape = RoundedCornerShape(8.dp)
    return testTag("$prefix-select-$number").nocturneFocusRing(8.dp, inside = true).clip(shape)
        .then(if (isOpen) Modifier.background(tone.copy(alpha = .15f), shape)
            .border(2.dp, tone, shape) else Modifier)
        .selectable(isOpen, role = Role.Button, onClick = onSelect)
        .clearAndSetSemantics { contentDescription = label }
        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
}

/** One continuous plot, with the readable stage controls underneath. Never let the chart and
 * its controls occupy the same Box. Group by measured label width rather than mode name. */
@Composable
private fun StageIndex(plan: Plan, bars: List<BarSegment>, active: Int?, selected: Int?, prefix: String,
    labels: List<String>, values: List<List<String>>, choose: (Int) -> Unit) {
    val tokens = paletteTokens
    val style = MaterialTheme.typography.labelSmall.copy(lineHeight = 14.sp, fontFeatureSettings = "tnum")
    val modeStyle = style.copy(fontWeight = FontWeight.Bold)
    val cells = values.mapIndexed { i, (start, mode, target, fan) ->
        val stage = bars[i].planned
        val value = if (stage.step.mode.usesFan && !stage.step.mode.usesTemperature && stage.minutes < 60)
            stringResource(R.string.stage_minutes_compact, stage.minutes) else target
        Triple("${plan.firstStageNumber + i} · $start", mode, "$value · $fan")
    }
    val measurer = rememberTextMeasurer(cacheSize = 48)
    val minTextWidth = cells.maxOf { (time, mode, reading) ->
        maxOf(measurer.measure(time, style, maxLines = 1).size.width,
            measurer.measure(mode, modeStyle, maxLines = 1).size.width,
            measurer.measure(reading, style, maxLines = 1).size.width)
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val cellWidth = with(LocalDensity.current) { maxOf(48.dp.roundToPx(), minTextWidth + 6.dp.roundToPx()) }
        val columns = (constraints.maxWidth / cellWidth).coerceIn(1, minOf(4, bars.size))
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            for (row in bars.indices.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    for (i in row) {
                        val bar = bars[i]
                        val (time, mode, reading) = cells[i]
                        val tone = if (tokens.dark && bar.planned.step.mode.usesFan)
                            tokens.modeTileInk(bar.planned.step.mode) else bar.colour
                        Column(Modifier.weight(1f)
                            .stageButton(prefix, plan.firstStageNumber + i, labels[i], selected == i, tokens.accent) { choose(i) }
                            .then(if (active == i) Modifier.border(1.dp, tokens.ink, RoundedCornerShape(8.dp)) else Modifier)
                            .padding(horizontal = 2.dp, vertical = 2.dp),
                            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(time, style = style, color = tokens.ink2)
                            Text(mode, style = modeStyle, color = tokens.readableText(tone, tokens.surface))
                            Text(reading, style = style, color = tokens.ink)
                        }
                    }
                    if (row.size < columns) Spacer(Modifier.weight((columns - row.size).toFloat()))
                }
            }
        }
    }
}
