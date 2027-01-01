package io.github.willzy12h.nocturne.widget

import io.github.willzy12h.nocturne.ui.modeTileInk
import io.github.willzy12h.nocturne.platform.PlatformActionActivity
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.color.ColorProviders
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.material3.ColorProviders as materialColors
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.ActionPreset
import io.github.willzy12h.nocturne.core.store.Palette
import io.github.willzy12h.nocturne.core.store.QuickDefaults
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.ThemeMode
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.night.CommandRequest
import io.github.willzy12h.nocturne.night.NightActions.Command
import io.github.willzy12h.nocturne.night.compactBoostLabel
import io.github.willzy12h.nocturne.ui.Format
import io.github.willzy12h.nocturne.ui.MainActivity
import io.github.willzy12h.nocturne.ui.PaletteTokens
import io.github.willzy12h.nocturne.ui.TintLevel
import io.github.willzy12h.nocturne.ui.materialScheme
import io.github.willzy12h.nocturne.ui.modeIcon
import io.github.willzy12h.nocturne.ui.presetDetail
import io.github.willzy12h.nocturne.ui.quickMatches
import io.github.willzy12h.nocturne.ui.tokens
import kotlin.math.floor

/**
 * One command, resolved through the service and the shared command owner. [key] names a quick preset, a
 * profile or Off as stored by a widget; [preset] is the quick preset's saved run, captured again at each tap.
 */
data class WidgetAction(val label: String, val command: Command?, val profileId: String? = null,
    val key: String = requireNotNull(command).name, val preset: ActionPreset? = null)

fun widgetActions(context: Context): List<WidgetAction> {
    val repo = context.graph.repository
    return listOf(
        WidgetAction(context.getString(R.string.feature_start_tonight), Command.START_NIGHT),
        WidgetAction(compactBoostLabel(context, repo.settings.value.boostMinutes), Command.BOOST),
        WidgetAction(context.getString(R.string.widget_turbo_duration, 10), Command.TURBO),
        WidgetAction(context.getString(R.string.feature_cool), Command.COOL),
        WidgetAction(context.getString(R.string.feature_warm), Command.WARM),
        WidgetAction(context.getString(R.string.feature_off), Command.OFF),
        WidgetAction(context.getString(R.string.runtime_command_stop_tracking), Command.STOP_TRACKING),
    ) + repo.profiles.value.map {
        WidgetAction(context.getString(R.string.feature_start_profile, it.name), Command.START_NIGHT, it.id)
    }
}

internal const val PRESET_OFF = "OFF"
internal const val PRESET_START = "START"
internal const val PROFILE_PREFIX = "profile:"
internal const val CUSTOM_PRESET_PREFIX = "custom:"
internal fun customPresetKey(id: String) = CUSTOM_PRESET_PREFIX + android.net.Uri.encode(id)
private fun customPresetId(key: String) = android.net.Uri.decode(key.removePrefix(CUSTOM_PRESET_PREFIX))

/** The Tonight screen's quick presets that a widget can run, in the Tonight screen's order. */
internal val QUICK_PRESETS = listOf("TURBO", "HEAT", "COOL", "DRY", "BOOST")

/** A quick preset, Start tonight, a profile or Off by its stored key; null for a removed profile or an unknown key. */
internal fun widgetPreset(context: Context, key: String): WidgetAction? {
    val repo = context.graph.repository
    val settings = repo.settings.value
    fun quick(mode: Mode, command: Command) = WidgetAction(context.getString(Format.modeNameRes(mode)), command,
        key = key, preset = QuickDefaults.resolve(settings, mode))
    if (key.startsWith(CUSTOM_PRESET_PREFIX)) {
        val id = customPresetId(key)
        return settings.customPresets.firstOrNull { it.id == id && it.problem() == null }
            ?.let { WidgetAction(it.name, command = null, key = key) }
    }
    return when (key) {
        "TURBO" -> quick(Mode.TURBO, Command.TURBO)
        "HEAT" -> quick(Mode.HEAT, Command.WARM)
        "LONG_HEAT" -> quick(Mode.EXTENDED_HEAT, Command.WARM)
        "COOL" -> quick(Mode.COOL, Command.COOL)
        "DRY" -> quick(Mode.DRY, Command.WARM)
        "BOOST" -> WidgetAction(context.getString(R.string.shortcut_boost), Command.BOOST, key = key)
        PRESET_START -> WidgetAction(context.getString(R.string.feature_start_tonight), Command.START_NIGHT, key = key)
        PRESET_OFF -> WidgetAction(context.getString(R.string.feature_off), Command.OFF, key = key)
        else -> key.takeIf { it.startsWith(PROFILE_PREFIX) }?.let { repo.profile(it.removePrefix(PROFILE_PREFIX)) }
            ?.let { WidgetAction(it.name, Command.START_NIGHT, it.id, key = key) }
    }
}

/** Everything a preset tile can run: the quick presets, Start tonight, each profile and Off. */
internal fun widgetPresetChoices(context: Context): List<WidgetAction> =
    with(context.graph.repository) {
        (QUICK_PRESETS + settings.value.customPresets.map { customPresetKey(it.id) } +
            PRESET_START + profiles.value.map { PROFILE_PREFIX + it.id } + PRESET_OFF)
            .mapNotNull { widgetPreset(context, it) }
    }

/** The saved Controls list, without Off (always shown) and without presets that no longer exist. */
internal fun controlKeys(context: Context, stored: String?): List<String> =
    (stored?.split(',')?.filter { it.isNotBlank() } ?: QUICK_PRESETS).distinct()
        .filter { it != PRESET_OFF && widgetPreset(context, it) != null }

fun widgetBedJetName(context: Context, settings: Settings): String =
    if (settings.demoMode) "BEDJET-DEMO" else settings.deviceId()?.let { context.graph.bleLink.deviceNameFor(it) }
        ?: context.getString(R.string.widget_bedjet_fallback)

fun widgetColors(settings: Settings, at: java.time.ZonedDateTime): ColorProviders =
    if (settings.themeMode == ThemeMode.SYSTEM) materialColors(light = settings.dayPalette.tokens.materialScheme(), dark = settings.nightPalette.tokens.materialScheme())
    else materialColors(settings.palette(at, systemDark = false).tokens.materialScheme())

private fun widgetColor(settings: Settings, at: java.time.ZonedDateTime, color: (PaletteTokens) -> Color): ColorProvider =
    if (settings.themeMode == ThemeMode.SYSTEM) ColorProvider(day = color(settings.dayPalette.tokens), night = color(settings.nightPalette.tokens))
    else ColorProvider(color(settings.palette(at, false).tokens))

/** What one widget control shows and does, worked out once per render. */
private class Control(val action: WidgetAction, val click: Action,
    val stripe: (PaletteTokens) -> Color, val icon: Int, val detail: String?, val short: String?,
    val running: Boolean, val sending: Boolean, val description: String, val brief: String = action.label,
    /** A profile button for the night that is running now: ringed, with a green dot. */
    val current: Boolean = false,
    /** Not connected: greyed. A tap reconnects ([WidgetReconnectCallback]) and sends its action only once the BedJet answers. */
    val asleep: Boolean = false,
    /** The small moon that marks every button while the widget is not connected, Off included. */
    val moon: Boolean = false)

/** Whether [command] turns the BedJet off or ends tracking: it keeps its colour and works while the widget is asleep. */
private fun stopsBedJet(command: Command?) = command == Command.OFF || command == Command.END_NIGHT || command == Command.STOP_TRACKING

/** The asleep look's colours, from the palette: a darker panel, grey buttons, readable grey names. */
private object Asleep {
    fun ground(tokens: PaletteTokens): Color = androidx.compose.ui.graphics.lerp(tokens.ground, Color.Black, if (tokens.dark) 0.35f else 0.06f)
    fun tile(tokens: PaletteTokens): Color = tokens.surface.compositeOver(ground(tokens))
    fun stripe(tokens: PaletteTokens): Color = tokens.ink3.copy(alpha = 0.45f).compositeOver(tile(tokens))
    fun accentText(tokens: PaletteTokens, behind: Color): Color = tokens.readableText(tokens.accent, behind)
    fun warnText(tokens: PaletteTokens, behind: Color): Color = tokens.readableText(tokens.warn, behind)
    fun hue(tokens: PaletteTokens, link: WidgetLinkState): Color = if (link == WidgetLinkState.CONNECTING) tokens.warn else tokens.accent
}

