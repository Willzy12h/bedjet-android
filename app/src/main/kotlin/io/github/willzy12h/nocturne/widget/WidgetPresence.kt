package io.github.willzy12h.nocturne.widget

import android.app.Activity
import android.bluetooth.le.ScanFilter
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.companion.ObservingDevicePresenceRequest
import android.content.Context
import android.content.IntentSender
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.diagnostics.RadioEvent
import io.github.willzy12h.nocturne.diagnostics.RadioSource
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.night.NightActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android 16 and later: Android itself watches for the chosen BedJet and tells Nocturne when it comes into range, so an
 * asleep widget can wake with one read instead of polling. The person allows it once ([associate]); the system then binds
 * [WidgetPresenceService] when the BedJet appears. Earlier Android versions keep the other wake-ups (opening the app,
 * a grey widget tap).
 */
object WidgetPresence {
    /** Device presence by association, with [DevicePresenceEvent], arrived in Android 16 (API 36). */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 36

    private fun address(context: Context): String? {
        val settings = context.graph.repository.settings.value
        return if (settings.demoMode) null else DeviceId.address(settings.deviceId())
    }

    @RequiresApi(36)
    private fun association(context: Context): AssociationInfo? {
        val address = address(context) ?: return null
        val manager = context.getSystemService(CompanionDeviceManager::class.java) ?: return null
        return runCatching { manager.myAssociations }.getOrNull()
            ?.firstOrNull { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }
    }

    /** Whether the chosen BedJet is associated, so its presence wakes the widget. */
    fun associated(context: Context): Boolean = supported && association(context) != null

    /** Whether to offer the one-time prompt: Android 16+, a real BedJet chosen, not yet allowed. */
    fun offered(context: Context): Boolean = supported && address(context) != null && association(context) == null

    /** How an [associate] request ended. */
    enum class Result { ALLOWED, DECLINED, BUSY }

    /** How long Nocturne stays off the BedJet at most while Android looks for it. */
    internal const val SEARCH_PAUSE_MS = 3 * 60_000L

