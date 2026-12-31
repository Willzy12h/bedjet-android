package io.github.willzy12h.nocturne.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import io.github.willzy12h.nocturne.ui.NocturneTextButton as TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import kotlin.math.roundToInt

/** Asks before something replaces the night that's running, so a stray tap doesn't cancel tonight's wake-up. */
class NightGuard internal constructor(private val show: (String, TemporaryChoice?, Boolean, () -> Unit) -> Unit) {
    /** Runs [action] straight away when no night is running; otherwise asks first. [what] completes "This will …". */
    fun confirm(what: String, action: () -> Unit) = show(what, null, false, action)
    /** Resume returns control to a programme; its confirmation does not say the night will stop. */
    fun resume(what: String, action: () -> Unit) = show(what, null, true, action)
    internal fun confirm(what: String, temporary: TemporaryChoice, action: () -> Unit) = show(what, temporary, false, action)
}

private data class GuardedAction(val what: String, val night: ActiveNight, val temporary: TemporaryChoice?,
    val end: () -> Unit, val resume: Boolean = false)

@Composable
fun rememberNightGuard(model: AppViewModel): NightGuard {
    val night by model.activeNight.collectAsStateWithLifecycle()
    val profiles by model.profiles.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pending by remember { mutableStateOf<GuardedAction?>(null) }

    pending?.let { captured ->
        val (what, running, temporary, action, resume) = captured
        val name = running.profile?.name ?: profiles.firstOrNull { it.id == running.profileId }?.name ?: stringResource(R.string.tonights_night)
        val fixedProgramme = running.isNap || running.isQuickPreset
        val stopLabel = when {
            running.isNap -> R.string.nap_end
            running.isQuickPreset -> R.string.bedside_end_preset
            else -> R.string.guard_confirm
        }
        val keepLabel = when {
            running.isNap -> R.string.nap_switch_keep
            running.isQuickPreset -> R.string.bedside_keep_preset
            else -> R.string.guard_keep
        }
        val replacement = stringResource(if (fixedProgramme) R.string.bedside_replace_run else R.string.guard_running_waking, name, what)
        var minutes by remember(captured) { mutableIntStateOf(temporary?.preset?.minutes ?: 1) }
        var targets by remember(captured) { mutableStateOf(temporary?.preset) }
        val request = temporary?.forMinutes(minutes)?.let { original ->
            original.copy(actionPreset = targets?.copy(minutes = minutes))
        }
        val preview = remember(request, night, model.now()) { request?.let(model.graph.actions::previewTemporary) }
        var useTemporary by remember(captured) { mutableStateOf(preview?.plan != null) }
        val endingRefusal = if (useTemporary) null else temporary?.let { temporaryEndRefusal(context, it) }
        val canConfirm = if (useTemporary) preview?.plan != null else temporary?.canEnd != false
        val warn = !resume && temporary == null
        val tokens = paletteTokens
        AlertDialog(
            shape = LakeControls.dialog, tonalElevation = 2.dp,
            onDismissRequest = { pending = null },
            title = { Text(stringResource(when { resume -> R.string.guard_resume_title; temporary == null -> if (fixedProgramme) stopLabel else R.string.guard_title; else -> R.string.temporary_title })) },
            text = {
                if (temporary == null) Column(Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (resume) stringResource(R.string.guard_resume_body) else replacement)
                    if (!fixedProgramme && !running.trackingManual && !running.isTestRun) {
                        val wakeTime = Format.clock(running.wakeAt)
                        val offTime = Format.clock(running.endsAt)
                        val times = when {
                            resume -> stringResource(R.string.confirmed_schedule, name, wakeTime, offTime)
                            running.wakeAt == running.endsAt && wakeTime != "--:--" ->
                                stringResource(R.string.review_wake_end) + " " + wakeTime
                            else -> stringResource(R.string.nap_wake_and_off, wakeTime, offTime)
                        }
                        Text(times, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
                    }
                } else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(useTemporary, { useTemporary = true }, label = { Text(stringResource(R.string.temporary_choice)) }, modifier = Modifier.fillMaxWidth(), colors = nocturneFilterChipColors())
                    FilterChip(!useTemporary, { useTemporary = false }, label = { Text(stringResource(R.string.temporary_end_choice)) }, modifier = Modifier.fillMaxWidth(), colors = nocturneFilterChipColors())
                    if (useTemporary) {
                        Text(stringResource(R.string.temporary_running, name))
                        if (temporary.endPreset == null) targets?.let { value ->
                            TemporaryTargets(value, running.profile?.limits, settings.fahrenheit) { targets = it }
                        }
                        temporaryDetails(context, request!!, preview!!, settings.fahrenheit).forEach { Text(it) }
                        Text(stringResource(R.string.temporary_duration, durationText(minutes)))
                        if (temporary.maximumMinutes > 1) NocturneSlider(minutes.toFloat().coerceIn(1f, temporary.maximumMinutes.toFloat()),
                            { minutes = it.roundToInt() }, valueRange = 1f..temporary.maximumMinutes.toFloat(),
                            steps = temporary.maximumMinutes - 2,
                            modifier = Modifier.sliderSemantics(stringResource(R.string.slider_minutes), spokenMinutes(minutes)), colors = amountSliderColors())
                        temporaryReturn(context, preview)?.let { Text(it) }
                        Text(stringResource(R.string.temporary_schedule))
                        temporary.endPreset?.takeIf { temporary.canEnd && it.minutes > temporary.maximumMinutes }?.let {
                            Text(stringResource(R.string.remote_temporary_shorter, durationText(temporary.maximumMinutes), durationText(it.minutes)))
                        }
                    } else {
                        Text(replacement)
                        requestedEndDetail(context, temporary, settings.fahrenheit)?.let { Text(it) }
                    }
                    (if (useTemporary) preview?.refusal else endingRefusal)?.let { Text(it) }
                }
            },
            confirmButton = { TextButton(
                colors = if (warn) ButtonDefaults.textButtonColors(
                    containerColor = if (tokens.dark) androidx.compose.ui.graphics.Color(0xFF552A3A)
                        else androidx.compose.ui.graphics.Color(0xFFFFE3E3),
                    contentColor = if (tokens.dark) androidx.compose.ui.graphics.Color(0xFFFFDED9)
                        else androidx.compose.ui.graphics.Color(0xFF712431))
                    else ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                onClick = {
                if (!canConfirm) return@TextButton
                pending = null
                if (useTemporary && request != null) model.runCaptured(request)
                else model.withConfirmedNight(running.identity, action)
            }, enabled = canConfirm) {
                Text(stringResource(when { resume -> R.string.recovery_resume_programme; useTemporary -> R.string.temporary_confirm; else -> stopLabel }), fontWeight = FontWeight.SemiBold)
            } },
            dismissButton = { TextButton(contentPadding = LakeControls.padding, onClick = { pending = null }) {
                Text(stringResource(if (resume) R.string.feature_cancel else keepLabel)) } },
        )
    }
    return NightGuard { what, temporary, resume, action ->
        val running = model.activeNight.value
        if (running == null) action() else pending = GuardedAction(what, running, temporary.takeUnless { running.isQuickPreset }, action, resume)
    }
}
