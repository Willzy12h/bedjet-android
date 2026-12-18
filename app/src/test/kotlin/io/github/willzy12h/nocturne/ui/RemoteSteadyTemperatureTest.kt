package io.github.willzy12h.nocturne.ui

import android.Manifest
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.willzy12h.nocturne.App
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.GraphLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.*
import io.github.willzy12h.nocturne.core.protocol.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/**
 * In Dry a real BedJet reports its lowest temperature moving with the room, 24.5 °C one second and 25 °C the next.
 * The bar's position stays fixed. Both endpoints and TalkBack follow the actual permitted interval.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class RemoteSteadyTemperatureTest {
    /** Dry at 29 °C, 10 minutes left of a run the BedJet allows up to 11 h 59 min, lowest [min] and highest 31 °C. */
    private fun dry(min: Int) = ByteArray(30).also {
        it[1] = 0x56; it[3] = 1; it[5] = 10; it[7] = 50; it[8] = 58
        it[9] = Mode.DRY.code.toByte(); it[10] = 7; it[11] = 11; it[12] = 59
        it[13] = min.toByte(); it[14] = 62; it[17] = 45
    }
    private val sent = mutableListOf<ByteArray>()
    private val link = object : BedJetLink {
        override val state = MutableStateFlow(LinkState.READY)
        override val status = MutableStateFlow<DeviceStatus?>(Codec.parseStatus(dry(49)))
        override suspend fun connect() = Unit
        override suspend fun disconnect() = Unit
        override suspend fun send(command: ByteArray) { sent += command }
        override suspend fun query(request: Int) = ByteArray(0)
        fun receive(bytes: ByteArray) { Codec.parseStatus(bytes)?.let { status.value = it } }
    }
    private val graphs = GraphLifecycle()
    private val compose = createAndroidComposeRule<MainActivity>()
    private val fixture = TestRule { base, _ -> object : org.junit.runners.model.Statement() {
        override fun evaluate() {
            val app = RuntimeEnvironment.getApplication() as App
            shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)
            val graph = graphs.fresh { Graph(app, link) }
            ReflectionHelpers.setField(app, "graph", graph)
            graph.clock = Clock.fixed(Instant.parse("2026-10-27T22:30:00Z"), ZoneOffset.UTC)
            runBlocking { graph.repository.updateSettings { it.copy(demoMode = true, simpleView = false) } }
            base.evaluate()
        }
    } }
    @get:Rule val rules = RuleChain.outerRule(graphs).around(fixture).around(compose)
    private fun s(id: Int, vararg args: Any) = compose.activity.getString(id, *args)
    private fun temp(halves: Int) = Format.temp(halves, false, Format.Words { id, args -> s(id, *args) })

    private fun layout(): List<Pair<String, Rect>> =
        (listOf("temperature-tick-0", "temperature-tick-1", "temperature-tick-2").map { tag ->
            val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
            node.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString() to node.boundsInRoot
        } + compose.onNodeWithContentDescription(s(R.string.slider_temp)).fetchSemanticsNode().let { "slider" to it.boundsInRoot })

    @Test fun theBarStaysPutAndCoversTheLiveRangeWhileTheLowestTemperatureFlips() {
        compose.openRemote()
        val bar = compose.onNodeWithContentDescription(s(R.string.slider_temp)).performScrollTo()
        compose.waitForIdle()
        val initial = layout()
        assertEquals(listOf(temp(49), temp(55), temp(62)), initial.take(3).map { it.first })
        repeat(6) { flip ->
            val low = if (flip % 2 == 0) 50 else 49
            compose.runOnIdle { link.receive(dry(low)) }
            compose.waitForIdle()
            val shown = layout()
            assertEquals(listOf(temp(low), temp((low + 62) / 2), temp(62)), shown.take(3).map { it.first })
            assertEquals("Report ${flip + 1} moved the temperature bar", initial.last(), shown.last())
            assertEquals(initial.take(3).map { it.second.top }, shown.take(3).map { it.second.top })
            val info = bar.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo]
            assertEquals(low.toFloat()..62f, info.range)
            assertEquals(58f, info.current, 0f)
        }
    }

    @Test fun aLimitChangeDuringADragCancelsItWithoutSendingASubstituteValue() {
        compose.openRemote()
        val slider = compose.onNodeWithContentDescription(s(R.string.slider_temp)).performScrollTo()
        val before = sent.size
        slider.performTouchInput { down(center); moveTo(centerLeft, delayMillis = 120) }
        compose.waitForIdle()
        compose.runOnIdle { link.receive(dry(50)) }
        compose.waitForIdle()
        slider.performTouchInput { up() }
        compose.waitForIdle()
        compose.onNodeWithText(s(R.string.remote_limits_changed)).assertExists()
        assertEquals(before, sent.size)
        assertEquals(50f..62f, slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].range)
    }

    @Test fun runForOffersTheMaximumAndTheStatusSaysWhenTheRunEnds() {
        compose.openRemote()
        compose.onNodeWithTag("remote-timer").performScrollTo().assertIsEnabled().performClick()
        compose.onNodeWithTag("remote-run-max").performScrollTo()
            .assertTextEquals(s(R.string.remote_run_max, Format.duration(719, Format.Words { id, args -> s(id, *args) })))
        compose.onNodeWithTag("timer-cancel").performScrollTo().performClick()
        compose.onNodeWithTag("header-readings").performClick()
        compose.onNodeWithTag("remote-details-status").assertTextContains("until 22:40", substring = true)
    }
}
