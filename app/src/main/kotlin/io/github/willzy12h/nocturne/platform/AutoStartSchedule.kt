package io.github.willzy12h.nocturne.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobScheduler
import android.content.Intent
import android.os.PersistableBundle
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.core.plan.AlarmPolicy
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.core.plan.WakeResolver
import io.github.willzy12h.nocturne.core.store.AutoStartMode
import io.github.willzy12h.nocturne.core.store.AutoStartSettings
import io.github.willzy12h.nocturne.core.store.ScheduledWake
import io.github.willzy12h.nocturne.core.store.WakePreference
import io.github.willzy12h.nocturne.core.store.BackupCodec
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.night.AlarmSource
import io.github.willzy12h.nocturne.night.ScheduledNap
import java.security.MessageDigest
import java.time.ZonedDateTime

enum class AutoStartWakeSource { ALARM, PROFILE, OVERRIDE }

/** Immutable inputs are checked again inside the command owner; an alarm never authorises a stale plan. */
data class AutoStartPlan(val settings: AutoStartSettings, val profile: Profile, val startAt: ZonedDateTime,
    val wakeAt: ZonedDateTime?, val wakeSource: AutoStartWakeSource?, val workingSlot: Int,
    val guardedAlarmCreator: String? = null, val guardedAlarmUid: Int? = null) {
    // A relative start at midnight belongs to the morning it serves, not the following evening's night.
    // Subtracting one wake date preserves the established key for ordinary pre-midnight starts.
    val key: String get() = "${settings.deviceId}:${wakeAt?.takeUnless { settings.mode == AutoStartMode.FIXED }?.toLocalDate()?.minusDays(1) ?: startAt.toLocalDate()}"
    val fingerprint: String get() {
        val source = listOf(BackupCodec.json.encodeToString(AutoStartSettings.serializer(), settings),
            BackupCodec.json.encodeToString(Profile.serializer(), profile), startAt.toString(), wakeAt?.toString().orEmpty(),
            wakeSource?.name.orEmpty(), workingSlot.toString()).joinToString("\n")
        val inputs = if (guardedAlarmCreator != null || guardedAlarmUid != null)
            listOf(source, guardedAlarmCreator.orEmpty(), guardedAlarmUid?.toString().orEmpty()).joinToString("\n") else source
        return MessageDigest.getInstance("SHA-256").digest(inputs.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
    fun ticket() = AutoStartTicket(startAt.toString(), key, fingerprint)
}

/** The only receiver/job extras: bounded time, night key and a digest of the reviewed settings/profile. */
data class AutoStartTicket(val startsAt: String, val key: String, val fingerprint: String) {
    fun extras() = PersistableBundle().apply {
        putString("start", startsAt); putString("key", key); putString("fingerprint", fingerprint)
    }
    fun putInto(intent: Intent): Intent = intent.putExtra("start", startsAt).putExtra("key", key).putExtra("fingerprint", fingerprint)
    companion object {
        fun read(start: String?, key: String?, fingerprint: String?): AutoStartTicket? {
            if (start == null || start.length > 100 || key == null || key.length > 160 ||
                fingerprint == null || !fingerprint.matches(Regex("[0-9a-f]{64}"))) return null
            if (runCatching { ZonedDateTime.parse(start) }.getOrNull() == null) return null
            return AutoStartTicket(start, key, fingerprint)
        }
        fun from(intent: Intent): AutoStartTicket? = runCatching {
            read(intent.getStringExtra("start"), intent.getStringExtra("key"), intent.getStringExtra("fingerprint"))
        }.getOrNull()
        fun from(extras: PersistableBundle): AutoStartTicket? = read(extras.getString("start"), extras.getString("key"), extras.getString("fingerprint"))
    }
}

object AutoStartSchedule {
    const val WINDOW_MS = 15 * 60 * 1000L
    private const val REQUEST = 6104
    private val claimPrefixes = listOf("charger:", "auto-skip:", "cancel:", "charger-unreadable:")

    internal fun claimed(graph: Graph, key: String): Boolean =
        key in graph.repository.automation.value.skippedStarts || claimPrefixes.any { "$it$key" in graph.repository.automation.value.claims }

    /** Keep a future skipped occurrence visible on Tonight so its owner can undo it until its start time. */
    fun nextEditable(graph: Graph): AutoStartPlan? =
        nextScheduled(graph, includeSkipped = true)?.takeIf { it.startAt.isAfter(graph.now()) }

    suspend fun setSkipped(graph: Graph, ticket: AutoStartTicket, skip: Boolean): Boolean {
        var changed = false
        graph.repository.updateAutomation { state ->
            val occurrence = nextEditable(graph)
            if (occurrence?.ticket() != ticket || ScheduledNap.skips(graph, ticket) ||
                (ticket.key in state.skippedStarts) == skip) return@updateAutomation state
            // A wake just after midnight can belong to yesterday's key. Keep that day's choices too.
            val oldest = graph.now().toLocalDate().minusDays(1).toString()
            val retained = state.skippedStarts.filterTo(mutableSetOf()) { it.substringAfterLast(':') >= oldest }
            if (skip) retained.add(ticket.key) else retained.remove(ticket.key)
            changed = true
            state.copy(skippedStarts = retained)
        }
        if (changed) ChargerJobs.sync(graph)
        return changed
    }

    /** One-way interpretation of the old charger setting; a subsequent explicit choice always wins. */
    fun settings(graph: Graph): AutoStartSettings {
        val saved = graph.repository.settings.value
        saved.platform.autoStart?.let { return it }
        val profile = saved.resolveBedtimeProfile(graph.repository.profiles.value, graph.now())
        return AutoStartSettings(enabled = saved.platform.chargerAutoStart,
            fixedMinute = profile?.bedtimeMinute ?: 22 * 60 + 30, profileId = profile?.id,
            deviceId = saved.platform.chargerDevice ?: saved.targetDevice,
            onlyIfCharging = saved.platform.chargerAutoStart)
    }

    suspend fun migrate(graph: Graph) {
        if (graph.repository.settings.value.demoMode || graph.repository.settings.value.platform.autoStart != null ||
            !graph.repository.settings.value.platform.chargerAutoStart) return
        graph.repository.updateSettings { saved ->
            if (saved.demoMode || saved.platform.autoStart != null || !saved.platform.chargerAutoStart) saved
            else saved.copy(platform = saved.platform.copy(autoStart = settings(graph), chargerAutoStart = false, chargerDevice = null))
        }
    }

    /** All surfaces and the final command guard resolve the same dated wake and fallback. */
    fun next(graph: Graph, after: ZonedDateTime = graph.now(), config: AutoStartSettings = settings(graph)): AutoStartPlan? {
        val saved = graph.repository.settings.value
        if (saved.demoMode || !config.enabled || config.validationErrors().isNotEmpty() ||
            saved.deviceId() != config.deviceId) return null
        val profile = graph.repository.profile(config.profileId!!) ?: return null
        val alarmPolicy = AlarmPolicy(saved)
        val guarded = alarmPolicy.requiresWakeConfirmation(profile)
        val inherit = config.wakeMode == ScheduledWake.INHERIT
        val followAlarm = config.wakeMode == ScheduledWake.ALARM
        val requireAlarm = followAlarm && config.skipIfMissing
        // A fixed profile opts out of the shared rule. Preserve the existing independent
        // Before-wake alarm choice for legacy installations without a shared rule.
        val fixedProfile = inherit && !profile.wakeSource.useAlarm && (alarmPolicy.hasGlobalProtection || !alarmPolicy.followsPhone)
        val canReadAlarm = alarmPolicy.followsPhone && !fixedProfile
        val needsChoice = (inherit && alarmPolicy.asksAboutPhone(profile)) ||
            (followAlarm && saved.wakePreference == WakePreference.CONFIRM_PHONE)
        val specific = config.specificWakeMinute.takeIf { config.wakeMode == ScheduledWake.TIME }
        val override = saved.resolveWakeOverride(after)?.wakeAt?.let { runCatching { ZonedDateTime.parse(it) }.getOrNull() }
        if (config.mode == AutoStartMode.FIXED) {
            val at = config.nextFixedStart(after)
            if (override != null && override.isAfter(at)) {
                if (!alarmPolicy.inWindow(override, at)) return null
                return AutoStartPlan(config, profile, at, override, AutoStartWakeSource.OVERRIDE, saved.workingSlot)
            }
            if (needsChoice || (requireAlarm && !canReadAlarm)) return null
            if (inherit) {
                // The old fixed schedule defers the ordinary profile decision to the moment of start.
                val wake = if (guarded || fixedProfile || !alarmPolicy.followsPhone)
                    WakeResolver.resolve(profile, at, null, alarmPolicy).time else null
                return AutoStartPlan(config, profile, at, wake, wake?.let { AutoStartWakeSource.PROFILE }, saved.workingSlot)
            }
            if (followAlarm && canReadAlarm) {
                val alarm = AlarmSource.describe(graph.context, saved)
                if (alarm != null && alarmPolicy.accept(alarm.time, alarm.creator, at) &&
                    alarmPolicy.acceptsGuardedWake(alarm.time, profile, at))
                    return AutoStartPlan(config, profile, at, alarm.time.withZoneSameInstant(at.zone),
                        AutoStartWakeSource.ALARM, saved.workingSlot, alarm.creator, alarm.creatorUid)
                if (requireAlarm) return null
            }
            val wake = specific?.let { WakeResolver.nextOccurrence(it, at) }
                ?: WakeResolver.resolve(profile, at, null, alarmPolicy).time
            if (!alarmPolicy.inWindow(wake, at) || !alarmPolicy.acceptsGuardedWake(wake, profile, at)) return null
            return AutoStartPlan(config, profile, at, wake, AutoStartWakeSource.PROFILE, saved.workingSlot)
        }
        val alarm = if (canReadAlarm && (inherit || followAlarm)) AlarmSource.describe(graph.context, saved) else null
        val offset = config.minutesBeforeWake.toLong()
        val accepted = alarm?.takeIf {
            val plannedStart = it.time.minusMinutes(offset)
            // The chosen offset is already bounded to 1–18 hours. Recheck the source and protected window.
            alarmPolicy.acceptsSource(it.creator) && alarmPolicy.acceptsGuardedWake(it.time, profile, plannedStart) &&
                !plannedStart.isAfter(after.plusHours(24))
        }?.time
        val suitableOverride = override?.takeIf {
            !guarded || it.minusMinutes(offset) in after..after.plusHours(24)
        }
        val preferred = suitableOverride ?: accepted
        val start = preferred?.minusMinutes(offset)
        if (preferred != null && start != null && !start.isBefore(after) && !start.isAfter(after.plusHours(24)))
            return AutoStartPlan(config, profile, start.withZoneSameInstant(after.zone), preferred.withZoneSameInstant(after.zone),
                if (suitableOverride != null) AutoStartWakeSource.OVERRIDE else AutoStartWakeSource.ALARM, saved.workingSlot,
                alarm?.creator.takeIf { suitableOverride == null && (guarded || followAlarm) },
                alarm?.creatorUid.takeIf { suitableOverride == null && (guarded || followAlarm) })
        if (needsChoice || (inherit && guarded) || requireAlarm) return null
        // A missed alarm-relative start cannot turn into a second, later fallback for that same wake date.
        val fallbackFrom = if (preferred != null && preferred.isAfter(after) && start!!.isBefore(after))
            maxOf(after.plusMinutes(offset), preferred.withZoneSameInstant(after.zone).toLocalDate().plusDays(1).atStartOfDay(after.zone))
            else after.plusMinutes(offset)
        val wake = if (specific == null && alarmPolicy.hasGlobalProtection && !fixedProfile) {
            // Use the rule for the date of waking, including the morning after a late start.
            val base = fallbackFrom.minusMinutes(offset)
            (0L..2L).firstNotNullOfOrNull { day ->
                alarmPolicy.usualWake(base.plusDays(day))?.takeUnless { it.isBefore(fallbackFrom) }
            } ?: return null
        } else WakeResolver.nextOccurrence(specific ?: profile.wakeSource.defaultWakeMinute, fallbackFrom)
        if (!fixedProfile && !alarmPolicy.acceptsGuardedWake(wake, profile, wake.minusMinutes(offset))) return null
        return AutoStartPlan(config, profile, wake.minusMinutes(offset), wake,
            AutoStartWakeSource.PROFILE, saved.workingSlot)
    }

    fun due(graph: Graph, ticket: AutoStartTicket? = null): AutoStartPlan? {
        val now = graph.now()
        if (ticket != null) {
            val start = runCatching { ZonedDateTime.parse(ticket.startsAt) }.getOrNull() ?: return null
            if (start.zone != now.zone || now.isBefore(start) || !now.isBefore(start.plusMinutes(15))) return null
            // A ticket can already be owned by a running job. Validate these exact inputs, never substitute another.
            if (ScheduledNap.skips(graph, ticket)) return null
            return next(graph, start.minusNanos(1))?.takeIf { it.ticket() == ticket }
        }
        // A notice about an unplugged charger is not an attempted start. A later plug-in
        // inside the grace period may still claim this exact occurrence once.
        val state = graph.repository.automation.value
        return dueEligible(graph, now) { it.key in state.skippedStarts || ScheduledNap.skips(graph, it.ticket()) ||
            "charger:${it.key}" in state.claims || "cancel:${it.key}" in state.claims }
    }

    /** Two different weekday rules can put two starts in the same delivery window across midnight. */
    private fun dueEligible(graph: Graph, now: ZonedDateTime, blocked: (AutoStartPlan) -> Boolean): AutoStartPlan? {
        var after = now.minusMinutes(15).plusNanos(1)
        while (!after.isAfter(now)) {
            val candidate = next(graph, after) ?: return null
            if (candidate.startAt.isAfter(now) || candidate.startAt.isBefore(after)) return null
            if (!blocked(candidate)) return candidate
            after = candidate.startAt.plusNanos(1)
        }
        return null
    }

    fun stillCurrent(graph: Graph, plan: AutoStartPlan): Boolean = due(graph, plan.ticket()) == plan

    private fun pending(graph: Graph, ticket: AutoStartTicket? = null): PendingIntent {
        val intent = Intent(graph.context, AutoStartReceiver::class.java)
        ticket?.putInto(intent)
        return PendingIntent.getBroadcast(graph.context, REQUEST, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
    fun exact(graph: Graph): Boolean = graph.context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** The UI and AlarmManager share this next eligible night; due() still validates an already owned attempt. */
    fun nextScheduled(graph: Graph): AutoStartPlan? = nextScheduled(graph, includeSkipped = false)

    private fun nextScheduled(graph: Graph, includeSkipped: Boolean): AutoStartPlan? {
        val queued = graph.context.getSystemService(JobScheduler::class.java).getPendingJob(ChargerJobs.ID)
            ?.takeUnless { it.isPeriodic }?.extras?.let(AutoStartTicket::from)?.key
        val blocked = graph.repository.automation.value.claims.mapNotNull { claim ->
            claimPrefixes.firstOrNull { claim.startsWith(it) }?.let { claim.removePrefix(it) }
        }.toSet() + listOfNotNull(queued) + if (includeSkipped) emptySet() else graph.repository.automation.value.skippedStarts
        val reserved = if (includeSkipped) emptySet() else ScheduledNap.reservedStarts(graph)
        fun excluded(plan: AutoStartPlan): Boolean = plan.key in blocked ||
            (reserved.isNotEmpty() && plan.fingerprint in reserved)
        dueEligible(graph, graph.now(), ::excluded)?.let { return it }
        var after = graph.now()
        repeat(blocked.size + reserved.size + 1) {
            val candidate = next(graph, after) ?: return null
            if (!excluded(candidate)) return candidate
            // A skip belongs to a local date, including both instances of a repeated wall-clock time.
            // Relative starts are keyed by their wake date, which may differ from their start date.
            val wake = candidate.wakeAt.takeUnless { candidate.settings.mode == AutoStartMode.FIXED }
            val nextDate = (wake ?: candidate.startAt).toLocalDate().plusDays(1).atStartOfDay(after.zone)
            after = if (wake == null) nextDate else nextDate.minusMinutes(candidate.settings.minutesBeforeWake.toLong())
        }
        return null
    }

    fun syncAlarm(graph: Graph) {
        val alarms = graph.context.getSystemService(AlarmManager::class.java)
        alarms.cancel(pending(graph))
        val upcoming = nextScheduled(graph) ?: return
        val operation = pending(graph, upcoming.ticket())
        val at = upcoming.startAt.toInstant().toEpochMilli()
        if (exact(graph)) {
            try { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation); return }
            catch (_: SecurityException) { /* Permission can be revoked between the query and the call. */ }
        }
        alarms.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MS, operation)
    }
}
