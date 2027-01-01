package io.github.willzy12h.nocturne.ui

import android.app.TimePickerDialog
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.night.CommandRequest
import io.github.willzy12h.nocturne.night.reviewedProfileHash
import io.github.willzy12h.nocturne.night.resumeOfferHash
import io.github.willzy12h.nocturne.night.startNowDescription
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.QuickDefaults
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import io.github.willzy12h.nocturne.ui.NocturneButton as Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import io.github.willzy12h.nocturne.ui.NocturneOutlinedButton as OutlinedButton
import androidx.compose.material3.Text
import io.github.willzy12h.nocturne.ui.NocturneTextButton as TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.night.description
import io.github.willzy12h.nocturne.night.boostDescription
import io.github.willzy12h.nocturne.night.boostLabel
import io.github.willzy12h.nocturne.core.night.WakeOrigin
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.night.ChangeKind
import java.time.format.DateTimeFormatter
import io.github.willzy12h.nocturne.core.plan.AlarmPolicy
import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.core.plan.WakeResolver
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.WakePreference
import io.github.willzy12h.nocturne.night.AlarmSource
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.night.AlarmExplanation
import io.github.willzy12h.nocturne.night.AlarmReason
import io.github.willzy12h.nocturne.night.AlarmSettingsTarget
import io.github.willzy12h.nocturne.night.isStrayAlarm
import io.github.willzy12h.nocturne.night.NightActions.Command
import io.github.willzy12h.nocturne.night.ConnectingCommand
import io.github.willzy12h.nocturne.core.plan.NightDurationProblem
import io.github.willzy12h.nocturne.core.plan.NightPreview
import io.github.willzy12h.nocturne.core.plan.TonightStageFans
import kotlinx.coroutines.delay
import java.time.ZonedDateTime

/** Retain only the open panels and selection. Never restore a picker, confirmation or command
 * when the user returns from another tab. Health session keys stay in this UI session. */
internal class TonightReview {
    var details by mutableStateOf(false)
    var stageOwner by mutableStateOf<String?>(null)
    // A rewrite can remove completed steps. Keep the visible step number, not its old list position.
    var stageNumber by mutableStateOf<Int?>(null)
    var expandedNight by mutableStateOf<String?>(null)
    var expandedWeek by mutableStateOf<String?>(null)
    var weekSelection by mutableStateOf<String?>(null)
    var disclosureHeight = 0
    fun select(owner: String?, number: Int?) {
        stageOwner = owner
        stageNumber = number
    }
    companion object {
        val saver = androidx.compose.runtime.saveable.listSaver<TonightReview, Any?>(
            save = { listOf(it.details, it.stageOwner, it.stageNumber) },
            restore = { values -> TonightReview().apply {
                details = values[0] as Boolean
                select(values[1] as String?, values[2] as Int?)
            } }
        )
    }
}

@Composable
internal fun rememberTonightReview() = rememberSaveable(saver = TonightReview.saver) { TonightReview() }

/** Freeze the actual choice and its provenance for as long as the confirmation is on screen. */
private data class WakeReviewOffer(
    val request: CommandRequest,
    val usual: ZonedDateTime,
    val suggestion: AlarmSource.NextAlarm?,
    val explanation: AlarmExplanation,
    val usualFits: Boolean
)

