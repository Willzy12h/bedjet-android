package io.github.willzy12h.nocturne.ui

import androidx.compose.ui.test.*
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.store.NightRecord
import io.github.willzy12h.nocturne.core.store.SLEEP_SECTIONS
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
@Config(sdk = [34], qualifiers = "w360dp-h800dp-notnight-xhdpi")
class SleepPageTest {
    private val ui = LargeTextActivityFixture(FixtureLook.SIMPLE_MIDNIGHT)
    @get:Rule val rules = ui.rules

    @Test fun hiddenSectionsKeepTheirPlaceWhenTheShownOnesMove() {
        val saved = listOf("trend", "nights", "noticed", "figures", "history")
        assertEquals(listOf("figures", "nights", "noticed", "trend", "history"),
            mergeSectionOrder(saved, listOf("figures", "nights", "trend", "history")))
        assertEquals(saved, mergeSectionOrder(saved, listOf("trend", "nights", "figures", "history")))
    }

    @Test fun theDemoSleepPageShowsEverySectionAndTheRangeSwitch() {
        ui.tab("Sleep")
        ui.compose.onNodeWithTag("sleep-range").assertExists()
        ui.compose.onNodeWithTag("sleep-trend").assertExists()
        val list = ui.compose.onNodeWithTag("sleep-list")
        for (id in listOf("stages", "figures", "timeline", "history")) {
            list.performScrollToKey(id)
            ui.compose.onNodeWithTag("sleep-section-$id").assertExists()
        }
    }

    @Test fun theRangeSwitchIsSaved() {
        ui.tab("Sleep")
        ui.compose.onNode(hasText("30 days") and hasClickAction() and hasAnyAncestor(hasTestTag("sleep-range"))).performClick()
        ui.waitUntil { ui.graph.repository.settings.value.sleepRangeDays == 30 }
    }