/** The widget's link state, or awake when there is no BedJet to connect to (demo, none chosen). */
internal fun widgetLink(context: Context): WidgetLinkState = runCatching { WidgetLink.state(context) }.getOrDefault(WidgetLinkState.AWAKE)

/** A clock time for the asleep header, naming the day when it is not today. */
internal fun widgetClock(context: Context, atMs: Long): String {
    val now = context.graph.now()
    val local = java.time.Instant.ofEpochMilli(atMs).atZone(now.zone)
    val clock = io.github.willzy12h.nocturne.ui.Format.clock(local)
    return if (local.toLocalDate() == now.toLocalDate()) clock
        else context.getString(R.string.widget_read_day_time, io.github.willzy12h.nocturne.ui.Format.shortDay(local), clock)
}

/** Keep the launcher and the inert Settings sample on the same theme and mode palette. */
internal fun studioWidgetInk(tokens: PaletteTokens, command: Command?, preset: ActionPreset?): Color =
    when (command) {
        Command.OFF, Command.END_NIGHT, Command.STOP_TRACKING -> tokens.bad
        Command.BOOST -> tokens.modeTileInk(null)
        else -> preset?.let {
            if (tokens == Palette.MIDNIGHT_INK.tokens) tokens.modeTileInk(it.mode)
            else tokens.stepColor(it.mode, it.temperature)
        } ?: tokens.accent
    }

private fun stripeOf(tokens: PaletteTokens, action: WidgetAction, request: CommandRequest): Color =
    studioWidgetInk(tokens, action.command, request.actionPreset ?: action.preset)

private fun iconOf(action: WidgetAction, request: CommandRequest): Int = when (action.command) {
    Command.OFF, Command.END_NIGHT, Command.STOP_TRACKING -> R.drawable.ic_nc_off
    Command.BOOST -> R.drawable.ic_nc_ramp
    Command.START_NIGHT -> R.drawable.ic_nc_moon
    else -> (request.actionPreset ?: action.preset)?.let { modeIcon(it.mode) } ?: R.drawable.ic_nc_ramp
}

/** Whether a tracked night's programme is not known to be running as planned. */
private fun widgetUnconfirmed(context: Context, active: ActiveNight) =
    widgetPhaseText(context, active).title == context.getString(R.string.widget_phase_unknown)

/** A removed pin can only open its own configuration, never a different start command. */
private fun editMissingProfile(context: Context, id: GlanceId): Intent {
    val widget = androidx.glance.appwidget.GlanceAppWidgetManager(context).getAppWidgetId(id)
    return Intent(context, SingleActionConfigActivity::class.java)
        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widget)
        .setData(android.net.Uri.Builder().scheme("nocturne").authority("configure-pin").appendPath(widget.toString()).build())
}

private fun control(context: Context, action: WidgetAction, kind: String, id: GlanceId, prefs: Preferences,
    active: ActiveNight?, reading: WidgetReading, link: WidgetLinkState): Control {
    val report = reading.fresh
    val settings = context.graph.repository.settings.value
    val words = Format.Words { res, args -> context.getString(res, *args) }
    if (action.command == null) {
        if (action.key.startsWith(PROFILE_PREFIX)) {
            return Control(action, actionStartActivity(editMissingProfile(context, id)), { it.accent },
                R.drawable.ic_nc_moon, detail = null, short = null, running = false, sending = false,
                description = action.label, brief = context.getString(R.string.lake_reconfigure_pin))
        }
        val presetId = customPresetId(action.key)
        val preset = settings.customPresets.firstOrNull { it.id == presetId && it.problem() == null }
        return Control(action, actionStartActivity(editPresetsIntent(context, presetId)), { it.accent },
            R.drawable.ic_nc_ramp, preset?.let { Format.duration(it.steps.sumOf { step -> step.minutes }, words) },
            short = null, running = false, sending = false,
            description = context.getString(R.string.widget_review_preset, action.label))
    }
    val request = widgetRequest(context, action)
    val preset = request.actionPreset ?: action.preset
    // Asleep, a grey button connects first and then runs; Off keeps its own path, which does the same for Off.
    val asleep = link != WidgetLinkState.AWAKE && !stopsBedJet(action.command)
    val wakeReview = PlatformActionActivity.wakeReviewIntent(context, request)
    val click = when {
        settings.deviceId() == null && !settings.demoMode -> actionStartActivity(Intent(context, MainActivity::class.java))
        wakeReview != null -> actionStartActivity(wakeReview)
        // Asleep, the tap waits for the connection and then runs; one needing confirmation only reconnects.
        asleep -> if (widgetNeedsConfirmation(request, active)) actionRunCallback<WidgetReconnectCallback>()
            else actionRunCallback<WidgetReconnectCallback>(widgetParameters(request, kind))
        widgetNeedsConfirmation(request, active) -> actionStartActivity(WidgetConfirmationActivity.intent(context, request, id, kind))
        else -> actionRunCallback<WidgetActionCallback>(widgetParameters(request, kind))
    }
    val matches = action.profileId != null && active?.profileId == action.profileId
    val current = matches && reading.step?.usesFan == true
    val detail = when {
        asleep -> context.getString(when (link) {
            WidgetLinkState.CONNECTING -> R.string.widget_connecting_short
            WidgetLinkState.MISSING -> R.string.widget_missing_short
            else -> R.string.widget_asleep_short
        })
        active != null && action.command == Command.START_NIGHT && widgetUnconfirmed(context, active) -> context.getString(R.string.widget_phase_unknown)
        current -> context.getString(R.string.widget_profile_running)
        matches -> context.getString(if (reading.step == Mode.WAIT) R.string.tonight_planned_pause else R.string.widget_phase_unknown)
        action.command == Command.BOOST -> (settings.boostMinutes - 10).let {
            if (it > 0) context.getString(R.string.boost_tile_detail, it) else context.getString(R.string.boost_tile_turbo_only) }
        action.command == Command.OFF -> null
        action.command == Command.START_NIGHT -> if (action.profileId != null) context.getString(R.string.widget_start_short)
            else context.graph.repository.tonightsProfile()?.name
        preset == null -> null
        preset.mode.usesTemperature -> context.getString(R.string.quick_tile_detail,
            Format.temp(preset.temperature, settings.fahrenheit, words), Format.duration(preset.minutes, words))
        else -> Format.duration(preset.minutes, words)
    }
    val short = preset?.takeIf { action.command != Command.BOOST && it.mode.usesTemperature }
        ?.let { Format.temp(it.temperature, settings.fahrenheit, words) }
    val running = !asleep && report != null && when (action.command) {
        Command.OFF -> report.mode == Mode.STANDBY
        Command.TURBO, Command.WARM, Command.COOL -> preset != null && active == null && quickMatches(report, preset)
        else -> false
    }
    val feedback = WidgetFeedback.visible(context, prefs)
    val sending = !asleep && feedback?.state == WidgetFeedbackState.PENDING && feedback.action == widgetActionLabel(context, request)
    val base = when {
        preset != null && action.command != Command.BOOST && action.command != Command.TURBO -> presetDetail(context, preset, settings.fahrenheit)
        action.profileId != null -> context.getString(R.string.feature_start_profile, action.label)
        else -> widgetActionDescription(context, action, request)
    }
    val description = when {
        asleep -> context.getString(R.string.widget_asleep_control_description, action.label)
        link != WidgetLinkState.AWAKE && action.command != Command.STOP_TRACKING -> context.getString(R.string.widget_asleep_off_description, base)
        sending -> context.getString(R.string.widget_control_sending, base)
        running && action.command == Command.OFF -> context.getString(R.string.widget_status_description, base,
            context.getString(R.string.tonight_running_bedjet_off))
        running -> context.getString(R.string.widget_control_running, base)
        current -> context.getString(R.string.widget_control_current, base)
        matches && detail != null -> context.getString(R.string.widget_status_description, base, detail)
        else -> base
    }
    // A narrow button names Start tonight by its verb and a profile by its first word; the spoken description keeps
    // the full name.
    val brief = when {
        action.command == Command.START_NIGHT && action.profileId == null -> context.getString(R.string.widget_start_short)
        action.profileId != null || action.key == "LONG_HEAT" -> action.label.substringBefore(' ')
        else -> action.label
    }
    return Control(action, click, { if (asleep) Asleep.stripe(it) else stripeOf(it, action, request) }, iconOf(action, request),
        detail, if (asleep) null else short, running, sending, description, brief, current && !asleep, asleep, link != WidgetLinkState.AWAKE)
}