/** Compact Tonight card, expandable plan details and the existing guarded quick controls. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TonightScreen(model: AppViewModel, modifier: Modifier, onEdit: (Profile) -> Unit, onOpenBackups: () -> Unit = {},
    onOpenAlarmSettings: () -> Unit = {}, onEditPhase: (Profile, EditorPhaseSelection) -> Unit = { p, _ -> onEdit(p) },
    onOpenReport: () -> Unit = {}, onOpenSleep: () -> Unit = {}, onOpenSchedule: () -> Unit = {},
    feedbackHeight: Dp = 0.dp, onOpenRemote: () -> Unit = {},
    scroll: androidx.compose.foundation.ScrollState = rememberScrollState(), review: TonightReview = rememberTonightReview()) {
    val profiles by model.profiles.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val running by model.activeNight.collectAsStateWithLifecycle()
    val alarm by model.nextAlarm.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val nightStatus by model.nightStatus.collectAsStateWithLifecycle()
    val runtime by model.runtime.collectAsStateWithLifecycle()
    var now by remember { mutableStateOf(model.now()) }
    val foreground = rememberScreenInteractive()
    LaunchedEffect(model, foreground) {
        if (foreground) {
            now = model.now(); model.refreshAlarm()
            while (true) { delay(30_000); now = model.now(); model.refreshAlarm() }
        }
    }
    val guard = rememberNightGuard(model)
    val pickerTokens = paletteTokens
    val context = LocalContext.current
    val tonightChoice = settings.resolveTonightChoice(now)?.takeIf { choice -> profiles.any { it.id == choice.profileId } }
    val chosen = settings.resolveProfile(profiles, now)
    val night = running
    val regularSize = LocalConfiguration.current.screenWidthDp >= 360 && LocalDensity.current.fontScale <= 1.2f
    val compactIdle = night == null && regularSize
    val reportedEvidence = rememberTonightRunningEvidence(model, night, nightStatus, settings, now)
    val refresh = rememberTonightRefresh(model, night, nightStatus, settings, reportedEvidence, foreground)
    val runningEvidence = refresh.freshEvidence ?: if (refresh.state == null) reportedEvidence else
        reportedEvidence.copy(stepIndex = null, currentReading = null, markerAt = null)
    val phoneTime = rememberTonightPhoneTime(foreground && runningEvidence.markerAt != null, model::now)
    val showRunningFacts = night?.isTestRun == false && runningEvidence.confirmedPlan?.end?.isAfter(now) == true
    val reading by model.status.collectAsStateWithLifecycle()
    val live by model.hasLiveStatus.collectAsStateWithLifecycle()
    val target = settings.deviceId()
    val action by model.connectingCommand.collectAsStateWithLifecycle()
    val tap = action
    val tapPhase = tap?.phase?.collectAsStateWithLifecycle()?.value
    val cancelling = tap != null && tapPhase == ConnectingCommand.Phase.CONNECTING
    val progress = operationText(tap)
    val link by model.linkState.collectAsStateWithLifecycle()
    val recent by model.readingFresh.collectAsStateWithLifecycle()
    val released by model.graph.sessions.released.collectAsStateWithLifecycle()
    val bluetoothOff by model.bluetoothOff.collectAsStateWithLifecycle()
    val remoteMode = reading?.takeIf { night == null && it.isRunning && target != null &&
        remoteReportIsCurrent(link, live, settings.demoMode, recent, released, bluetoothOff) }?.mode
    val frozen = tap?.reviewedStart?.takeIf { night == null && progress != null }
    val profile = if (night == null) frozen?.first ?: chosen else profiles.firstOrNull { !night.isNap && !night.isQuickPreset && it.id == night.profileId }
    val preview = if (night == null) frozen?.second ?: profile?.let { model.startPreview(it, now) } else null
    val idleOffer = runtime.resumeOffer?.takeIf { night == null &&
        eligibleTonightResume(it, target, runtime.generation, now) }
    // The only owner of the old wake and programme is the retained offer. Merely
    // editing, cancelling or viewing a new plan cannot consume or retime that offer.
    val retainedWake = idleOffer?.night?.wakeAt?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }
    val resuming = tap?.reviewedResume?.takeIf { night == null && progress != null && it.night.deviceId == target }
    val intention = night?.pending?.takeIf { it.kind == ChangeKind.START || it.kind == ChangeKind.RESUME }?.intended
    val reviewingUsual = night == null && preview?.durationProblem == NightDurationProblem.CONFIRM_WAKE
    // A preview cannot authorise dispatch. Even when the usual wake would compile, its confirmation
    // is still required. A pending command shows its immutable intention, never a live profile edit.
    val plan = when {
        intention != null -> runCatching { intention.applied.plan() }.getOrNull()
        night != null -> remember(night, profiles) { model.activePlan() }
        resuming != null -> runCatching { resuming.night.applied.plan() }.getOrNull()
        reviewingUsual && profile != null ->
            preview.planForEditing(profile, now, settings)
        else -> preview?.plan
    }
    val plannedWake = when {
        resuming != null -> runCatching { ZonedDateTime.parse(resuming.night.wakeAt) }.getOrNull()
        night == null -> preview?.wake?.time
        else -> (intention ?: night).wakeAt?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }
    }
    val wakeOverride = settings.resolveWakeOverride(now)
    val canWindow = settings.validWakeProtection() != null && profile?.wakeSource?.useAlarm == true &&
        settings.wakePreference != WakePreference.SCHEDULE
    val temporaryWakeWindow = settings.wakeWindow(now).takeIf { canWindow }
    val confirmed = night != null && night.confidence == Confidence.CONFIRMED && nightStatus.confidence == Confidence.CONFIRMED
    val overridable = night == null || (confirmed && !night.trackingManual && !night.isTestRun && !night.isNap && !night.isQuickPreset)
    var wakeDetails by rememberSaveable { mutableStateOf(false) }
    var editingWakeMenu by rememberSaveable { mutableStateOf(false) }
    var setupWakeProtection by rememberSaveable { mutableStateOf(false) }
    var editingWindow by rememberSaveable { mutableStateOf(false) }
    var confirmProtectionWake by remember { mutableStateOf<WakeReviewOffer?>(null) }
    val pickWakeThen: (CommandRequest?) -> Unit = { start ->
        if (overridable) {
            val current = model.now()
            val initial = settings.resolveWakeOverride(current)?.wakeAt?.let(ZonedDateTime::parse) ?: plannedWake ?: current
            val expectedNight = if (start == null) night?.identity else null
            val expectedTarget = if (start == null) target else start.deviceId
            val themed = android.view.ContextThemeWrapper(context,
                if (pickerTokens.dark) android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
            TimePickerDialog(themed, { _, hour, minute ->
                model.setTonightWake(WakeResolver.nextOccurrence(hour * 60 + minute, model.now()), expectedNight,
                    target = expectedTarget, startAfterSave = start)
            }, initial.hour, initial.minute, Format.twentyFourHour).apply { show(); styleNativeDialog(this, pickerTokens) }
        }
    }
    val pickWake: () -> Unit = { pickWakeThen(null) }
    // A night that would be too long (usually a daytime start) can still start now once it has a wake time that fits.
    val needsWake = night == null && preview?.plan == null && preview?.durationProblem != null && overridable
    var wakeOfferProfile by rememberSaveable { mutableStateOf<String?>(null) }
    var wakeOfferHash by rememberSaveable { mutableStateOf<String?>(null) }
    var wakeOfferTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val wakeStart = wakeOfferProfile?.let { id -> CommandRequest(Command.START_NIGHT, id, wakeOfferTarget,
        expected = null, requireIdentity = true, reviewedProfileHash = wakeOfferHash) }
    val explanation = AlarmExplanation.resolve(settings, profile, now, alarm, night, runtime, nightStatus, previewWake = preview?.wake)
    LaunchedEffect(night == null, alarm, preview?.durationProblem) {
        if (night == null && preview?.durationProblem == io.github.willzy12h.nocturne.core.plan.NightDurationProblem.CONFIRM_WAKE) {
            io.github.willzy12h.nocturne.night.AlarmSource.traceCandidate(model.bugTrace, alarm, now)
            model.bugTrace.record(io.github.willzy12h.nocturne.core.store.BugTrace.Event.CONFIRMATION_REQUIRED)
        }
    }
    val clockApps by model.clockApps.collectAsStateWithLifecycle()
    val calendarApps = remember { io.github.willzy12h.nocturne.night.ClockApps.calendarApps(context) }
    val showAlarmRow = night?.isQuickPreset != true && night?.isNap != true && night?.isTestRun != true && !explanation.isStrayAlarm(clockApps, calendarApps)
    var choosingAlarmApps by remember { mutableStateOf(false) }
    if (choosingAlarmApps) AlarmAppsDialog(model, onDismiss = { choosingAlarmApps = false }) {
        // The other way out of an unwanted alarm: this profile's own wake time, or a time for tonight only.
        profile?.let { p -> AlarmAppsAction(stringResource(R.string.alarm_apps_fixed, p.name)) { choosingAlarmApps = false; onEdit(p) } }
        if (overridable) AlarmAppsAction(stringResource(R.string.alarm_apps_tonight)) { choosingAlarmApps = false; pickWake() }
    }
    var missingAlarm by remember { mutableStateOf(false) }
    if (missingAlarm) MissingAlarmDialog(explanation, onDismiss = { missingAlarm = false },
        onSetTonight = pickWake.takeIf { overridable }, onFixedWake = profile?.let { p -> { onEdit(p) } },
        onChooseAlarmApps = { choosingAlarmApps = true },
        onUseUnnamed = explanation.unnamedOffer?.takeIf { overridable }?.let { offer -> { model.setTonightWake(offer, night?.identity, target) } })
    if (setupWakeProtection) WakeProtectionSetup(model) { setupWakeProtection = false }
    if (editingWindow) TonightWindowEditor(model, settings) { editingWindow = false }
    if (editingWakeMenu) AlertDialog(onDismissRequest = { editingWakeMenu = false },
        title = { Text(stringResource(R.string.tonight_set_wake)) },
        text = { Column {
            TextButton({ editingWakeMenu = false; pickWake() }) { Text(stringResource(R.string.wake_exact_time)) }
            if (settings.validWakeProtection() != null) TextButton({ editingWakeMenu = false; editingWindow = true }) {
                Text(stringResource(R.string.wake_temporary_window))
            }
        } }, confirmButton = { TextButton({ editingWakeMenu = false }) { Text(stringResource(R.string.feature_cancel)) } })
    if (wakeDetails) {
        val rule = settings.validWakeProtection()?.takeIf { profile?.wakeSource?.useAlarm != false }
            ?.rule(settings.wakingDate(now).dayOfWeek)
        val next = alarm
        AlertDialog(onDismissRequest = { wakeDetails = false }, title = { Text(stringResource(R.string.wake_details)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (next == null) stringResource(R.string.guard_phone_none) else
                    stringResource(R.string.guard_phone_reports, Format.alarmDayClock(next.time),
                        io.github.willzy12h.nocturne.night.alarmSourceName(context, next.identifiedCreator)))
                Text(explanation.description(context, includeActionHint = false))
                wakeOverride?.let { override ->
                    runCatching { ZonedDateTime.parse(override.expiresAt) }.getOrNull()?.let { lapses ->
                        Text(stringResource(R.string.override_expiry, Format.clock(lapses), lapses.format(DateTimeFormatter.ofPattern("EEE d MMM"))))
                    }
                }
                if (night == null && !busy && (wakeOverride != null || temporaryWakeWindow != null))
                    TextButton(onClick = {
                        wakeDetails = false
                        model.setTonightWake(null, null, target)
                    }, modifier = Modifier.testTag("tonight-clear-wake")) { Text(stringResource(R.string.motion_clear_wake)) }
                if (retainedWake != null) Text(stringResource(R.string.quiet_resume_wake, Format.dayClock(retainedWake)))
                if (rule != null) {
                    val label = if (temporaryWakeWindow != null) stringResource(R.string.wake_temporary_window)
                        else weekdayName(settings.wakingDate(now).dayOfWeek)
                    Text(label)
                    Text(stringResource(R.string.wake_rule_summary, Format.clockOfDay(rule.usualMinute),
                        Format.clockOfDay(temporaryWakeWindow?.firstMinute ?: rule.firstMinute),
                        Format.clockOfDay(temporaryWakeWindow?.lastMinute ?: rule.lastMinute)))
                } else if (profile?.wakeSource?.useAlarm != false) TextButton({ wakeDetails = false; setupWakeProtection = true }) {
                    Text(stringResource(R.string.wake_protection_setup))
                }
                TextButton(onClick = { wakeDetails = false; onOpenAlarmSettings() }) {
                    Text(stringResource(R.string.wake_alarm_settings))
                }
                explanation.unnamedOffer?.takeIf { overridable }?.let { offer ->
                    TextButton(onClick = {
                        wakeDetails = false
                        model.setTonightWake(offer, night?.identity, target)
                    }) { Text(stringResource(R.string.wake_use_reported_once)) }
                }
                if (idleOffer != null) TextButton(onClick = {
                    wakeDetails = false
                    model.finishStoppedNight(resumeOfferHash(idleOffer), idleOffer.night.deviceId)
                }) { Text(stringResource(R.string.wake_end_stopped)) }
            } }, confirmButton = { TextButton({ wakeDetails = false }) { Text(stringResource(R.string.remote_close)) } })
    }
    confirmProtectionWake?.let { (request, usual, suggestion, reviewed, usualFits) ->
        val ask = request.reviewedWakePreference == WakePreference.CONFIRM_PHONE
        val changed = ask && if (reviewed.alarm == null) alarm != null else !AlarmSource.sameCandidate(reviewed.alarm, alarm)
        AlertDialog(onDismissRequest = { confirmProtectionWake = null },
            modifier = Modifier.testTag("wake-confirmation"),
            title = { Text(if (ask) stringResource(R.string.wake_review_title)
                else stringResource(R.string.guard_confirm_time, Format.dayClock(usual))) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val detail = reviewed.description(context, includeActionHint = false)
                Text(when {
                    changed -> stringResource(R.string.guard_alarm_changed)
                    ask && !usualFits -> stringResource(R.string.wake_cannot_offer_usual, Format.dayClock(usual))
                    ask && suggestion == null && reviewed.alarm != null && reviewed.reason != AlarmReason.ALARMS_OFF ->
                        stringResource(R.string.wake_ignored_usual, detail.trimEnd('.') + ".", Format.clock(usual))
                    else -> detail
                })
                if (suggestion != null && !changed) Note(stringResource(R.string.wake_suggestion_hint))
                if (ask && usualFits) Button({
                    confirmProtectionWake = null
                    model.runCaptured(request.copy(confirmedShortcutWake = usual))
                }, Modifier.fillMaxWidth().testTag("wake-start-usual"), contentPadding = LakeControls.padding) {
                    Text(stringResource(R.string.wake_start_for, Format.dayClock(usual)))
                }
                if (suggestion != null && !changed && !suggestion.time.isEqual(usual)) OutlinedButton({
                    confirmProtectionWake = null
                    model.runCaptured(request.copy(confirmedPhoneAlarm = suggestion))
                }, Modifier.fillMaxWidth().testTag("wake-start-phone"), contentPadding = LakeControls.padding) {
                    Text(stringResource(R.string.wake_start_phone, Format.phoneChoice(suggestion.time, usual)))
                }
            } },
            confirmButton = {
                if (ask) TextButton({ confirmProtectionWake = null }) { Text(stringResource(R.string.feature_cancel)) }
                else TextButton({
                    confirmProtectionWake = null
                    model.setTonightWake(usual, null, target = request.deviceId, startAfterSave = request)
                }, modifier = Modifier.testTag("wake-start-usual")) { Text(stringResource(R.string.tonight_start_now)) }
            },
            dismissButton = { TextButton({ confirmProtectionWake = null; pickWakeThen(request) }) {
                Text(stringResource(if (ask) R.string.wake_pick_start else R.string.wake_exact_time))
            } })
    }
    val openExplanation = {
        when (explanation.target) {
            AlarmSettingsTarget.ALARM_SOURCES -> { choosingAlarmApps = true }
            AlarmSettingsTarget.MISSING_ALARM -> { missingAlarm = true }
            AlarmSettingsTarget.PROFILE_WAKE -> profile?.let(onEdit) ?: onOpenAlarmSettings()
            AlarmSettingsTarget.TONIGHT_WAKE -> if (overridable) pickWake() else onOpenAlarmSettings()
        }
    }
    val manualLabel = if (night?.trackingManual == true)
        stringResource(if (confirmed) R.string.tonight_manual_until else R.string.planned_end) else null
    val phoneAlarm = if (night?.isNap == true || settings.wakePreference != WakePreference.FOLLOW_PHONE) null
        else acceptedPhoneAlarm(settings, now, alarm, night)
    // The same geometry also covers awaiting, stale and failed replies. The evidence
    // object, never the plan or the phone clock, decides which stage may be highlighted.
    val compactRun = regularSize && night != null && !night.isNap && !night.isQuickPreset &&
        !night.trackingManual && !night.isTestRun
    val compactPanel = compactIdle || compactRun
    val editPhase: (Block, ZonedDateTime) -> Unit = phaseEdit@{ block, at ->
        val selected = profile ?: return@phaseEdit
        val displayedPlan = plan ?: return@phaseEdit
        // A changed profile, manual run, or trimmed Start cannot safely inherit a source index.
        val trimmedStart = night != null && block == Block.START &&
            (night.revision != 0 || runCatching { displayedPlan.start.isAfter(ZonedDateTime.parse(night.startedAt)) }.getOrDefault(true))
        val selection = if (night?.trackingManual == true || trimmedStart ||
            (night?.profile != null && night.profile != selected)) null
            else editorPhaseSelection(selected, displayedPlan, block, at)
        if (selection == null) onEdit(selected) else onEditPhase(selected, selection)
    }

    val showDetail = review.details
    // An edit belongs to a *plan*, not to an ordinal in every future plan. A slider save does not
    // change the fingerprint, and must not close the user's controls or move their focus.
    val signature = remember(plan, profile, target, night == null) {
        if (profile != null && plan != null && night == null) TonightStageFans.signature(plan, profile, settings)
        else null
    }
    val modified = signature != null && plan != null && profile != null &&
        settings.tonightStageFans?.appliesTo(plan, profile, settings) == true
    val stableHeader = compactPanel && plan != null && profile != null && remoteMode == null &&
        !plan.start.isAfter(now.plusMinutes(1))
    var priorSelection by remember(target) { mutableStateOf<VisibleProgramme?>(null) }
    val owner = if (night == null) signature else "run:" + night.recordId + ":" + (night.deviceId == target)
    val carry = night != null && plan != null && priorSelection?.matches(night, plan) == true &&
        priorSelection?.number == review.stageNumber
    val index = if (plan != null && night?.isTestRun != true && owner != null && (review.stageOwner == owner || carry))
        review.stageNumber?.minus(plan.firstStageNumber)?.takeIf { it in plan.steps.indices } else null
    androidx.compose.runtime.SideEffect {
        if (carry) review.select(owner, review.stageNumber)
        else if (review.stageNumber != null && (owner != review.stageOwner || plan != null && index == null))
            review.select(null, null)
        priorSelection = if (night == null && profile != null && plan != null && index != null)
            VisibleProgramme(profile.id, target, plan, plan.firstStageNumber + index) else null
    }
    val stage = index?.let { plan?.steps?.getOrNull(it) }
    val editScope = if (stage == null) null else stringResource(R.string.lake_scope_tag,
        modeName(stage.step.mode), Format.clock(stage.startsAt), stringResource(when {
            night == null -> R.string.lake_this_run
            night.isNap -> R.string.lake_current_nap
            else -> R.string.quiet_running_scope
        }))
    var choosing by rememberSaveable { mutableStateOf(false) }
    var choiceDraft by rememberSaveable { mutableStateOf<String?>(null) }
    val tokens = paletteTokens
    val restoreOffered by model.restoreOffer.collectAsStateWithLifecycle()
    val fullSetup by model.setupChecklistOpen.collectAsStateWithLifecycle()
    androidx.activity.compose.BackHandler(enabled = fullSetup) { model.closeSetupChecklist() }
    val unreadable by model.unreadable.collectAsStateWithLifecycle()
    val restoreUnfinished by model.restoreUnfinished.collectAsStateWithLifecycle()
    val originalsBlocked by model.originalsBlocked.collectAsStateWithLifecycle()
    val firstRun = restoreOffered && !settings.demoMode && settings.targetDevice == null && night == null &&
        settings.rememberedBedJets.isEmpty() && !fullSetup && unreadable.isEmpty() && !restoreUnfinished && !originalsBlocked
    val profileName = intention?.profile?.name ?: resuming?.night?.profile?.name ?: night?.profile?.name ?: profile?.name ?: stringResource(R.string.tonights_night)

    val history by model.history.collectAsStateWithLifecycle()
    val recap = if (night == null) remember(history, now, target) { morningRecord(history, now, target) } else null
    // Both presentations use the same wake review, captured alarm and guarded Off paths.
    val startEnabled = !busy && (preview?.plan != null || needsWake)
    // One tap starts. Suppress only a repeat Start or an immediate restart after Stop.
    // End and Off always remain available through their existing captured guards.
    val startGuard = remember(target) { StartTapGuard() }
    val startAction: () -> Unit = {
        if (startGuard.accept(android.os.SystemClock.uptimeMillis())) profile?.let { selected ->
            if (needsWake && (settings.validWakeProtection() != null || AlarmPolicy(settings).asksAboutPhone(selected)) &&
                preview?.durationProblem == NightDurationProblem.CONFIRM_WAKE) {
                val request = CommandRequest(Command.START_NIGHT, selected.id, target,
                    expected = null, requireIdentity = true, reviewedProfileHash = reviewedProfileHash(selected),
                    reviewedWakePreference = settings.wakePreference)
                confirmProtectionWake = WakeReviewOffer(request, preview.wake.time,
                    alarm?.takeIf { preview.phoneSuggestion?.isEqual(it.time) == true }, explanation, plan != null)
            } else if (needsWake) {
                wakeOfferProfile = selected.id
                wakeOfferHash = reviewedProfileHash(selected)
                wakeOfferTarget = target
            } else if (AlarmPolicy(settings).requiresWakeConfirmation(selected) && preview?.wake?.fromAlarm == true && alarm != null) {
                model.runCaptured(CommandRequest(Command.START_NIGHT, selected.id, target,
                    expected = null, requireIdentity = true, reviewedProfileHash = reviewedProfileHash(selected),
                    reviewedGuardedAlarm = alarm, reviewedWakePreference = settings.wakePreference))
            } else if (settings.wakePreference != WakePreference.FOLLOW_PHONE || !selected.wakeSource.useAlarm) {
                model.runCaptured(CommandRequest(Command.START_NIGHT, selected.id, target,
                    expected = null, requireIdentity = true, reviewedProfileHash = reviewedProfileHash(selected),
                    reviewedWakePreference = settings.wakePreference, reviewedWakeOverride = wakeOverride?.wakeAt))
            } else model.run(Command.START_NIGHT, selected.id)
        }
    }
    val later = plan?.start?.isAfter(now.plusMinutes(1)) == true
    val startLabel = when {
        reviewingUsual -> stringResource(R.string.quiet_confirm_wake)
        needsWake -> stringResource(R.string.tonight_choose_wake_and_start)
        later -> stringResource(R.string.tonight_start_at, Format.dayClock(plan!!.start))
        else -> stringResource(R.string.tonight_start_now)
    }
    val turnOff = stringResource(R.string.guard_turn_off)
    val endAction = { guard.confirm(turnOff) {
        startGuard.stopped(android.os.SystemClock.uptimeMillis())
        model.run(Command.END_NIGHT)
    } }
    val stopOutput: () -> Unit = {
        val request = model.graph.actions.capture(Command.OFF, requireIdentity = true).copy(deviceId = target)
        guard.confirm(turnOff) { model.runCaptured(request.copy(replacementConfirmed = request.expected != null)) }
    }
    val awaiting = night == null && tap != null && !tap.off && progress != null
    var heroBottom by remember { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
    var viewportTop by remember { mutableFloatStateOf(0f) }
    // Swap the last action-sized strip of artwork for the compact row. Both are measured
    // in the same outer coordinate space, independent of how much of the body has scrolled.
    val pinPadding = 5.dp
    val pinInset = 4.dp
    val collapsedHeight = with(LocalDensity.current) { (48.dp + (pinPadding + pinInset) * 2).toPx() }
    var pinPixels by remember { mutableIntStateOf(0) }
    val above by remember(scroll, collapsedHeight) {
        derivedStateOf { heroBottom <= viewportTop + collapsedHeight && scroll.value > 0 }
    }
    val pin = above && !firstRun && night?.isNap != true && night?.isQuickPreset != true &&
        (night != null || profile != null) && LocalConfiguration.current.screenHeightDp >= 520 &&
        LocalConfiguration.current.screenWidthDp >= 360 && LocalDensity.current.fontScale <= 1.25f
    // Distinguish a different start target only while Resume is available. A pending
    // Resume or a usual wake awaiting confirmation is not a new wake.
    val newNight = retainedWake != null && progress == null && !needsWake && plan != null &&
        !plan.wake.isEqual(retainedWake)
    val pinWake = when {
        newNight && stableHeader -> plan?.airflowWake()
        night == null && resuming == null && preview?.wake?.fromAlarm == true -> Format.alarmDisplayTime(preview.wake.time)
        else -> plannedWake
    }
    val napActions: @Composable () -> Unit = {
        QuickNapControls(model, settings, chosen, alarm, guard, busy, wakeStart != null,
            { wakeOfferProfile = null }, resumeAction = if (idleOffer != null && progress == null) ({ TonightResumeAction(model, guard, idleOffer) }) else null) {
            wakeStart?.let(pickWakeThen)
        }
    }
    // A selected unit can already be running before every phone option is configured.
    // Keep the first-use route and explicit setup requests, but do not bury End under setup.
    val setupFirst = night == null && (settings.targetDevice == null || fullSetup) &&
        remoteMode == null && !awaiting
    val setupCards = remember(model) { androidx.compose.runtime.movableContentOf {
        RestoreOfferCard(model)
        SetupChecklistCard(model)
    } }
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxSize()) {
    // Reserve the same space through Start and Stop. Measure the viewport after the app bars,
    // independent of the number of reports, which arrive asynchronously.
    val insetLayout = compactPanel && maxHeight < 738.dp && LocalDensity.current.fontScale <= 1.05f
    val rowGap = if (insetLayout) 5.dp else 6.dp
    val changedFrom = rememberWakeChange(plan?.takeIf {
        !awaiting && resuming == null && (night == null ||
            confirmed && night.pending == null && !night.isNap && !night.isQuickPreset && !night.isTestRun && !night.trackingManual)
    }, night?.profileId ?: profile?.id, target, night?.recordId ?: settings.manualNightDate(now).toString())
    // A wake comparison can also be caused by a phone alarm. It is not proof of a local stage edit.
    val tonightEdits = when {
        night == null -> modified && resuming == null && frozen == null
        !confirmed || night.isNap || night.isQuickPreset || night.isTestRun || night.trackingManual -> false
        else -> plan != null && plan == runningEvidence.confirmedPlan &&
            (plan.steps.any { it.fanSource != null } || plan.quietLimit != null)
    }
    val changeLabel = when {
        tonightEdits -> R.string.lake_this_run
        changedFrom != null -> R.string.motion_changes
        else -> null
    }
    val wideHeader = maxWidth / LocalDensity.current.fontScale >= 358.dp
    Column(Modifier.fillMaxSize().onGloballyPositioned { viewportTop = it.positionInRoot().y }) {
    if (pin) {
        val shape = RoundedCornerShape(20.dp)
        Row(Modifier.fillMaxWidth().onSizeChanged { pinPixels = it.height }
            .padding(horizontal = 16.dp, vertical = pinPadding).shadow(5.dp, shape).background(tokens.surface, shape).border(1.dp, tokens.outline, shape)
            .padding(horizontal = 12.dp, vertical = pinInset).heightIn(min = 48.dp).testTag("tonight-pinned"),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(when {
                    runningEvidence.confirmedPause -> R.string.tonight_planned_pause
                    newNight -> R.string.review_new_night
                    else -> R.string.wake_tonight_heading
                }), color = tokens.ink2, style = MaterialTheme.typography.labelMedium)
                pinWake?.let { Text(Format.clock(it), color = tokens.ink, style = MaterialTheme.typography.titleLarge) }
            }
            if (cancelling) TextButton(onClick = { tap.cancelWaiting() },
                    modifier = Modifier.testTag("pinned-cancel"), contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(stringResource(android.R.string.cancel))
                }
                if (awaiting || remoteMode != null) {
                    OutlinedButton(onClick = stopOutput, modifier = Modifier.testTag("pinned-off")) {
                        Text(stringResource(R.string.runtime_command_off))
                    }
                } else if (night == null) Button(onClick = startAction, enabled = startEnabled,
                modifier = Modifier.testTag("pinned-start").heightIn(min = 48.dp).weight(1.55f),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text(if (!needsWake && !later) stringResource(R.string.tonight_pin_start) else startLabel)
            } else OutlinedButton(onClick = endAction, modifier = Modifier.testTag("pinned-end").heightIn(min = 48.dp)) {
                Text(stringResource(R.string.parity_end_night), color = if (tokens.dark) Color(0xFFFFB3A8) else tokens.bad)
            }
        }
    }
    // Keep the full-height density decision above. Only the scroll viewport ends above feedback.
    Column(Modifier.fillMaxWidth().weight(1f).padding(bottom = feedbackHeight)
        .verticalScroll(scroll).testTag("tonight-content")
        .layout { measurable, constraints ->
            // Subtract the pinned row from the off-screen portion of the body, not from
            // the visible programme. The scroll extent and content under the finger stay put.
            val page = measurable.measure(constraints)
            val replaced = if (pin) pinPixels.coerceAtMost(page.height) else 0
            layout(page.width, page.height - replaced) { page.placeRelative(0, -replaced) }
        }
        .padding(horizontal = 16.dp).padding(top = if (insetLayout) 5.dp else 9.dp,
            bottom = if (insetLayout) 3.dp else 6.dp),
        verticalArrangement = Arrangement.spacedBy(if (night == null || compactRun) rowGap else 14.dp)) {
        if (firstRun) {
            SetupChecklistCard(model, firstRun = true, onSchedule = onOpenSchedule, onReminders = onOpenAlarmSettings)
            RestoreOfferCard(model)
            return@Column
        }
        if (!compactPanel) StatusLine(model, onOpenReport)
        BluetoothBanner(model)
        if (setupFirst) setupCards()

        if (night?.isNap == true) NapRunningHero(model, night, chosen, runningEvidence, busy)
        else if (night?.isQuickPreset == true) PresetTonightHero(model, night, chosen, runningEvidence, guard, busy)
        else LakePanel(compact = compactPanel, insetLayout = insetLayout, modifier = Modifier.onGloballyPositioned {
            heroBottom = it.positionInRoot().y + it.size.height
        }) {
            val applied = runningEvidence.confirmedPlan
            val i = runningEvidence.stepIndex ?: refresh.heldIndex
            val current = i?.let { applied?.steps?.getOrNull(it) }
            val confidence = (nightStatus.confidence ?: night?.confidence)
                ?.takeIf { night != null && DeviceId.same(night.deviceId, target) } ?: Confidence.UNKNOWN
            val title = when {
                progress != null -> progress
                night != null -> stringResource(tonightHeroTitle(current?.step?.mode, confidence,
                    night.pending?.kind, refresh.state))
                remoteMode != null -> null
                idleOffer != null -> stringResource(R.string.lake_stopped)
                else -> null
            }
            if (!stableHeader) TonightHeading(title, positive = progress == null && current?.step?.mode?.usesFan == true &&
                confidence == Confidence.CONFIRMED && refresh.state != TonightRefreshState.UNAVAILABLE,
                manual = remoteMode, remote = onOpenRemote, off = stopOutput,
                cancel = if (cancelling && !pin) ({ tap.cancelWaiting() }) else null)
            val wake = when {
                plannedWake == null -> null
                night == null && resuming == null && preview?.wake?.fromAlarm == true -> Format.alarmDisplayTime(plannedWake)
                night?.wakeOrigin == WakeOrigin.ALARM && applied?.wake?.isEqual(plannedWake) == true ->
                    Format.alarmDisplayTime(plannedWake)
                else -> plannedWake
            }
            val source = when {
                resuming != null -> stringResource(R.string.quiet_saved_night)
                current != null && !current.step.mode.usesFan -> stringResource(R.string.bedside_stage_off_until, Format.clock(current.endsAt))
                current != null -> stringResource(R.string.run_status_with_fan,
                    stepText(current.step, settings.fahrenheit), (current.step.fanStep + 1) * 5)
                night != null -> stringResource(R.string.quiet_planned)
                explanation.wakeOrigin == WakeOrigin.ALARM ->
                    io.github.willzy12h.nocturne.night.alarmSourceName(context, alarm?.identifiedCreator)
                explanation.usualWakeToConfirm -> stringResource(R.string.wake_usual)
                else -> explanation.wakeOrigin?.let { wakeOriginLabel(it, WakeLabelStyle.HEADLINE) }
                    ?: stringResource(R.string.wake_details)
            }
            if (stableHeader) {
                ReviewHeader(plan, profileName, night, settings, runningEvidence, title, source, startLabel, startEnabled,
                    startAction, endAction,
                    cancel = if (cancelling && !pin) ({ tap.cancelWaiting() }) else null,
                    pendingOff = stopOutput.takeIf { awaiting }, newNight = newNight,
                    sourceDetails = if (night == null && !awaiting) ({ wakeDetails = true }) else null)
            } else {
            if (night?.isTestRun != true && night?.trackingManual != true) {
                TonightClock(wake, source, regularSize, night != null, newNight,
                    if (night == null && tap == null) ({ wakeDetails = true }) else pickWake.takeIf { night != null && overridable && !busy })
            } else TonightRunningWake(night, runningEvidence, now, pickWake.takeIf { overridable })
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val primary = Modifier.heightIn(min = 48.dp).then(if (regularSize) Modifier.fillMaxWidth(.57f) else Modifier)
                val padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                if (night == null) {
                    if (profile != null) Button(modifier = primary.testTag("tonight-start"),
                        shape = RoundedCornerShape(50), contentPadding = padding, onClick = startAction,
                        enabled = startEnabled) { Text(startLabel, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
                    if (awaiting) {
                        TextButton(modifier = Modifier.testTag("tonight-pending-off"), onClick = stopOutput) {
                            Text(stringResource(R.string.runtime_command_off))
                        }
                    } else if (overridable) TextButton(modifier = Modifier.testTag("tonight-set").heightIn(min = 48.dp), enabled = tap == null, onClick = {
                        if (wakeOverride != null || temporaryWakeWindow != null) model.setTonightWake(null, null, target)
                        else if (canWindow) editingWakeMenu = true
                        else pickWake()
                    }) {
                        Text(stringResource(if (wakeOverride == null && temporaryWakeWindow == null)
                            R.string.tonight_set_wake else R.string.quiet_clear))
                    }
                } else {
                    Button(onClick = endAction, modifier = primary.testTag("tonight-end-night"),
                        shape = RoundedCornerShape(50), contentPadding = padding,
                        colors = ButtonDefaults.buttonColors(containerColor = if (tokens.dark) Color(0xFF552A3A) else Color(0xFFFFE3E3),
                            contentColor = if (tokens.dark) Color(0xFFFFDED9) else Color(0xFF712431))) {
                        Text(stringResource(R.string.parity_end_night))
                    }
                    TemporaryChangeAction(model, compact = regularSize)
                }
            }
            }
        }

        if (compactRun && !stableHeader) TonightStepSummary(plan, runningEvidence, settings.fahrenheit)

        if (night?.isQuickPreset != true) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).lakeSurface()
            .border(1.dp, tokens.outline, RoundedCornerShape(20.dp))
            .padding(horizontal = 13.dp, vertical = when { insetLayout -> 2.dp; compactPanel -> 6.dp; else -> 12.dp })
            .testTag("tonight-card"), verticalArrangement = Arrangement.spacedBy(when {
                insetLayout -> 1.dp
                compactPanel -> 4.dp
                else -> 8.dp
            })) {
            if (plan != null) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    val name = when {
                        night?.isNap == true -> R.string.bedside_nap_programme
                        night != null && !stableHeader && runningEvidence.stepIndex == null && refresh.heldIndex == null ->
                            R.string.midnight_planned_programme
                        !stableHeader && !compactPanel -> R.string.midnight_night_programme
                        else -> R.string.review_programme
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(name), style = MaterialTheme.typography.titleMedium, color = tokens.ink)
                        if (!wideHeader && tonightEdits && stableHeader)
                            Text(stringResource(R.string.lake_this_run), style = MaterialTheme.typography.labelMedium, color = tokens.ink2)
                    }
                    if (wideHeader && changeLabel != null) TextButton(
                        onClick = { review.details = true },
                        modifier = Modifier.testTag("programme-changes"),
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) { Text(stringResource(changeLabel), style = MaterialTheme.typography.labelMedium) }
                    val state = stringResource(if (showDetail) R.string.weekly_expanded else R.string.weekly_collapsed)
                    val label = stringResource(if (showDetail) R.string.parity_settings_hide_details else R.string.parity_show_detail)
                    TextButton(onClick = { review.details = !showDetail }, modifier = Modifier.testTag("tonight-detail-toggle")
                        .semantics {
                            stateDescription = state
                            onClick(label = label, action = null)
                        }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text(stringResource(R.string.lake_details), color = tokens.readableText(tokens.accent, tokens.surface))
                    }
                }
            }
            if (night == null) {
                val day = settings.manualNightDate(now).dayOfWeek
                val scope = editScope ?: if (modified) stringResource(R.string.lake_edited_scope)
                    else if (tonightChoice != null) tonightChoiceLabel(tonightChoice, now)
                    else if (profile == null) stringResource(R.string.tonight_no_schedule)
                    else if (settings.effectiveWeeklySchedule(profiles).profileIdFor(day) == profile.id)
                        stringResource(R.string.tonight_from_weekly_schedule, weekdayName(day))
                    else stringResource(R.string.tonight_from_fallback)
                if (!stableHeader) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(profileName, Modifier.testTag("tonight-profile-name").semantics { heading() },
                            color = tokens.ink, style = MaterialTheme.typography.titleLarge)
                        Text(scope, Modifier.testTag("tonight-profile-scope"), color = tokens.ink2,
                            style = MaterialTheme.typography.labelSmall)
                    }
                    if (profiles.isNotEmpty() && !awaiting) AccentLink(stringResource(R.string.parity_change),
                        { choiceDraft = chosen?.id; choosing = true }, Modifier.testTag("tonight-change"))
                }
            }
            if (night != null && !night.isNap) {
                TonightRunningStatus(night, nightStatus, runtime, settings, profileName, phoneAlarm, runningEvidence, now,
                    showReading = !compactRun, refreshState = refresh.state, heroShowsStatus = true, compact = compactRun,
                    editScope = editScope, nameInHeader = stableHeader)
                if (night.profile != null && profile != null && profile != night.profile && night.pending?.kind != ChangeKind.REAPPLY)
                    Note(stringResource(R.string.tonight_edits_next_night, profile.name))
                night.temporary?.takeIf { confirmed && !night.trackingManual && now.isBefore(ZonedDateTime.parse(it.until)) }?.let {
                    Note(stringResource(R.string.temporary_planned, Format.dayClock(it.until)))
                }
            }
            val end = if (night != null) manualLabel?.let { label -> runCatching { PlanEnd(label, ZonedDateTime.parse(night.endsAt)) }.getOrNull() } else null
            // Routine phone-alarm information stays available in Details without
            // inserting a new row as the programme starts. Keep warnings on Tonight.
            @Composable fun wakeFacts() {
                val wakeGuard = (night?.wakeLocked == true ||
                    (night == null && profile?.let { AlarmPolicy(settings).requiresWakeConfirmation(it) } == true) ||
                    night?.profile?.wakeSource?.usesWakeGuard == true || profile?.wakeSource?.usesWakeGuard == true) &&
                    night?.isNap != true && night?.isQuickPreset != true && night?.isTestRun != true
                val clearWake = night != null && wakeOverride != null && overridable
                val compactWakeActions = compactIdle && clearWake && (wakeGuard || showAlarmRow)
                val clearWakeLabel = stringResource(if (wakeGuard) R.string.guard_clear_preview else R.string.tonight_clear_wake)
                if (wakeGuard && night != null) {
                    val reported = alarm
                    Note(if (reported == null) stringResource(R.string.guard_phone_none) else
                        stringResource(R.string.guard_phone_reports, Format.alarmDayClock(reported.time),
                            io.github.willzy12h.nocturne.night.alarmSourceName(context, reported.identifiedCreator)))
                    if (alarm != null && explanation.reason !in setOf(
                            io.github.willzy12h.nocturne.night.AlarmReason.ELIGIBLE,
                            io.github.willzy12h.nocturne.night.AlarmReason.NO_ALARM))
                        Note(explanation.description(context, includeActionHint = false))
                } else if (!compactIdle && (wakeGuard || showAlarmRow)) {
                    val displayedWake = explanation.wakeAt?.let { plan?.wake?.isEqual(it) } == true
                    val reported = if (wakeGuard) {
                        val next = alarm
                        if (next == null) stringResource(R.string.guard_phone_none) else
                            stringResource(R.string.guard_phone_reports, Format.alarmDayClock(next.time),
                                io.github.willzy12h.nocturne.night.alarmSourceName(context, next.identifiedCreator))
                    } else null
                    val guardedOutcome = when {
                        !wakeGuard -> null
                        needsWake -> stringResource(R.string.guard_waits_for_choice)
                        plan != null -> stringResource(R.string.guard_will_use,
                            if (preview?.wake?.fromAlarm == true) Format.alarmDayClock(plan.wake) else Format.dayClock(plan.wake))
                        else -> null
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.weight(1f)) {
                            AlarmExplanationLine(explanation, displayedWake, { review.details = false; openExplanation() },
                                reportedPhone = reported, guardedOutcome = guardedOutcome)
                        }
                        if (compactWakeActions) TextButton(onClick = { model.setTonightWake(null, night?.identity, target) }) {
                            Text(clearWakeLabel)
                        }
                    }
                }
                val separateClear = clearWake && !compactWakeActions
                if (separateClear) TextButton(onClick = { model.setTonightWake(null, night?.identity, target) }) {
                    Text(clearWakeLabel)
                }
            }
            plan?.let { p ->
                val alarmWake = night?.isNap != true && explanation.wakeOrigin == WakeOrigin.ALARM &&
                    explanation.wakeAt?.isEqual(p.wake) == true
                val wakeTime = if (alarmWake) Format.alarmDayClock(p.wake) else Format.dayClock(p.wake)
                val origin = night?.wakeOrigin ?: preview?.wake?.origin ?: WakeOrigin.PROFILE_DEFAULT
                val wakeSource = if (night?.isNap == true) R.string.nap_wake else when (origin) {
                    WakeOrigin.PROFILE_DEFAULT -> R.string.gpt12_wake_profile_fallback
                    WakeOrigin.OVERRIDE -> R.string.gpt12_wake_override
                    WakeOrigin.ALARM -> R.string.gpt12_wake_next_alarm
                    WakeOrigin.AUTO_START -> R.string.wake_origin_auto_start
                }
                val summary = planSummary(p, settings.fahrenheit)
                val choose: ((Int) -> Unit)? = if (night?.isTestRun == true) null else { i ->
                    review.select(owner, if (index == i) null else p.firstStageNumber + i)
                }
                TonightProgrammeBar(p, runningEvidence.stepIndex.takeIf { runningEvidence.confirmedPlan == p },
                    fahrenheit = settings.fahrenheit, byDuration = settings.stageBarsByDuration,
                    selected = index, insetLayout = insetLayout, captionBelow = compactIdle || stableHeader, onChoose = choose)
                // Keep the closing frame on its own stage. During exit it cannot submit an edit.
                var closingNumber by remember(owner) { mutableStateOf<Int?>(null) }
                if (index != null) androidx.compose.runtime.SideEffect { closingNumber = p.firstStageNumber + index }
                LakeDisclosure(index != null) {
                    val shown = index ?: closingNumber?.minus(p.firstStageNumber)?.takeIf { it in p.steps.indices }
                    if (shown != null) androidx.compose.runtime.key(owner, p.firstStageNumber + shown) {
                        StageBreakdown(model, p, profile, night, runningEvidence, settings,
                            index = shown, allowPlanned = (!needsWake || reviewingUsual) && !awaiting, open = index != null)
                    }
                }
                if (index != null && needsWake) Note(stringResource(R.string.lake_confirm_stage))
                if (!stableHeader && compactIdle && index == null) {
                    Text(androidx.compose.ui.res.pluralStringResource(R.plurals.stage_chart_caption, p.steps.size, p.steps.size),
                        color = tokens.ink2, style = MaterialTheme.typography.labelMedium)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Tick(stringResource(R.string.parity_bed, Format.clock(p.start)), Modifier.weight(1f), TextAlign.Start)
                        val wakeControl = Modifier.weight(1.25f).testTag("tonight-fixed-wake")
                            .then(if (overridable) Modifier.clickable(onClick = pickWake) else Modifier)
                        Tick(stringResource(R.string.parity_wake, wakeTime), wakeControl, TextAlign.Center)
                        Tick(stringResource(R.string.studio_off_at, Format.clock(p.end)), Modifier.weight(1.25f), TextAlign.End)
                    }
                    androidx.compose.material3.HorizontalDivider(color = tokens.hairline)
                } else if (!stableHeader && (night != null || index == null || showDetail)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val tick = Modifier.weight(1f)
                        Tick(when {
                                night != null && runningEvidence.confirmedPlan != null ->
                                    stringResource(R.string.tonight_running_started_at, Format.clock(night.startedAt))
                                night?.isNap == true && confirmed -> Format.clock(night.startedAt)
                                night != null -> Format.clock(p.start)
                                else -> stringResource(R.string.parity_bed, Format.clock(p.start))
                            }, tick, TextAlign.Start)
                        TonightTimeTick(runningEvidence, phoneTime, summary.orEmpty(), tick)
                        val wakeLabel = if (night != null) wakeTime else stringResource(R.string.parity_wake, wakeTime)
                        val wakeTick = when {
                            end != null -> "${end.label} ${Format.clock(end.at)}"
                            runningEvidence.confirmedPlan != null -> stringResource(R.string.run_status_planned_off, Format.dayClock(runningEvidence.confirmedPlan.end))
                            showAlarmRow && night == null && explanation.unnamedOffer == null -> wakeLabel
                            else -> "$wakeLabel\n${stringResource(wakeSource)}"
                        }
                        val wakeControl = if (showRunningFacts || night?.isNap == true || (night != null && !night.isTestRun && !night.trackingManual)) Modifier else Modifier.testTag("tonight-fixed-wake")
                            .then(if (overridable) Modifier.clickable(onClick = pickWake) else Modifier)
                        Tick(wakeTick, tick.then(wakeControl), TextAlign.End)
                    }
                }
                val selected = night?.profile ?: profile
                if (end == null && phoneAlarm != null) {
                    if (selected != null && night?.isTestRun != true && night?.isQuickPreset != true &&
                        night?.trackingManual != true && p.hasMinuteChoice(phoneAlarm, origin)) {
                        WakeReview(model, selected, p, night, settings, phoneAlarm, now,
                            overridable && !busy && !awaiting && night?.pending == null)
                    } else if (!phoneAlarm.isEqual(p.wake)) {
                        Note(stringResource(R.string.tonight_separate_phone_alarm, Format.alarmDayClock(phoneAlarm)))
                    }
                }
                if (showDetail) ProgrammeDetails(p, settings, now,
                    canRehearse = night?.isNap != true && night?.isTestRun != true && night?.trackingManual != true,
                    dismiss = { review.details = false }) {
                    if (changedFrom != null) WakeChangeSummary(changedFrom, p)
                    if (night != null && stableHeader) Text(stringResource(wakeSource),
                        Modifier.testTag("programme-wake-source"), color = tokens.ink2, style = MaterialTheme.typography.bodyMedium)
                    if (stableHeader && night == null) {
                        val day = settings.manualNightDate(now).dayOfWeek
                        Text(if (tonightChoice != null) tonightChoiceLabel(tonightChoice, now)
                            else if (settings.effectiveWeeklySchedule(profiles).profileIdFor(day) == profile.id)
                                stringResource(R.string.tonight_from_weekly_schedule, weekdayName(day))
                            else stringResource(R.string.tonight_from_fallback), Modifier.testTag("tonight-profile-scope"),
                            style = MaterialTheme.typography.labelMedium, color = tokens.ink2)
                    }
                    val changed = p.steps.count { it.fanSource != null }
                    if (changed > 0) Text(stringResource(R.string.motion_edits, changed, p.steps.size),
                        color = tokens.ink, style = MaterialTheme.typography.bodyMedium)
                    ProgrammeResetControls(model, p, settings, profile, night, runningEvidence, index, now,
                        !busy && !awaiting && (!needsWake || reviewingUsual)) { review.details = false }
                    if (night == null && profile != null) {
                        TextButton(onClick = { review.details = false; onEdit(profile) }, enabled = !busy,
                            modifier = Modifier.testTag(if (index == null) "lake-edit-saved-preview" else "lake-edit-saved")) {
                            Text(stringResource(R.string.lake_saved))
                        }
                    }
                    if (night?.isTestRun != true) {
                        StageWidthOptions(model, settings)
                        Note(stringResource(R.string.stage_fan_off_hint))
                    }
                    if (night?.hasClockTimedNap == true && confirmed)
                        Note(stringResource(R.string.nap_actual_start, Format.clock(night.startedAt)))
                    if (night != null && stableHeader) {
                        wakeFacts()
                        TonightAfterWake(night, runningEvidence, settings, now)
                        if (confirmed) NightRecoveryControls(model, night, guard, now, showIdleResume = false)
                    }
                    PlanCard(p, settings, night?.wakeOrigin ?: preview?.wake?.origin ?: WakeOrigin.PROFILE_DEFAULT,
                        now = runningEvidence.markerAt, end = end, middle = night?.profile?.middle ?: profile?.middle,
                        alarmWake = alarmWake,
                        onEditPhase = if (profile == null || night?.isNap == true) null else { block, at ->
                            review.details = false
                            editPhase(block, at)
                        })
                }
            } ?: if (night == null) Text(if (preview?.durationProblem ==
                    io.github.willzy12h.nocturne.core.plan.NightDurationProblem.CONFIRM_WAKE)
                    stringResource(R.string.guard_confirm_time, Format.dayClock(preview.wake.time))
                else if (needsWake) stringResource(R.string.tonight_wake_out_of_range,
                    Format.dayClock(preview!!.wake.time)) else preview?.refusalReason.orEmpty(),
                color = MaterialTheme.colorScheme.onSurface) else Unit
            if (night == null && plan == null && profile != null && preview != null &&
                preview.durationProblem != NightDurationProblem.CONFIRM_WAKE)
                WakeAlternatives(model, profile, settings, now, preview.wake.time, !busy)
            if (!stableHeader || night == null) wakeFacts()
            if (night != null && !stableHeader) {
                TonightAfterWake(night, runningEvidence, settings, now)
                if (overridable && !showRunningFacts) AccentLink(stringResource(R.string.parity_change_wake), pickWake)
            }
            else plan?.takeIf { !stableHeader && !compactIdle }?.let { p ->
                val modes = p.steps.filter { it.block == Block.AFTER_WAKE }.map { it.step.mode }.distinct()
                val endTime = Format.dayClock(p.end)
                Note(when {
                    modes.isEmpty() || modes.singleOrNull() == Mode.STANDBY -> stringResource(R.string.tonight_after_wake_off, endTime)
                    modes.size == 1 -> stringResource(R.string.tonight_after_wake_mode, modeName(modes.single()), endTime)
                    else -> stringResource(R.string.tonight_after_wake_steps, endTime)
                })
            }
            val followSchedule = night == null && tonightChoice != null
            if (followSchedule) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { model.updateSettings { it.followSchedule() } }) {
                    Text(stringResource(R.string.tonight_follow_schedule))
                }
            }
        }

        if (stableHeader) ProgrammeTools(model, plan, night, enabled = !busy && !awaiting,
            setTonight = { choiceDraft = chosen?.id; choosing = true },
            pickWake = if (!overridable) null else if (night == null && canWindow)
                ({ editingWakeMenu = true }) else pickWake,
            planned = night != null && runningEvidence.stepIndex == null,
            wakeLabel = when {
                night != null || resuming != null || intention != null -> R.string.parity_wake
                reviewingUsual || explanation.usualWakeToConfirm -> R.string.review_alarm_usual
                preview?.wake?.origin == WakeOrigin.ALARM -> R.string.review_alarm_from_phone
                preview?.wake?.origin == WakeOrigin.OVERRIDE -> R.string.review_alarm_override
                preview?.wake?.origin == WakeOrigin.PROFILE_DEFAULT && settings.wakePreference == WakePreference.SCHEDULE &&
                    profile.wakeSource.useAlarm -> R.string.wake_schedule_label
                preview?.wake?.origin == WakeOrigin.PROFILE_DEFAULT -> R.string.review_alarm_from_profile
                else -> R.string.parity_wake
            })
        if (night?.isNap != true) napActions()
        wakeOverride?.takeIf { night != null && !night.isNap && !night.isQuickPreset && (!compactRun || showDetail) }?.let { override ->
            runCatching { ZonedDateTime.parse(override.expiresAt) }.getOrNull()?.let { lapses ->
                Note(stringResource(R.string.override_expiry, Format.clock(lapses), lapses.format(DateTimeFormatter.ofPattern("EEE d MMM"))))
            }
        }
        if (night != null) {
            if (night.confidence == Confidence.UNKNOWN && nightStatus.reason.isNullOrBlank() &&
                !night.isNap && !night.isQuickPreset && DeviceId.same(night.deviceId, target))
                Note(stringResource(R.string.quiet_check_before_another))
            if (!stableHeader || !confirmed) NightRecoveryControls(model, night, guard, now, showIdleResume = false)
        }

        if (night == null) TonightScheduledStart(model, now)

        val banner = UnreadableBannerState(unreadable, restoreUnfinished, originalsBlocked)
        UnreadableDataBanner(banner, onDismiss = model::dismissUnreadable,
            onRestore = onOpenBackups.takeIf { banner.offersRestore }, onAcceptLoss = model::acceptLostOriginals)
        runtime.unresolvedSlotWrite?.takeIf { DeviceId.same(it.deviceId, settings.deviceId()) }?.let {
            SlotWriteNotice(it, onChecked = model::acknowledgeSlotWrite)
        }
        if (!setupFirst) setupCards()
        // Last night stays apart from tonight's controls, below them.
        val preferences = remember(context) {
            context.applicationContext.getSharedPreferences("tonight-display", android.content.Context.MODE_PRIVATE)
        }
        var recapExpanded by remember(preferences) {
            mutableStateOf(preferences.getBoolean("morning-recap-expanded", false))
        }
        if (night?.isTestRun != true && night?.isQuickPreset != true) {
            val morningToggle: (@Composable (Modifier, Boolean) -> Unit)? =
                if (night != null || recap == null) null else { modifier, paired ->
                    TonightHistoryAction(
                        title = stringResource(R.string.review_morning),
                        dawn = true, expanded = recapExpanded, modifier = modifier, paired = paired,
                    ) {
                        recapExpanded = !recapExpanded
                        preferences.edit { putBoolean("morning-recap-expanded", recapExpanded) }
                    }
                }
            // Both presentations share one read. A returning scroll position must not be clamped to
            // a shorter page while Health Connect is checked again. Retain geometry only, no records.
            val sleepData = rememberSleepDays(model, io.github.willzy12h.nocturne.sleep.SleepInsights.RECENT_NIGHTS + 1)
            // Keep the actions in place as a stage opens. Larger text gets separate full-width rows.
            val paired = insetLayout && this@BoxWithConstraints.maxWidth >= 390.dp
            if (sleepData.availability == null && !sleepData.healthOff && review.disclosureHeight > 0) {
                androidx.compose.foundation.layout.Spacer(
                    Modifier.height(with(LocalDensity.current) { review.disclosureHeight.toDp() }))
            } else {
                Column(Modifier.fillMaxWidth().onSizeChanged { review.disclosureHeight = it.height },
                    verticalArrangement = Arrangement.spacedBy(if (insetLayout) 4.dp else 6.dp)) {
                    TonightHistory(model, onOpenSleep, review, sleepData, recap?.id?.takeIf { night == null && recapExpanded },
                        paired, morningToggle) {
                        if (night == null && recap != null) LakeDisclosure(recapExpanded) {
                            val openRecord = {
                                model.selectedSleepSession.value = "bedjet:" + recap.id
                                onOpenSleep()
                            }
                            MorningRecap(model, recap, now, openRecord)
                            sleepData.days.firstOrNull { it.record?.id == recap.id }?.let { day ->
                                LastNightOverview(day, sleepData, now.toLocalDate(), now.zone, openRecord)
                            }
                        }
                    }
                }
            }
        }
        // UX-01: once a BedJet is chosen the picker lives in Settings; it returns here if the target is removed.
        if (settings.targetDevice == null) BedJetPicker(model, compact = true)
    }

    }
    BusyIndicator(model)
    }

    if (choosing && night == null) {
        val reviewed = remember { settings }
        val enteredAt = remember { now }
        var draftWake by rememberSaveable { mutableStateOf<String?>(null) }
        var clearOverride by rememberSaveable { mutableStateOf(false) }
        var picking by rememberSaveable { mutableStateOf(false) }
        val exact = draftWake?.let(ZonedDateTime::parse)
        val draft = when {
            clearOverride -> reviewed.clearWakeOverride()
            exact != null -> reviewed.setWakeOverride(exact, enteredAt)
            else -> reviewed
        }
        val wake = draft.resolveWakeOverride(now)?.let { ZonedDateTime.parse(it.wakeAt) }
        if (picking) {
            val initial = wake ?: plannedWake ?: now
            WakeTimePicker(stringResource(R.string.wake_exact_time), initial.hour * 60 + initial.minute, { picking = false }) {
                draftWake = WakeResolver.nextOccurrence(it, model.now()).toString()
                clearOverride = false
                picking = false
            }
        }
        AlertDialog(onDismissRequest = { choosing = false },
        title = { Text(stringResource(R.string.parity_choose_profile)) },
        text = {
            Column {
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 340.dp).selectableGroup()
                    .testTag("tonight-profile-list")) {
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AccentLink(if (wake == null) stringResource(R.string.wake_exact_time)
                                else stringResource(R.string.parity_wake, Format.dayClock(wake)),
                                { picking = true }, Modifier.testTag("choice-wake"))
                            if (wake != null || draft.wakeWindow(now) != null) AccentLink(
                                stringResource(R.string.wake_use_default_action), { draftWake = null; clearOverride = true },
                                Modifier.testTag("choice-wake-clear"))
                        }
                    }
                    items(profiles, key = { it.id }) { p ->
                        val selected = choiceDraft == p.id
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = { choiceDraft = p.id })
                            .testTag("tonight-choose-${p.id}"), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selected, onClick = null, colors = nocturneRadioColors())
                            Column(Modifier.weight(1f).padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
                                Text(p.name)
                                val candidate = NightPreview.forStartNow(p, now, alarm?.time, draft.resolveWakeOverride(now),
                                    draft, alarm?.creator, tonightFans = true)
                                val candidateExplanation = AlarmExplanation.resolve(draft, p, now, alarm, null,
                                    runtime, nightStatus, previewWake = candidate.wake)
                                Text(if (candidate.wake.fromAlarm) Format.alarmDayClock(candidate.wake.time) else Format.dayClock(candidate.wake.time), style = MaterialTheme.typography.labelLarge)
                                Text(candidateExplanation.startNowDescription(context, candidateExplanation.isStrayAlarm(clockApps, calendarApps)),
                                    style = MaterialTheme.typography.bodyMedium)
                                candidate.plan?.let {
                                    val summary = profileSummary(p)
                                    NightBar(it, null, Modifier.testTag("picker-timeline-${p.id}")
                                        .semantics { contentDescription = summary }, fahrenheit = settings.fahrenheit,
                                        byDuration = settings.stageBarsByDuration, mini = true)
                                }
                            }
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    profiles.firstOrNull { it.id == choiceDraft }?.let { selected ->
                        AccentLink(stringResource(R.string.action_edit), { choosing = false; onEdit(selected) })
                    }
                    AccentLink(stringResource(R.string.weekly_edit_schedule), { choosing = false; onOpenSchedule() },
                        Modifier.testTag("tonight-picker-schedule"))
                }
            }
        },
        confirmButton = {
            TextButton(enabled = profiles.any { it.id == choiceDraft }, modifier = Modifier.testTag("tonight-picker-use"), onClick = {
                profiles.firstOrNull { it.id == choiceDraft }?.let { selected ->
                    model.chooseTonight(selected, reviewed, enteredAt, exact, clearOverride)
                }
                choosing = false
            }) { Text(stringResource(R.string.tonight_use_profile)) }
        },
        dismissButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.uat_quick_cancel)) } })
    }


}

/** Compact visual ticks with a complete, readable wake source and a 48 dp tap area. */
@Composable
private fun TonightTimeTick(evidence: TonightRunningEvidence, clock: State<ZonedDateTime>, fallback: String, modifier: Modifier) {
    val time = tonightPhoneTime(evidence, clock.value)
    Tick(if (time == null) fallback else stringResource(R.string.parity_now, Format.clock(time)), modifier, TextAlign.Center)
}

