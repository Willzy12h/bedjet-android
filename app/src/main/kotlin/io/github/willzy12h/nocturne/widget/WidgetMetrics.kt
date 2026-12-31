package io.github.willzy12h.nocturne.widget

import android.content.Context
import io.github.willzy12h.nocturne.diagnostics.ActivityField
import io.github.willzy12h.nocturne.diagnostics.ActivityFilter
import io.github.willzy12h.nocturne.diagnostics.ActivityField.*
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.night.WidgetRead

/** These cumulative widget counts and the 24-hour view share one batched counter store. */
internal object WidgetMetrics {
    internal data class Counts(
        val since: Long, val pushes: Long, val idle: Long, val idleScreenOff: Long, val android: Long,
        val scheduled: Long, val nearby: Long, val answered: Long,
    )

    fun snapshot(context: Context): Counts {
        val (since, totals) = context.graph.activityMeter.widgetTotals()
        return Counts(since, totals[PUSH], totals[IDLE], totals[DARK], totals[HOST],
            totals[SCHEDULED], totals[NEARBY], totals[REPLY])
    }

    fun reset(context: Context) = context.graph.activityMeter.reset(dayOnly = false)

    /** One reason per placement handed to Glance. No packet, device identity or command data. */
    fun pushed(context: Context, count: Int, automatic: Boolean, reason: ActivityField = if (automatic) STATUS else TAP,
        at: ActivityFilter = context.graph.activityMeter.visibility()) {
        if (count <= 0) return
        val idle = automatic && context.graph.repository.activeNight.value == null && !context.graph.sessions.hasStatusDemand
        context.graph.activityMeter.record(PUSH, count, reason, IDLE.takeIf { idle },
            DARK.takeIf { idle && !WidgetRefresh.interactive(context) }, at = at)
    }

    fun requestedByAndroid(context: Context, count: Int) = context.graph.activityMeter.record(HOST, count)

    fun checked(context: Context, result: WidgetRead, nearby: Boolean,
        at: ActivityFilter = context.graph.activityMeter.visibility()) {
        if (result != WidgetRead.STEPPED_ASIDE)
            context.graph.activityMeter.record(if (nearby) NEARBY else SCHEDULED, 1, REPLY.takeIf { result == WidgetRead.READ }, at = at)
    }
}
