package io.github.willzy12h.nocturne.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.MutableState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.night.ConnectingCommand
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.Limits
import io.github.willzy12h.nocturne.core.store.QuickDefaults
import io.github.willzy12h.nocturne.night.NightActions.Command
import io.github.willzy12h.nocturne.night.boostDescription
import java.time.Duration
import java.time.ZonedDateTime

/** The design's boost stripe (`--boost`); no palette token carries it. */
internal val BoostColor = Color(0xFFFF6FA0)

/** The design's `.lbl`: 12, bold, uppercase, ink2. */
@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) = Text(text.uppercase(), modifier,
    color = paletteTokens.ink2, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = .6.sp)

/** A text link in the accent colour (600, 12), with a 48 dp touch target. */
@Composable
internal fun AccentLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: Int? = null,
    enabled: Boolean = true, fontSize: TextUnit = 12.sp) {
    Row(modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).nocturneFocusRing().clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 4.dp)
        .alpha(if (enabled) 1f else .4f),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        icon?.let { Icon(painterResource(it), null, Modifier.size(12.dp), tint = paletteTokens.accent) }
        Text(text, color = if (paletteTokens.dark) paletteTokens.accent else paletteTokens.ink2, fontSize = fontSize, fontWeight = FontWeight.SemiBold)
    }
}

/** Tonight opens the device report here. The report also exposes the demo exit action. */
@Composable
internal fun StatusLine(model: AppViewModel, onReport: (() -> Unit)? = null) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val state by model.linkState.collectAsStateWithLifecycle()
    val status by model.status.collectAsStateWithLifecycle()
    val live by model.hasLiveStatus.collectAsStateWithLifecycle()
    val recent by model.readingFresh.collectAsStateWithLifecycle()
    val bluetoothOff by model.bluetoothOff.collectAsStateWithLifecycle()
    val released by model.graph.sessions.released.collectAsStateWithLifecycle()
    val selectedName by model.selectedBedJetName.collectAsStateWithLifecycle()
    val tokens = paletteTokens
    val connection = headerConnection(settings.demoMode, settings.targetDevice != null, released,
        bluetoothOff, state, status != null && remoteReportIsCurrent(state, live, settings.demoMode, recent, released, bluetoothOff))
    val name = when {
        settings.demoMode -> stringResource(R.string.status_demo_device)
        settings.targetDevice == null -> stringResource(R.string.status_no_device)
        else -> selectedName ?: DeviceId.address(settings.targetDevice!!) ?: stringResource(R.string.settings_bedjet)
    }
    val connectionText = when {
        connection == HeaderConnection.DEMO -> stringResource(R.string.parity_status_demo)
        connection == HeaderConnection.BLUETOOTH_OFF -> stringResource(R.string.status_bluetooth_off)
        else -> stringResource(R.string.parity_status_line, name, stringResource(when (connection) {
            HeaderConnection.CONNECTED -> R.string.parity_status_connected
            HeaderConnection.CONNECTING -> R.string.parity_status_connecting
            else -> R.string.parity_status_offline
        }))
    }
    val dot = connectionSymbolColour(connection, tokens)
    val description = stringResource(R.string.uat_connection_description, name, stringResource(connection.text))
    val text = connectionText
    val stackActions = LocalConfiguration.current.fontScale >= 1.5f
    val actions: @Composable () -> Unit = {
        if (settings.demoMode) AccentLink(stringResource(R.string.gpt12_exit_demo), model::exitDemo)
    }
    Column(Modifier.fillMaxWidth().testTag("status-header")) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Dot(dot, Modifier.testTag("status-symbol-${connection.name}"), sizeDp = 8)
            Box(Modifier.weight(1f)) {
                Text(text, Modifier.then(if (onReport == null) Modifier else Modifier
                    .nocturneFocusRing().clickable(role = androidx.compose.ui.semantics.Role.Button,
                        onClickLabel = stringResource(R.string.remote_device_report), onClick = onReport))
                    .testTag("status-connection").semantics { contentDescription = if (settings.demoMode) text else description },
                    color = tokens.ink2, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
            if (!stackActions) actions()
        }
        if (stackActions && settings.demoMode) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically) { actions() }
        }
    }
}

