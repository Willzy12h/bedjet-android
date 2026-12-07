package io.github.willzy12h.nocturne.core.store

/** Local, bounded trace. Only typed facts and a rounded lead time enter the buffer. */
class BugTrace(private val clock: () -> Long) {
    enum class Source { SAMSUNG_CLOCK, GOOGLE_CLOCK, OTHER, UNKNOWN }
    enum class Event {
        CANDIDATE, NO_CANDIDATE, SOURCE_REJECTED, OUTSIDE_WAKE_WINDOW, CONFIRMATION_REQUIRED,
        MANUAL_WAKE, PHONE_WAKE, SCHEDULED_WAKE, START_PENDING, RETIME_PENDING, START_CONFIRMED,
        RETIME_CONFIRMED, START_UNCONFIRMED, RETIME_UNCONFIRMED, LINK_READY, LINK_UNAVAILABLE,
        READING_FRESH, READING_STALE
    }
    enum class State { OFF, RECORDING, STOPPED }
    class Review internal constructor(val text: String, val token: String = java.util.UUID.randomUUID().toString())

    private var start: Long? = null
    private var stop: Long? = null
    private var review: Review? = null
    private var bytes = 0
    private var dropped = 0L
    private val rows = ArrayDeque<String>()

    @Synchronized fun state(): State {
        expire()
        return when {
            stop != null -> State.STOPPED
            start != null -> State.RECORDING
            else -> State.OFF
        }
    }

    @Synchronized fun remainingMillis(): Long? {
        expire()
        val deadline = stop?.plus(RETAIN) ?: start?.plus(DURATION) ?: return null
        return (deadline - clock()).coerceAtLeast(0)
    }

    @Synchronized fun start() {
        if (state() == State.OFF) start = clock()
    }

    @Synchronized fun stop() {
        if (state() == State.RECORDING) stop = clock()
    }

    @Synchronized fun delete() {
        start = null
        stop = null
        review = null
        rows.clear()
        bytes = 0
        dropped = 0
    }

    @Synchronized fun record(event: Event, source: Source? = null, leadMinutes: Long? = null) {
        if (state() != State.RECORDING) return
        val elapsed = (clock() - requireNotNull(start)).coerceAtLeast(0) / 1000
        val lead = leadMinutes?.coerceIn(-30, 1440)?.let { Math.floorDiv(it, 30L) * 30L }
        val row = "+${elapsed}s $event" + (source?.let { " $it" } ?: "") +
            (lead?.let { " lead_bucket=${it}m" } ?: "") + "\n"
        while (rows.size >= 128 || bytes + row.length > 16 * 1024 - 128) {
            bytes -= rows.removeFirst().length
            dropped++
        }
        rows.addLast(row)
        bytes += row.length
    }

    @Synchronized fun review(): Review? {
        if (state() != State.STOPPED) return null
        return Review("Nocturne bug trace v1\ndropped=$dropped\n" + rows.joinToString("")).also { review = it }
    }

    @Synchronized fun reviewed(token: String?): Review? {
        expire()
        return review?.takeIf { it.token == token }
    }

    @Synchronized fun cancel(token: String?) {
        if (review?.token == token) review = null
    }

    @Synchronized fun takeReviewed(token: String?): String? {
        val current = reviewed(token) ?: return null
        review = null
        return current.text
    }

    private fun expire() {
        val begin = start ?: return
        val now = clock()
        if (now < begin) {
            delete()
            return
        }
        if (stop == null && now - begin >= DURATION) stop = begin + DURATION
        if (stop?.let { now - it >= RETAIN } == true) delete()
    }

    private companion object {
        const val DURATION = 25 * 60_000L
        const val RETAIN = 15 * 60_000L
    }
}