@Composable
private fun Dot(color: ColorProvider, size: Dp = 8.dp) {
    Box(GlanceModifier.size(size).cornerRadius(size / 2).background(color)) { }
}

/** The width of [text] as a 16sp widget label, with a margin for launcher fonts; Glance itself cannot measure. */
private fun labelWidthDp(context: Context, text: String, bold: Boolean = true): Float {
    val metrics = context.resources.displayMetrics
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 16f, metrics)
        typeface = if (bold) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
    }
    return paint.measureText(text) / metrics.density * 1.05f
}

/** Keep the mode stripe unchanged. Only the foreground needs to contrast against the tinted tile. */
private fun Control.face(tokens: PaletteTokens, level: TintLevel): Color =
    if (asleep) Asleep.tile(tokens) else tokens.tint(stripe(tokens), level).compositeOver(tokens.surface.compositeOver(tokens.ground))

private fun Control.glyph(tokens: PaletteTokens, level: TintLevel): Color =
    if (asleep) tokens.ink3 else tokens.visible(stripe(tokens), face(tokens, level))

/** The running dot keeps Tonight's green on dark surfaces. A light surface needs a deeper green. */
private fun PaletteTokens.runningInk(behind: Color) = visible(if (dark) Color(0xFF3DDC84) else connected, behind)

/**
 * One preset button: the mode's stripe and tint, its name, and its detail when the tile is tall enough. A long name
 * wraps onto two lines in a tall tile, else it shortens. The running night's profile is ringed with a green dot.
 */
@Composable
private fun Tile(context: Context, control: Control, widthDp: Float, heightDp: Float, modifier: GlanceModifier,
    settings: Settings, at: java.time.ZonedDateTime) {
    val scale = context.resources.configuration.fontScale.coerceAtLeast(1f)
    val level = if (control.running || control.sending || control.current) TintLevel.ON else TintLevel.TILE
    val tint = widgetColor(settings, at) { control.face(it, level) }
    val glyph = widgetColor(settings, at) { control.glyph(it, level) }
    val stripe = widgetColor(settings, at, control.stripe)
    val marked = control.running || control.sending || control.current
    val compact = widthDp < 80f
    // The moon takes the dot's place at the end of the button.
    val room = widthDp - 4f - (if (compact) 8f else 12f) - (if (control.current) 4f else 0f) - (if (control.moon) 22f else 0f)
    val tall = heightDp >= ControlsLayout.DETAIL * scale
    val fits = { text: String -> labelWidthDp(context, text) <= room }
    val words = control.action.label.split(' ')
    val wraps = !fits(control.action.label) && tall && words.size > 1 && words.all(fits) &&
        heightDp >= (2 * 21f + 16f) * scale
    val label = if (fits(control.action.label) || wraps) control.action.label else control.brief
    // Keep a fitting mode glyph when the wider last row can also show an optional detail.
    val detailRoom = if (!marked && !control.asleep && !control.moon && labelWidthDp(context, label) + 24f <= room)
        room - 24f else room
    val detail = if (!tall || wraps) null else listOfNotNull(control.detail, control.short)
        .firstOrNull { labelWidthDp(context, it, bold = false) <= detailRoom }
    // The dot gives way to the name: the tint, the ring and the spoken description still say it is running.
    val dotted = marked && labelWidthDp(context, if (wraps) words.maxBy { labelWidthDp(context, it) } else label) <= room - 14f
    val dot = when {
        !dotted -> null
        control.sending -> widgetColor(settings, at) { it.visible(it.warn, control.face(it, level)) }
        control.current -> widgetColor(settings, at) { it.runningInk(control.face(it, level)) }
        control.running -> glyph
        else -> null
    }
    val outer = modifier.cornerRadius(14.dp).clickable(control.click).semantics { contentDescription = control.description }
    @Composable fun Face(face: GlanceModifier) = Row(face.background(tint)) {
        Box(GlanceModifier.width(4.dp).fillMaxHeight().background(stripe)) { }
        Column(GlanceModifier.defaultWeight().fillMaxHeight().padding(start = if (compact) 6.dp else 8.dp,
            end = if (compact) 2.dp else 4.dp, top = if (tall) 8.dp else 0.dp),
            verticalAlignment = if (tall) Alignment.Top else Alignment.CenterVertically) {
            Text(label, maxLines = if (wraps) 2 else 1, style = TextStyle(color = if (control.asleep) GlanceTheme.colors.onSurfaceVariant
                else GlanceTheme.colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold))
            if (detail != null) Text(detail, maxLines = 1, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 16.sp))
        }
        if (control.moon) Column(GlanceModifier.fillMaxHeight().padding(top = if (tall) 10.dp else 0.dp, end = 6.dp),
            verticalAlignment = if (tall) Alignment.Top else Alignment.CenterVertically) {
            Image(ImageProvider(R.drawable.ic_nc_moon), null, GlanceModifier.size(16.dp),
                colorFilter = ColorFilter.tint(widgetColor(settings, at) { if (control.asleep) it.ink3 else it.ink2 }))
        } else if (!marked && !control.asleep && !wraps &&
            maxOf(labelWidthDp(context, label), detail?.let { labelWidthDp(context, it, bold = false) } ?: 0f) + 24f <= room
        ) Column(GlanceModifier.fillMaxHeight().padding(top = if (tall) 10.dp else 0.dp, end = 6.dp),
            verticalAlignment = if (tall) Alignment.Top else Alignment.CenterVertically) {
            Image(ImageProvider(control.icon), null, GlanceModifier.size(18.dp), colorFilter = ColorFilter.tint(glyph))
        } else if (dot != null) Column(GlanceModifier.fillMaxHeight().padding(top = if (tall) 12.dp else 0.dp, end = 8.dp),
            verticalAlignment = if (tall) Alignment.Top else Alignment.CenterVertically) { Dot(dot, 10.dp) }
    }
    // Glance draws no borders: the ring is the stripe colour showing round a face inset by 2dp.
    if (control.current) Box(outer.background(stripe).padding(2.dp)) { Face(GlanceModifier.fillMaxSize().cornerRadius(12.dp)) }
    else Face(outer)
}

/** The status line: the last tap's outcome, else what the BedJet last reported, else why nothing is shown. */
private fun statusLine(context: Context, prefs: Preferences, report: DeviceStatus?, active: ActiveNight?,
    withNight: Boolean = true): Pair<String, String> {
    val settings = context.graph.repository.settings.value
    val words = Format.Words { res, args -> context.getString(res, *args) }
    if (settings.deviceId() == null && !settings.demoMode)
        return context.getString(R.string.widget_choose_bedjet).let { it to it }
    WidgetFeedback.visible(context, prefs)?.let { result ->
        val title = context.getString(result.state.title)
        val shown = if (result.state == WidgetFeedbackState.PENDING) context.getString(R.string.widget_sending, result.action)
            else context.getString(R.string.widget_status_result, result.action, title)
        return shown to context.getString(R.string.widget_result_description, title, result.action, result.message)
    }
    val mode = report?.mode ?: return context.getString(R.string.widget_no_report).let { it to it }
    val name = context.getString(Format.modeNameRes(mode))
    val reading = if (mode.usesTemperature) context.getString(R.string.widget_mode_temperature, name,
        Format.temp(report.targetTemperature, settings.fahrenheit, words)) else name
    val where = when {
        settings.demoMode -> context.getString(R.string.widget_demo)
        // The BedJet's own report stays; an unconfirmed programme says so instead of naming its profile.
        !withNight -> null
        active != null && widgetUnconfirmed(context, active) -> context.getString(R.string.widget_phase_unknown)
        active != null -> active.profile?.name ?: context.graph.repository.profile(active.profileId)?.name
        else -> null
    }
    val shown = where?.let { context.getString(R.string.quick_tile_detail, reading, it) } ?: reading
    return shown to context.getString(R.string.widget_status_description, shown, widgetBedJetName(context, settings))
}

