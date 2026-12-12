package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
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
import io.github.willzy12h.nocturne.night.NightActions.Command

private val REMOTE_MODES = listOf(Mode.TURBO, Mode.HEAT, Mode.EXTENDED_HEAT, Mode.COOL, Mode.DRY, Mode.STANDBY)

internal fun PaletteTokens.modeColor(mode: Mode): Color = when (mode) {
    Mode.STANDBY, Mode.WAIT -> off
    else -> stepColor(mode, mode.temperatureRange.last)
}

@Composable
fun RemoteScreen(model: AppViewModel, modifier: Modifier) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val device = settings.deviceId()
    key(device) {
        val status by model.status.collectAsStateWithLifecycle()
        val state by model.linkState.collectAsStateWithLifecycle()
        val live by model.hasLiveStatus.collectAsStateWithLifecycle()
        val recent by model.readingFresh.collectAsStateWithLifecycle()
        val busy by model.busy.collectAsStateWithLifecycle()
        val night by model.activeNight.collectAsStateWithLifecycle()
        val confirmed = remoteReportIsCurrent(state, live, settings.demoMode, recent)
        val canControl = confirmed && !busy
        val canRequest = canRequestBedJet(model)
        val guard = rememberNightGuard(model)
        val tokens = paletteTokens
        val offLabel = stringResource(R.string.guard_turn_off)
        val off = {
            val request = model.graph.actions.capture(Command.OFF, requireIdentity = true).copy(deviceId = device)
            guard.confirm(offLabel) { model.runCaptured(request.copy(replacementConfirmed = request.expected != null)) }
        }
        RemoteLayout(modifier, header = {
            Text(stringResource(R.string.remote_title), modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineLarge, color = tokens.ink)
        }) {
            BluetoothBanner(model)
            val running = night?.takeUnless { it.trackingManual }
            if (device == null) {
                SavedPresets(model, settings, null, guard, false)
                SetupFlow(model, compact = true)
                return@RemoteLayout
            }
            if (running != null) RemoteProgrammeStatus(model, settings, running)
            val s = status
            RemoteCard(stringResource(R.string.remote_operating_mode), action = {
                SavedPresets(model, settings, s.takeIf { confirmed }, guard, canRequest && !busy)
            }) {
                BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
                    val scaled = maxWidth / LocalDensity.current.fontScale
                    val columns = when {
                        scaled >= 296.dp -> 3
                        scaled >= 144.dp -> 2
                        else -> 1
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        REMOTE_MODES.chunked(columns).forEach { row ->
                            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { mode ->
                                    val name = modeName(mode)
                                    val what = stringResource(R.string.guard_switch_to, name)
                                    RemoteModeTile(mode, confirmed && s?.mode == mode, canRequest && (!busy || mode == Mode.STANDBY), settings.fahrenheit,
                                        Modifier.weight(1f).fillMaxHeight(),
                                        rememberedMinutes = settings.manualFor(device, mode)?.minutes,
                                        liveCoolMax = s?.takeIf { it.mode == Mode.COOL }
                                            ?.remoteTemperatureRange(confirmed)?.last) {
                                        if (mode == Mode.STANDBY) off() else {
                                            val captured = captureRemoteTemporary(model.graph, mode, s.takeIf { confirmed })
                                            if (captured.request.deviceId == device) guard.confirm(what, captured) {
                                                model.remoteCaptured(name, captured.request, mode)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider(color = tokens.outline)
                RemoteBoost(model, settings, guard, canRequest && !busy)
            }
            if (s == null || running != null) return@RemoteLayout
            RemoteCard(stringResource(R.string.remote_fine_adjustments)) {
                if (!confirmed) Text(stringResource(R.string.remote_stale_controls), color = tokens.ink2,
                    style = MaterialTheme.typography.bodyMedium)
                RemoteAdjustments(model, s, device, night?.identity, settings.fahrenheit, canControl && (night?.trackingManual != false), current = confirmed)
            }
            RemoteRunDuration(model, s, device, canControl, guard)
            if (s.extra?.notification == 1) {
                val label = stringResource(R.string.remote_reminder_cleared)
                FilledTonalButton({ model.remote(label, confirms = { it.extra?.notification == 0 }) { it.acknowledge() } },
                    enabled = canControl) { Text(stringResource(R.string.remote_clear_reminder)) }
            }
        }
    }
}

internal fun remoteReportIsCurrent(state: LinkState, live: Boolean, demo: Boolean, recent: Boolean): Boolean =
    state == LinkState.READY && live && (demo || recent)

@Composable
private fun RemoteLayout(modifier: Modifier, header: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
        .padding(top = 8.dp, bottom = FeedbackClearance), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        header()
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemoteCard(title: String, action: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val tokens = paletteTokens
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().background(tokens.surface, shape).border(1.dp, tokens.outline, shape)
        .padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, Modifier.align(Alignment.CenterVertically).semantics { heading() },
                color = tokens.ink, style = MaterialTheme.typography.titleLarge)
            action?.invoke()
        }
        content()
    }
}

@Composable
internal fun RemoteModeTile(mode: Mode, selected: Boolean, enabled: Boolean, fahrenheit: Boolean, modifier: Modifier, editor: Boolean = false, liveCoolMax: Int? = null, rememberedMinutes: Int? = null, onClick: () -> Unit) {
    val tokens = paletteTokens
    val colour = tokens.modeTileInk(mode)
    val alpha = if (enabled) 1f else .6f
    Column(modifier.heightIn(min = 72.dp).nocturneFocusRing(corner = 14.dp).modeTileSurface(tokens, colour, selected, RoundedCornerShape(14.dp))
        .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .testTag(if (editor) "custom-mode-${mode.name}" else "remote-mode-${mode.name}").padding(horizontal = 5.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        Icon(painterResource(modeIcon(mode)), null, Modifier.size(24.dp), tint = tokens.visible(colour).copy(alpha = alpha))
        Text(if (editor) quickStepName(mode) else modeName(mode), color = tokens.ink.copy(alpha = alpha), style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
        if (!editor && rememberedMinutes != null)
            Text(durationText(rememberedMinutes), style = MaterialTheme.typography.labelMedium, color = tokens.ink)
        val maximum = if (mode == Mode.COOL) liveCoolMax else mode.temperatureRange.last
        if (!editor && mode.usesFan && maximum != null) Text(stringResource(R.string.ux_mode_max, tempText(maximum, fahrenheit)),
            style = MaterialTheme.typography.labelSmall, color = tokens.ink2.copy(alpha = alpha), textAlign = TextAlign.Center)
    }
}
