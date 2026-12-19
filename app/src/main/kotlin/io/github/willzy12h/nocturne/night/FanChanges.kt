package io.github.willzy12h.nocturne.night

import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.core.link.*
import io.github.willzy12h.nocturne.core.protocol.*
import io.github.willzy12h.nocturne.core.store.deviceId
import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Lives inside the existing command owner. Never schedules a follow-up job or reconnects to
 * finish a curve. A tap on Off can interrupt a delay or confirmation before acquiring that owner. */
internal class FanChanges(private val graph: Graph) {
    internal class Stopped : Exception()
    internal class Permit(val stop: Deferred<Unit>) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Permit>
        fun check() { if (stop.isCompleted) throw Stopped() }
    }

    internal class Target(val device: String, val mode: Mode, val fanStep: Int, val permit: Permit)
    private val active = kotlinx.coroutines.flow.MutableStateFlow<Target?>(null)
    val target: kotlinx.coroutines.flow.StateFlow<Target?> get() = active
    fun keep(progress: Target) {
        val signal = stop.get()
        if (active.value === progress && progress.permit.stop === signal &&
            stop.compareAndSet(signal, CompletableDeferred())) signal.complete(Unit)
    }

    private val stop = AtomicReference(CompletableDeferred<Unit>())
    fun interrupt() { stop.getAndSet(CompletableDeferred()).complete(Unit) }
    fun capture() = Permit(stop.get())
    private val settings get() = graph.repository.settings.value
    fun enabled(mode: Mode) = settings.gradualFan && mode.usesFan && mode != Mode.TURBO

    /** Never start or extend a run to create a curve. A quick manual preset sends its specific
     * timer and temperature in the first batch. Seed only from this unit or a gentle standby start. */
    fun seed(mode: Mode, temperature: Int, target: Int, minutes: Int, minimum: Int, maximum: Int): Int {
        if (!enabled(mode)) return target
        val report = graph.link.latestSourcedStatus()?.takeIf { it.isFrom(settings.deviceId()) }
            ?: throw BedJetError.NotConnected()
        val status = report.status
        val measured = report.measuredAtElapsedMs
        if (measured != null && android.os.SystemClock.elapsedRealtime() - measured !in 0 until 10_000L)
            throw BedJetError.Timeout()
        val preferred = when {
            status.mode == Mode.STANDBY || status.mode == Mode.WAIT -> minOf(7, target)
            status.fanStep in 0..19 -> status.fanStep
            else -> throw BedJetError.NotConnected()
        }.coerceIn(minimum, maximum)
        // On reductions, never start at a speed which would exceed the requested Heat runtime.
        var step = preferred
        while (step != target && CommandSafety.manual(mode, temperature, step, minutes) != null)
            step += if (step < target) 1 else -1
        return if (kotlin.math.abs(step - target) > 1) step else target
    }

    suspend fun <T : Any> withinTurn(work: suspend (Permit) -> T): T = coroutineScope {
        val permit = checkNotNull(currentCoroutineContext()[Permit])
        permit.check()
        val action = async { withTimeoutOrNull(14_000L) { work(permit) } ?: throw BedJetError.Timeout() }
        try {
            select {
                permit.stop.onAwait { throw Stopped() }
                action.onAwait { it }
            }
        } finally {
            action.cancel()
        }
    }

    suspend fun adjust(controller: BedJetController, mode: Mode, target: Int, elapsed: () -> Long, seedSession: Any?,
        timerProof: ((DeviceStatus) -> Boolean)?,
        confirm: suspend ((DeviceStatus) -> Boolean, suspend () -> Unit) -> Boolean) {
        if (seedSession == null && !enabled(mode)) {
            if (timerProof == null) return controller.setFan(target)
            return controller.setFanGuarded(target) {
                val sample = graph.link.latestSourcedStatus()?.status ?: throw BedJetError.NotConnected()
                if (sample.mode != mode || !timerProof(sample)) throw Stopped()
            }
        }
        withinTurn { permit ->
            val link = graph.link
            val session = seedSession ?: link.readySession ?: throw BedJetError.NotConnected()
            val device = settings.deviceId() ?: throw BedJetError.NotConnected()
            fun manual(): DeviceStatus {
                permit.check()
                if (graph.link !== link || link.readySession !== session || graph.sessions.released.value ||
                    device != settings.deviceId() || !enabled(mode)) throw BedJetError.NotConnected()
                val report = link.latestSourcedStatus()?.takeIf { it.isFrom(device) } ?: throw BedJetError.NotConnected()
                val measured = report.measuredAtElapsedMs
                if (measured != null && android.os.SystemClock.elapsedRealtime() - measured !in 0 until 10_000L)
                    throw BedJetError.Timeout()
                return report.status.takeIf { it.mode == mode && it.extra?.programStep == 0 &&
                    it.fanStep in 0..19 && it.remainingSeconds > 0 && timerProof?.invoke(it) != false }
                    ?: throw BedJetError.NotConnected()
            }
            val initial = manual()
            // Validate the destination before applying even the first intermediate level.
            controller.validateFan(target)
            var previous = initial.fanStep
            val started = elapsed()
            fun sameTimer(status: DeviceStatus): Boolean {
                val passed = elapsed() - started
                val expected = initial.remainingSeconds - passed / 1_000L
                return passed >= 0 && expected > 0 &&
                    status.remainingSeconds.toLong() in maxOf(1L, expected - 5)..minOf(initial.remainingSeconds.toLong(), expected + 5)
            }
            var lastSend: Long? = null
            val progress = Target(device, mode, target, permit)
            active.value = progress
            try {
                for (point in FanRamp.between(previous, target)) {
                    val now = elapsed()
                    val wait = maxOf(point.atMillis - (now - started), lastSend?.let { it + 180 - now } ?: 0L)
                    if (wait > 0) delay(wait)
                    fun unchanged() {
                        val current = manual()
                        if (current.fanStep != previous || current.targetTemperature != initial.targetTemperature || !sameTimer(current))
                            throw BedJetError.NotConnected()
                    }
                    unchanged()
                    val expected = point.fanStep
                    val accepted = confirm({ report ->
                        report.mode == mode && report.extra?.programStep == 0 && report.fanStep == expected &&
                            report.targetTemperature == initial.targetTemperature && sameTimer(report) && timerProof?.invoke(report) != false
                    }) {
                        controller.setFanGuarded(expected) {
                            unchanged()
                            lastSend = elapsed()
                        }
                    }
                    if (!accepted) throw BedJetError.Timeout()
                    previous = expected
                    unchanged()
                }
            } finally {
                active.compareAndSet(progress, null)
            }
        }
    }
}