/**
 * When the chosen BedJet last reported in this process, as a clock time ("Read 01:42"), or null with no report to
 * date. A clock time stays true between redraws, where an age such as "just now" would go stale. A read from another
 * day names the day.
 */
internal fun widgetReadAge(context: Context, long: Boolean): String? {
    val at = context.graph.statusReadAt.value ?: return null
    val now = context.graph.now()
    val local = at.withZoneSameInstant(now.zone)
    val clock = io.github.willzy12h.nocturne.ui.Format.clock(local)
    val shown = if (local.toLocalDate() == now.toLocalDate()) clock
        else context.getString(R.string.widget_read_day_time,
            io.github.willzy12h.nocturne.ui.Format.shortDay(local), clock)
    return if (long) context.getString(R.string.widget_read_at, shown) else shown
}

/** Tonight at a glance: the running night and its wake, else tonight's profile and when it starts by itself. */
internal data class NightSummary(val name: String, val running: Boolean, val time: String)

internal fun nightSummary(context: Context, active: ActiveNight?, reading: WidgetReading, runtime: io.github.willzy12h.nocturne.night.RuntimeState): NightSummary? {
    val graph = context.graph
    if (active != null) {
        val name = active.profile?.name ?: graph.repository.profile(active.profileId)?.name
            ?: context.getString(R.string.feature_deleted_profile)
        return NightSummary(name, reading.step?.usesFan == true, widgetWakeShort(context, active, runtime))
    }
    val planned = runCatching { io.github.willzy12h.nocturne.platform.AutoStartSchedule.nextScheduled(graph) }.getOrNull()
    val profile = planned?.profile ?: graph.repository.tonightsProfile() ?: return null
    val time = planned?.let { context.getString(R.string.widget_night_starts, io.github.willzy12h.nocturne.ui.Format.dayClock(it.startAt)) }
        ?: context.getString(R.string.widget_night_tonight)
    return NightSummary(profile.name, false, time)
}

/** Room temperature and the latest reading. The header opens Remote without a command. */
@Composable
private fun Header(context: Context, prefs: Preferences, reading: WidgetReading, active: ActiveNight?, layout: ControlsLayout,
    night: NightSummary?, modifier: GlanceModifier, settings: Settings, at: java.time.ZonedDateTime) {
    val words = Format.Words { res, args -> context.getString(res, *args) }
    val report = reading.last
    val temperature = report?.let { Format.temp(it.ambientTemperature, settings.fahrenheit, words) }
        ?: context.getString(R.string.widget_temperature_unknown_short)
    val style = layout.header
    val (status, statusDescription) = statusLine(context, prefs, report, active, withNight = false)
    val sending = WidgetFeedback.visible(context, prefs)?.state == WidgetFeedbackState.PENDING
    val running = reading.fresh?.mode?.usesFan == true
    val age = report?.let { widgetReadAge(context, long = style == HeaderStyle.WIDE && layout.columns >= 3) }
    val open = actionStartActivity(widgetSection(context, remote = true))
    val description = context.getString(R.string.widget_header_description,
        if (report == null) context.getString(R.string.widget_temperature_unknown) else context.getString(R.string.widget_room_temperature, temperature),
        age?.let { context.getString(R.string.widget_read_description, statusDescription, it) } ?: statusDescription)
    val quiet = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 16.sp)
    @Composable fun Value() = Text(temperature, maxLines = 1,
        style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 28.sp, fontWeight = FontWeight.Bold))
    @Composable fun Status(modifier: GlanceModifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (sending || running) {
            Dot(widgetColor(settings, at) { tokens ->
                val ink = if (sending) tokens.warn else report?.let { tokens.stepColor(it.mode, it.targetTemperature) } ?: tokens.accent
                    tokens.visible(ink, tokens.ground) })
            Spacer(GlanceModifier.width(6.dp))
        }
        Text(status, GlanceModifier.defaultWeight(), maxLines = 1,
            style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Medium))
    }
    val tappable = modifier.clickable(open).semantics { contentDescription = description }
    if (report != null) {
        // Glance cannot measure children during composition. Use the same font metrics as the tile labels.
        val summary = "$temperature · $status"
        val available = LocalSize.current.width.value - 2 * layout.padding -
            (if (layout.rows == 0) ControlsLayout.TILE + ControlsLayout.GAP else 0f)
        val shortRead = widgetReadAge(context, long = false)
        val scale = context.resources.configuration.fontScale.coerceAtLeast(1f)
        val height = if (layout.rows == 0) LocalSize.current.height.value - 2 * layout.padding else layout.headerDp
        // Keep the clock in the quiet second line. Its width must never change the primary reading.
        val first = listOf(summary, temperature)
            .firstOrNull { labelWidthDp(context, it) * 1.25f <= available }
        val compactNumber = temperature.substringBefore('°')
        val splitTemperature = first == null && height >= 36f * scale &&
            labelWidthDp(context, compactNumber, bold = false) <= available
        val details = buildList {
            if (first?.contains(status) != true) add(status)
            if (age != null) add(age)
        }
        val second = (listOfNotNull(details.joinToString(" · ")) + details + listOfNotNull(shortRead))
            .firstOrNull { it.isNotEmpty() && labelWidthDp(context, it, bold = false) <= available }
        val spoken = if (night != null && layout.card == NightCard.NONE) "${night.name}. ${night.time}. $description" else description
        Column(modifier.clickable(open).semantics { contentDescription = spoken }, verticalAlignment = Alignment.CenterVertically) {
            if (first != null) {
                Text(first, maxLines = 1, style = TextStyle(color = GlanceTheme.colors.onSurface,
                    fontSize = 20.sp, fontWeight = FontWeight.Bold))
                if (second != null && height >= 43f * scale) Text(second, maxLines = 1, style = quiet)
            } else if (splitTemperature) {
                Text(compactNumber, maxLines = 1, style = quiet)
                Text(temperature.removePrefix(compactNumber), maxLines = 1, style = quiet)
            } else {
                val brief = context.getString(WidgetFeedback.visible(context, prefs)?.state?.title ?: Format.modeNameRes(report.mode))
                Text(second ?: brief.takeIf { labelWidthDp(context, it, bold = false) <= available } ?: "…",
                    maxLines = 1, style = quiet)
            }
        }
        return
    }
    when (style) {
        HeaderStyle.STACKED -> Column(tappable, verticalAlignment = Alignment.CenterVertically) {
            Value()
            Status(GlanceModifier.fillMaxWidth())
        }
        HeaderStyle.WIDE -> Row(tappable, verticalAlignment = Alignment.CenterVertically) {
            Value()
            Spacer(GlanceModifier.width(12.dp))
            Column(GlanceModifier.defaultWeight()) {
                Status(GlanceModifier.fillMaxWidth())
                if (age != null) Text(age, maxLines = 1, style = quiet)
            }
        }
        HeaderStyle.STRIP -> Column(tappable, verticalAlignment = Alignment.CenterVertically) {
            Value()
            Status(GlanceModifier.fillMaxWidth())
        }
    }
}

/** Keep the full phase and its absolute time span available to TalkBack even in a compact placement. */
@Composable
private fun StageLabel(context: Context, night: ActiveNight, width: Float, compact: Boolean = false) {
    val phase = widgetPhaseText(context, night)
    val short = widgetPhaseText(context, night, compact = true).title
    val unknown = context.getString(R.string.widget_phase_short_unknown).takeIf {
        phase.title == context.getString(R.string.widget_phase_unknown) }
    val labels = if (compact) listOf(short, phase.title, phase.numberOnly, unknown) else
        listOf(phase.title, phase.numberedShort, phase.numberOnly, short, unknown)
    val visible = labels.filterNotNull().firstOrNull { labelWidthDp(context, it, bold = false) <= width }
        ?: "…"
    Text(visible, GlanceModifier.fillMaxWidth().semantics { contentDescription = widgetPhase(context, night) },
        maxLines = 1, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 16.sp))
}

