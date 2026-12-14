package io.github.willzy12h.nocturne.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.net.toUri
import android.Manifest
import android.app.ActivityManager
import android.appwidget.AppWidgetManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import io.github.willzy12h.nocturne.ui.NocturneTextButton as TextButton
import io.github.willzy12h.nocturne.ui.NocturneOutlinedButton as OutlinedButton
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.widget.QuickControlsReceiver
import io.github.willzy12h.nocturne.widget.SingleActionReceiver
import io.github.willzy12h.nocturne.ble.BluetoothAvailability
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.SetupItem
import io.github.willzy12h.nocturne.core.store.SetupSnapshot
import io.github.willzy12h.nocturne.night.NightAlarms
import io.github.willzy12h.nocturne.notify.Notifications
import io.github.willzy12h.nocturne.platform.HealthConnectAccess
import kotlinx.coroutines.CancellationException

internal fun setupSnapshot(context: Context, settings: Settings, healthGranted: Boolean): SetupSnapshot {
    val nearby = BluetoothAvailability.permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    val bluetooth = nearby && runCatching { context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true }.getOrDefault(false)
    val widgets = AppWidgetManager.getInstance(context)
    val hasWidget = listOf(QuickControlsReceiver::class.java, SingleActionReceiver::class.java).any {
        widgets.getAppWidgetIds(ComponentName(context, it)).isNotEmpty()
    }
    return SetupSnapshot(buildSet {
        if (!settings.demoMode && settings.targetDevice?.matches(Regex("ble:(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}")) == true) add(SetupItem.PAIR)
        if (bluetooth) add(SetupItem.BLUETOOTH)
        if ((Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) && Notifications.canPost(context)) add(SetupItem.NOTIFICATIONS)
        if (NightAlarms.canScheduleExact(context)) add(SetupItem.EXACT_ALARMS)
        if (context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true &&
            context.getSystemService(ActivityManager::class.java)?.isBackgroundRestricted != true) add(SetupItem.BATTERY)
        if (healthGranted) add(SetupItem.HEALTH)
        if (hasWidget) add(SetupItem.WIDGET)
    })
}

internal fun setupItemTitle(item: SetupItem): Int = when (item) {
    SetupItem.PAIR -> R.string.uat_setup_pair
    SetupItem.BLUETOOTH -> R.string.uat_setup_bluetooth
    SetupItem.NOTIFICATIONS -> R.string.uat_setup_notifications
    SetupItem.EXACT_ALARMS -> R.string.uat_setup_exact
    SetupItem.BATTERY -> R.string.uat_setup_battery
    SetupItem.HEALTH -> R.string.uat_setup_health
    SetupItem.WIDGET -> R.string.uat_setup_widget
}

/** One line on what the item is for, the same words as Settings › Permissions. */
internal fun setupItemWhy(item: SetupItem): Int? = when (item) {
    SetupItem.BLUETOOTH -> R.string.setup_checks_nearby_why
    SetupItem.NOTIFICATIONS -> R.string.setup_checks_notifications_why
    SetupItem.EXACT_ALARMS -> R.string.setup_checks_alarms_why
    SetupItem.BATTERY -> R.string.setup_checks_battery_why
    SetupItem.HEALTH -> R.string.setup_health_optional
    SetupItem.PAIR -> R.string.setup_other_controller
    SetupItem.WIDGET -> null
}

