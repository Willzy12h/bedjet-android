package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.App
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.LinkState
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.night.ChangeKind
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import java.io.File
import kotlin.math.abs

private enum class CaptureScene { IDLE, CONFIRMED, LOST_ORIGINALS }

@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
private annotation class CaptureSeed(val value: CaptureScene)

/** Normal-size top views of every tab, plus independent evidence for the two retained layout fixes. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NormalSizeLayoutCaptureTest(look: FixtureLook) {
    private val ui = LargeTextActivityFixture(look, widthDp = 411, fontScale = 1f, beforeLaunch = ::seedCapture)
    private val views = CaptureViews(ui)
    @get:Rule val rules: TestRule = ui.rules

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = FixtureLook.entries.map { arrayOf<Any>(it) }
    }

    @Test @CaptureSeed(CaptureScene.IDLE)
    fun normalIdleTonightAndFourTabs() = views.idleTonight(allTabs = true)

    @Test @CaptureSeed(CaptureScene.CONFIRMED)
    fun normalConfirmedTonight() = views.confirmedTonight()

    @Test @CaptureSeed(CaptureScene.LOST_ORIGINALS)
    fun normalAcceptLossDialog() = views.acceptLossDialog()
}

/** Separate method names keep both viewports' captures distinct under a single SCREENSHOT_TAG. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargeTextLayoutCaptureTest(look: FixtureLook) {
    private val ui = LargeTextActivityFixture(look, beforeLaunch = ::seedCapture)
    private val views = CaptureViews(ui)
    @get:Rule val rules: TestRule = ui.rules

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = FixtureLook.entries.map { arrayOf<Any>(it) }
    }

    @Test @CaptureSeed(CaptureScene.IDLE)
    fun largeTextIdleTonight() = views.idleTonight(allTabs = true)

    @Test @CaptureSeed(CaptureScene.CONFIRMED)
    fun largeTextConfirmedTonight() = views.confirmedTonight()

    @Test @CaptureSeed(CaptureScene.LOST_ORIGINALS)
    fun largeTextAcceptLossDialog() = views.acceptLossDialog()
}

private fun seedCapture(ui: LargeTextActivityFixture, description: Description) {
    // Skip before Activity launch, while retaining GraphLifecycle cleanup of the app's background work.
    assumeTrue("Set SCREENSHOT_TAG to collect native U06 capture evidence",
        !System.getenv("SCREENSHOT_TAG").isNullOrBlank())
    when (requireNotNull(description.getAnnotation(CaptureSeed::class.java)).value) {
        CaptureScene.IDLE -> Unit
        CaptureScene.CONFIRMED -> {
            val graph = ui.graph
            // Start through Tonight after launch so the demo device and persisted
            // programme agree. A fabricated confirmed record leaves the demo idle.
            val now = graph.now()
            runBlocking {
                graph.repository.updateSettings { it.setWakeOverride(now.plusHours(8), now) }
            }
        }
        CaptureScene.LOST_ORIGINALS -> {
            val app = RuntimeEnvironment.getApplication() as App
            val clock = ui.graph.clock
            ui.graphs.afterFinishing { File(app.filesDir, "slot-backups.json").writeText("{unreadable") }
            val replacement = ui.graphs.fresh { Graph(app).also { it.clock = clock } }
            ReflectionHelpers.setField(app, "graph", replacement)
        }
    }
}

/** Capture independently of assertions that deliberately fail on the base's primary label or dialog text. */
private class CaptureViews(private val ui: LargeTextActivityFixture) {
    private val compose get() = ui.compose

    fun idleTonight(allTabs: Boolean) {
        ui.waitUntil { ui.graph.link.state.value == LinkState.READY && ui.graph.link.status.value != null }
        if (allTabs) captureTop("tonight")
        tonight(R.string.tonight_start_now, "start")
        if (allTabs) {
            ui.tab("Profiles")
            captureTop("profiles")
            ui.tab("Sleep")
            captureTop("history")
            compose.backSettingsPage()
            captureTop("settings")
            if (compose.density.fontScale >= 1.5f && ui.look in listOf(FixtureLook.MIDNIGHT, FixtureLook.DAYLIGHT)) {
                // Keep the additional detail captures inside the existing opt-in case count.
                ui.tab("Tonight")
                captureTonightSurfaces(ui) { ui.capture("large-$it") }
                ui.tab("Profiles")
                captureProfileSurfaces(ui) { ui.capture("large-$it") }
                ui.tab("Settings")
                for (page in listOf("bedjet", "night", "appearance", "permissions", "backups", "notifications", "health", "about")) {
                    compose.openSettingsPage(page)
                    compose.onNodeWithTag("settings-back").performScrollTo().assertIsDisplayed()
                    ui.capture("large-settings-$page")
                    captureScrollEnd(ui)
                    ui.capture("large-settings-$page-bottom")
                    compose.onNodeWithTag("settings-back").performScrollTo()
                    compose.backSettingsPage()
                }
                ui.tab("Remote")
                ui.capture("large-remote")
                captureScrollEnd(ui)
                ui.capture("large-remote-bottom")
                ui.tab("Tonight")
                compose.openTonightProfileEditor()
                captureEditorSurfaces(ui) { ui.capture("large-$it") }
            }
        }
    }