/** Tonight between the header and the buttons, in the form the layout chose; tapping it opens Nocturne. */
@Composable
private fun NightCardView(context: Context, kind: NightCard, night: NightSummary, active: ActiveNight?, widthDp: Float,
    modifier: GlanceModifier, settings: Settings, at: java.time.ZonedDateTime) {
    val surface = widgetColor(settings, at) { it.surface.compositeOver(it.ground) }
    val dot = widgetColor(settings, at) {
        if (night.running) it.runningInk(it.surface.compositeOver(it.ground)) else it.accent
    }
    val strong = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    val quiet = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 16.sp)
    val card = modifier.cornerRadius(14.dp).background(surface).padding(horizontal = 10.dp)
        .clickable(actionStartActivity(widgetSection(context, remote = false)))
        .semantics {
            val nameAndTime = context.getString(R.string.widget_night_description, night.name, night.time)
            contentDescription = if (active == null) nameAndTime else "${widgetPhase(context, active)}. $nameAndTime"
        }
    @Composable fun Name(modifier: GlanceModifier) = Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Dot(dot)
        Spacer(GlanceModifier.width(8.dp))
        Text(night.name, GlanceModifier.defaultWeight(), maxLines = 1, style = strong)
    }
    when (kind) {
        NightCard.LINE -> Row(card, verticalAlignment = Alignment.CenterVertically) {
            Dot(dot)
            Spacer(GlanceModifier.width(8.dp))
            Text(context.getString(R.string.widget_night_line, night.name, night.time), maxLines = 1, style = strong)
        }
        NightCard.TWO -> Column(card, verticalAlignment = Alignment.CenterVertically) {
            Name(GlanceModifier.fillMaxWidth())
            Text(night.time, maxLines = 1, style = quiet)
            if (active != null) StageLabel(context, active, widthDp - 20f, compact = true)
        }
        NightCard.TIMELINE -> Column(card.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Name(GlanceModifier.defaultWeight())
                Spacer(GlanceModifier.width(8.dp))
                Text(night.time, maxLines = 1, style = quiet)
            }
            Spacer(GlanceModifier.height(4.dp))
            val steps = active?.takeIf { !widgetUnconfirmed(context, it) && !it.trackingManual }
                ?.let { it.activePlan(context.graph.repository.profile(it.profileId)) }?.steps.orEmpty().filter { it.minutes > 0 }
            if (active != null) StageLabel(context, active, widthDp - 20f)
            if (steps.isNotEmpty()) PlanBar(context, steps, widthDp - 20f, settings, at)
        }
        NightCard.NONE -> Unit
    }
}

/** The round badge in the asleep header: a moon, or the reconnect arrows in amber while it looks for the BedJet. */
@Composable
private fun LinkBadge(link: WidgetLinkState, sizeDp: Float, settings: Settings, at: java.time.ZonedDateTime) {
    Box(GlanceModifier.size(sizeDp.dp).cornerRadius((sizeDp / 2).dp)
        .background(widgetColor(settings, at) { Asleep.hue(it, link).copy(alpha = 0.2f).compositeOver(Asleep.ground(it)) }),
        contentAlignment = Alignment.Center) {
        Image(ImageProvider(if (link == WidgetLinkState.CONNECTING) R.drawable.ic_nc_refresh else R.drawable.ic_nc_moon), null,
            GlanceModifier.size((sizeDp * 0.56f).dp), colorFilter = ColorFilter.tint(widgetColor(settings, at) { Asleep.hue(it, link) }))
    }
}

/**
 * The header while not connected: what is happening and when the BedJet was last read, beside a moon. The whole
 * header reconnects when tapped. [short] uses the one-word titles of the narrowest widgets; [stacked] puts the moon
 * above the words; [prompt] adds "Tap to reconnect"; [pill] adds a Reconnect button at the end.
 */
@Composable
private fun AsleepHeader(context: Context, link: WidgetLinkState, short: Boolean, stacked: Boolean, prompt: Boolean, pill: Boolean,
    heightDp: Float, modifier: GlanceModifier, settings: Settings, at: java.time.ZonedDateTime) {
    val facts = WidgetLink.facts(context)
    val busy = link == WidgetLinkState.CONNECTING
    val missing = link == WidgetLinkState.MISSING
    val title = context.getString(when {
        busy -> if (short) R.string.widget_connecting_short else R.string.widget_connecting_title
        missing -> if (short) R.string.widget_missing_short else R.string.widget_missing_title
        else -> if (short) R.string.widget_asleep_short else R.string.widget_asleep_title
    })
    val sub = when {
        busy -> if (short) null else context.getString(R.string.widget_connecting_body)
        missing && facts.failedAtMs > 0 -> widgetClock(context, facts.failedAtMs).let { if (short) it else context.getString(R.string.widget_checked, it) }
        facts.lastReadMs > 0 -> widgetClock(context, facts.lastReadMs).let { if (short) it else context.getString(R.string.widget_last_read, it) }
        else -> null
    }
    val tap = if (prompt && !busy) context.getString(if (missing) R.string.widget_tap_try_again else R.string.widget_tap_reconnect) else null
    val line = 21f * context.resources.configuration.fontScale.coerceAtLeast(1f)
    val badgeDp = if (stacked) 28f else if (prompt) 40f else 32f
    val words = listOfNotNull(title, sub, tap)
    val badge = !stacked || heightDp >= badgeDp + 4f + line * minOf(2, words.size)
    val fit = floor(((heightDp - if (stacked && badge) badgeDp + 4f else 0f) / line).toDouble()).toInt().coerceAtLeast(1)
    val shown = words.take(fit)
    val description = listOfNotNull(title, sub, if (busy) null else context.getString(R.string.widget_tap_reconnect)).joinToString(". ")
    val reconnect = actionRunCallback<WidgetReconnectCallback>()
    @Composable fun Words(modifier: GlanceModifier) = Column(modifier, verticalAlignment = Alignment.CenterVertically) {
        shown.forEachIndexed { index, text ->
            val color = when {
                index == 0 && busy -> widgetColor(settings, at) { Asleep.warnText(it, Asleep.ground(it)) }
                index == 0 -> GlanceTheme.colors.onSurface
                text == tap -> widgetColor(settings, at) { Asleep.accentText(it, Asleep.ground(it)) }
                else -> GlanceTheme.colors.onSurfaceVariant
            }
            Text(text, maxLines = 1, style = TextStyle(color = color, fontSize = 16.sp,
                fontWeight = if (index == 0 || text == tap) FontWeight.Bold else FontWeight.Normal))
        }
    }
    val tappable = modifier.clickable(reconnect).semantics { contentDescription = description }
    if (stacked) Column(tappable, verticalAlignment = Alignment.CenterVertically) {
        if (badge) { LinkBadge(link, badgeDp, settings, at); Spacer(GlanceModifier.height(4.dp)) }
        Words(GlanceModifier.fillMaxWidth())
    } else Row(tappable, verticalAlignment = Alignment.CenterVertically) {
        LinkBadge(link, badgeDp, settings, at)
        Spacer(GlanceModifier.width(10.dp))
        Words(GlanceModifier.defaultWeight())
        if (pill && !busy) {
            Spacer(GlanceModifier.width(8.dp))
            val label = context.getString(if (missing) R.string.widget_try_again else R.string.widget_reconnect)
            Row(GlanceModifier.height(heightDp.coerceAtLeast(ControlsLayout.TILE).dp).cornerRadius(28.dp)
                .background(widgetColor(settings, at) { it.accent.copy(alpha = 0.22f).compositeOver(Asleep.ground(it)) })
                .padding(horizontal = 14.dp).clickable(reconnect)
                .semantics { contentDescription = context.getString(R.string.widget_reconnect_description) },
                verticalAlignment = Alignment.CenterVertically) {
                val ink = widgetColor(settings, at) { Asleep.accentText(it, it.accent.copy(alpha = 0.22f).compositeOver(Asleep.ground(it))) }
                Image(ImageProvider(R.drawable.ic_nc_refresh), null, GlanceModifier.size(18.dp), colorFilter = ColorFilter.tint(ink))
                Spacer(GlanceModifier.width(6.dp))
                Text(label, maxLines = 1, style = TextStyle(color = ink, fontSize = 16.sp, fontWeight = FontWeight.Bold))
            }
        }
    }
}

