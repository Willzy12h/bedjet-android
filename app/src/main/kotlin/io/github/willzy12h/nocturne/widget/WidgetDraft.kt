package io.github.willzy12h.nocturne.widget

import android.content.Context
import androidx.compose.runtime.saveable.listSaver
import androidx.core.content.edit
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences

/** Editing is local. The launcher owns the real dimensions, the widget ID owns its buttons. */
internal data class WidgetDraft(
    val buttons: List<String> = STANDARD_BUTTONS,
    val skin: WidgetSkin = WidgetSkin.APP,
    val six: Boolean = false,
    val single: String = PRESET_OFF,
    val columns: Int = 4,
    val rows: Int = 3,
    val wallpaper: Boolean = true,
    val legacy: Boolean = false,
) {
    fun withButtons(keys: List<String>) = copy(buttons = (keys + PRESET_OFF).distinct(), legacy = false)

    fun toggle(key: String): WidgetDraft = when {
        key == PRESET_OFF -> this
        key in buttons -> withButtons(buttons - key)
        else -> withButtons(buttons.toMutableList().apply {
            // Extend a default layout before the final Off, never move a deliberately placed Off.
            add(if (last() == PRESET_OFF) lastIndex else size, key)
        })
    }

    fun swap(first: String, second: String) = withButtons(buttons.swapButtons(first, second))

    // Keep the legacy layout untouched on a style-only save, including its automatic Long heat slot.
    fun writePin(prefs: MutablePreferences) {
        if (!legacy) {
            prefs[QuickControlsWidget.KEY_ORDER] = encodeButtons(buttons)
            prefs[QuickControlsWidget.KEY_PRESETS] = buttons.filter { it != PRESET_OFF }.joinToString(",")
        }
        prefs[QuickControlsWidget.KEY_LAYOUT] = if (six) QuickControlsWidget.LAYOUT_SIX else QuickControlsWidget.LAYOUT_NIGHT
        prefs[QuickControlsWidget.KEY_SKIN] = skin.name
    }

    fun saveDefaults(context: Context, demo: Boolean) {
        preferences(context, demo).edit {
            putString("order", encodeButtons(buttons))
            putString("skin", skin.name)
            putBoolean("six", six)
            putString("single", single)
            putInt("width", columns)
            putInt("height", rows)
            putBoolean("wallpaper", wallpaper)
        }
    }

    companion object {
        private fun preferences(context: Context, demo: Boolean) =
            context.getSharedPreferences(if (demo) "widget_demo_preview" else "widget_defaults", Context.MODE_PRIVATE)

        fun defaults(context: Context, demo: Boolean = false): WidgetDraft {
            val stored = preferences(context, demo)
            return WidgetDraft(
                buttons = stored.getString("order", null)?.let { orderedButtons(context, it) } ?: STANDARD_BUTTONS,
                skin = WidgetSkin.from(stored.getString("skin", null)),
                six = stored.getBoolean("six", false),
                single = stored.getString("single", null)?.takeIf { widgetPreset(context, it) != null } ?: PRESET_OFF,
                columns = stored.getInt("width", 4).coerceIn(1, 4),
                rows = stored.getInt("height", 3).coerceIn(1, 5),
                wallpaper = stored.getBoolean("wallpaper", true),
            )
        }

        fun fromPin(context: Context, prefs: Preferences): WidgetDraft {
            val sample = defaults(context)
            if (prefs[QuickControlsWidget.KEY_ORDER] == null && prefs[QuickControlsWidget.KEY_PRESETS] == null &&
                prefs[QuickControlsWidget.KEY_LAYOUT] == null) return sample.copy(columns = sample.columns.coerceAtLeast(2))
            return sample.copy(buttons = pinButtons(context, prefs, true), columns = sample.columns.coerceAtLeast(2),
                skin = WidgetSkin.from(prefs[QuickControlsWidget.KEY_SKIN]),
                six = prefs[QuickControlsWidget.KEY_LAYOUT] == QuickControlsWidget.LAYOUT_SIX,
                legacy = prefs[QuickControlsWidget.KEY_ORDER] == null)
        }

        val Saver = listSaver<WidgetDraft, Any>(
            save = { listOf(ArrayList(it.buttons), it.skin.name, it.six, it.single, it.columns, it.rows, it.wallpaper, it.legacy) },
            restore = { WidgetDraft((it[0] as List<*>).filterIsInstance<String>(), WidgetSkin.from(it[1] as String),
                it[2] as Boolean, it[3] as String, it[4] as Int, it[5] as Int, it[6] as Boolean, it[7] as Boolean) },
        )
    }
}
