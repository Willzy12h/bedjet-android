package io.github.willzy12h.nocturne.widget

import android.content.Context
import android.os.Build
import io.github.willzy12h.nocturne.core.store.deviceId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.os.SystemClock
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.QuickDefaults
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.night.NightStatus
import io.github.willzy12h.nocturne.night.RuntimeState
import io.github.willzy12h.nocturne.ui.READING_RECENT_MS
import io.github.willzy12h.nocturne.ui.quickMatches
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** Only values used by the buttons or their captured commands. Never use this projection to admit a command. */
internal data class WidgetButtons(
    val profiles: List<Profile>, val settings: Settings, val active: ActiveNight?, val runtime: RuntimeState,
    val owner: NightStatus, val dark: Boolean, val link: WidgetLinkState, val mode: Mode?, val step: Mode?,
    val matchesPreset: Boolean, val tonight: String?,
)

/** Read times and room temperature belong to Quick Controls, never to Single Action. */
internal data class WidgetFrame(
    val buttons: WidgetButtons, val name: String, val mode: Mode?, val target: Int?, val fan: Int?,
    val phase: String, val wake: String, val claims: List<String>, val skipped: Set<String>, val napRevision: Long,
    val room: Int?, val read: String?,
) {
    fun onlyReadoutChanged(old: WidgetFrame) = copy(room = old.room, read = old.read) == old
}

internal fun widgetButtons(app: Context, active: ActiveNight? = app.graph.repository.activeNight.value,
    link: WidgetLinkState = widgetLink(app), reading: WidgetReading = widgetReading(app, active, link)): WidgetButtons {
    val graph = app.graph
    val repo = graph.repository
    val settings = repo.settings.value
    val fresh = reading.fresh
    // Match the same remaining-time threshold as the rendered preset, without observing a ticking countdown.
    val matches = active == null && fresh != null && fresh.mode in QuickDefaults.modes &&
        quickMatches(fresh, QuickDefaults.resolve(settings, fresh.mode))
    return WidgetButtons(repo.profiles.value, settings, active, repo.runtime.value, graph.actions.status.value,
        settings.isDarkTheme(graph.now(), false), link, fresh?.mode, reading.step, matches, repo.tonightsProfile()?.id)
}

internal fun widgetFrame(app: Context): WidgetFrame {
    val graph = app.graph
    val repo = graph.repository
    val active = repo.activeNight.value
    val link = widgetLink(app)
    val reading = widgetReading(app, active, link)
    val fresh = reading.fresh
    val report = reading.last
    val buttons = widgetButtons(app, active, link, reading)
    val facts = WidgetLink.facts(app)
    val read = when (link) {
        WidgetLinkState.AWAKE -> widgetReadAge(app, long = false)
        WidgetLinkState.CONNECTING -> null
        WidgetLinkState.MISSING -> widgetClock(app, facts.failedAtMs)
        WidgetLinkState.ASLEEP -> facts.lastReadMs.takeIf { it > 0 }?.let { widgetClock(app, it) }
    }
    val schedule = repo.automation.value
    // A dormant fan setting and target never appear in Standby. Retain the fan step whenever a
    // button can capture it, including the edges where just one direction is enabled.
    val target = report?.takeUnless { it.mode == Mode.STANDBY }?.targetTemperature
    val fan = fresh?.takeIf { it.isRunning && it.mode.usesFan && active?.trackingManual != false }?.fanStep
    return WidgetFrame(buttons, widgetBedJetName(app, buttons.settings), report?.mode, target, fan,
        widgetPhase(app, active), widgetWake(app, active, buttons.runtime), schedule.claims, schedule.skippedStarts,
        graph.napRevision.value, report?.ambientTemperature, read)
}

/** One app-driven observer for all placements. It never opens Bluetooth or keeps the process alive. */
object WidgetUpdater {
    private val started = AtomicBoolean(false)

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        val graph = app.graph
        graph.scope.launch {
            graph.widgetPush.placementChanged()
            if (Build.VERSION.SDK_INT >= 36) launch {
                combine(graph.widgetPush.pins, graph.repository.settings) { pins, settings ->
                    pins.placed to settings.deviceId().takeUnless { settings.demoMode }
                }.distinctUntilChanged().collect {
                    withContext(Dispatchers.IO) { WidgetPresence.sync(app) }
                }
            }
            graph.widgetPush.pins.collectLatest { pins ->
                if (pins.placed) observeUpdates(app, includeControls = pins.controls) { graph.widgetPush.send() }
            }
        }
    }

    /** Shared by the process observer and a background-only regression with a captured redraw. */
    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    internal suspend fun observeUpdates(app: Context, includeControls: Boolean = true, redraw: suspend () -> Unit) {
        val graph = app.graph
        val repo = graph.repository
        val linkEvents = repo.settings.map { graph.link }.distinctUntilChanged().flatMapLatest { link ->
            merge(link.state.map { Unit }, link.sourcedStatus.transformLatest { report ->
                emit(Unit)
                // A live highlight has a finite lifetime even when a connection silently stops reporting.
                // A new report cancels this deadline. It never requests another reading.
                val measured = report?.measuredAtElapsedMs ?: return@transformLatest
                val age = SystemClock.elapsedRealtime() - measured
                if (age in 0 until READING_RECENT_MS && !repo.settings.value.demoMode) {
                    delay(READING_RECENT_MS - age)
                    emit(Unit)
                }
            })
        }
        // These are the finite deadlines of the tracked plan, not an unconditional minute poll.
        // Ending/changing the night cancels its old deadlines through flatMapLatest.
        val boundaries = combine(repo.activeNight, repo.profiles) { active, profiles -> active to profiles }
            .flatMapLatest { (active, profiles) -> flow {
                emit(Unit)
                if (active?.confidence != io.github.willzy12h.nocturne.core.night.Confidence.CONFIRMED || active.pending != null) return@flow
                val times = buildList {
                    active.activePlan(profiles.firstOrNull { it.id == active.profileId })?.steps?.forEach { add(it.startsAt); add(it.endsAt) }
                    add(java.time.ZonedDateTime.parse(active.wakeAt))
                    add(java.time.ZonedDateTime.parse(active.endsAt))
                }.distinct().filter { it.isAfter(graph.now()) }.sorted()
                for (at in times) {
                    delay(java.time.Duration.between(graph.now(), at).toMillis().coerceAtLeast(0))
                    emit(Unit)
                }
            } }
        // The automation journal also records every observation with second precision. Only changes to
        // scheduling are shown here. Real readings come from the selected link, not the automation log.
        // A single-action tile needs no subscription to the readout clock, scheduled text or nap summary.
        val controls = if (includeControls) merge(
            repo.automation.map { it.claims to it.skippedStarts }.distinctUntilChanged(),
            graph.statusReadAt.map { it?.withSecond(0)?.withNano(0) }.distinctUntilChanged(),
            graph.napRevision,
        ) else emptyFlow()
        merge(repo.settings, repo.runtime, graph.actions.status, controls, boundaries, linkEvents, WidgetLink.changes)
            .map { if (includeControls) widgetFrame(app) else widgetButtons(app) }
            .distinctUntilChanged()
            // Collapse bursts and slider drags. The publisher compares against its last successful
            // delivery, including direct updates that may have interleaved with the observer.
            .debounce(500)
            .collect { redraw() }
    }
}