/** In the night card's place while not connected: a large reconnect target. */
@Composable
private fun ReconnectCard(context: Context, kind: NightCard, link: WidgetLinkState, widthDp: Float, modifier: GlanceModifier,
    settings: Settings, at: java.time.ZonedDateTime) {
    val busy = link == WidgetLinkState.CONNECTING
    val background = { tokens: PaletteTokens -> Asleep.hue(tokens, link).copy(alpha = 0.14f).compositeOver(Asleep.ground(tokens)) }
    val title = context.getString(when (link) {
        WidgetLinkState.CONNECTING -> R.string.widget_connecting_title
        WidgetLinkState.MISSING -> R.string.widget_try_again
        else -> R.string.widget_tap_reconnect
    })
    val room = widthDp - 20f
    val body = (if (busy) listOf(context.getString(R.string.widget_connecting_card_body))
        else listOf(context.getString(R.string.widget_reconnect_card_body), context.getString(R.string.widget_reconnect_card_short)))
        .firstOrNull { labelWidthDp(context, it, bold = false) <= room }
    val ink = widgetColor(settings, at) { if (busy) Asleep.warnText(it, background(it)) else Asleep.accentText(it, background(it)) }
    val card = modifier.cornerRadius(14.dp).background(widgetColor(settings, at, background)).padding(horizontal = 10.dp)
        .clickable(actionRunCallback<WidgetReconnectCallback>())
        .semantics { contentDescription = listOfNotNull(title, body).joinToString(". ") }
    @Composable fun Title() = Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Image(ImageProvider(R.drawable.ic_nc_refresh), null, GlanceModifier.size(18.dp), colorFilter = ColorFilter.tint(ink))
        Spacer(GlanceModifier.width(8.dp))
        Text(title, GlanceModifier.defaultWeight(), maxLines = 1, style = TextStyle(color = ink, fontSize = 16.sp, fontWeight = FontWeight.Bold))
    }
    if (kind == NightCard.LINE || body == null) Column(card, verticalAlignment = Alignment.CenterVertically) { Title() }
    else Column(card, verticalAlignment = Alignment.CenterVertically) {
        Title()
        Text(body, maxLines = 1, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 16.sp))
    }
}

/** The plan as coloured spans by length, with a marker at now. */
@Composable
private fun PlanBar(context: Context, steps: List<io.github.willzy12h.nocturne.core.plan.PlannedStep>, widthDp: Float,
    settings: Settings, at: java.time.ZonedDateTime) {
    val gap = 2f
    val total = steps.sumOf { it.minutes }.coerceAtLeast(1)
    val usable = (widthDp - gap * (steps.size - 1)).coerceAtLeast(steps.size.toFloat())
    val start = steps.first().startsAt
    val elapsed = java.time.Duration.between(start, context.graph.now()).toMinutes().coerceIn(0, total.toLong())
    val marker = (elapsed.toFloat() / total * widthDp - 2f).coerceIn(0f, (widthDp - 4f).coerceAtLeast(0f))
    Box(GlanceModifier.fillMaxWidth().height(18.dp), contentAlignment = Alignment.CenterStart) {
        Row(GlanceModifier.height(10.dp).cornerRadius(5.dp)) {
            steps.forEachIndexed { index, step ->
                if (index > 0) Spacer(GlanceModifier.width(gap.dp))
                Box(GlanceModifier.width((step.minutes.toFloat() / total * usable).dp).fillMaxHeight()
                    .background(widgetColor(settings, at) { it.stepColor(step.step.mode, step.step.temperature) })) { }
            }
        }
        Row(GlanceModifier.fillMaxHeight()) {
            Spacer(GlanceModifier.width(marker.dp))
            Box(GlanceModifier.width(4.dp).fillMaxHeight().cornerRadius(2.dp).background(GlanceTheme.colors.onSurface)) { }
        }
    }
}

/** What sits between the header and the buttons. */
internal enum class NightCard { NONE, LINE, TIMELINE, TWO }

/** How the header sets out the temperature and the BedJet's status. */
internal enum class HeaderStyle {
    /** Narrow widgets: the temperature over one status line. */
    STACKED,
    /** The temperature beside the status and when it was read. */
    WIDE,
    /** Narrow remote. The programme has its own row when it fits. */
    STRIP,
}

/**
 * How Controls fills the space it has, as agreed for each size: buttons only at two cells high; at 2 × 3 a night
 * card above four buttons (or six buttons, by choice); a separate full-width programme strip on taller remotes and from 4 × 3,
 * with the plan graph while a night runs. Buttons are at least 56dp tall and grow to fill the rest.
 */
internal data class ControlsLayout(val columns: Int, val rows: Int, val header: HeaderStyle, val card: NightCard,
    val headerDp: Float, val cardDp: Float, val tileDp: Float, val padding: Float = PADDING) {
    /** Truncate by identity, then balance short rows. An explicit Off slot wins when it fits. */
    fun arrange(buttons: List<String>, legacyRemote: Boolean = false): List<List<String>> {
        if (rows == 0) return emptyList()
        val capacity = columns * rows
        val ordered = (buttons + PRESET_OFF).distinct()
        val shown = when {
            legacyRemote && capacity >= 2 ->
                ordered.filter { it != PRESET_OFF && it != "LONG_HEAT" }.take(capacity - 2) + "LONG_HEAT" + PRESET_OFF
            ordered.indexOf(PRESET_OFF) >= capacity -> ordered.take(capacity - 1) + PRESET_OFF
            else -> ordered.take(capacity)
        }
        val rowCount = (shown.size + columns - 1) / columns
        var start = 0
        return List(rowCount) { index ->
            val left = rowCount - index
            val width = ((shown.size - start) + left - 1) / left
            shown.subList(start, start + width).also { start += width }
        }
    }

    companion object {
        const val PADDING = 12f
        const val NARROW_PADDING = 8f
        const val GAP = 6f
        const val TILE = 56f
        /** The least tile height that shows a detail line under the name. */
        const val DETAIL = 69f
        private const val HEADER = 56f

        /** The card's height, or 0 for none. */
        private fun cardHeight(card: NightCard, scale: Float) = when (card) {
            NightCard.NONE -> 0f
            NightCard.LINE -> maxOf(48f, 37f * scale)
            NightCard.TIMELINE -> 56f * scale
            NightCard.TWO -> 60f * scale
        }

        fun of(widthDp: Float, heightDp: Float, fontScale: Float, nightRunning: Boolean, presetCount: Int,
            sixButtons: Boolean = false, remote: Boolean = false): ControlsLayout {
            val scale = fontScale.coerceAtLeast(1f)
            val large = fontScale > 1.3f
            val cellsWide = when { widthDp >= 280f -> 4; widthDp >= 200f -> 3; else -> 2 }
            val tall = remote || heightDp >= 230f
            val header = when {
                cellsWide == 2 -> HeaderStyle.STACKED
                cellsWide == 3 && tall -> HeaderStyle.STRIP
                else -> HeaderStyle.WIDE
            }
            val wanted = when {
                remote && cellsWide == 3 && heightDp >= 265f && !large ->
                    if (nightRunning) NightCard.TIMELINE else NightCard.LINE
                !tall || cellsWide == 3 -> NightCard.NONE
                cellsWide == 2 -> if (sixButtons) NightCard.NONE else NightCard.TWO
                nightRunning -> NightCard.TIMELINE
                else -> NightCard.LINE
            }
            val columns = when {
                remote && large -> 2
                remote && widthDp >= 280f && heightDp >= 345f && presetCount >= 9 -> 4
                cellsWide == 4 -> if (large) 2 else 3
                else -> if (large) 1 else 2
            }
            val headerDp = when {
                remote && cellsWide == 3 && large && heightDp >= 240f -> 44f * scale
                remote -> maxOf(48f, 27f * scale)
                else -> HEADER * scale
            }
            val tile = if (remote) TILE else maxOf(TILE, 44f * fontScale)
            // Two cells wide, a narrower edge leaves each button room for its name.
            val padding = when {
                cellsWide == 2 -> NARROW_PADDING
                // Budget for a 48 dp header, one full programme strip and one 56 dp row at 4 × 3.
                remote && nightRunning && heightDp < 198f -> 10f
                else -> PADDING
            }
            fun space(card: NightCard) = heightDp - 2 * padding - headerDp - GAP -
                cardHeight(card, scale).let { if (it > 0f) it + GAP else 0f }
            fun fit(card: NightCard) = floor((space(card) + GAP) / (tile + GAP)).toInt().coerceAtLeast(0)
            // A card only shows with at least one row of buttons under it.
            val card = if (wanted != NightCard.NONE && fit(wanted) == 0) NightCard.NONE else wanted
            val rows = minOf(fit(card), (presetCount + columns) / columns)
            val tileDp = if (rows == 0) 0f else (space(card) - GAP * (rows - 1)) / rows
            return ControlsLayout(columns, rows, header, card, headerDp, cardHeight(card, scale), tileDp, padding)
        }
    }
}

