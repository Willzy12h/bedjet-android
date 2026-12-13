package io.github.willzy12h.nocturne.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import io.github.willzy12h.nocturne.ui.NocturneOutlinedButton as OutlinedButton
import androidx.compose.material3.Text
import io.github.willzy12h.nocturne.ui.NocturneTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.ResumeOffer
import io.github.willzy12h.nocturne.night.CommandRequest
import io.github.willzy12h.nocturne.night.NightActions.Command
import io.github.willzy12h.nocturne.night.resumeOfferHash
import io.github.willzy12h.nocturne.ui.features.PhoneHandoverMenuItems
import io.github.willzy12h.nocturne.core.store.deviceId
import java.time.ZonedDateTime

/** Recovery stays available without a running night, including release to another phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NightRecoveryControls(model: AppViewModel, night: ActiveNight?, guard: NightGuard, now: ZonedDateTime, showIdleResume: Boolean = true) {
    val runtime by model.runtime.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val offer = runtime.resumeOffer?.takeIf { candidate ->
        !candidate.night.isNap && !candidate.night.isTestRun && !candidate.night.isQuickPreset && candidate.night.deviceId == settings.deviceId() && candidate.commandVersion == runtime.generation &&
            runCatching { now.isBefore(ZonedDateTime.parse(candidate.expiresAt)) }.getOrDefault(false)
    }
    fun captureResume(confirmed: Boolean): CommandRequest? = offer?.let {
        model.graph.actions.capture(Command.RESUME, requireIdentity = true).copy(
            deviceId = it.night.deviceId, expected = night?.identity, reviewedResumeOffer = resumeOfferHash(it),
            replacementConfirmed = confirmed)
    }
    val resumeSaved = stringResource(R.string.guard_resume_saved)
    val resumePrevious = stringResource(R.string.guard_resume_previous)
    val hasMore = night != null && !night.isNap && !night.isQuickPreset
    var more by remember(hasMore) { mutableStateOf(false) }
    var stopTracking by remember { mutableStateOf<CommandRequest?>(null) }
    Column {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (hasMore) OutlinedButton(onClick = { more = true }) { Text(stringResource(R.string.recovery_more)) }
            if (night?.confidence == Confidence.UNKNOWN) {
                OutlinedButton(onClick = { model.run(Command.KEEP_TRACKING) }) { Text(stringResource(R.string.recovery_track_current_run)) }
            }
            if (night != null) {
                OutlinedButton(onClick = {
                    stopTracking = model.graph.actions.capture(Command.STOP_TRACKING, requireIdentity = true)
                        .copy(expected = night.identity, deviceId = night.deviceId)
                }) { Text(stringResource(R.string.runtime_command_stop_tracking)) }
            }
            // The offer is for this night's own programme, which a manual run left (P3b).
            if (night?.trackingManual == true && offer?.night?.recordId == night.recordId) {
                OutlinedButton(onClick = {
                    captureResume(true)?.let { request -> guard.resume(resumeSaved) { model.runCaptured(request) } }
                }) { Text(stringResource(R.string.recovery_resume_programme)) }
            }
            if (night == null && offer != null && showIdleResume) {
                OutlinedButton(onClick = { captureResume(false)?.let { model.runCaptured(it) } }) { Text(stringResource(R.string.recovery_resume_previous)) }
            }
            // A night replaced by this one can still be resumed while its offer lasts.
            if (night != null && offer != null && offer.night.recordId != night.recordId) {
                OutlinedButton(onClick = {
                    captureResume(true)?.let { request -> guard.resume(resumePrevious) { model.runCaptured(request) } }
                }) { Text(stringResource(R.string.recovery_resume_previous)) }
            }
        }
        DropdownMenu(expanded = more, onDismissRequest = { more = false },
            containerColor = paletteTokens.menu, border = BorderStroke(1.dp, paletteTokens.outline)) {
            if (night != null) DropdownMenuItem(text = { Text(stringResource(R.string.recovery_recheck_alarm), color = paletteTokens.ink) }, onClick = {
                more = false
                model.recheckAlarm()
            })
        }
    }
    stopTracking?.let { request ->
        AlertDialog(
            onDismissRequest = { stopTracking = null },
            title = { Text(stringResource(R.string.recovery_stop_tracking_title)) },
            text = { Text(stringResource(R.string.stop_tracking_text)) },
            confirmButton = { TextButton(onClick = { stopTracking = null; model.runCaptured(request) }) { Text(stringResource(R.string.runtime_command_stop_tracking)) } },
            dismissButton = { TextButton(onClick = { stopTracking = null }) { Text(stringResource(R.string.feature_cancel)) } },
        )
    }
}


/** Capture the exact offer being shown, including its wake/expiry and command generation. */
@Composable
internal fun TonightResumeAction(model: AppViewModel, guard: NightGuard, offer: ResumeOffer) {
    val title = stringResource(R.string.tonight_resume_night)
    val wake = runCatching { ZonedDateTime.parse(offer.night.wakeAt) }.getOrNull()
    ResumeNightButton(wake?.let { Format.clock(it) }) {
        val request = CommandRequest(Command.RESUME, null, offer.night.deviceId, expected = null,
            requireIdentity = true, reviewedResumeOffer = resumeOfferHash(offer))
        guard.resume(title) { model.runCaptured(request) }
    }
}

@Composable
internal fun ResumeNightButton(wake: String? = null, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.testTag("tonight-resume"),
        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 4.dp)) {
        Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
            Text(stringResource(R.string.tonight_resume_night))
            if (wake != null) Text(wake, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
        }
    }
}

internal fun eligibleTonightResume(offer: ResumeOffer, target: String?,
    generation: Long, now: ZonedDateTime): Boolean {
    val night = offer.night
    return !night.isNap && !night.isQuickPreset && !night.isTestRun && night.deviceId == target &&
        offer.commandVersion == generation && night.confidence == Confidence.CONFIRMED && night.pending == null &&
        runCatching { now.isBefore(ZonedDateTime.parse(offer.expiresAt)) &&
            now.isBefore(ZonedDateTime.parse(night.wakeAt)) }.getOrDefault(false)
}