/** "Cool 20° → 24°": the Middle's mode and its first and last temperatures. */
@Composable
internal fun planSummary(plan: Plan, fahrenheit: Boolean): String? {
    val steps = plan.steps.filter { it.block == Block.MIDDLE }.ifEmpty { plan.steps }
    val first = steps.firstOrNull() ?: return null
    val name = modeName(first.step.mode)
    if (!first.step.mode.usesTemperature) return name
    val from = tempText(first.step.temperature, fahrenheit)
    val to = tempText(steps.last().step.temperature, fahrenheit)
    return if (from == to) stringResource(R.string.parity_summary_single, name, from)
        else stringResource(R.string.parity_summary_range, name, from, to)
}

internal fun modeIcon(mode: Mode): Int = when (mode) {
    Mode.TURBO -> R.drawable.ic_nc_turbo
    Mode.HEAT -> R.drawable.ic_nc_heat
    Mode.EXTENDED_HEAT -> R.drawable.ic_nc_long_heat
    Mode.COOL -> R.drawable.ic_nc_cool
    Mode.DRY -> R.drawable.ic_nc_dry
    else -> R.drawable.ic_nc_off
}

/** The preset the person tapped, shown as "Heat… / Sending" until the BedJet has taken the command. */
@Composable
internal fun canRequestBedJet(model: AppViewModel): Boolean {
    val settings by model.settings.collectAsStateWithLifecycle()
    val link by model.linkState.collectAsStateWithLifecycle()
    val off by model.bluetoothOff.collectAsStateWithLifecycle()
    val released by model.graph.sessions.released.collectAsStateWithLifecycle()
    return settings.deviceId() != null && !off && !released &&
        link != io.github.willzy12h.nocturne.core.link.LinkState.UNAUTHORIZED &&
        link != io.github.willzy12h.nocturne.core.link.LinkState.BLUETOOTH_OFF
}

@Composable
internal fun ConnectionActionStatus(model: AppViewModel, modifier: Modifier, inline: Boolean = false) {
    val active by model.connectingCommand.collectAsStateWithLifecycle()
    val tap = active ?: return
    val phase by tap.phase.collectAsStateWithLifecycle()
    // Progress belongs in the controls, not in the Scaffold padding.
    // Replacement still needs explicit consent even if the user changed tabs.
    if (inline && phase != ConnectingCommand.Phase.REPLACE) return
    val label = when (phase) {
        ConnectingCommand.Phase.CONNECTING -> if (tap.startsNight) stringResource(R.string.tonight_running_connecting_start)
            else stringResource(R.string.runtime_connecting_action, tap.label)
        ConnectingCommand.Phase.REPLACE -> stringResource(R.string.runtime_replace_live_action, tap.label)
        ConnectingCommand.Phase.SENDING -> stringResource(R.string.runtime_sending_action, tap.label)
        ConnectingCommand.Phase.CANCELLED -> return
    }
    if (inline) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { tap.cancelWaiting() }, title = { Text(label) },
            confirmButton = { TextButton(onClick = tap::replace) { Text(stringResource(R.string.runtime_replace_live_button)) } },
            dismissButton = { TextButton(onClick = { tap.cancelWaiting() }) { Text(stringResource(android.R.string.cancel)) } },
        )
        return
    }
    Column(modifier.fillMaxWidth().testTag("connecting-command")) {
        Text(label, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = paletteTokens.ink)
        Row {
            if (phase == ConnectingCommand.Phase.REPLACE)
                TextButton(onClick = tap::replace) { Text(stringResource(R.string.runtime_replace_live_button)) }
            if (phase != ConnectingCommand.Phase.SENDING)
                TextButton(onClick = { tap.cancelWaiting() }) {
                    Text(stringResource(if (tap.startsNight) R.string.tonight_running_cancel_start else android.R.string.cancel))
                }
        }
    }
}

/** The preset awaiting a response from the BedJet. */
internal class PresetSending(val key: String, val title: String, val color: Color)

/** Each marker belongs to its submitted command, including time waiting in the existing owner's queue. */
@Composable
internal fun rememberPresetSending(): MutableState<PresetSending?> = remember { mutableStateOf(null) }

private fun MutableState<PresetSending?>.submit(marker: PresetSending, action: (() -> Unit) -> Unit) {
    value = marker
    action { if (value === marker) value = null }
}