@Composable
private fun FanRow(context: Context, report: DeviceStatus?, target: String?, generation: Long) {
    Row(GlanceModifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        for (delta in listOf(-1, 1)) {
            if (delta == 1) Spacer(GlanceModifier.width(ControlsLayout.GAP.dp))
            val label = context.getString(if (delta < 0) R.string.widget_fan_less else R.string.widget_fan_more)
            val enabled = target != null && report != null && report.isRunning && report.mode.usesFan &&
                report.fanStep + delta in 0..19
            val click = if (enabled) GlanceModifier.clickable(actionRunCallback<WidgetFanCallback>(actionParametersOf(
                WidgetActionCallback.TARGET to requireNotNull(target), WidgetFanCallback.GENERATION to generation,
                WidgetFanCallback.MODE to requireNotNull(report).mode.name, WidgetFanCallback.FROM to report.fanStep,
                WidgetFanCallback.DELTA to delta))) else GlanceModifier
            Box(GlanceModifier.defaultWeight().fillMaxHeight().cornerRadius(14.dp)
                .background(GlanceTheme.colors.surfaceVariant).then(click).semantics { contentDescription = label },
                contentAlignment = Alignment.Center) {
                Text(context.getString(if (delta < 0) R.string.widget_fan_minus else R.string.widget_fan_plus),
                    maxLines = 1, style = TextStyle(fontSize = 16.sp, color = GlanceTheme.colors.onSurface))
            }
        }
    }
}

