package io.github.willzy12h.nocturne.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.diagnostics.ActivityField
import io.github.willzy12h.nocturne.diagnostics.ActivityFilter
import io.github.willzy12h.nocturne.graph
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume

/** One publisher per application graph, shared by the observer, system broadcasts and short read jobs. */
internal class WidgetPush(private val app: Context) {
    val controlsVersion = MutableStateFlow(0L)
    val actionVersion = MutableStateFlow(0L)
    data class Pins(val controls: Boolean = false, val singles: Boolean = false) {
        val placed get() = controls || singles
    }
    val pins = MutableStateFlow(Pins())

    // A placement opts into filtering only after its own composition identifies a standard preset or Off.
    // Never persist IDs. Unknown, edited and legacy tiles use the normal refresh path.
    internal class Tile {
        val version = MutableStateFlow(0L)
        @Volatile var indicator: Mode? = null
    }
    private val tiles = ConcurrentHashMap<Int, Tile>()
    fun tile(id: Int) = tiles.computeIfAbsent(id) { Tile() }
    fun invalidateTile(id: Int) { tiles[id]?.indicator = null }
    fun forgetTile(id: Int) { tiles.remove(id) }
    private val lock = Mutex()
    private var controls: WidgetFrame? = null
    private var summary: NightSummary? = null
    private var action: WidgetButtons? = null
    private var deferred: Job? = null

    fun placementChanged() {
        val found = runCatching {
            val manager = AppWidgetManager.getInstance(app)
            fun any(type: Class<*>) = manager.getAppWidgetIds(ComponentName(app, type)).isNotEmpty()
            Pins(any(QuickControlsReceiver::class.java), any(SingleActionReceiver::class.java))
        }.getOrElse {
            WidgetRefresh.sync(app)
            return
        }
        if (!found.controls) {
            deferred?.cancel()
            deferred = null
            controls = null
            summary = null
        }
        if (!found.singles) {
            action = null
            tiles.clear()
        }
        pins.value = found
        WidgetRefresh.sync(app)
    }

    /** Re-read under the lock. A delayed observer must never publish an older frame over a newer tap. */
    suspend fun send(automatic: Boolean = true, force: Boolean = false) {
        try { lock.withLock { publish(automatic, force) } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { android.util.Log.w("Widget", "Widget refresh unavailable") }
    }

    private suspend fun publish(automatic: Boolean, force: Boolean) {
        val at = app.graph.activityMeter.visibility()
        val installed = pins.value
        if (!installed.placed) return
        if (WidgetRefresh.checksEnabled(app)) WidgetRefresh.sync(app)
        val next = if (installed.controls) widgetFrame(app) else null
        val old = controls
        val buttons = next?.buttons ?: widgetButtons(app)
        val current = next?.let {
            nightSummary(app, buttons.active, widgetReading(app, buttons.active, buttons.link), buttons.runtime)
        }
        val buttonsChanged = installed.singles && (force || action != buttons)
        val controlsChanged = next != null && (force || next != old || summary != current)
        if (!controlsChanged && !buttonsChanged) {
            app.graph.activityMeter.record(ActivityField.FILTERED, at = at)
            return
        }
        // Only a passive time/temperature change can wait. Never defer a stale indicator, change of
        // target, command, planned phase boundary, Off or reconnection. No timer while the display sleeps.
        val readout = old != null && next != null && next != old && next.onlyReadoutChanged(old) && summary == current
        if (!force && automatic && !buttonsChanged && readout && !WidgetRefresh.interactive(app)) {
            if (deferred?.isActive != true) {
                // Assign before starting: the display may already be awake when the receiver registers.
                val listener = app.graph.scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        awaitScreenOn()
                        if (deferred === coroutineContext[Job]) {
                            deferred = null
                            send()
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: RuntimeException) { android.util.Log.w("Widget", "Display listener unavailable") }
                }
                deferred = listener
                listener.start()
            }
            return
        }
        // A newer full frame supersedes the one waiting for screen-on.
        deferred?.cancel()
        deferred = null
        val before = old?.buttons ?: action
        val reason = when {
            !automatic -> ActivityField.TAP
            force -> ActivityField.CLOCK
            before == null -> ActivityField.INITIAL
            before.link != buttons.link -> ActivityField.LINK
            before.settings != buttons.settings || before.dark != buttons.dark ||
                before.profiles != buttons.profiles -> ActivityField.DESIGN
            readout -> ActivityField.READOUT
            before.active != buttons.active || before.step != buttons.step || before.tonight != buttons.tonight ||
                current != summary || next?.phase != old?.phase || next?.wake != old?.wake -> ActivityField.PLAN
            else -> ActivityField.STATUS
        }
        var sent = 0
        if (controlsChanged) {
            // A partial or interrupted hand-off cannot certify the next frame as a duplicate.
            controls = null
            summary = null
            controlsVersion.value++
            val result = push(QuickControlsReceiver::class.java, QuickControlsWidget(), at)
            sent += result.sent
            if (result.complete) {
                controls = next
                summary = current
            }
        }
        if (buttonsChanged) {
            actionVersion.value++
            val previous = action
            action = null
            val result = push(SingleActionReceiver::class.java, SingleActionWidget(), at) { id ->
                val tile = tiles[id]
                val skip = !force && automatic && previous != null && buttons.sameTileIndicator(previous, tile?.indicator)
                if (!skip && tile != null) tile.version.value++
                !skip
            }
            sent += result.sent
            if (result.complete) action = buttons
        }
        WidgetMetrics.pushed(app, sent, automatic, reason, at)
    }

