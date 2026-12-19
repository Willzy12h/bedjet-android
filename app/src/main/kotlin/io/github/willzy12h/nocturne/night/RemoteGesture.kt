package io.github.willzy12h.nocturne.night

import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.ProgramStep
import io.github.willzy12h.nocturne.core.store.deviceId

/** Snapshot the live controls, not the changing air/room sensors. A replacement connection,
 * programme, timer restart, mode switch or independently adjusted control voids a held drag. */
internal data class RemoteGesture(
    val device: String,
    val session: Any,
    val generation: Long,
    val report: DeviceStatus,
    val at: Long,
) {
    fun matches(current: DeviceStatus, elapsed: Long): Boolean {
        if (elapsed < 0 || !current.isRunning || current.mode != report.mode ||
            current.fanStep != report.fanStep || current.targetTemperature != report.targetTemperature ||
            current.minTemperature != report.minTemperature || current.maxTemperature != report.maxTemperature ||
            current.extra?.programStep != report.extra?.programStep) return false
        val left = report.remainingSeconds
        if (left <= 0) return current.remainingSeconds == left
        // A short gesture can cross a packet boundary. Never adopt a timer extension.
        return current.remainingSeconds in maxOf(1L, left - elapsed / 1000L - 5)..left.toLong()
    }

    fun valid(graph: Graph): Boolean {
        val selection = graph.repository.settings.value
        if (selection.deviceId() != device || session !== graph.link.readySession ||
            generation != graph.repository.runtime.value.generation || graph.sessions.released.value) return false
        val live = graph.link.latestSourcedStatus()?.takeIf { it.isFrom(device) } ?: return false
        if (!selection.demoMode && live.measuredAtElapsedMs?.let {
                android.os.SystemClock.elapsedRealtime() - it in 0 until 10_000L
            } != true) return false
        return matches(live.status, graph.actions.elapsedMs() - at)
    }

    companion object {
        fun begin(graph: Graph, device: String, report: DeviceStatus): RemoteGesture? {
            val session = graph.link.readySession ?: return null
            return RemoteGesture(device, session, graph.repository.runtime.value.generation, report,
                graph.actions.elapsedMs()).takeIf { it.valid(graph) }
        }
    }
}

/** An offer is always between the requested level and the current one. Never silently
 * shorten a timer or move a slider farther than requested just to make Heat fit. */
internal fun DeviceStatus.nearestHeatSetting(wanted: Int, temperature: Boolean): Int? {
    val current = if (temperature) targetTemperature else fanStep
    val range = if (temperature) maxOf(minTemperature, mode.temperatureRange.first)..minOf(maxTemperature, mode.temperatureRange.last)
        else 0..19
    if (mode != Mode.HEAT || wanted !in range || current !in range || remainingSeconds <= 0) return null
    val candidates = if (wanted > current) wanted downTo current else wanted..current
    return candidates.firstOrNull { value ->
        ProgramStep.longestMinutes(mode, if (temperature) value else targetTemperature,
            if (temperature) fanStep else value) * 60 >= remainingSeconds
    }
}
