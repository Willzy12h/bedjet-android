package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.ManualControls
import io.github.willzy12h.nocturne.core.store.rememberManual
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import io.github.willzy12h.nocturne.widget.PRESET_OFF
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class StudioHomeTest : StudioHome(411)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class StudioSmallTest : StudioHome(360)

abstract class StudioHome(private val width: Int) {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, width, 1f)
    @get:Rule val rules = ui.rules

    private fun seedPresets() {
        val c = ui.compose
        val graph = ui.graph
        graph.clock = java.time.Clock.offset(graph.clock, java.time.Duration.ofMinutes(-30))
        val presets = listOf("Cool down", "Warm bed", "Dry sheets").mapIndexed { index, name ->
            val mode = listOf(Mode.COOL, Mode.HEAT, Mode.DRY)[index]
            io.github.willzy12h.nocturne.core.plan.QuickPreset("sample-$index", name,
                listOf(io.github.willzy12h.nocturne.core.plan.QuickPreset.defaultStep(mode)
                    .copy(minutes = listOf(30, 20, 60)[index])))
        }
        c.runOnIdle { runBlocking { graph.repository.updateSettings { it.copy(customPresets = presets) } } }
    }

    @Test fun idleEditsAreLocalAndExplicitCoolUsesTheReviewedDraft() {
        val c = ui.compose
        val graph = ui.graph
        val repo = graph.repository
        seedPresets()
        ui.tab("Remote")
        val before = repo.settings.value
        val status = graph.link.status.value
        fun tap(tag: String) = c.onNodeWithTag(tag).performScrollTo().assertIsEnabled().performTouchInput { click() }
        fun set(tag: String, value: Float) {
            c.onNodeWithTag(tag).performScrollTo().performSemanticsAction(
                androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(value) }
        }
        set("draft-cool-temperature", 44f)
        set("draft-cool-fan", 45f)
        ui.tab("Tonight")
        ui.tab("Remote")
        tap("remote-timer")
        c.onNodeWithText("Hours").performTextReplacement("1")
        c.onNodeWithText("Minutes").performTextReplacement("0")
        c.onNodeWithText(ui.s(R.string.remote_custom_set)).performClick()
        c.waitForIdle()
        org.junit.Assert.assertEquals(status, graph.link.status.value)
        org.junit.Assert.assertEquals(before, repo.settings.value)
        val request = graph.actions.capture(io.github.willzy12h.nocturne.night.NightActions.Command.COOL, requireIdentity = true)
        ui.capture("$width-reviewed-cool")
        tap("remote-start-cool")
        try {
            ui.waitUntil { graph.link.status.value?.mode == Mode.COOL && !ui.model.busy.value }
        } catch (failure: AssertionError) {
            ui.capture("$width-unconfirmed-cool")
            throw AssertionError("Cool not confirmed from the reviewed draft. Mode=" + graph.link.status.value?.mode +
                ", busy=" + ui.model.busy.value + ", command=" + graph.actions.busy.value, failure)
        }
        val report = requireNotNull(graph.link.status.value)
        org.junit.Assert.assertEquals(44, report.targetTemperature)
        org.junit.Assert.assertEquals(45, report.fanPercent)
        org.junit.Assert.assertTrue(report.remainingSeconds in 3595..3600)
        c.onNodeWithTag("remote-mode-COOL").assertIsSelected()
        c.onNodeWithTag("draft-cool-temperature").assertDoesNotExist()
        // The timer and comparison now precede the preset rail. Check the full controls,
        // including the third preset, inside the actual scroll viewport.
        ui.checkControl(c.onNodeWithTag("remote-timer"), "Run time remaining")
        c.onNodeWithTag("remote-timer").assertTextContains(ui.s(R.string.remote_run_duration)).assertHasClickAction()
        c.onNodeWithTag("remote-change-timer").assertDoesNotExist()
        c.onNodeWithTag("draft-cool-duration").assertDoesNotExist()
        ui.checkControl(c.onNodeWithTag("remote-compare-cool"), "Compare with draft")
        ui.checkControl(c.onNodeWithTag("remote-bedside"), "Bedside view")
        c.onNodeWithTag("remote-preset-rail").performScrollTo()
        ui.checkControl(c.onNodeWithTag("rail-preset-sample-2"), "Last active preset")
        ui.capture("$width-cool-draft-applied")
        tap("remote-timer")
        c.onNodeWithTag("mode-timer-dialog").assertIsDisplayed()
        fun assertUnchanged() {
            // The simulated air temperature can reach its target during the review.
            val live = requireNotNull(graph.link.status.value)
            org.junit.Assert.assertEquals(report.copy(actualTemperature = live.actualTemperature), live)
        }
        tap("timer-30")
        ui.capture("$width-active-timer")
        assertUnchanged()
        tap("timer-cancel")
        assertUnchanged()
        val stale = runBlocking {
            graph.actions.selectRemoteMode("Cool", request, Mode.COOL,
                io.github.willzy12h.nocturne.core.store.ActionPreset(Mode.COOL, 48, 60, 90))
        }
        org.junit.Assert.assertEquals(io.github.willzy12h.nocturne.night.OutcomeKind.REFUSED, stale.kind)
        assertUnchanged()
        tap("remote-mode-STANDBY")
        ui.waitUntil { graph.link.status.value?.mode == Mode.STANDBY && !ui.model.busy.value }
        org.junit.Assert.assertEquals(before.manualControls, repo.settings.value.manualControls)
    }


    @Test fun modeChangeKeepsTheControlsInPlaceAndOnlyTheLastReportedModeIsSelected() {
        val c = ui.compose
        val graph = ui.graph
        fun tag(id: String) = c.onNodeWithTag(id)
        fun tap(id: String) = tag(id).performScrollTo().assertIsEnabled().performTouchInput { click() }
        fun mode(expected: Mode) {
            ui.waitUntil { graph.link.status.value?.mode == expected && !ui.model.busy.value }
            tag("remote-mode-" + expected.name).assertIsSelected()
        }
        fun controls() = listOf(ui.s(R.string.slider_temp), ui.s(R.string.slider_fan)).map { c.onNodeWithContentDescription(it) }
        fun snapshot(slider: SemanticsNodeInteraction): List<Int> {
            // A normal command must not dim the track. Exercise the actual pixels and the hit gate separately.
            val rect = slider.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val width = rect.width.toInt()
            val height = rect.height.toInt()
            val graphic = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
            return try {
                val root = c.activity.window.decorView
                c.runOnUiThread {
                    root.draw(android.graphics.Canvas(graphic).apply { translate(-rect.left, -rect.top) })
                }
                List(width) { x -> graphic.getPixel(x, height / 2) }.also { row ->
                    org.junit.Assert.assertTrue("Sample spans the thumb and track", row.distinct().size > 2)
                }
            } finally { graphic.recycle() }
        }
        ui.tab("Remote")
        tap("remote-mode-HEAT")
        mode(Mode.HEAT)
        ui.renderPendingFrames()
        val bounds = controls().map { it.getUnclippedBoundsInRoot() }
        val pixels = controls().map { snapshot(it.assertIsEnabled()) }
        ui.capture("remote-$width-heat")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val owner = graph.scope.launch { graph.actions.exclusive { entered.complete(Unit); release.await() } }
        try {
            ui.waitUntil { entered.isCompleted }
            tap("remote-mode-DRY")
            ui.waitUntil { graph.actions.busy.value.queuedCount > 0 }
            ui.renderPendingFrames()
            tag("remote-mode-HEAT").assertIsSelected()
            tag("remote-mode-DRY").assertIsNotSelected()
            tag("remote-mode-STANDBY").assertIsEnabled()
            org.junit.Assert.assertEquals(bounds, controls().map { it.getUnclippedBoundsInRoot() })
            val during = controls().map { snapshot(it.assertIsNotEnabled()) }
            pixels.zip(during).forEach { (a,b) ->
                org.junit.Assert.assertTrue("Slider pixels changed while waiting", a == b)
            }
            ui.capture("remote-$width-changing")
        } finally {
            release.complete(Unit)
            ui.waitUntil { owner.isCompleted }
        }
        mode(Mode.DRY)
        tap("remote-mode-COOL")
        mode(Mode.COOL)
        controls().forEach { it.assertIsEnabled() }
        ui.tab("Tonight")
        ui.renderPendingFrames()
        tag("tonight-remote").assertTextContains("Cool", substring = true)
        tag("tonight-remote-off").assertIsEnabled()
        tag("tonight-start").assertIsDisplayed()
        ui.capture("remote-$width-in-tonight")
        tag("tonight-remote").performTouchInput { click() }
        mode(Mode.COOL)
        ui.tab("Tonight")
        tag("tonight-remote-off").performTouchInput { click() }
        ui.waitUntil { graph.link.status.value?.mode == Mode.STANDBY && !ui.model.busy.value }
        tag("tonight-remote").assertDoesNotExist()
        tag("tonight-start").assertIsEnabled()
    }

    @Test fun savedRailOnlyOpensReviewAndWidgetSampleIsInert() {
        val c = ui.compose
        val graph = ui.graph
        seedPresets()
        ui.tab("Remote")
        val before = graph.link.status.value
        ui.checkControl(c.onNodeWithTag("remote-start-cool"), "Start Cool", scroll = false)
        ui.checkControl(c.onNodeWithTag("draft-cool-fan"), "Draft fan", scroll = false)
        ui.checkControl(c.onNodeWithTag("remote-timer"), "Draft duration", scroll = false)
        c.onNodeWithTag("remote-timer").assertTextContains(ui.s(R.string.studio_cool_timer)).assertHasClickAction()
        c.onNodeWithTag("draft-cool-duration").assertDoesNotExist()
        c.onNodeWithTag("remote-change-timer").assertDoesNotExist()
        ui.checkControl(c.onNodeWithTag("remote-bedside"), "Bedside view")
        c.onNodeWithTag("remote-preset-rail").performScrollTo()
        ui.checkControl(c.onNodeWithTag("rail-preset-sample-2"), "Last idle preset")
        ui.capture("$width-saved-presets")
        c.onNodeWithTag("rail-preset-sample-0").performScrollTo().performClick()
        c.onNodeWithText(ui.s(R.string.quick_sequence_run, "Cool down")).assertExists()
        c.onNodeWithTag("saved-presets-close").performScrollTo().performClick()
        ui.tab("Settings")
        c.openSettingsPage("widgets")
        c.onNodeWithTag("sample-size").assertTextEquals("4 × 3")
        c.onNodeWithTag("widget-rows-4").performScrollTo().performClick()
        c.onNodeWithTag("widget-sample-$PRESET_OFF").assertExists()
        ui.capture("$width-widgets")
        c.onNodeWithTag("widget-wallpaper").performScrollTo().performClick()
        c.onNodeWithTag("widget-columns-1").performScrollTo().performClick()
        c.onNodeWithTag("widget-rows-1").performScrollTo().performClick()
        c.onNodeWithTag("sample-size").assertTextEquals("1 × 1")
        org.junit.Assert.assertEquals(before, graph.link.status.value)
        org.junit.Assert.assertNull(graph.repository.activeNight.value)
    }

    @Test fun sameUnitAcrossTabs() {
        val compose = ui.compose
        fun capture(label: String) {
            compose.mainClock.advanceTimeBy(550)
            ui.capture("$width-$label")
        }
        capture("tonight")
        ui.tab("Profiles")
        capture("profiles")
        ui.tab("Settings")
        capture("settings")
        ui.tab("Remote")
        capture("remote")
        val cool = compose.onNodeWithTag("remote-mode-COOL")
        cool.performScrollTo().assertIsEnabled().performTouchInput { click() }
        ui.waitUntil { ui.graph.link.status.value?.mode == Mode.COOL && !ui.model.busy.value }
        cool.assertIsSelected()
        capture("active")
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
        ui.waitUntil { !ui.model.settings.value.demoMode && !ui.model.hasLiveStatus.value }
        ui.tab("Remote")
        capture("offline")
        compose.onNodeWithTag("header-readings").assertContentDescriptionEquals(ui.s(R.string.status_disconnected))
        compose.onNodeWithText(ui.s(R.string.feature_take_back)).assertExists()
        compose.onNodeWithTag("remote-reconnect").assertDoesNotExist()
        compose.onNodeWithTag("remote-mode-COOL").assertIsNotSelected()
        compose.onNodeWithTag("remote-mode-STANDBY").assertIsNotEnabled()

        // Per-device timers stay legible when offline without claiming a live setting.
        val target = "ble:AA:BB:CC:DD:EE:01"
        val times = mapOf(Mode.HEAT to 30, Mode.EXTENDED_HEAT to 150, Mode.COOL to 719, Mode.DRY to 30)
        compose.runOnUiThread {
            runBlocking {
                ui.graph.repository.updateSettings { old ->
                    times.entries.fold(old.copy(targetDevice = target)) { settings, (mode, minutes) ->
                        settings.rememberManual(ManualControls(target, mode, minutes = minutes))
                    }
                }
            }
        }
        ui.waitUntil { ui.model.settings.value.targetDevice == target }
        for ((mode, minutes) in times) {
            val tile = compose.onNodeWithTag("remote-mode-${mode.name}")
            tile.assert(hasText(Format.duration(minutes, Format.Words { id, args -> ui.s(id, *args) })))
                .assertIsNotSelected().assertIsNotEnabled()
            ui.checkLayout(tile, mode.name, scroll = false)
        }
        capture("remembered")
    }
}