/** No pages: the layout grows to show more of the person's presets, and Off is always there. */
class QuickControlsWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val repo = context.graph.repository
        provideContent {
            val baseSettings by repo.settings.collectAsState()
            val active by repo.activeNight.collectAsState()
            val profiles by repo.profiles.collectAsState()
            // Only a visible report change invalidates a live Glance session. The automation journal
            // also records packet timestamps, which must never drive a composition.
            val revision by context.graph.widgetPush.controlsVersion.collectAsState()
            val runtime by repo.runtime.collectAsState()
            val ownerStatus by context.graph.actions.status.collectAsState()
            val prefs = currentState<Preferences>()
            val settings = WidgetSkin.from(prefs[KEY_SKIN]).applyTo(baseSettings)
            val size = LocalSize.current
            val at = context.graph.now()
            key(ownerStatus, revision, profiles) {
                val remoteSize = WidgetBoard.remoteAt(size.width.value, size.height.value)
                val buttons = pinButtons(context, prefs, remoteSize)
                val link = widgetLink(context)
                val reading = widgetReading(context, active, link)
                val asleep = link != WidgetLinkState.AWAKE
                val scale = context.resources.configuration.fontScale.coerceAtLeast(1f)
                val board = WidgetBoard.measure(size.width.value, size.height.value, scale, active != null, asleep,
                    buttons, prefs[KEY_LAYOUT] == LAYOUT_SIX, legacy = prefs[KEY_ORDER] == null)
                val layout = board.layout
                val phaseHeight = board.phaseHeight
                val night = nightSummary(context, active, reading, runtime)
                fun controlFor(key: String) = widgetPreset(context, key)?.let { control(context, it, WidgetActionCallback.QUICK, id, prefs, active, reading, link) }
                // Asleep, the reconnect card takes the night card's place.
                val cardShown = layout.card != NightCard.NONE && (asleep || night != null)
                // Preserve a 48 dp touch target in short launcher placements before spending height on padding.
                val verticalPadding = minOf(layout.padding, ((size.height.value - 48f) / 2f).coerceAtLeast(0f))
                val availableHeight = size.height.value - 2 * verticalPadding
                GlanceTheme(colors = widgetColors(settings, at)) {
                    Column(GlanceModifier.fillMaxSize().background(widgetColor(settings, at) { if (asleep) Asleep.ground(it) else it.ground })
                        .cornerRadius(22.dp).padding(horizontal = layout.padding.dp, vertical = verticalPadding.dp)) {
                        if (layout.rows == 0) Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                            val wide = size.width.value >= 280f
                            if (asleep) AsleepHeader(context, link, short = !wide, stacked = !wide, prompt = wide, pill = false,
                                heightDp = availableHeight, modifier = GlanceModifier.defaultWeight(), settings = settings, at = at)
                            else Header(context, prefs, reading, active, layout.copy(header = HeaderStyle.STACKED), night,
                                GlanceModifier.defaultWeight(), settings, at)
                            Spacer(GlanceModifier.width(ControlsLayout.GAP.dp))
                            val offHeight = minOf(ControlsLayout.TILE, availableHeight)
                            controlFor(PRESET_OFF)?.let { Tile(context, it, ControlsLayout.TILE, offHeight,
                                GlanceModifier.width(ControlsLayout.TILE.dp).height(offHeight.dp), settings, at) }
                        } else {
                            if (asleep) AsleepHeader(context, link, short = size.width.value < 200f, stacked = false, prompt = false,
                                pill = layout.columns >= 3 && !cardShown, heightDp = layout.headerDp,
                                modifier = GlanceModifier.fillMaxWidth().height(layout.headerDp.dp), settings = settings, at = at)
                            else Header(context, prefs, reading, active, layout, night,
                                GlanceModifier.fillMaxWidth().height(layout.headerDp.dp), settings, at)
                            Spacer(GlanceModifier.height(ControlsLayout.GAP.dp))
                            if (cardShown) {
                                val extra = if (layout.card == NightCard.TIMELINE) phaseHeight else 0f
                                val cardModifier = GlanceModifier.fillMaxWidth().height((layout.cardDp + extra).dp)
                                if (asleep) ReconnectCard(context, layout.card, link, size.width.value - 2 * layout.padding, cardModifier, settings, at)
                                else if (night != null) NightCardView(context, layout.card, night, active, size.width.value - 2 * layout.padding,
                                    cardModifier, settings, at)
                                Spacer(GlanceModifier.height(ControlsLayout.GAP.dp))
                            }
                            if (phaseHeight > 0 && layout.card != NightCard.TIMELINE)
                                active?.let { StageLabel(context, it, size.width.value - 2 * layout.padding) }
                            if (remoteSize) {
                                FanRow(context, reading.fresh.takeIf { !asleep && active?.trackingManual != false },
                                    settings.deviceId(), runtime.generation)
                                Spacer(GlanceModifier.height(ControlsLayout.GAP.dp))
                            }
                            val rows = board.rows
                            // Without a night to show, the card's space goes to the buttons.
                            val tileHeight = layout.tileDp + if (layout.card != NightCard.NONE && !cardShown)
                                (layout.cardDp + ControlsLayout.GAP) / rows.size else 0f
                            Column(GlanceModifier.fillMaxWidth().defaultWeight()) {
                                rows.forEachIndexed { index, row ->
                                    if (index > 0) Spacer(GlanceModifier.height(ControlsLayout.GAP.dp))
                                    val tileWidth = (size.width.value - 2 * layout.padding - ControlsLayout.GAP * (row.size - 1)) / row.size
                                    Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                                        row.forEachIndexed { column, key ->
                                            if (column > 0) Spacer(GlanceModifier.width(ControlsLayout.GAP.dp))
                                            val control = controlFor(key)
                                            if (control == null) Spacer(GlanceModifier.defaultWeight().fillMaxHeight())
                                            else Tile(context, control, tileWidth, tileHeight,
                                                GlanceModifier.defaultWeight().fillMaxHeight(), settings, at)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    companion object {
        /** Versioned independently of legacy presets, so a resize never writes the truncated subset. */
        val KEY_ORDER = stringPreferencesKey("widget_button_order")
        val KEY_SKIN = stringPreferencesKey("widget_skin")
        /** Legacy list excludes Off. */
        val KEY_PRESETS = stringPreferencesKey("widget_presets")
        /** The 2 × 3 layout: [LAYOUT_NIGHT] (the default) or [LAYOUT_SIX]. */
        val KEY_LAYOUT = stringPreferencesKey("widget_layout")
        const val LAYOUT_NIGHT = "night"
        const val LAYOUT_SIX = "six"
    }
}

abstract class NocturneWidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        context.graph.widgetPush.placementChanged()
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        context.graph.widgetPush.placementChanged()
    }

    override fun onUpdate(context: Context, appWidgetManager: android.appwidget.AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        val push = context.graph.widgetPush
        val pins = push.pins.value
        if (if (this is QuickControlsReceiver) !pins.controls else !pins.singles) push.placementChanged()
        WidgetMetrics.requestedByAndroid(context, appWidgetIds.size)
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: android.appwidget.AppWidgetManager,
        appWidgetId: Int, newOptions: android.os.Bundle) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        WidgetMetrics.requestedByAndroid(context, 1)
    }
}

class QuickControlsReceiver : NocturneWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickControlsWidget()
}

/** The preset tile chosen when it was placed, or the legacy single-action command for older placements. */
internal fun tileAction(context: Context, prefs: Preferences): WidgetAction {
    prefs[SingleActionWidget.KEY_PRESET]?.let { key ->
        widgetPreset(context, key)?.let { return it }
        if (key.startsWith(PROFILE_PREFIX)) {
            return WidgetAction(context.getString(R.string.feature_deleted_profile), command = null, key = key)
        }
        if (key.startsWith(CUSTOM_PRESET_PREFIX)) {
            return WidgetAction(context.getString(R.string.widget_preset_unavailable), command = null, key = key)
        }
    }
    val command = prefs[SingleActionWidget.KEY_COMMAND]?.let { runCatching { Command.valueOf(it) }.getOrNull() } ?: Command.START_NIGHT
    return configuredWidgetAction(context, command,
        prefs[SingleActionWidget.KEY_LABEL] ?: context.getString(R.string.feature_start_tonight), prefs[SingleActionWidget.KEY_PROFILE])
}

/** A one-cell preset tile: the whole tile is the button. */
class SingleActionWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact
    override suspend fun onDelete(context: Context, glanceId: GlanceId) {
        runCatching { androidx.glance.appwidget.GlanceAppWidgetManager(context).getAppWidgetId(glanceId) }
            .getOrNull()?.let { context.graph.widgetPush.forgetTile(it) }
        super.onDelete(context, glanceId)
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val publisher = context.graph.widgetPush
        val tile = runCatching { androidx.glance.appwidget.GlanceAppWidgetManager(context).getAppWidgetId(id) }
            .getOrNull()?.takeIf { it > 0 }?.let(publisher::tile)
        val repo = context.graph.repository
        provideContent {
            val baseSettings by repo.settings.collectAsState()
            val active by repo.activeNight.collectAsState()
            val revision by (tile?.version ?: publisher.actionVersion).collectAsState()
            val profiles by repo.profiles.collectAsState()
            val runtime by repo.runtime.collectAsState()
            val ownerStatus by context.graph.actions.status.collectAsState()
            val prefs = currentState<Preferences>()
            val settings = WidgetSkin.from(prefs[QuickControlsWidget.KEY_SKIN]).applyTo(baseSettings)
            val size = LocalSize.current
            val at = context.graph.now()
            // Read every value so a running widget redraws when it changes (see QuickControlsWidget).
            key(ownerStatus, revision, profiles, runtime) {
                val link = widgetLink(context)
                val reading = widgetReading(context, active, link)
                val action = tileAction(context, prefs)
                val control = control(context, action, WidgetActionCallback.SINGLE, id, prefs, active, reading, link)
                androidx.compose.runtime.SideEffect {
                    tile?.indicator = when {
                        control.sending -> null
                        action.command == Command.OFF -> Mode.STANDBY
                        else -> action.preset?.mode
                    }
                }
                val large = context.resources.configuration.fontScale > 1.3f
                val level = if (control.running || control.sending) TintLevel.ON else TintLevel.TILE
                val tint = widgetColor(settings, at) { control.face(it, level) }
                val glyph = widgetColor(settings, at) { control.glyph(it, level) }
                val stripe = widgetColor(settings, at, control.stripe)
                val words = 21f * context.resources.configuration.fontScale
                val showIcon = !large && size.height.value - 16f >= 20f + 2 * words
                // A one-cell tile keeps the detail whole: the full line, else just its temperature or Boost's total time.
                val detail = listOfNotNull(control.detail, control.short,
                    if (control.action.command == Command.BOOST) Format.duration(settings.boostMinutes, Format.Words { res, args -> context.getString(res, *args) }) else null)
                    .firstOrNull { labelWidthDp(context, it, bold = false) <= size.width.value - 20f } ?: control.detail
                val showDetail = detail != null && size.height.value - 16f >= 2 * words || control.sending
                GlanceTheme(colors = widgetColors(settings, at)) {
                    Row(GlanceModifier.fillMaxSize().cornerRadius(22.dp).background(widgetColor(settings, at) { if (control.moon) Asleep.ground(it) else it.ground })
                        .clickable(control.click).semantics { contentDescription = control.description }) {
                        Row(GlanceModifier.fillMaxSize().background(tint)) {
                            Box(GlanceModifier.width(4.dp).fillMaxHeight().background(stripe)) { }
                            Column(GlanceModifier.defaultWeight().fillMaxHeight().padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                if (showIcon) Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Image(ImageProvider(control.icon), null, GlanceModifier.size(20.dp),
                                        colorFilter = ColorFilter.tint(glyph))
                                    Spacer(GlanceModifier.defaultWeight())
                                    if (control.moon) Image(ImageProvider(R.drawable.ic_nc_moon), null, GlanceModifier.size(16.dp),
                                        colorFilter = ColorFilter.tint(widgetColor(settings, at) { if (control.asleep) it.ink3 else it.ink2 }))
                                    else if (control.running || control.sending) Dot(if (control.sending) widgetColor(settings, at) {
                                        it.visible(it.warn, control.face(it, level))
                                    } else glyph)
                                }
                                Text(if (labelWidthDp(context, control.action.label) <= size.width.value - 20f) control.action.label
                                    else control.brief, maxLines = 1,
                                    style = TextStyle(color = if (control.asleep) GlanceTheme.colors.onSurfaceVariant else GlanceTheme.colors.onSurface,
                                        fontSize = 16.sp, fontWeight = FontWeight.Bold))
                                if (showDetail) Text(if (control.sending) context.getString(R.string.widget_tile_sending) else detail.orEmpty(),
                                    maxLines = 1, style = TextStyle(fontSize = 16.sp, color = if (control.sending)
                                        widgetColor(settings, at) { it.readableText(it.warn, control.face(it, level)) }
                                        else GlanceTheme.colors.onSurfaceVariant))
                            }
                        }
                    }
                }
            }
        }
    }
    companion object {
        val KEY_PRESET = stringPreferencesKey("preset")
        val KEY_COMMAND = stringPreferencesKey("command")
        val KEY_LABEL = stringPreferencesKey("label")
        val KEY_PROFILE = stringPreferencesKey("profile")
    }
}

class SingleActionReceiver : NocturneWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SingleActionWidget()
}
