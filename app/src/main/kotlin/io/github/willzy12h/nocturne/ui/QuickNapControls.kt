package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import android.app.TimePickerDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.plan.NapPreset
import io.github.willzy12h.nocturne.core.plan.NapProgramme
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.core.plan.WakeResolver
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.night.AlarmSource
import io.github.willzy12h.nocturne.night.ScheduledNap
import io.github.willzy12h.nocturne.night.NapOverlap
import io.github.willzy12h.nocturne.night.napOverlaps
import io.github.willzy12h.nocturne.night.alarmSourceName
import io.github.willzy12h.nocturne.night.napWakeMinute
import io.github.willzy12h.nocturne.core.plan.Phase
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.ZonedDateTime

internal enum class NapEnd(val label: Int) {
    DURATION(R.string.nap_end_duration), TIME(R.string.nap_at_time), ALARM(R.string.nap_use_alarm),
}

internal data class NapChoice(val minutes: String, val startAt: String? = null, val endMode: NapEnd = NapEnd.DURATION,
    val endAt: String? = null, val creator: String? = null, val uid: Int? = null, val coolMinutes: Int = 0,
    val programme: String? = null) : java.io.Serializable {
    fun preset(saved: NapPreset): NapPreset = programme?.let { Json.decodeFromString(NapPreset.serializer(), it) } ?: saved
    fun withPreset(value: NapPreset) = copy(programme = Json.encodeToString(NapPreset.serializer(), value),
        coolMinutes = value.cooling?.minutes ?: 0)
    fun cooling(value: NapPreset) = if (coolMinutes == 0) null else
        value.cooling?.copy(minutes = coolMinutes) ?: Phase(Mode.COOL, 44, 40, coolMinutes)

    fun start(now: ZonedDateTime): ZonedDateTime = startAt?.let(ZonedDateTime::parse) ?: now
    fun selectedAlarm(report: AlarmSource.NextAlarm?): AlarmSource.NextAlarm? = report?.takeIf {
        endMode == NapEnd.ALARM && endAt != null && it.time.isEqual(ZonedDateTime.parse(endAt)) && it.creator == creator && it.creatorUid == uid
    }
    fun preview(context: android.content.Context, now: ZonedDateTime, preset: NapPreset, profile: Profile?, alarm: AlarmSource.NextAlarm?): Result<Plan> = runCatching {
        val selected = this.preset(preset)
        require(!NapProgramme.needsReview(selected)) { context.getString(R.string.motion_nap_review) }
        val from = start(now)
        require(!from.isBefore(now)) { context.getString(R.string.nap_start_passed) }
        val duration = if (endMode == NapEnd.DURATION) {
            val value = minutes.toLongOrNull() ?: error(context.getString(R.string.nap_whole_minutes))
            require(value > 0) { context.getString(R.string.nap_positive_minutes) }
            require(value <= NapProgramme.MAX_MINUTES) { context.getString(R.string.nap_ten_hours) }
            value.toInt()
        } else selected.durationMinutes
        val wake = when (endMode) {
            NapEnd.DURATION -> null
            NapEnd.TIME -> endAt?.let(ZonedDateTime::parse) ?: error(context.getString(R.string.nap_choose_end))
            NapEnd.ALARM -> {
                val selected = selectedAlarm(alarm) ?: error(context.getString(R.string.nap_review_changed))
                require(selected.time.isAfter(from)) { context.getString(R.string.nap_no_alarm_after_start) }
                selected.napWakeMinute()
            }
        }
        require(wake == null || !wake.isAfter(from.plusHours(10))) {
            context.getString(if (endMode == NapEnd.ALARM) R.string.nap_far_alarm else R.string.nap_far_end)
        }
        NapProgramme.plan(selected.copy(durationMinutes = duration, afterWake = emptyList()), from, wake, profile, coolMinutes)
    }
}

private data class CheckedNap(val choice: NapChoice, val profile: Profile?, val plan: Plan, val booked: ScheduledNap?,
    val overlaps: List<NapOverlap>)

