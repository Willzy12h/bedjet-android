package io.github.willzy12h.nocturne.core.link

import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicLong

enum class LinkState { BLUETOOTH_OFF, UNAUTHORIZED, SEARCHING, CONNECTING, READY }

/**
 * A status and the [DeviceId] of the unit that reported it. A null [source] comes from a link that only ever talks
 * to one unit, such as [DemoBedJet].
 */
data class SourcedStatus(val source: String?, val status: DeviceStatus,
    /** Stamped before a report can be buffered; copies retain the original receipt. */
    val receiptOrder: Long = StatusReceiptOrder.next(),
    /** Monotonic time of the sensor packet, when supplied by a physical transport. */
    val measuredAtElapsedMs: Long? = null,
    /** Receipt of the head whose progress was actually read; a later head may still carry that cached progress. */
    val progressReceiptOrder: Long? = if (status.extra != null) receiptOrder else null) {
    /** Whether this report may stand for [target]'s state: a report from another BedJet never does. */
    fun isFrom(target: String?): Boolean = source == null || DeviceId.same(source, target)
}

/** How much progress evidence a fresh read must carry. A fresh head can contain a cached progress tail. */
enum class ReportProgress {
    HEAD, WITH_PROGRESS, FRESH_PROGRESS;

    fun accepts(report: SourcedStatus, target: String?, after: Long): Boolean =
        report.receiptOrder > after && report.isFrom(target) && when (this) {
            HEAD -> true
            WITH_PROGRESS -> report.status.extra != null
            FRESH_PROGRESS -> report.status.extra != null && report.progressReceiptOrder == report.receiptOrder
        }
}

/** One process-scoped order for report receipts and the requests they may confirm. */
object StatusReceiptOrder {
    val processId: String = UUID.randomUUID().toString()
    private val order = AtomicLong()
    fun next(): Long = order.incrementAndGet()
}

/** One current snapshot per live default link; reading or recollecting cached state cannot renew its receipt. */
private object DefaultStatusReports {
    private val reports = WeakHashMap<BedJetLink, SourcedStatus>()

    @Synchronized fun report(link: BedJetLink, status: DeviceStatus?): SourcedStatus? {
        // An older collector must not replace the current cached receipt after another collector advanced it.
        if (status == null || link.status.value !== status) return null
        return reports[link]?.takeIf { it.status === status }
            ?: SourcedStatus(null, status).also { reports[link] = it }
    }
}

/** A connection to one BedJet 3. The Android transport talks to hardware; [DemoBedJet] simulates a unit. */
interface BedJetLink {
    val state: StateFlow<LinkState>
    /** Opaque lifetime for a manual adjustment. A physical reconnect must get a new token. */
    val readySession: Any? get() = this.takeIf { state.value == LinkState.READY }
    /** The most recent status the unit reported. */
    val status: StateFlow<DeviceStatus?>
    /** [status] with the unit that reported it. A link that can reach more than one BedJet must override this. */
    val sourcedStatus: Flow<SourcedStatus?> get() = status.map { DefaultStatusReports.report(this, it) }
    /** The latest [sourcedStatus], with its original receipt. Overridden together with [sourcedStatus]. */
    fun latestSourcedStatus(): SourcedStatus? = DefaultStatusReports.report(this, status.value)

    /** Whether a visible screen or an active command needs full status enrichment; raw receipts are never throttled. */
    fun setStatusDemand(enabled: Boolean) {}

    /** Suspends until the unit is ready for commands, or throws [BedJetError.NotConnected]. */
    suspend fun connect()

    /** Opportunistic status only. A real radio gets one try and never sends a device-name command. */
    suspend fun connectForRead() = connect()
    suspend fun disconnect()
    /** Writes a command and waits for the unit to acknowledge it. */
    suspend fun send(command: ByteArray)
    /** Checks a start's deadline at the transport write boundary, after reconnect and queue wait. */
    suspend fun sendGuarded(command: ByteArray, beforeWrite: () -> Unit) {
        beforeWrite()
        send(command)
    }
    /** Asks the unit for stored data and returns the reply payload, without the echoed request and tag. */
    suspend fun query(request: Int): ByteArray
    /**
     * Called before a program start is sent: forget the program progress last reported, so only a report that
     * arrives afterwards can confirm the start. Links without split status reports need do nothing.
     */
    suspend fun prepareForStart() {}
    /** Releases preparation if the start is withheld or interrupted before the link completes its write. */
    fun cancelPreparedStart() {}
}

/**
 * The latest status that [target] itself reported, or null when there is none or the last report came from another
 * BedJet (a session still on the previous target).
 */
fun BedJetLink.latestStatusFrom(target: String?): DeviceStatus? = latestSourcedStatus()?.takeIf { it.isFrom(target) }?.status

sealed class BedJetError(message: String) : Exception(message) {
    class NotConnected(
        message: String = "Couldn't reach your BedJet. Check that it's plugged in and nearby.",
    ) : BedJetError(message)
    class Timeout : BedJetError("Your BedJet didn't respond. Move closer and try again.")
    class BadResponse : BedJetError("Your BedJet sent something unexpected. Try again.")
    class VerifyFailed : BedJetError("The night didn't save to your BedJet correctly. Try again.")
    class ClockNotSet : BedJetError("Your BedJet's clock wasn't set, so it didn't start the night. Try again.")
    class ProgramTooLong : BedJetError("Your BedJet won't run a step this long. Shorten the Heat steps or use Long heat.")
    class InvalidProgram(message: String) : BedJetError(message)
}
