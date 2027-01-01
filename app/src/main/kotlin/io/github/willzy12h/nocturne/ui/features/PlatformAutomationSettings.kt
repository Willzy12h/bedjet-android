package io.github.willzy12h.nocturne.ui.features

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.ui.LakeDisclosure
import io.github.willzy12h.nocturne.ui.weekdayName
import io.github.willzy12h.nocturne.ui.WakeTimePicker
import androidx.compose.ui.platform.testTag
import io.github.willzy12h.nocturne.ui.nocturneRadioColors
import io.github.willzy12h.nocturne.ui.NocturneSlider
import io.github.willzy12h.nocturne.ui.amountSliderColors
import io.github.willzy12h.nocturne.ui.nocturneSwitchColors
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import io.github.willzy12h.nocturne.ui.NocturneTextButton as TextButton
import io.github.willzy12h.nocturne.ui.NocturneOutlinedButton as OutlinedButton
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.platform.HealthConnectAccess
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.store.AutoStartMode
import io.github.willzy12h.nocturne.core.store.AutoStartSettings
import io.github.willzy12h.nocturne.core.store.ScheduledWake
import io.github.willzy12h.nocturne.core.store.WakePreference
import io.github.willzy12h.nocturne.core.plan.AlarmPolicy
import io.github.willzy12h.nocturne.core.store.NightRecord
import io.github.willzy12h.nocturne.platform.*
import io.github.willzy12h.nocturne.ui.Format
import io.github.willzy12h.nocturne.ui.TimeRow
import io.github.willzy12h.nocturne.night.AutoStartEdit
import io.github.willzy12h.nocturne.night.saveAutomaticSchedule
import io.github.willzy12h.nocturne.ui.NapOverlapReview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Composable private fun AutomationSwitch(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled, Role.Switch, change)
        .semantics { contentDescription = label }, verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked, onCheckedChange = null, enabled = enabled, colors = nocturneSwitchColors())
    }
}

