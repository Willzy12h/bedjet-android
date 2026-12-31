package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.AppliedProgram
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.night.ResumeOffer
import io.github.willzy12h.nocturne.core.plan.PlanCompiler
import io.github.willzy12h.nocturne.core.store.EventKind
import io.github.willzy12h.nocturne.core.store.HistoryEvent
import io.github.willzy12h.nocturne.core.store.NightRecord
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** MainActivity with the real layout, synthetic repository, clock and Demo link. */
abstract class QuietLakeLayout(private val width: Int, private val scale: Float, hasSavedTarget: Boolean = false) {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, width, scale) { f, _ ->
        // The smaller viewport models a returning user. All commands still go to Demo.
        if (hasSavedTarget) runBlocking {
            f.graph.repository.updateSettings { it.copy(targetDevice = "02:00:00:00:00:01") }
        }
        if (scale > 1f) runBlocking {
            val repo = f.graph.repository
            repo.saveProfile(repo.tonightsProfile()!!.copy(name = "Warm start, especially cool night before work"))
        }
    }
    @get:Rule val rules = ui.rules
    private fun tag(id: String) = ui.compose.onNodeWithTag(id)
    private fun target(node: SemanticsNodeInteraction): Rect {
        val n = node.assertHasClickAction().fetchSemanticsNode()
        val r = n.touchBoundsInRoot
        val dp = ui.compose.density.density
        assertTrue("Small target ${n.config} $r", r.width >= 48*dp-1 && r.height >= 48*dp-1)
        return r
    }

    @Test fun napAndResumeHaveSeparateTargetsBelowTheProgramme() {
        ui.renderPendingFrames()
        val compose = ui.compose
        val start = compose.onNode(hasClickAction() and hasText(ui.s(R.string.tonight_start_now)))
        val set = compose.onNode(hasClickAction() and hasText(ui.s(R.string.tonight_set_wake)))
        val edit = tag("quick-nap-options")
        val nap = tag("quick-nap-start")
        val resume = compose.onNodeWithText(ui.s(R.string.tonight_resume_night))
        val density = compose.density.density
        fun report(label: String) {
            ui.capture("home-$width-${compose.activity.resources.configuration.screenHeightDp}-$scale-$label")
            val bounds = listOf("tonight-content", "tonight-hero", "quick-nap-start", "quick-nap-options",
                "tonight-card", "night-bar", "main-navigation").associateWith {
                tag(it).getUnclippedBoundsInRoot()
            }
            println("QuietLake $width $scale $label $bounds")
        }
        report("idle")
        resume.assertDoesNotExist()
        val original = listOf(nap, edit).map { it.getUnclippedBoundsInRoot() }
        val repo = ui.graph.repository
        val now = ui.graph.now()
        val profile = repo.tonightsProfile()!!
        val wake = now.plusHours(8)
        val plan = PlanCompiler.compile(profile, now, wake)
        val night = ActiveNight("lake", profile.id, now.toString(), wake.toString(), false, 2,
            plan.wakeUpStart.toString(), plan.end.toString(), deviceId = "demo", profile = profile,
            applied = AppliedProgram.from(plan), confidence = Confidence.CONFIRMED)
        compose.runOnIdle { runBlocking {
            repo.updateSettings { it.copy(napPreset = it.napPreset.copy(durationMinutes = 180)) }
            repo.updateRuntime { it.copy(resumeOffer = ResumeOffer(night, night.applied.steps, now.toString(),
                now.plusMinutes(15).toString(), it.generation)) }
        } }
        ui.renderPendingFrames()
        resume.assertExists()
        report("resume")
        assertEquals(original, listOf(nap, edit).map { it.getUnclippedBoundsInRoot() })
        if (scale > 1f) {
            // The new plan and Resume both end tomorrow. The wake heading distinguishes them
            // without adding text to the longer source or pushing the controls down.
            compose.onNodeWithText(ui.s(R.string.review_new_wake_day, Format.shortDay(wake))).assertExists()
        }
        val rows = listOf(nap, edit, resume)
        if (scale > 1f) { resume.performScrollTo(); ui.capture("larger-text-resume") }
        val touches = rows.map(::target)
        val top = tag("tonight-card").getUnclippedBoundsInRoot().bottom.value
        val bottom = tag("last-night").getUnclippedBoundsInRoot().top.value
        touches.forEachIndexed { i, r ->
            assertTrue("Gap below programme: $top and $r", r.top / density >= top + 5f)
            assertTrue("Gap above history: $bottom and $r", r.bottom / density <= bottom - 5f)
            for (other in touches.drop(i + 1)) assertFalse("Overlapping actions $r $other", r.overlaps(other))
        }
        if (width == 411 && scale == 1f) {
            tag("tonight-stage-values").assertExists()
            val range = tag("tonight-content").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertEquals("Collapsed Tonight scrolls", 0f, range.maxValue(), 1f)
        }
        for (control in listOf(tag("header-readings"), tag("tonight-wake-source"), start, set, nap, edit, resume,
            tag("tonight-change"), tag("tonight-detail-toggle"), tag("tonight-fixed-wake"))) {
            if (control.fetchSemanticsNode().id != tag("header-readings").fetchSemanticsNode().id) control.performScrollTo()
            target(control)
        }
        val graph = tag("night-bar")
        val before = graph.getUnclippedBoundsInRoot().top
        tag("tonight-detail-toggle").performClick()
        compose.waitForIdle()
        assertEquals(before, graph.getUnclippedBoundsInRoot().top)
        tag("night-timeline").assertExists()
        ui.capture("expanded-$width-${compose.activity.resources.configuration.screenHeightDp}-$scale")
        tag("programme-close").performClick()
        target(tag("last-night").performScrollTo())
        compose.onAllNodesWithTag("tonight-pinned").fetchSemanticsNodes().singleOrNull()?.let { pin ->
            val viewport = tag("tonight-content").fetchSemanticsNode().boundsInRoot
            assertTrue("Pinned controls occupy their own row", pin.boundsInRoot.bottom <= viewport.top)
        }
        edit.performScrollTo().performClick()
        tag("nap-custom-duration").assertExists()
        assertNull(repo.activeNight.value)
        assertNotNull(repo.runtime.value.resumeOffer)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class QuietLakeReferenceTest : QuietLakeLayout(411, 1f)

// Reserve 24 dp and 48 dp from the reference display for the status and navigation bars.
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h819dp-xhdpi")
class QuietLakeInsetTest : QuietLakeLayout(411, 1f, hasSavedTarget = true)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h819dp-xhdpi")
class QuietLakeMorningTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, 411, 1f) { f, _ ->
        val graph = f.graph
        graph.clock = Clock.fixed(Instant.parse("2026-10-22T09:00:00Z"), ZoneOffset.UTC)
        val end = graph.now().minusHours(1)
        runBlocking {
            graph.repository.updateSettings { it.copy(targetDevice = "02:00:00:00:00:01") }
            graph.repository.addRecord(NightRecord("prior-night", "profile", "Previous night",
                end.minusHours(8).toString(), end.toString(), false,
                events = listOf(HistoryEvent(end.toString(), EventKind.ENDED, "Ended")), deviceId = "demo"))
        }
    }
    @get:Rule val rules = ui.rules

    @Test fun morningWithAValidNewPlanFitsTheInsetHeightWithOneSelectedStage() {
        val c = ui.compose
        val graph = ui.graph
        val now = graph.now()
        // A shift worker choosing a new night at 09:00. All three recent disclosures exist.
        c.runOnIdle {
            lakeProgramme(ui)
            graph.clock = Clock.fixed(now.toInstant(), now.zone)
            runBlocking { graph.repository.updateSettings { it.setWakeOverride(now.plusHours(8), now) } }
        }
        ui.renderPendingFrames()
        val content = c.onNodeWithTag("tonight-content")
        fun measure() = content.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue() /
            c.density.density
        ui.capture("all-recaps-closed")
        c.onNode(hasText(ui.s(R.string.review_morning)) and
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, ui.s(R.string.weekly_collapsed))).assertExists()
        c.onNodeWithTag("last-night").assertExists()
        c.onNodeWithTag("weekly-recap-toggle").assertExists()
        val closed = measure()
        println("All three disclosures closed at inset height: $closed dp scroll")
        c.onNodeWithTag("stage-select-3").performTouchInput { click() }
        ui.renderPendingFrames()
        ui.capture("all-recaps-with-stage")
        val range = measure()
        println("All three disclosures with an open stage at 411 × 819 dp: $range dp scroll")
        assertEquals("All collapsed on 411dp", 0f, closed, 1f)
        assertEquals("One stage with all three disclosures on 411dp", 0f, range, 1f)
        ui.checkControl(c.onNodeWithTag("weekly-recap-toggle"), "with-stage-and-week", scroll = false)
        c.onNodeWithTag("stage-select-3").assertIsSelected()
        assertNull(graph.repository.activeNight.value)
    }

    @Test fun weeklySummaryExpandsToTheChosenRangeWithoutLosingOlderNights() {
        val c = ui.compose
        val graph = ui.graph
        c.runOnIdle {
            runBlocking {
                for (age in listOf(1L, 2L, 3L, 8L, 21L, 31L)) {
                    val end = graph.now().minusDays(age).minusHours(1)
                    val name = if (age == 1L) "Recorded yesterday" else "Recorded $age days ago"
                    graph.repository.addRecord(NightRecord("record-$age", "profile", name,
                        end.minusHours(8).toString(), end.toString(), false,
                        events = listOf(HistoryEvent(end.toString(), EventKind.ENDED, "Ended")), deviceId = "demo"))
                }
            }
        }
        fun tap(name: String) {
            c.onNodeWithTag(name).performScrollTo().performClick()
            ui.renderPendingFrames()
        }
        ui.renderPendingFrames()
        tap("weekly-recap-toggle")
        c.onNodeWithTag("week-range-7").assertIsSelected()
        c.onNodeWithTag("week-session-2").assertExists()
        c.onNodeWithTag("week-session-3").assertDoesNotExist()
        tap("week-sessions-all")
        c.onNodeWithTag("week-session-3").assertExists()
        // DemoSleep supplies a tracker night on every date, including dates
        // without a BedJet report. Count the dates, not just the seeded records.
        c.onNodeWithTag("week-session-6").assertTextContains("16 Oct", substring = true)
        c.onNodeWithTag("week-session-7").assertDoesNotExist()
        for (days in listOf(14, 30, 7)) {
            tap("week-range-$days")
            c.onNodeWithTag("week-range-$days").assertIsSelected()
            c.onNodeWithTag("week-session-3").assertDoesNotExist()
            ui.capture("recap-$days")
            tap("week-sessions-all")
            val oldest = graph.now().minusDays(days.toLong() - 1).format(java.time.format.DateTimeFormatter.ofPattern("d MMM"))
            c.onNodeWithTag("week-session-${days - 1}").assertTextContains(oldest, substring = true)
            c.onNodeWithTag("week-session-$days").assertDoesNotExist()
        }
        tap("weekly-recap-toggle")
        c.onNodeWithTag("week-session-0").assertDoesNotExist()
        assertNull(graph.repository.activeNight.value)
    }

    @Test fun recapAndHistoryHaveIndependentTargetsAndNeitherCoversNap() {
        ui.renderPendingFrames()
        val recap = ui.compose.onNode(hasText(ui.s(R.string.review_morning)) and
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, ui.s(R.string.weekly_collapsed)))
        val history = ui.compose.onNodeWithTag("last-night")
        val nap = ui.compose.onNodeWithTag("quick-nap-start")
        val range = ui.compose.onNodeWithTag("tonight-content").fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange]
        println("Morning at inset height, scroll range in pixels: ${range.maxValue()}")
        ui.capture("morning-with-insets")
        ui.checkControl(recap, "Recap in the morning").assertHasClickAction()
        ui.checkControl(history, "History in the morning").assertHasClickAction()
        val a = recap.getUnclippedBoundsInRoot()
        assertTrue(nap.getUnclippedBoundsInRoot().bottom < a.top)
        val b = history.getUnclippedBoundsInRoot()
        assertTrue("History and recap targets are separate", a.bottom < b.top || a.right < b.left)
        assertTrue(nap.getUnclippedBoundsInRoot().bottom < b.top)
        recap.performScrollTo().performTouchInput { click() }
        ui.compose.onNodeWithTag("morning-hero").assertExists()
        assertNull(ui.graph.repository.activeNight.value)
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xhdpi")
class QuietLakeMediumTest : QuietLakeLayout(390, 1f)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class QuietLakeNarrowTest : QuietLakeLayout(360, 1f)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class QuietLakeLargeTextTest : QuietLakeLayout(360, 1.6f)
