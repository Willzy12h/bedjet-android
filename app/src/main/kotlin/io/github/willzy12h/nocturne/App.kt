package io.github.willzy12h.nocturne

import android.app.Activity
import io.github.willzy12h.nocturne.diagnostics.BluetoothTrace
import io.github.willzy12h.nocturne.diagnostics.RadioEvent
import android.app.Application
import android.os.Bundle
import android.content.Context
import io.github.willzy12h.nocturne.ble.AndroidBedJetLink
import io.github.willzy12h.nocturne.core.link.BedJetController
import io.github.willzy12h.nocturne.core.link.BedJetLink
import io.github.willzy12h.nocturne.core.link.DemoBedJet
import io.github.willzy12h.nocturne.core.night.NightRunner
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.data.Repository
import io.github.willzy12h.nocturne.night.LinkSessions
import io.github.willzy12h.nocturne.night.NightActions
import io.github.willzy12h.nocturne.notify.Notifications
import io.github.willzy12h.nocturne.widget.WidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.*
import java.time.Clock
import java.time.ZonedDateTime

class App : Application() {
    lateinit var graph: Graph
        private set

    // Count visible windows, including setup and widget confirmation. No polling, lifecycle timer
    // or retained activities. Overlapping screens keep the app in the foreground until both leave.
    @Volatile private var started = 0
    internal val visible get() = started > 0

    private val screens = object : ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            started++
            if (started == 1) {
                graph.bluetoothTrace.state()
                graph.bluetoothTrace.event(RadioEvent.VISIBLE)
            }
        }
        override fun onActivityStopped(activity: Activity) {
            if (started == 0) return
            started--
            if (!visible && !activity.isChangingConfigurations) {
                graph.activityMeter.checkpoint(leaving = true)
                graph.bluetoothTrace.event(RadioEvent.HIDDEN, checkpoint = true)
            }
        }
        override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    }

    override fun onCreate() {
        super.onCreate()
        io.github.willzy12h.nocturne.data.CrashLog.install(filesDir, BuildConfig.VERSION_NAME)
        io.github.willzy12h.nocturne.ui.Format.followPhoneClock(this)
        graph = Graph(this)
        registerActivityLifecycleCallbacks(screens)
        Notifications.createChannels(this)
        graph.startRuntime()
    }
}

val Context.graph: Graph get() = (applicationContext as App).graph

