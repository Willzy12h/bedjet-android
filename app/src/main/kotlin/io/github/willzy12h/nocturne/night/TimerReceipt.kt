package io.github.willzy12h.nocturne.night

import io.github.willzy12h.nocturne.core.link.BedJetLink
import io.github.willzy12h.nocturne.core.link.ReportProgress
import io.github.willzy12h.nocturne.core.link.StatusReceiptOrder
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus

/** Evidence for one timer only. The write may wait behind radio traffic after the UI has submitted it. */
internal class TimerReceipt(private val link: BedJetLink, private val target: String?, private val elapsedMs: () -> Long) {
    private var session: Any? = null
    private var boundary = Long.MAX_VALUE
    private var writtenAt = 0L
    private var confirmedSeed: Int? = null
    fun mark() {
        link.latestSourcedStatus()
        session = link.readySession
        confirmedSeed = null
        writtenAt = elapsedMs()
        boundary = StatusReceiptOrder.next()
    }
    fun confirmBeforeRamp(status: DeviceStatus, minutes: Int): Boolean {
        if (!matches(status, minutes)) return false
        confirmedSeed = status.remainingSeconds
        return true
    }
    fun matches(status: DeviceStatus, minutes: Int): Boolean {
        val latest = link.latestSourcedStatus() ?: return false
        if (session == null || session !== link.readySession || latest.status != status ||
            !ReportProgress.FRESH_PROGRESS.accepts(latest, target, boundary) || status.extra?.programStep != 0) return false
        val elapsed = elapsedMs() - writtenAt
        if (elapsed < 0) return false
        val expected = minutes * 60L - elapsed / 1_000L
        // A gradual ramp can finish against the last full timer reading. An initial confirmation
        // must be exact or up to five seconds short. Fan packets must never extend a proven timer.
        val upper = confirmedSeed?.let { minOf(it.toLong(), expected + 5) } ?: expected
        return expected > 0 && status.remainingSeconds.toLong() in maxOf(1L, expected - 5)..upper
    }
}
