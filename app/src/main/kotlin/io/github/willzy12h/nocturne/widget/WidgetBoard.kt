package io.github.willzy12h.nocturne.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import io.github.willzy12h.nocturne.core.store.Palette
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.ThemeMode
import io.github.willzy12h.nocturne.ui.MainActivity

/** Widget launches are navigation only. Extras alone do not distinguish two PendingIntents. */
internal fun widgetSection(context: Context, remote: Boolean) = Intent(context, MainActivity::class.java)
    .setData((if (remote) "nocturne://controls/remote" else "nocturne://controls/tonight").toUri())
    .putExtra(if (remote) MainActivity.EXTRA_OPEN_REMOTE else "openTonight", true)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

internal enum class WidgetSkin {
    APP, DARK, LIGHT;

    fun applyTo(settings: Settings) = when (this) {
        APP -> settings
        DARK -> settings.copy(themeMode = ThemeMode.DARK,
            nightPalette = settings.nightPalette.takeIf { it.dark } ?: Palette.MIDNIGHT_INK)
        LIGHT -> settings.copy(themeMode = ThemeMode.LIGHT,
            dayPalette = settings.dayPalette.takeUnless { it.dark } ?: Palette.OVERCAST)
    }

    companion object {
        fun from(value: String?) = entries.firstOrNull { it.name == value } ?: APP
    }
}

internal val STANDARD_BUTTONS = QUICK_PRESETS + "LONG_HEAT" + PRESET_OFF

/** Off can move but cannot disappear. An explicit order belongs to one pin, never to a grid size. */
internal fun orderedButtons(context: Context, saved: String?): List<String> =
    (saved?.split(',')?.map(Uri::decode).orEmpty() + PRESET_OFF)
        .distinct().filter { widgetPreset(context, it) != null }

internal fun encodeButtons(keys: List<String>) = keys.joinToString(",") { Uri.encode(it) }

internal fun pinButtons(context: Context, prefs: Preferences, remote: Boolean): List<String> {
    prefs[QuickControlsWidget.KEY_ORDER]?.let { return orderedButtons(context, it) }
    // Older layouts reserve Long heat at the end on tall remotes only.
    val keys = controlKeys(context, prefs[QuickControlsWidget.KEY_PRESETS])
    return ((if (remote) keys + "LONG_HEAT" else keys) + PRESET_OFF).distinct()
}

internal fun List<String>.swapButtons(from: String, to: String): List<String> {
    val a = indexOf(from)
    val b = indexOf(to)
    if (a < 0 || b < 0 || a == b) return this
    return toMutableList().apply { this[a] = to; this[b] = from }
}

/** The same measured layout and row packing drive Glance and the non-operating editor. */
internal data class WidgetBoard(
    val layout: ControlsLayout,
    val remote: Boolean,
    val phaseHeight: Float,
    val rows: List<List<String>>,
) {
    companion object {
        fun remoteAt(width: Float, height: Float) = width >= 200f && height >= 270f

        fun measure(width: Float, height: Float, scale: Float, active: Boolean, asleep: Boolean,
            buttons: List<String>, six: Boolean, legacy: Boolean = false): WidgetBoard {
            val remote = remoteAt(width, height)
            val phase = if (remote && active && !asleep) 21f * scale.coerceAtLeast(1f) else 0f
            val layout = ControlsLayout.of(width, height - (if (remote) 62f else 0f) - phase,
                scale, active, buttons.size - 1, six, remote)
            return WidgetBoard(layout, remote, phase, layout.arrange(buttons, legacy && remote))
        }
    }
}
