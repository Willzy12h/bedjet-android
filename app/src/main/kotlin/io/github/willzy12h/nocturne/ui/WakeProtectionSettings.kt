package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import io.github.willzy12h.nocturne.core.store.AlarmApps
import io.github.willzy12h.nocturne.core.store.WakePreference
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.TonightWakeWindow
import io.github.willzy12h.nocturne.core.plan.WakeProtection
import io.github.willzy12h.nocturne.core.plan.WakingDayRule
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import java.time.DayOfWeek

internal fun wakePreferenceLabel(preference: WakePreference) = when (preference) {
    WakePreference.FOLLOW_PHONE -> R.string.wake_follow_phone
    WakePreference.CONFIRM_PHONE -> R.string.wake_confirm_phone
    WakePreference.SCHEDULE -> R.string.wake_use_schedule
}

@Composable
private fun WakePreferencePicker(model: AppViewModel, settings: Settings) {
    Text(stringResource(R.string.wake_preference_title), style = MaterialTheme.typography.titleMedium)
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        WakePreference.entries.forEach { mode ->
            val selected = settings.wakePreference == mode
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("wake-preference-${mode.name}")
                .selectable(selected, role = Role.RadioButton) {
                    if (!selected) model.updateSettings { it.copy(wakePreference = mode) }
                }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RadioButton(selected = selected, onClick = null, colors = nocturneRadioColors())
                Text(stringResource(wakePreferenceLabel(mode)), Modifier.weight(1f))
            }
        }
    }
    Note(stringResource(when (settings.wakePreference) {
        WakePreference.FOLLOW_PHONE -> R.string.wake_follow_help
        WakePreference.CONFIRM_PHONE -> R.string.wake_confirm_help
        WakePreference.SCHEDULE -> R.string.wake_schedule_help
    }))
    if (settings.alarmApps == AlarmApps.NONE && settings.wakePreference != WakePreference.SCHEDULE)
        Note(stringResource(R.string.wake_source_disabled))
    Note(stringResource(R.string.wake_preference_fixed))
    HorizontalDivider()
}

@Composable
internal fun WakeProtectionSettings(model: AppViewModel, settings: Settings) {
    var settingUp by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    WakePreferencePicker(model, settings)
    val policy = settings.validWakeProtection()
    if (policy == null) {
        Note(stringResource(R.string.wake_protection_intro))
        NocturneButton({ settingUp = true }) { Text(stringResource(R.string.wake_protection_setup)) }
    } else {
        val days = DayOfWeek.entries
        Text(stringResource(R.string.wake_every_day), style = MaterialTheme.typography.titleMedium)
        WakeRuleRow(stringResource(R.string.wake_usual), ruleSummary(policy.default)) { editing = "default" }
        Note(stringResource(R.string.wake_day_help))
        days.forEach { day ->
            val rule = policy.days[day]
            WakeRuleRow(weekdayName(day), rule?.let { ruleSummary(it) } ?: stringResource(R.string.wake_use_default)) {
                editing = day.name
            }
        }
        NocturneTextButton(onClick = { model.updateSettings { it.copy(wakeProtection = null, tonightWakeWindow = null) } }) {
            Text(stringResource(R.string.wake_protection_disable))
        }
        editing?.let { key ->
            val day = days.find { it.name == key }
            WakeRuleEditor(day?.let { weekdayName(it) } ?: stringResource(R.string.wake_every_day),
                day?.let(policy::rule) ?: policy.default, onDismiss = { editing = null },
                onDefault = day?.takeIf { it in policy.days }?.let { chosen -> {
                    model.updateSettings { saved ->
                        val current = saved.validWakeProtection()
                        if (current == null) saved else saved.copy(wakeProtection = current.copy(days = current.days - chosen))
                    }
                    editing = null
                } }) { rule ->
                model.updateSettings { saved ->
                    val current = saved.validWakeProtection()
                    if (current == null) saved else saved.copy(wakeProtection = if (day == null) current.copy(default = rule)
                        else current.copy(days = current.days + (day to rule)))
                }
                editing = null
            }
        }
    }
    if (settingUp) WakeProtectionSetup(model) { settingUp = false }
}