    /** True while this search holds the BedJet released; only that release is ended here. */
    private val searchPause = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Asks Android once to let Nocturne see the chosen BedJet's presence. A connected BedJet stops advertising, so
     * Nocturne first lets go of it ([NightActions.pauseForPairing]) and reconnects when Android's prompt ends.
     * [done] runs on the main thread.
     */
    fun associate(activity: Activity, done: (Result) -> Unit) {
        if (!supported) { done(Result.DECLINED); return }
        val graph = activity.graph
        graph.scope.launch {
            val pause = try {
                graph.actions.pauseForPairing(SEARCH_PAUSE_MS)
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { NightActions.PairingPause.BUSY }
            if (pause == NightActions.PairingPause.BUSY) { done(Result.BUSY); return@launch }
            if (pause == NightActions.PairingPause.PAUSED) searchPause.set(true)
            val finish = { ok: Boolean -> endSearchPause(activity); done(if (ok) Result.ALLOWED else Result.DECLINED) }
            if (Build.VERSION.SDK_INT >= 36) associateOn36(activity, finish) else finish(false)
        }
    }

    /**
     * Android's prompt has closed: Nocturne takes the BedJet back if this search let go of it. Also called when the
     * screen resumes, since a cancelled prompt may not report back.
     */
    fun endSearchPause(context: Context) {
        if (searchPause.getAndSet(false)) runCatching { context.graph.actions.endPairingPause() }
    }

    @RequiresApi(36)
    private fun associateOn36(activity: Activity, done: (Boolean) -> Unit) {
        val address = address(activity) ?: run { done(false); return }
        val manager = activity.getSystemService(CompanionDeviceManager::class.java) ?: run { done(false); return }
        val filter = BluetoothLeDeviceFilter.Builder().setScanFilter(ScanFilter.Builder().setDeviceAddress(address).build()).build()
        val request = AssociationRequest.Builder().addDeviceFilter(filter).setSingleDevice(true).build()
        runCatching {
            manager.associate(request, activity.mainExecutor, object : CompanionDeviceManager.Callback() {
                override fun onAssociationPending(intentSender: IntentSender) {
                    runCatching { activity.startIntentSender(intentSender, null, 0, 0, 0) }.onFailure { done(false) }
                }
                override fun onAssociationCreated(associationInfo: AssociationInfo) {
                    // A consent made in setup can predate the first widget. Never keep Android
                    // observing an absent placement or an old selection.
                    val app = activity.applicationContext
                    app.graph.scope.launch {
                        val enabled = withContext(Dispatchers.IO) { sync(app, associationInfo.id) }
                        done(enabled)
                    }
                }
                override fun onFailure(error: CharSequence?) { done(false) }
            })
        }.onFailure { done(false) }
    }

    /** Reconcile only on placement, consent and device changes. No scan, timer or disassociation. */
    @RequiresApi(36)
    @Synchronized internal fun sync(context: Context, approved: Int? = null): Boolean {
        val manager = context.getSystemService(CompanionDeviceManager::class.java) ?: return false
        val associations = runCatching { manager.myAssociations }.getOrNull() ?: return false
        val selected = address(context)?.let { address ->
            associations.firstOrNull { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }?.id
        }
        val placed = runCatching { WidgetRefresh.placed(context) }.getOrNull() ?: return false
        val prefs = context.getSharedPreferences("widget_presence", Context.MODE_PRIVATE)
        // Only remember app-local association IDs. System association ownership is checked every time.
        val previous = PresenceState(
            prefs.getStringSet("watching", emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet(),
            prefs.getStringSet("paused", emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet())
        val next = previous.reconcile(associations.map { it.id }.toSet(), selected, placed, approved) { id, enable ->
            runCatching {
                val request = ObservingDevicePresenceRequest.Builder().setAssociationId(id).build()
                if (enable) manager.startObservingDevicePresence(request) else manager.stopObservingDevicePresence(request)
            }.isSuccess
        }
        if (next != previous) prefs.edit {
            putStringSet("watching", next.watching.map { it.toString() }.toSet())
            putStringSet("paused", next.paused.map { it.toString() }.toSet())
        }
        return selected != null && (approved == null || selected == approved) &&
            (if (placed) selected in next.watching else selected in next.paused)
    }

    internal fun canWake(context: Context) = WidgetRefresh.interactive(context) && WidgetRefresh.canReadNow(context) &&
        !context.graph.sessions.hasStatusDemand && !context.graph.sessions.released.value

    /**
     * An optional, system-initiated wake. Don't start a connection for an invisible or removed
     * widget. The existing association, grey-tap route and rate limit remain intact.
     */
    @RequiresApi(36)
    internal fun appeared(context: Context, associationId: Int): Job? {
        if (!canWake(context) || association(context)?.id != associationId) return null
        val settings = context.graph.repository.settings.value
        val now = System.currentTimeMillis()
        if (!WidgetLinkRules.presenceReads(WidgetLink.facts(context), now, settings.deviceId() != null, settings.demoMode)) return null
        WidgetLink.presenceRead(context, now)
        return context.graph.scope.launch {
            try {
                // Only a good read wakes it; a miss leaves the widget as it was rather than restarting the tries.
                val at = context.graph.activityMeter.visibility()
                val read = context.graph.actions.readForWidget(io.github.willzy12h.nocturne.night.WidgetReadSource.NEARBY)
                WidgetMetrics.checked(context, read, nearby = true, at = at)
                if (read == io.github.willzy12h.nocturne.night.WidgetRead.READ)
                    WidgetLink.markRead(context, System.currentTimeMillis())
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { android.util.Log.w("Widget", "Presence read ended")
            } finally {
                WidgetRefresh.sync(context)
                context.graph.widgetPush.send()
            }
        }
    }
}

/** Bound by Android while the associated BedJet is in range (Android 16 and later). */
class WidgetPresenceService : CompanionDeviceService() {
    private var read: Job? = null
    private val task by lazy { graph.bluetoothTrace.task(RadioSource.NEARBY) }
    override fun onCreate() {
        super.onCreate()
        graph.bluetoothTrace.event(RadioEvent.SERVICE_START, task)
    }

    override fun onDestroy() {
        read?.cancel()
        graph.bluetoothTrace.completed(RadioEvent.SERVICE_END, task)
        super.onDestroy()
    }

    @RequiresApi(36)
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        if (event.event == DevicePresenceEvent.EVENT_BLE_APPEARED && read?.isActive != true)
            read = WidgetPresence.appeared(applicationContext, event.associationId)
    }
}