    /** Suppress only a proven equal indicator. Never skip a stale report, a target change or a night. */
    private fun WidgetButtons.sameTileIndicator(old: WidgetButtons, preset: Mode?): Boolean {
        if (preset == null || active != null || mode == null || old.mode == null || link != WidgetLinkState.AWAKE ||
            old.copy(mode = mode, matchesPreset = matchesPreset) != this) return false
        fun lit(buttons: WidgetButtons) = buttons.mode == preset && (preset == Mode.STANDBY || buttons.matchesPreset)
        return lit(this) == lit(old)
    }

    private data class Delivery(val sent: Int, val complete: Boolean)

    /** Update only pinned instances. A launcher removal during delivery cannot suppress another placement. */
    private suspend fun push(receiver: Class<*>, widget: GlanceAppWidget, at: ActivityFilter,
        needed: (Int) -> Boolean = { true }): Delivery {
        val ids = AppWidgetManager.getInstance(app).getAppWidgetIds(ComponentName(app, receiver))
        if (ids.isEmpty()) return Delivery(0, true)
        val manager = GlanceAppWidgetManager(app)
        var sent = 0
        var skipped = 0
        for (id in ids) {
            if (!needed(id)) {
                skipped++
                continue
            }
            try {
                widget.update(app, manager.getGlanceIdBy(id))
                sent++
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { android.util.Log.w("Widget", "Widget update unavailable (${failure.javaClass.simpleName})") }
        }
        val failed = ids.size - sent - skipped
        if (skipped > 0) app.graph.activityMeter.record(ActivityField.SPARED, skipped, at = at)
        if (failed > 0) app.graph.activityMeter.record(ActivityField.MISSED_UPDATE, failed, at = at)
        return Delivery(sent, failed == 0)
    }

    /** Registered only while a readout is dirty. Screen-on publishes cached state, never a Bluetooth read. */
    private suspend fun awaitScreenOn() = suspendCancellableCoroutine<Unit> { waiter ->
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_ON && waiter.isActive) {
                    runCatching { app.unregisterReceiver(this) }
                    waiter.resume(Unit)
                }
            }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED)
        waiter.invokeOnCancellation { runCatching { app.unregisterReceiver(receiver) } }
        if (WidgetRefresh.interactive(app)) receiver.onReceive(app, Intent(Intent.ACTION_SCREEN_ON))
    }
}
