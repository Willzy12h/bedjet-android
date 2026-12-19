package io.github.willzy12h.nocturne.ui

import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.night.StageFanChange
import io.github.willzy12h.nocturne.core.plan.Profile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Keep drag drafts separate from the last programme read back from the BedJet. */
internal class StageFanEdits(
    private val scope: CoroutineScope,
    private val save: (suspend () -> Unit) -> Unit,
    private val savePlanned: suspend (Profile, String?, String, Map<Int, Int>, Map<Int, Int>) -> Unit,
    private val send: (StageFanChange, (ActiveNight?) -> Unit) -> Unit,
) {
    private data class Planned(val profile: Profile, val device: String?, val signature: String, val values: Map<Int, Int>, val temperatures: Map<Int, Int>)
    private var planned: Planned? = null
    private var scheduledSave = false
    private val _targetDraft = MutableStateFlow<Pair<String, Map<Int, Int>>?>(null)
    val targetDraft = _targetDraft.asStateFlow()
    private val _plannedDraft = MutableStateFlow<Pair<String, Map<Int, Int>>?>(null)
    val plannedDraft = _plannedDraft.asStateFlow()
    private val _runningDraft = MutableStateFlow<StageFanChange?>(null)
    val runningDraft = _runningDraft.asStateFlow()

    fun planned(profile: Profile, target: String?, signature: String, index: Int, value: Int, temperature: Boolean = false) {
        synchronized(this) {
            val prior = planned?.takeIf { it.signature == signature }
            val fans = prior?.values.orEmpty()
            val targets = prior?.temperatures.orEmpty()
            planned = Planned(profile, target, signature, if (temperature) fans else fans + (index to value),
                if (temperature) targets + (index to value) else targets)
            if (temperature) _targetDraft.value = signature to
                (_targetDraft.value?.takeIf { it.first == signature }?.second.orEmpty() + (index to value))
            if (!temperature) _plannedDraft.value = signature to (_plannedDraft.value?.takeIf { it.first == signature }?.second.orEmpty() + (index to value))
            if (scheduledSave) return
            scheduledSave = true
        }
        save {
            yield() // Combine fan and target from one release without adding a timeout.
            val edit = synchronized(this) {
                scheduledSave = false
                planned.also { planned = null }
            }
            if (edit != null) try {
                savePlanned(edit.profile, edit.device, edit.signature, edit.values, edit.temperatures)
            } finally {
                synchronized(this) {
                    _plannedDraft.value = planned?.let { it.signature to it.values }
                    _targetDraft.value = planned?.let { it.signature to it.temperatures }
                }
            }
        }
    }

    internal data class Undo(val owner: String, val number: Int, val original: Pair<Int, Int>,
        val before: Pair<Int, Int>, val after: Pair<Int, Int>)
    private val _undo = MutableStateFlow<Undo?>(null)
    val undo = _undo.asStateFlow()
    fun rememberUndo(edit: Undo?) { _undo.value = edit }

    private var timer: Job? = null
    private var waiting: StageFanChange? = null
    private val _flight = MutableStateFlow<StageFanChange?>(null)
    val flight = _flight.asStateFlow()

    fun running(change: StageFanChange) {
        val sent = _flight.value
        if (sent != null && (sent.expected != change.expected || sent.activeIndex != change.activeIndex ||
                sent.deviceId != change.deviceId)) return
        val prior = waiting?.takeIf { it.expected == change.expected && it.activeIndex == change.activeIndex && it.deviceId == change.deviceId }
        waiting = change.copy(values = prior?.values.orEmpty() + change.values,
            temperatures = prior?.temperatures.orEmpty() + change.temperatures,
            changeQuiet = change.changeQuiet ?: prior?.changeQuiet)
        _runningDraft.value = change.copy(values = sent?.values.orEmpty() + waiting!!.values,
            temperatures = sent?.temperatures.orEmpty() + waiting!!.temperatures,
            changeQuiet = waiting!!.changeQuiet ?: sent?.changeQuiet)
        if (sent == null) schedule()
    }

    private fun schedule() {
        timer?.cancel()
        timer = scope.launch {
            yield() // Drain this UI event. Further gestures follow the verified revision.
            val batch = waiting ?: return@launch
            waiting = null
            _flight.value = batch
            send(batch) { updated ->
                val next = waiting
                waiting = null
                _flight.value = null
                _runningDraft.value = null
                // Adopt only this transaction's own verified successor. The hardware programme now starts
                // at the old active step; rewrite remaining indices against that suffix exactly once.
                if (next != null && updated != null && updated.recordId == batch.expected.nightId &&
                    updated.revision == batch.expected.revision + 1 && updated.confidence == Confidence.CONFIRMED &&
                    updated.deviceId == batch.deviceId && next.expected == batch.expected) {
                    waiting = next.copy(expected = updated.identity, activeIndex = 0,
                        values = next.values.mapKeys { (index, _) -> index - batch.activeIndex },
                        temperatures = next.temperatures.mapKeys { (index, _) -> index - batch.activeIndex })
                    _runningDraft.value = waiting
                    schedule()
                }
            }
        }
    }
}