@Composable
private fun Tick(text: String, modifier: Modifier, align: TextAlign) {
    Box(modifier.heightIn(min = 48.dp), contentAlignment = when (align) {
        TextAlign.Start -> Alignment.CenterStart
        TextAlign.End -> Alignment.CenterEnd
        else -> Alignment.Center
    }) { Text(text, color = paletteTokens.ink2, fontSize = 13.sp, textAlign = align) }
}

/** Where a wake label sits: the dark headline, the light palette tile, or simple view's final timeline row. */
enum class WakeLabelStyle { HEADLINE, TILE, TIMELINE }

/**
 * Labels where tonight's wake time comes from in all four looks, so an override is never called
 * the profile's time or the alarm's.
 */
@Composable
fun wakeOriginLabel(origin: WakeOrigin, style: WakeLabelStyle): String {
    val configuration = LocalConfiguration.current
    val compactTimeline = style == WakeLabelStyle.TIMELINE &&
        configuration.screenWidthDp <= 320 && configuration.fontScale >= 2f
    return stringResource(when (origin) {
        WakeOrigin.ALARM -> if (style == WakeLabelStyle.HEADLINE) R.string.wake_origin_alarm_headline else R.string.wake_origin_alarm
        WakeOrigin.OVERRIDE -> if (compactTimeline) R.string.wake_origin_override_compact else R.string.wake_origin_override
        WakeOrigin.PROFILE_DEFAULT -> if (style == WakeLabelStyle.TIMELINE) R.string.wake_time else R.string.wake_origin_profile
        WakeOrigin.AUTO_START -> R.string.wake_origin_auto_start
    })
}

