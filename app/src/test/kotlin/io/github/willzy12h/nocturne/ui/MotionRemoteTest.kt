package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.BedJetLink
import io.github.willzy12h.nocturne.core.link.DemoBedJet
import io.github.willzy12h.nocturne.core.protocol.Codec
import io.github.willzy12h.nocturne.core.protocol.Mode
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class MotionRemoteTest {
    private val demo = DemoBedJet { ZonedDateTime.parse("2026-10-22T23:30:00+01:00[Europe/London]") }
    private val sent = CopyOnWriteArrayList<ByteArray>()
    private val recording = object : BedJetLink by demo {
        override suspend fun send(command: ByteArray) {
            sent.add(command.copyOf())
            demo.send(command)
        }
        override suspend fun sendGuarded(command: ByteArray, beforeWrite: () -> Unit) {
            beforeWrite()
            send(command)
        }
    }
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 390, 1f, recording) { _, _ ->
        runBlocking { recording.connect() }
    }
    @get:Rule val rules = ui.rules
    private val c get() = ui.compose
    private fun tag(id: String) = c.onNodeWithTag(id)
    private fun tap(id: String) = tag(id).performScrollTo().assertIsEnabled().performClick()
    private fun level(slider: SemanticsNodeInteraction): Float =
        slider.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current
    private fun launch() {
        ui.tab("Remote")
        ui.capture("cool-draft")
        tap("remote-start-cool")
        ui.waitUntil { ui.model.status.value?.mode == Mode.COOL && !ui.model.busy.value }
        ui.renderPendingFrames()
        sent.clear()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w390dp-h640dp-xhdpi")
    fun scrollingPastTheOffTileKeepsOneWorkingOffActionAndTheReportInPlace() {
        launch()
        val tile = tag("remote-mode-STANDBY").performScrollTo().assertIsDisplayed()
        ui.renderPendingFrames()
        val banner = tag("remote-landscape").getUnclippedBoundsInRoot()
        tag("remote-pinned-off").assertDoesNotExist()
        tag("remote-saved-presets").performScrollTo().assertIsDisplayed()
        ui.renderPendingFrames()
        tile.assertIsNotDisplayed()
        val pinned = tag("remote-pinned-off").assertIsDisplayed().assertIsEnabled()
        assertEquals(banner, tag("remote-landscape").getUnclippedBoundsInRoot())
        assertTrue(sent.isEmpty())
        ui.capture("pinned-off")
        tile.performScrollTo().assertIsDisplayed()
        ui.renderPendingFrames()
        tag("remote-pinned-off").assertDoesNotExist()
        tag("remote-saved-presets").performScrollTo()
        ui.renderPendingFrames()
        pinned.assertIsDisplayed().performTouchInput { click() }
        ui.waitUntil { recording.status.value?.mode == Mode.STANDBY && !ui.model.busy.value }
        assertEquals(1, sent.size)
        assertArrayEquals(Codec.setMode(Mode.STANDBY), sent.single())
    }

    @Test fun oneRealTemperatureWriteOnReleaseAndNoneOnCancelOrNoChange() {
        launch()
        val slider = tag("remote-temperature").performScrollTo().assertIsEnabled()
        val original = level(slider)
        val geometry = slider.getUnclippedBoundsInRoot()
        fun drag() {
            slider.performTouchInput {
                down(Offset(width * .27f, center.y))
                moveTo(Offset(width * .52f, center.y))
                moveTo(Offset(width * .76f, center.y))
            }
            ui.renderPendingFrames()
            assertNotEquals(original, level(slider))
            assertEquals(geometry, slider.getUnclippedBoundsInRoot())
            assertTrue(sent.isEmpty())
            assertEquals(original.toInt(), recording.status.value?.targetTemperature)
        }
        drag()
        ui.capture("drag-preview")
        slider.performTouchInput { cancel() }
        ui.renderPendingFrames()
        assertTrue("Cancellation wrote a command", sent.isEmpty())
        assertEquals(original, level(slider), 0f)
        drag()
        val reviewed = level(slider).toInt()
        slider.performTouchInput { up() }
        ui.waitUntil { recording.status.value?.targetTemperature == reviewed && !ui.model.busy.value }
        assertEquals(1, sent.size)
        assertArrayEquals(Codec.setTemperature(reviewed), sent.single())
        ui.capture("release")
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(reviewed.toFloat()) }
        ui.renderPendingFrames()
        assertEquals(1, sent.size)
        assertEquals(geometry, slider.getUnclippedBoundsInRoot())
    }

    @Test fun pressingHeatAndCancellingKeepsTheModeAndAllTouchTargetsInPlace() {
        ui.tab("Remote")
        val heat = tag("remote-mode-HEAT").performScrollTo().assertIsEnabled()
        fun positions() = listOf("HEAT", "EXTENDED_HEAT", "COOL", "DRY", "TURBO", "STANDBY").map {
            tag("remote-mode-$it").getUnclippedBoundsInRoot()
        }
        val before = positions()
        val mode = recording.status.value?.mode
        sent.clear()
        ui.capture("heat-idle")
        heat.performTouchInput { down(center) }
        c.mainClock.advanceTimeBy(250)
        ui.renderPendingFrames()
        assertEquals(before, positions())
        assertTrue(sent.isEmpty())
        ui.capture("heat-pressed")
        heat.performTouchInput { cancel() }
        c.mainClock.advanceTimeBy(200)
        ui.renderPendingFrames()
        assertEquals(before, positions())
        assertEquals(mode, recording.status.value?.mode)
        assertTrue(sent.isEmpty())
        ui.capture("heat-cancelled")
    }

    @Test fun cancellingTheNextDragCannotReplayAnEarlierConfirmation() {
        launch()
        val slider = tag("remote-temperature").performScrollTo().assertIsEnabled()
        val tick = tag("temperature-confirmed")
        val geometry = slider.getUnclippedBoundsInRoot()
        fun change(to: Int) {
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(to.toFloat()) }
            ui.waitUntil { recording.status.value?.targetTemperature == to && !ui.model.busy.value }
            ui.renderPendingFrames()
            tick.assertIsDisplayed()
        }
        change(52)
        c.mainClock.advanceTimeBy(1400)
        tick.assertDoesNotExist()
        slider.performTouchInput {
            down(Offset(width * .65f, center.y))
            moveTo(Offset(width * .21f, center.y))
        }
        ui.renderPendingFrames()
        assertNotEquals(52f, level(slider))
        tick.assertDoesNotExist()
        slider.performTouchInput { cancel() }
        ui.renderPendingFrames()
        assertEquals(52f, level(slider), 0f)
        assertEquals(geometry, slider.getUnclippedBoundsInRoot())
        assertArrayEquals(Codec.setTemperature(52), sent.single())
        tick.assertDoesNotExist()
        change(48)
        assertEquals(2, sent.size)
        assertArrayEquals(Codec.setTemperature(48), sent.last())
    }

    @Test fun heatAndLongHeatTrackTheFingerAndOnlyConfirmTheFinalReport() {
        ui.tab("Remote")
        for (mode in listOf(Mode.HEAT, Mode.EXTENDED_HEAT)) {
            tap("remote-mode-$mode")
            ui.waitUntil { recording.status.value?.mode == mode && !ui.model.busy.value }
            ui.renderPendingFrames()
            val initial = requireNotNull(recording.status.value)
            sent.clear()
            val slider = tag("remote-temperature").performScrollTo().assertIsEnabled()
            val fan = tag("remote-fan").assertIsEnabled()
            val geometry = slider.getUnclippedBoundsInRoot() to fan.getUnclippedBoundsInRoot()
            slider.performTouchInput {
                down(Offset(width * .14f, center.y))
                moveTo(Offset(width * .43f, center.y))
            }
            ui.renderPendingFrames()
            val intermediate = level(slider)
            slider.performTouchInput { moveTo(Offset(width * .74f, center.y)) }
            ui.renderPendingFrames()
            val wanted = level(slider).toInt()
            assertTrue(wanted > intermediate)
            assertTrue(sent.isEmpty())
            assertEquals(initial.targetTemperature, recording.status.value?.targetTemperature)
            tag("temperature-confirmed").assertDoesNotExist()
            slider.performTouchInput { up() }
            ui.waitUntil { recording.status.value?.targetTemperature == wanted && !ui.model.busy.value }
            ui.renderPendingFrames()
            tag("temperature-confirmed").assertIsDisplayed()
            assertArrayEquals(Codec.setTemperature(wanted), sent.single())
            assertEquals(initial.remainingSeconds, recording.status.value?.remainingSeconds)
            assertEquals(geometry, slider.getUnclippedBoundsInRoot() to fan.getUnclippedBoundsInRoot())
            ui.capture("confirmed-$mode")
            fan.performTouchInput { down(center); moveTo(Offset(width * .82f, center.y)) }
            ui.renderPendingFrames()
            assertNotEquals(initial.fanPercent.toFloat(), level(fan))
            fan.performTouchInput { cancel() }
            ui.renderPendingFrames()
            assertEquals(initial.fanPercent.toFloat(), level(fan), 0f)
            assertEquals(1, sent.size)
            assertEquals(geometry, slider.getUnclippedBoundsInRoot() to fan.getUnclippedBoundsInRoot())
        }
    }

    @Test fun compareAndCopyDoNotSendAndTheResultIsScopedToThisUnit() {
        launch()
        tag("remote-temperature").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(52f) }
        ui.waitUntil { recording.status.value?.targetTemperature == 52 && !ui.model.busy.value }
        val writes = sent.size
        val before = ui.graph.repository.settings.value
        tap("remote-compare-cool")
        ui.capture("compare")
        c.onNodeWithTag("remote-copy-cool").assertIsEnabled().performClick()
        c.waitForIdle()
        assertEquals(writes, sent.size)
        assertEquals(before, ui.graph.repository.settings.value)
        tap("remote-mode-STANDBY")
        ui.waitUntil { ui.model.status.value?.mode == Mode.STANDBY && !ui.model.busy.value }
        assertEquals(52f, level(tag("draft-cool-temperature")), 0f)
        ui.tab("Tonight")
        ui.tab("Remote")
        assertEquals(52f, level(tag("draft-cool-temperature")), 0f)
    }

    @Test fun thisRunOnlyFollowsTabsAndResetsWhenTheModeEnds() {
        launch()
        tap("remote-memory")
        tag("remote-remember-false").performClick()
        tag("remote-memory").assertTextContains(ui.s(R.string.motion_once), substring = true)
        ui.tab("Tonight")
        ui.tab("Remote")
        tag("remote-memory").assertTextContains(ui.s(R.string.motion_once), substring = true)
        tap("remote-mode-HEAT")
        ui.waitUntil { ui.model.status.value?.mode == Mode.HEAT && !ui.model.busy.value }
        tag("remote-memory").assertTextContains(ui.s(R.string.motion_memory), substring = true)
        assertNull(ui.model.unsavedRemote.value)
        ui.capture("heat")
    }

    @Test fun onlyAnActualBoostSaveShowsTheTickAndKeepsTheButtonInPlace() {
        ui.tab("Remote")
        val repo = ui.graph.repository
        val before = repo.settings.value.boostMinutes
        val wanted = if (before == 20) 25 else 20
        val button = tag("remote-boost-details")
        val geometry = button.getUnclippedBoundsInRoot()
        fun edit() {
            button.performScrollTo().performClick()
            c.onNodeWithText(ui.s(R.string.settings_boost_edit)).performScrollTo().performClick()
            c.onNodeWithContentDescription(ui.s(R.string.boost_editor_heat)).performScrollTo()
                .performSemanticsAction(SemanticsActions.SetProgress) { it((wanted - 10).toFloat()) }
        }
        fun mark() = c.onNodeWithTag("boost-saved", useUnmergedTree = true)
        edit()
        c.onNodeWithText(ui.s(R.string.uat_quick_cancel)).performClick()
        mark().assertDoesNotExist()
        assertEquals(before, repo.settings.value.boostMinutes)
        edit()
        c.onNodeWithText(ui.s(R.string.uat_quick_save)).performClick()
        ui.waitUntil { repo.settings.value.boostMinutes == wanted }
        ui.renderPendingFrames()
        mark().assertIsDisplayed()
        assertEquals(geometry, button.getUnclippedBoundsInRoot())
        ui.capture("boost-saved")
        c.mainClock.advanceTimeBy(1400)
        mark().assertDoesNotExist()
        assertEquals(geometry, button.getUnclippedBoundsInRoot())
        assertTrue(sent.isEmpty())
    }
}
