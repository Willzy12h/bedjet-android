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
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.rotate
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.night.AlarmExplanation
import io.github.willzy12h.nocturne.night.AlarmSettingsTarget
import io.github.willzy12h.nocturne.night.isStrayAlarm
import io.github.willzy12h.nocturne.night.NightActions.Command
import io.github.willzy12h.nocturne.night.NightActions.PhoneOffConfirmation
import kotlinx.coroutines.delay
import java.time.ZonedDateTime

/** Compact Tonight card, expandable plan details and the existing guarded quick controls. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TonightScreen(model: AppViewModel, modifier: Modifier, onEdit: (Profile) -> Unit, onOpenBackups: () -> Unit = {},
    onOpenAlarmSettings: () -> Unit = {}, onEditPhase: (Profile, EditorPhaseSelection) -> Unit = { p, _ -> onEdit(p) },
    onOpenReport: () -> Unit = {}, onOpenSleep: () -> Unit = {}, onOpenSchedule: () -> Unit = {},
    feedbackVisible: Boolean = false) {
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
    var offConfirmation by remember { mutableStateOf<PhoneOffConfirmation?>(null) }
    LaunchedEffect(model) {
        model.phoneOffConfirmed.collect { confirmation ->
            if (model.runtime.value.generation == confirmation.generation && model.activeNight.value == null &&
                DeviceId.same(confirmation.deviceId, model.settings.value.deviceId())) {
                offConfirmation = confirmation
            }
        }
    }
    val showOffConfirmation = offConfirmation?.let {
        night == null && runtime.generation == it.generation && DeviceId.same(it.deviceId, target)
    } == true
    LaunchedEffect(night?.identity, target, runtime.generation, live, reading?.mode) {
        if (!showOffConfirmation || (live && reading?.mode?.let { it != Mode.STANDBY } == true)) offConfirmation = null
    }
    val profile = if (night == null) chosen else profiles.firstOrNull { !night.isNap && !night.isQuickPreset && it.id == night.profileId }
    val preview = if (night == null) profile?.let { model.startPreview(it, now) } else null
    val idleOffer = runtime.resumeOffer?.takeIf { night == null &&
        eligibleTonightResume(it, target, runtime.generation, now) }
    val stopped = idleOffer?.takeIf { it.night.wakeLocked }
    var planningNew by remember(stopped) { mutableStateOf(false) }
    val retained = stopped?.takeUnless { planningNew }
    val retainedWake = retained?.night?.wakeAt?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }
    val plan = if (night == null) preview?.plan else remember(night, profiles) { model.activePlan() }
    val plannedWake = night?.wakeAt?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() } ?: preview?.wake?.time
    val wakeOverride = settings.resolveWakeOverride(now)
    val temporaryWakeWindow = settings.wakeWindow(now)
    val confirmed = night != null && night.confidence == Confidence.CONFIRMED && nightStatus.confidence == Confidence.CONFIRMED
    val overridable = night == null || (confirmed && !night.trackingManual && !night.isTestRun && !night.isNap && !night.isQuickPreset)
    var wakeDetails by rememberSaveable { mutableStateOf(false) }
    var editingWakeMenu by rememberSaveable { mutableStateOf(false) }
    var setupWakeProtection by rememberSaveable { mutableStateOf(false) }
    var editingWindow by rememberSaveable { mutableStateOf(false) }
    var confirmProtectionWake by remember { mutableStateOf<Pair<CommandRequest, ZonedDateTime>?>(null) }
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
    val needsWake = night == null && plan == null && preview?.durationProblem != null && overridable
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
        val rule = settings.validWakeProtection()?.rule(settings.wakingDate(now).dayOfWeek)
        val next = alarm
        AlertDialog(onDismissRequest = { wakeDetails = false }, title = { Text(stringResource(R.string.wake_details)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(if (next == null) stringResource(R.string.guard_phone_none) else
                    stringResource(R.string.guard_phone_reports, Format.alarmDayClock(next.time),
                        io.github.willzy12h.nocturne.night.alarmSourceName(context, next.identifiedCreator)))
                Text(if (retainedWake != null) stringResource(R.string.wake_retained)
                    else explanation.description(context, includeActionHint = false))
                if (rule != null) {
                    val label = if (temporaryWakeWindow != null) stringResource(R.string.wake_temporary_window)
                        else weekdayName(settings.wakingDate(now).dayOfWeek)
                    Text(label)
                    Text(stringResource(R.string.wake_rule_summary, Format.clockOfDay(rule.usualMinute),
                        Format.clockOfDay(temporaryWakeWindow?.firstMinute ?: rule.firstMinute),
                        Format.clockOfDay(temporaryWakeWindow?.lastMinute ?: rule.lastMinute)))
                } else TextButton({ wakeDetails = false; setupWakeProtection = true }) {
                    Text(stringResource(R.string.wake_protection_setup))
                }
                if (retained == null) TextButton(onClick = { wakeDetails = false; onOpenAlarmSettings() }) {
                    Text(stringResource(R.string.wake_alarm_settings))
                }
                explanation.unnamedOffer?.takeIf { overridable && retained == null }?.let { offer ->
                    TextButton(onClick = {
                        wakeDetails = false
                        model.setTonightWake(offer, night?.identity, target)
                    }) { Text(stringResource(R.string.wake_use_reported_once)) }
                }
                if (retained != null) TextButton(onClick = {
                    wakeDetails = false
                    model.finishStoppedNight(resumeOfferHash(retained), retained.night.deviceId)
                }) { Text(stringResource(R.string.wake_end_stopped)) }
            } }, confirmButton = { TextButton({ wakeDetails = false }) { Text(stringResource(R.string.remote_close)) } })
    }
    confirmProtectionWake?.let { (request, usual) ->
        AlertDialog(onDismissRequest = { confirmProtectionWake = null },
            title = { Text(stringResource(R.string.guard_confirm_time, Format.dayClock(usual))) },
            text = { Text(explanation.description(context, includeActionHint = false)) },
            confirmButton = { TextButton({
                confirmProtectionWake = null
                model.setTonightWake(usual, null, target = request.deviceId, startAfterSave = request)
            }) { Text(stringResource(R.string.tonight_start_now)) } },
            dismissButton = { TextButton({ confirmProtectionWake = null; pickWakeThen(request) }) {
                Text(stringResource(R.string.wake_exact_time))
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
    val phoneAlarm = if (night?.isNap == true) null else acceptedPhoneAlarm(settings, now, alarm, night)
    // Keep the ordinary wake and command slots stable. Use the detailed panel for any pending change,
    // uncertain result, manual programme, short test, nap, or enlarged type.
    val compactRun = regularSize && night != null && !night.isNap && !night.isQuickPreset && showRunningFacts &&
        (runningEvidence.stepIndex != null || refresh.heldIndex != null) &&
        pendingTonightWakeChange(night, nightStatus, runtime, target, phoneAlarm) == null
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

    var showDetail by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var choiceDraft by rememberSaveable { mutableStateOf<String?>(null) }
    val tokens = paletteTokens
    val restoreOffered by model.restoreOffer.collectAsStateWithLifecycle()
    val fullSetup by model.setupChecklistOpen.collectAsStateWithLifecycle()
    val unreadable by model.unreadable.collectAsStateWithLifecycle()
    val restoreUnfinished by model.restoreUnfinished.collectAsStateWithLifecycle()
    val originalsBlocked by model.originalsBlocked.collectAsStateWithLifecycle()
    val firstRun = restoreOffered && !settings.demoMode && settings.targetDevice == null && night == null &&
        settings.rememberedBedJets.isEmpty() && !fullSetup && unreadable.isEmpty() && !restoreUnfinished && !originalsBlocked
    val profileName = night?.profile?.name ?: profile?.name ?: stringResource(R.string.tonights_night)

    val history by model.history.collectAsStateWithLifecycle()
    val recap = if (night == null) remember(history, now, target) { morningRecord(history, now, target) } else null
    // Both presentations use the same wake review, captured alarm and guarded Off paths.
    val startEnabled = !busy && (retained != null || plan != null || needsWake)
    // One tap starts. Suppress only a repeat Start or an immediate restart after Stop.
    // End and Off always remain available through their existing captured guards.
    val startGuard = remember(target) { StartTapGuard() }
    val startAction: () -> Unit = {
        if (startGuard.accept(android.os.SystemClock.uptimeMillis())) profile?.let { selected ->
            if (retained != null) {
                planningNew = true
            } else if (needsWake && settings.validWakeProtection() != null &&
                preview?.durationProblem == io.github.willzy12h.nocturne.core.plan.NightDurationProblem.CONFIRM_WAKE) {
                confirmProtectionWake = CommandRequest(Command.START_NIGHT, selected.id, target,
                    expected = null, requireIdentity = true, reviewedProfileHash = reviewedProfileHash(selected)) to preview.wake.time
            } else if (needsWake) {
                wakeOfferProfile = selected.id
                wakeOfferHash = reviewedProfileHash(selected)
                wakeOfferTarget = target
            } else if (AlarmPolicy(settings).requiresWakeConfirmation(selected) && preview?.wake?.fromAlarm == true && alarm != null) {
                model.runCaptured(CommandRequest(Command.START_NIGHT, selected.id, target,
                    expected = null, requireIdentity = true, reviewedProfileHash = reviewedProfileHash(selected),
                    reviewedGuardedAlarm = alarm))
            } else model.run(Command.START_NIGHT, selected.id)
        }
    }
    val later = plan?.start?.isAfter(now.plusMinutes(1)) == true
    val startLabel = when {
        retained != null -> stringResource(R.string.wake_plan_new)
        needsWake -> stringResource(R.string.tonight_choose_wake_and_start)
        later -> stringResource(R.string.tonight_start_at, Format.dayClock(plan!!.start))
        else -> stringResource(R.string.tonight_start_now)
    }
    val turnOff = stringResource(R.string.guard_turn_off)
    val endAction = { guard.confirm(turnOff) {
        startGuard.stopped(android.os.SystemClock.uptimeMillis())
        model.run(Command.END_NIGHT)
    } }
    val scroll = rememberScrollState()
    var heroBottom by remember { mutableFloatStateOf(Float.POSITIVE_INFINITY) }
    var viewportTop by remember { mutableFloatStateOf(0f) }
    val above by remember { derivedStateOf { heroBottom <= viewportTop && scroll.value > 0 } }
    val pin = above && !firstRun && night?.isNap != true && night?.isQuickPreset != true &&
        (night != null || profile != null) && LocalConfiguration.current.screenHeightDp >= 520 &&
        LocalConfiguration.current.screenWidthDp >= 360 && LocalDensity.current.fontScale <= 1.25f
    val pinWake = retainedWake ?: if (night == null && preview?.wake?.fromAlarm == true)
        Format.alarmDisplayTime(preview.wake.time) else plannedWake
    val napActions: @Composable () -> Unit = {
        QuickNapControls(model, settings, chosen, alarm, guard, busy, wakeStart != null,
            { wakeOfferProfile = null }, resumeAction = if (idleOffer != null) ({ TonightResumeAction(model, guard, idleOffer) }) else null) {
            wakeStart?.let(pickWakeThen)
        }
    }
    Box(modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
    if (pin) {
        val shape = RoundedCornerShape(20.dp)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)
            .shadow(5.dp, shape).background(tokens.surface, shape).border(1.dp, tokens.outline, shape)
            .padding(horizontal = 12.dp, vertical = 4.dp).testTag("tonight-pinned"),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(if (runningEvidence.confirmedPause) R.string.tonight_planned_pause
                    else R.string.wake_tonight_heading), color = tokens.ink2, style = MaterialTheme.typography.labelMedium)
                pinWake?.let { Text(Format.clock(it), color = tokens.ink, style = MaterialTheme.typography.titleLarge) }
            }
            if (night == null) Button(onClick = startAction, enabled = startEnabled,
                modifier = Modifier.testTag("pinned-start").heightIn(min = 48.dp).weight(1.55f, fill = false),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text(if (retained == null && !needsWake && !later) stringResource(R.string.tonight_pin_start) else startLabel)
            } else OutlinedButton(onClick = endAction, modifier = Modifier.testTag("pinned-end").heightIn(min = 48.dp)) {
                Text(stringResource(R.string.parity_end_night), color = if (tokens.dark) Color(0xFFFFB3A8) else tokens.bad)
            }
        }
    }
    // Reserve room below the last control only while a real feedback bubble can cover it.
    val clearance = if (feedbackVisible) FeedbackClearance else 0.dp
    Column(Modifier.fillMaxWidth().weight(1f).onGloballyPositioned { viewportTop = it.positionInRoot().y }
        .verticalScroll(scroll).testTag("tonight-content")
        .padding(horizontal = 16.dp).padding(top = 9.dp, bottom = 8.dp + clearance),
        verticalArrangement = Arrangement.spacedBy(if (night == null || compactRun) 6.dp else 14.dp)) {
        if (firstRun) {
            SetupChecklistCard(model, firstRun = true, onSchedule = onOpenSchedule, onReminders = onOpenAlarmSettings)
            RestoreOfferCard(model)
            return@Column
        }
        if (!compactPanel) StatusLine(model, onOpenReport)
        BluetoothBanner(model)
        RestoreOfferCard(model)
        SetupChecklistCard(model)
        if (showOffConfirmation) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(tokens.surface).padding(12.dp)) {
                TonightOffConfirmed(resumable = idleOffer != null) { offConfirmation = null }
            }
        }

        if (night?.isNap == true) NapRunningHero(model, night, chosen, runningEvidence, busy)
        else if (night?.isQuickPreset == true) PresetTonightHero(model, night, chosen, runningEvidence, guard, busy)
        else LakePanel(compact = compactPanel, modifier = Modifier.onGloballyPositioned {
            heroBottom = it.positionInRoot().y + it.size.height
        }) {
            if (night == null) {
                val wake = retainedWake ?: preview?.wake?.let { if (it.fromAlarm) Format.alarmDisplayTime(it.time) else it.time }
                val source = if (retainedWake != null) stringResource(R.string.wake_retained)
                else if (explanation.wakeOrigin == WakeOrigin.ALARM)
                    io.github.willzy12h.nocturne.night.alarmSourceName(context, alarm?.identifiedCreator)
                else if (explanation.usualWakeToConfirm) stringResource(R.string.wake_usual)
                else explanation.wakeOrigin?.let { wakeOriginLabel(it, WakeLabelStyle.HEADLINE) }
                Text(stringResource(if (retained != null) R.string.lake_stopped else R.string.wake_tonight_heading),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge.copy(fontSize = 23.sp, lineHeight = 27.sp), color = tokens.ink)
                if (wake != null) {
                    val style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum",
                        fontSize = if (compactIdle) 41.sp else 36.sp, lineHeight = if (compactIdle) 46.sp else 40.sp)
                    val textMeasure = rememberTextMeasurer()
                    val reserved = with(LocalDensity.current) {
                        listOf(Format.clockOfDay(8 * 60 + 48), Format.clockOfDay(20 * 60 + 48),
                            Format.clockOfDay(10 * 60 + 48), Format.clockOfDay(22 * 60 + 48))
                            .maxOf { textMeasure.measure(it, style, maxLines = 1).size.width }.toDp() + 2.dp
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.Center,
                        maxItemsInEachRow = if (compactIdle) 2 else 1) {
                        Text(Format.clock(wake), Modifier.widthIn(min = reserved).testTag("tonight-hero-wake"),
                            style = style, color = tokens.ink)
                        Column(Modifier.weight(1f).heightIn(min = 48.dp).testTag("tonight-wake-source")
                            .clickable { wakeDetails = true },
                            verticalArrangement = Arrangement.Center) {
                            Text(stringResource(R.string.studio_wake_day, Format.shortDay(wake)),
                                style = MaterialTheme.typography.titleSmall, color = tokens.ink)
                            Text(source ?: stringResource(R.string.wake_details),
                                maxLines = if (compactIdle) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium, color = tokens.ink2)
                        }
                    }
                } else TextButton({ wakeDetails = true }) { Text(stringResource(R.string.wake_details)) }
            } else {
                val applied = runningEvidence.confirmedPlan
                // Only the hero may hold its previous display. Graph, timing and control decisions
                // below still require a fresh report for this night and the selected unit.
                val index = runningEvidence.stepIndex ?: refresh.heldIndex
                val current = index?.let { applied?.steps?.getOrNull(it) }
                val confidence = (nightStatus.confidence ?: night.confidence)
                    .takeIf { DeviceId.same(night.deviceId, target) } ?: Confidence.UNKNOWN
                val heroTitle = stringResource(tonightHeroTitle(current?.step?.mode, confidence, night.pending?.kind, refresh.state))
                val stage = if (current != null && applied != null)
                    stringResource(R.string.bedside_running_step, applied.firstStageNumber + index,
                        applied.firstStageNumber + applied.steps.lastIndex) else stringResource(R.string.midnight_night_programme)
                val level = current?.let {
                    if (it.step.mode.usesFan) stringResource(R.string.run_status_with_fan,
                        stepText(it.step, settings.fahrenheit), (it.step.fanStep + 1) * 5)
                    else stringResource(R.string.bedside_stage_off_until, Format.clock(it.endsAt))
                }
                if (compactRun && level != null) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.wake_tonight_heading), Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge.copy(fontSize = 23.sp, lineHeight = 27.sp), color = tokens.ink)
                        Text(heroTitle, Modifier.testTag("tonight-hero-status").semantics { heading() }
                            .background(tokens.ground.copy(alpha = .86f), RoundedCornerShape(20.dp))
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                            color = tokens.readableText(tokens.connected, tokens.ground), style = MaterialTheme.typography.titleSmall)
                    }
                    val wake = if (night.wakeOrigin == WakeOrigin.ALARM &&
                        night.wakeAt?.let { runCatching { ZonedDateTime.parse(it).isEqual(applied.wake) }.getOrDefault(false) } == true)
                        Format.alarmDisplayTime(applied.wake) else applied.wake
                    FlowRow(Modifier.fillMaxWidth().testTag("tonight-fixed-wake")
                        .then(if (overridable) Modifier.clickable(role = Role.Button,
                            onClickLabel = stringResource(R.string.parity_change_wake), onClick = pickWake) else Modifier)
                        .heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(Format.clock(wake), style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum",
                            fontSize = 41.sp, lineHeight = 46.sp), color = tokens.ink)
                        Column(Modifier.weight(1f).heightIn(min = 48.dp), verticalArrangement = Arrangement.Center) {
                            Text(stringResource(R.string.studio_wake_day, Format.shortDay(wake)),
                                style = MaterialTheme.typography.titleSmall, color = tokens.ink)
                            Text(level, style = MaterialTheme.typography.labelMedium, color = tokens.ink2)
                        }
                    }
                } else {
                    Text(stage, Modifier.testTag("tonight-hero-step"), color = tokens.ink2,
                        style = MaterialTheme.typography.labelLarge)
                    Text(heroTitle, Modifier.testTag("tonight-hero-status").semantics { heading() },
                        color = tokens.ink, style = MaterialTheme.typography.headlineLarge)
                    if (level != null) Text(level, style = MaterialTheme.typography.bodyLarge, color = tokens.ink)
                }
                if (current == null && refresh.state == null && DeviceId.same(night.deviceId, target)) {
                    applied?.stepAt(now)?.second?.let { planned ->
                        Text(stringResource(R.string.midnight_planned_now, blockName(planned.block)),
                            style = MaterialTheme.typography.bodyMedium, color = tokens.ink2)
                    }
                    history.firstOrNull { it.id == night.recordId && DeviceId.same(it.deviceId, target) }?.let { record ->
                        val evidence = io.github.willzy12h.nocturne.sleep.SleepInsights.bedJetEvidence(record)
                        evidence.lastRunning?.let {
                            Text(stringResource(R.string.sleep_last_running, Format.dayClock(it.atZone(now.zone))),
                                style = MaterialTheme.typography.bodyMedium, color = tokens.ink2)
                        }
                    }
                }
            }
            if (night != null && !compactRun) TonightRunningWake(night, runningEvidence, now, pickWake.takeIf { overridable })
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (night == null) {
                    if (profile != null) {
                        Button(modifier = Modifier.heightIn(min = 48.dp)
                            .then(if (compactIdle && retained == null && !needsWake && !later && wakeOverride == null &&
                                temporaryWakeWindow == null) Modifier.fillMaxWidth(.57f) else Modifier)
                            .testTag("tonight-start"), shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 5.dp), onClick = startAction,
                            enabled = startEnabled) { Text(startLabel, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
                    }
                    if (overridable && retained == null) TextButton(modifier = Modifier.testTag("tonight-set").heightIn(min = 48.dp), onClick = {
                        if (wakeOverride != null || temporaryWakeWindow != null) model.setTonightWake(null, night?.identity, target)
                        else if (settings.validWakeProtection() != null) editingWakeMenu = true
                        else pickWake()
                    }) {
                        Text(stringResource(if (wakeOverride == null && temporaryWakeWindow == null)
                            R.string.tonight_set_wake else R.string.guard_clear_preview))
                    }
                } else if (compactRun) {
                    Button(onClick = endAction, modifier = Modifier.fillMaxWidth(.57f).testTag("tonight-end-night"),
                        colors = ButtonDefaults.buttonColors(containerColor = if (tokens.dark) Color(0xFF552A3A) else Color(0xFFFFE3E3),
                            contentColor = if (tokens.dark) Color(0xFFFFDED9) else Color(0xFF712431))) {
                        Text(stringResource(R.string.parity_end_night))
                    }
                    TemporaryChangeAction(model, compact = true)
                } else {
                    OutlinedButton(onClick = endAction,
                        modifier = Modifier.testTag("tonight-end-night")) {
                        Text(stringResource(R.string.parity_end_night),
                            color = if (tokens.dark) Color(0xFFFFB3A8) else tokens.bad)
                    }
                    TemporaryChangeAction(model)
                }
            }
        }

        if (night == null) napActions()

        if (night?.isQuickPreset != true) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).lakeSurface()
            .border(1.dp, tokens.outline, RoundedCornerShape(20.dp))
            .padding(horizontal = 13.dp, vertical = if (compactPanel) 6.dp else 12.dp)
            .testTag("tonight-card"), verticalArrangement = Arrangement.spacedBy(if (compactPanel) 4.dp else 8.dp)) {
            if (!compactPanel) Text(stringResource(when {
                night?.isNap == true -> R.string.bedside_nap_programme
                night != null && runningEvidence.stepIndex == null && refresh.heldIndex == null -> R.string.midnight_planned_programme
                else -> R.string.midnight_night_programme
            }), style = MaterialTheme.typography.labelLarge, color = tokens.ink2)
            if (night == null) {
                if (retained != null) Text(stringResource(R.string.new_night_preview),
                    color = tokens.ink2, style = MaterialTheme.typography.labelMedium)
                val day = settings.manualNightDate(now).dayOfWeek
                val scope = if (tonightChoice != null) tonightChoiceLabel(tonightChoice, now)
                    else if (profile == null) stringResource(R.string.tonight_no_schedule)
                    else if (settings.effectiveWeeklySchedule(profiles).profileIdFor(day) == profile.id)
                        stringResource(R.string.tonight_from_weekly_schedule, weekdayName(day))
                    else stringResource(R.string.tonight_from_fallback)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(profileName, Modifier.testTag("tonight-profile-name").semantics { heading() },
                            color = tokens.ink, style = MaterialTheme.typography.titleLarge)
                        Text(scope, Modifier.testTag("tonight-profile-scope"), color = tokens.ink2,
                            style = MaterialTheme.typography.labelSmall)
                    }
                    if (profiles.isNotEmpty()) AccentLink(stringResource(R.string.parity_change),
                        { choiceDraft = chosen?.id; choosing = true }, Modifier.testTag("tonight-change"))
                }
            }
            if (night != null && !night.isNap) {
                TonightRunningStatus(night, nightStatus, runtime, settings, profileName, phoneAlarm, runningEvidence, now,
                    showReading = true, refreshState = refresh.state, heroShowsStatus = compactRun)
                if (night.profile != null && profile != null && profile != night.profile && night.pending?.kind != ChangeKind.REAPPLY)
                    Note(stringResource(R.string.tonight_edits_next_night, profile.name))
                night.temporary?.takeIf { confirmed && !night.trackingManual && now.isBefore(ZonedDateTime.parse(it.until)) }?.let {
                    Note(stringResource(R.string.temporary_planned, Format.dayClock(it.until)))
                }
            }
            val end = if (night != null) manualLabel?.let { label -> runCatching { PlanEnd(label, ZonedDateTime.parse(night.endsAt)) }.getOrNull() } else null
            plan?.takeUnless { night?.pending?.kind == ChangeKind.START }?.let { p ->
                val alarmWake = night?.isNap != true && explanation.wakeOrigin == WakeOrigin.ALARM &&
                    explanation.wakeAt?.isEqual(p.wake) == true
                val wakeTime = if (alarmWake) Format.alarmDayClock(p.wake) else Format.dayClock(p.wake)
                val wakeSource = if (night?.isNap == true) R.string.nap_wake else when (night?.wakeOrigin ?: preview?.wake?.origin ?: WakeOrigin.PROFILE_DEFAULT) {
                    WakeOrigin.PROFILE_DEFAULT -> R.string.gpt12_wake_profile_fallback
                    WakeOrigin.OVERRIDE -> R.string.gpt12_wake_override
                    WakeOrigin.ALARM -> R.string.gpt12_wake_next_alarm
                    WakeOrigin.AUTO_START -> R.string.wake_origin_auto_start
                }
                val summary = planSummary(p, settings.fahrenheit)
                val detailAction = stringResource(if (showDetail) R.string.parity_settings_hide_details else R.string.parity_show_detail)
                val detailState = stringResource(if (showDetail) R.string.weekly_expanded else R.string.weekly_collapsed)
                // UX-08: a chevron always shows that the bar opens; it turns when open, instantly under reduced motion.
                val motion = rememberMotionAllowed()
                val turn by animateFloatAsState(if (showDetail) 180f else 0f,
                    if (motion) tween(200) else snap(), label = "tonight-detail-chevron")
                if (compactRun) {
                    val i = runningEvidence.stepIndex
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (i != null) stringResource(R.string.bedside_running_step, p.firstStageNumber + i,
                            p.firstStageNumber + p.steps.lastIndex) else stringResource(R.string.midnight_night_programme),
                            Modifier.weight(1f).testTag("tonight-hero-step"), style = MaterialTheme.typography.labelMedium,
                            color = tokens.ink2)
                        Text(stringResource(wakeSource), style = MaterialTheme.typography.labelMedium, color = tokens.ink2)
                    }
                }
                TonightProgrammeBar(p, runningEvidence.stepIndex.takeIf { runningEvidence.confirmedPlan == p },
                    fahrenheit = settings.fahrenheit, byDuration = settings.stageBarsByDuration)
                if (compactIdle) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Tick(stringResource(R.string.parity_bed, Format.clock(p.start)), Modifier.weight(1f), TextAlign.Start)
                        val wakeControl = Modifier.weight(1.25f).testTag("tonight-fixed-wake")
                            .then(if (overridable) Modifier.clickable(onClick = pickWake) else Modifier)
                        Tick(stringResource(R.string.parity_wake, wakeTime), wakeControl, TextAlign.Center)
                        Tick(stringResource(R.string.studio_off_at, Format.clock(p.end)), Modifier.weight(1.25f), TextAlign.End)
                    }
                    androidx.compose.material3.HorizontalDivider(color = tokens.hairline)
                } else {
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
                        val wakeControl = if (showRunningFacts || night?.isNap == true) Modifier else Modifier.testTag("tonight-fixed-wake")
                            .then(if (overridable) Modifier.clickable(onClick = pickWake) else Modifier)
                        Tick(wakeTick, tick.then(wakeControl), TextAlign.End)
                    }
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Row(Modifier.nocturneFocusRing(12.dp, inside = true).clip(RoundedCornerShape(12.dp))
                        .testTag("tonight-detail-toggle").clickable(role = androidx.compose.ui.semantics.Role.Button,
                            onClickLabel = detailAction) { showDetail = !showDetail }.heightIn(min = 48.dp)
                        .semantics(mergeDescendants = true) { stateDescription = detailState },
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(if (showDetail) R.string.parity_settings_hide_details else R.string.studio_stage_editor),
                            style = MaterialTheme.typography.labelLarge, color = tokens.readableText(tokens.accent, tokens.surface))
                        Icon(painterResource(R.drawable.ic_nc_chevron_down), null,
                            Modifier.size(18.dp).rotate(turn).testTag("tonight-detail-chevron"), tint = tokens.ink2)
                    }
                    if (!showDetail && profile != null && night == null && retained == null)
                        TextButton({ onEdit(profile) }, Modifier.heightIn(min = 48.dp).testTag("lake-edit-saved-preview")) {
                            Text(stringResource(R.string.lake_saved), color = tokens.readableText(tokens.accent, tokens.surface))
                        }
                }
                LakeDisclosure(showDetail && night?.isTestRun != true) {
                    StageBreakdown(model, p, profile, night, runningEvidence, settings,
                        editSaved = if (profile != null && night == null && retained == null) ({ onEdit(profile) }) else null)
                }
                if (end == null && phoneAlarm != null && !phoneAlarm.isEqual(p.wake))
                    Note(stringResource(R.string.tonight_separate_phone_alarm, Format.alarmDayClock(phoneAlarm)))
                if (showDetail && night?.hasClockTimedNap == true && confirmed)
                    Note(stringResource(R.string.nap_actual_start, Format.clock(night.startedAt)))
                if (showDetail) PlanCard(p, settings, night?.wakeOrigin ?: preview?.wake?.origin ?: WakeOrigin.PROFILE_DEFAULT,
                    now = runningEvidence.markerAt, end = end, middle = night?.profile?.middle ?: profile?.middle,
                    alarmWake = alarmWake,
                    onEditPhase = if (profile == null) null else editPhase)
            } ?: if (night == null) Text(if (preview?.durationProblem ==
                    io.github.willzy12h.nocturne.core.plan.NightDurationProblem.CONFIRM_WAKE)
                    stringResource(R.string.guard_confirm_time, Format.dayClock(preview.wake.time))
                else if (needsWake) stringResource(R.string.tonight_wake_out_of_range,
                    Format.dayClock(preview!!.wake.time)) else preview?.refusalReason.orEmpty(),
                color = MaterialTheme.colorScheme.onSurface) else Unit
            val wakeGuard = (night?.wakeLocked == true || (night == null && settings.validWakeProtection() != null) || night?.profile?.wakeSource?.usesWakeGuard == true || profile?.wakeSource?.usesWakeGuard == true) &&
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
                    plan != null -> stringResource(R.string.guard_will_use,
                        if (preview?.wake?.fromAlarm == true) Format.alarmDayClock(plan.wake) else Format.dayClock(plan.wake))
                    needsWake -> stringResource(R.string.guard_waits_for_choice)
                    else -> null
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.weight(1f)) {
                        AlarmExplanationLine(explanation, displayedWake, openExplanation,
                            reportedPhone = reported, guardedOutcome = guardedOutcome)
                    }
                    if (compactWakeActions) TextButton(onClick = { model.setTonightWake(null, night?.identity, target) }) {
                        Text(clearWakeLabel)
                    }
                }
            }
            if (night != null) {
                TonightAfterWake(night, runningEvidence, settings, now)
                if (overridable && !showRunningFacts) AccentLink(stringResource(R.string.parity_change_wake), pickWake)
            }
            else plan?.takeIf { !compactIdle || showDetail }?.let { p ->
                val modes = p.steps.filter { it.block == Block.AFTER_WAKE }.map { it.step.mode }.distinct()
                val endTime = Format.dayClock(p.end)
                Note(when {
                    modes.isEmpty() || modes.singleOrNull() == Mode.STANDBY -> stringResource(R.string.tonight_after_wake_off, endTime)
                    modes.size == 1 -> stringResource(R.string.tonight_after_wake_mode, modeName(modes.single()), endTime)
                    else -> stringResource(R.string.tonight_after_wake_steps, endTime)
                })
            }
            val separateClear = clearWake && !compactWakeActions
            val followSchedule = night == null && tonightChoice != null
            if (separateClear || followSchedule) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (separateClear) TextButton(onClick = { model.setTonightWake(null, night?.identity, target) }) {
                    Text(clearWakeLabel)
                }
                if (followSchedule) TextButton(onClick = { model.updateSettings { it.followSchedule() } }) {
                    Text(stringResource(R.string.tonight_follow_schedule))
                }
            }
        }

        if (night != null && !night.isNap) napActions()
        wakeOverride?.takeUnless { night?.isNap == true || night?.isQuickPreset == true }?.let { override ->
            runCatching { ZonedDateTime.parse(override.expiresAt) }.getOrNull()?.let { lapses ->
                Note(stringResource(R.string.override_expiry, Format.clock(lapses), lapses.format(DateTimeFormatter.ofPattern("EEE d MMM"))))
            }
        }
        NightRecoveryControls(model, night, guard, now, showIdleResume = false)

        if (night == null) TonightScheduledStart(model, now)

        val banner = UnreadableBannerState(unreadable, restoreUnfinished, originalsBlocked)
        UnreadableDataBanner(banner, onDismiss = model::dismissUnreadable,
            onRestore = onOpenBackups.takeIf { banner.offersRestore }, onAcceptLoss = model::acceptLostOriginals)
        runtime.unresolvedSlotWrite?.takeIf { DeviceId.same(it.deviceId, settings.deviceId()) }?.let {
            SlotWriteNotice(it, onChecked = model::acknowledgeSlotWrite)
        }
        // Last night stays apart from tonight's controls, below them.
        val preferences = remember(context) {
            context.applicationContext.getSharedPreferences("tonight-display", android.content.Context.MODE_PRIVATE)
        }
        var recapExpanded by remember(preferences) {
            mutableStateOf(preferences.getBoolean("morning-recap-expanded", false))
        }
        if (night == null) {
            if (recap != null) TonightHistoryAction(
                title = stringResource(if (recapExpanded) R.string.midnight_hide_recap else R.string.midnight_show_recap),
                dawn = true, expanded = recapExpanded,
            ) {
                recapExpanded = !recapExpanded
                preferences.edit { putBoolean("morning-recap-expanded", recapExpanded) }
            }
            if (recap == null || !recapExpanded) LastNightCard(model, onOpenSleep, compact = true)
            if (recap != null) LakeDisclosure(recapExpanded) {
                MorningRecap(model, recap, now) {
                    model.selectedSleepSession.value = "bedjet:${recap.id}"
                    onOpenSleep()
                }
                LastNightCard(model, onOpenSleep, compact = false)
            }
        }
        // UX-01: once a BedJet is chosen the picker lives in Settings; it returns here if the target is removed.
        if (settings.targetDevice == null) BedJetPicker(model, compact = true)
    }

    }
    BusyIndicator(model)
    }

    if (choosing) AlertDialog(onDismissRequest = { choosing = false },
        title = { Text(stringResource(R.string.parity_choose_profile)) },
        text = {
            Column {
                LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 340.dp).selectableGroup()
                    .testTag("tonight-profile-list")) {
                    items(profiles, key = { it.id }) { p ->
                        val selected = choiceDraft == p.id
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = { choiceDraft = p.id })
                            .testTag("tonight-choose-${p.id}"), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = selected, onClick = null, colors = nocturneRadioColors())
                            Column(Modifier.weight(1f).padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
                                Text(p.name)
                                val candidate = model.startPreview(p, now)
                                val candidateExplanation = AlarmExplanation.resolve(settings, p, now, alarm, null,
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
                choiceDraft?.let { id -> model.updateSettings { it.chooseTonight(id, model.now()) } }
                choosing = false
            }) { Text(stringResource(R.string.tonight_use_profile)) }
        },
        dismissButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.uat_quick_cancel)) } })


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
