package io.github.willzy12h.nocturne.ui

import android.Manifest
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import io.github.willzy12h.nocturne.diagnostics.ActivityField
import io.github.willzy12h.nocturne.diagnostics.ActivityFilter
import io.github.willzy12h.nocturne.night.WidgetRead
import io.github.willzy12h.nocturne.widget.WidgetDraft
import io.github.willzy12h.nocturne.widget.WidgetMetrics
import io.github.willzy12h.nocturne.widget.WidgetRefresh
import io.github.willzy12h.nocturne.widget.QuickControlsReceiver
import io.github.willzy12h.nocturne.widget.SingleActionReceiver
import io.github.willzy12h.nocturne.widget.WidgetLinkState
import io.github.willzy12h.nocturne.widget.widgetReading
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.os.Looper
import android.os.SystemClock
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.lifecycle.Lifecycle
import io.github.willzy12h.nocturne.App
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.*
import io.github.willzy12h.nocturne.core.night.*
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.plan.PlanCompiler
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.EventKind
import io.github.willzy12h.nocturne.core.store.HistoryEvent
import io.github.willzy12h.nocturne.core.store.NightRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.time.Clock
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A real Activity with a scriptable report stream. Never opens a Bluetooth transport. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h819dp-xhdpi")
class LakeReportTest {
    private val target = DeviceId.ble("00:11:22:33:44:55")
    private val other = DeviceId.ble("00:11:22:33:44:66")
    private val writes = AtomicInteger()
    private val connects = AtomicInteger()
    private val queries = AtomicInteger()
    private val link = object : BedJetLink {
        override val state = MutableStateFlow(LinkState.READY)
        override val status = MutableStateFlow<DeviceStatus?>(null)
        override val sourcedStatus = MutableStateFlow<SourcedStatus?>(null)
        override fun latestSourcedStatus() = sourcedStatus.value
        override suspend fun connect() { connects.incrementAndGet() }
        override suspend fun disconnect() = Unit
        override suspend fun send(command: ByteArray) { writes.incrementAndGet() }
        override suspend fun query(request: Int) = byteArrayOf().also { queries.incrementAndGet() }
    }
    private lateinit var plan: Plan
    private lateinit var active: ActiveNight
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 411, 1f, linkOverride = link) { f, _ ->
        val app = RuntimeEnvironment.getApplication() as App
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setState(BluetoothAdapter.STATE_ON)
        lakeProgramme(f)
        val repo = f.graph.repository
        val profile = requireNotNull(repo.tonightsProfile())
        val start = f.graph.now()
        val wake = start.plusMinutes(495)
        plan = PlanCompiler.compile(profile, start, wake)
        active = ActiveNight("fixture", profile.id, start.toString(), wake.toString(), false, 0,
            wake.toString(), plan.end.toString(), deviceId = target, profile = profile,
            applied = AppliedProgram.from(plan), confidence = Confidence.CONFIRMED, wakeLocked = true)
        runBlocking {
            repo.updateSettings { it.copy(demoMode = false, targetDevice = target) }
            repo.setActiveNight(active)
        }
    }
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private fun tag(id: String) = c.onNodeWithTag(id)
    private fun signal(step: Int, source: String = target, age: Long = 0L, asStep: Int = step) {
        val stage = plan.steps[step].step
        c.runOnUiThread {
            ui.graph.clock = Clock.fixed(plan.steps[step].startsAt.plusMinutes(1).toInstant(), plan.start.zone)
            val report = DeviceStatus(120, 45, stage.temperature, stage.mode, stage.fanStep, 719, 38, 86, 46, 0,
                DeviceStatus.Extra(true, false, asStep + 1, 0))
            link.status.value = report
            link.sourcedStatus.value = SourcedStatus(source, report, measuredAtElapsedMs = SystemClock.elapsedRealtime() - age)
        }
        c.waitForIdle()
    }
    private fun headline(vararg states: Int) {
        c.waitForIdle()
        val hero = tag("tonight-hero-status")
        if (!hero.isDisplayed()) {
            ui.capture("unexpected-status")
            val repo = ui.graph.repository
            println("UI context active=" + repo.activeNight.value?.confidence + " status=" + ui.model.nightStatus.value.confidence +
                " link=" + ui.model.linkState.value + " demo=" + repo.settings.value.demoMode +
                " matching=" + (repo.settings.value.targetDevice == target) + " writes=" + writes.get())
        }
        hero.assertExists().assertIsDisplayed()
        val label = hero.fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        val allowed = states.map { ui.s(it) }
        assertTrue("Expected $allowed, found $label", label in allowed)
        assertEquals(LiveRegionMode.Polite, hero.fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
        c.onAllNodes(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
            .assertCountEquals(1)
        tag("tonight-hero-wake").assertTextEquals(Format.clock(plan.wake))
        tag("tonight-end-night").assertIsDisplayed()
        assertEquals(0, writes.get())
    }
    private fun noConfirmation() = headline(R.string.tonight_refresh_unavailable, R.string.tonight_refresh_checking)

    @Test fun savedHistoryAndWeekAreIndependentOfTrackerAccessAndTheRecapToggle() {
        val graph = ui.graph
        val repo = graph.repository
        val now = graph.now().plusHours(10)
        c.runOnIdle {
            graph.clock = Clock.fixed(now.toInstant(), now.zone)
            runBlocking {
                repo.setActiveNight(null)
                repo.updateSettings { it.copy(platform = it.platform.copy(healthSleepOverlay = false)) }
            }
        }
        ui.renderPendingFrames()
        tag("last-night").assertDoesNotExist()
        tag("weekly-recap-toggle").assertDoesNotExist()
        val recent = now.minusHours(9)
        val lastSeen = recent.plusHours(3)
        val old = recent.minusDays(1)
        c.runOnIdle { runBlocking {
            repo.addRecord(NightRecord("older", "p", "Earlier reading", old.toString(), old.plusHours(8).toString(),
                false, events = listOf(HistoryEvent(old.toString(), EventKind.STARTED, "Started")),
                deviceId = target, bedJetRunConfirmed = true, standbyObservedAt = old.plusHours(8).toString()))
            repo.addRecord(NightRecord("interrupted", "p", "Latest reading", recent.toString(), recent.plusHours(8).toString(),
                false, events = listOf(HistoryEvent(recent.toString(), EventKind.STARTED, "Started"),
                    HistoryEvent(now.minusHours(1).toString(), EventKind.STOPPED, "Stopped")),
                deviceId = target, bedJetRunConfirmed = true, lastRunningObservedAt = lastSeen.toString()))
        } }
        // Reopen at the new morning clock, rather than waiting for the periodic alarm check.
        c.activityRule.scenario.recreate()
        ui.renderPendingFrames()
        assertEquals("interrupted", morningRecord(repo.history.value, graph.now(), target)?.id)
        val morning = c.onNode(hasText(ui.s(R.string.review_morning)) and
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, ui.s(R.string.weekly_collapsed)))
        ui.capture("bedjet-only")
        morning.assertExists()
        fun tap(id: String) {
            tag(id).performScrollTo().assertIsDisplayed().performTouchInput { click() }
            ui.renderPendingFrames()
        }
        tag("last-night").assertHasClickAction()
        tap("weekly-recap-toggle")
        tag("sleep-bedjet-use").performScrollTo().assertIsDisplayed()
        tag("sleep-trend-bars").assertDoesNotExist()
        tag("last-night-strip").assertDoesNotExist()
        ui.capture("bedjet-week")
        tap("weekly-recap-toggle")
        morning.performScrollTo().performTouchInput { click() }
        ui.renderPendingFrames()
        tag("morning-hero").assertExists()
        tag("weekly-recap-toggle").assertHasClickAction()
        tap("last-night")
        val last = ui.s(R.string.sleep_last_running, Format.dayClock(lastSeen))
        c.onNode(hasText(last) and hasAnyAncestor(hasTestTag("lake-history-open")), useUnmergedTree = true)
            .performScrollTo().assertIsDisplayed()
        tag("last-night-strip").assertDoesNotExist()
        tag("lake-history-2").performScrollTo().assertIsDisplayed()
        ui.capture("bedjet-choices")
        tap("lake-history-2")
        tag("sleep-range").assertExists()
        assertEquals("bedjet:older", ui.model.selectedSleepSession.value)
        c.runOnUiThread { c.activity.onBackPressedDispatcher.onBackPressed() }
        ui.renderPendingFrames()
        tag("morning-hero").assertExists()
        tag("lake-history-2").assertIsDisplayed()
        tap("lake-history-open")
        tag("sleep-range").assertExists()
        assertEquals("bedjet:interrupted", ui.model.selectedSleepSession.value)
        assertFalse(repo.settings.value.platform.healthSleepOverlay)
        assertEquals(0, writes.get())
        assertNull(repo.activeNight.value)
    }

    @Test fun dailyActivityIsAnOnDemandSnapshotAndNeverChangesTheDeviceOrLifetimeCounts() {
        val app = c.activity
        val meter = ui.graph.activityMeter
        meter.reset(dayOnly = true)
        WidgetMetrics.reset(app)
        WidgetMetrics.pushed(app, 4, automatic = true, reason = ActivityField.READOUT)
        WidgetMetrics.requestedByAndroid(app, 2)
        WidgetMetrics.checked(app, WidgetRead.READ, nearby = true)
        WidgetMetrics.checked(app, WidgetRead.NOT_REACHED, nearby = false)
        WidgetMetrics.checked(app, WidgetRead.STEPPED_ASIDE, nearby = false)
        meter.record(ActivityField.CONNECTED)
        meter.record(ActivityField.CONNECTED, 1, ActivityField.RECONNECTED)
        meter.record(ActivityField.FAILED)
        meter.record(ActivityField.FILTERED, 7)
        meter.record(ActivityField.SPARED, 3)
        ui.tab("Settings")
        c.openSettingsPage("about")
        val priorConnections = connects.get()
        val priorQueries = queries.get()
        tag("daily-activity").performScrollTo()
        c.onNodeWithText(ui.s(R.string.daily_private)).assertExists()
        ui.capture("daily-entry")
        tag("daily-activity").performClick()
        fun count(id: String, label: Int, number: Int) {
            val key = "widget-count-daily-$id"
            c.waitUntil(10_000) {
                c.onAllNodes(hasTestTag(key) and hasText(number.toString())).fetchSemanticsNodes().size == 1
            }
            tag(key).performScrollTo().assertTextEquals(ui.s(label), number.toString())
        }
        count("pushes", R.string.widget_counts_pushes, 4)
        ui.capture("daily-activity")
        count("host", R.string.widget_counts_system, 2)
        tag("daily-reasons").performScrollTo().performClick()
        count("readout", R.string.daily_readout, 4)
        count("filtered", R.string.daily_filtered, 7)
        count("spared", R.string.daily_spared, 3)
        ui.capture("daily-reasons")
        tag("daily-reasons").performScrollTo().performClick()
        count("scheduled", R.string.widget_counts_scheduled, 1)
        count("nearby", R.string.widget_counts_nearby, 1)
        count("replies", R.string.widget_counts_replies, 1)
        count("failed", R.string.daily_failed, 1)
        count("connected", R.string.daily_ready, 2)
        count("reconnected", R.string.daily_reconnected, 1)
        tag("daily-clear").performScrollTo()
        ui.capture("daily-bluetooth")
        WidgetMetrics.requestedByAndroid(app, 3)
        count("host", R.string.widget_counts_system, 2)
        tag("daily-refresh").performClick()
        count("host", R.string.widget_counts_system, 5)
        tag("daily-clear").performScrollTo().performClick()
        tag("daily-close").performClick()
        assertEquals(5L, meter.day()[ActivityField.HOST])
        tag("daily-activity").performScrollTo().performClick()
        count("pushes", R.string.widget_counts_pushes, 4)
        repeat(2) { tag("daily-clear").performScrollTo().performClick() }
        count("pushes", R.string.widget_counts_pushes, 0)
        tag("daily-close").performClick()
        assertEquals(5L, WidgetMetrics.snapshot(app).android)
        assertEquals(4L, WidgetMetrics.snapshot(app).pushes)
        assertEquals(priorConnections, connects.get())
        assertEquals(priorQueries, queries.get())
        assertFalse(WidgetRefresh.checksEnabled(app))
        assertEquals(0, writes.get())
    }

    @Test fun dailyActivityFiltersUseScreenVisibilityRatherThanScreenPowerOrConnectionDemand() {
        val app = c.activity
        val meter = ui.graph.activityMeter
        meter.reset(dayOnly = true)
        val scenario = c.activityRule.scenario
        assertEquals(ActivityFilter.FOREGROUND, meter.visibility())
        WidgetMetrics.pushed(app, 3, automatic = true, reason = ActivityField.READOUT)
        meter.record(ActivityField.CONNECTED)
        scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals(ActivityFilter.BACKGROUND, meter.visibility())
        val beforeOpen = meter.visibility()
        WidgetMetrics.requestedByAndroid(app, 2)
        WidgetMetrics.pushed(app, 1, automatic = true, reason = ActivityField.STATUS)
        meter.record(ActivityField.FAILED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        c.waitForIdle()
        assertEquals(ActivityFilter.FOREGROUND, meter.visibility())
        WidgetMetrics.checked(app, WidgetRead.READ, nearby = true, at = beforeOpen)
        meter.record(ActivityField.CONNECTED, 1, ActivityField.RETRY)
        ui.tab("Settings")
        c.openSettingsPage("about")
        val priorConnections = connects.get()
        val priorQueries = queries.get()
        tag("daily-activity").performScrollTo().performClick()
        ui.waitUntil { c.onAllNodesWithTag("daily-background").fetchSemanticsNodes().isNotEmpty() }
        val buttons = listOf("all", "foreground", "background").map { tag("daily-$it") }
        fun bounds() = buttons.map { it.fetchSemanticsNode().touchBoundsInRoot }
        val row = bounds()
        assertEquals("One row on a standard phone", 1, row.map { it.top }.distinct().size)
        assertTrue(row.zipWithNext().all { (a, b) -> a.right < b.left })
        val countsTop = tag("widget-count-daily-pushes").fetchSemanticsNode().positionInRoot.y
        fun select(name: String) {
            tag("daily-$name").performScrollTo().performTouchInput { click() }.assertIsSelected()
            assertEquals(row, bounds())
            assertEquals(countsTop, tag("widget-count-daily-pushes").fetchSemanticsNode().positionInRoot.y, 1f)
        }
        fun check(id: String, value: Int) {
            tag("widget-count-daily-$id").assertTextContains(value.toString())
        }
        check("pushes", 4)
        WidgetMetrics.requestedByAndroid(app, 7) // The open snapshot must remain unchanged.
        select("background")
        check("pushes", 1)
        check("connected", 0)
        check("failed", 1)
        check("replies", 1)
        check("host", 2)
        ui.capture("daily-background")
        tag("daily-reasons").performScrollTo().performClick()
        check("readout", 0)
        check("status", 1)
        tag("daily-reasons").performScrollTo().performClick()
        select("foreground")
        check("pushes", 3)
        check("connected", 2)
        check("retry", 1)
        check("failed", 0)
        check("replies", 0)
        check("host", 0)
        ui.capture("daily-foreground")
        select("all")
        check("host", 2)
        tag("daily-refresh").performClick()
        ui.waitUntil {
            c.onAllNodes(hasTestTag("widget-count-daily-host") and hasText("9")).fetchSemanticsNodes().size == 1
        }
        select("foreground")
        check("host", 7)
        tag("daily-clear").performScrollTo().performClick()
        select("background")
        tag("daily-clear").assertTextEquals(ui.s(R.string.daily_clear))
        check("host", 2)
        tag("daily-close").performClick()
        assertEquals(priorConnections, connects.get())
        assertEquals(priorQueries, queries.get())
        assertEquals(0, writes.get())
    }

    @Test fun widgetUpdatesAreLocalImmediateAndSeparateFromTheDesignDraft() {
        val app = c.activity
        val original = WidgetDraft.defaults(app)
        WidgetMetrics.reset(app)
        WidgetMetrics.checked(app, WidgetRead.READ, nearby = true)
        WidgetMetrics.requestedByAndroid(app, 2)
        ui.tab("Settings")
        c.openSettingsPage("widgets")
        tag("widget-rows-5").performScrollTo().performClick()
        tag("widget-activity").performScrollTo().performClick()
        fun awaitCount(id: String, expected: String) {
            ui.waitUntil {
                c.onAllNodes(hasTestTag("widget-count-$id") and hasText(expected)).fetchSemanticsNodes().size == 1
            }
        }
        awaitCount("system", "2")
        ui.capture("widget-updates-default")
        tag("widget-count-system").performScrollTo().assertTextEquals(ui.s(R.string.widget_counts_system), "2")
        tag("widget-count-nearby").performScrollTo().assertTextEquals(ui.s(R.string.widget_counts_nearby), "1")
        tag("widget-checks").performScrollTo().assertIsOff().performClick().assertIsOn()
        assertTrue(WidgetRefresh.checksEnabled(app))
        tag("widget-activity-done").performClick()
        tag("widget-rows-5").performScrollTo().assertIsSelected()
        tag("widget-activity").performScrollTo().performClick()
        awaitCount("nearby", "1")
        tag("widget-checks").performScrollTo().assertIsOn().performClick().assertIsOff()
        assertFalse(WidgetRefresh.checksEnabled(app))
        tag("widget-counts-reset").performClick()
        ui.capture("widget-updates-reset")
        assertEquals(1L, WidgetMetrics.snapshot(app).nearby)
        tag("widget-counts-reset").performClick()
        awaitCount("nearby", "0")
        tag("widget-count-nearby").performScrollTo().assertTextEquals(ui.s(R.string.widget_counts_nearby), "0")
        WidgetMetrics.requestedByAndroid(app, 4)
        tag("widget-counts-reload").performScrollTo().performClick()
        awaitCount("system", "4")
        tag("widget-count-system").performScrollTo().assertTextEquals(ui.s(R.string.widget_counts_system), "4")
        tag("widget-activity-done").performClick()
        assertEquals(original, WidgetDraft.defaults(app))
        assertEquals(0, writes.get())
    }

    @Test fun widgetSettingsReflectNewLauncherPlacementsOnReturnWithoutLosingPreviewChoices() {
        ui.tab("Settings")
        c.openSettingsPage("widgets")
        val manager = AppWidgetManager.getInstance(c.activity)
        fun pin(id: Int, providerClass: Class<*>) {
            val owner = ComponentName(c.activity, providerClass)
            c.runOnUiThread {
                shadowOf(manager).addBoundWidget(id, AppWidgetProviderInfo().apply { provider = owner })
            }
            assertTrue(id in manager.getAppWidgetIds(owner))
        }
        tag("widget-columns-2").performScrollTo().performClick()
        tag("widget-rows-3").performScrollTo().performClick()
        tag("widget-wallpaper").performScrollTo().performClick()
        tag("widget-wallpaper").assertIsOff()
        c.onNodeWithText(ui.s(R.string.lake_widget_help)).assertExists()
        val scenario = c.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        pin(72, QuickControlsReceiver::class.java)
        pin(73, SingleActionReceiver::class.java)
        scenario.moveToState(Lifecycle.State.RESUMED)
        c.waitForIdle()
        c.onNodeWithText(ui.s(R.string.lake_controls, 1)).performScrollTo().assertIsDisplayed()
        c.onNodeWithText(ui.s(R.string.lake_single, 1)).performScrollTo().assertIsDisplayed()
        tag("widget-wallpaper").assertIsOff()
        tag("sample-size").assertTextEquals(ui.s(R.string.lake_size, 2, 3))
        tag("widget-sample-OFF").assertExists().assertHasNoClickAction()
        assertEquals(0, writes.get())
        ui.capture("return-widgets")
    }

    @Test fun quickSettingsCannotTreatAStoredProgrammeAsCurrentAfterAnOutage() {
        val tileService = io.github.willzy12h.nocturne.platform.NightTileService()
        // A TileService is not a normal Service in Robolectric. Attach its context as in WidgetProgrammeUncertaintyTest.
        org.robolectric.util.ReflectionHelpers.callInstanceMethod<Void>(tileService, "attachBaseContext",
            org.robolectric.util.ReflectionHelpers.ClassParameter.from(android.content.Context::class.java, c.activity.application))
        tileService.onCreate()
        fun checkTile(label: Int, running: Boolean = false) {
            tileService.onStartListening()
            val tile = requireNotNull(tileService.qsTile)
            assertEquals(ui.s(label), tile.subtitle.toString())
            assertEquals(if (running) android.service.quicksettings.Tile.STATE_ACTIVE
                else android.service.quicksettings.Tile.STATE_INACTIVE, tile.state)
        }
        // The observation is synchronous and acquires no resources. GraphLifecycle owns the app.
        signal(1)
        checkTile(R.string.feature_running, true)
        c.runOnUiThread { link.state.value = LinkState.SEARCHING }
        checkTile(R.string.feature_unknown)
        c.runOnUiThread { link.state.value = LinkState.READY }
        signal(1, age = READING_RECENT_MS + 1)
        checkTile(R.string.feature_unknown)
        signal(1, source = other)
        checkTile(R.string.feature_unknown)
        signal(3, asStep = 2)
        checkTile(R.string.feature_unknown)
        signal(3)
        checkTile(R.string.tonight_planned_pause)
        signal(4)
        checkTile(R.string.feature_running, true)
        assertEquals(0, writes.get())
        assertEquals(active, ui.graph.repository.activeNight.value)
        c.runOnIdle { runBlocking { ui.graph.repository.setActiveNight(null) } }
        fun standby(source: String, age: Long) {
            c.runOnUiThread {
                val idle = requireNotNull(link.status.value).copy(mode = Mode.STANDBY, extra = null)
                link.status.value = idle
                link.sourcedStatus.value = SourcedStatus(source, idle, measuredAtElapsedMs = SystemClock.elapsedRealtime() - age)
            }
        }
        standby(other, 0)
        checkTile(R.string.feature_unknown)
        standby(target, READING_RECENT_MS)
        checkTile(R.string.feature_unknown)
        standby(target, 0)
        checkTile(R.string.feature_idle)
        assertEquals(0, writes.get())
    }

    @Test fun widgetHighlightsNeedAFreshMatchingModeAndAConfirmedPlan() {
        fun snapshot(link: WidgetLinkState = WidgetLinkState.AWAKE) = widgetReading(c.activity, active, link)
        assertNull(snapshot().step)
        signal(1)
        assertEquals(plan.steps[1].step.mode, snapshot().step)
        assertTrue(snapshot().step?.usesFan == true)
        assertNull(snapshot(WidgetLinkState.CONNECTING).fresh)
        signal(3)
        assertEquals(io.github.willzy12h.nocturne.core.protocol.Mode.WAIT, snapshot().step)
        assertFalse(requireNotNull(snapshot().step).usesFan)
        signal(3, asStep = 2)
        assertNull(snapshot().step)
        signal(1, age = READING_RECENT_MS + 1)
        assertNotNull(snapshot().last)
        assertNull(snapshot().fresh)
        assertNull(snapshot().step)
        signal(1, source = other)
        assertNull(snapshot().last)
        assertNull(snapshot().step)
        assertEquals(0, writes.get())
    }

    @Test fun selectionFramesKeepCurrentOutputAndStopInPlace() {
        signal(1)
        headline(R.string.lake_running)
        val anchors = listOf("night-bar","stage-select-2","stage-select-3","tonight-end-night")
        fun positions() = anchors.map { tag(it).getUnclippedBoundsInRoot() }
        val start = positions()
        val wake = ui.graph.repository.activeNight.value?.wakeAt
        c.mainClock.autoAdvance = false
        try {
            tag("stage-select-3").performTouchInput { click() }
            val zero = c.mainClock.currentTime
            // The tap schedules recomposition. Observe the first drawn frame, then frames 5 and 13.
            for ((name, frames) in listOf("first" to 1, "middle" to 4, "last" to 8)) {
                repeat(frames) { c.mainClock.advanceTimeByFrame() }
                ui.capture("select-" + name, advancePausedClock = false)
                println("Stage " + name + " at " + (c.mainClock.currentTime - zero) + " ms. " + positions())
                assertEquals(start, positions())
                tag("stage-select-3").assertIsSelected()
                tag("stage-select-2").assertIsNotSelected()
                headline(R.string.lake_running)
                assertEquals(wake,ui.graph.repository.activeNight.value?.wakeAt)
                assertEquals(0,writes.get())
            }
        } finally {
            c.mainClock.autoAdvance = true
        }
    }

    @Test fun polishReadout() {
        signal(1)
        headline(R.string.lake_running)
        ui.capture("proof-heat")
        val bar=tag("night-bar").getUnclippedBoundsInRoot()
        val key=tag("tonight-end-night").getUnclippedBoundsInRoot()
        val p=ui.graph.repository.profiles.value
        val w=ui.graph.repository.activeNight.value?.wakeAt
        tag("stage-select-3").assertIsDisplayed().performTouchInput { click() }
        ui.renderPendingFrames()
        c.waitForIdle()
        tag("stage-select-3").assertIsSelected()
        headline(R.string.lake_running)
        ui.capture("proof-heat-cool")
        assertEquals(bar,tag("night-bar").getUnclippedBoundsInRoot())
        assertEquals(key,tag("tonight-end-night").getUnclippedBoundsInRoot())
        tag("stage-select-4").performTouchInput { click() }
        ui.renderPendingFrames()
        c.waitForIdle()
        tag("stage-select-4").assertIsSelected()
        ui.capture("proof-heat-pause")
        tag("stage-select-4").performTouchInput { click() }
        ui.renderPendingFrames()
        c.waitForIdle()
        tag("tonight-end-night").performTouchInput { click() }
        ui.renderPendingFrames()
        ui.capture("proof-guard")
        c.onNode(isDialog()).assertExists()
        c.onNodeWithText(ui.s(R.string.guard_keep)).performClick()
        ui.renderPendingFrames()
        c.onNode(isDialog()).assertDoesNotExist()
        assertEquals(w,ui.graph.repository.activeNight.value?.wakeAt)
        assertEquals(p,ui.graph.repository.profiles.value)
        assertEquals(0,writes.get())
    }

    @Test fun currentPauseExpiredAndWrongRepliesAreDistinctOnTheSamePlan() {
        noConfirmation()
        ui.capture("waiting-first")
        val fixed = tag("night-bar").getUnclippedBoundsInRoot().top
        signal(1)
        headline(R.string.lake_running)
        ui.capture("confirmed-heat")
        signal(1, source = other)
        noConfirmation()
        signal(1, age = READING_RECENT_MS + 1)
        noConfirmation()
        ui.capture("stale")
        signal(3)
        assertEquals(Mode.WAIT, plan.steps[3].step.mode)
        headline(R.string.tonight_planned_pause)
        ui.capture("confirmed-pause")
        signal(3, asStep = 2)
        noConfirmation()
        signal(4)
        headline(R.string.lake_running)
        assertEquals(fixed, tag("night-bar").getUnclippedBoundsInRoot().top)
        c.runOnUiThread { link.state.value = LinkState.BLUETOOTH_OFF }
        headline(R.string.tonight_refresh_unavailable)
        ui.capture("offline")
    }

    @Test fun foregroundGraceCannotOutliveTheReportOrTurnAnotherUnitIntoProgress() {
        signal(1)
        headline(R.string.lake_running)
        val scenario = c.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        headline(R.string.lake_running)
        ui.capture("short-return")
        val resumed = requireNotNull(ui.model.tonightResume.value)
        assertTrue(resumed.afterReceipt > 0L)
        fun advanceBy(ms: Long) {
            // The freshness check samples Android elapsed time, while Compose controls the UI delay.
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
            c.mainClock.advanceTimeBy(ms)
            c.waitForIdle()
        }
        advanceBy(firstReportBudgetMs + 100)
        assertTrue(SystemClock.elapsedRealtime() - resumed.startedMs in firstReportBudgetMs until READING_RECENT_MS)
        headline(R.string.tonight_refresh_checking)
        advanceBy(READING_RECENT_MS)
        headline(R.string.tonight_refresh_unavailable)
        signal(1, source = other)
        noConfirmation()
        signal(1)
        headline(R.string.lake_running)
        assertEquals(active.wakeAt, ui.graph.repository.activeNight.value?.wakeAt)
        ui.capture("fresh-after-timeout")
    }

    @Test fun explicitlyFailedStartKeepsTheLinkSeparateAndDoesNotClaimThatItRan() {
        signal(1)
        val request = PendingChange("trial", ChangeKind.START, null, active.startedAt, active.endsAt)
        c.runOnUiThread { runBlocking { ui.graph.repository.setActiveNight(
            active.copy(pending = request, confidence = Confidence.FAILED)) } }
        headline(R.string.lake_start_failed)
        assertEquals(LinkState.READY, ui.model.linkState.value)
        ui.capture("start-failed")
    }
}
