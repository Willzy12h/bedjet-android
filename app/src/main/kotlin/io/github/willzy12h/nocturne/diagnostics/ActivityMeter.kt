package io.github.willzy12h.nocturne.diagnostics

import android.content.Context
import android.os.SystemClock
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Only counters are stored. Stable single-letter keys keep the minute buckets small across upgrades. */
internal enum class ActivityField(val key: Char, val lifetime: String? = null) {
    PUSH('p', "pushes"), IDLE('i', "idle"), DARK('o', "idle_off"), HOST('h', "android"),
    SCHEDULED('s', "scheduled"), NEARBY('n', "nearby"), REPLY('r', "answered"),
    INITIAL('a'), TAP('t'), CLOCK('k'), PLAN('l'), STATUS('v'), READOUT('d'), LINK('w'), DESIGN('g'),
    FILTERED('f'), SPARED('u'), CONNECTED('c'), FAILED('x'), RETRY('y'), RECONNECTED('b'), MISSED_UPDATE('m')
}

/** 'All' also includes any old minute buckets which predate visibility tracking. Never guess their origin. */
internal enum class ActivityFilter(val prefix: String) { ALL(""), FOREGROUND("F"), BACKGROUND("B") }

internal class ActivityCounts {
    // Allocate only the groups that actually had activity in this minute.
    private val groups = java.util.EnumMap<ActivityFilter, LongArray>(ActivityFilter::class.java)

    operator fun get(field: ActivityField, filter: ActivityFilter = ActivityFilter.ALL): Long {
        if (filter != ActivityFilter.ALL) return groups[filter]?.get(field.ordinal) ?: 0L
        var total = 0L
        for (counts in groups.values) total += counts[field.ordinal].coerceAtMost(Long.MAX_VALUE - total)
        return total
    }
    fun hasUnclassified() = groups.containsKey(ActivityFilter.ALL)

    fun add(field: ActivityField, count: Long, filter: ActivityFilter = ActivityFilter.ALL) {
        if (count <= 0) return
        val values = groups.getOrPut(filter) { LongArray(ActivityField.entries.size) }
        val i = field.ordinal
        values[i] += count.coerceAtMost(Long.MAX_VALUE - values[i])
    }
    fun add(other: ActivityCounts) {
        other.forEachCount { scope, field, count -> add(field, count, scope) }
    }
    fun forEachCount(consume: (ActivityFilter, ActivityField, Long) -> Unit) {
        for ((scope, values) in groups) for (field in ActivityField.entries) {
            val count = values[field.ordinal]
            if (count > 0) consume(scope, field, count)
        }
    }
}

/** UTC minutes avoid DST and timezone changes. A wall-clock rollback starts a clean window. */
internal class ActivityWindow {
    private val rows = java.util.TreeMap<Long, ActivityCounts>()
    fun bucket(now: Long): ActivityCounts {
        trim(now)
        return rows.getOrPut(now) { ActivityCounts() }
    }
    fun trim(now: Long) {
        if (rows.isNotEmpty() && rows.lastKey() > now) rows.clear()
        while (rows.isNotEmpty() && rows.firstKey() <= now - MINUTES) rows.pollFirstEntry()
    }
    fun merge(other: ActivityWindow) {
        for ((minute, row) in other.rows) bucket(minute).add(row)
    }
    fun summary(now: Long): ActivityCounts {
        trim(now)
        return ActivityCounts().apply { rows.values.forEach { add(it) } }
    }
    fun encode() = buildString {
        for ((minute, row) in rows) {
            append(minute)
            row.forEachCount { scope, field, count ->
                append(',').append(scope.prefix).append(field.key).append(count)
            }
            append('\n')
        }
    }

    companion object {
        private const val MINUTES = 24 * 60L
        // Worst case per counter includes the optional scope, key, separator and a 19-digit count.
        private val MAX_LENGTH = MINUTES * (21 + 22 * ActivityField.entries.size * ActivityFilter.entries.size)
        private val fields = ActivityField.entries.associateBy { it.key }
        fun decode(text: String?, now: Long): ActivityWindow {
            val window = ActivityWindow()
            if (text.isNullOrEmpty() || text.length > MAX_LENGTH) return window
            for (line in text.lineSequence().take(MINUTES.toInt())) {
                val parts = line.split(',')
                val minute = parts.first().toLongOrNull() ?: continue
                if (minute > now) return ActivityWindow()
                if (minute <= now - MINUTES) continue
                val row = window.bucket(minute)
                for (pair in parts.drop(1)) {
                    val scope = when (pair.firstOrNull()) {
                        'F' -> ActivityFilter.FOREGROUND
                        'B' -> ActivityFilter.BACKGROUND
                        else -> ActivityFilter.ALL
                    }
                    val index = scope.prefix.length
                    val key = fields[pair.getOrNull(index)] ?: continue
                    val count = pair.substring(index + 1).toLongOrNull() ?: continue
                    row.add(key, count, scope)
                }
            }
            return window
        }
    }
}

