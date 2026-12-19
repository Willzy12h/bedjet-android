package io.github.willzy12h.nocturne.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.store.Palette
import io.github.willzy12h.nocturne.core.store.Settings
import kotlinx.coroutines.delay

internal enum class WakeBattery { AVAILABLE, LOW, UNKNOWN }

internal fun wakeBattery(level: Int, scale: Int, plugged: Int): WakeBattery = when {
    plugged > 0 -> WakeBattery.AVAILABLE
    plugged < 0 || scale < 1 || level !in 0..scale -> WakeBattery.UNKNOWN
    level * 5L <= scale -> WakeBattery.LOW
    else -> WakeBattery.AVAILABLE
}

private val bedsideInk = Color(0xFFE3BCA6)
private val bedsideMuted = Color(0xFFC59F8A)

/** Hide the bars in place. The first tap on either bar must only wake it. */
@Stable
internal class BedsideChrome {
    var open by mutableStateOf(false)
    var reveal by mutableStateOf<(() -> Unit)?>(null)

    @Composable
    fun Bar(content: @Composable () -> Unit) {
        val wake = reveal
        val palette = if (open) Palette.MIDNIGHT_INK else LocalRenderedPalette.current
        val opacity by bedsideOpacity(wake != null)
        Box(Modifier.fillMaxWidth().background(if (open) Color.Black else Color.Transparent)) {
            CompositionLocalProvider(LocalRenderedPalette provides palette) {
                val veil = if (wake != null) Modifier.clearAndSetSemantics { } else Modifier
                Box(veil.alpha(opacity)) { content() }
            }
            if (wake != null) Box(Modifier.matchParentSize().clickable(
                role = Role.Button, onClickLabel = stringResource(R.string.motion_reveal), onClick = wake))
        }
    }
}

@Composable
private fun bedsideOpacity(resting: Boolean) = animateFloatAsState(if (resting) 0f else 1f,
    animationSpec = if (LocalMotion.current != true) snap() else tween(if (resting) 190 else 75), label = "bedside")

@Composable
private fun BedsideWake(visible: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    var battery by remember { mutableStateOf(WakeBattery.UNKNOWN) }
    // A new visit, a rotation or a return from the background always requires a fresh opt-in.
    var requested by remember(visible) { mutableStateOf(false) }
    DisposableEffect(context, visible) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != Intent.ACTION_BATTERY_CHANGED) return
                battery = wakeBattery(intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1),
                    intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1), intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1))
                if (battery != WakeBattery.AVAILABLE) requested = false
            }
        }
        if (visible) {
            val initial = ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED)
            initial?.let { receiver.onReceive(context, it) }
        }
        onDispose { if (visible) context.unregisterReceiver(receiver) }
    }
    val allowed = visible && battery == WakeBattery.AVAILABLE
    val active = allowed && requested
    DisposableEffect(view, active) {
        val previous = view.keepScreenOn
        if (active) view.keepScreenOn = true
        onDispose { if (active) view.keepScreenOn = previous }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(Color(0xFF211915), RoundedCornerShape(24.dp))
        .testTag("bedside-awake").nocturneFocusRing(24.dp)
        .toggleable(value = active, enabled = allowed, role = Role.Switch) { requested = it }
        .padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.motion_keep_awake), Modifier.weight(1f), color = bedsideInk,
            style = MaterialTheme.typography.labelLarge)
        val state = if (active) bedsideInk else Color(0xFF443229)
        Box(Modifier.widthIn(min = 56.dp * LocalDensity.current.fontScale)
            .background(motionTint(state), RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 3.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(if (active) R.string.motion_on else R.string.motion_off),
                color = if (active) Color.Black else bedsideInk, style = MaterialTheme.typography.labelLarge)
        }
    }
    Text(stringResource(when (battery) {
        WakeBattery.AVAILABLE -> R.string.motion_battery
        WakeBattery.LOW -> R.string.motion_low_battery
        WakeBattery.UNKNOWN -> R.string.motion_battery_unknown
    }), style = MaterialTheme.typography.bodySmall, color = bedsideMuted)
}