private fun ScheduledNap.choice(): NapChoice = NapChoice(duration?.toString().orEmpty(), start,
    when { alarmAt != null -> NapEnd.ALARM; duration != null -> NapEnd.DURATION; else -> NapEnd.TIME },
    alarmAt ?: end, alarmCreator, alarmUid, coolMinutes,
    programme?.let { Json.encodeToString(NapPreset.serializer(), it) })

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuickNapControls(model: AppViewModel, settings: Settings, profile: Profile?, alarm: AlarmSource.NextAlarm?,
    guard: NightGuard, busy: Boolean, nightWakeOffer: Boolean, closeNightOffer: () -> Unit, resumeAction: (@Composable () -> Unit)? = null, setNightWake: () -> Unit) {
    val context = LocalContext.current
    val now = model.now()
    val target = settings.deviceId()
    val saved = settings.napPreset
    val onSaved = LocalSettingSaved.current
    val initial = NapChoice(saved.durationMinutes.toString(), coolMinutes = saved.cooling?.minutes ?: 0)
    var choice by rememberSaveable(target, saved) { mutableStateOf(model.savedNapChoice?.takeIf { it.first == target }?.second ?: initial) }
    fun saveChoice(value: NapChoice?) {
        model.savedNapChoice = value?.let { target to it }
        choice = value ?: initial
    }
    var draft by rememberSaveable(target, saved) { mutableStateOf<NapChoice?>(null) }
    var editingJob by rememberSaveable(target, saved) { mutableStateOf<String?>(null) }
    var editingPreset by rememberSaveable(target, saved) { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    val revision by model.graph.napRevision.collectAsStateWithLifecycle()
    val scheduled = remember(target, revision, now.toEpochSecond() / 60) {
        ScheduledNap.pending(model.graph)?.takeIf { it.device == target && ZonedDateTime.parse(it.start).isAfter(now) }
    }
    val shown = scheduled?.choice() ?: choice
    fun opening(c: NapChoice): Profile? = if (c.startAt == null) profile else model.graph.repository.tonightsProfile(c.start(now))
    val preview = shown.preview(context, now, saved, opening(shown), alarm)
    val plan = preview.getOrNull()
    val guardLabel = stringResource(R.string.nap_guard)
    var review by remember(target, saved) { mutableStateOf<CheckedNap?>(null) }
    var collision by remember(target, saved) { mutableStateOf<CheckedNap?>(null) }
    fun capture(c: NapChoice) = model.graph.actions.captureNap(opening(c),
        wake = c.endAt?.takeUnless { c.endMode == NapEnd.DURATION }?.let(ZonedDateTime::parse),
        alarm = c.selectedAlarm(alarm), durationOverride = c.minutes.toIntOrNull().takeIf { c.endMode == NapEnd.DURATION },
        coolMinutes = c.coolMinutes, programme = c.preset(saved))
    fun canSaveDraft(): Boolean {
        val current = ScheduledNap.pending(model.graph)?.takeIf { it.device == target }
        if (editingJob == current?.id && current == scheduled) return true
        problem = context.getString(R.string.motion_nap_schedule_review)
        return false
    }
    fun applyChoice(c: NapChoice, schedule: Boolean, reviewed: CheckedNap? = null, approved: Boolean = false) {
        if (schedule && !canSaveDraft()) return
        val at = model.now()
        val selected = opening(c)
        val checked = c.preview(context, at, saved, selected, alarm)
        val p = checked.getOrElse { problem = it.message; return }
        val captured = capture(c)
        val overlaps = if (schedule) napOverlaps(model.graph, c.start(at), p.end) else emptyList()
        if (schedule) {
            val current = CheckedNap(c, selected, p, scheduled, overlaps)
            if (reviewed != null && reviewed != current) {
                problem = context.getString(R.string.motion_nap_schedule_review)
                return
            }
            if (captured.preset.useProfileOpening && selected != null && selected != profile && reviewed == null) {
                review = current
                return
            }
            if (overlaps.isNotEmpty() && !approved) {
                collision = current
                return
            }
        }
        if (!model.graph.actions.napStillCurrent(captured, c.start(at))) {
            model.refreshAlarm()
            problem = context.getString(R.string.nap_review_changed)
            return
        }
        if (schedule) {
            val result = runCatching {
                ScheduledNap.schedule(model.graph, captured, c.start(at), p.wake, overlaps, scheduled)
            }.getOrNull()
            if (result == null) { problem = context.getString(R.string.nap_schedule_failed); return }
            draft = null
            saveChoice(null)
        } else {
            closeNightOffer()
            guard.confirm(guardLabel) { model.runNap(captured) { saveChoice(null) } }
        }
    }
    val compact = scheduled == null && shown.endMode == NapEnd.DURATION && shown.startAt == null && plan != null
    val options: () -> Unit = { model.refreshAlarm(); editingJob = scheduled?.id; draft = shown }
    if (compact) {
        val actual = requireNotNull(plan)
        CompactNapActions(Duration.between(actual.start, actual.wake).toMinutes().toInt(), !busy,
            { applyChoice(shown, false) }, options, actual, resumeAction = resumeAction, schedule = {
                model.refreshAlarm()
                editingJob = null
                draft = shown.copy(startAt = now.plusMinutes(15).withSecond(0).withNano(0).toString())
                    .withPreset(shown.preset(saved).copy(cooling = shown.cooling(shown.preset(saved))))
            })
    } else Surface(shape = MaterialTheme.shapes.large, color = paletteTokens.surface,
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(if (scheduled == null) R.string.nap_title else R.string.nap_scheduled_title),
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            if (scheduled != null) {
                val startsReviewed = remember(scheduled, settings, profile, alarm, now.toEpochSecond() / 60) {
                    scheduled.reviewedStarts(model.graph)
                }
                if (!scheduled.matchesProgramme(model.graph))
                    Note(stringResource(R.string.motion_nap_schedule_review))
                else if (!startsReviewed) Note(stringResource(R.string.motion_clash_review))
            }
            if (shown.endMode == NapEnd.ALARM && shown.endAt != null)
                Text(stringResource(R.string.nap_chosen_alarm, Format.dayClock(shown.endAt)), style = MaterialTheme.typography.titleMedium)
            if (plan != null) Text(stringResource(R.string.nap_range, Format.dayClock(plan.start), Format.dayClock(plan.end),
                durationText(Duration.between(plan.start, plan.end).toMinutes().toInt())))
            else preview.exceptionOrNull()?.message?.let { Note(it) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (scheduled == null) NocturneOutlinedButton(onClick = { applyChoice(shown, shown.startAt != null) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    enabled = !busy && plan != null, modifier = Modifier.testTag("quick-nap-start")) {
                    Text(stringResource(if (shown.startAt == null) R.string.nap_start else R.string.nap_schedule))
                } else NocturneOutlinedButton(onClick = { ScheduledNap.cancel(model.graph, scheduled.id); saveChoice(null) }) {
                    Text(stringResource(R.string.nap_cancel_schedule))
                }
                NocturneTextButton(onClick = options, enabled = !busy,
                    modifier = Modifier.testTag("quick-nap-options")) { Text(stringResource(R.string.nap_edit_plan)) }
                resumeAction?.invoke()
            }
        }
    }
    if (nightWakeOffer) AlertDialog(onDismissRequest = closeNightOffer,
        title = { Text(stringResource(R.string.nap_night_range_title)) }, text = { Text(stringResource(R.string.nap_night_range_body)) },
        confirmButton = { NocturneTextButton(onClick = { closeNightOffer(); setNightWake() }, modifier = Modifier.testTag("nap-range-regular")) {
            Text(stringResource(R.string.tonight_choose_wake_and_start))
        } }, dismissButton = { NocturneTextButton(onClick = { applyChoice(initial, false) }, modifier = Modifier.testTag("nap-range-start")) {
            Text(stringResource(R.string.nap_start))
        } })

    draft?.takeIf { review == null && collision == null }?.let { d ->
        val selected = d.preset(saved)
        val privateCopy = d.startAt != null || scheduled != null
        val duration = d.minutes.toIntOrNull()?.takeIf { d.endMode == NapEnd.DURATION && it in 1..NapProgramme.MAX_MINUTES }
        fun saveDefault() {
            val chosen = selected.copy(durationMinutes = duration ?: selected.durationMinutes,
                cooling = d.cooling(selected), afterWake = emptyList())
            if (!NapProgramme.canStart(chosen)) {
                problem = context.getString(R.string.motion_nap_review)
                return
            }
            model.saveWithReceipt(onSaved) {
                if (it.napPreset == saved && it.deviceId() == target) it.copy(napPreset = chosen) else it
            }
            saveChoice(null)
            draft = null
        }
        if (editingPreset) {
            NapPresetEditor(selected.copy(durationMinutes = duration ?: selected.durationMinutes,
                cooling = d.cooling(selected)), opening(d), settings.fahrenheit, d.start(now), oneOff = true,
                onSave = { updated ->
                    draft = d.withPreset(updated).copy(minutes = updated.durationMinutes.toString())
                    editingPreset = false
                }, onDismiss = { editingPreset = false })
        } else NapTimingEditor(d, now, opening(d), selected, alarm, settings.fahrenheit, onChange = { draft = it },
            onSave = {
                if (d.startAt != null) applyChoice(d, true)
                else if (canSaveDraft()) {
                    if (scheduled == null || ScheduledNap.cancel(model.graph, scheduled.id)) {
                        saveChoice(d)
                        draft = null
                        editingJob = null
                    } else problem = context.getString(R.string.motion_nap_schedule_review)
                }
            }, onDefault = if (!privateCopy && d.endMode == NapEnd.DURATION) ({ saveDefault() }) else null,
            onDismiss = { draft = null }, onPreset = { editingPreset = true })
    }
    review?.let { pending ->
        val (choiceToBook, opening, proposed) = pending
        val chosen = requireNotNull(opening)
        AlertDialog(onDismissRequest = { review = null }, title = { Text(stringResource(R.string.nap_changed_title)) },
            text = { Text(stringResource(R.string.nap_changed_confirm, chosen.name, Format.dayClock(proposed.wake),
                Format.dayClock(proposed.end))) },
            confirmButton = { NocturneTextButton(onClick = { review = null; applyChoice(choiceToBook, true, pending) }) {
                Text(stringResource(R.string.nap_schedule))
            } }, dismissButton = { NocturneTextButton(onClick = { review = null }) { Text(stringResource(android.R.string.cancel)) } })
    }
    collision?.let { pending ->
        NapOverlapReview(pending.plan.start, pending.plan.end, pending.overlaps, savingAuto = false,
            dismiss = { collision = null }, approve = {
                collision = null
                applyChoice(pending.choice, true, pending, approved = true)
            })
    }
    problem?.let { detail -> AlertDialog(onDismissRequest = { problem = null }, title = { Text(stringResource(R.string.nap_time_unavailable)) },
        text = { Text(detail) }, confirmButton = { NocturneTextButton(onClick = { problem = null }) { Text(stringResource(android.R.string.ok)) } }) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NapTimingEditor(draft: NapChoice, now: ZonedDateTime, profile: Profile?, preset: NapPreset, alarm: AlarmSource.NextAlarm?,
    fahrenheit: Boolean, onChange: (NapChoice) -> Unit, onSave: () -> Unit, onDefault: (() -> Unit)?,
    onDismiss: () -> Unit, onPreset: () -> Unit) {
    val context = LocalContext.current
    val start = draft.start(now)
    val offered = alarm?.takeIf { it.time.isAfter(start) }
    val preview = draft.preview(context, now, preset, profile, alarm)
    val tokens = paletteTokens
    fun chooseTime(initial: ZonedDateTime, after: ZonedDateTime, select: (ZonedDateTime) -> Unit) {
        val themed = android.view.ContextThemeWrapper(context, if (tokens.dark) android.R.style.Theme_Material_Dialog_Alert
            else android.R.style.Theme_Material_Light_Dialog_Alert)
        TimePickerDialog(themed, { _, h, m -> select(WakeResolver.nextOccurrence(h * 60 + m, after)) },
            initial.hour, initial.minute, Format.twentyFourHour).apply { show(); styleNativeDialog(this, tokens) }
    }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.nap_editor_timing_title)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            EditorGroupHeader(stringResource(R.string.nap_start_heading), null)
            Segmented(listOf(false to stringResource(R.string.nap_now), true to stringResource(R.string.nap_at_time)),
                draft.startAt != null, tag = "nap-start-mode") { later ->
                onChange(draft.copy(startAt = if (later) draft.startAt ?: now.plusMinutes(15).withSecond(0).withNano(0).toString() else null))
            }
            if (draft.startAt != null) NocturneOutlinedButton(onClick = {
                chooseTime(start, now) { onChange(draft.copy(startAt = it.toString())) }
            }) { Text(stringResource(R.string.nap_start_time, Format.dayClock(start))) }
            EditorGroupHeader(stringResource(R.string.nap_end_heading), null)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                NapEnd.entries.forEach { mode ->
                    FilterChip(selected = draft.endMode == mode, enabled = mode != NapEnd.ALARM || offered != null,
                        onClick = {
                            onChange(when (mode) {
                                NapEnd.DURATION -> draft.copy(endMode = mode)
                                NapEnd.TIME -> draft.copy(endMode = mode, endAt = if (draft.endMode == mode) draft.endAt else
                                    start.plusMinutes((draft.minutes.toIntOrNull()?.coerceIn(1, 600) ?: 90).toLong()).withSecond(0).withNano(0).toString())
                                NapEnd.ALARM -> draft.copy(endMode = mode, endAt = offered!!.time.toString(), creator = offered.creator, uid = offered.creatorUid)
                            })
                        }, label = { Text(stringResource(mode.label)) }, modifier = Modifier.testTag("nap-end-${mode.name}"),
                        colors = nocturneFilterChipColors())
                }
            }
            Note(if (offered != null) stringResource(R.string.nap_reported_alarm, alarmSourceName(context, offered.identifiedCreator),
                Format.dayClock(offered.time), durationText(Duration.between(start, offered.time).toMinutes().toInt()))
                else stringResource(if (alarm == null) R.string.nap_alarm_unavailable else R.string.nap_no_alarm_after_start))
            when (draft.endMode) {
                NapEnd.DURATION -> {
                    Segmented(listOf(30, 60, 90, 120).map { it to stringResource(R.string.nap_minutes_label, it) },
                        draft.minutes.toIntOrNull() ?: 0, tag = "nap-for") { onChange(draft.copy(minutes = it.toString())) }
                    OutlinedTextField(draft.minutes, { onChange(draft.copy(minutes = it)) }, Modifier.fillMaxWidth().testTag("nap-custom-duration"),
                        label = { Text(stringResource(R.string.nap_custom_duration)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), colors = nocturneTextFieldColors())
                }
                NapEnd.TIME -> NocturneOutlinedButton(onClick = {
                    chooseTime(draft.endAt?.let(ZonedDateTime::parse) ?: start.plusMinutes(90), start) {
                        onChange(draft.copy(endAt = it.toString()))
                    }
                }) { Text(stringResource(R.string.nap_end_time, Format.dayClock(draft.endAt.orEmpty()))) }
                NapEnd.ALARM -> if (offered != null && offered.napWakeMinute() != offered.time) Note(stringResource(R.string.nap_minute_clock))
            }
            if (preset.useProfileOpening && profile != null) Note(stringResource(R.string.nap_opening_review, profile.name))
            if (draft.startAt != null) Note(stringResource(R.string.motion_nap_copy))
            NocturneTextButton(onClick = onPreset, modifier = Modifier.testTag("nap-edit-stages")) {
                Text(stringResource(R.string.motion_nap_steps))
            }
            if (!NapProgramme.needsReview(preset)) NapCooling(draft.cooling(preset), fahrenheit) { cooling ->
                onChange(draft.withPreset(preset.copy(cooling = cooling)))
            }
            preview.getOrNull()?.let {
                Text(stringResource(R.string.nap_wake_and_off, Format.dayClock(it.wake), Format.dayClock(it.end)))
                Text(stringResource(R.string.nap_range, Format.dayClock(it.start), Format.dayClock(it.end),
                durationText(Duration.between(it.start, it.end).toMinutes().toInt()))) }
            preview.exceptionOrNull()?.message?.let { Text(it, color = tokens.readableText(tokens.bad)) }
            if (draft.startAt != null) Note(stringResource(R.string.nap_schedule_conditions))
            if (onDefault != null) NocturneTextButton(onClick = onDefault, enabled = preview.isSuccess,
                modifier = Modifier.testTag("nap-save-default")) { Text(stringResource(R.string.motion_nap_save)) }
        }
    }, confirmButton = { NocturneTextButton(onClick = onSave, enabled = preview.isSuccess, modifier = Modifier.testTag("nap-save-plan")) {
        Text(stringResource(if (draft.startAt == null) R.string.motion_nap_apply else R.string.nap_schedule))
    } }, dismissButton = { NocturneTextButton(onClick = onDismiss) { Text(stringResource(R.string.feature_cancel)) } })
}


