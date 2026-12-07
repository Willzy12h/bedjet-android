package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.test.*
import androidx.core.content.edit
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.store.EventKind
import io.github.willzy12h.nocturne.core.store.HistoryEvent
import io.github.willzy12h.nocturne.core.store.NightRecord
import io.github.willzy12h.nocturne.core.store.deviceId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class TonightMorningRecapLayoutTest {
    private val ui = LargeTextActivityFixture(FixtureLook.MIDNIGHT, widthDp = 411, fontScale = 1f) { fixture, _ ->
        val graph = fixture.graph
        graph.context.getSharedPreferences("tonight-display", android.content.Context.MODE_PRIVATE)
            .edit { remove("morning-recap-expanded") }
        graph.clock = Clock.fixed(Instant.parse("2026-10-22T09:00:00Z"), ZoneOffset.UTC)
        val now = graph.now()
        val end = now.minusHours(1)
        val repo = graph.repository
        runBlocking {
            repo.updateSettings { it.setWakeOverride(now.plusHours(7), now) }
            repo.addRecord(NightRecord("last-night", "profile", "Last night's programme",
                end.minusHours(8).toString(), end.toString(), false,
                events = listOf(HistoryEvent(end.toString(), EventKind.ENDED, "Ended")),
                deviceId = requireNotNull(repo.settings.value.deviceId())))
        }
    }
    @get:Rule val rules = ui.rules

    @Test fun thePlanAndStartPrecedeTheRecapAndItsChoiceIsRemembered() {
        val plan = ui.compose.onNodeWithTag("tonight-card")
        val start = ui.compose.onNode(hasText(ui.s(R.string.tonight_start_now)) and hasClickAction())
        val show = ui.compose.onNodeWithText(ui.s(R.string.midnight_show_recap))
        val hide = ui.compose.onNodeWithText(ui.s(R.string.midnight_hide_recap))
        val recap = ui.compose.onNodeWithTag("morning-hero")
        start.assertIsEnabled().assertIsDisplayed()
        val nap = ui.compose.onNodeWithTag("quick-nap-options")
        val viewport = ui.compose.onNodeWithTag("tonight-content").getUnclippedBoundsInRoot()
        val recapControl = show.getUnclippedBoundsInRoot()
        assertTrue("Collapsed recap $recapControl and Quick nap ${nap.getUnclippedBoundsInRoot()} must fit in $viewport." +
            "\n${ui.compose.onRoot().printToString()}", recapControl.bottom <= viewport.bottom)
        nap.assertIsDisplayed()
        show.assertIsDisplayed()
        recap.assertDoesNotExist()
        assertTrue(plan.getUnclippedBoundsInRoot().bottom < show.getUnclippedBoundsInRoot().top)
        show.performScrollTo().performClick()
        recap.performScrollTo().assertIsDisplayed()

        ui.compose.activityRule.scenario.recreate()
        start.performScrollTo().assertIsEnabled().assertIsDisplayed()
        recap.assertExists()
        hide.performScrollTo().performClick()
        recap.assertDoesNotExist()

        ui.compose.activityRule.scenario.recreate()
        start.performScrollTo().assertIsEnabled().assertIsDisplayed()
        show.assertExists()
        recap.assertDoesNotExist()
    }
}