    @Test fun withoutATrackerTheRangeCountsAndBedJetEvidenceStayVisible() {
        val now = ui.graph.now()
        val start = now.minusDays(2)
        val standby = start.plusMinutes(90)
        ui.compose.runOnUiThread { runBlocking {
            ui.graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = "ble:AA:BB:CC:DD:EE:11",
                historyKeepDays = 90, sleepRangeDays = 7, platform = it.platform.copy(healthSleepOverlay = false)) }
            for (age in listOf(2L, 20L, 60L)) {
                val at = now.minusDays(age)
                val started = io.github.willzy12h.nocturne.core.store.HistoryEvent(at.toString(),
                    io.github.willzy12h.nocturne.core.store.EventKind.STARTED, "Programme confirmed")
                ui.graph.repository.addRecord(NightRecord("run-$age", "p", "Run $age", at.toString(),
                    at.plusHours(2).toString(), false, events = listOf(started), bedJetRunConfirmed = true,
                    standbyObservedAt = at.plusMinutes(90).toString(), isNap = age == 2L))
            }
        } }
        ui.tab("Sleep")
        ui.compose.onNodeWithText("1 BedJet record").assertExists()
        fun verifyRow(count: Int) {
            ui.compose.onNodeWithTag("sleep-list").performScrollToKey("trend")
            ui.compose.onNodeWithText("No tracker sleep stages in this range.").assertExists()
            ui.compose.onNodeWithTag("sleep-trend-bars").assertDoesNotExist()
            val label = if (count == 1) "1 date with a saved record." else "$count dates with saved records."
            ui.compose.onNodeWithTag("sleep-bedjet-use").assertContentDescriptionEquals("BedJet use. $label")
        }
        verifyRow(1)
        for ((range, count) in listOf(30 to 2, 90 to 3)) {
            ui.compose.onNodeWithTag("sleep-list").performScrollToKey("header")
            ui.compose.onNode(hasText("$range days") and hasClickAction() and hasAnyAncestor(hasTestTag("sleep-range"))).performClick()
            ui.waitUntil { ui.graph.repository.settings.value.sleepRangeDays == range }
            ui.compose.onNodeWithText("$count BedJet records").assertExists()
            verifyRow(count)
        }
        ui.compose.onNodeWithTag("sleep-list").performScrollToKey("history")
        ui.compose.onNodeWithText("Start confirmed at ${Format.dayClock(start)}.", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        ui.compose.onNodeWithText("Standby observed at ${Format.dayClock(standby)}.", useUnmergedTree = true).assertExists()
    }

    @Test fun movingASectionWithTheAccessibilityActionSavesTheOrder() {
        ui.tab("Sleep")
        val actions = ui.compose.onNodeWithTag("sleep-section-trend").fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsActions.CustomActions]
        ui.compose.runOnUiThread { actions.first { it.label == "Move section down" }.action() }
        ui.waitUntil { ui.graph.repository.settings.value.normalisedSleepOrder().indexOf("trend") == 1 }
        assertEquals(SLEEP_SECTIONS.toSet(), ui.graph.repository.settings.value.normalisedSleepOrder().toSet())
    }

    @Test fun shorteningTheKeepPeriodAsksFirstThenDeletesOlderNights() {
        val now = ui.graph.now()
        ui.compose.runOnUiThread { runBlocking {
            // Demo mode never changes saved nights, so these controls only work with a real BedJet chosen.
            ui.graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = null) }
            ui.graph.repository.addRecord(NightRecord("old", "p", "Old night", now.minusDays(20).toString(), now.minusDays(20).plusHours(8).toString(), false))
            ui.graph.repository.addRecord(NightRecord("new", "p", "New night", now.minusDays(2).toString(), now.minusDays(2).plusHours(8).toString(), false))
        } }
        ui.tab("History")
        ui.compose.onNodeWithTag("sleep-history-row").performScrollTo().performClick()
        ui.compose.onNodeWithTag("sleep-local-only").assertExists()
        ui.compose.onNodeWithTag("sleep-keep-7").performScrollTo().performClick()
        ui.compose.onNodeWithText("1 older night will be deleted from this phone", substring = true).assertExists()
        assertEquals(2, ui.graph.repository.history.value.size)
        ui.compose.onNodeWithTag("sleep-shrink-confirm").performClick()
        ui.waitUntil { ui.graph.repository.history.value.map { it.id } == listOf("new") }
        assertEquals(7, ui.graph.repository.settings.value.historyKeepDays)
    }

    @Test fun twoNightsWithOneWakeDateCanBothBeSelectedAfterNavigation() {
        val morning = ui.graph.now().minusDays(1).withHour(7).withMinute(0)
        ui.compose.runOnUiThread { runBlocking {
            ui.graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = "ble:AA:BB:CC:DD:EE:11") }
            ui.graph.repository.addRecord(NightRecord("overnight", "p", "Overnight", morning.minusHours(8).toString(),
                morning.toString(), false))
            ui.graph.repository.addRecord(NightRecord("nap", "p", "Afternoon nap", morning.plusHours(6).toString(),
                morning.plusHours(7).toString(), false))
        } }
        fun pickerHas(name: String) {
            ui.compose.onNodeWithTag("sleep-list").performScrollToKey("nights")
            ui.compose.onNodeWithTag("sleep-night-picker").assert(hasAnyDescendant(hasText(name)))
        }
        ui.tab("Sleep")
        pickerHas("Afternoon nap")
        ui.compose.onNodeWithTag("sleep-older").performClick()
        pickerHas("Overnight")
        ui.tab("Tonight")
        ui.tab("Sleep")
        pickerHas("Overnight")
        ui.compose.onNodeWithTag("sleep-newer").performClick()
        pickerHas("Afternoon nap")
    }

    @Test fun deletingSleepHistoryAsksFirst() {
        val now = ui.graph.now()
        ui.compose.runOnUiThread { runBlocking {
            ui.graph.repository.updateSettings { it.copy(demoMode = false, targetDevice = null) }
            ui.graph.repository.addRecord(NightRecord("a", "p", "A night", now.minusDays(2).toString(), now.minusDays(2).plusHours(8).toString(), false))
        } }
        ui.tab("History")
        ui.compose.onNodeWithTag("sleep-history-row").performScrollTo().performClick()
        ui.compose.onNodeWithTag("sleep-delete").performScrollTo().performClick()
        assertEquals(1, ui.graph.repository.history.value.size)
        ui.compose.onNodeWithTag("sleep-delete-confirm").performClick()
        ui.waitUntil { ui.graph.repository.history.value.isEmpty() }
    }

    @Test fun lastNightOnTonightOpensTheSleepPage() {
        val card = ui.compose.onNodeWithTag("last-night").performScrollTo()
        card.assertHasClickAction()
        ui.compose.onNodeWithTag("last-night-week", useUnmergedTree = true).assertDoesNotExist()
        card.performClick()
        ui.compose.onNodeWithText(ui.s(R.string.lake_week)).assertExists()
        ui.compose.onNodeWithTag("lake-history-open").performScrollTo().performClick()
        ui.compose.onNodeWithTag("sleep-range").assertExists()
    }

    @Test fun lastNightIsOnlyTheNightThatEndedThisMorningOrYesterday() {
        val today = java.time.LocalDate.of(2026, 10, 30)
        val zone = java.time.ZoneId.of("Europe/London")
        val start = today.atStartOfDay(zone).toInstant()
        val end = today.atStartOfDay(zone).plusHours(7).toInstant()
        val night = io.github.willzy12h.nocturne.sleep.SleepNight.of(start, end, listOf(
            io.github.willzy12h.nocturne.platform.SleepStage(start, end, io.github.willzy12h.nocturne.sleep.SleepInsights.SLEEPING)))
        fun day(date: java.time.LocalDate) = io.github.willzy12h.nocturne.sleep.SleepDay(date, night, null, null)
        assertEquals(today, lastNight(listOf(day(today), day(today.minusDays(1))), today)?.date)
        assertEquals(today.minusDays(1), lastNight(listOf(day(today.minusDays(1))), today)?.date)
        assertNull(lastNight(listOf(day(today.minusDays(2))), today))
        val nap = day(today).copy(record = NightRecord("nap", "p", "Quick nap", night.start.toString(), night.end.toString(), false, isNap = true))
        assertNull(lastNight(listOf(nap), today))
        assertEquals(day(today.minusDays(1)), lastNight(listOf(nap, day(today.minusDays(1))), today))
        assertNull(lastNight(listOf(day(today).copy(sleep = night.copy(stages = emptyList()))), today))
    }
}
