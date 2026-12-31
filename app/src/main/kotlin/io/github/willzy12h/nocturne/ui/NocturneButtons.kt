package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Shared geometry for matched rows. Give a longer translated or scaled label room to grow. */
internal object LakeControls {
    val target = 48.dp
    val gutter = 8.dp
    val inset = 16.dp
    val outline = RoundedCornerShape(20.dp)
    val padding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    val panel = RoundedCornerShape(18.dp)
    val dialog = RoundedCornerShape(24.dp)
}

/** Keep small action labels legible on the palette's page, card and dialog surfaces. */
@Composable
fun NocturneTextButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    shape: Shape = ButtonDefaults.textShape,
    colors: ButtonColors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
    elevation: ButtonElevation? = null, border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource ?: androidx.compose.runtime.remember { MutableInteractionSource() }
    androidx.compose.material3.TextButton(onClick, modifier.heightIn(min = 48.dp).nocturneFocusRing(24.dp).pressLight(source, shape),
        enabled, shape, colors, elevation, border, contentPadding, source, content)
}

@Composable
fun NocturneOutlinedButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    shape: Shape = ButtonDefaults.outlinedShape,
    colors: ButtonColors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
    elevation: ButtonElevation? = null, border: BorderStroke? = ButtonDefaults.outlinedButtonBorder(enabled),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource ?: androidx.compose.runtime.remember { MutableInteractionSource() }
    androidx.compose.material3.OutlinedButton(onClick, modifier.heightIn(min = 48.dp).nocturneFocusRing(24.dp).pressLight(source, shape),
        enabled, shape, colors, elevation, border, contentPadding, source, content)
}

/** Primary actions use the selected palette's accessible label treatment. */
@Composable
fun NocturneButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape, colors: ButtonColors = ButtonDefaults.buttonColors(),
    elevation: ButtonElevation? = ButtonDefaults.buttonElevation(), border: BorderStroke? = null,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource? = null, content: @Composable RowScope.() -> Unit,
) {
    val source = interactionSource ?: androidx.compose.runtime.remember { MutableInteractionSource() }
    androidx.compose.material3.Button(onClick, modifier.heightIn(min = 48.dp).nocturneFocusRing(24.dp).pressLight(source, shape),
        enabled, shape, colors, elevation, border, contentPadding, source) {
        val label = MaterialTheme.typography.labelLarge
        // Keep the generous label size for primary actions on light surfaces.
        ProvideTextStyle(if (paletteTokens.dark) label else label.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold)) { content() }
    }
}
