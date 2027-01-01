package io.github.willzy12h.nocturne.widget

import android.Manifest
import io.github.willzy12h.nocturne.ble.BluetoothAvailability
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.edit
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.diagnostics.RadioEvent
import io.github.willzy12h.nocturne.diagnostics.RadioSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Nocturne pushes changes to Glance. Neither widget polls by default. For changes made with another
 * controller, the owner can opt into one shared, best-effort status check while the screen is on.
 * This is independent of an explicit widget tap and of Android's optional nearby-device callback.
 */
object WidgetRefresh {
    // Glance's WorkManager uses the default nonnegative job-ID range; ChargerJobs holds -6100.
    const val ID = -6101
    internal const val PERIOD_MS = 30 * 60_000L
    private const val CHECK_BETWEEN = "check_between_updates"

    // A phone-local choice, not a profile property, exported backup field or per-placement style.
    private fun prefs(context: Context) = context.getSharedPreferences("widget_refresh", Context.MODE_PRIVATE)
    fun checksEnabled(context: Context): Boolean = prefs(context).getBoolean(CHECK_BETWEEN, false)

    fun setChecksEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(CHECK_BETWEEN, enabled) }
        sync(context)
    }

    internal fun interactive(context: Context) =
        context.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true

    /** Timing gate shared with the read back-off tests. Admission is checked again at delivery. */
    internal fun due(context: Context, nowMs: Long): Boolean {
        val facts = WidgetLink.facts(context)
        return interactive(context) && WidgetLinkRules.readsInBackground(facts) &&
            WidgetReadBackoff.due(nowMs, facts.lastMissMs, facts.misses)
    }

    internal fun record(context: Context, read: io.github.willzy12h.nocturne.night.WidgetRead, nowMs: Long) {
        when (read) {
            io.github.willzy12h.nocturne.night.WidgetRead.READ -> WidgetLink.markRead(context, nowMs)
            io.github.willzy12h.nocturne.night.WidgetRead.NOT_REACHED -> WidgetLink.recordMiss(context, nowMs)
            io.github.willzy12h.nocturne.night.WidgetRead.STEPPED_ASIDE -> Unit
        }
    }

    /** Clear the optional check's back-off: the BedJet answered, or the app was opened and connects by itself. */
    fun resetBackoff(context: Context) = WidgetLink.clearBackoff(context)

    fun placed(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        return listOf(QuickControlsReceiver::class.java, SingleActionReceiver::class.java).any {
            manager.getAppWidgetIds(ComponentName(context, it)).isNotEmpty()
        }
    }

    internal fun readable(context: Context): Boolean {
        val settings = context.graph.repository.settings.value
        return !settings.demoMode && settings.deviceId() != null &&
            placed(context) &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    }

    private fun wanted(context: Context) = checksEnabled(context) &&
        WidgetLinkRules.readsInBackground(WidgetLink.facts(context)) && readable(context)

    // Admission only. Turning Bluetooth off must neither count as a missed BedJet nor
    // remove an opted-in periodic job that will still be wanted when Bluetooth returns.
    internal fun canReadNow(context: Context) = readable(context) &&
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
        BluetoothAvailability.read(context) == BluetoothAvailability.State.ENABLED

    internal fun canCheck(context: Context, nowMs: Long) =
        checksEnabled(context) && due(context, nowMs) && canReadNow(context) &&
            !context.graph.sessions.hasStatusDemand && !context.graph.sessions.released.value &&
            // A report just received during the app's warm connection is already good enough for the widget.
            quickSurfaceReading(context, active = null, allowLive = true).fresh == null

    /** Drop the persisted 15-minute job on upgrade. Don't reset an already correct interval on each update. */
    fun sync(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        val pending = scheduler.getPendingJob(ID)
        if (!runCatching { wanted(context) }.getOrDefault(false)) {
            if (pending != null) scheduler.cancel(ID)
            return
        }
        if (pending?.isPeriodic == true && pending.intervalMillis == PERIOD_MS) return
        runCatching {
            scheduler.schedule(JobInfo.Builder(ID, ComponentName(context, WidgetRefreshService::class.java))
                .setPeriodic(PERIOD_MS).setPersisted(true).build())
        }
    }
}

// WidgetRefresh.ID is negative, outside WorkManager's default nonnegative range, as ChargerJobs.ID is.
@android.annotation.SuppressLint("SpecifyJobSchedulerIdRange")
class WidgetRefreshService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var running: Job? = null
    private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        if (params.jobId != WidgetRefresh.ID || running != null) return false
        // A previously persisted job may arrive before the updater has reconciled an upgrade.
        if (!WidgetRefresh.canCheck(this, System.currentTimeMillis())) {
            val trace = graph.bluetoothTrace
            if (trace.recording) trace.event(RadioEvent.JOB_SKIP, trace.task(RadioSource.SCHEDULED))
            WidgetRefresh.sync(this)
            return false
        }
        stopped = false
        val trace = graph.bluetoothTrace
        val task = trace.task(RadioSource.SCHEDULED)
        trace.event(RadioEvent.JOB_START, task)
        running = scope.launch(task, start = CoroutineStart.LAZY) {
            try {
                val at = graph.activityMeter.visibility()
                val read = graph.actions.readForWidget()
                WidgetMetrics.checked(this@WidgetRefreshService, read, nearby = false, at = at)
                WidgetRefresh.record(this@WidgetRefreshService, read, System.currentTimeMillis())
                if (read != io.github.willzy12h.nocturne.night.WidgetRead.STEPPED_ASIDE) graph.widgetPush.send()
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { android.util.Log.w("Widget", "Background status read ended")
            } finally {
                running = null
                if (!stopped) jobFinished(params, false)
                WidgetRefresh.sync(this@WidgetRefreshService)
            }
        }
        running?.invokeOnCompletion { cause ->
            if (cause is CancellationException) trace.event(RadioEvent.CANCELLED, task)
            trace.completed(RadioEvent.JOB_END, task)
        }
        running?.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (params.jobId != WidgetRefresh.ID) return false
        stopped = true
        running?.cancel()
        return false // The next period reads again; a stopped read is not retried early.
    }

    override fun onDestroy() { stopped = true; scope.cancel(); super.onDestroy() }
}

/** Reads less often while the BedJet is not found: 30 minutes after one miss, an hour after two, then two hours (then sleep). */
object WidgetReadBackoff {
    fun waitMinutes(misses: Int): Long = when {
        misses <= 0 -> 0
        misses == 1 -> 30
        misses == 2 -> 60
        else -> 120
    }

    fun due(nowMs: Long, lastMissMs: Long, misses: Int): Boolean =
        misses <= 0 || nowMs < lastMissMs || nowMs - lastMissMs >= waitMinutes(misses) * 60_000
}
