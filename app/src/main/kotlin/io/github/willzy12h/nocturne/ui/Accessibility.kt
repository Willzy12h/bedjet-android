package io.github.willzy12h.nocturne.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import io.github.willzy12h.nocturne.R

/** A keyboard focus outline has no effect on a control's size or its touch bounds. */
@Composable
internal fun Modifier.nocturneFocusRing(corner: Dp = 12.dp, inside: Boolean = false): Modifier {
    var focused by remember { mutableStateOf(false) }
    val tokens = paletteTokens
    val colour = tokens.visible(tokens.accent)
    return onFocusChanged { focused = it.isFocused }.drawWithContent {
        drawContent()
        if (focused) {
            val inset = if (inside) 3.dp.toPx() else -3.dp.toPx()
            drawRoundRect(colour, topLeft = Offset(inset, inset),
                size = Size((size.width - 2 * inset).coerceAtLeast(0f), (size.height - 2 * inset).coerceAtLeast(0f)),
                cornerRadius = CornerRadius(corner.toPx()), style = Stroke(2.dp.toPx()))
        }
    }
}

/**
 * A slider's name and its value in words with the unit (U05): TalkBack reads "Fan at the start, 40 per cent" rather
 * than a bare position. The visible label beside the slider stays as it is.
 */
fun Modifier.sliderSemantics(label: String, state: String): Modifier = semantics {
    contentDescription = label
    stateDescription = state
}

@Composable fun spokenPercent(value: Int): String = stringResource(R.string.a11y_percent, value)

/** Half-degrees Celsius, spoken in the person's unit. */
@Composable fun spokenTemp(halfCelsius: Int, fahrenheit: Boolean): String {
    val number = Format.temp(halfCelsius, fahrenheit).removeSuffix("°C").removeSuffix("°F")
    return stringResource(if (fahrenheit) R.string.a11y_fahrenheit else R.string.a11y_celsius, number)
}

@Composable fun spokenMinutes(minutes: Int): String = pluralStringResource(R.plurals.a11y_minutes, minutes, minutes)

@Composable fun spokenRange(from: String, to: String): String = stringResource(R.string.a11y_range, from, to)
