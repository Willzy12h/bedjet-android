package io.github.willzy12h.nocturne.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import kotlin.math.sin

@Composable
internal fun LakeDisclosure(open: Boolean, body: @Composable () -> Unit) {
    // AnimatedVisibility stacks its direct children. Both motion paths must retain
    // the same vertical order and full scroll extent when a section has multiple cards.
    @Composable fun Content() {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) { body() }
    }
    if (rememberMotionAllowed()) AnimatedVisibility(open,
        enter = expandVertically(tween(200), expandFrom = Alignment.Top) + fadeIn(tween(150)),
        exit = shrinkVertically(tween(170), shrinkTowards = Alignment.Top) + fadeOut(tween(130))) { Content() }
    else if (open) Content()
}

internal class StartTapGuard {
    private var until = 0L
    fun accept(now: Long): Boolean {
        if (now < until) return false
        until = now + 600
        return true
    }
    fun stopped(now: Long) { until = now + 600 }
}

internal class LakeTaps {
    private var previous = 0L
    private var count = 0
    fun tap(now: Long): Boolean {
        count = if (now - previous in 0..650) count + 1 else 1
        previous = now
        if (count < 8) return false
        count = 0
        return true
    }
}

@Composable
internal fun LakeMoment(close: () -> Unit) {
    val motion = rememberMotionAllowed()
    val phase = remember { Animatable(0f) }
    LaunchedEffect(motion) { if (motion) phase.animateTo(1f, tween(3200)) else phase.snapTo(1f) }
    val caption = stringResource(R.string.lake_moon)
    AlertDialog(onDismissRequest = close, modifier = Modifier.testTag("lake-moment"),
        title = { Text(stringResource(R.string.lake_name)) },
        text = {
            Canvas(Modifier.fillMaxWidth().aspectRatio(1.5f).semantics { contentDescription = caption }) {
                val w = size.width
                val h = size.height
                val p = if (motion) phase.value else 1f
                drawRect(Brush.verticalGradient(listOf(Color(0xff11172d), Color(0xff725d8c), Color(0xff273252))))
                repeat(32) { i ->
                    drawCircle(Color.White.copy(alpha = .38f + .34f * sin(i + p * 7f)),
                        (1 + i % 3 * .45f).dp.toPx(), Offset(w * ((i * 47) % 103) / 103, h * ((i * 13) % 39) / 100))
                }
                val moon = Offset(.64f * w, h * (.58f - .35f * p))
                drawCircle(Brush.radialGradient(listOf(Color(0x99ffdfc3), Color.Transparent), moon, h * .39f), h * .39f, moon)
                drawCircle(Color(0xffffeed6), h * .099f, moon)
                for (layer in 0..1) {
                    val path = Path().apply {
                        moveTo(0f, h)
                        for (i in 0..40) lineTo(w * i / 40, h * (.46f + layer * .09f +
                            .08f * sin(i * .24f + layer * 2) + .026f * sin(i * .61f)))
                        lineTo(w, h)
                        this.close()
                    }
                    drawPath(path, if (layer == 0) Color(0xff3d3b5d) else Color(0xff202640))
                }
                drawRect(Brush.verticalGradient(listOf(Color(0xff51557f), Color(0xff11172d)), h * .6f, h),
                    Offset(0f, h * .60f), Size(w, h * .40f))
                repeat(18) { i ->
                    val y = (.61f + .021f * i) * h
                    val x = moon.x + .021f * w * sin(i * 7f + p * 10f)
                    val width = w * (.026f + .052f * p + .031f * sin(i + p * 12f))
                    drawLine(Color(0xffffdec8).copy(alpha = p * (.62f - i * .03f)),
                        Offset(x - width, y), Offset(x + width, y), 1.6.dp.toPx(), StrokeCap.Round)
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.lake_close)) } })
}
