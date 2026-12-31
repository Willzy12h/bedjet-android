package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.night.CommandOutcome
import io.github.willzy12h.nocturne.night.OutcomeKind
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.plan.WakeProtection
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Clock
import java.time.Duration
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class QuietLakeRoundTripTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 411, 1f) { f, _ ->
        val graph = f.graph
        val now = graph.now()
        runBlocking {
            graph.repository.updateSettings {
                it.copy(wakeProtection = WakeProtection.fromUsualWake(420)).setWakeOverride(now.plusHours(8), now)
            }
        }
    }
    @get:Rule val rules = ui.rules

    @Test fun editingOnePlannedTargetDoesNotSaveTheProfileOrStartAnything() {
        val before = ui.graph.repository.profiles.value
        ui.compose.onNodeWithTag("stage-select-1").performScrollTo().performClick()
        val slider = ui.compose.onNodeWithTag("stage-temp-1").performScrollTo()
        val info = slider.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo]
        val next = if (info.current == info.range.endInclusive) info.current - 1 else info.current + 1
        slider.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(next) }
        ui.waitUntil { ui.model.settings.value.tonightStageFans?.temperatures?.get(0) == next.toInt() }
        assertEquals(before, ui.graph.repository.profiles.value)
        assertNull(ui.graph.repository.activeNight.value)
        ui.compose.onNodeWithTag("stage-select-1").performScrollTo().performClick()
        ui.compose.openTonightDetail()
        ui.compose.onNodeWithTag("lake-edit-saved-preview").performScrollTo().performClick()
        ui.compose.onNodeWithTag("editor-timing").assertExists()
    }

    @Test fun everyLakeSceneHasADistinctReducedMotionFrameThatReplayCanRestore() {
        val stills = mutableSetOf<Int>()
        val bitmap = android.graphics.Bitmap.createBitmap(390, 490, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val pixels = IntArray(390 * 490)
        val directory = System.getenv("LAKE_SCENES_DIR")?.let { java.io.File(it).apply { mkdirs() } }
        try {
            for (scene in LakeScene.entries) {
                val art = LakeIllustration(scene)
                fun frame(time: Float): Int {
                    bitmap.eraseColor(android.graphics.Color.TRANSPARENT)
                    art.paintFrame(canvas, 390f, 490f, time)
                    bitmap.getPixels(pixels, 0, 390, 0, 0, 390, 490)
                    return pixels.contentHashCode()
                }
                val still = frame(scene.still)
                assertTrue(scene.name, stills.add(still))
                if (directory != null) java.io.File(directory, "${scene.name}.png").outputStream().use {
                    assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
                }
                assertNotEquals(scene.name, still, frame(.2f))
                assertEquals(scene.name, still, frame(scene.still))
            }
        } finally { bitmap.recycle() }
    }

    @Test fun eightTapsAreLocalAndDismissible() {
        ui.tab("Remote")
        val remote = ui.compose.onNodeWithTag("remote-landscape")
        remote.assertExists()
        ui.compose.onNodeWithTag("lake-brand").performClick()
        remote.assertExists()
        repeat(6) { ui.compose.onNodeWithTag("lake-brand").performClick() }
        ui.compose.onNodeWithTag("lake-moment").assertDoesNotExist()
        ui.compose.onNodeWithTag("lake-brand").performClick()
        ui.compose.onNodeWithTag("lake-moment").assertExists()
        ui.compose.onNodeWithText(ui.s(R.string.lake_close)).performClick()
        ui.compose.onNodeWithTag("lake-moment").assertDoesNotExist()
        remote.assertExists()
        assertNull(ui.graph.repository.activeNight.value)
    }

    @Test fun gradualFanIsAnExplicitPreferenceAndEditingItCannotStartARun() {
        val c = ui.compose
        val repo = ui.graph.repository
        val initial = ui.graph.link.status.value
        assertFalse(repo.settings.value.gradualFan)
        ui.tab("Settings")
        c.openSettingsPage("bedjet")
        val row = c.onNodeWithTag("fan-gradual").performScrollTo().assertIsDisplayed()
        row.performTouchInput { click() }
        ui.waitUntil { ui.model.settings.value.gradualFan }
        c.activityRule.scenario.recreate()
        c.onNodeWithTag("fan-gradual").performScrollTo().assertIsDisplayed()
        c.onNodeWithText(c.activity.getString(R.string.fan_gradual_on), useUnmergedTree = true).assertExists()
        assertTrue(repo.settings.value.gradualFan)
        assertEquals(initial, ui.graph.link.status.value)
        assertNull(repo.activeNight.value)
    }

    @Test fun appearancePreviewsTilesWithoutStartingAnything() {
        ui.tab("Settings")
        ui.compose.openSettingsPage("appearance")
        fun tap(tag: String) = ui.compose.onNodeWithTag(tag).performScrollTo().performClick()
        tap("lake-widgets")
        for (n in 1..4) {
            tap("widget-columns-$n")
            tap("widget-rows-${5 - n}")
            ui.compose.onNodeWithTag("sample-size").assertTextEquals("$n × ${5 - n}")
        }
        tap("widget-wallpaper")
        assertNull(ui.graph.repository.activeNight.value)
    }

    @Test fun napEditingDoesNotStartANapOrReplaceTheSavedPlan() {
        val before = ui.graph.repository.settings.value.napPreset
        ui.compose.onNodeWithTag("quick-nap-options").performScrollTo().performClick()
        ui.compose.onNodeWithTag("nap-edit-stages").performScrollTo().performClick()
        ui.compose.onNodeWithTag("nap-preview").performScrollTo().assertIsDisplayed()
        ui.compose.onNodeWithText(ui.s(R.string.feature_cancel)).performClick()
        assertEquals(before, ui.graph.repository.settings.value.napPreset)
        assertNull(ui.graph.repository.activeNight.value)
    }

    @Test fun runningTemperatureChangeRequiresAReportedRevisionAndKeepsTheWakeAndProfile() {
        val repo = ui.graph.repository
        val saved = repo.profiles.value
        ui.compose.onNodeWithTag("tonight-start").performScrollTo().performTouchInput { click() }
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val before = requireNotNull(repo.activeNight.value)
        ui.compose.onNodeWithTag("stage-select-1").performScrollTo().performClick()
        val slider = ui.compose.onNodeWithTag("stage-temp-1").performScrollTo().assertIsEnabled()
        val range = slider.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo]
        val next = if (range.current == range.range.endInclusive) range.current - 1 else range.current + 1
        slider.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) { it(next) }
        ui.waitUntil { repo.activeNight.value?.revision == before.revision + 1 &&
            repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val after = requireNotNull(repo.activeNight.value)
        assertEquals(before.recordId, after.recordId)
        assertEquals(before.wakeAt, after.wakeAt)
        assertEquals(next.toInt(), after.applied.programSteps.first().temperature)
        assertEquals(next.toInt(), ui.graph.link.latestSourcedStatus()?.status?.targetTemperature)
        assertEquals(saved, repo.profiles.value)
        assertTrue(after.wakeLocked)
    }

    @Test fun aShortNoticeCannotHideOrInterceptStopTracking() {
        val c = ui.compose
        val active = ui.graph.repository.activeNight
        c.onNodeWithTag("tonight-start").performTouchInput { click() }
        ui.waitUntil { active.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        c.mainClock.advanceTimeBy(300)
        val started = requireNotNull(active.value)
        val stop = c.onNode(hasText(ui.s(R.string.runtime_command_stop_tracking)) and hasClickAction())
        fun fixed() = listOf("tonight-hero", "tonight-end-night", "night-bar").map { c.onNodeWithTag(it).getUnclippedBoundsInRoot() }
        val original = fixed()
        val message = ui.s(R.string.checkin_saved_message)
        c.runOnIdle { ui.model.report(CommandOutcome(OutcomeKind.LOCAL, message)) }
        ui.waitUntil { c.onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty() }
        c.mainClock.advanceTimeBy(300)
        ui.renderPendingFrames()
        val notice = c.onNodeWithTag("feedback-bubble").assertIsDisplayed()
        val pill = notice.fetchSemanticsNode().boundsInRoot
        val details = c.onNodeWithTag("tonight-detail-toggle")
        val before = details.fetchSemanticsNode().boundsInRoot
        ui.capture("short-notice")
        assertEquals("A message must not change the layout of the running plan", original, fixed())
        val content = c.onNodeWithTag("tonight-content").fetchSemanticsNode().boundsInRoot
        assertTrue("The scroll viewport $content should end above the notice $pill", content.bottom <= pill.top)
        assertFalse("A short notice $pill covers Details $before", before.overlaps(pill))
        val fullHeight = details.fetchSemanticsNode().size.height
        assertTrue("The reference layout must keep the full Details outline in view before scrolling",
            before.height >= fullHeight - 1)
        details.performScrollTo().assertIsDisplayed()
        val action = details.fetchSemanticsNode()
        val scale = action.layoutInfo.density.density
        val visible = action.boundsInRoot
        assertTrue("Show the entire target above the notice: $visible vs $pill",
            visible.height >= 48f * scale - 1 && visible.bottom <= pill.top)
        val dismiss = c.onNode(hasText(message) and hasClickAction()).fetchSemanticsNode().touchBoundsInRoot
        assertTrue("The short dismiss target should be at least 48 dp", dismiss.height >= 48f * scale - 1)
        assertFalse("Notice and recovery taps must be independent", action.touchBoundsInRoot.overlaps(dismiss))
        ui.capture("notice-after-scroll")
        // Use the edge closest to the notice. Never dismiss the notice to reach this button.
        c.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(visible.center.x, visible.bottom - scale)) }
        c.onNodeWithTag("programme-details").assertIsDisplayed()
        ui.checkControl(stop, "Stop tracking inside programme details").performTouchInput { click() }
        c.onNode(hasText(ui.s(R.string.recovery_stop_tracking_title)) and hasAnyAncestor(isDialog())).assertIsDisplayed()
        assertEquals(started.recordId, active.value?.recordId)
    }

    @Test fun feedbackStaysBelowTheProfileListAndWeeklySchedule() {
        val c = ui.compose
        ui.tab("Profiles")
        val choices = listOf(R.string.stage_equal_width, R.string.stage_duration_width).map {
            val node = c.onNode(hasText(ui.s(it)) and hasClickAction()).fetchSemanticsNode()
            val d = node.layoutInfo.density.density
            node.touchBoundsInRoot.also { bounds -> assertTrue("Profile scale target: $bounds", bounds.height >= 48f * d - 1) }
        }
        assertFalse(choices.first().overlaps(choices.last()))
        val message = ui.snackbar()
        fun clear(label: String) {
            val bottom = c.onNodeWithTag("feedback-bubble").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
            val vertical = SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange)
            val list = c.onNode(vertical).fetchSemanticsNode().boundsInRoot
            assertTrue("$label must scroll above the message: $list vs $bottom", list.bottom <= bottom)
            c.onNodeWithText(message).assertIsDisplayed()
        }
        clear("Profiles")
        c.onNodeWithTag("profiles-weekly-schedule").performTouchInput { click() }
        c.onNodeWithTag("weekly-back").assertIsDisplayed()
        clear("Weekly schedule")
        c.onNodeWithTag("weekly-automatic").performScrollTo().assertIsDisplayed()
        c.onNodeWithText(message).assertIsDisplayed()
    }

    @Test fun guardedStartEndResumeKeepsTheCapturedWake() {
        val graph = ui.graph
        val repo = graph.repository
        val expectedWake = graph.now().plusHours(8).toInstant()
        val original = repo.profiles.value
        fun tap(tag: String) {
            ui.compose.onNodeWithTag(tag).performScrollTo().assertIsEnabled().performTouchInput { click() }
        }
        fun confirmed() {
            ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
            val active = requireNotNull(repo.activeNight.value)
            assertTrue(active.wakeLocked)
            assertFalse(active.isNap)
            assertEquals(expectedWake, ZonedDateTime.parse(active.wakeAt).toInstant())
            assertNotNull(graph.link.status.value?.extra?.programStep)
        }
        tap("tonight-start")
        confirmed()
        // The card itself confirms Start. No duplicate bubble may hide the lower programme.
        val started = hasText("started. Waking you", substring = true)
        fun assertRunning() {
            ui.waitUntil { ui.compose.onAllNodes(hasTestTag("tonight-hero-status") and
                hasText(ui.s(R.string.lake_running))).fetchSemanticsNodes().isNotEmpty() }
            ui.compose.onNodeWithTag("tonight-hero-status").assertIsDisplayed()
            ui.compose.onNodeWithTag("tonight-hero-step").assertTextContains("Step ", substring = true)
            ui.compose.onNode(started).assertDoesNotExist()
        }
        assertRunning()
        ui.capture("night-started")
        graph.clock = Clock.offset(graph.clock, Duration.ofSeconds(95))
        tap("tonight-end-night")
        val dialog = hasAnyAncestor(isDialog())
        ui.compose.onNode(hasText(ui.s(R.string.guard_confirm)) and hasClickAction() and dialog).performClick()
        ui.waitUntil { repo.activeNight.value == null && repo.runtime.value.resumeOffer != null && !ui.model.busy.value }
        assertEquals(Mode.STANDBY, graph.link.status.value?.mode)
        ui.compose.runOnIdle { runBlocking { repo.updateSettings { it.clearWakeOverride() } } }
        ui.renderPendingFrames()
        ui.compose.onNodeWithTag("tonight-resume-time").assertTextEquals(Format.clock(expectedWake.atZone(graph.now().zone))).assertHasNoClickAction()
        ui.compose.onNodeWithTag("tonight-resume").assertHasClickAction().assert(SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, ui.s(R.string.review_original_wake) + " " + Format.clock(expectedWake.atZone(graph.now().zone))))
        ui.compose.onNodeWithTag("tonight-start").assertTextEquals(ui.s(R.string.quiet_confirm_wake))
        ui.compose.mainClock.advanceTimeBy(500)
        ui.compose.onNode(started).assertDoesNotExist()
        ui.compose.onNodeWithText(ui.s(R.string.lake_stopped)).assertIsDisplayed()
        ui.compose.onNodeWithText(ui.s(R.string.tonight_running_off_confirmed)).assertDoesNotExist()
        ui.compose.onNodeWithText(ui.s(R.string.tonight_running_night_ended)).assertDoesNotExist()
        ui.capture("night-stopped")
        ui.compose.onNodeWithText(ui.s(R.string.runtime_off)).assertDoesNotExist()
        ui.compose.onNodeWithTag("tonight-off-confirmed").assertDoesNotExist()
        assertNotNull(repo.runtime.value.resumeOffer)
        assertEquals(Mode.STANDBY, graph.link.status.value?.mode)
        tap("tonight-resume")
        confirmed()
        assertNull(repo.runtime.value.resumeOffer)
        assertEquals(original, repo.profiles.value)
        ui.compose.mainClock.advanceTimeBy(500)
        assertRunning()
        ui.compose.onNode(hasText("Resumed the rest of", substring = true)).assertDoesNotExist()
        ui.capture("night-resumed")
    }

    @Test fun queuedStartKeepsItsGeometryUntilConfirmationAndResumeKeepsTheOriginalWake() {
        val graph = ui.graph
        val repo = graph.repository
        val c = ui.compose
        val originalWake = graph.now().plusHours(8)
        val originalProfiles = repo.profiles.value
        val frames = mutableMapOf<String, List<androidx.compose.ui.unit.DpRect>>()
        fun tag(id: String) = c.onNodeWithTag(id)
        fun sample(state: String, primary: String) {
            ui.renderPendingFrames()
            val rects = listOf("tonight-hero", primary, "night-bar").map { tag(it).getUnclippedBoundsInRoot() }
            println("Lake geometry $state $rects")
            frames[state] = rects
            ui.capture("sequence-$state")
        }
        sample("ready", "tonight-start")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val holder = graph.scope.launch { graph.actions.exclusive { entered.complete(Unit); release.await() } }
        try {
            ui.waitUntil { entered.isCompleted }
            tag("tonight-start").performTouchInput { click() }
            ui.waitUntil { graph.actions.busy.value.queuedCount > 0 }
            sample("queued", "tonight-start")
            c.onNodeWithText(ui.s(R.string.lake_running)).assertDoesNotExist()
            assertNull(repo.activeNight.value)
        } finally {
            release.complete(Unit)
            ui.waitUntil { holder.isCompleted }
        }
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        sample("running", "tonight-end-night")
        graph.clock = Clock.offset(graph.clock, Duration.ofSeconds(93))
        tag("tonight-end-night").performTouchInput { click() }
        c.onNode(hasText(ui.s(R.string.guard_confirm)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        ui.waitUntil { repo.activeNight.value == null && repo.runtime.value.resumeOffer != null && !ui.model.busy.value }
        val offer = requireNotNull(repo.runtime.value.resumeOffer)
        val nextWake = originalWake.plusMinutes(90)
        c.runOnIdle { runBlocking { repo.updateSettings { it.setWakeOverride(nextWake, graph.now()) } } }
        sample("stopped", "tonight-start")
        tag("tonight-hero-wake").assertTextEquals(Format.clock(nextWake))
        tag("tonight-off-confirmed").assertDoesNotExist()
        tag("tonight-change").assertIsDisplayed().assertTextEquals(ui.s(R.string.tonight_set_wake))
        tag("tonight-start").assertTextEquals(ui.s(R.string.tonight_start_now))
        assertEquals(offer, repo.runtime.value.resumeOffer)
        tag("tonight-resume").performTouchInput { click() }
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        sample("resumed", "tonight-end-night")
        assertEquals(originalWake.toInstant(), ZonedDateTime.parse(repo.activeNight.value?.wakeAt).toInstant())
        assertEquals(originalProfiles, repo.profiles.value)
        val initial = frames.getValue("ready")
        frames.forEach { (name, bounds) ->
            bounds.forEachIndexed { index, r ->
                val expected = initial[index]
                assertEquals("$name row $index top", expected.top.value, r.top.value, 1f)
                assertEquals("$name row $index left", expected.left.value, r.left.value, 1f)
                assertEquals("$name row $index width", expected.right.value, r.right.value, 1f)
                if (index != 2) assertEquals("$name row $index bottom", expected.bottom.value, r.bottom.value, 1f)
            }
        }
    }

    @Test fun stopThenCancelAndChooseADifferentWakeInTheNativePickerForANewNight() {
        val graph = ui.graph
        val c = ui.compose
        val repo = graph.repository
        fun tap(tag: String) = c.onNodeWithTag(tag).performScrollTo().performTouchInput { click() }
        fun confirmed() = ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        val first = graph.now().plusHours(8).withMinute(15)
        c.runOnIdle { runBlocking { repo.updateSettings { it.setWakeOverride(first, graph.now()) } } }
        ui.renderPendingFrames()
        tap("tonight-start")
        confirmed()
        graph.clock = Clock.offset(graph.clock, Duration.ofSeconds(92))
        tap("tonight-end-night")
        c.onNode(hasText(ui.s(R.string.guard_confirm)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        ui.waitUntil { repo.activeNight.value == null && repo.runtime.value.resumeOffer != null && !ui.model.busy.value }
        val offer = requireNotNull(repo.runtime.value.resumeOffer)
        // A confirmed end consumes the original wake. Clear a new draft without changing that offer.
        assertNull(repo.settings.value.resolveWakeOverride(graph.now()))
        c.runOnIdle { runBlocking { repo.updateSettings { it.setWakeOverride(first.plusMinutes(15), graph.now()) } } }
        ui.renderPendingFrames()
        tap("tonight-wake-source")
        tap("tonight-clear-wake")
        ui.waitUntil { repo.settings.value.resolveWakeOverride(graph.now()) == null }
        for (positive in listOf(false, true)) {
            tap("tonight-fixed-wake")
            c.onNodeWithText(ui.s(R.string.wake_exact_time)).performClick()
            val picker = org.robolectric.shadows.ShadowDialog.getLatestDialog() as android.app.TimePickerDialog
            c.runOnUiThread {
                picker.updateTime(8, 45)
                picker.getButton(if (positive) android.content.DialogInterface.BUTTON_POSITIVE
                    else android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
            }
            ui.renderPendingFrames()
            assertEquals(offer, repo.runtime.value.resumeOffer)
            if (!positive) assertNull(repo.settings.value.resolveWakeOverride(graph.now()))
        }
        val next = first.withHour(8).withMinute(45)
        ui.waitUntil { repo.settings.value.resolveWakeOverride(graph.now()) != null }
        c.onNodeWithTag("tonight-hero-wake").assertTextEquals(Format.clock(next))
        c.onNodeWithTag("tonight-resume-time").assertTextEquals(Format.clock(first)).assertHasNoClickAction()
        c.onNodeWithTag("tonight-resume").assertHasClickAction().assert(SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, ui.s(R.string.review_original_wake) + " " + Format.clock(first)))
        // The guard uses Android uptime, independent of the Compose animation clock.
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(650))
        tap("tonight-start")
        confirmed()
        val replacement = requireNotNull(repo.activeNight.value)
        assertNotEquals(offer.night.recordId, replacement.recordId)
        assertEquals(next.toInstant(), ZonedDateTime.parse(replacement.wakeAt).toInstant())
        assertTrue(replacement.wakeLocked)
    }

    private fun remoteMode(mode: Mode) {
        ui.compose.onNodeWithTag("remote-mode-${mode.name}").performScrollTo().assertIsEnabled().performTouchInput { click() }
    }

    /** Hold the real command lock so the taps arrive while Off is pending, without sleeps. */
    private fun pendingRemoteOff(whileStopped: () -> Unit) {
        val graph = ui.graph
        ui.compose.openRemote()
        remoteMode(Mode.COOL)
        ui.waitUntil { !ui.model.busy.value && graph.link.status.value?.mode == Mode.COOL }
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val holder = graph.scope.launch { graph.actions.exclusive { entered.complete(Unit); release.await() } }
        try {
            ui.waitUntil { entered.isCompleted }
            remoteMode(Mode.STANDBY)
            ui.waitUntil { ui.model.connectingCommand.value?.off == true }
            whileStopped()
            assertEquals(Mode.COOL, graph.link.status.value?.mode)
            assertEquals(1, graph.actions.busy.value.queuedCount)
        } finally {
            release.complete(Unit)
            ui.waitUntil { holder.isCompleted }
        }
        ui.waitUntil { !ui.model.busy.value && ui.model.connectingCommand.value == null }
    }

    @Test fun afterOffTheLastDeliberateTapCanRunOnceWithoutReplayingThePreviousOne() {
        val graph = ui.graph
        val before = graph.repository.runtime.value.generation
        pendingRemoteOff {
            remoteMode(Mode.HEAT)
            remoteMode(Mode.DRY)
            ui.compose.onNodeWithTag("remote-progress").assertTextEquals(ui.s(R.string.remote_after_off, ui.s(Format.modeNameRes(Mode.DRY))))
        }
        ui.waitUntil { !ui.model.busy.value && graph.link.status.value?.mode == Mode.DRY }
        // Exactly Cool, Off, Dry. No Heat or duplicate starting command.
        assertEquals(before + 3, graph.repository.runtime.value.generation)
        assertNull(graph.repository.activeNight.value)
    }

    @Test fun afterOffASecondOffCancelsTheNewIntent() {
        pendingRemoteOff {
            remoteMode(Mode.HEAT)
            remoteMode(Mode.STANDBY)
        }
        assertEquals(Mode.STANDBY, ui.graph.link.status.value?.mode)
    }

    @Test fun afterOffTheNewIntentCannotFollowTheUserOutOfRemote() {
        pendingRemoteOff {
            remoteMode(Mode.HEAT)
            ui.tab("Tonight")
            ui.compose.onNodeWithTag("remote-mode-HEAT").assertDoesNotExist()
        }
        assertEquals(Mode.STANDBY, ui.graph.link.status.value?.mode)
    }

    @Test fun afterOffASlowStopDoesNotLeadToAnUnexpectedRestart() {
        val actions = ui.graph.actions
        val actual = actions.elapsedMs
        try {
            var clock = actual()
            actions.elapsedMs = { clock }
            pendingRemoteOff {
                remoteMode(Mode.DRY)
                clock += 2_000L
            }
            assertEquals(Mode.STANDBY, ui.graph.link.status.value?.mode)
        } finally { actions.elapsedMs = actual }
    }

    @Test fun pendingOffWinsOverRepeatedStartAndAllowsANewRequest() {
        val graph = ui.graph
        val c = ui.compose
        val repo = graph.repository
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val holder = graph.scope.launch { graph.actions.exclusive { entered.complete(Unit); release.await() } }
        try {
            ui.waitUntil { entered.isCompleted }
            c.onNodeWithTag("tonight-start").performTouchInput { doubleClick() }
            ui.waitUntil { graph.actions.busy.value.queuedCount > 0 }
            assertEquals(1, graph.actions.busy.value.queuedCount)
            c.onNodeWithTag("tonight-pending-off").assertIsEnabled().performTouchInput { click() }
            ui.waitUntil { ui.model.connectingCommand.value?.off == true }
        } finally {
            release.complete(Unit)
            ui.waitUntil { holder.isCompleted }
        }
        ui.waitUntil { !ui.model.busy.value && graph.link.status.value?.mode == Mode.STANDBY }
        assertNull(repo.activeNight.value)
        assertNull(repo.runtime.value.resumeOffer)
        assertNull(ui.model.connectingCommand.value)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(800))
        c.onNodeWithTag("tonight-start").performTouchInput { click() }
        ui.waitUntil { repo.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
    }

    @Test fun aWarningIsNotDiscardedWhenANightStarts() {
        val text = "An earlier request could not be confirmed"
        ui.compose.runOnIdle { ui.model.report(CommandOutcome(OutcomeKind.UNKNOWN, text)) }
        ui.waitUntil { ui.compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        ui.compose.onNodeWithTag("tonight-start").performTouchInput { click() }
        ui.waitUntil { ui.graph.repository.activeNight.value?.confidence == Confidence.CONFIRMED && !ui.model.busy.value }
        ui.compose.mainClock.advanceTimeBy(500)
        ui.compose.onNodeWithText(text).assertIsDisplayed()
    }
}