/** The design's `.tile .pd`: a small amber dot that pulses while a command is on its way. */
@Composable
private fun SendingDot(tag: String) {
    val alpha = if (rememberMotionAllowed()) rememberInfiniteTransition(label = "pd").animateFloat(1f, .35f,
        infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "pd").value else 1f
    Box(Modifier.testTag(tag).alpha(alpha)) { Dot(paletteTokens.warn, sizeDp = 7) }
}

/** One `.tile`: stripe, icon and name on one line, the detail below. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PresetTile(stripe: Color, icon: Int, title: String, detail: String?, active: Boolean, enabled: Boolean,
    description: String, tag: String, modifier: Modifier, sending: Boolean = false, onLongClick: (() -> Unit)? = null,
    longClickLabel: String? = null, onClick: () -> Unit) {
    val tokens = paletteTokens
    val base = if (tokens.dark) tokens.ground else tokens.surface
    val iconInk = tokens.visible(stripe, stripe.copy(alpha = if (active) .27f else .20f).compositeOver(base))
    val click = if (onLongClick == null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        else Modifier.combinedClickable(role = Role.Button, onLongClickLabel = longClickLabel,
            onClick = { if (enabled) onClick() }, onLongClick = onLongClick)
            .then(if (enabled) Modifier else Modifier.semantics { disabled() })
    Column(modifier.heightIn(min = 84.dp).alpha(if (enabled) 1f else .5f)
        .modeTileSurface(tokens, stripe, active, RoundedCornerShape(14.dp)).nocturneFocusRing(14.dp, inside = true).then(click).testTag(tag)
        .semantics { contentDescription = description }.padding(horizontal = 5.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = iconInk)
            if (sending) SendingDot(tag.replace("quick-mode-", "quick-sending-"))
            else if (active) ActiveIndicator(iconInk, true,
                Modifier.testTag(tag.replace("quick-mode-", "quick-active-")), sizeDp = 7)
        }
        Text(if (sending) "$title…" else title, Modifier.fillMaxWidth(), color = tokens.ink, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelLarge)
        val subtitle = if (sending) stringResource(R.string.parity_waiting_bedjet) else detail
        if (subtitle != null) Text(subtitle, Modifier.fillMaxWidth(), color = tokens.ink2, textAlign = TextAlign.Center,
            style = MaterialTheme.typography.labelSmall)
    }
}

/** The design's QUICK PRESETS: three columns of Turbo, Heat, Cool, Dry, Boost and Off. */
@Composable
internal fun QuickPresets(model: AppViewModel, guard: NightGuard, sending: MutableState<PresetSending?>, onEdit: () -> Unit,
    onEditPreset: (Mode) -> Unit = {}, onEditBoost: () -> Unit = {}, title: String = stringResource(R.string.parity_quick_presets)) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val config = LocalConfiguration.current
    val columns = if (config.fontScale >= 1.5f || config.screenWidthDp < 360) 2 else 3
    val canControl = canRequestBedJet(model)
    val evidence = quickEvidence(model)
    val tokens = paletteTokens
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(tokens.surface).border(1.dp, tokens.outline, shape)
        .padding(12.dp).testTag("quick-controls"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = tokens.ink)
            AccentLink(stringResource(R.string.action_edit), onEdit, Modifier.testTag("quick-edit-all"), icon = R.drawable.ic_nc_edit)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Mode.TURBO, Mode.HEAT, Mode.COOL, Mode.DRY, null, Mode.STANDBY, Mode.EXTENDED_HEAT).chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { QuickPresetTile(model, guard, it, evidence, canControl, sending, Modifier.weight(1f), onEditPreset, onEditBoost) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (QuickDefaults.modes.any { !QuickDefaults.valid(QuickDefaults.resolve(settings, it)) })
            Text(stringResource(R.string.uat_quick_invalid), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface)
    }
}

