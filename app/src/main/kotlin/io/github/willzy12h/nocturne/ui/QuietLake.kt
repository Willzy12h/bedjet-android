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
import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R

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
internal fun LakeMoment(scene: LakeScene, close: () -> Unit) {
    val motion = rememberMotionAllowed()
    val painter = remember(scene) { LakeIllustration(scene) }
    val seconds = remember(scene) { Animatable(0f) }
    var playing by remember { mutableStateOf(true) }
    var finished by remember { mutableStateOf(false) }
    LaunchedEffect(motion, playing) {
        if (!motion || !playing) return@LaunchedEffect
        if (finished) {
            seconds.snapTo(0f)
            finished = false
        }
        val duration = ((scene.duration - seconds.value) * 1000).toInt().coerceAtLeast(1)
        seconds.animateTo(scene.duration, tween(duration, easing = LinearEasing))
        finished = true
        playing = false
    }
    val caption = stringResource(scene.description)
    AlertDialog(onDismissRequest = close, modifier = Modifier.testTag("lake-moment"),
        title = { Text(stringResource(scene.title)) },
        text = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Canvas(Modifier.widthIn(max = 420.dp).heightIn(max = 480.dp)
                    .aspectRatio(390f / 490f).clip(RoundedCornerShape(22.dp))
                    .semantics { contentDescription = caption }) {
                    drawIntoCanvas {
                        painter.paintFrame(it.nativeCanvas, size.width, size.height,
                            if (motion) seconds.value else scene.still)
                    }
                }
            }
        },
        dismissButton = {
            if (motion) TextButton(onClick = {
                playing = !playing
            }) {
                Text(stringResource(when {
                    finished -> R.string.lake_replay
                    playing -> R.string.lake_pause
                    else -> R.string.lake_continue
                }))
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.lake_close)) } })
}
