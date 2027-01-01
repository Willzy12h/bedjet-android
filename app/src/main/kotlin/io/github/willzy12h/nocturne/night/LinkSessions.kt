package io.github.willzy12h.nocturne.night

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.core.link.BedJetError
import io.github.willzy12h.nocturne.core.link.BedJetLink
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.diagnostics.BluetoothTrace
import io.github.willzy12h.nocturne.diagnostics.RadioEvent
import io.github.willzy12h.nocturne.diagnostics.RadioSource
import io.github.willzy12h.nocturne.diagnostics.RadioTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Shares Nocturne's connection between the visible app and background work. Ordinary app switches keep
 * a short grace while the display is interactive. Screen-off drops unused grace, never a command in use.
 * The last owner cancels outstanding acquisition and releases our own handle. A different Bluetooth client
 * can still keep the Android link alive.
 */
class LinkSessions(
    private val scope: CoroutineScope,
    private val currentLink: () -> BedJetLink,
    private val now: () -> Long,
    private val graceMs: Long = GRACE_MS,
    private val handedOver: () -> Boolean = { false },
    private val interactive: () -> Boolean = { true },
) {
    constructor(graph: Graph) : this(graph.scope, { graph.link }, { graph.clock.millis() }, handedOver = {
        graph.repository.settings.value.deviceId() in graph.repository.runtime.value.releasedDevices
    }, interactive = { graph.context.getSystemService(PowerManager::class.java)?.isInteractive != false }) {
        trace = graph.bluetoothTrace
        val app = graph.context.applicationContext
        scope.launch {
            observePower.collect { observe ->
                if (observe && powerReceiver == null) {
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) = onPowerChanged()
                    }
                    ContextCompat.registerReceiver(app, receiver, IntentFilter().apply {
                        addAction(Intent.ACTION_SCREEN_OFF)
                        addAction(Intent.ACTION_SCREEN_ON)
                    }, ContextCompat.RECEIVER_NOT_EXPORTED)
                    powerReceiver = receiver
                    // Close the race between querying the display and registering.
                    onPowerChanged()
                } else if (!observe) stopWatchingPower(app)
            }
        }.invokeOnCompletion { stopWatchingPower(app) }
        scope.launch {
            combine(graph.repository.settings, graph.repository.runtime) { settings, runtime ->
                settings.deviceId() in runtime.releasedDevices
            }.distinctUntilChanged().collect { refreshHandOver() }
        }
    }

    // No permanent broadcast listener. Watch only while a screen, owner or grace period exists.
    internal var trace: BluetoothTrace? = null
    private var powerReceiver: BroadcastReceiver? = null
    private fun stopWatchingPower(app: Context) {
        powerReceiver?.let { runCatching { app.unregisterReceiver(it) } }
        powerReceiver = null
    }
    private val observePower = MutableStateFlow(false)
    @Volatile private var screenRequested = false
    private val lock = Mutex()
    @Volatile private var holders = 0
    private var fullStatusHolders = 0
    private val _statusDemand = MutableStateFlow(false)
    /** Event-driven demand for process work; connection grace alone is not demand. */
    val statusDemand: StateFlow<Boolean> = _statusDemand.asStateFlow()
    /** Only a visible screen or active connection owner needs routine full-status observations. */
    val hasStatusDemand: Boolean get() = holders > 0
    private var release: Job? = null
    private var held: BedJetLink? = null
    /** Connects under way, so the last release can call them off. */
    private val connects = mutableSetOf<Job>()
    @Volatile private var screenHold = false

    private val _released = MutableStateFlow(handedOver())
    /** True while the BedJet is released for another phone; see [suspendAutoConnect]. */
    val released: StateFlow<Boolean> = _released.asStateFlow()
    @Volatile private var releasedUntil: Long? = null
    private var releaseEnds: Job? = null
    /** Demo is disposable; its connection controls must not change the real phone-release choice. */
    private data class SavedRelease(val until: Long?)
    private var realRelease: SavedRelease? = null
    @Volatile private var demoTransition = false

    /** Keep screen reconnects out while repository publication and the release choice change together. */
    internal suspend fun beginDemoTransition() = lock.withLock {
        demoTransition = true
        stepAside()
        connects.forEach { it.cancel() }
    }

    @Synchronized internal fun finishDemoTransition(demo: Boolean) {
        try {
            if (demo) enterDemoSession() else exitDemoSession()
        } finally { demoTransition = false }
    }

    /** Called after the repository switches to the simulator; do not reconnect the outgoing real link. */
    private fun enterDemoSession() {
        if (realRelease != null) return
        realRelease = SavedRelease(releasedUntil)
        releaseEnds?.cancel()
        releaseEnds = null
        releasedUntil = null
        _released.value = false
    }

    /** Restore the absolute expiry, so time spent in demo cannot extend a real timed release. */
    private fun exitDemoSession() {
        val real = realRelease ?: return
        realRelease = null
        releaseEnds?.cancel()
        releasedUntil = real.until?.takeIf { now() < it }
        refreshHandOver()
        releaseEnds = releasedUntil?.takeUnless { it == Long.MAX_VALUE }?.let(::releaseTimer)
    }

    suspend fun <T> withConnection(releaseAfterMs: Long = graceMs, work: suspend (BedJetLink) -> T): T =
        useConnection(releaseAfterMs, passive = false, work)

    internal class SteppedAside : CancellationException()
    private val passiveOwner = AtomicReference<Job?>(null)

    /** Only an opportunistic read may be pre-empted. It has no command and has not changed the BedJet. */
    internal fun stepAside(): Job? = passiveOwner.get()?.also { it.cancel(SteppedAside()) }

    // Cover the command lock as well as the GATT lease. When a deliberate grey tap takes over,
    // the cancelled check must have released both before the tap tries to own the read.
    internal suspend fun <T> asPassiveOwner(work: suspend () -> T): T = coroutineScope {
        val owner = coroutineContext.job
        if (!passiveOwner.compareAndSet(null, owner)) throw SteppedAside()
        try {
            if (!interactive() || screenRequested || hasStatusDemand || !connectionAllowed()) throw SteppedAside()
            work()
        } finally {
            passiveOwner.compareAndSet(owner, null)
        }
    }

    internal suspend fun <T> withPassiveRead(work: suspend (BedJetLink) -> T): T =
        useConnection(0, passive = true, work)

    private suspend fun <T> useConnection(releaseAfterMs: Long, passive: Boolean, work: suspend (BedJetLink) -> T): T {
        val link = acquireOwner(releaseAfterMs, passive)
        try {
            return work(link)
        } finally {
            withContext(NonCancellable) { releaseOwner(releaseAfterMs, passive) }
        }
    }

    suspend fun acquire(releaseAfterMs: Long = graceMs): BedJetLink = acquireOwner(releaseAfterMs, passive = false)

    private suspend fun acquireOwner(releaseAfterMs: Long, passive: Boolean): BedJetLink {
        val link = hold(passive)
        try {
            if (isReleased()) throw BedJetError.NotConnected(RELEASED)
            connect(link, passive)
        } catch (e: Throwable) {
            withContext(NonCancellable) { releaseOwner(releaseAfterMs, passive) }
            throw e
        }
        return link
    }

    fun releaseLater(releaseAfterMs: Long = graceMs) {
        scope.launch { releaseOwner(releaseAfterMs, passive = false) }
    }

    private suspend fun releaseOwner(releaseAfterMs: Long, passive: Boolean) = lock.withLock {
        if (holders == 0) return@withLock
        holders--
        trace?.event(RadioEvent.HOLDERS, currentCoroutineContext()[RadioTask], value = holders.toLong())
        if (!passive) fullStatusHolders--
        _statusDemand.value = holders > 0
        held?.setStatusDemand(fullStatusHolders > 0)
        if (holders > 0) return@withLock
        connects.forEach { it.cancel() }
        release?.cancel()
        if (releaseAfterMs <= 0 || !interactive()) disconnectIdle()
        else release = scope.launch {
            trace?.event(RadioEvent.GRACE_MS, value = releaseAfterMs, checkpoint = true)
            delay(releaseAfterMs)
            lock.withLock { if (holders == 0) disconnectIdle() }
        }
    }

    /** Caller holds lock. Disconnect our handle only, without waiting for a shared BLE link to go down. */
    private suspend fun disconnectIdle() {
        release = null
        val outgoing = held
        held = null
        observePower.value = screenRequested
        trace?.event(RadioEvent.RELEASE, currentCoroutineContext()[RadioTask])
        outgoing?.disconnect()
    }

    internal fun onPowerChanged() {
        trace?.display(interactive())
        updateScreen()
        if (!interactive()) {
            stepAside()
            scope.launch {
                lock.withLock {
                    if (holders == 0 && held != null) {
                        release?.cancel()
                        disconnectIdle()
                    }
                }
            }
        }
    }

    /**
     * Holds the connection while the app is on screen, so the controls are live. Saying the same thing twice does
     * nothing. The hold stays even if connecting fails, or the BedJet is released, so [reconnect] can try again.
     */
    @Synchronized fun holdForScreen(hold: Boolean) {
        screenRequested = hold
        if (hold) stepAside()
        updateScreen()
    }

    @Synchronized private fun updateScreen() {
        val hold = screenRequested && interactive()
        if (screenRequested) observePower.value = true
        if (hold == screenHold) {
            if (!screenRequested) scope.launch {
                lock.withLock { if (!screenRequested && held == null) observePower.value = false }
            }
            return
        }
        screenHold = hold
        if (hold) {
            scope.launch(trace?.task(RadioSource.SCREEN) ?: EmptyCoroutineContext) {
                val link = hold()
                if (connectionAllowed()) runCatching { connect(link) }
            }
        } else {
            releaseLater()
        }
    }

    /** Tries the connection again while the screen holds it, or takes the screen's hold if it doesn't. */
    fun reconnect() {
        if (!screenHold) return holdForScreen(true)
        scope.launch(trace?.task(RadioSource.SCREEN) ?: EmptyCoroutineContext) { runCatching { withConnection { } } }
    }

    /**
     * Lets go of the BedJet now so another phone can connect, and refuses [acquire] until [resumeAutoConnect] or,
     * when [untilMs] is given, until that time.
     */
    @Synchronized fun suspendAutoConnect(untilMs: Long?): Job {
        releasedUntil = untilMs ?: Long.MAX_VALUE
        _released.value = true
        releaseEnds?.cancel()
        releaseEnds = untilMs?.let(::releaseTimer)
        return disconnectReleased()
    }

    /** Called after the per-device hand-over is committed to the local runtime journal. */
    @Synchronized internal fun disconnectReleased(): Job {
        stepAside()
        refreshHandOver()
        return scope.launch {
            lock.withLock {
                connects.forEach { it.cancel() }
                trace?.event(RadioEvent.RELEASE_FOR_PHONE)
                (held ?: currentLink()).disconnect()
            }
        }
    }

    @Synchronized private fun refreshHandOver() {
        _released.value = handedOver() || releasedUntil != null
    }

    /** Wall time can move backwards while the monotonic delay waits. Recheck the original absolute deadline. */
    private fun releaseTimer(deadline: Long): Job = scope.launch {
        while (releasedUntil == deadline) {
            val remaining = deadline - now()
            if (remaining <= 0) isReleased() else delay(minOf(remaining, RELEASE_POLL_MS))
        }
    }

    @Synchronized fun resumeAutoConnect() {
        releaseEnds?.cancel()
        endRelease()
    }

    private fun endRelease() {
        releasedUntil = null
        if (!_released.value) return
        refreshHandOver()
        if (screenHold && !_released.value) reconnect()
    }

    /** Whether the BedJet is released for another phone; a timed release that has run out ends here. */
    @Synchronized private fun isReleased(): Boolean {
        val until = releasedUntil ?: return handedOver()
        if (now() < until) return true
        endRelease()
        return handedOver()
    }

    private fun connectionAllowed(): Boolean = !demoTransition && !isReleased()

    private suspend fun hold(passive: Boolean = false): BedJetLink = lock.withLock {
        if (passive && (screenRequested || holders != 0 || !interactive())) throw SteppedAside()
        val current = currentLink()
        // Demo mode was switched; let go of the other link.
        if (held != null && held !== current) {
            trace?.event(RadioEvent.NEW_TARGET)
            held?.disconnect()
        }
        // A passive widget only needs the head. Never turn off enrichment for an overlapping command.
        current.setStatusDemand(!passive || fullStatusHolders > 0)
        if (release?.isActive == true) trace?.event(RadioEvent.GRACE_CANCELLED)
        release?.cancel()
        release = null
        held = current
        holders++
        trace?.event(RadioEvent.HOLDERS, currentCoroutineContext()[RadioTask], value = holders.toLong())
        if (!passive) fullStatusHolders++
        observePower.value = true
        _statusDemand.value = true
        current
    }

    /**
     * Connects [link] in a job of its own, which the last release can cancel without cancelling the caller.
     * If the connect finishes after everyone has let go, the connection is dropped at once.
     */
    private suspend fun connect(link: BedJetLink, passive: Boolean = false) = coroutineScope {
        val attempt = async(start = CoroutineStart.LAZY) {
            if (passive) link.connectForRead() else link.connect()
        }
        val wanted = lock.withLock { (holders > 0 && connectionAllowed()).also { if (it) connects += attempt } }
        if (!wanted) {
            attempt.cancel()
            throw BedJetError.NotConnected()
        }
        try {
            attempt.await()
        } catch (e: CancellationException) {
            ensureActive()
            // Called off by the last release or by releasing the BedJet, not by our caller.
            throw if (isReleased()) BedJetError.NotConnected(RELEASED) else BedJetError.NotConnected()
        } finally {
            withContext(NonCancellable) {
                lock.withLock {
                    connects -= attempt
                    if (holders == 0 || !connectionAllowed()) link.disconnect()
                }
            }
        }
    }

    private companion object {
        const val RELEASE_POLL_MS = 60_000L
        const val GRACE_MS = 30_000L
        const val RELEASED = "Released for another phone"
    }
}
