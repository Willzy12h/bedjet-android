package io.github.willzy12h.nocturne.widget

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.preferencesOf
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.compose
import io.github.willzy12h.nocturne.diagnostics.ActivityField
import io.github.willzy12h.nocturne.App
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.core.link.BedJetLink
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.link.LinkState
import io.github.willzy12h.nocturne.core.link.SourcedStatus
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.night.WidgetRead
import io.github.willzy12h.nocturne.platform.PlatformGraphFixture
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** Android scheduler, placement and status events, with no physical radio or production services. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class WidgetPowerTest : PlatformGraphFixture() {
    private val app = RuntimeEnvironment.getApplication() as App
    private val target = DeviceId.ble("00:11:22:33:44:55")
    private val start = Instant.parse("2026-10-26T12:00:00Z")
    private val jobs get() = app.getSystemService(JobScheduler::class.java)
    private val power get() = shadowOf(app.getSystemService(PowerManager::class.java))
    private val controls = QuickControlsReceiver::class.java
    private val single = SingleActionReceiver::class.java
    private val standby = DeviceStatus(0, 48, 44, Mode.STANDBY, 7, 719, 38, 62, 45, 0,
        DeviceStatus.Extra(true, false, 0, 0))
    private var connects = 0
    private var disconnects = 0
    private val link = object : BedJetLink {
        override val state = MutableStateFlow(LinkState.READY)
        override val status = MutableStateFlow<DeviceStatus?>(null)
        override val sourcedStatus = MutableStateFlow<SourcedStatus?>(null)
        override fun latestSourcedStatus() = sourcedStatus.value
        override suspend fun connect() { connects++ }
        override suspend fun disconnect() { disconnects++ }
        override suspend fun send(command: ByteArray) = error("Widgets must not send hardware commands in these cases")
        override suspend fun query(request: Int) = error("No query")
    }

    @Before fun setUp() {
        val graph = fresh { Graph(app, link) }
        ReflectionHelpers.setField(app, "graph", graph)
        graph.clock = Clock.fixed(start, ZoneOffset.UTC)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setState(BluetoothAdapter.STATE_ON)
        app.getSharedPreferences("widget_refresh", Context.MODE_PRIVATE).edit().clear().commit()
        WidgetMetrics.reset(app)
        runBlocking { graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = target) } }
        WidgetLink.markRead(app)
        power.turnScreenOn(true)
    }

    private val work = WidgetWork()
    @After fun finishWidgetJobs() {
        try { graphs.finish() } finally { work.finish() }
    }

    // The shadow stores bindings per manager. Its static reset doesn't remove those bindings.
    private fun removePlacements() {
        val manager = AppWidgetManager.getInstance(app)
        // No public delete API exists on this shadow. Drop only our test placements before the disabled callback.
        val bindings = ReflectionHelpers.getField<MutableMap<Int, *>>(shadowOf(manager), "widgetInfos")
        for (type in listOf(controls, single)) for (id in manager.getAppWidgetIds(ComponentName(app, type))) bindings.remove(id)
        assertFalse(WidgetRefresh.placed(app))
    }

    private fun pin(type: Class<*>) {
        bindFeedbackWidget(app, AppWidgetProviderInfo().apply { provider = ComponentName(app, type) })
    }

    private fun signal(status: DeviceStatus = standby, device: String = target, ageMs: Long = 0L) {
        link.status.value = status
        link.sourcedStatus.value = SourcedStatus(device, status, measuredAtElapsedMs = SystemClock.elapsedRealtime() - ageMs)
    }

    @Test fun onlyASingleTileDoesNotRunTheControlsClockOrDelayAReceiver() = runBlocking {
        pin(single)
        work.initialise(app)
        val push = app.graph.widgetPush
        push.placementChanged()
        signal()
        app.graph.statusReadAt.value = app.graph.now()
        push.send()
        assertEquals(1L, WidgetMetrics.snapshot(app).pushes)
        assertEquals("No Quick Controls placement to invalidate", 0L, push.controlsVersion.value)
        power.turnScreenOn(false)
        app.graph.statusReadAt.value = app.graph.now().plusMinutes(1)
        push.send()
        assertNull("An invisible clock must not register a display listener",
            ReflectionHelpers.getField<Any?>(push, "deferred"))
        signal(standby.copy(mode = Mode.COOL))
        push.send()
        assertEquals(2L, WidgetMetrics.snapshot(app).pushes)
        assertEquals(0, connects)
    }

    @Test fun processRestartClearsInterruptedWidgetConnectionWithoutReplayingATap() {
        val now = System.currentTimeMillis()
        WidgetLink.recordMiss(app, now)
        WidgetLink.beginConnecting(app, now)
        assertEquals(WidgetLinkState.CONNECTING, WidgetLink.state(app))
        // The old process owned the tap. The new process has no such work or pending command.
        app.graph.startRuntime()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(WidgetLinkState.ASLEEP, WidgetLink.state(app))
        assertEquals(0L, WidgetLink.facts(app).connectingUntilMs)
        assertEquals(0, connects)
    }

    @Test fun aRecentTimeFromADifferentBedJetCannotWakeAWaitingTap() {
        val now = System.currentTimeMillis()
        WidgetLink.recordMiss(app, now)
        WidgetLink.beginConnecting(app, now)
        signal(device = DeviceId.ble("00:11:22:33:44:66"))
        app.graph.statusReadAt.value = app.graph.now()
        WidgetReconnect.apply(app, WidgetRead.STEPPED_ASIDE, now)
        assertEquals(WidgetLinkState.ASLEEP, WidgetLink.state(app))
        assertEquals(0, connects)
    }

    @Test fun changingTheSelectedBedJetDropsThePreviousReadEvenAfterTheLinkClears() = runBlocking {
        val main = shadowOf(Looper.getMainLooper())
        val graph = app.graph
        graph.startRuntime()
        main.idle()
        signal()
        main.idle()
        assertNotNull(graph.statusReadAt.value)
        link.sourcedStatus.value = null
        graph.repository.updateSettings { it.copy(targetDevice = DeviceId.ble("00:11:22:33:44:66")) }
        main.idle()
        assertNull(graph.statusReadAt.value)
        val now = System.currentTimeMillis()
        WidgetLink.recordMiss(app, now)
        WidgetLink.beginConnecting(app, now)
        WidgetReconnect.apply(app, WidgetRead.STEPPED_ASIDE, now)
        assertEquals(WidgetLinkState.ASLEEP, WidgetLink.state(app))
        assertEquals(0, connects)
    }

    @Test fun upgradingCancelsTheOldJobAndALateCallbackCannotConnect() {
        pin(controls)
        jobs.schedule(JobInfo.Builder(WidgetRefresh.ID, ComponentName(app, WidgetRefreshService::class.java))
            .setPeriodic(15 * 60_000L).setPersisted(true).build())
        assertNotNull(jobs.getPendingJob(WidgetRefresh.ID))
        app.graph.widgetPush.placementChanged()
        assertFalse(WidgetRefresh.checksEnabled(app))
        assertNull(jobs.getPendingJob(WidgetRefresh.ID))
        val service = Robolectric.buildService(WidgetRefreshService::class.java).create()
        try {
            val late = ReflectionHelpers.newInstance(JobParameters::class.java).also {
                ReflectionHelpers.setField(it, "jobId", WidgetRefresh.ID)
            }
            assertFalse(service.get().onStartJob(late))
            assertEquals(0, connects)
            assertEquals(0L, WidgetMetrics.snapshot(app).scheduled)
        } finally { service.destroy() }
    }

    @Test fun aDisabledRadioOrMissingScanPermissionIsNotAMissedBedJet() {
        pin(controls)
        WidgetRefresh.setChecksEnabled(app, true)
        val adapter = shadowOf(app.getSystemService(BluetoothManager::class.java).adapter)
        val service = Robolectric.buildService(WidgetRefreshService::class.java).create()
        fun checkSkipped() {
            val params = ReflectionHelpers.newInstance(JobParameters::class.java).also {
                ReflectionHelpers.setField(it, "jobId", WidgetRefresh.ID)
            }
            assertFalse(WidgetPresence.canWake(app))
            assertFalse(service.get().onStartJob(params))
            assertEquals(0, connects)
            assertEquals(0L, WidgetMetrics.snapshot(app).scheduled)
            assertEquals(0, WidgetLink.facts(app).misses)
            assertNotNull(jobs.getPendingJob(WidgetRefresh.ID))
        }
        try {
            adapter.setState(BluetoothAdapter.STATE_OFF)
            checkSkipped()
            adapter.setState(BluetoothAdapter.STATE_ON)
            shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_SCAN)
            checkSkipped()
            shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN)
            assertTrue(WidgetPresence.canWake(app))
            assertTrue(WidgetRefresh.canCheck(app, start.toEpochMilli()))
        } finally { service.destroy() }
    }

    @Test fun stoppingAPendingAndroidWidgetJobReleasesTheLeaseWithoutRetryOrRecordingAMiss() {
        pin(controls)
        WidgetRefresh.setChecksEnabled(app, true)
        val trace = app.graph.bluetoothTrace
        trace.start()
        val service = Robolectric.buildService(WidgetRefreshService::class.java).create()
        fun parameters() = ReflectionHelpers.newInstance(JobParameters::class.java).also {
            ReflectionHelpers.setField(it, "jobId", WidgetRefresh.ID)
        }
        val looper = shadowOf(android.os.Looper.getMainLooper())
        try {
            assertTrue(service.get().onStartJob(parameters()))
            looper.idle()
            assertTrue(app.graph.sessions.hasStatusDemand)
            assertFalse(service.get().onStartJob(parameters()))
            assertEquals(1, connects)
            assertFalse(service.get().onStopJob(parameters()))
            looper.idle()
            assertFalse(app.graph.sessions.hasStatusDemand)
            assertEquals(1, disconnects)
            assertEquals(0, WidgetLink.facts(app).misses)
            assertEquals(0L, WidgetMetrics.snapshot(app).scheduled)
            trace.stop()
            val report = requireNotNull(trace.review()).text
            assertTrue(report.contains("JOB_START"))
            assertTrue(report.contains("CANCELLED"))
            assertTrue(report.contains("JOB_END"))
            assertFalse(report.contains(" MISSED"))
        } finally {
            trace.delete()
            service.destroy()
        }
    }

    @Test fun optionalFallbackIsSharedRequiresPermissionAndScreenAndEndsWithTheLastWidget() {
        WidgetRefresh.setChecksEnabled(app, true)
        assertNull(jobs.getPendingJob(WidgetRefresh.ID))
        assertFalse(WidgetPresence.canWake(app))
        pin(controls)
        pin(single)
        app.graph.widgetPush.placementChanged()
        val job = requireNotNull(jobs.getPendingJob(WidgetRefresh.ID))
        assertTrue(job.isPersisted)
        assertEquals(30 * 60_000L, job.intervalMillis)
        WidgetRefresh.sync(app)
        assertEquals(1, jobs.allPendingJobs.count { it.id == WidgetRefresh.ID })
        assertTrue(WidgetRefresh.canCheck(app, start.toEpochMilli()))
        assertTrue(WidgetPresence.canWake(app))
        power.turnScreenOn(false)
        assertFalse(WidgetRefresh.canCheck(app, start.toEpochMilli()))
        assertFalse(WidgetPresence.canWake(app))
        power.turnScreenOn(true)
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        assertFalse(WidgetRefresh.canCheck(app, start.toEpochMilli()))
        assertFalse(WidgetPresence.canWake(app))
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        WidgetRefresh.setChecksEnabled(app, false)
        assertNull(jobs.getPendingJob(WidgetRefresh.ID))
        // Nearby wake is a separate, explicitly associated event, not dependent on periodic scheduling.
        assertTrue(WidgetPresence.canWake(app))
        WidgetRefresh.setChecksEnabled(app, true)
        removePlacements()
        app.graph.widgetPush.placementChanged()
        assertFalse(app.graph.widgetPush.pins.value.placed)
        assertNull(jobs.getPendingJob(WidgetRefresh.ID))
        assertFalse(WidgetPresence.canWake(app))
        assertEquals(0, connects)
    }

    @Test fun minuteChangesAffectOnlyControlsAndTheFirstStaleOrMismatchedReportClearsLiveState() {
        signal()
        app.graph.statusReadAt.value = app.graph.now()
        val original = widgetFrame(app)
        assertEquals(Mode.STANDBY, original.buttons.mode)
        signal(standby.copy(actualTemperature = 55))
        assertEquals("Air temperature is not shown in these two widgets", original, widgetFrame(app))
        app.graph.statusReadAt.value = app.graph.now().plusMinutes(1)
        val later = widgetFrame(app)
        assertNotEquals(original, later)
        assertTrue(later.onlyReadoutChanged(original))
        assertEquals(original.buttons, later.buttons)
        signal(standby.copy(ambientTemperature = 46))
        assertNotEquals(later, widgetFrame(app))
        signal(standby, ageMs = 10_000)
        assertNull(widgetFrame(app).buttons.mode)
        assertEquals(Mode.STANDBY, widgetFrame(app).mode)
        signal(standby, device = DeviceId.ble("00:11:22:33:44:66"))
        assertNull(widgetFrame(app).mode)
        assertNull(widgetFrame(app).buttons.mode)
        assertEquals(0, connects)
    }

    @Test fun visibleFanModeAndPresetTransitionsStillPushButSecondsAloneDoNot() = runTest {
        val active = standby.copy(mode = Mode.HEAT, fanStep = 5, targetTemperature = 80, remainingSeconds = 1921)
        signal(active)
        val updates = mutableListOf<WidgetFrame>()
        val observer = launch { WidgetUpdater.observeUpdates(app) { updates += widgetFrame(app) } }
        try {
            advanceTimeBy(600); runCurrent()
            assertFalse(updates.single().buttons.matchesPreset)
            signal(active.copy(remainingSeconds = 1920))
            advanceTimeBy(600); runCurrent()
            assertTrue(updates.last().buttons.matchesPreset)
            for (i in 1..8) {
                signal(active.copy(remainingSeconds = 1920 - i))
                advanceTimeBy(700); runCurrent()
            }
            assertEquals(2, updates.size)
            signal(active.copy(fanStep = 6, remainingSeconds = 1900))
            advanceTimeBy(600); runCurrent()
            assertEquals(6, updates.last().fan)
            signal(standby)
            advanceTimeBy(600); runCurrent()
            assertEquals(Mode.STANDBY, updates.last().buttons.mode)
            link.state.value = LinkState.SEARCHING
            advanceTimeBy(600); runCurrent()
            assertNull(updates.last().buttons.mode)
            assertEquals(5, updates.size)
            assertEquals(0, connects)
        } finally { observer.cancelAndJoin() }
    }

    @Test fun aNewReportReplacesTheFreshnessDeadlineAndSilenceExpiresTheHighlightOnce() = runTest {
        signal(standby.copy(mode = Mode.COOL))
        val modes = mutableListOf<Mode?>()
        val observer = launch { WidgetUpdater.observeUpdates(app) { modes += widgetFrame(app).buttons.mode } }
        fun elapse(ms: Long) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))
            advanceTimeBy(ms)
            runCurrent()
        }
        try {
            runCurrent()
            elapse(8_000)
            assertEquals(Mode.COOL, modes.single())
            signal(standby.copy(mode = Mode.COOL))
            runCurrent()
            elapse(2_600)
            assertEquals("An old deadline must not clear a newer matching reading", 1, modes.size)
            power.turnScreenOn(false)
            elapse(8_000)
            assertEquals("Silence removes the live indicator even with no new report", listOf(Mode.COOL, null), modes)
            elapse(60_000)
            assertEquals("No timer loop after expiry", 2, modes.size)
            assertEquals(0, connects)
        } finally { observer.cancelAndJoin() }
    }

    @Test fun anOptionalCheckUsesTheExistingFreshReadingOnlyForTheSelectedBedJet() {
        pin(controls)
        WidgetRefresh.setChecksEnabled(app, true)
        val at = start.toEpochMilli()
        signal()
        assertFalse("Don't open a second session for fresh status", WidgetRefresh.canCheck(app, at))
        signal(ageMs = 20_000)
        assertTrue("An expired reading is not a substitute", WidgetRefresh.canCheck(app, at))
        signal(device = DeviceId.ble("00:11:22:33:44:66"))
        assertTrue("A reading from another BedJet cannot satisfy this one", WidgetRefresh.canCheck(app, at))
        assertEquals(0, connects)
    }

    @Test fun standbyDoesNotRepublishTheInactiveFanOrTarget() = runTest {
        signal()
        val frames = mutableListOf<WidgetFrame>()
        val observer = launch { WidgetUpdater.observeUpdates(app) { frames += widgetFrame(app) } }
        try {
            advanceTimeBy(600); runCurrent()
            signal(standby.copy(fanStep = 12, targetTemperature = 52))
            advanceTimeBy(600); runCurrent()
            assertEquals("No fan or set point is displayed in standby", 1, frames.size)
            signal(standby.copy(mode = Mode.COOL, fanStep = 12, targetTemperature = 52))
            advanceTimeBy(600); runCurrent()
            assertEquals(2, frames.size)
            assertEquals(12, frames.last().fan)
            assertEquals(52, frames.last().target)
        } finally { observer.cancelAndJoin() }
    }

    @Test fun onlyChangedStandardIndicatorsRefreshAndStaleReportsAlwaysClearAllPins() = runBlocking {
        val manager = GlanceAppWidgetManager(app)
        val push = app.graph.widgetPush
        work.initialise(app)
        signal()
        suspend fun addTile(key: String): Int {
            val id = bindFeedbackWidget(app, AppWidgetProviderInfo().apply { provider = ComponentName(app, single) })
            SingleActionWidget().compose(app, id = id, size = DpSize(78.dp, 78.dp),
                state = preferencesOf(SingleActionWidget.KEY_PRESET to key))
            return manager.getAppWidgetId(id)
        }
        val heat = addTile("HEAT")
        val cool = addTile("COOL")
        val off = addTile("OFF")
        push.placementChanged()
        assertEquals(Mode.HEAT, push.tile(heat).indicator)
        assertEquals(Mode.COOL, push.tile(cool).indicator)
        assertEquals(Mode.STANDBY, push.tile(off).indicator)
        fun versions() = listOf(heat, cool, off).map { push.tile(it).version.value }
        push.send()
        assertEquals(listOf(1L, 1L, 1L), versions())
        val warmed = standby.copy(mode = Mode.HEAT, fanStep = 5, targetTemperature = 80, remainingSeconds = 1920)
        signal(warmed)
        assertTrue(widgetButtons(app).matchesPreset)
        push.send()
        assertEquals("Heat turns on and Off clears. Cool is unchanged", listOf(2L, 1L, 2L), versions())
        signal(warmed.copy(fanStep = 6))
        push.send()
        assertEquals("Only Heat's match was lost", listOf(3L, 1L, 2L), versions())
        repeat(10) { push.send() }
        val meter = app.graph.activityMeter
        assertEquals(6L, meter.day()[ActivityField.PUSH])
        assertEquals(3L, meter.day()[ActivityField.SPARED])
        assertEquals(10L, meter.day()[ActivityField.FILTERED])
        assertEquals(3L, meter.day()[ActivityField.INITIAL])
        assertEquals(3L, meter.day()[ActivityField.STATUS])
        signal(warmed, ageMs = 10_000)
        push.send()
        assertEquals(listOf(4L, 2L, 3L), versions())
        push.send(force = true)
        assertEquals(listOf(5L, 3L, 4L), versions())
        assertEquals(3L, meter.day()[ActivityField.CLOCK])
        assertEquals(0, connects)
    }

    @Test fun twoPlacementsGetOnePushEachAndOnlyTheControlsClockChanges() = runBlocking {
        pin(controls)
        pin(single)
        work.initialise(app)
        val push = app.graph.widgetPush
        push.placementChanged()
        signal()
        app.graph.statusReadAt.value = app.graph.now()
        push.send()
        assertEquals(2L, WidgetMetrics.snapshot(app).pushes)
        val action = push.actionVersion.value
        repeat(3) { push.send() }
        assertEquals("Duplicate notifications are coalesced", 2L, WidgetMetrics.snapshot(app).pushes)
        app.graph.statusReadAt.value = app.graph.now().plusMinutes(1)
        push.send()
        assertEquals(3L, WidgetMetrics.snapshot(app).pushes)
        assertEquals("Single Action shows no clock", action, push.actionVersion.value)
        power.turnScreenOn(false)
        app.graph.statusReadAt.value = app.graph.now().plusMinutes(2)
        push.send()
        assertEquals("A clock-only update can wait for the display", 3L, WidgetMetrics.snapshot(app).pushes)
        signal(standby.copy(mode = Mode.COOL, remainingSeconds = 360))
        push.send()
        assertEquals("A real mode change must still get through", 5L, WidgetMetrics.snapshot(app).pushes)
        assertEquals(2L, WidgetMetrics.snapshot(app).idleScreenOff)
        assertNull("A mode update replaces the deferred readout", ReflectionHelpers.getField<Any?>(push, "deferred"))
        assertEquals(2L, app.graph.activityMeter.day()[ActivityField.DARK])
        assertEquals(0, connects)
    }

    @Test fun removingLastPlacementStopsTheObserverUntilAWidgetIsAddedAgain() {
        val statusFlow = link.sourcedStatus
        val main = shadowOf(Looper.getMainLooper())
        val started = WidgetUpdater::class.java.getDeclaredField("started").let {
            it.isAccessible = true
            it.get(WidgetUpdater) as java.util.concurrent.atomic.AtomicBoolean
        }
        // The old graph was cancelled by the fixture. Exercise the same application entry as a fresh process.
        started.set(false)
        WidgetUpdater.start(app)
        main.idle()
        val baseline = statusFlow.subscriptionCount.value
        val clock = app.graph.statusReadAt.subscriptionCount
        val clockBaseline = clock.value
        pin(controls)
        QuickControlsReceiver().onEnabled(app)
        main.idle()
        assertEquals("One observer for the whole app", baseline + 1, statusFlow.subscriptionCount.value)
        assertEquals(clockBaseline + 1, clock.value)
        pin(single)
        SingleActionReceiver().onEnabled(app)
        main.idle()
        assertEquals(baseline + 1, statusFlow.subscriptionCount.value)
        removePlacements()
        QuickControlsReceiver().onDisabled(app)
        main.idle()
        assertEquals("No remaining observation work after the last removal", baseline, statusFlow.subscriptionCount.value)
        assertEquals(clockBaseline, clock.value)
        pin(single)
        SingleActionReceiver().onEnabled(app)
        main.idle()
        assertEquals(baseline + 1, statusFlow.subscriptionCount.value)
        assertEquals("No readout subscription for Single Action", clockBaseline, clock.value)
        assertEquals(0, connects)
    }

    @Test fun passiveChangesWhileAsleepCoalesceIntoOneUpdateOnScreenOnWithoutConnecting() = runBlocking {
        pin(controls)
        work.initialise(app)
        val push = app.graph.widgetPush
        push.placementChanged()
        signal()
        app.graph.statusReadAt.value = app.graph.now()
        push.send()
        assertEquals(1L, WidgetMetrics.snapshot(app).pushes)
        power.turnScreenOn(false)
        for (minute in 1L..3L) {
            app.graph.statusReadAt.value = app.graph.now().plusMinutes(minute)
            push.send()
        }
        assertEquals(1L, WidgetMetrics.snapshot(app).pushes)
        power.turnScreenOn(true)
        val deadline = System.nanoTime() + 10_000_000_000L
        while (WidgetMetrics.snapshot(app).pushes < 2 && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.yield()
        }
        assertEquals("Screen-on alone delivers the deferred frame", 2L, WidgetMetrics.snapshot(app).pushes)
        push.send()
        assertEquals("A duplicate cannot deliver it twice", 2L, WidgetMetrics.snapshot(app).pushes)
        assertEquals(0L, WidgetMetrics.snapshot(app).idleScreenOff)
        assertEquals(0, connects)
    }

    @Test fun countersSeparateIdlePushesLauncherCallbacksAndCompletedReads() {
        WidgetMetrics.pushed(app, 2, automatic = true)
        power.turnScreenOn(false)
        WidgetMetrics.pushed(app, 1, automatic = true)
        WidgetMetrics.pushed(app, 2, automatic = false)
        WidgetMetrics.requestedByAndroid(app, 3)
        WidgetMetrics.checked(app, WidgetRead.READ, nearby = true)
        WidgetMetrics.checked(app, WidgetRead.NOT_REACHED, nearby = false)
        WidgetMetrics.checked(app, WidgetRead.STEPPED_ASIDE, nearby = true)
        val counts = WidgetMetrics.snapshot(app)
        assertEquals(WidgetMetrics.Counts(counts.since, 5, 3, 1, 3, 1, 1, 1), counts)
        assertEquals(counts, WidgetMetrics.snapshot(app))
        WidgetRefresh.setChecksEnabled(app, true)
        WidgetMetrics.reset(app)
        val reset = WidgetMetrics.snapshot(app)
        assertEquals(WidgetMetrics.Counts(reset.since, 0, 0, 0, 0, 0, 0, 0), reset)
        assertTrue(WidgetRefresh.checksEnabled(app))
        assertEquals(0, connects)
    }
}
