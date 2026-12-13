package io.github.willzy12h.nocturne.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import io.github.willzy12h.nocturne.NativePngCapture
import io.github.willzy12h.nocturne.core.link.DemoBedJet
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.Palette
import io.github.willzy12h.nocturne.core.store.QuickDefaults
import io.github.willzy12h.nocturne.core.store.ThemeMode
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.night.NightActions.Command
import io.github.willzy12h.nocturne.night.OutcomeKind
import io.github.willzy12h.nocturne.platform.PlatformGraphFixture
import io.github.willzy12h.nocturne.ui.modeTileInk
import io.github.willzy12h.nocturne.ui.tokens
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetModeStripeTest : PlatformGraphFixture() {
    private val context: Context = RuntimeEnvironment.getApplication()
    private fun descendants(v: View): List<View> = listOf(v) +
        if (v is ViewGroup) (0 until v.childCount).flatMap { descendants(v.getChildAt(it)) } else emptyList()

    private data class Placement(val widget: GlanceAppWidget, val state: Preferences, val label: String, val temperature: Int)
    private data class Example(val command: String, val label: String, val page: String, val mode: Mode)

    private suspend fun render(widget: GlanceAppWidget, size: DpSize, state: Preferences): View {
        val root = widget.compose(context, size = size, state = state).apply(context, FrameLayout(context))
        val density = context.resources.displayMetrics.density
        val w = (size.width.value * density).toInt()
        val h = (size.height.value * density).toInt()
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        return root
    }

    @Test fun runningIndicatorContrastsAgainstTheActualNightCard() = runBlocking {
        val graph = context.graph
        graph.clock = Clock.fixed(Instant.parse("2026-10-26T22:30:00Z"), ZoneOffset.UTC)
        graph.repository.updateSettings { it.copy(demoMode = true) }
        assertTrue(graph.link is DemoBedJet)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.execute(graph.actions.capture(Command.START_NIGHT)).kind)
        val density = context.resources.displayMetrics.density
        for (palette in listOf(Palette.OVERCAST, Palette.MIDNIGHT_INK)) {
            val t = palette.tokens
            graph.repository.updateSettings { it.copy(themeMode = if (palette.dark) ThemeMode.DARK else ThemeMode.LIGHT,
                nightPalette = Palette.MIDNIGHT_INK, dayPalette = Palette.OVERCAST) }
            val root = render(QuickControlsWidget(), DpSize(292.dp, 368.dp), preferencesOf())
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            try {
                root.draw(Canvas(bitmap))
                val green = if (t.dark) 0xFF3DDC84.toInt() else t.connected.toArgb()
                val card = t.surface.compositeOver(t.ground).toArgb()
                // A dot on the night card, not an unrelated green glyph elsewhere on the widget.
                val onCard = ((14 * density).toInt()..(32 * density).toInt()).any { x ->
                    (0 until root.height).any { y ->
                        bitmap.getPixel(x, y) == green && bitmap.getPixel(x - (9 * density).toInt(), y) == card
                    }
                }
                assertTrue("$palette running dot", onCard)
                assertTrue("$palette running contrast", ColorUtils.calculateContrast(green, card) >= 3.0)
                NativePngCapture.write(bitmap, File("build/reports/widget-contrast").apply { mkdirs() }
                    .resolve("running-${palette.name}.png"))
            } finally { bitmap.recycle() }
        }
    }

    @Test fun boostFollowsRemoteAndOffKeepsItsStopColour() {
        for (palette in Palette.entries) {
            val t = palette.tokens
            assertEquals(palette.name, t.modeTileInk(null), studioWidgetInk(t, Command.BOOST, null))
            assertEquals(palette.name, t.bad, studioWidgetInk(t, Command.OFF, null))
        }
    }

    @Test fun bothLauncherWidgetsKeepReadableIconsOnLightAndDarkFaces() = runBlocking {
        val density = context.resources.displayMetrics.density
        for (palette in listOf(Palette.OVERCAST, Palette.MIDNIGHT_INK)) {
            val t = palette.tokens
            context.graph.repository.updateSettings { it.copy(demoMode = true,
                themeMode = if (palette.dark) ThemeMode.DARK else ThemeMode.LIGHT,
                nightPalette = Palette.MIDNIGHT_INK, dayPalette = Palette.OVERCAST) }
            for (key in listOf("COOL", "DRY", "BOOST")) {
                val action = requireNotNull(widgetPreset(context, key))
                val tone = studioWidgetInk(t, action.command, action.preset)
                val face = t.tint(tone).compositeOver(t.surface.compositeOver(t.ground))
                val expected = t.visible(tone, face).toArgb()
                for (single in listOf(true, false)) {
                    val size = if (single) DpSize(73.dp, 92.dp) else DpSize(360.dp, 184.dp)
                    val widget = if (single) SingleActionWidget() else QuickControlsWidget()
                    val state = if (single) preferencesOf(SingleActionWidget.KEY_PRESET to key)
                        else preferencesOf(QuickControlsWidget.KEY_PRESETS to key)
                    val root = render(widget, size, state)
                    val tile = if (single) root else requireNotNull(widgetControl(root, action.label))
                    val bitmap = Bitmap.createBitmap(tile.width, tile.height, Bitmap.Config.ARGB_8888)
                    try {
                        tile.draw(Canvas(bitmap))
                        // Ignore the decorative 4 dp stripe. Check the mode glyph against its real rendered face.
                        val pixels = IntArray(tile.width * tile.height)
                        bitmap.getPixels(pixels, 0, tile.width, 0, 0, tile.width, tile.height)
                        val fill = pixels.asSequence().filter { android.graphics.Color.alpha(it) == 255 }
                            .groupingBy { it }.eachCount().maxBy { it.value }.key
                        val target = "$palette $key ${widget.javaClass.simpleName}"
                        assertEquals(target, face.toArgb(), fill)
                        assertTrue("$target glyph", pixels.indices.any { i -> i % tile.width > 5 * density && pixels[i] == expected })
                        assertTrue("$target contrast", ColorUtils.calculateContrast(expected, fill) >= 3.0)
                    } finally { bitmap.recycle() }
                }
            }
        }
    }

    @Test fun controlLabelsHaveReadableContrastOnTheirFill() = runBlocking {
        val size = DpSize(280.dp, 180.dp)
        for (palette in listOf(Palette.FOREST, Palette.OVERCAST)) {
            context.graph.repository.updateSettings { it.copy(demoMode = true,
                themeMode = if (palette.dark) ThemeMode.DARK else ThemeMode.LIGHT,
                nightPalette = Palette.FOREST, dayPalette = Palette.OVERCAST) }
            for (single in listOf(false, true)) {
                val widget: GlanceAppWidget = if (single) SingleActionWidget() else QuickControlsWidget()
                val state = if (single) preferencesOf(SingleActionWidget.KEY_COMMAND to "WARM", SingleActionWidget.KEY_LABEL to "Warm")
                    else preferencesOf(QuickControlsWidget.KEY_PRESETS to "TURBO,HEAT,COOL")
                val root = widget.compose(context, size = size, state = state).apply(context, FrameLayout(context)) as ViewGroup
                val density = context.resources.displayMetrics.density
                root.measure(View.MeasureSpec.makeMeasureSpec((size.width.value * density).toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((size.height.value * density).toInt(), View.MeasureSpec.EXACTLY))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))
                // 280 dp wide is four cells: three columns, so one row holds two presets and Off.
                val labels = if (single) listOf("Warm") else listOf("Turbo", "Heat", "Off")
                for (label in labels) {
                    val text = descendants(root).filterIsInstance<android.widget.TextView>().single { it.text.toString() == label }
                    val button = requireNotNull(widgetControl(root, label)) { "$label must be tappable" }
                    assertTrue("$label target", button.width / density >= 56 && button.height / density >= 56)
                    assertTrue("$label description", widgetDescription(button).isNotBlank())
                    val rect = Rect().also { button.getDrawingRect(it); root.offsetDescendantRectToMyCoords(button, it) }
                    // The most common opaque pixel in the central half is the flat button fill, avoiding rounded corners and glyphs.
                    val counts = mutableMapOf<Int, Int>()
                    for (y in (rect.top + rect.height() / 4) until (rect.bottom - rect.height() / 4))
                        for (x in (rect.left + rect.width() / 4) until (rect.right - rect.width() / 4)) {
                            val color = bitmap.getPixel(x, y)
                            if (android.graphics.Color.alpha(color) == 255) counts[color] = (counts[color] ?: 0) + 1
                        }
                    val fill = counts.maxByOrNull { it.value }!!.key
                    assertTrue("$palette $label contrast must reach 4.5:1", ColorUtils.calculateContrast(text.currentTextColor, fill) >= 4.5)
                }
                bitmap.recycle()
            }
        }
    }

    @Test fun bothWidgetsRenderPaletteModeStripesAndKeepLabelledTargets() = runBlocking {
        val size = DpSize(280.dp, 180.dp)
        for (palette in listOf(Palette.MIDNIGHT_INK, Palette.FOREST, Palette.OVERCAST)) {
            context.graph.repository.updateSettings { it.copy(demoMode = true,
                themeMode = if (palette.dark) ThemeMode.DARK else ThemeMode.LIGHT,
                nightPalette = if (palette.dark) palette else Palette.MIDNIGHT_INK, dayPalette = Palette.OVERCAST) }
            for ((command, label, page, typedMode) in listOf(
                Example("WARM", "Warm", "HEAT", Mode.HEAT),
                Example("TURBO", "Turbo 10m", "TURBO", Mode.TURBO),
                Example("OFF", "Off", "OFF", Mode.STANDBY))) {
                val settings = context.graph.repository.settings.value
                val presetTemperature = if (typedMode == Mode.STANDBY) 0 else QuickDefaults.resolve(settings, typedMode).temperature
                val presetLabel = requireNotNull(widgetPreset(context, page)).label
                // Existing WARM command tiles run the saved Extend Warm settings; new HEAT preset tiles run Quick Heat.
                val legacyTemperature = if (command == "WARM") settings.extendWarm.temperature else presetTemperature
                val placements = listOf(
                    Placement(QuickControlsWidget(), preferencesOf(QuickControlsWidget.KEY_PRESETS to page), presetLabel, presetTemperature),
                    Placement(SingleActionWidget(), preferencesOf(SingleActionWidget.KEY_PRESET to page), presetLabel, presetTemperature),
                    Placement(SingleActionWidget(), preferencesOf(SingleActionWidget.KEY_COMMAND to command,
                        SingleActionWidget.KEY_LABEL to label), label, legacyTemperature),
                )
                for ((widget, state, shown, temperature) in placements) {
                    val stripe = when {
                        typedMode == Mode.STANDBY -> palette.tokens.bad
                        palette == Palette.MIDNIGHT_INK -> palette.tokens.modeTileInk(typedMode)
                        else -> palette.tokens.stepColor(typedMode, temperature)
                    }
                    val expected = stripe.toArgb()
                    val root = widget.compose(context, size = size, state = state).apply(context, FrameLayout(context))
                    val density = context.resources.displayMetrics.density
                    root.measure(View.MeasureSpec.makeMeasureSpec((size.width.value * density).toInt(), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec((size.height.value * density).toInt(), View.MeasureSpec.EXACTLY))
                    root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                    val action = requireNotNull(widgetControl(root, shown)) { "$shown must be tappable" }
                    assertTrue("$shown must be at least 48dp", action.width / density >= 48 && action.height / density >= 48)
                    assertTrue("$shown must retain its action description", widgetDescription(action).isNotBlank())
                    val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                    root.draw(Canvas(bitmap))
                    val tint = palette.tokens.tint(stripe).compositeOver(
                        palette.tokens.surface.compositeOver(palette.tokens.ground)).toArgb()
                    val width = (4 * density).toInt()
                    var foundStripeAndTint = false
                    for (y in 0 until bitmap.height) {
                        var x = 0
                        while (x < bitmap.width) {
                            if (bitmap.getPixel(x, y) != expected) { x++; continue }
                            val start = x
                            while (x < bitmap.width && bitmap.getPixel(x, y) == expected) x++
                            if (x - start == width && x < bitmap.width && bitmap.getPixel(x, y) == tint) {
                                foundStripeAndTint = true
                                break
                            }
                        }
                        if (foundStripeAndTint) break
                    }
                    bitmap.recycle()
                    assertTrue("$palette $shown ${widget.javaClass.simpleName} needs a 4dp stripe beside its tinted row", foundStripeAndTint)
                }
            }
        }
    }
}
