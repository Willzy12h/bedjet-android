package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.Palette

/** Mode inks are distinct from the temperature scale. A null mode denotes the Boost sequence. */
internal fun PaletteTokens.modeTileInk(mode: Mode?): Color {
    if (!dark) return when (mode) {
        Mode.TURBO -> Color(0xFF97314B)
        Mode.HEAT -> Color(0xFF944020)
        Mode.EXTENDED_HEAT -> Color(0xFF784B18)
        Mode.COOL -> Color(0xFF0D5293)
        Mode.DRY -> Color(0xFF006455)
        Mode.STANDBY, Mode.WAIT -> Color(0xFF4B526D)
        null -> Color(0xFF993559)
    }
    if (this != Palette.MIDNIGHT_INK.tokens) return mode?.let(::modeColor) ?: BoostColor
    return when (mode) {
        Mode.TURBO -> Color(0xFFFF8983)
        Mode.HEAT -> Color(0xFFFFAB87)
        Mode.EXTENDED_HEAT -> Color(0xFFECC3A0)
        Mode.COOL -> Color(0xFF91D3FF)
        Mode.DRY -> Color(0xFF78DEC9)
        Mode.STANDBY, Mode.WAIT -> Color(0xFFB2BDCE)
        null -> Color(0xFFF6A9B8)
    }
}

@androidx.compose.runtime.Composable
internal fun Modifier.modeTileSurface(tokens: PaletteTokens, ink: Color, selected: Boolean, shape: Shape): Modifier {
    val base = if (tokens.dark) tokens.ground else tokens.surface
    val fill = ink.copy(alpha = when {
        tokens.dark -> if (selected) .27f else .20f
        selected -> .16f
        else -> .10f
    })
    val end = if (selected) fill else ink.copy(alpha = if (tokens.dark) .08f else .045f)
    val edge = if (selected) tokens.visible(ink, base) else ink.copy(alpha = .31f).compositeOver(base)
    return clip(shape)
        .background(Brush.linearGradient(listOf(motionTint(fill.compositeOver(base)), motionTint(end.compositeOver(base)))))
        .border(if (selected) 2.dp else 1.dp, motionTint(edge), shape)
}
