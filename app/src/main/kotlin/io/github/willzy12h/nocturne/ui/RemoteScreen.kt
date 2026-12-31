package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.sp
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.night.ConnectingCommand
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.LinkState
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.remoteTemperatureRange
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.core.store.manualFor
import io.github.willzy12h.nocturne.core.store.rememberManual
import io.github.willzy12h.nocturne.core.store.ManualControls
import io.github.willzy12h.nocturne.core.store.ActionPreset
import io.github.willzy12h.nocturne.core.store.QuickDefaults
import io.github.willzy12h.nocturne.night.NightActions.Command

private val REMOTE_MODES = listOf(Mode.TURBO, Mode.HEAT, Mode.EXTENDED_HEAT, Mode.COOL, Mode.DRY, Mode.STANDBY)

internal fun PaletteTokens.modeColor(mode: Mode): Color = when (mode) {
    Mode.STANDBY, Mode.WAIT -> off
    else -> stepColor(mode, mode.temperatureRange.last)
}

@Composable
internal fun rememberIdleCoolDraft(device: String?): IdleCoolDraft {
    // Save only unsent values, never a command, approval or live timer. Check the owner on restore too.
    return rememberSaveable(device, saver = listSaver(
        save = { state: IdleCoolDraft ->
            (state.edit ?: state.reference)?.let { listOf(device.orEmpty(), it.temperature, it.fanPercent,
                it.minutes, state.timerOpen, state.edit == null) } ?: emptyList()
        },
        restore = { fields ->
            if (device == null || fields.size < 5 || fields[0] != device) null else {
                val preset = ActionPreset(Mode.COOL, fields[1] as Int, fields[2] as Int, fields[3] as Int)
                if (!QuickDefaults.valid(preset)) null
                else if (fields.getOrNull(5) == true) IdleCoolDraft(device).apply { reference = preset }
                else IdleCoolDraft(device, preset, fields[4] as Boolean)
            }
        },
    )) { IdleCoolDraft(device) }
}

@Stable
internal class IdleCoolDraft(val owner: String?, initial: ActionPreset? = null, open: Boolean = false) {
    var edit by mutableStateOf(initial)
    var timerOpen by mutableStateOf(open)
    var reference by mutableStateOf<ActionPreset?>(null)
    fun clear() { edit = null; reference = null; timerOpen = false }
    fun running() {
        if (edit != null) reference = edit
        edit = null
        timerOpen = false
    }
}

