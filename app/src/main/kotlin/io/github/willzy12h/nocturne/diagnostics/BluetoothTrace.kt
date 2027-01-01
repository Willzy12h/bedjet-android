package io.github.willzy12h.nocturne.diagnostics

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.AtomicFile
import io.github.willzy12h.nocturne.night.CommandOrigin
import io.github.willzy12h.nocturne.night.NightActions
import io.github.willzy12h.nocturne.night.OutcomeKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.time.Instant
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Closed vocabularies only. No device address, exception, label, payload, profile or alarm time. */
internal enum class RadioEvent {
    START, STOP, PROCESS_RESTART, VISIBLE, HIDDEN, DISPLAY_ON, DISPLAY_OFF,
    HOLDERS, GRACE_MS, GRACE_CANCELLED, RELEASE, RELEASE_FOR_PHONE, NEW_TARGET,
    COMMAND, RESULT, CANCELLED, TIMEOUT, FAILURE, JOB_START, JOB_SKIP, JOB_END, SERVICE_START, SERVICE_END,
    JOIN, REUSE, RETRY_MS, ATTEMPT, CLIENT_OPEN, ALREADY_OPEN, CONNECTED, LINK_DOWN_CALLBACK,
    MTU_REQUEST, MTU_REPLY, DISCOVER, DISCOVERED, SUBSCRIBE, READY, ATTACH_FAILED,
    QUERY, WRITE, NAME_READ, REPLY, FRESH_REPORT_REQUEST, OP_FAILED, OP_CANCELLED, OP_TIMEOUT, UNEXPECTED_REPLY,
    READ_START, STATUS_COUNT, TAIL_READ_COUNT, RETIRED, DISCONNECT, DISCONNECT_FAILED, CLOSE, CLOSE_FAILED,
    PERMISSION, PLATFORM_FAILURE, SCAN_START, SCAN_END, READ_OK, MISSED, STEPPED_ASIDE
}
internal enum class RadioSource { SCREEN, COMMAND, SCHEDULED, NEARBY, WIDGET_TAP, NAP, CHARGER, SERVICE, SETUP, OTHER }

/** Propagates through child coroutines. Never forms part of a command, a target or its confirmation. */
internal class RadioTask(
    val id: Long, val source: RadioSource, val origin: CommandOrigin? = null,
    val command: NightActions.Command? = null, val began: Long = 0,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RadioTask>
}

/**
 * A local, opt-in log. The only clocks used are sampled on events. A screen lock, job or client
 * boundary checkpoints a batch, never a packet timer. Disk work cannot hold the callback lock.
 * Process loss can drop the last batch. A restart starts a new client count, never a pretend close.
 */