@Composable
private fun WakeRuleRow(title: String, detail: String, onClick: () -> Unit) {
    NocturneTextButton(onClick, Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 8.dp)) {
        Text(title, Modifier.weight(1f))
        Text(detail, Modifier.weight(1.6f), textAlign = TextAlign.End, style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider()
}

@Composable
private fun ruleSummary(rule: WakingDayRule) = stringResource(R.string.wake_rule_summary,
    Format.clockOfDay(rule.usualMinute), Format.clockOfDay(rule.firstMinute), Format.clockOfDay(rule.lastMinute))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WakeProtectionSetup(model: AppViewModel, onDismiss: () -> Unit) {
    val profiles by model.profiles.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val initial = settings.resolveProfile(profiles, model.now())?.wakeSource?.defaultWakeMinute ?: 420
    val legacy = profiles.filter { it.wakeSource.usesWakeGuard }.distinctBy { it.wakeSource.defaultWakeMinute }
    val needsChoice = legacy.size > 1
    var chosenMinute by rememberSaveable { mutableStateOf<Int?>(if (needsChoice) null else legacy.singleOrNull()?.wakeSource?.defaultWakeMinute ?: initial) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.wake_protection_setup), style = MaterialTheme.typography.headlineSmall)
            Note(stringResource(R.string.wake_protection_intro))
            if (needsChoice) {
                Text(stringResource(R.string.wake_adopt_legacy))
                legacy.forEach { profile ->
                    val minute = profile.wakeSource.defaultWakeMinute
                    NocturneTextButton({ chosenMinute = minute }) {
                        Text(stringResource(R.string.wake_adopt_profile, profile.name, Format.clockOfDay(minute)))
                    }
                }
            }
            chosenMinute?.let { minute ->
                key(minute) {
                    WakeRuleFields(WakeProtection.fromUsualWake(minute).default) { rule, valid ->
                        NocturneButton(onClick = {
                            model.updateSettings { it.copy(wakeProtection = WakeProtection(rule), tonightWakeWindow = null) }
                            onDismiss()
                        }, enabled = valid) { Text(stringResource(R.string.wake_save_enable)) }
                    }
                }
            }
            NocturneTextButton(onDismiss) { Text(stringResource(R.string.wake_not_now)) }
        }
    }
}

@Composable
internal fun TonightWindowEditor(model: AppViewModel, settings: Settings, onDismiss: () -> Unit) {
    val date = settings.wakingDate(model.now())
    val target = settings.deviceId()
    val rule = settings.validWakeProtection()?.rule(date.dayOfWeek) ?: return
    val initial = settings.wakeWindow(model.now())?.let { rule.copy(firstMinute = it.firstMinute, lastMinute = it.lastMinute) } ?: rule
    WakeRuleEditor(stringResource(R.string.wake_temporary_window), initial, onDismiss, windowOnly = true) { rule ->
        model.saveTonightWindow(TonightWakeWindow(date.toString(), rule.firstMinute, rule.lastMinute), target)
        onDismiss()
    }
}

@Composable
private fun WakeRuleEditor(title: String, initial: WakingDayRule, onDismiss: () -> Unit,
    onDefault: (() -> Unit)? = null, windowOnly: Boolean = false, onSave: (WakingDayRule) -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            WakeRuleFields(initial, windowOnly) { rule, valid ->
                NocturneButton({ onSave(rule) }, enabled = valid) { Text(stringResource(R.string.wake_save)) }
            }
            if (onDefault != null) NocturneTextButton(onDefault) { Text(stringResource(R.string.wake_use_default_action)) }
        }
    }, confirmButton = { NocturneTextButton(onDismiss) { Text(stringResource(R.string.feature_cancel)) } })
}

@Composable
private fun WakeRuleFields(initial: WakingDayRule, windowOnly: Boolean = false,
    actions: @Composable (WakingDayRule, Boolean) -> Unit) {
    var usual by rememberSaveable { mutableIntStateOf(initial.usualMinute) }
    var first by rememberSaveable { mutableIntStateOf(initial.firstMinute) }
    var last by rememberSaveable { mutableIntStateOf(initial.lastMinute) }
    if (!windowOnly) WakeTimeField(stringResource(R.string.wake_usual), usual) { usual = it }
    WakeTimeField(stringResource(R.string.wake_earliest), first) { first = it }
    WakeTimeField(stringResource(R.string.wake_latest), last) { last = it }
    val rule = WakingDayRule(usual, first, last)
    val valid = if (windowOnly) first < last else rule.valid()
    if (!valid) Note(stringResource(if (windowOnly) R.string.wake_window_order else R.string.wake_invalid_window))
    actions(rule, valid)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WakeTimePicker(title: String, minute: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    val context = LocalContext.current
    val clock = rememberTimePickerState(minute / 60, minute % 60, android.text.format.DateFormat.is24HourFormat(context))
    var keyboard by rememberSaveable { mutableStateOf(false) }
    val roomy = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 350 &&
        androidx.compose.ui.platform.LocalConfiguration.current.fontScale < 1.5f
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            if (keyboard || !roomy) TimeInput(clock) else TimePicker(clock)
            if (roomy) NocturneTextButton({ keyboard = !keyboard }) {
                Text(stringResource(if (keyboard) R.string.wake_dial else R.string.wake_keyboard))
            }
        }
    }, confirmButton = { NocturneTextButton({ onSave(clock.hour * 60 + clock.minute) }) {
        Text(stringResource(R.string.wake_save))
    } }, dismissButton = { NocturneTextButton(onDismiss) { Text(stringResource(R.string.feature_cancel)) } })
}

@Composable
private fun WakeTimeField(label: String, minute: Int, set: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    WakeRuleRow(label, Format.clockOfDay(minute)) { open = true }
    if (open) WakeTimePicker(label, minute, { open = false }) { set(it); open = false }
}