@Composable
internal fun RemoteScreen(model: AppViewModel, modifier: Modifier, edits: IdleCoolDraft? = null,
    bedsideChrome: BedsideChrome = remember { BedsideChrome() }, viewProgramme: (() -> Unit)? = null) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val device = settings.deviceId()
    val onSaved = LocalSettingSaved.current
    key(device) {
        val status by model.status.collectAsStateWithLifecycle()
        val state by model.linkState.collectAsStateWithLifecycle()
        val live by model.hasLiveStatus.collectAsStateWithLifecycle()
        val recent by model.readingFresh.collectAsStateWithLifecycle()
        val busy by model.busy.collectAsStateWithLifecycle()
        val night by model.activeNight.collectAsStateWithLifecycle()
        val released by model.graph.sessions.released.collectAsStateWithLifecycle()
        val bluetoothOff by model.bluetoothOff.collectAsStateWithLifecycle()
        val confirmed = remoteReportIsCurrent(state, live, settings.demoMode, recent, released, bluetoothOff)
        val canControl = confirmed && !busy
        val canRequest = canRequestBedJet(model)
        val tap by model.connectingCommand.collectAsStateWithLifecycle()
        val stopping = tap?.takeIf { it.off && confirmed && it.target == device && device != null }
        DisposableEffect(model, device) { onDispose { model.leaveRemote() } }
        LaunchedEffect(state, released, bluetoothOff) {
            if (state != LinkState.READY || released || bluetoothOff) model.leaveRemote()
        }
        val guard = rememberNightGuard(model)
        val tokens = paletteTokens
        val offLabel = stringResource(R.string.guard_turn_off)
        val off = {
            model.leaveRemote()
            val request = model.graph.actions.capture(Command.OFF, requireIdentity = true).copy(deviceId = device)
            guard.confirm(offLabel) { model.runCaptured(request.copy(replacementConfirmed = request.expected != null)) }
        }
        var review by remember { mutableStateOf<ManualControls?>(null) }
        review?.let { saved ->
            AlertDialog(onDismissRequest = { review = null },
                title = { Text(stringResource(R.string.remote_review_saved)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text(stringResource(R.string.remote_review_explain))
                        saved.repairs().forEach { option ->
                            val label = when {
                                option.minutes != saved.minutes -> stringResource(R.string.remote_review_minutes,
                                    durationText(requireNotNull(option.minutes)))
                                option.temperature != saved.temperature -> stringResource(R.string.remote_review_temp,
                                    tempText(requireNotNull(option.temperature), settings.fahrenheit))
                                else -> stringResource(R.string.remote_review_fan, (requireNotNull(option.fanStep) + 1) * 5)
                            }
                            TextButton(onClick = {
                                review = null
                                model.saveWithReceipt(onSaved) { current ->
                                    if (device == current.deviceId() && current.manualFor(device, saved.mode) == saved)
                                        current.rememberManual(option) else current
                                }
                            }) { Text(label) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { review = null }) { Text(stringResource(R.string.remote_review_cancel)) } })
        }
        val s = status
        val connection = headerConnection(settings.demoMode, device != null, released, bluetoothOff, state, confirmed && s != null)
        val running = night?.takeUnless { it.trackingManual }
        val small = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 820
        var bedside by rememberSaveable(device) { mutableStateOf(false) }
        val scroll = rememberScrollState()
        var offInView by remember { mutableStateOf(true) }
        val disconnected = !settings.demoMode && connection == HeaderConnection.DISCONNECTED && !busy
        if (bedside && device != null) {
            BedsideView(model, settings, device, s.takeIf { confirmed }, night, canControl, canRequest,
                off = off, exit = { bedside = false }, chrome = bedsideChrome,
                reconnect = if (disconnected && !released && canRequest) model::reconnect else null, modifier = modifier)
        } else Column(modifier.fillMaxSize()) {
        val pinned = device != null && androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp >= 460 &&
            LocalDensity.current.fontScale <= 1.35f
        if (pinned) Box(Modifier.fillMaxWidth().padding(horizontal = LakeControls.inset, vertical = LakeControls.gutter)) {
            RemoteBanner(model, s.takeIf { confirmed }, connection, settings.fahrenheit, running != null,
                canRequest, off.takeUnless { offInView })
        } else if (device != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (confirmed && s != null) modeName(s.mode) else stringResource(connection.text),
                    Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                NocturneTextButton(off, enabled = canRequest, modifier = Modifier.testTag("remote-pinned-off")) {
                    Text(stringResource(R.string.remote_turn_off))
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = LakeControls.inset)
            .padding(top = 2.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (small) 6.dp else 9.dp)) {
            if (device == null) {
                Text(stringResource(R.string.remote_title), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge, color = paletteTokens.ink)
                BluetoothBanner(model)
                SetupFlow(model, compact = true)
                SavedPresets(model, settings, null, guard, false)
                return@Column
            }
            if (!pinned) RemoteBanner(model, s.takeIf { confirmed }, connection, settings.fahrenheit, running != null, canRequest)
            BluetoothBanner(model)
            @Composable fun modeTap(mode: Mode): () -> Unit {
                val name = modeName(mode)
                val what = stringResource(R.string.guard_switch_to, name)
                return {
                    val memory = settings.manualFor(device, mode)
                    if (mode == Mode.STANDBY) off()
                    else if (memory?.needsReview == true) { model.leaveRemote(); review = memory }
                    else if (stopping != null) {
                        model.selectAfterOff(stopping, device, name) { allowed ->
                            val request = model.graph.actions.capture(Command.OFF, requireIdentity = true)
                            if (request.deviceId == device && request.expected == null)
                                model.remoteCaptured(name, request, mode, afterOff = { advanced ->
                                    allowed(advanced) && model.graph.repository.settings.value.manualFor(device, mode) == memory
                                })
                        }
                    } else {
                        val captured = captureRemoteTemporary(model.graph, mode, s.takeIf { confirmed })
                        if (captured.request.deviceId == device) guard.confirm(what, captured) {
                            model.remoteCaptured(name, captured.request, mode)
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
                val scaled = maxWidth / LocalDensity.current.fontScale
                val columns = when {
                    scaled >= 296.dp -> 3
                    scaled >= 144.dp -> 2
                    else -> 1
                }
                Column(verticalArrangement = Arrangement.spacedBy(LakeControls.gutter)) {
                    REMOTE_MODES.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { mode ->
                                RemoteModeTile(mode, confirmed && s?.mode == mode, canRequest && (!busy || mode == Mode.STANDBY || stopping != null), settings.fahrenheit,
                                    Modifier.weight(1f).fillMaxHeight().then(if (mode != Mode.STANDBY) Modifier
                                        else Modifier.onGloballyPositioned { item ->
                                            offInView = item.boundsInRoot().height + 1f >= item.size.height
                                        }),
                                    rememberedMinutes = settings.manualFor(device, mode)?.minutes, retainColour = confirmed && busy,
                                    liveCoolMax = s?.takeIf { it.mode == Mode.COOL }
                                        ?.remoteTemperatureRange(confirmed)?.last, onClick = modeTap(mode))
                            }
                        }
                    }
                }
            }
            val idle = s?.mode == Mode.STANDBY && confirmed && night == null
            val saved = settings.manualFor(device, Mode.COOL)
            val defaults = QuickDefaults.resolve(settings, Mode.COOL)
            val local = edits?.takeIf { it.owner == device } ?: rememberIdleCoolDraft(device)
            val draft = local.edit ?: local.reference ?: defaults.copy(
                temperature = saved?.temperature ?: defaults.temperature,
                fanPercent = saved?.fanStep?.let { (it + 1) * 5 } ?: defaults.fanPercent,
                minutes = saved?.minutes ?: defaults.minutes)
            val canDraft = idle && canRequest && !busy
            val replaced = night != null || confirmed && s != null && s.mode != Mode.STANDBY
            if (replaced) SideEffect { if (night != null) local.clear() else local.running() }
            if (!replaced && local.timerOpen) {
                // This picker can only change a local draft. A live timer must still close on expiry.
                val captured = remember(local, draft) {
                    CapturedDuration(model.graph.actions.captureTemporary(draft), QuickDefaults.maximumMinutes(draft))
                }
                CustomRunDuration(captured, model::now, onDismiss = { local.timerOpen = false },
                    canConfirm = canDraft) { updated ->
                    if (canDraft && captured.request.deviceId == device) {
                        local.edit = draft.copy(minutes = requireNotNull(updated.request.actionPreset).minutes)
                        local.timerOpen = false
                    }
                }
            }
            var timerOpen by remember(s?.mode, running?.identity, confirmed) { mutableStateOf(false) }
            val manual = s != null && s.isRunning && running == null
            val editable = manual && s?.mode != Mode.TURBO && canControl
            fun openDraftTimer() {
                if (canDraft) {
                    local.edit = draft
                    local.timerOpen = true
                }
            }
            @Composable fun timer(mod: Modifier) {
                if (running != null && viewProgramme != null) {
                    NocturneOutlinedButton(onClick = viewProgramme, modifier = mod.testTag("remote-view-programme"),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)) {
                        Text(stringResource(R.string.motion_view_programme), style = MaterialTheme.typography.titleSmall)
                    }
                } else RemoteTimerButton(mod, s.takeIf { manual && confirmed }, editable || canDraft, timerOpen, draft.takeIf { idle }) {
                    if (canDraft) openDraftTimer() else if (editable) timerOpen = !timerOpen
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth / LocalDensity.current.fontScale >= 308.dp) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RemoteBoost(model, settings, guard, canRequest && !busy, Modifier.weight(1f).fillMaxHeight(), stopping)
                        timer(Modifier.weight(2f).fillMaxHeight())
                    }
                } else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    RemoteBoost(model, settings, guard, canRequest && !busy, Modifier.fillMaxWidth(), stopping)
                    timer(Modifier.fillMaxWidth())
                }
            }
            if (disconnected) {
                // Reconnect never replays a command or silently takes back a unit released for another phone.
                if (released) {
                    RemoteCard(stringResource(R.string.runtime_take_back)) {
                        io.github.willzy12h.nocturne.ui.features.PhoneHandoverMenuItems(
                            model.graph, onOutcome = model::report, asSettings = true) {}
                    }
                } else if (canRequest) {
                    NocturneOutlinedButton(model::reconnect, Modifier.fillMaxWidth().testTag("remote-reconnect")) {
                        Text(stringResource(R.string.widget_reconnect))
                    }
                }
            }
            if (running != null) RemoteProgrammeStatus(model, settings, running)
            else if (s != null) {
                if (s.mode == Mode.TURBO || timerOpen) RemoteRunDuration(model, s, device, canControl, guard) { timerOpen = false }
                val title = when {
                    idle -> stringResource(R.string.motion_draft)
                    manual && confirmed -> stringResource(R.string.studio_mode_settings, modeName(s.mode))
                    else -> stringResource(R.string.remote_fine_adjustments)
                }
                RemoteCard(title, action = {
                    if (idle) NocturneButton({
                        val captured = model.graph.actions.capture(Command.COOL, requireIdentity = true)
                        if (captured.deviceId == device && captured.expected == null)
                            model.remoteCaptured(title, captured, Mode.COOL, draft)
                    }, enabled = canDraft && QuickDefaults.valid(draft),
                        modifier = Modifier.testTag("remote-start-cool"), shape = LakeControls.outline,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                        Text(stringResource(R.string.studio_start_cool))
                    } else if (manual && confirmed) RemoteMemory(model, device, s, canControl)
                }) {
                    if (!confirmed) Text(stringResource(R.string.remote_stale_controls), color = tokens.ink2,
                        style = MaterialTheme.typography.bodyMedium)
                    if (idle) {
                        CoolDraft(draft, settings.fahrenheit, canDraft, retainColour = busy) { local.edit = it }
                    } else {
                        RemoteAdjustments(model, s, device, night?.identity, settings.fahrenheit, canControl, current = confirmed)
                        if (manual && confirmed) {
                            if (s.mode == Mode.COOL) CompareCool(model, device, s, draft, settings.fahrenheit, canControl) {
                                local.reference = it
                            }
                        }
                    }
                }
            }
            NocturneOutlinedButton(onClick = { bedside = true }, modifier = Modifier.fillMaxWidth().testTag("remote-bedside")) {
                Text(stringResource(R.string.motion_bedside))
            }
            SavedPresets(model, settings, s.takeIf { confirmed }, guard, canRequest && !busy)
            if (s == null) return@Column
            if (s.extra?.notification == 1) {
                val label = stringResource(R.string.remote_reminder_cleared)
                FilledTonalButton({ model.remote(label, confirms = { it.extra?.notification == 0 }) { it.acknowledge() } },
                    enabled = canControl) { Text(stringResource(R.string.remote_clear_reminder)) }
            }
        }
        }
    }
}

