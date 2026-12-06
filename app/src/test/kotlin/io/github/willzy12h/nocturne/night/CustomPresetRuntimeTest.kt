package io.github.willzy12h.nocturne.night

import io.github.willzy12h.nocturne.*
import io.github.willzy12h.nocturne.core.link.*
import io.github.willzy12h.nocturne.core.plan.QuickPreset
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomPresetRuntimeTest {
    @get:Rule val graphs = GraphLifecycle()
    private val app = RuntimeEnvironment.getApplication() as App
    private val preset = QuickPreset("quiet", "Turbo, rest and cool",
        listOf(Mode.TURBO, Mode.WAIT, Mode.COOL).map(QuickPreset.Companion::defaultStep))
    private lateinit var graph: Graph

    @Before fun setup() = runBlocking {
        val demo = DemoBedJet { graph.now() }
        graph = graphs.fresh { Graph(app, demo) }
        org.robolectric.util.ReflectionHelpers.setField(app, "graph", graph)
        graph.clock = Clock.fixed(Instant.parse("2026-12-05T22:30:00Z"), ZoneOffset.UTC)
        graph.repository.updateSettings { it.copy(demoMode = true, customPresets = listOf(preset)) }
        graph.link.connect()
    }

    private fun capture() = graph.actions.captureQuickPreset(preset, graph.link.latestSourcedStatus()?.status)

    @Test fun acceptedPresetUploadsOrderedStepsAndRelaunchPreservesOwner() = runBlocking {
        val request = capture()
        assertFalse(request.requiresReview)
        val outcome = graph.actions.startQuickPreset(request)
        assertEquals(outcome.message, OutcomeKind.CONFIRMED, outcome.kind)
        val night = graph.repository.activeNight.value!!
        assertTrue(night.isQuickPreset)
        assertFalse(night.isNap)
        assertEquals(preset.plan(graph.now()).programSteps, graph.controller().programSteps(request.slot))
        val replacement = capture()
        assertTrue(replacement.requiresReview)
        assertEquals(OutcomeKind.CONFIRMATION_REQUIRED, graph.actions.startQuickPreset(replacement).kind)
        graph = graphs.fresh { Graph(app) }
        assertEquals(preset, graph.repository.settings.value.customPresets.single())
        assertEquals(night, graph.repository.activeNight.value)
        assertTrue(graph.repository.history.value.single().isQuickPreset)
    }

    @Test fun rejectsChangedSlotPresetAndProgrammeEvenWhenPreviouslyConfirmed() = runBlocking {
        val initial = capture()
        val start = initial.copy(request = initial.request.copy(replacementConfirmed = true))
        graph.repository.updateSettings { it.copy(workingSlot = (it.workingSlot + 1) % 3) }
        assertEquals(OutcomeKind.STALE, graph.actions.startQuickPreset(start).kind)
        graph.repository.updateSettings { it.copy(workingSlot = initial.slot, customPresets = listOf(preset.copy(name = "Edited"))) }
        assertEquals(OutcomeKind.STALE, graph.actions.startQuickPreset(start).kind)
        val latest = initial.report!!
        val pause = latest.status.copy(mode = Mode.STANDBY, extra = latest.status.extra!!.copy(programStep = 2))
        val paused = initial.copy(report = latest.copy(status = pause))
        assertTrue(paused.requiresReview)
        assertFalse(paused.sameRun(latest))
        assertNull(graph.repository.activeNight.value)
    }

    @Test fun napReplacementNeedsItsCapturedIdentityAndConfirmation() = runBlocking {
        val nap = graph.actions.captureNap(null)
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.startNap(nap).kind)
        val replacement = capture()
        assertTrue(replacement.requiresReview)
        assertEquals(OutcomeKind.CONFIRMATION_REQUIRED, graph.actions.startQuickPreset(replacement).kind)
        assertTrue(graph.repository.activeNight.value!!.isNap)
        val accepted = replacement.copy(request = replacement.request.copy(replacementConfirmed = true))
        assertEquals(OutcomeKind.CONFIRMED, graph.actions.startQuickPreset(accepted).kind)
        assertTrue(graph.repository.activeNight.value!!.isQuickPreset)
        assertEquals(OutcomeKind.STALE, graph.actions.startQuickPreset(accepted).kind)
    }
}