/** One preset; null is Boost. */
@Composable
private fun QuickPresetTile(model: AppViewModel, guard: NightGuard, mode: Mode?, evidence: DeviceStatus?, canControl: Boolean,
    sending: MutableState<PresetSending?>, modifier: Modifier, onEditPreset: (Mode) -> Unit, onEditBoost: () -> Unit) {
    val context = LocalContext.current
    val settings by model.settings.collectAsStateWithLifecycle()
    val tokens = paletteTokens
    val status by model.status.collectAsStateWithLifecycle()
    val link by model.linkState.collectAsStateWithLifecycle()
    val night by model.activeNight.collectAsStateWithLifecycle()
    val runtime by model.runtime.collectAsStateWithLifecycle()
    val owner by model.commandBusy.collectAsStateWithLifecycle()
    when (mode) {
        null -> {
            val profiles by model.profiles.collectAsStateWithLifecycle()
            val limits = settings.resolveProfile(profiles, model.now())?.limits ?: io.github.willzy12h.nocturne.core.plan.ProfileLimits()
            val startBoost = stringResource(R.string.guard_start_boost)
            // Boost is Turbo for the unit's ten-minute limit, then Heat for the person's chosen minutes.
            val heat = settings.boostMinutes - io.github.willzy12h.nocturne.core.protocol.Limits.TURBO_MINUTES
            PresetTile(tokens.modeTileInk(null), R.drawable.ic_nc_ramp, stringResource(R.string.shortcut_boost),
                if (heat > 0) stringResource(R.string.boost_tile_detail, heat) else stringResource(R.string.boost_tile_turbo_only),
                evidence != null && owner.runningLabel == null && owner.queuedCount == 0 && reportedQuickAction(
                    status, link, settings, night, runtime.slotWrite, limits) == Command.BOOST, canControl,
                boostDescription(context, settings.boostMinutes), "quick-mode-BOOST", modifier,
                sending.value?.key == "BOOST", onLongClick = onEditBoost,
                longClickLabel = stringResource(R.string.uat_quick_edit, stringResource(R.string.shortcut_boost))) {
                val captured = model.quickAction(Command.BOOST)
                val title = context.getString(R.string.shortcut_boost)
                guard.confirm(startBoost, captured.temporary) {
                    sending.submit(PresetSending("BOOST", title, BoostColor)) { finished -> model.runCaptured(captured.end, finished) }
                }
            }
        }
        Mode.STANDBY -> {
            val label = stringResource(Format.modeNameRes(Mode.STANDBY))
            PresetTile(tokens.modeTileInk(Mode.STANDBY), R.drawable.ic_nc_off, label, null, evidence?.mode == Mode.STANDBY, canControl,
                label, "quick-mode-${Mode.STANDBY.name}", modifier, sending.value?.key == Mode.STANDBY.name) {
                guard.confirm(context.getString(R.string.guard_turn_off)) {
                    sending.submit(PresetSending(Mode.STANDBY.name, label, tokens.off)) { finished -> model.run(Command.OFF, onFinished = finished) }
                }
            }
        }
        else -> {
            val preset = QuickDefaults.resolve(settings, mode)
            val valid = QuickDefaults.valid(preset)
            val label = stringResource(Format.modeNameRes(mode))
            val detail = preset.takeIf { valid }?.let {
                // The BedJet's longest run, 11 h 59 min, reads as 12 h so it fits the tile.
                val duration = durationText(if (it.minutes == Limits.MAX_STEP_MINUTES) spokenMaximum(it.minutes) else it.minutes)
                if (it.mode.usesTemperature) stringResource(R.string.quick_tile_detail, tempText(it.temperature, settings.fahrenheit), duration)
                else duration
            }
            PresetTile(tokens.modeTileInk(mode), modeIcon(mode), label, detail, quickMatches(evidence, preset),
                canControl, if (valid) presetDetail(context, preset, settings.fahrenheit) else stringResource(R.string.uat_quick_invalid),
                "quick-mode-${mode.name}", modifier, sending.value?.key == mode.name,
                // UX-07: holding a tile opens its editor and never sends anything to the BedJet.
                onLongClick = { onEditPreset(mode) }, longClickLabel = stringResource(R.string.uat_quick_edit, label)) {
                val captured = captureModeQuick(model, preset)
                val color = tokens.stepColor(mode, preset.temperature)
                guard.confirm(context.getString(R.string.guard_switch_to, label), captured.temporary) {
                    sending.submit(PresetSending(mode.name, label, color)) { finished -> model.runCaptured(captured.end, finished) }
                }
            }
        }
    }
}
