package io.github.willzy12h.nocturne.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.*
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.core.store.Settings
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.time.Instant
import java.time.ZonedDateTime

object BedtimeReminders {
    private const val REQUEST=6103
    private fun pending(graph: Graph,intent: Intent)=PendingIntent.getBroadcast(graph.context,REQUEST,intent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    internal data class Occurrence(val profile: String, val minute: Int, val bedtime: ZonedDateTime, val due: ZonedDateTime,
        val evening: LocalDate) {
        val claim get() = "reminder:$evening"
    }

    internal fun occurrence(settings: Settings, profiles: List<Profile>, profile: Profile, date: LocalDate, zone: ZoneId): Occurrence? {
        if (!settings.platform.bedtimeReminder || settings.platform.validationErrors().isNotEmpty() ||
            profile.bedtimeMinute !in 0..1439) return null
        // Resolve a gap forwards and an overlap to its first instant, both at booking and at delivery.
        val at = date.atStartOfDay().plusMinutes(profile.bedtimeMinute.toLong()).atZone(zone)
        if (at.toLocalDate() != date || settings.resolveBedtimeProfile(profiles, at)?.id != profile.id) return null
        return Occurrence(profile.id, profile.bedtimeMinute, at, at.minusMinutes(settings.platform.reminderMinutes.toLong()),
            settings.manualNightDate(at))
    }

    internal fun next(settings: Settings, profiles: List<Profile>, now: ZonedDateTime, claims: List<String>): Occurrence? {
        if (!settings.platform.bedtimeReminder || settings.platform.validationErrors().isNotEmpty()) return null
        val first = now.plusMinutes(settings.platform.reminderMinutes.toLong()).toLocalDate()
        for (offset in 0L..7L) {
            val date = first.plusDays(offset)
            profiles.mapNotNull { occurrence(settings, profiles, it, date, now.zone) }
                .filter { it.due.isAfter(now) && it.claim !in claims }
                .minByOrNull { it.due.toInstant() }?.let { return it }
        }
        return null
    }

    fun sync(graph: Graph) {
        val alarms = graph.context.getSystemService(AlarmManager::class.java)
        val intent = Intent(graph.context, BedtimeReminderReceiver::class.java)
        alarms.cancel(pending(graph, intent))
        val repo = graph.repository
        val next = next(repo.settings.value, repo.profiles.value, graph.now(), repo.automation.value.claims) ?: return
        intent.putExtra("profile", next.profile).putExtra("bedtime", next.bedtime.toString())
            .putExtra("minute", next.minute).putExtra("due", next.due.toString())
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.due.toInstant().toEpochMilli(), pending(graph, intent))
    }

    internal fun alreadyStarted(night: ActiveNight?, reminder: Occurrence, now: ZonedDateTime): Boolean {
        if (night == null || night.confidence != Confidence.CONFIRMED || night.pending != null ||
            night.trackingManual || night.isNap || night.isQuickPreset || night.isTestRun || night.actualEnd != null) return false
        val start = runCatching { ZonedDateTime.parse(night.startedAt).withZoneSameInstant(now.zone) }.getOrNull() ?: return false
        val end = runCatching { ZonedDateTime.parse(night.endsAt) }.getOrNull() ?: return false
        val evening = if (start.hour < 12) start.toLocalDate().minusDays(1) else start.toLocalDate()
        return evening == reminder.evening && !now.isBefore(start) && now.isBefore(end)
    }

