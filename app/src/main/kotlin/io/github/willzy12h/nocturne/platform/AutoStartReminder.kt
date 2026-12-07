package io.github.willzy12h.nocturne.platform

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.ui.Format
import java.time.Duration

/** One local notification lead alarm. Its ticket is never sent to the command scheduler. */
@android.annotation.SuppressLint("MissingPermission") // current() checks delivery permission again after claiming.
internal object AutoStartReminder {
    const val ACTION = "io.github.willzy12h.nocturne.SCHEDULED_START_REMINDER"
    const val ID = 6106
    private const val FINGERPRINT = "scheduledStartFingerprint"
    private const val LEAD_MINUTES = 30L

    private fun current(graph: Graph): AutoStartPlan? {
        if (!graph.repository.settings.value.platform.scheduledStartReminder ||
            !PlatformNotifications.available(graph.context)) return null
        return AutoStartSchedule.nextScheduled(graph)?.takeIf { it.startAt.isAfter(graph.now()) }
    }

    private fun pending(graph: Graph, ticket: AutoStartTicket? = null): PendingIntent {
        val intent = Intent(graph.context, AutoStartReceiver::class.java).setAction(ACTION)
        ticket?.putInto(intent)
        return PendingIntent.getBroadcast(graph.context, ID, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun sync(graph: Graph) {
        val context = graph.context
        val alarms = context.getSystemService(AlarmManager::class.java)
        val manager = context.getSystemService(NotificationManager::class.java)
        alarms.cancel(pending(graph))
        val plan = current(graph)
        val posted = manager.activeNotifications.firstOrNull { it.id == ID }
        if (posted != null && (plan == null ||
                posted.notification.extras.getString(FINGERPRINT) != plan.fingerprint)) manager.cancel(ID)
        if (plan == null || claim(plan) in graph.repository.automation.value.claims) return
        val at = maxOf(graph.now(), plan.startAt.minusMinutes(LEAD_MINUTES)).toInstant().toEpochMilli()
        val operation = pending(graph, plan.ticket())
        if (AutoStartSchedule.exact(graph)) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
                return
            } catch (_: SecurityException) { /* Schedule inexactly if permission changed. */ }
        }
        alarms.setWindow(AlarmManager.RTC_WAKEUP, at, AutoStartSchedule.WINDOW_MS, operation)
    }

    suspend fun deliver(graph: Graph, ticket: AutoStartTicket) {
        val plan = current(graph)?.takeIf { it.ticket() == ticket } ?: return
        if (graph.now().isBefore(plan.startAt.minusMinutes(LEAD_MINUTES))) return
        if (!graph.repository.claimAutomation(claim(plan)) || current(graph)?.ticket() != ticket) return
        val context = graph.context
        val remaining = Duration.between(graph.now(), plan.startAt).toMillis()
        if (remaining <= 0) return
        val view = PlatformNotifications.viewTonight(context)
        val notification = NotificationCompat.Builder(context, PlatformNotifications.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.auto_start_reminder_title, Format.clock(plan.startAt)))
            .setContentText(context.getString(R.string.auto_start_reminder_text))
            .setContentIntent(view)
            .addAction(0, context.getString(R.string.notify_view_tonight), view)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setTimeoutAfter(remaining)
            .addExtras(Bundle().apply { putString(FINGERPRINT, plan.fingerprint) })
            .build()
        try {
            NotificationManagerCompat.from(context).notify(ID, notification)
        } catch (_: SecurityException) { /* Notification permission can be revoked during delivery. */ }
    }

    private fun claim(plan: AutoStartPlan) = "start-reminder:${plan.fingerprint}"
}