/** Occupy the full 48 dp in layout, including when the last action wraps. Never overlay the next row. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CompactNapActions(minutes: Int, enabled: Boolean, start: () -> Unit, edit: () -> Unit,
    plan: Plan? = null, schedule: (() -> Unit)? = null, resumeAction: (@Composable () -> Unit)? = null) {
    val durationStyle = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
    val sample = stringResource(R.string.tonight_nap_minutes, NapProgramme.MAX_MINUTES).replace(Regex("[0-9]"), "8")
    val finishStyle = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
    val finish = plan?.let {
        if (it.end.isEqual(it.wake)) stringResource(R.string.nap_actual_finish, Format.clock(it.wake))
        else stringResource(R.string.nap_wake_and_off, Format.clock(it.wake), Format.clock(it.end))
    }
    val displayFinish = when {
        plan == null -> null
        plan.end.isEqual(plan.wake) -> stringResource(R.string.review_paired_end, Format.clock(plan.end))
        else -> finish
    }
    val measure = rememberTextMeasurer()
    val measured = maxOf(measure.measure(sample, durationStyle, maxLines = 1).size.width,
        measure.measure(displayFinish.orEmpty().replace(Regex("[0-9]"), "8"), finishStyle, maxLines = 1).size.width)
    val reserved = with(LocalDensity.current) { measured.toDp() + 3.dp }
    val accent = paletteTokens.readableText(paletteTokens.accent, paletteTokens.ground)
    val option = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold)
    val inlineResume = schedule == null && LocalDensity.current.fontScale <= 1.2f
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("tonight-nap-row")) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LakeControls.gutter),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                NocturneOutlinedButton(onClick = start, enabled = enabled, shape = LakeControls.outline,
                    contentPadding = PaddingValues(horizontal = 11.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("quick-nap-start")) {
                    Text(stringResource(R.string.nap_start), style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold))
                }
                Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text(stringResource(R.string.tonight_nap_minutes, minutes), Modifier.width(reserved).testTag("nap-duration"),
                            color = paletteTokens.ink, style = durationStyle.copy(fontWeight = FontWeight.SemiBold))
                        if (displayFinish != null && finish != null) Text(displayFinish,
                            Modifier.clearAndSetSemantics { contentDescription = finish },
                            color = paletteTokens.ink2, style = finishStyle)
                    }
                    NocturneTextButton(onClick = edit, enabled = enabled, contentPadding = PaddingValues(horizontal = 2.dp),
                        modifier = Modifier.widthIn(min = 48.dp).testTag("quick-nap-options")) {
                        Text(stringResource(R.string.tonight_nap_edit), style = option,
                            color = if (enabled) accent else androidx.compose.ui.graphics.Color.Unspecified)
                    }
                }
                if (schedule != null) {
                    val action = stringResource(R.string.motion_nap_schedule)
                    val actionWidth = with(LocalDensity.current) { measure.measure(action, option, maxLines = 1).size.width.toDp() + 10.dp }
                    val startWidth = with(LocalDensity.current) { measure.measure(stringResource(R.string.nap_start),
                        MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), maxLines = 1).size.width.toDp() + 25.dp }
                    val enough = LocalDensity.current.fontScale <= 1.15f &&
                        this@BoxWithConstraints.maxWidth >= startWidth + reserved + 48.dp + LakeControls.gutter * 2 + actionWidth
                    Box(if (enough) Modifier.weight(1f) else Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        NocturneTextButton(onClick = schedule, enabled = enabled, contentPadding = PaddingValues(horizontal = 4.dp),
                            modifier = Modifier.testTag("quick-nap-schedule")) {
                            Text(action, style = option, color = if (enabled) accent else androidx.compose.ui.graphics.Color.Unspecified)
                        }
                    }
                }
                if (inlineResume && resumeAction != null) Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    resumeAction()
                }
            }
            if (!inlineResume && resumeAction != null) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                resumeAction()
            }
        }
    }
}