/** A local release or Bluetooth-off notice can precede the final transport callback. */
internal fun remoteReportIsCurrent(state: LinkState, live: Boolean, demo: Boolean, recent: Boolean,
    released: Boolean = false, bluetoothOff: Boolean = false): Boolean =
    state == LinkState.READY && live && (demo || (recent && !released && !bluetoothOff))

@Composable
private fun RemoteBanner(model: AppViewModel, s: DeviceStatus?, connection: HeaderConnection, f: Boolean, programme: Boolean,
    canRequest: Boolean, off: (() -> Unit)? = null) {
    val tokens = paletteTokens
    val title = when {
        s == null -> stringResource(if (connection == HeaderConnection.DEMO || connection == HeaderConnection.CONNECTED)
            R.string.tonight_refresh_checking else connection.text)
        s.mode == Mode.STANDBY -> stringResource(R.string.shortcut_off)
        else -> listOfNotNull(modeName(s.mode), if (s.mode.usesTemperature) tempText(s.targetTemperature, f) else null,
            if (s.mode.usesFan) stringResource(R.string.remote_percent_tick, s.fanPercent) else null).joinToString(" · ")
    }
    val detail = when {
        s == null -> stringResource(R.string.remote_connect)
        programme -> stringResource(R.string.remote_last_reported)
        s.isRunning && s.remainingSeconds > 0 -> {
            val now = model.now()
            val finish = now.plusSeconds(s.remainingSeconds.toLong())
            val time = if (finish.toLocalDate() == now.toLocalDate()) Format.clock(finish) else Format.dayClock(finish)
            stringResource(R.string.quick_sequence_until, time)
        }
        s.mode == Mode.STANDBY -> stringResource(connection.text) + " · " + stringResource(R.string.studio_ready)
        else -> stringResource(connection.text)
    }
    LakeBackdrop(Modifier.testTag("remote-landscape")) {
        val short = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 820
        val tap = model.connectingCommand.collectAsStateWithLifecycle().value
        val cancellable = tap?.phase?.collectAsStateWithLifecycle()?.value == ConnectingCommand.Phase.CONNECTING
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).heightIn(min = if (short) 86.dp else 98.dp)
                .padding(horizontal = LakeControls.inset, vertical = if (short) 6.dp else 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(model.bedJetName() ?: stringResource(R.string.remote_title), Modifier.weight(1f).semantics { heading() },
                        color = tokens.ink2, style = MaterialTheme.typography.labelMedium, letterSpacing = 1.sp,
                        fontWeight = FontWeight.Bold)
                    val next by model.nextRemoteLabel.collectAsStateWithLifecycle()
                    val text = next?.takeIf { tap?.off == true }?.let { stringResource(R.string.remote_after_off, it) }
                        ?: operationText(tap)
                    text?.let { wording ->
                        Text(wording, Modifier.testTag("remote-progress").semantics {
                            liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
                        }, color = tokens.ink, style = MaterialTheme.typography.labelMedium)
                    }
                }
                Text(title, color = tokens.ink,
                    style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.Bold))
                Text(detail, color = tokens.ink2, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
            }
            if (off != null && !cancellable) NocturneOutlinedButton(onClick = off, enabled = canRequest,
                modifier = Modifier.padding(end = LakeControls.gutter).testTag("remote-pinned-off"),
                shape = LakeControls.outline, contentPadding = LakeControls.padding) {
                Text(stringResource(R.string.remote_turn_off), color = if (canRequest) tokens.readableText(tokens.bad, tokens.surface)
                    else Color.Unspecified, fontWeight = FontWeight.Bold)
            }
            if (tap != null && cancellable) NocturneTextButton(onClick = { tap.cancelWaiting() },
                modifier = Modifier.testTag("remote-cancel")) { Text(stringResource(android.R.string.cancel)) }
        }
    }
}