    suspend fun deliver(graph: Graph, profileId: String, bedtime: ZonedDateTime, minute: Int? = null, due: String? = null): Boolean {
        val repo = graph.repository
        val profile = repo.profile(profileId) ?: return false
        val scheduled = occurrence(repo.settings.value, repo.profiles.value, profile, bedtime.toLocalDate(), graph.now().zone) ?: return false
        if (scheduled.bedtime != bedtime || minute != null && scheduled.minute != minute ||
            due != null && scheduled.due.toString() != due) return false
        fun eligible(): Boolean {
            val now = graph.now()
            return !now.isBefore(scheduled.due) && now.isBefore(bedtime.plusMinutes(120)) &&
                repo.profile(profileId) == profile &&
                occurrence(repo.settings.value, repo.profiles.value, profile, bedtime.toLocalDate(), now.zone) == scheduled &&
                !alreadyStarted(repo.activeNight.value, scheduled, now) && PlatformNotifications.available(graph.context)
        }
        if (!eligible()) return false
        val preview=Intent(graph.context,PlatformActionActivity::class.java).putExtra("profile",profileId)
        val builder=NotificationCompat.Builder(graph.context,PlatformNotifications.CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(graph.context.getString(R.string.feature_reminder_title,profile.name))
            .setContentText(graph.context.getString(R.string.feature_reminder_preview)).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(graph.context,REQUEST,preview,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        // "Ask each night": an alarm Android didn't name can be used for tonight from here, with one tap.
        UnnamedAlarmOffer.current(graph,profileId)?.let { offer ->
            val use=Intent(graph.context,UnnamedAlarmReceiver::class.java).putExtra("profile",profileId).putExtra("wake",offer.toString())
            builder.addAction(0,graph.context.getString(R.string.missing_alarm_use_unnamed,io.github.willzy12h.nocturne.ui.Format.clock(offer)),
                PendingIntent.getBroadcast(graph.context,REQUEST,use,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        if (!repo.claimAutomation(scheduled.claim, ::eligible) || !eligible()) return false
        return try {
            NotificationManagerCompat.from(graph.context).notify(PlatformNotifications.REMINDER_ID,builder.build())
            true
        } catch (_: SecurityException) { false } // Permission can be revoked after the eligibility check.
    }
}
class BedtimeReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        val pending=goAsync()
        context.graph.scope.launch {
            try { withTimeout(8_000) {
                val bedtime=intent.getStringExtra("bedtime")?.let { runCatching {ZonedDateTime.parse(it)}.getOrNull() }
                val profile=intent.getStringExtra("profile")
                if (bedtime != null && profile != null) BedtimeReminders.deliver(context.graph, profile, bedtime,
                    intent.getIntExtra("minute", -1).takeIf { it >= 0 }, intent.getStringExtra("due"))
                BedtimeReminders.sync(context.graph)
            } } finally {pending.finish()}
        }
    }
}

/** The unnamed alarm "Ask each night" would offer now, before tonight's night starts; null when there's none to offer. */
object UnnamedAlarmOffer {
    fun current(graph: Graph,profileId: String): ZonedDateTime? {
        val repo=graph.repository
        if (repo.activeNight.value != null) return null
        val profile=repo.profile(profileId) ?: return null
        val settings=repo.settings.value
        val alarm=io.github.willzy12h.nocturne.night.AlarmSource.describe(graph.context,settings)
        return io.github.willzy12h.nocturne.night.AlarmExplanation.resolve(settings,profile,graph.now(),alarm).unnamedOffer
    }
}

/** The reminder's "Use the 06:30 alarm tonight": checked again at the tap, then saved as tonight's wake time. */
class UnnamedAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        val pending=goAsync()
        context.graph.scope.launch {
            try { withTimeout(8_000) {
                val graph=context.graph
                val profile=intent.getStringExtra("profile")
                val wake=intent.getStringExtra("wake")?.let { runCatching {ZonedDateTime.parse(it)}.getOrNull() }
                // Only the same alarm, still offered: the mode, the alarm or a started night may have changed since.
                if (profile != null && wake != null && UnnamedAlarmOffer.current(graph,profile)?.toInstant() == wake.toInstant())
                    graph.actions.setWakeOverride(wake,null)
                NotificationManagerCompat.from(context).cancel(PlatformNotifications.REMINDER_ID)
            } } finally {pending.finish()}
        }
    }
}