/** The night itself as the step list. Simple View was retired (UX-04): the list is the one supported view. */
@Composable
private fun PlanCard(plan: Plan, settings: Settings, origin: WakeOrigin, now: ZonedDateTime?, end: PlanEnd? = null,
    middle: io.github.willzy12h.nocturne.core.plan.Middle? = null, alarmWake: Boolean, onEditPhase: ((Block, ZonedDateTime) -> Unit)? = null) {
    Card(Modifier.fillMaxWidth(), colors = surfaceCard(), border = cardBorder()) {
        Column(Modifier.padding(16.dp)) {
            NightTimeline(plan, origin, settings.fahrenheit, Modifier.testTag("night-timeline"), now = now, end = end, middle = middle, alarmWake = alarmWake,
                onEditPhase = onEditPhase?.let { edit -> { entry -> edit(entry.block, entry.startsAt) } })
        }
    }
}

/** The one primary action on the screen: full width, at least 56 dp, 16 dp corners. */
@Composable
internal fun BigButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = RoundedCornerShape(16.dp),
    ) { Text(text) }
}

@Composable
internal fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun surfaceCard() = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer, contentColor = MaterialTheme.colorScheme.onSurface)

@Composable
private fun cardBorder() = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)

@Composable
fun blockName(block: Block): String = stringResource(when (block) {
    Block.TEMPORARY -> R.string.temporary_block
    Block.START -> R.string.block_start
    Block.MIDDLE -> R.string.block_middle
    Block.WAKE -> R.string.block_wake
    Block.AFTER_WAKE -> R.string.block_after_wake
})