@Composable
private fun RemoteTimerButton(modifier: Modifier, status: DeviceStatus?, enabled: Boolean, open: Boolean, draft: ActionPreset?, change: () -> Unit) {
    val p = paletteTokens
    Row(modifier.heightIn(min = 48.dp).modeTileSurface(p, p.ink3, false, LakeControls.panel)
        .nocturneFocusRing(18.dp, inside = true).testTag("remote-timer")
        .then(if (enabled) Modifier.clickable(role = Role.Button, onClick = change) else Modifier)
        .padding(horizontal = 6.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_nc_alarm), null, Modifier.size(19.dp), tint = p.ink2)
        Text(stringResource(when {
            draft != null -> R.string.studio_cool_timer
            status != null -> R.string.remote_run_duration
            else -> R.string.studio_device_timer
        }),
            color = p.ink2, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
        val minutes = draft?.minutes ?: status?.remainingSeconds?.takeIf { it > 0 }?.let { (it + 59) / 60 }
        if (minutes != null) {
            val duration = durationText(minutes)
            Text(if (open) stringResource(R.string.remote_reported_remaining, duration) else duration,
                style = MaterialTheme.typography.titleSmall, color = p.ink)
        }
        if (enabled) Icon(painterResource(R.drawable.ic_nc_chevron_next),
            null, Modifier.size(16.dp), tint = p.ink2)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemoteCard(title: String, action: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val tokens = paletteTokens
    val shape = LakeControls.panel
    Column(Modifier.fillMaxWidth().clip(shape).lakeSurface().border(1.dp, tokens.outline, shape)
        .padding(horizontal = 12.dp, vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, Modifier.align(Alignment.CenterVertically).semantics { heading() },
                color = tokens.ink, style = MaterialTheme.typography.titleMedium)
            action?.invoke()
        }
        content()
    }
}

@Composable
internal fun RemoteModeTile(mode: Mode, selected: Boolean, enabled: Boolean, fahrenheit: Boolean, modifier: Modifier, editor: Boolean = false, liveCoolMax: Int? = null, rememberedMinutes: Int? = null, retainColour: Boolean = false, onClick: () -> Unit) {
    val tokens = paletteTokens
    val colour = tokens.modeTileInk(mode)
    val alpha = if (enabled || retainColour) 1f else .6f
    if (!editor) {
        val tone = if (mode == Mode.STANDBY) tokens.bad else colour
        val max = if (mode == Mode.COOL) liveCoolMax else mode.temperatureRange.last
        val scaled = LocalDensity.current.fontScale
        val press = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        Row(modifier.heightIn(min = 56.dp).nocturneFocusRing(corner = 18.dp)
            .modeTileSurface(tokens, tone, selected, LakeControls.panel)
            .pressLight(press, LakeControls.panel)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, interactionSource = press,
                indication = null, onClick = onClick)
            .testTag("remote-mode-${mode.name}").padding(horizontal = 3.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(modeIcon(mode)), null, Modifier.size(if (scaled > 1.15f) 18.dp else 20.dp),
                tint = tokens.visible(tone).copy(alpha = alpha))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(modeName(mode), color = if (selected) tokens.readableText(tone, tokens.surface) else tokens.ink.copy(alpha = alpha),
                    style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, fontWeight = FontWeight.Bold)
                if (rememberedMinutes != null)
                    Text(durationText(rememberedMinutes), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        color = tokens.ink2)
                else if (mode.usesFan && max != null)
                    Text(stringResource(R.string.ux_mode_max, tempText(max, fahrenheit)), style = MaterialTheme.typography.labelSmall,
                        color = tokens.ink2, textAlign = TextAlign.Center)
            }
        }
        return
    }
    Column(modifier.heightIn(min = 72.dp).nocturneFocusRing(corner = 14.dp).modeTileSurface(tokens, colour, selected, RoundedCornerShape(14.dp))
        .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .testTag("custom-mode-${mode.name}").padding(horizontal = 5.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        Icon(painterResource(modeIcon(mode)), null, Modifier.size(24.dp), tint = tokens.visible(colour).copy(alpha = alpha))
        Text(quickStepName(mode), color = tokens.ink.copy(alpha = alpha), style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
    }
}
