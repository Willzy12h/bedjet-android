package io.github.willzy12h.nocturne.diagnostics

import android.content.Context
import io.github.willzy12h.nocturne.diagnostics.ActivityField.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.coroutines.CoroutineContext

/** A manual clock and a counted IO queue. Advancing time alone cannot start work. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActivityMeterTest {
    private val app: Context = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("widget_activity", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob())
    private var now = 30_000_000L * 60_000L
    private var elapsed = 20_000L
    private val jobs = ArrayDeque<Runnable>()
    private var dispatched = 0
    private val dispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) { dispatched++; jobs.addLast(block) }
    }
    private fun flush() { while (jobs.isNotEmpty()) jobs.removeFirst().run() }
    private fun advance(ms: Long) { now += ms; elapsed += ms }
    private fun newMeter() = ActivityMeter(app, scope, { now }, { elapsed }, dispatcher)
    @Before fun prepare() { prefs.edit().clear().commit() }
    @After fun finish() { scope.cancel() }

    @Test fun noTimerOrReadSideWritesAndAnHourAtOnePerSecondMakesTwelveCheckpoints() {
        val meter = newMeter()
        repeat(100) { meter.day(); meter.widgetTotals(); meter.checkpoint(leaving = true) }
        assertTrue(prefs.all.isEmpty())
        assertEquals(0, dispatched)
        repeat(3600) {
            meter.record(PUSH, 1, IDLE, STATUS)
            flush()
            advance(1_000)
        }
        assertEquals(12, dispatched)
        assertEquals(3_600L, meter.day()[PUSH])
        assertEquals(3_600L, meter.widgetTotals().second[IDLE])
        repeat(1_000) { meter.record(FILTERED) }
        assertEquals(1_000L, meter.day()[FILTERED])
        assertEquals(12, dispatched)
        repeat(20) { meter.checkpoint(leaving = true); flush() }
        assertEquals("Only one dirty exit", 13, dispatched)
        assertEquals(3_600L, newMeter().day()[STATUS])
        val storage = prefs.all.toMap()
        advance(24 * 60 * 60_000L)
        repeat(20) { assertEquals(0L, meter.day()[PUSH]) }
        assertEquals(13, dispatched)
        assertTrue(jobs.isEmpty())
        assertEquals(storage, prefs.all)
        assertEquals(3_600L, newMeter().widgetTotals().second[PUSH])
    }

    @Test fun aVisibilityChangeDoesNotWakeTheMonitorOrPutAReadingInBothGroups() {
        var visible = false
        val meter = ActivityMeter(app, scope, { now }, { elapsed }, dispatcher, { visible })
        repeat(100) { visible = !visible; meter.day() }
        assertEquals(0, dispatched)
        val beforeOpen = meter.visibility()
        visible = true
        meter.record(PUSH, 2, STATUS)
        meter.record(NEARBY, 1, REPLY, at = beforeOpen)
        meter.record(CONNECTED)
        visible = false
        meter.record(PUSH, 3, LINK, IDLE, DARK)
        meter.record(FAILED, 1, RETRY)
        assertEquals(1, dispatched)
        flush()
        val counts = newMeter().day()
        assertFalse(counts.hasUnclassified())
        for (field in ActivityField.entries) {
            assertEquals(field.name, counts[field], counts[field, ActivityFilter.FOREGROUND] +
                counts[field, ActivityFilter.BACKGROUND])
        }
        assertEquals(2L, counts[PUSH, ActivityFilter.FOREGROUND])
        assertEquals(3L, counts[PUSH, ActivityFilter.BACKGROUND])
        assertEquals(0L, counts[IDLE, ActivityFilter.FOREGROUND])
        assertEquals(3L, counts[DARK, ActivityFilter.BACKGROUND])
        assertEquals(1L, counts[REPLY, ActivityFilter.BACKGROUND])
        assertEquals(1L, counts[CONNECTED, ActivityFilter.FOREGROUND])
        assertEquals(1L, counts[RETRY, ActivityFilter.BACKGROUND])
        assertEquals(5L, newMeter().widgetTotals().second[PUSH])
        val storage = prefs.all.toMap()
        advance(24 * 60 * 60_000L)
        repeat(20) { assertEquals(0L, meter.day()[PUSH, ActivityFilter.BACKGROUND]) }
        assertEquals(1, dispatched)
        assertEquals(storage, prefs.all)
    }

    @Test fun olderUnsplitCountsStayInAllAndAreNeverGuessedToBeBackground() {
        val start = now / 60_000
        prefs.edit().putString("daily_v1", "$start,p17,c2,b1,x2\n").commit()
        val meter = newMeter()
        advance(60_000)
        meter.record(PUSH, 3)
        flush()
        val counts = newMeter().day()
        assertTrue(counts.hasUnclassified())
        assertEquals(20L, counts[PUSH])
        assertEquals(0L, counts[PUSH, ActivityFilter.FOREGROUND])
        assertEquals(3L, counts[PUSH, ActivityFilter.BACKGROUND])
        assertEquals(1L, counts[RECONNECTED])
        assertEquals(0L, counts[CONNECTED, ActivityFilter.BACKGROUND])
        advance(1439 * 60_000L)
        assertFalse(meter.day().hasUnclassified())
        assertEquals(3L, meter.day()[PUSH])
    }

    @Test fun minuteBoundaryRestartAndIndependentResetsRespectExistingCounters() {
        prefs.edit().putLong("pushes", 37).putLong("since", now - 999).commit()
        val meter = newMeter()
        meter.record(PUSH, 2, INITIAL)
        meter.record(HOST, 5)
        assertEquals(1, jobs.size)
        assertEquals(39L, meter.widgetTotals().second[PUSH])
        flush()
        advance(60_000)
        meter.record(PUSH, 3, READOUT, IDLE, DARK)
        meter.record(SCHEDULED, 1, REPLY)
        assertEquals(5L, meter.day()[PUSH])
        assertEquals(0, jobs.size)
        meter.checkpoint(leaving = true)
        flush()
        val restart = newMeter()
        assertEquals(42L, restart.widgetTotals().second[PUSH])
        assertEquals(5L, restart.day()[PUSH])
        advance(1438 * 60_000L + 59_999L)
        assertEquals(5L, restart.day()[PUSH])
        advance(1)
        assertEquals(3L, restart.day()[PUSH])
        assertEquals(3L, restart.day()[DARK])
        assertEquals(1L, restart.day()[REPLY])
        assertEquals(0L, restart.day()[HOST])
        restart.reset(dayOnly = false)
        assertEquals(0L, newMeter().widgetTotals().second[PUSH])
        assertEquals(3L, newMeter().day()[READOUT])
        restart.record(HOST, 6)
        restart.reset(dayOnly = true)
        flush()
        assertEquals(0L, newMeter().day()[HOST])
        assertEquals(6L, newMeter().widgetTotals().second[HOST])
    }

    @Test fun onlyNumericBucketsSurviveAndClockRollbackDoesNotResurrectFutureEvents() {
        val meter = newMeter()
        for (field in ActivityField.entries) meter.record(field)
        flush()
        val raw = prefs.getString("daily_v1", null)!!
        assertEquals(1, raw.trim().lines().size)
        assertTrue(Regex("""[0-9]+(,B[a-z][0-9]+)+""").matches(raw.trim()))
        for (field in ActivityField.entries) assertEquals(1L, newMeter().day()[field])
        now -= 10 * 60_000L
        assertEquals(0L, meter.day()[PUSH])
        meter.record(CONNECTED)
        meter.checkpoint(leaving = true)
        flush()
        advance(10 * 60_000L)
        val counts = newMeter().day()
        assertEquals(0L, counts[PUSH])
        assertEquals(1L, counts[CONNECTED])
        assertEquals(1L, newMeter().widgetTotals().second[PUSH])
    }

    @Test fun aRollingWindowHasNoMoreThan1440BucketsAndSkipsCorruptCounts() {
        val day = ActivityWindow()
        for (minute in 0L..5000L) day.bucket(minute).add(HOST, 1L)
        val stored = day.encode()
        assertEquals(1440, stored.trim().lines().size)
        assertEquals(1440L, ActivityWindow.decode(stored, 5000).summary(5000)[HOST])
        val decoded = ActivityWindow.decode("nonsense\n50,p-2,h3,xNaN,e1,,\n51,p1", 51).summary(51)
        assertEquals(1L, decoded[PUSH])
        assertEquals(3L, decoded[HOST])
        assertEquals(0L, decoded[FAILED])
    }
}