    fun confirmedTonight() {
        check(ui.graph.repository.settings.value.demoMode)
        compose.onNodeWithTag("tonight-start").performScrollTo().performClick()
        ui.waitUntil { ui.graph.actions.status.value.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        assertEquals(1, ui.graph.link.latestSourcedStatus()?.status?.extra?.programStep)
        tonight(R.string.parity_end_night, "end")
        captureTop("tonight-running")
        // Exercise the visible route to a guarded change during a confirmed night.
        ui.tab("Remote")
        ui.checkControl(compose.onNodeWithTag("remote-saved-presets"), "Saved presets").performTouchInput { click() }
        compose.onNodeWithTag("quick-controls").assertExists()
        compose.onNodeWithTag("quick-mode-HEAT").performScrollTo().performClick()
        compose.onNodeWithText(ui.s(R.string.temporary_title)).assertIsDisplayed()
        ui.capture("running-night-change-confirmation")
        captureScrollEnd(ui)
        ui.capture("running-night-change-confirmation-bottom")
        button(R.string.guard_keep).performClick()
        if (compose.onAllNodesWithTag("saved-presets-close").fetchSemanticsNodes().isNotEmpty()) compose.closeSavedPresets()
        ui.tab("Tonight")
        val compact = compose.onAllNodesWithTag("tonight-summary").fetchSemanticsNodes().isNotEmpty()
        if (compact) compose.openTonightDetail()
        button(R.string.recovery_more).performScrollTo().performClick()
        compose.onNodeWithText(ui.s(R.string.recovery_recheck_alarm)).assertIsDisplayed()
        ui.capture("recovery-menu")
        compose.onNodeWithText(ui.s(R.string.recovery_recheck_alarm)).performClick()
        ui.waitUntil { !ui.model.busy.value && ui.graph.actions.status.value.confidence == Confidence.CONFIRMED }
        if (compact) compose.onNodeWithTag("programme-close").performClick()

        // manualChange journals PENDING before work begins. The connection, the last
        // applied programme and its identity must survive the in-flight request.
        val shownNight = requireNotNull(ui.graph.repository.activeNight.value)
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val label = ui.s(R.string.runtime_override_label)
        compose.runOnUiThread { ui.graph.scope.launch {
            ui.graph.actions.remote(label) { entered.complete(Unit); gate.await() }
        } }
        try {
            ui.waitUntil { entered.isCompleted && ui.graph.actions.status.value.confidence == Confidence.PENDING }
            captureTop("tonight-pending")
            assertEquals(label, ui.graph.actions.busy.value.runningLabel)
            assertEquals(Confidence.PENDING, ui.graph.actions.status.value.confidence)
            val pending = requireNotNull(ui.graph.repository.activeNight.value)
            assertEquals(ChangeKind.MANUAL, pending.pending?.kind)
            assertEquals(shownNight.identity, pending.identity)
            assertEquals(shownNight.applied, pending.applied)
            assertEquals(shownNight.wakeAt, pending.wakeAt)
            // The compact screen uses the same Air/Room entry as idle. Check the
            // actual labelled connection inside its report, also at large text.
            compose.onNodeWithTag("header-readings").assertIsDisplayed().performClick()
            compose.onNode(hasTestTag("status-connection") and hasAnyAncestor(isDialog()))
                .assertIsDisplayed().assertTextEquals(ui.s(R.string.parity_status_demo))
            compose.onNode(hasText(ui.s(R.string.remote_close)) and hasAnyAncestor(isDialog())).performClick()
        } finally { gate.complete(Unit) }
        ui.waitUntil { ui.graph.actions.busy.value.runningLabel == null }
        ui.renderPendingFrames()
        assertEquals(Confidence.CONFIRMED, ui.graph.actions.status.value.confidence)
        assertEquals(null, ui.graph.repository.activeNight.value?.pending)
        assertEquals(shownNight.applied, ui.graph.repository.activeNight.value?.applied)
        assertEquals(shownNight.identity, ui.graph.repository.activeNight.value?.identity)

        // A selected, explicitly released unit is a truthful offline presentation and makes no real connection.
        val adapter = compose.activity.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter
        org.robolectric.Shadows.shadowOf(adapter).setState(android.bluetooth.BluetoothAdapter.STATE_ON)
        compose.runOnUiThread {
            compose.activity.sendBroadcast(android.content.Intent(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED)
                .putExtra(android.bluetooth.BluetoothAdapter.EXTRA_STATE, android.bluetooth.BluetoothAdapter.STATE_ON))
            runBlocking {
                ui.graph.sessions.suspendAutoConnect(null).join()
                ui.graph.repository.setActiveNight(null)
                ui.graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = "AA:BB:CC:DD:EE:01") }
            }
        }
        ui.tab("Tonight")
        captureTop("tonight-offline")
        compose.onNodeWithTag("header-readings").assertContentDescriptionEquals(ui.s(R.string.status_disconnected))
        compose.openRemote()
        compose.onNodeWithTag("remote-mode-STANDBY").assertIsNotEnabled()
    }

    private fun tonight(primaryId: Int, name: String) {
        val primary = button(primaryId).performScrollTo()
        primary.assertIsDisplayed()
        ui.capture("tonight-$name")
        compose.onNodeWithTag("quick-nap-options").performScrollTo().assertIsDisplayed()
        ui.capture("tonight-quick-nap")
        primary.performScrollTo()
    }

    private fun button(id: Int) = compose.onNode(hasText(ui.s(id)) and hasClickAction())

    private fun fullyVisible(node: SemanticsNodeInteraction): Boolean {
        if (!node.isDisplayed()) return false
        val semantics = node.fetchSemanticsNode()
        val full = Rect(semantics.positionInRoot.x, semantics.positionInRoot.y,
            semantics.positionInRoot.x + semantics.size.width, semantics.positionInRoot.y + semantics.size.height)
        val visible = semantics.boundsInRoot
        return full.left >= visible.left - 1f && full.top >= visible.top - 1f &&
            full.right <= visible.right + 1f && full.bottom <= visible.bottom + 1f
    }

    private fun captureTop(name: String) {
        compose.waitForIdle()
        val scrollable = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
            SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)
        compose.onAllNodes(scrollable, useUnmergedTree = true).fetchSemanticsNodes().forEach { semantics ->
            val node = compose.onNode(SemanticsMatcher("capture scroll area ${semantics.id}") { it.id == semantics.id },
                useUnmergedTree = true)
            if (semantics.config.contains(SemanticsActions.ScrollToIndex)) {
                node.performScrollToIndex(0)
            } else {
                val range = semantics.config[SemanticsProperties.VerticalScrollAxisRange]
                if (range.value() > 0f) node.performSemanticsAction(SemanticsActions.ScrollBy) {
                    it(0f, -range.value() * if (range.reverseScrolling) -1f else 1f)
                }
            }
        }
        compose.waitForIdle()
        ui.capture("tab-$name-top")
    }

    fun acceptLossDialog() {
        button(R.string.originals_accept_button).performScrollTo().performClick()
        val text = ui.s(R.string.originals_accept_text)
        ui.waitUntil { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        ui.capture("accept-loss-start")
        val body = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val scroller = requireNotNull(generateSequence(body) { it.parent }.firstOrNull {
            it.config.contains(SemanticsProperties.VerticalScrollAxisRange) && it.config.contains(SemanticsActions.ScrollBy)
        }) { "The complete loss explanation must remain reachable through its scroll container" }
        val range = scroller.config[SemanticsProperties.VerticalScrollAxisRange]
        val target = range.maxValue()
        val delta = (target - range.value()) * if (range.reverseScrolling) -1f else 1f
        compose.onNode(SemanticsMatcher("loss explanation scroll area") { it.id == scroller.id }, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, delta) }
        ui.waitUntil { abs(range.value() - target) <= 1f }
        ui.capture("accept-loss-end")
        compose.onNodeWithText(ui.s(R.string.originals_accept_confirm)).assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText(ui.s(R.string.originals_accept_cancel)).assertIsDisplayed().assertHasClickAction()
    }
}
