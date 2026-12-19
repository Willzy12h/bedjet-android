package io.github.willzy12h.nocturne.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.store.Settings
import java.time.Instant
import java.time.ZonedDateTime
import kotlinx.coroutines.delay

/** Use one foreground/animator observer for the entire window. No action waits for a transition. */
internal val LocalMotion = compositionLocalOf<Boolean?> { null }

@Composable
internal fun motionTint(target: Color, duration: Int = 95): Color {
    val colour by animateColorAsState(target, if (LocalMotion.current == true) tween(duration) else snap(), label = "tint")
    return colour
}

@Composable
internal fun Modifier.pressLight(interaction: MutableInteractionSource, shape: Shape): Modifier {
    if (LocalMotion.current != true) return this
    val down by interaction.collectIsPressedAsState()
    val alpha = animateFloatAsState(if (down) .095f else 0f, tween(if (down) 45 else 75), label = "press")
    val light = paletteTokens.ink
    return drawWithContent {
        drawContent()
        if (alpha.value > 0f) {
            drawOutline(shape.createOutline(size, layoutDirection, this), light, alpha = alpha.value)
        }
    }
}

/** Draw the tint behind the actual Material icons, independently of navigation. Measuring
 * their centres also handles RTL, system insets and interrupted slides without moving a tab. */
internal class TabInk {
    private var origin by mutableStateOf(Offset.Zero)
    private val centres = mutableStateMapOf<Int, Offset>()

    fun Modifier.tabIcon(index: Int): Modifier = onGloballyPositioned { icon ->
        centres[index] = icon.positionInRoot() + Offset(icon.size.width / 2f, icon.size.height / 2f)
    }

    @Composable
    fun Modifier.tabUnderlay(selected: Int, colour: Color): Modifier {
        val step = animateFloatAsState(selected.toFloat(), if (LocalMotion.current == true) tween(135) else snap(), label = "tab-ink")
        return onGloballyPositioned { origin = it.positionInRoot() }.drawBehind {
            val index = step.value
            val low = index.toInt()
            val a = centres[low] ?: return@drawBehind
            val b = centres[low + 1] ?: a
            val centre = a + (b - a) * (index - low) - origin
            val halfWidth = 28.dp.toPx()
            val halfHeight = 16.dp.toPx()
            drawRoundRect(colour, centre - Offset(halfWidth, halfHeight),
                Size(2 * halfWidth, 2 * halfHeight), CornerRadius(halfHeight))
        }
    }
}

/** A different selection and ordinary clock ticks do not count as an alarm edit. */
internal data class ClockLabel(val alarm: Instant, val text: String, val owner: Any?) {
    fun movedFrom(old: ClockLabel?) = old != null && old.owner == owner && old.alarm != alarm && old.text != text
}

@Composable
internal fun Modifier.timeHighlight(wake: ZonedDateTime, text: String, owner: Any? = null): Modifier {
    if (LocalMotion.current != true) return this
    return motionHighlight(ClockLabel(wake.toInstant(), text, owner), paletteTokens.accent, RoundedCornerShape(6.dp))
}

/** Repaint only the label for a new event. Bounds, touch handling and semantics are unchanged. */
@Composable
internal fun Modifier.motionHighlight(event: Any?, colour: Color, shape: Shape, foreground: Boolean = false): Modifier {
    if (LocalMotion.current != true) return this
    val pulse = remember { androidx.compose.animation.core.Animatable(0f) }
    var prior by remember { mutableStateOf(event) }
    LaunchedEffect(event) {
        if (prior != event) {
            val previous = prior
            prior = event
            if (event is ClockLabel) {
                pulse.snapTo(0f)
                if (!event.movedFrom(previous as? ClockLabel)) return@LaunchedEffect
                pulse.animateTo(.26f, tween(120))
                delay(560)
                pulse.animateTo(0f, tween(120))
            } else {
                pulse.snapTo(.22f)
                pulse.animateTo(0f, tween(150))
            }
        }
    }
    return drawWithContent {
        if (foreground) drawContent()
        if (pulse.value > 0f) drawOutline(shape.createOutline(size, layoutDirection, this), colour,
            alpha = if (foreground) pulse.value * .45f else pulse.value)
        if (!foreground) drawContent()
    }
}

/** Owned by one visible page or sheet. A late save cannot light a different page. */
internal val LocalSettingSaved = compositionLocalOf<() -> Unit> { {} }

internal fun AppViewModel.saveWithReceipt(onSaved: () -> Unit, change: (Settings) -> Settings) {
    var requested: Settings? = null
    saveSettings({ current ->
        change(current).also { result -> requested = result.takeUnless { it == current } }
    }) { persisted ->
        if (persisted == requested) onSaved()
    }
}

@Composable
internal fun receiptVisible(receipt: Int): Boolean {
    var visible by remember(receipt) { mutableStateOf(receipt != 0) }
    LaunchedEffect(receipt) {
        if (receipt != 0) {
            delay(1100)
            visible = false
        }
    }
    return visible
}

/** Reserve a small, stable mark and only light it after an actual successful write. */
@Composable
internal fun ConfirmationMark(receipt: Int, tag: String, cover: Boolean = false, saved: Boolean = false) {
    Box(Modifier.size(18.dp)) {
        if (receiptVisible(receipt)) Icon(painterResource(R.drawable.ic_nc_check),
            stringResource(if (saved) R.string.motion_saved else R.string.motion_confirmed),
            modifier = Modifier.size(18.dp).testTag(tag).then(if (cover) Modifier.background(paletteTokens.surface) else Modifier),
            tint = paletteTokens.readableText(paletteTokens.connected, paletteTokens.surface))
    }
}