/**
 * Counts existing events only. No ticker, status collector, new Bluetooth demand or scheduled work.
 * Recording does not wait for storage. Background writes piggyback on activity at most once per
 * five minutes, plus a dirty checkpoint when the visible app leaves. A process kill can lose a tail.
 */
internal class ActivityMeter(
    private val context: Context, private val scope: CoroutineScope,
    private val wall: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val isVisible: () -> Boolean = { false },
) {
    private val prefs by lazy { context.getSharedPreferences("widget_activity", Context.MODE_PRIVATE) }
    private val io = Any()
    private var pending = ActivityWindow()
    private var totals = ActivityCounts()
    private var first: Long? = null
    private var lastSave: Long? = null
    private var queued = false
    private var finishOnLeave = false
    private var savedWindow: ActivityWindow? = null

    // A foreground service, active night or lit phone does not mean a Nocturne screen is visible.
    fun visibility() = if (isVisible()) ActivityFilter.FOREGROUND else ActivityFilter.BACKGROUND

    fun record(field: ActivityField, count: Int = 1, vararg extra: ActivityField?, at: ActivityFilter = visibility()) {
        if (count <= 0) return
        synchronized(this) {
            val now = wall()
            if (first == null) first = now
            val minute = pending.bucket(now / MINUTE_MS)
            fun bump(event: ActivityField) {
                minute.add(event, count.toLong(), at)
                if (event.lifetime != null) totals.add(event, count.toLong())
            }
            bump(field)
            for (event in extra) if (event != null) bump(event)
        }
        // A rejected duplicate alone should never schedule a write.
        if (field != ActivityField.FILTERED && field != ActivityField.SPARED) checkpoint()
    }

    fun checkpoint(leaving: Boolean = false) {
        synchronized(this) {
            if (first == null) return
            if (queued) {
                if (leaving) finishOnLeave = true
                return
            }
            val at = elapsed()
            if (!leaving && lastSave?.let { at - it in 0 until FLUSH_INTERVAL } == true) return
            queued = true
            lastSave = at
        }
        scope.launch(dispatcher) {
            // A storage fault must not cancel app work or affect a command.
            runCatching { synchronized(io) { save() } }
            val finish = synchronized(this@ActivityMeter) {
                queued = false
                finishOnLeave.also { finishOnLeave = false }
            }
            if (finish) checkpoint(leaving = true)
        }
    }

    /** Only the IO worker (or an explicit reset) drains the short in-memory batch. */
    private fun save() {
        val since: Long
        val recent: ActivityWindow
        val lifetime: ActivityCounts
        synchronized(this) {
            since = first ?: return
            recent = pending
            lifetime = totals
            first = null
            pending = ActivityWindow()
            totals = ActivityCounts()
        }
        val now = wall() / MINUTE_MS
        val day = savedWindow ?: ActivityWindow.decode(prefs.getString(DAY, null), now).also { savedWindow = it }
        day.merge(recent)
        day.trim(now)
        prefs.edit {
            putString(DAY, day.encode())
            if (!prefs.contains(SINCE)) putLong(SINCE, since)
            for (field in ActivityField.entries) {
                val key = field.lifetime ?: continue
                if (lifetime[field] == 0L) continue
                val old = prefs.getLong(key, 0L).coerceAtLeast(0)
                putLong(key, old + lifetime[field].coerceAtMost(Long.MAX_VALUE - old))
            }
        }
    }

    /** Requested only when opening or refreshing the activity panel. Does not write or contact the device. */
    fun day(): ActivityCounts = synchronized(io) {
        // Snapshot the minute and pending batch together. A tick during a slow first read must not
        // make an arriving event look like a clock rollback and erase the pending batch.
        val (now, display) = synchronized(this) {
            val minute = wall() / MINUTE_MS
            minute to pending.summary(minute)
        }
        val history = savedWindow ?: ActivityWindow.decode(prefs.getString(DAY, null), now).also { savedWindow = it }
        display.add(history.summary(now))
        display
    }

    /** Maintain the previous 'since reset' widget counters independently of the rolling summary. */
    fun widgetTotals(): Pair<Long, ActivityCounts> = synchronized(io) {
        val saved = ActivityCounts()
        for (field in ActivityField.entries) field.lifetime?.let { saved.add(field, prefs.getLong(it, 0L)) }
        val since = prefs.getLong(SINCE, 0L)
        synchronized(this) {
            saved.add(totals)
            (since.takeIf { it > 0 } ?: first ?: wall()) to saved
        }
    }

    fun reset(dayOnly: Boolean) = synchronized(io) {
        save()
        prefs.edit {
            if (dayOnly) {
                savedWindow = null
                remove(DAY)
            } else {
                putLong(SINCE, wall())
                for (field in ActivityField.entries) field.lifetime?.let { remove(it) }
            }
        }
    }

    private companion object {
        const val MINUTE_MS = 60_000L
        const val FLUSH_INTERVAL = 5 * MINUTE_MS
        const val DAY = "daily_v1"
        const val SINCE = "since"
    }
}