internal class BluetoothTrace(
    file: File, private val scope: CoroutineScope, private val foreground: () -> Boolean,
    private val screen: () -> Boolean, private val boot: () -> Int,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val uptime: () -> Long = SystemClock::uptimeMillis,
    private val wall: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(context: Context, scope: CoroutineScope, visible: () -> Boolean) : this(
        File(context.noBackupFilesDir, "bluetooth-activity.bin"), scope, visible,
        { context.getSystemService(PowerManager::class.java)?.isInteractive != false },
        { Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1) }
    )

    enum class State { OFF, RECORDING, STOPPED }
    data class Review(val token: String, val text: String)
    private data class Row(
        val since: Long, val awake: Long, val utc: Long?, val event: RadioEvent, val task: RadioTask?,
        val client: Long, val active: Int, val foreground: Boolean, val lit: Boolean,
        val value: Long?, val duration: Long?, val outcome: OutcomeKind?,
    )
    private data class Snapshot(
        val start: Long, val up: Long, val boot: Int, val timed: Boolean, val active: Boolean,
        val sequence: Long, val lost: Long, val rows: List<Row>,
    )
    private val disk = AtomicFile(file)
    private val rows = ArrayDeque<Row>()
    private class Handle(val task: RadioTask?, var heads: Long = 0, var tails: Long = 0)
    private val clients = mutableMapOf<Long, Handle>()
    private var sequence = 0L
    private var start = 0L
    private var up = 0L
    private var bootAtStart = -1
    private var lit = true
    private var timed = false
    private var dropped = 0L
    private var savedReview: Review? = null
    @Volatile private var state = State.OFF
    private var dirty = false
    private var saving = false
    private var unsaved = 0
    private val problem = MutableStateFlow(false)
    val storageProblem = problem.asStateFlow()

    @Synchronized fun state(): State { expire(); return state }
    @Synchronized fun remaining(): Long? = when (state()) {
        State.OFF -> null
        State.RECORDING -> start + RECORD_MS - elapsed()
        State.STOPPED -> start + KEEP_MS - elapsed()
    }
    @Synchronized fun start(includeClock: Boolean = false) {
        if (state() != State.OFF) return
        start = elapsed()
        up = uptime()
        bootAtStart = runCatching { boot() }.getOrDefault(-1)
        timed = includeClock
        lit = runCatching { screen() }.getOrDefault(true)
        dropped = 0
        state = State.RECORDING
        append(RadioEvent.START)
        clients.forEach { (id, handle) ->
            // A recording started halfway through a connection must never inherit the previous counts.
            handle.heads = 0
            handle.tails = 0
            append(RadioEvent.ALREADY_OPEN, handle.task, id)
        }
        checkpoint()
    }
    @Synchronized fun stop() {
        if (state() != State.RECORDING) return
        append(RadioEvent.STOP)
        state = State.STOPPED
        checkpoint()
    }
    @Synchronized fun delete() {
        state = State.OFF
        savedReview = null
        rows.clear()
        timed = false
        dropped = 0
        checkpoint()
    }
    private fun expire() {
        if (state == State.OFF) return
        val age = elapsed() - start
        if (age !in 0 until KEEP_MS) delete()
        else if (age >= RECORD_MS && state == State.RECORDING) {
            state = State.STOPPED
            checkpoint()
        }
    }

    // Track the number of local handles even when a trace starts mid-session. No packet logging while off.
    @Synchronized fun id(): Long = ++sequence
    val recording: Boolean get() = state == State.RECORDING
    fun task(source: RadioSource, origin: CommandOrigin? = null, command: NightActions.Command? = null) =
        RadioTask(id(), source, origin, command, elapsed())
    @Synchronized fun opened(client: Long, task: RadioTask?) {
        clients[client] = Handle(task)
        event(RadioEvent.CLIENT_OPEN, task, client, checkpoint = true)
    }
    /** Count packets in memory, never append a log row or schedule IO per sensor reading. */
    fun packet(client: Long, tail: Boolean = false) {
        if (!recording) return
        synchronized(this) {
            expire()
            if (!recording) return
            val handle = clients[client] ?: return
            if (tail) handle.tails++ else handle.heads++
        }
    }
    @Synchronized fun closed(client: Long, task: RadioTask?, returned: Boolean, durationMs: Long) {
        clients.remove(client)?.let { handle ->
            event(RadioEvent.STATUS_COUNT, task, client, value = handle.heads)
            event(RadioEvent.TAIL_READ_COUNT, task, client, value = handle.tails)
        }
        // A client observed halfway through its life only counts from the start of this recording.
        if (recording) event(if (returned) RadioEvent.CLOSE else RadioEvent.CLOSE_FAILED, task, client,
            duration = minOf(durationMs, elapsed() - start).coerceAtLeast(0), checkpoint = true)
    }
    @Synchronized fun display(on: Boolean) {
        if (on == lit) return
        lit = on
        event(if (on) RadioEvent.DISPLAY_ON else RadioEvent.DISPLAY_OFF, checkpoint = true)
    }
    suspend fun <T> measure(
        task: RadioTask, start: RadioEvent, result: (T) -> RadioEvent, work: suspend () -> T,
    ): T {
        event(start, task)
        return try {
            withContext(task) { work() }.also { value ->
                completed(result(value), task, (value as? io.github.willzy12h.nocturne.night.CommandOutcome)?.kind)
            }
        } catch (e: CancellationException) {
            completed(if (e is TimeoutCancellationException) RadioEvent.TIMEOUT else RadioEvent.CANCELLED, task)
            throw e
        } catch (e: Exception) {
            completed(RadioEvent.FAILURE, task)
            throw e
        }
    }

    fun completed(event: RadioEvent, task: RadioTask, outcome: OutcomeKind? = null) {
        if (state == State.RECORDING)
            event(event, task, duration = elapsed() - task.began, outcome = outcome, checkpoint = true)
    }
    fun event(
        event: RadioEvent, task: RadioTask? = null, client: Long = 0, value: Long? = null,
        duration: Long? = null, outcome: OutcomeKind? = null, checkpoint: Boolean = false,
    ) {
        if (state != State.RECORDING) return
        synchronized(this) {
            expire()
            if (state != State.RECORDING) return
            append(event, task, client, value, duration, outcome)
            if (checkpoint || unsaved >= BATCH) this@BluetoothTrace.checkpoint()
        }
    }
    private fun append(
        event: RadioEvent, task: RadioTask? = null, client: Long = 0, value: Long? = null,
        duration: Long? = null, outcome: OutcomeKind? = null,
    ) {
        when (event) {
            RadioEvent.JOB_START, RadioEvent.JOB_SKIP, RadioEvent.SERVICE_START, RadioEvent.READ_START,
            RadioEvent.VISIBLE, RadioEvent.HIDDEN, RadioEvent.COMMAND ->
                lit = runCatching { screen() }.getOrDefault(lit)
            else -> Unit
        }
        if (rows.size == CAP) { rows.removeFirst(); dropped++ }
        rows.addLast(Row((elapsed() - start).coerceIn(0, RECORD_MS), (uptime() - up).coerceIn(0, RECORD_MS), if (timed) wall() else null, event, task,
            client, clients.size, runCatching { foreground() }.getOrDefault(false), lit, value, duration, outcome))
        unsaved++
    }

    /** Call once on the existing IO startup boundary, before admitting any work. Never carry a trace over a reboot. */
    fun restore() {
        if (!disk.baseFile.exists() && !File(disk.baseFile.path + ".bak").exists()) return
        val found = runCatching {
            check(disk.baseFile.length() <= MAX_BYTES)
            DataInputStream(disk.openRead().buffered()).use { it.readSnapshot() }
        }.getOrNull()
        synchronized(this) {
            if (found == null || found.boot < 0 || runCatching { boot() }.getOrNull() != found.boot ||
                elapsed() - found.start !in 0 until KEEP_MS) {
                delete()
                return
            }
            start = found.start
            up = found.up
            bootAtStart = found.boot
            timed = found.timed
            sequence = maxOf(sequence, found.sequence)
            dropped = found.lost
            rows.clear()
            rows.addAll(found.rows)
            lit = runCatching { screen() }.getOrDefault(true)
            state = if (found.active) State.RECORDING else State.STOPPED
            expire()
            if (state == State.RECORDING) event(RadioEvent.PROCESS_RESTART, checkpoint = true)
        }
    }

    // Exactly one writer drains the most recent snapshot. An intermediate write cannot resurrect a deletion.
    private fun checkpoint() {
        unsaved = 0
        dirty = true
        if (saving) return
        saving = true
        scope.launch(dispatcher) {
            while (true) {
                val snapshot = synchronized(this@BluetoothTrace) {
                    if (!dirty) { saving = false; return@launch }
                    dirty = false
                    if (state == State.OFF) null
                    else Snapshot(start, up, bootAtStart, timed, state == State.RECORDING, sequence, dropped, rows.toList())
                }
                problem.value = runCatching {
                    if (snapshot == null) {
                        disk.delete()
                        check(!disk.baseFile.exists())
                    } else {
                        val out = disk.startWrite()
                        try {
                            DataOutputStream(out.buffered()).apply { writeSnapshot(snapshot); flush() }
                            disk.finishWrite(out)
                        } catch (e: Exception) {
                            disk.failWrite(out)
                            throw e
                        }
                    }
                }.isFailure
            }
        }
    }

    // Fixed-width records with a versioned vocabulary. Malformed or unknown values invalidate the file.
    private fun DataOutputStream.writeSnapshot(s: Snapshot) {
        writeInt(VERSION)
        writeLong(s.start); writeLong(s.up); writeInt(s.boot); writeBoolean(s.timed); writeBoolean(s.active)
        writeLong(s.sequence); writeLong(s.lost); writeInt(s.rows.size)
        s.rows.forEach { row ->
            writeLong(row.since); writeLong(row.awake); writeLong(row.utc ?: NONE)
            writeByte(row.event.ordinal); writeLong(row.task?.id ?: 0)
            writeByte(row.task?.source?.ordinal ?: -1); writeByte(row.task?.origin?.ordinal ?: -1)
            writeByte(row.task?.command?.ordinal ?: -1)
            writeLong(row.client); writeInt(row.active); writeBoolean(row.foreground); writeBoolean(row.lit)
            writeLong(row.value ?: NONE); writeLong(row.duration ?: NONE); writeByte(row.outcome?.ordinal ?: -1)
        }
    }
    private fun DataInputStream.readSnapshot(): Snapshot {
        require(readInt() == VERSION)
        val start = readLong()
        val up = readLong()
        val boot = readInt()
        val clock = readBoolean()
        val running = readBoolean()
        val seq = readLong()
        val lost = readLong()
        val count = readInt()
        require(count in 0..CAP && seq in 0 until Long.MAX_VALUE && lost >= 0)
        val list = List(count) {
            val since = readLong()
            val awake = readLong()
            val utc = readLong().takeUnless { it == NONE }
            require((utc != null) == clock && since in 0..RECORD_MS && awake in 0..RECORD_MS)
            val event = RadioEvent.entries[readUnsignedByte()]
            val id = readLong()
            val source = readCode(RadioSource.entries)
            val origin = readCode(CommandOrigin.entries)
            val command = readCode(NightActions.Command.entries)
            Row(since, awake, utc, event, source?.let { RadioTask(id, it, origin, command) },
                readLong(), readInt(), readBoolean(), readBoolean(),
                readLong().takeUnless { it == NONE }, readLong().takeUnless { it == NONE }, readCode(OutcomeKind.entries))
        }
        require(read() == -1)
        return Snapshot(start, up, boot, clock, running, seq, lost, list)
    }
    private fun <T> DataInputStream.readCode(codes: List<T>): T? =
        readByte().toInt().let { if (it == -1) null else codes[it] }

    @Synchronized fun review(): Review? {
        if (state() != State.STOPPED) return null
        val text = buildString {
            appendLine("Nocturne Bluetooth activity | " + if (timed) "UTC included" else "relative times")
            fun count(event: RadioEvent) = rows.count { it.event == event }
            val longest = rows.asSequence().filter { it.event == RadioEvent.CLOSE }.mapNotNull { it.duration }.maxOrNull()
            appendLine("Retained events only. Opened here ${count(RadioEvent.CLIENT_OPEN)}, already open ${count(RadioEvent.ALREADY_OPEN)}.")
            appendLine("Close returned ${count(RadioEvent.CLOSE)}, close failed ${count(RadioEvent.CLOSE_FAILED)}. " +
                "Still tracked at last event ${rows.lastOrNull()?.active ?: 0}.")
            if (longest != null) appendLine("Longest observed handle with a returned close " + longest + " ms.")
            appendLine("Retry delays ${count(RadioEvent.RETRY_MS)}. Widget reads completed ${count(RadioEvent.READ_OK)}, " +
                "missed ${count(RadioEvent.MISSED)}, yielded ${count(RadioEvent.STEPPED_ASIDE)}.")
            appendLine("Elapsed includes sleep. Uptime excludes deep sleep. Both are milliseconds since recording began.")
            appendLine("Screen state uses Android interactivity. A link-down callback does not identify who ended the connection.")
            appendLine("GATT IDs and counts are local handles only. CLOSE means the call returned. CLOSE_FAILED leaves release unverified.")
            appendLine("Other clients, physical link state, kernel suspension causes and Android job wake locks are unavailable.")
            appendLine("No explicit connection priority or app wake locks requested. No command payloads or device identifiers.")
            appendLine("Older events removed: " + dropped + ". A process restart can lose the latest batch.")
            appendLine("End: " + if (rows.lastOrNull()?.event == RadioEvent.STOP) "stopped manually" else "12 hour limit")
            for (r in rows) {
                r.utc?.let { append(Instant.ofEpochMilli(it)).append(' ') }
                append('+').append(r.since).append(" up=").append(r.awake)
                append(if (r.foreground) " foreground" else " background")
                append(if (r.lit) " screen-on " else " screen-off ")
                r.task?.let { t ->
                    append("op=").append(t.id).append(' ').append(t.source).append(' ')
                    t.origin?.let { append(it).append(' ') }
                    t.command?.let { append(it).append(' ') }
                }
                if (r.client != 0L) append("gatt=").append(r.client).append(' ')
                append("owned=").append(r.active).append(' ').append(r.event)
                r.value?.let { append(" value=").append(it) }
                r.duration?.let { append(" ms=").append(it) }
                r.outcome?.let { append(' ').append(it) }
                appendLine()
            }
        }
        return Review(UUID.randomUUID().toString(), text).also { savedReview = it }
    }
    @Synchronized fun reviewed(token: String?): Review? {
        if (state() != State.STOPPED) return null
        return savedReview?.takeIf { it.token == token }
    }
    @Synchronized fun takeReviewed(token: String?): String? =
        reviewed(token)?.text?.also { savedReview = null }
    @Synchronized fun cancel(token: String?) { if (savedReview?.token == token) savedReview = null }

    companion object {
        const val RECORD_MS = 12 * 60 * 60_000L
        const val KEEP_MS = 24 * 60 * 60_000L
        const val CAP = 1_200
        const val MAX_BYTES = 256 * 1024
        private const val BATCH = 32
        private const val VERSION = 1
        private const val NONE = Long.MIN_VALUE
    }
}