@Composable fun AutoStartSettingsSection(graph: Graph) {
    val saved by graph.repository.settings.collectAsStateWithLifecycle()
    val profiles by graph.repository.profiles.collectAsStateWithLifecycle()
    val automation by graph.repository.automation.collectAsStateWithLifecycle()
    val config = AutoStartSchedule.settings(graph)
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    var choosingProfile by remember { mutableStateOf(false) }
    var pendingPermission by remember { mutableStateOf<Pair<AutoStartSettings, String?>?>(null) }
    val context = graph.context
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resume by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) resume++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val revision by graph.napRevision.collectAsStateWithLifecycle()
    val plan = remember(saved, profiles, resume, automation.claims, automation.skippedStarts, revision) { AutoStartSchedule.nextScheduled(graph) }
    var review by remember(saved.targetDevice) { mutableStateOf<AutoStartEdit.Review?>(null) }
    fun save(expected: AutoStartSettings? = null, expectedTarget: String? = null, approved: AutoStartEdit.Review? = null,
        transform: (AutoStartSettings) -> AutoStartSettings) {
        scope.launch {
            try {
                when (val result = saveAutomaticSchedule(graph, expected, expectedTarget, approved, transform)) {
                    AutoStartEdit.Changed -> message = context.getString(R.string.auto_start_review_settings)
                    AutoStartEdit.Applied -> message = null
                    is AutoStartEdit.Review -> review = result
                }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) { message = context.getString(R.string.feature_saving_failed) }
        }
    }
    review?.let { checked ->
        NapOverlapReview(java.time.ZonedDateTime.parse(checked.booking.start), checked.booking.off,
            checked.overlaps, savingAuto = true, dismiss = { review = null }) {
            review = null
            save(checked.prior, checked.booking.device, checked) { checked.updated }
        }
    }
    fun enable(expected: AutoStartSettings, target: String?) {
        if (!PlatformNotifications.available(context)) message = context.getString(R.string.feature_notification_permission)
        else save(expected, target) { it.copy(enabled = true, deviceId = target) }
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val expected = pendingPermission; pendingPermission = null
        if (granted && expected != null) enable(expected.first, expected.second)
        else message = context.getString(R.string.feature_notification_permission)
    }
    val editable = !saved.demoMode && saved.targetDevice != null && !DeviceId.isDemo(saved.targetDevice!!)
    val selected = profiles.firstOrNull { it.id == config.profileId }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AutomationSwitch(stringResource(R.string.auto_start_title), config.enabled,
            !saved.demoMode && (config.enabled || (editable && selected != null))) { enabled ->
            if (!enabled) save { it.copy(enabled = false) }
            else {
                val expected = config
                val target = saved.targetDevice
                pendingPermission = expected to target
                if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else { pendingPermission = null; enable(expected, target) }
            }
        }
        Text(stringResource(R.string.auto_start_help), style = MaterialTheme.typography.bodySmall)
        if (!editable) Text(stringResource(if (saved.demoMode) R.string.platform_demo_unavailable else R.string.feature_select_device), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { choosingProfile = true }, enabled = editable, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.auto_start_profile, selected?.name ?: stringResource(R.string.auto_start_choose_profile)))
        }
        AutoStartMode.entries.forEach { mode ->
            val label = stringResource(if (mode == AutoStartMode.FIXED) R.string.auto_start_fixed else R.string.auto_start_before_wake)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(config.mode == mode, enabled = editable, role = Role.RadioButton,
                onClick = { save { it.copy(mode = mode) } }), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(config.mode == mode, onClick = null, enabled = editable, colors = nocturneRadioColors())
                Text(label, Modifier.weight(1f))
            }
        }
        if (config.mode == AutoStartMode.FIXED) {
            if (editable) TimeRow(stringResource(R.string.auto_start_time), config.fixedMinute) { minute -> save { it.copy(fixedMinute = minute) } }
            else Text(stringResource(R.string.auto_start_time_value, Format.clockOfDay(config.fixedMinute)))
            var expanded by remember { mutableStateOf(false) }
            var changing by remember(config, saved.targetDevice) { mutableStateOf<java.time.DayOfWeek?>(null) }
            TextButton({ expanded = !expanded }, Modifier.testTag("daily-start-times").heightIn(min = 48.dp)) {
                Text(stringResource(R.string.lake_by_day, config.fixedByDay.size))
            }
            LakeDisclosure(expanded) {
                Column {
                    Text(stringResource(R.string.lake_start_day_help), style = MaterialTheme.typography.bodySmall)
                    for (day in java.time.DayOfWeek.entries) {
                        val chosen = config.fixedByDay[day.name]
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            TextButton({ changing = day }, Modifier.weight(1f).heightIn(min = 48.dp)
                                .testTag("fixed-day-${day.value}"), enabled = editable) {
                                Text(weekdayName(day) + " · " + Format.clockOfDay(chosen ?: config.fixedMinute))
                            }
                            if (chosen != null) TextButton({ save(config, saved.targetDevice) {
                                it.copy(fixedByDay = it.fixedByDay - day.name)
                            } }, enabled = editable) { Text(stringResource(R.string.wake_use_default_action)) }
                        }
                    }
                }
            }
            changing?.takeIf { editable }?.let { day ->
                WakeTimePicker(weekdayName(day), config.fixedByDay[day.name] ?: config.fixedMinute, { changing = null }) { minute ->
                    changing = null
                    save(config, saved.targetDevice) { it.copy(fixedByDay = it.fixedByDay + (day.name to minute)) }
                }
            }
        } else {
            var offset by remember(config.minutesBeforeWake) { mutableFloatStateOf(config.minutesBeforeWake.toFloat()) }
            val duration = stringResource(R.string.auto_start_relative_value, offset.roundToInt() / 60, offset.roundToInt() % 60)
            Text(duration)
            NocturneSlider(value = offset, onValueChange = { offset = it }, valueRange = 60f..1080f, steps = 33,
                enabled = editable, onValueChangeFinished = { save { it.copy(minutesBeforeWake = offset.roundToInt()) } },
                modifier = Modifier.semantics { contentDescription = duration }, colors = amountSliderColors())
        }
        Text(stringResource(R.string.scheduled_wake_title), style = MaterialTheme.typography.titleSmall)
        ScheduledWake.entries.forEach { source ->
            val label = when (source) {
                ScheduledWake.INHERIT -> if (config.mode == AutoStartMode.FIXED) R.string.scheduled_wake_inherit
                    else R.string.scheduled_wake_relative
                ScheduledWake.ALARM -> R.string.scheduled_wake_alarm
                ScheduledWake.USUAL -> R.string.scheduled_wake_usual
                ScheduledWake.TIME -> R.string.scheduled_wake_specific
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("auto-wake-${source.name}")
                .selectable(config.wakeMode == source, enabled = editable, role = Role.RadioButton,
                    onClick = { save { it.copy(wakeMode = source) } }), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(config.wakeMode == source, onClick = null, enabled = editable, colors = nocturneRadioColors())
                Text(stringResource(label), Modifier.weight(1f))
            }
        }
        val needsWakeChoice = saved.wakePreference == WakePreference.CONFIRM_PHONE &&
            (config.wakeMode == ScheduledWake.ALARM ||
                (config.wakeMode == ScheduledWake.INHERIT && selected?.wakeSource?.useAlarm == true))
        if (needsWakeChoice) {
            Text(stringResource(R.string.wake_automation_check), style = MaterialTheme.typography.bodySmall)
        } else if (config.wakeMode == ScheduledWake.ALARM && saved.wakePreference == WakePreference.SCHEDULE) {
            Text(stringResource(R.string.wake_automation_schedule), style = MaterialTheme.typography.bodySmall)
        } else if (config.wakeMode == ScheduledWake.ALARM) {
            AutomationSwitch(stringResource(R.string.scheduled_skip_missing), config.skipIfMissing, editable) { value ->
                save { it.copy(skipIfMissing = value) }
            }
            Text(stringResource(if (config.skipIfMissing) R.string.scheduled_missing_help else R.string.scheduled_fallback_help),
                style = MaterialTheme.typography.bodySmall)
        } else if (config.wakeMode == ScheduledWake.TIME && editable) {
            TimeRow(stringResource(R.string.wake_time), config.specificWakeMinute) { minute ->
                save(config, saved.targetDevice) { it.copy(specificWakeMinute = minute) }
            }
        }
        if (config.mode == AutoStartMode.BEFORE_WAKE || config.wakeMode != ScheduledWake.INHERIT) {
            // Use the same eligible occurrence as the scheduler. A skipped or guarded night
            // without a plan must never advertise the profile wake as an upcoming start.
            val wake = plan?.wakeAt
            val guarded = selected != null && AlarmPolicy(saved).requiresWakeConfirmation(selected)
            Text(when {
                wake != null && plan.wakeSource == AutoStartWakeSource.ALARM ->
                    stringResource(R.string.auto_start_alarm_wake, Format.clock(wake))
                wake != null && plan.wakeSource == AutoStartWakeSource.OVERRIDE ->
                    stringResource(R.string.auto_start_override_wake, Format.clock(wake))
                wake != null && config.wakeMode == ScheduledWake.TIME ->
                    stringResource(R.string.scheduled_wake_at, Format.dayClock(wake))
                wake != null && config.wakeMode != ScheduledWake.INHERIT ->
                    stringResource(R.string.scheduled_usual_at, Format.dayClock(wake))
                wake != null && plan.wakeSource == AutoStartWakeSource.PROFILE ->
                    stringResource(R.string.auto_start_profile_fallback, Format.clock(wake))
                !config.enabled -> stringResource(R.string.auto_start_disabled)
                needsWakeChoice || (config.wakeMode == ScheduledWake.ALARM && saved.wakePreference == WakePreference.SCHEDULE) ->
                    stringResource(R.string.wake_automation_unavailable)
                config.wakeMode == ScheduledWake.ALARM && config.skipIfMissing && editable && saved.targetDevice == config.deviceId ->
                    stringResource(R.string.scheduled_no_alarm)
                guarded && editable && saved.targetDevice == config.deviceId -> stringResource(R.string.auto_start_no_guarded_wake)
                else -> stringResource(R.string.auto_start_no_start)
            }, Modifier.testTag("before-wake-preview"), style = MaterialTheme.typography.bodySmall)
        }
        AutomationSwitch(stringResource(R.string.auto_start_only_charging), config.onlyIfCharging, editable) { value -> save { it.copy(onlyIfCharging = value) } }
        if (config.onlyIfCharging) Text(stringResource(R.string.auto_start_charging_grace), style = MaterialTheme.typography.bodySmall)
        AutomationSwitch(stringResource(R.string.auto_start_reminder), saved.platform.scheduledStartReminder,
            !saved.demoMode) { enabled ->
            scope.launch {
                try {
                    graph.repository.updateSettings { current ->
                        if (current.demoMode) current else current.copy(platform =
                            current.platform.copy(scheduledStartReminder = enabled))
                    }
                    ChargerJobs.sync(graph)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { message = context.getString(R.string.feature_saving_failed) }
            }
        }
        Text(stringResource(if (AutoStartSchedule.exact(graph)) R.string.auto_start_exact else R.string.auto_start_inexact), style = MaterialTheme.typography.bodySmall)
        plan?.let { Text(stringResource(R.string.auto_start_next, Format.dayClock(it.startAt)), style = MaterialTheme.typography.bodySmall) }
        message?.let { Text(it, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall) }
    }
    if (choosingProfile) AlertDialog(onDismissRequest = { choosingProfile = false },
        title = { Text(stringResource(R.string.auto_start_choose_profile)) }, text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                profiles.forEach { profile ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(profile.id == config.profileId, role = Role.RadioButton,
                        onClick = { save { it.copy(profileId = profile.id) }; choosingProfile = false }), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(profile.id == config.profileId, onClick = null, colors = nocturneRadioColors())
                        Text(profile.name, Modifier.weight(1f))
                    }
                }
            }
        }, confirmButton = {}, dismissButton = { TextButton({ choosingProfile = false }) { Text(stringResource(R.string.feature_cancel)) } })
}
