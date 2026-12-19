package io.github.willzy12h.nocturne.ui

import io.github.willzy12h.nocturne.core.protocol.Limits
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import io.github.willzy12h.nocturne.R

import android.Manifest
import android.app.AlarmManager
import android.bluetooth.BluetoothAdapter
import android.os.PowerManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.willzy12h.nocturne.App
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.GraphLifecycle
import io.github.willzy12h.nocturne.core.link.*
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.QuickDefaults
import io.github.willzy12h.nocturne.core.store.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class QuickTargetsAndSetupTest {
    private val graphs = GraphLifecycle()
    private val compose = createComposeRule()
    private val models = ViewModelStore()
    @get:Rule val rules = RuleChain.outerRule(graphs).around(compose)
    @After fun clear() = models.clear()
    private val app get() = RuntimeEnvironment.getApplication() as App
    private class Owner : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }

    private fun model(demo: Boolean): AppViewModel {
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter)
            .setState(BluetoothAdapter.STATE_ON)
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
        val link = object : BedJetLink {
            override val state = MutableStateFlow(LinkState.READY)
            override val status = MutableStateFlow<DeviceStatus?>(null)
            override suspend fun connect() = Unit
            override suspend fun disconnect() = Unit
            override suspend fun send(command: ByteArray) = Unit
            override suspend fun query(request: Int) = ByteArray(0)
        }
        val graph = graphs.fresh { Graph(app, link) }
        ReflectionHelpers.setField(app, "graph", graph)
        graph.clock = Clock.fixed(Instant.parse("2026-10-27T22:30:00Z"), ZoneOffset.UTC)
        runBlocking { graph.repository.updateSettings { it.copy(demoMode = demo,
            targetDevice = "ble:AA:BB:CC:DD:EE:01", themeMode = ThemeMode.DARK, quickControlsCollapsed = false) } }
        return AppViewModel(app).also { models.put("uat", it) }
    }

    @Test fun resumeRechecksRevocationWithoutReturningCompletedOrOptionalItems() {
        val model = model(false)
        // The alarm app choice stays on the card until made; this test is about the phone checks.
        model.updateSettings { it.copy(alarmAppsChosen = true) }
        compose.waitUntil(5_000) { model.settings.value.alarmAppsChosen }
        val owner = Owner().also { it.lifecycle.currentState = Lifecycle.State.RESUMED }
        assertTrue(setupSnapshot(app, model.settings.value, false).requiredComplete)
        compose.setContent { CompositionLocalProvider(LocalLifecycleOwner provides owner) {
            val settings by model.settings.collectAsState()
            NocturneTheme(settings, model.now()) { Box(Modifier.requiredSize(320.dp, 640.dp)) { SetupChecklistCard(model) } }
        } }
        compose.waitUntil(5_000) { model.settings.value.setupChecklistCompleted }
        compose.onNodeWithTag("setup-checklist").assertDoesNotExist()
        compose.runOnIdle {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            assertFalse("Revoked runtime permission cannot count as complete",
                io.github.willzy12h.nocturne.core.store.SetupItem.NOTIFICATIONS in setupSnapshot(app, model.settings.value, false).complete)
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
        }
        compose.waitForIdle()
        val notificationNode = compose.onNodeWithTag("setup-notifications")
        println("RESUMED_SETUP bounds=" + notificationNode.fetchSemanticsNode().boundsInRoot +
            "; root=" + compose.onRoot().fetchSemanticsNode().boundsInRoot +
            "; states=" + setupSnapshot(app, model.settings.value, false))
        notificationNode.assertIsDisplayed()
        listOf("pair", "bluetooth", "exact", "battery", "health", "widget").forEach {
            compose.onNodeWithTag("setup-$it").assertDoesNotExist()
        }
        compose.runOnIdle {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, false)
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
        }
        compose.waitForIdle()
        compose.onNodeWithTag("setup-notifications").assertDoesNotExist()
        compose.onNodeWithTag("setup-battery").assertIsDisplayed()
        compose.runOnIdle {
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
        }
        compose.waitForIdle()
        compose.onNodeWithTag("setup-checklist").assertDoesNotExist()
    }

    @Test fun settingsEntryReopensTheReviewWithoutChangingStoredDismissals() {
        val model = model(true)
        runBlocking { model.graph.repository.updateSettings { it.copy(setupDismissedOptional = setOf("health", "widget")) } }
        compose.setContent {
            val settings by model.settings.collectAsState()
            NocturneTheme(settings, model.now()) { SettingsScreen(model, Modifier) }
        }
        compose.openSettingsPage("permissions")
        compose.onNodeWithTag("open-setup-checklist").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.setupChecklistOpen.value }
        assertEquals(setOf("health", "widget"), model.settings.value.setupDismissedOptional)
        assertEquals(1, model.setupChecklistRequest.value)
        assertTrue(model.settings.value.demoMode)
        compose.runOnIdle { model.closeSetupChecklist() }
        assertFalse(model.setupChecklistOpen.value)
    }

    @Test fun sevenQuickTargetsFitTwoColumnsAt320dpAndTwoHundredPercentText() {
        val model = model(true)
        val settings = model.settings.value
        compose.setContent {
            val density = LocalDensity.current.density
            val configuration = android.content.res.Configuration(LocalConfiguration.current).apply {
                fontScale = 2f; screenWidthDp = 320
            }
            CompositionLocalProvider(LocalConfiguration provides configuration, LocalDensity provides Density(density, 2f)) {
                NocturneTheme(settings, model.now()) {
                    Column(Modifier.width(320.dp).height(700.dp).verticalScroll(rememberScrollState())) {
                        QuickPresets(model, rememberNightGuard(model), rememberPresetSending(), onEdit = {})
                    }
                }
            }
        }
        val modes = listOf(Mode.TURBO, Mode.HEAT, Mode.COOL, Mode.DRY, null, Mode.STANDBY, Mode.EXTENDED_HEAT)
        modes.forEach { mode ->
            val tag = "quick-mode-${mode?.name ?: "BOOST"}"
            val node = compose.onNodeWithTag(tag)
            node.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            fun checkText(text: String) {
                val results = mutableListOf<TextLayoutResult>()
                compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                assertTrue(text, results.isNotEmpty())
                assertFalse("No clipped label: $text; size=${results.single().size}; lines=${results.single().lineCount}; width=${results.single().didOverflowWidth}; height=${results.single().didOverflowHeight}", results.single().hasVisualOverflow)
            }
            checkText(app.getString(mode?.let(Format::modeNameRes) ?: R.string.shortcut_boost))
            if (mode != null && mode != Mode.STANDBY) {
                val preset = QuickDefaults.resolve(settings, mode)
                val words = Format.Words { id, args -> app.getString(id, *args) }
                val duration = Format.duration(if (preset.minutes == Limits.MAX_STEP_MINUTES) spokenMaximum(preset.minutes) else preset.minutes, words)
                val subtitle = if (mode.usesTemperature) app.getString(R.string.quick_tile_detail,
                    Format.temp(preset.temperature, false, words), duration) else duration
                checkText(subtitle)
            }
        }
        compose.onNodeWithTag("quick-mode-TURBO").performScrollTo()
        val left = compose.onNodeWithTag("quick-mode-TURBO").getUnclippedBoundsInRoot()
        val right = compose.onNodeWithTag("quick-mode-HEAT").getUnclippedBoundsInRoot()
        assertEquals(left.top.value, right.top.value, .5f)
        assertEquals((left.right - left.left).value, (right.right - right.left).value, .5f)
        val longHeat = compose.onNodeWithTag("quick-mode-EXTENDED_HEAT").getUnclippedBoundsInRoot()
        assertEquals(left.left.value, longHeat.left.value, .5f)
        assertEquals((left.right - left.left).value, (longHeat.right - longHeat.left).value, .5f)
        assertTrue(left.right < right.left)
    }

    @Test fun busyOverlayDoesNotMoveAnyQuickTargetAndLeavesNoIdleSlot() {
        val model = model(true)
        compose.setContent {
            val settings by model.settings.collectAsState()
            NocturneTheme(settings, model.now()) { TonightScreen(model, Modifier, onEdit = {}) }
        }
        compose.onNodeWithTag("quick-nap-options").performScrollTo()
        val tags = listOf("tonight-detail-toggle", "quick-nap-options", "quick-nap-start", "quick-nap-schedule")
        val before = tags.associateWith { compose.onNodeWithTag(it).getUnclippedBoundsInRoot() }
        compose.onNodeWithTag("busy-overlay").assertDoesNotExist()
        val busy = ReflectionHelpers.getField<MutableStateFlow<Boolean>>(model, "_busy")
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { busy.value = true }
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("busy-overlay").assertIsDisplayed()
        tags.forEach { assertEquals(it, before[it], compose.onNodeWithTag(it).getUnclippedBoundsInRoot()) }
        compose.onNodeWithTag("quick-nap-schedule").assertIsNotEnabled()
        compose.mainClock.autoAdvance = true
        compose.openTonightDetail()
        compose.onNodeWithTag("lake-edit-saved-preview").assertIsNotEnabled()
        compose.onNodeWithTag("programme-close").performClick()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { busy.value = false }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithTag("busy-overlay").assertDoesNotExist()
    }

    @Test fun everyModeCapturesTheReviewedPresetAndPreservesTemporaryOrEndConsent() {
        val model = model(true)
        for (mode in QuickDefaults.modes) {
            val preset = QuickDefaults.resolve(model.settings.value, mode)
            val captured = captureModeQuick(model, preset)
            // A temporary change still resumes the night within two hours; ending tonight keeps the full run.
            val temporary = preset.copy(minutes = preset.minutes.coerceAtMost(120))
            assertEquals(preset, captured.end.actionPreset)
            assertEquals(temporary, captured.temporary.preset)
            assertTrue(captured.end.requireIdentity)
            assertTrue(captured.end.replacementConfirmed)
            assertFalse(captured.temporary.request.replacementConfirmed)
            assertEquals(io.github.willzy12h.nocturne.night.NightActions.Command.TEMPORARY, captured.temporary.request.command)
            runBlocking { model.graph.repository.updateSettings { QuickDefaults.withPreset(it, preset.copy(minutes = 1)) } }
            assertEquals(preset, captured.end.actionPreset)
            assertEquals(temporary, captured.temporary.preset)
        }
    }

    @Test fun keepingAnOptionalAlarmChoiceChangesOnlyTheReviewMarker() {
        val model = model(false)
        compose.setContent {
            val settings by model.settings.collectAsState()
            NocturneTheme(settings, model.now()) { Box(Modifier.requiredSize(320.dp, 640.dp)) { SetupChecklistCard(model) } }
        }
        compose.waitUntil(5_000) { model.settings.value.setupChecklistCompleted }
        val original = model.settings.value
        assertFalse(original.alarmAppsChosen)
        compose.onNodeWithTag("setup-alarm-keep").assertIsDisplayed().performTouchInput { click() }
        compose.waitUntil(5_000) { model.settings.value.alarmAppsChosen }
        compose.onNodeWithTag("setup-checklist").assertDoesNotExist()
        assertEquals(original.copy(alarmAppsChosen = true), model.settings.value)
    }

    @Test fun theAlarmAppChoiceStaysOnTheSetupCardUntilMade() {
        val model = model(false)
        assertFalse(model.settings.value.alarmAppsChosen)
        compose.setContent {
            val settings by model.settings.collectAsState()
            NocturneTheme(settings, model.now()) { Box(Modifier.requiredSize(320.dp, 640.dp)) { SetupChecklistCard(model) } }
        }
        compose.waitUntil(5_000) { model.settings.value.setupChecklistCompleted }
        compose.onNodeWithTag("setup-alarm-apps").assertExists()
        compose.onNodeWithTag("setup-alarm-apps-choose").performClick()
        compose.onNodeWithTag("alarm-apps-any").performScrollTo().performClick()
        compose.waitUntil(5_000) { model.settings.value.alarmAppsChosen }
        compose.onNodeWithText(app.getString(R.string.alarm_apps_done)).performClick()
        compose.onNodeWithTag("setup-checklist").assertDoesNotExist()
    }
}
