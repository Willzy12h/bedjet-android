package io.github.willzy12h.nocturne.ui

import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.night.NightIdentity
import io.github.willzy12h.nocturne.core.night.StageFanChange
import io.github.willzy12h.nocturne.core.plan.Presets
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StageFanEditsTest {
    @Test fun dragRegistersASaveImmediatelyAndCombinesTheLatestValueOfEachStep() = runTest {
        var job: (suspend () -> Unit)? = null
        val saves = mutableListOf<Map<Int, Int>>()
        val editor = StageFanEdits(this, { assertNull(job); job = it }, { _, _, _, values -> saves += values }, { _, _ -> error("hardware") })
        editor.planned(Presets.springAutumn, "demo", "profile", 1, 30)
        editor.planned(Presets.springAutumn, "demo", "profile", 1, 55)
        editor.planned(Presets.springAutumn, "demo", "profile", 3, 0)
        assertNotNull(job)
        job!!.invoke()
        assertEquals(listOf(mapOf(1 to 55, 3 to 0)), saves)
    }

    @Test fun oneOwnerCoalescesInFlightChangesAndDropsThemIfTheProgrammeChanges() = runTest {
        val calls = mutableListOf<StageFanChange>()
        lateinit var finished: (ActiveNight?) -> Unit
        val editor = StageFanEdits(this, {}, { _, _, _, _ -> }, { change, callback -> calls += change; finished = callback })
        val request = StageFanChange(NightIdentity("n", 3), "demo", 2, mapOf(3 to 40))
        editor.running(request)
        editor.running(request.copy(values = mapOf(2 to 0)))
        advanceUntilIdle()
        assertEquals(listOf(mapOf(3 to 40, 2 to 0)), calls.map { it.values })
        editor.running(request.copy(values = mapOf(4 to 75)))
        editor.running(request.copy(values = mapOf(4 to 80)))
        advanceUntilIdle()
        assertEquals(1, calls.size)
        val confirmed = ActiveNight("n", "p", "", "", false, 2, "", "", "demo", revision = 4, confidence = Confidence.CONFIRMED)
        finished(confirmed)
        advanceUntilIdle()
        assertEquals(request.copy(expected = confirmed.identity, activeIndex = 0, values = mapOf(2 to 80)), calls.last())
        editor.running(calls.last().copy(values = mapOf(1 to 5)))
        finished(null)
        advanceUntilIdle()
        assertEquals(2, calls.size)
        assertNull(editor.runningDraft.value)
    }
}
