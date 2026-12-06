package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.Canvas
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
    val labels = bars.map { bar ->
        val step = bar.planned
        val number = plan.firstStageNumber + bar.index
        val label = stringResource(R.string.stage_chart_number, number, blockName(step.block))
        stringResource(R.string.midnight_chart_step,
            if (bar.index == activeStep) stringResource(R.string.midnight_active_phase, label) else label,
            if (step.step.mode.usesFan) stepText(step.step, fahrenheit) else stringResource(R.string.stage_off),
            bar.fanPercent, Format.clock(step.startsAt), Format.clock(step.endsAt))
    }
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