@Composable
internal fun BedsideView(model: AppViewModel, settings: Settings, device: String, status: DeviceStatus?,
    night: ActiveNight?, enabled: Boolean, canRequest: Boolean, off: () -> Unit, exit: () -> Unit,
    chrome: BedsideChrome, reconnect: (() -> Unit)?, modifier: Modifier = Modifier) {
    val foreground = rememberScreenInteractive()
    val context = LocalContext.current
    val access = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var exploring by remember(access) { mutableStateOf(access?.isTouchExplorationEnabled == true) }
    DisposableEffect(access) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { exploring = it }
        access?.addTouchExplorationStateChangeListener(listener)
        onDispose { access?.removeTouchExplorationStateChangeListener(listener) }
    }
    var clockInView by remember { mutableStateOf(false) }
    var readingInView by remember { mutableStateOf(false) }
    var interacting by remember { mutableStateOf(false) }
    var touched by remember { mutableIntStateOf(0) }
    val canRest = foreground && LocalMotion.current == true && !exploring &&
        LocalInputModeManager.current.inputMode != InputMode.Keyboard && enabled &&
        status != null && clockInView && readingInView
    var resting by remember(canRest) { mutableStateOf(false) }
    fun show() { resting = false; touched++ }
    LaunchedEffect(touched, interacting, canRest) {
        if (canRest && !interacting) {
            delay(5000)
            resting = true
        }
    }
    DisposableEffect(chrome) {
        chrome.open = true
        onDispose { chrome.open = false; chrome.reveal = null }
    }
    DisposableEffect(chrome, resting) {
        chrome.reveal = if (resting) ::show else null
        onDispose { chrome.reveal = null }
    }
    val opacity by bedsideOpacity(resting)
    var now by remember { mutableStateOf(model.now()) }
    LaunchedEffect(foreground) {
        while (foreground) {
            now = model.now()
            delay(1000L * (60 - now.second) - now.nano / 1_000_000L)
        }
    }
    BackHandler(onBack = exit)
    val live = status?.takeIf { it.isRunning }
    val display = when {
        status == null -> stringResource(R.string.motion_unavailable)
        live == null -> stringResource(R.string.shortcut_off)
        else -> listOfNotNull(modeName(live.mode),
            tempText(live.targetTemperature, settings.fahrenheit).takeIf { live.mode.usesTemperature },
            stringResource(R.string.motion_bed_fan, live.fanPercent).takeIf { live.mode.usesFan }).joinToString(" · ")
    }
    val time = when {
        night != null && !night.trackingManual -> stringResource(R.string.motion_off_scheduled, Format.clock(night.endsAt))
        live != null && live.remainingSeconds > 0 -> stringResource(R.string.motion_bed_off,
            Format.clock(model.now().plusSeconds(live.remainingSeconds.toLong())),
            durationText((live.remainingSeconds + 59) / 60))
        else -> null
    }
    NocturneTheme(settings, now, dark = true, paletteOverride = Palette.MIDNIGHT_INK) {
        BoxWithConstraints(modifier.fillMaxSize().background(Color.Black).testTag("bedside-view")) {
            val large = LocalDensity.current.fontScale > 1.25f
            val wide = maxWidth >= 535.dp && maxWidth > maxHeight && !large
            val clockSize = when {
                large -> 32.sp
                wide -> 46.sp
                maxWidth < 350.dp -> 56.sp
                else -> 68.sp
            }
            val veil = if (resting) Modifier.clearAndSetSemantics { } else Modifier
            @Composable fun Summary() {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(Modifier.fillMaxWidth().then(veil).alpha(opacity), verticalAlignment = Alignment.CenterVertically) {
                        Text(model.bedJetName() ?: stringResource(R.string.remote_title), Modifier.weight(1f),
                            color = bedsideMuted, style = MaterialTheme.typography.labelLarge)
                        NocturneTextButton(onClick = exit, enabled = !resting,
                            modifier = Modifier.testTag("bedside-close"),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF503C32)),
                            colors = ButtonDefaults.textButtonColors(containerColor = Color(0xFF211915))) {
                            Text(stringResource(R.string.motion_full), color = bedsideInk)
                        }
                    }
                    Text(Format.clock(now), Modifier.testTag("bedside-clock").onGloballyPositioned {
                        clockInView = it.boundsInRoot().height + 1f >= it.size.height
                    }, color = bedsideInk,
                        style = MaterialTheme.typography.displayLarge.copy(fontSize = clockSize,
                            lineHeight = clockSize * 1.12f, fontFeatureSettings = "tnum"))
                    Text(display, Modifier.testTag("bedside-current").onGloballyPositioned {
                        readingInView = it.boundsInRoot().height + 1f >= it.size.height
                    }, style = MaterialTheme.typography.titleMedium, color = bedsideInk)
                    if (time != null) Text(time, color = bedsideMuted, style = MaterialTheme.typography.bodyMedium)
                }
            }
            @Composable fun Controls() {
                Column(Modifier.fillMaxWidth().then(veil).alpha(opacity),
                    verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    if (night != null && !night.trackingManual)
                        Text(stringResource(R.string.motion_bed_programme), color = bedsideMuted)
                    else if (live?.mode?.usesFan == true) CompositionLocalProvider(LocalContentColor provides bedsideMuted) {
                        RemoteLevel(model, live, device, night?.identity, settings.fahrenheit,
                            false, 5..100, enabled && !resting, true, bedsideInk, bedside = true, onInteraction = ::show)
                    }
                    BedsideWake(foreground)
                }
            }
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Box(Modifier.fillMaxWidth().weight(1f).pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        interacting = true
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                        } while (event.changes.any { it.pressed })
                        interacting = false
                        touched++
                    }
                }) {
                    if (wide) Row(Modifier.fillMaxSize().testTag("bedside-landscape"),
                        horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Summary() }
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Controls() }
                    } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                        .testTag("bedside-portrait"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Summary()
                        Controls()
                    }
                    if (resting) Box(Modifier.matchParentSize().testTag("bedside-reveal")
                        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.motion_reveal), onClick = ::show))
                }
                if (reconnect != null) NocturneOutlinedButton(onClick = reconnect,
                    modifier = Modifier.fillMaxWidth().testTag("bedside-reconnect")) {
                    Text(stringResource(R.string.widget_reconnect), color = bedsideInk)
                }
                NocturneButton(onClick = off, enabled = canRequest, modifier = Modifier.fillMaxWidth()
                    .heightIn(min = 56.dp).testTag("bedside-off"),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF382225), contentColor = Color(0xFFFFDBCB))) {
                    Text(stringResource(R.string.motion_turn_off))
                }
            }
        }
    }
}
