package io.github.willzy12h.nocturne.night

import io.github.willzy12h.nocturne.operationIntent
import android.app.AlarmManager
import android.content.Intent
import android.os.PowerManager
import android.os.Looper
import io.github.willzy12h.nocturne.App
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.GraphLifecycle
import io.github.willzy12h.nocturne.core.link.LinkState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** P5 verification: a programme runs on the BedJet; its tracking is not an indefinite BLE holder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TrackedNightForegroundConnectionTest {
    @get:Rule val graphs = GraphLifecycle()

    @Test fun aTrackedProgrammeNeitherExtendsGraceNorChangesItsWakeAndEndWhenGraceExpires() =
        verifyRelease(lockDuringGrace = false)

    @Test fun lockingDuringGraceReleasesNowAndUnlockCannotReconnectAHiddenApp() =
        verifyRelease(lockDuringGrace = true)

    private fun verifyRelease(lockDuringGrace: Boolean) = runBlocking {
        val app = RuntimeEnvironment.getApplication() as App
        val graph = graphs.fresh { Graph(app) }
        ReflectionHelpers.setField(app, "graph", graph)
        graph.clock = Clock.fixed(Instant.parse("2026-10-26T22:30:00Z"), ZoneOffset.UTC)
        graph.repository.updateSettings { it.copy(demoMode = true) }
        graph.sessions.holdForScreen(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(OutcomeKind.CONFIRMED,
            graph.actions.execute(graph.actions.capture(NightActions.Command.START_NIGHT)).kind)
        shadowOf(Looper.getMainLooper()).idle()
        val night = graph.repository.activeNight.value!!
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
        fun scheduled() = alarms.scheduledAlarms.map {
            shadowOf(it.operationIntent).savedIntent.action to it.triggerAtMs
        }.toSet()
        val before = scheduled()
        assertTrue(before.any { it.first == NightAlarms.ACTION_WAKE_UP })
        assertTrue(before.any { it.first == NightAlarms.ACTION_NIGHT_END })
        graph.sessions.holdForScreen(false)
        shadowOf(Looper.getMainLooper()).idle()
        if (lockDuringGrace) {
            val power = shadowOf(app.getSystemService(PowerManager::class.java))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
            assertEquals(LinkState.READY, graph.link.state.value)
            try {
                power.turnScreenOn(false)
                app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(LinkState.SEARCHING, graph.link.state.value)
            } finally { power.turnScreenOn(true) }
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
            shadowOf(Looper.getMainLooper()).idle()
        } else {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(29_999))
            assertEquals(LinkState.READY, graph.link.state.value)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1))
        }
        assertEquals(LinkState.SEARCHING, graph.link.state.value)
        assertEquals(night, graph.repository.activeNight.value)
        assertEquals(before, scheduled())
        assertFalse(graph.sessions.hasStatusDemand)
    }
}