/** Re-samples OS authority on every resume. Persisted completion never overrides revoked permissions. */
@Composable
internal fun SetupChecklistCard(model: AppViewModel, firstRun: Boolean = false,
    onSchedule: () -> Unit = {}, onReminders: () -> Unit = {}, onWidgets: (() -> Unit)? = null) {
    val context = LocalContext.current
    val settings by model.settings.collectAsStateWithLifecycle()
    val forced by model.setupChecklistOpen.collectAsStateWithLifecycle()
    val request by model.setupChecklistRequest.collectAsStateWithLifecycle()
    var skippedHere by androidx.compose.runtime.saveable.rememberSaveable(forced, request) {
        mutableStateOf(emptyList<String>())
    }
    val reviewed = if (forced) settings.copy(setupDismissedOptional = skippedHere.toSet()) else settings
    fun skipOptional(item: SetupItem) {
        if (item.required) return
        if (forced && item.key !in skippedHere) skippedHere = skippedHere + item.key
        model.updateSettings { it.copy(setupDismissedOptional = it.setupDismissedOptional + item.key) }
    }
    val bluetoothOff by model.bluetoothOff.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    var healthGranted by remember { mutableStateOf(false) }
    var pairDialog by remember { mutableStateOf(false) }
    // Pairing asked before nearby-device access: ask for access, then open the picker, which scans by itself.
    var pairAfterAccess by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        refresh++
        if (pairAfterAccess) {
            if (granted.isNotEmpty() && granted.values.all { it }) pairDialog = true
            else note = context.getString(R.string.first_run_nearby_access)
        }
        pairAfterAccess = false
    }
    val enableBluetooth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
    val health = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { permissions ->
        if (HealthPermission.getReadPermission(SleepSessionRecord::class) !in permissions) skipOptional(SetupItem.HEALTH)
        refresh++
    }
    val checkHealth = !firstRun && !settings.demoMode && (forced || !settings.setupChecklistCompleted) &&
        SetupItem.HEALTH.key !in reviewed.setupDismissedOptional
    LaunchedEffect(refresh, checkHealth) {
        healthGranted = if (checkHealth && HealthConnectAccess.platformSupported) try {
            val granted = HealthConnectAccess.client(context).permissionController.getGrantedPermissions()
            HealthPermission.getReadPermission(SleepSessionRecord::class) in granted
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { false } else false
    }
    val snapshot = remember(refresh, settings.targetDevice, settings.demoMode, bluetoothOff, healthGranted) {
        setupSnapshot(context, settings, healthGranted)
    }
    LaunchedEffect(snapshot.requiredComplete, settings.demoMode, settings.setupChecklistCompleted) {
        if (!settings.demoMode && snapshot.requiredComplete && !settings.setupChecklistCompleted)
            model.updateSettings { it.copy(setupChecklistCompleted = true) }
    }
    val shown = snapshot.visible(reviewed, forced)
    // The alarm choice stays on the card until the person makes it, even once the phone checks are done.
    val alarmPending = !settings.demoMode && !settings.alarmAppsChosen
    var wakeSetup by remember { mutableStateOf(false) }
    if (wakeSetup) WakeProtectionSetup(model) { wakeSetup = false }
    var choosingAlarmApps by remember { mutableStateOf(false) }
    if (choosingAlarmApps) AlarmAppsDialog(model, onDismiss = { choosingAlarmApps = false })
    // Android 16+: the one-time "Allow" that lets the BedJet coming into range wake the widget.
    val presencePending = remember(refresh, settings.targetDevice, settings.demoMode) { presenceSetupPending(context) }
    if (!firstRun && shown.isEmpty() && !forced && !alarmPending && !presencePending) return
    fun open(intent: Intent) {
        try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { note = context.getString(R.string.uat_setup_unavailable) }
    }
    var explainingBattery by remember { mutableStateOf(false) }
    if (explainingBattery) BatteryExplainDialog(onDismiss = { explainingBattery = false }, onContinue = { open(batteryIntent(context)) })
    val fix: (SetupItem) -> Unit = { item ->
        note = null
        when (item) {
            SetupItem.PAIR -> when {
                settings.demoMode -> note = context.getString(R.string.uat_setup_demo)
                BluetoothAvailability.permissions.any { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED } -> {
                    pairAfterAccess = true
                    permission.launch(BluetoothAvailability.permissions)
                }
                else -> pairDialog = true
            }
            SetupItem.BLUETOOTH -> if (BluetoothAvailability.permissions.any {
                    context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) permission.launch(BluetoothAvailability.permissions)
                else enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            SetupItem.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33 &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    permission.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                else open(Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName))
            SetupItem.EXACT_ALARMS -> open(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri()))
            SetupItem.BATTERY -> explainingBattery = true
            SetupItem.HEALTH -> if (HealthConnectAccess.available(context))
                    health.launch(setOf(HealthPermission.getReadPermission(SleepSessionRecord::class)))
                else note = HealthConnectAccess.unavailableMessage(context)
            SetupItem.WIDGET -> {
                val manager = AppWidgetManager.getInstance(context)
                val accepted = runCatching { manager.isRequestPinAppWidgetSupported && manager.requestPinAppWidget(
                    ComponentName(context, QuickControlsReceiver::class.java), null, null) }.getOrDefault(false)
                if (!accepted) note = context.getString(R.string.uat_setup_widget_help)
            }
        }
    }
    @Composable fun headingLabel(label: Int) {
        Text(stringResource(label), style = MaterialTheme.typography.titleSmall,
            color = paletteTokens.ink2, modifier = Modifier.semantics { heading() })
    }
    @Composable fun alarmChoice() {
        // Acknowledge just the choice shown. Keep never expands the list of trusted sources.
        val current = alarmAppsSummary(settings)
        StripeTile(
            stripe = paletteTokens.cool,
            title = stringResource(R.string.setup_alarm_title),
            subtitle = stringResource(R.string.setup_alarm_value, current),
            modifier = Modifier.fillMaxWidth().testTag("setup-alarm-apps"),
            trailing = {
                OutlinedButton(onClick = { choosingAlarmApps = true }, modifier = Modifier.heightIn(min = 48.dp).testTag("setup-alarm-apps-choose")) {
                    Text(stringResource(if (settings.alarmAppsChosen) R.string.alarm_apps_change else R.string.setup_alarm_choose))
                }
            },
        ) {
            if (!settings.alarmAppsChosen) Column {
                Text(stringResource(R.string.setup_alarm_body), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    model.updateSettings { live ->
                        if (live.alarmApps == settings.alarmApps && live.alarmPackages == settings.alarmPackages &&
                            live.unnamedAlarms == settings.unnamedAlarms) live.copy(alarmAppsChosen = true) else live
                    }
                }, modifier = Modifier.heightIn(min = 48.dp).testTag("setup-alarm-keep")) {
                    Text(stringResource(R.string.setup_keep_alarm_choice))
                }
            }
        }
    }
    Card(Modifier.fillMaxWidth().testTag("setup-checklist"), colors = CardDefaults.cardColors(containerColor = paletteTokens.surface)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (firstRun) {
                Text(stringResource(R.string.first_run_title), style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.setup_welcome), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { fix(SetupItem.PAIR) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("setup-pair")) {
                    Text(stringResource(R.string.first_run_connect))
                }
                OutlinedButton(onClick = { model.useDemo() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("setup-demo")) {
                    Text(stringResource(R.string.first_run_demo))
                }
                note?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { open(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())) }) {
                        Text(stringResource(R.string.first_run_app_settings))
                    }
                }
                var planning by remember { mutableStateOf(false) }
                TextButton({ planning = !planning }, Modifier.heightIn(min = 48.dp).testTag("setup-plan")) {
                    Text(stringResource(R.string.lake_preconfigure))
                }
                LakeDisclosure(planning) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        headingLabel(R.string.setup_your_night)
                        Text(stringResource(R.string.lake_first_help), style = MaterialTheme.typography.bodySmall)
                        TextButton(onSchedule, Modifier.heightIn(min = 48.dp).testTag("setup-schedule")) {
                            Text(stringResource(R.string.setup_profiles_times))
                        }
                        if (settings.validWakeProtection() == null)
                            TextButton({ wakeSetup = true }, Modifier.heightIn(min = 48.dp).testTag("setup-wake")) {
                                Text(stringResource(R.string.wake_protection_setup))
                            }
                        alarmChoice()
                        headingLabel(R.string.setup_extras)
                        TextButton(onReminders, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.lake_wake_group)) }
                        TextButton(model::openSetupChecklist, Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.lake_phone_setup))
                        }
                    }
                }
                return@Column
            }
            Text(stringResource(R.string.uat_setup_title), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() })
            if (snapshot.requiredComplete) Text(stringResource(R.string.uat_setup_complete), style = MaterialTheme.typography.bodySmall)
            if (alarmPending || forced) alarmChoice()
            if (forced && settings.validWakeProtection() == null)
                TextButton(onClick = { wakeSetup = true }) { Text(stringResource(R.string.wake_protection_setup)) }
            val groups = listOf(
                R.string.setup_connection to listOf(SetupItem.BLUETOOTH, SetupItem.PAIR),
                R.string.setup_scheduled to listOf(SetupItem.NOTIFICATIONS, SetupItem.EXACT_ALARMS, SetupItem.BATTERY),
                R.string.setup_extras to listOf(SetupItem.HEALTH, SetupItem.WIDGET),
            )
            @Composable fun check(item: SetupItem) {
                val title = stringResource(setupItemTitle(item))
                StripeTile(
                    stripe = paletteTokens.cool,
                    title = title,
                    subtitle = setupItemWhy(item)?.let { stringResource(it) },
                    modifier = Modifier.fillMaxWidth().testTag("setup-${item.key}"),
                    trailing = {
                        OutlinedButton(onClick = { fix(item) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.uat_setup_fix))
                        }
                    },
                ) {
                    if (item == SetupItem.WIDGET && onWidgets != null)
                        TextButton(onClick = onWidgets, modifier = Modifier.heightIn(min = 48.dp).testTag("setup-arrange-widget")) {
                            Text(stringResource(R.string.setup_arrange))
                        }
                    if (!item.required) {
                        val dismiss = stringResource(R.string.uat_setup_dismiss_item, title)
                        TextButton(onClick = { skipOptional(item) },
                            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = dismiss }) {
                            Text(stringResource(R.string.uat_setup_skip))
                        }
                    }
                }
            }
            groups.forEach { (label, items) ->
                val missing = items.filter { it in shown }
                if (missing.isNotEmpty()) {
                    headingLabel(label)
                    missing.forEach { item -> key(item) { check(item) } }
                }
            }
            if (forced && snapshot.complete.isNotEmpty()) {
                headingLabel(R.string.setup_checked)
                snapshot.complete.forEach { item ->
                    val text = stringResource(if (item == SetupItem.PAIR) R.string.setup_paired else setupItemTitle(item))
                    Text(stringResource(R.string.setup_done_row, text), style = MaterialTheme.typography.bodyMedium)
                }
                if (SetupItem.WIDGET in snapshot.complete && onWidgets != null)
                    TextButton(onClick = onWidgets, modifier = Modifier.heightIn(min = 48.dp).testTag("setup-arrange-widget")) {
                        Text(stringResource(R.string.lake_widgets))
                    }
            }
            if (presencePending || forced) WidgetPresenceRow(inSetup = true, onChanged = { refresh++ })
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (forced) TextButton(onClick = model::closeSetupChecklist) { Text(stringResource(R.string.uat_setup_done)) }
        }
    }
    if (pairDialog) AlertDialog(containerColor = paletteTokens.sheet, onDismissRequest = { pairDialog = false },
        title = { Text(stringResource(R.string.uat_setup_pair)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { BluetoothBanner(model); SetupFlow(model) } },
        confirmButton = { TextButton(onClick = { pairDialog = false; refresh++ }) { Text(stringResource(R.string.uat_setup_done)) } })
}
