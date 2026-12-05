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
import androidx.compose.ui.graphics.drawscope.Stroke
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

/** Use the same quantitative scales for every compiled programme. Only Tonight can provide a verified step. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NightBar(plan: Plan, activeStep: Int?, modifier: Modifier = Modifier, height: Dp = 40.dp,
    fahrenheit: Boolean = LocalTemperatureFahrenheit.current, plotModifier: Modifier = Modifier) {
    val tokens = paletteTokens
    val stages = remember(plan, tokens) { fanStages(tonightBarSegments(plan, tokens)) }
    if (stages.isEmpty()) return
    val total = stages.sumOf { it.minutes }.toFloat()
    val labels = stages.map { stage ->
        val label = blockName(stage.block)
        if (stage.contains(activeStep)) stringResource(R.string.midnight_active_phase, label) else label
    }
    val descriptions = stages.flatMapIndexed { index, stage ->
        stage.segments.map { segment ->
            val step = segment.planned
            stringResource(R.string.midnight_chart_step, labels[index], stepText(step.step, fahrenheit),
                segment.fanPercent, Format.clock(step.startsAt), Format.clock(step.endsAt))
        }
    }
    val caption = stringResource(R.string.midnight_fan_speed)
    val chartDescription = "$caption. " + descriptions.joinToString(". ")
    Column(modifier.fillMaxWidth().testTag("night-bar"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(caption, color = tokens.ink2, style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.heightIn(min = height), verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End) {
                for (percent in listOf(100, 0)) Text(stringResource(R.string.midnight_fan_percent, percent),
                    color = tokens.ink2, fontSize = 11.sp, lineHeight = 12.sp)
            }
            Canvas(Modifier.weight(1f).height(height).then(plotModifier).semantics { contentDescription = chartDescription }) {
                val line = 1.dp.toPx()
                for (fraction in listOf(0f, .5f, 1f)) {
                    val y = (size.height - line) * fraction + line / 2
                    drawLine(tokens.outline, Offset(0f, y), Offset(size.width, y), line)
                }
                var minutes = 0L
                stages.forEachIndexed { index, stage ->
                    val left = size.width * minutes / total
                    val active = stage.contains(activeStep)
                    if (active) drawRect(tokens.accent.copy(alpha = .14f), Offset(left, 0f),
                        Size(size.width * stage.minutes / total, size.height))
                    stage.segments.forEach { segment ->
                        val x = size.width * minutes / total
                        minutes += segment.minutes
                        val width = size.width * minutes / total - x
                        val barHeight = size.height * segment.heightFraction
                        if (barHeight > 0) drawRect(segment.colour, Offset(x, size.height - barHeight),
                            Size(width - minOf(line, width / 5), barHeight))
                    }
                    if (index != 0) drawLine(tokens.ink3, Offset(left, 0f), Offset(left, size.height), line)
                    if (active) {
                        val width = size.width * minutes / total - left
                        val stroke = minOf(2.dp.toPx(), width / 2)
                        drawRect(tokens.accent, Offset(left + stroke / 2, stroke / 2),
                            Size(width - stroke, size.height - stroke), style = Stroke(stroke))
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            stages.forEachIndexed { index, stage ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Dot(stage.segments.first().colour, sizeDp = 6)
                    Text(labels[index], color = if (stage.contains(activeStep)) tokens.accent else tokens.ink2,
                        style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