/** The app's shared objects. One per process. */
class Graph(val context: Context, private val linkOverride: BedJetLink? = null,
    repositoryFactory: ((CoroutineScope, () -> ZonedDateTime) -> Repository)? = null) {
    /** Every "now" in the app comes from here, so tests and screenshots can fix the time. */
    @Volatile var clock: Clock = object : Clock() {
        override fun getZone() = java.time.ZoneId.systemDefault()
        override fun withZone(zone: java.time.ZoneId): Clock = Clock.system(zone)
        override fun instant(): java.time.Instant = java.time.Instant.now()
    }
    fun now(): ZonedDateTime = ZonedDateTime.now(clock)

    // Android owns the persisted job. This signal invalidates only its visible summaries.
    internal val napRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)

    val bugTrace = io.github.willzy12h.nocturne.core.store.BugTrace(android.os.SystemClock::elapsedRealtime)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val activityMeter = io.github.willzy12h.nocturne.diagnostics.ActivityMeter(context, scope,
        isVisible = { (context.applicationContext as? App)?.visible == true })
    internal val bluetoothTrace = BluetoothTrace(context, scope) { (context.applicationContext as? App)?.visible == true }
    private var traceExpiry: Job? = null

    fun startBugTrace() {
        bugTrace.start()
        scheduleTraceExpiry()
    }

    fun stopBugTrace() {
        bugTrace.stop()
        scheduleTraceExpiry()
    }

    fun deleteBugTrace() {
        traceExpiry?.cancel()
        traceExpiry = null
        bugTrace.delete()
    }

    private fun scheduleTraceExpiry() {
        traceExpiry?.cancel()
        traceExpiry = scope.launch {
            bugTrace.remainingMillis()?.let { delay(it + 1) }
            bugTrace.remainingMillis()?.let { delay(it + 1) }
            bugTrace.state()
        }
    }
    val repository = repositoryFactory?.invoke(scope) { now() } ?: Repository(context, scope) { now() }
    val bleLink by lazy {
        AndroidBedJetLink(context) { repository.settings.value.deviceId() }.also { it.traceTo(bluetoothTrace) }
    }
    private var demoTicker: Job? = null
    @Volatile private var demoLinkHolder = newDemoLink()
    private val demoLink: DemoBedJet get() = demoLinkHolder.value
    private fun newDemoLink(): Lazy<DemoBedJet> = lazy {
        DemoBedJet(now = { now() }).also { demo ->
            demoTicker = scope.launch {
                combine(sessions.statusDemand, repository.settings.map { it.demoMode }.distinctUntilChanged(),
                    repository.activeNight.map { it != null }.distinctUntilChanged(),
                    demo.status.map { it?.let { status -> status.isRunning || (status.extra?.programStep ?: 0) > 0 } == true }
                        .distinctUntilChanged()) { shownOrOwned, enabled, night, programme ->
                    enabled && (shownOrOwned || night || programme)
                }.distinctUntilChanged().collectLatest { needed ->
                    if (needed) {
                        demo.tick()
                        while (true) { delay(1_000); demo.tick() }
                    }
                }
            }
        }
    }

    /** Called under command ownership after disconnecting the outgoing simulator. */
    internal fun resetDemoSession() {
        demoTicker?.cancel()
        demoTicker = null
        demoLinkHolder = newDemoLink()
    }

    /** The real BedJet, or the simulated one when demo mode is on. */
    val link: BedJetLink get() = linkOverride ?: if (repository.settings.value.demoMode) demoLink else bleLink
    val sessions = LinkSessions(this)
    val actions = NightActions(this)
    val platform = io.github.willzy12h.nocturne.platform.PlatformRuntime(this)
    /** Bursts of the same system broadcast share these runs instead of queueing one each (see Coalescer). */
    val repairs = io.github.willzy12h.nocturne.platform.Coalescer()
    val alarmChanges = io.github.willzy12h.nocturne.platform.Coalescer()
    val widgetRedraws = io.github.willzy12h.nocturne.platform.Coalescer()
    internal val widgetPush = io.github.willzy12h.nocturne.widget.WidgetPush(context)
    /** When the chosen BedJet last reported in this process, for the widget’s dated reading. */
    val statusReadAt = MutableStateFlow<ZonedDateTime?>(null)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun startRuntime() {
        // The application does not expose a first screen or start side effects until this durable boundary passes.
        // Kept synchronous on purpose: a receiver or widget woken at 3 a.m. must never act on half-loaded settings or a
        // night that hasn't been read yet. The load is a few small files, so the wait is short.
        if (!runBlocking(Dispatchers.IO) {
                runCatching { bluetoothTrace.restore() }
                repository.migrateLegacyDemoSelection()
            }) return
        platform.start()
        // A waiting widget tap belonged to the previous process. A cold start must neither replay it
        // nor keep showing a connection attempt that cannot finish here.
        runCatching { io.github.willzy12h.nocturne.widget.WidgetLink.stopConnecting(context) }
        // A force stop since the last start leaves the widget asleep until Nocturne is opened.
        runCatching { io.github.willzy12h.nocturne.widget.WidgetLink.checkForceStop(context) }
        WidgetUpdater.start(context)
        scope.launch { actions.initialise() }
        scope.launch {
            // A pending wake-up change re-posts the quiet status too, so it never says "Waking at" while Tonight says pending.
            combine(repository.settingsPublication, repository.activeNight,
                repository.runtime.map { it.retime != null || it.alarmInbox != null }.distinctUntilChanged()) { _, _, _ -> Unit }.collect {
                actions.refreshQuietNotification()
            }
        }
        scope.launch { Notifications.observeWakeResume(context) }
        scope.launch {
            repository.settings.map { it.allowLockedOff }.distinctUntilChanged().collect { allow ->
                Notifications.refreshWakePrivacy(context, allow)
            }
        }
        scope.launch {
            repository.settings.map { it.deviceId() }.distinctUntilChanged().flatMapLatest { target ->
                statusReadAt.value = null // The previous BedJet’s timestamp cannot wake this one.
                link.sourcedStatus.map { target to it }
            }.collect { (target, report) ->
                // A report from a session still on the previous BedJet says nothing about the chosen one.
                if (report != null && report.isFrom(target)) {
                    statusReadAt.value = now()
                    // The widget is awake once the chosen BedJet reports, whoever connected.
                    io.github.willzy12h.nocturne.widget.WidgetLink.markRead(context)
                    actions.observeStatus(report, target, now())
                    platform.observe(report.status, target)
                }
            }
        }
    }

    fun controller() = BedJetController(link) { now() }
    fun runner() = NightRunner(controller()) { now() }
}
