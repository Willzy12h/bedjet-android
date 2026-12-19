package io.github.willzy12h.nocturne.sleep

import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.plan.PlannedStep
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.ProgramStep
import io.github.willzy12h.nocturne.core.store.EventKind
import io.github.willzy12h.nocturne.core.store.HistoryEvent
import io.github.willzy12h.nocturne.core.store.NightRecord
import io.github.willzy12h.nocturne.platform.SleepStage
import io.github.willzy12h.nocturne.sleep.SleepInsights.AWAKE
import io.github.willzy12h.nocturne.sleep.SleepInsights.DEEP
import io.github.willzy12h.nocturne.sleep.SleepInsights.LIGHT
import io.github.willzy12h.nocturne.sleep.SleepInsights.REM
import io.github.willzy12h.nocturne.sleep.SleepInsights.SLEEPING
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepInsightsTest {
    private val zone = ZoneId.of("Europe/London")
    private val bed = ZonedDateTime.of(2026, 10, 20, 23, 0, 0, 0, zone)

    /** Stages laid end to end from [start]: pairs of (stage, minutes). */
    private fun night(start: ZonedDateTime, vararg parts: Pair<Int, Int>): SleepNight {
        var at = start.toInstant()
        val stages = parts.map { (stage, minutes) -> SleepStage(at, at.plusSeconds(minutes * 60L), stage).also { at = it.end } }
        return SleepNight(start.toInstant(), at, stages)
    }

    private fun record(id: String, start: ZonedDateTime, end: ZonedDateTime) =
        NightRecord(id, "p", "Winter warm", start.toString(), end.toString(), false)

    private fun plan(start: ZonedDateTime, vararg steps: Pair<Int, Int>): Plan {
        var at = start
        return Plan(start, start.plusHours(8), steps.map { (temperature, minutes) ->
            PlannedStep(Block.MIDDLE, ProgramStep(Mode.HEAT, 9, temperature, 0, minutes), at, minutes).also { at = at.plusMinutes(minutes.toLong()) }
        })
    }

    @Test fun figuresCountSleepWakesAndTheLongestWake() {
        val figures = SleepInsights.figures(night(bed, AWAKE to 15, LIGHT to 60, AWAKE to 5, DEEP to 60, AWAKE to 3, AWAKE to 9, REM to 30, AWAKE to 10))
        assertEquals(192, figures.inBedMinutes)
        assertEquals(150, figures.asleepMinutes)
        assertEquals(15, figures.fellAsleepMinutes)
        // The two touching awake stages are one spell; the awake before sleep and after the last sleep are not wakes.
        assertEquals(2, figures.wakeCount)
        assertEquals(12, figures.longestWakeMinutes)
        assertEquals(bed.plusMinutes(140).toInstant(), figures.longestWakeAt)
        assertEquals(78, figures.efficiencyPercent)
        assertEquals(mapOf(AWAKE to 42, LIGHT to 60, DEEP to 60, REM to 30), figures.stageMinutes)
    }

    @Test fun stageLessSessionsAndUnknownStagesCannotCountTowardsAverageSleep() {
        val window = SleepNight.of(bed.toInstant(), bed.plusHours(7).toInstant(), emptyList())
        val unknown = night(bed.minusDays(1), SleepInsights.UNKNOWN to 120)
        val confirmed = night(bed.minusDays(2), SLEEPING to 360)
        val napOnConfirmedDate = night(bed.minusDays(2).minusHours(8), LIGHT to 45)
        val days = listOf(window, unknown, confirmed, napOnConfirmedDate)
            .map { SleepDay(it.start.atZone(zone).toLocalDate(), it, null, null) }
        assertEquals(emptyList<SleepStage>(), window.stages)
        assertEquals(420, SleepInsights.figures(window).inBedMinutes)
        assertNull(SleepInsights.figures(window).fellAsleepMinutes)
        assertEquals(0, SleepInsights.averages(days.take(2), zone).nights)
        val average = SleepInsights.averages(days, zone)
        assertEquals(1, average.nights)
        assertEquals(360, average.asleepMinutes)
    }

    @Test fun reportedStagesOutsideTheWindowCannotInflateTrackerSleep() {
        val start = bed.toInstant()
        val end = start.plusSeconds(3600)
        val night = SleepNight.of(start, end, listOf(SleepStage(start.minusSeconds(900), end.plusSeconds(900), LIGHT)))
        assertEquals(60, SleepInsights.figures(night).asleepMinutes)
    }

    @Test fun onlyAnObservedStandbyAfterTheLatestStartAndRunningReportGivesDuration() {
        val restart = bed.plusHours(2)
        val resumed = record("resume", bed, bed.plusHours(8)).copy(bedJetRunConfirmed = true,
            events = listOf(bed, restart).map { HistoryEvent(it.toString(), EventKind.STARTED, "Confirmed") },
            lastRunningObservedAt = restart.plusMinutes(20).toString(),
            standbyObservedAt = restart.plusMinutes(10).toString(), confirmedCompletionAt = bed.plusHours(8).toString())
        val contradicted = SleepInsights.bedJetEvidence(resumed)
        assertEquals(restart.toInstant(), contradicted.confirmedStart)
        assertEquals(restart.plusMinutes(20).toInstant(), contradicted.lastRunning)
        assertNull(contradicted.standby)
        assertNull(contradicted.minutesBetweenReports)
        assertEquals(25, SleepInsights.bedJetEvidence(resumed.copy(standbyObservedAt = restart.plusMinutes(25).toString())).minutesBetweenReports)
    }

    @Test fun aNightWithNoSleepHasNoFellAsleepTime() {
        val figures = SleepInsights.figures(night(bed, AWAKE to 30))
        assertNull(figures.fellAsleepMinutes)
        assertEquals(0, figures.efficiencyPercent)
    }

    @Test fun joinPairsByOverlapAndKeepsNightsWithOnlyOneSide() {
        val sleep = night(bed, LIGHT to 400)
        val other = night(bed.minusDays(1), LIGHT to 400)
        val matched = record("a", bed.minusMinutes(20), bed.plusHours(7))
        val bedJetOnly = record("b", bed.minusDays(3), bed.minusDays(3).plusHours(8))
        val days = SleepInsights.join(listOf(sleep, other), listOf(matched, bedJetOnly), zone) { null }
        assertEquals(listOf(LocalDate.of(2026, 10, 21), LocalDate.of(2026, 10, 20), LocalDate.of(2026, 10, 17)), days.map { it.date })
        assertEquals("a", days[0].record?.id)
        // No BedJet run: Health Connect's night stays, with no record.
        assertNull(days[1].record)
        assertNotNull(days[1].sleep)
        // No Health Connect data: the BedJet night stays, with no sleep.
        // The date of a BedJet-only record comes from evidence or its recorded start, rather than its scheduled wake.
        assertEquals("b", days[2].record?.id)
        assertNull(days[2].sleep)
    }

    @Test fun malformedLegacyAndAbsentTimesCannotInventReportsOrHideTheSavedRecord() {
        val malformed = record("malformed", bed, bed.plusHours(8)).copy(
            standbyObservedAt = "bad date", lastRunningObservedAt = "bad date",
            temperatures = listOf(io.github.willzy12h.nocturne.core.store.TempSample("bad date", 20, 24)))
        val evidence = SleepInsights.bedJetEvidence(malformed)
        assertNull(evidence.standby)
        assertNull(evidence.lastRunning)
        assertNull(evidence.lastReading)
        assertEquals(malformed, SleepInsights.join(emptyList(), listOf(malformed), zone) { null }.single().record)
        val badPlan = malformed.copy(wakeAt = "unknown")
        val day = SleepInsights.join(emptyList(), listOf(badPlan), zone) { null }.single()
        assertEquals(bed.toInstant(), day.end)
    }

    @Test fun longerTrackerSessionWinsOverlapAndBedJetOnlySelectionCannotHideSleepBar() {
        val brief = night(bed.minusHours(1), LIGHT to 90)
        val overnight = night(bed.plusMinutes(30), LIGHT to 400)
        val matched = record("bed", bed, bed.plusHours(7))
        val later = record("nap", bed.plusHours(16), bed.plusHours(17))
        val days = SleepInsights.join(listOf(brief, overnight), listOf(matched, later), zone) { null }
        assertEquals("bed", days.single { it.sleep == overnight }.record?.id)
        val sameDate = days.filter { it.date == overnight.end.atZone(zone).toLocalDate() }
        val bedJetOnly = sameDate.single { it.record?.id == "nap" }
        assertEquals(overnight, SleepInsights.representative(sameDate, bedJetOnly)?.sleep)
    }

    @Test fun inRangeKeepsTheLastDaysUpToToday() {
        val days = (0..100).map { SleepDay(LocalDate.of(2026, 10, 30).minusDays(it.toLong()), night(bed, LIGHT to 60), null, null) }
        assertEquals(7, SleepInsights.inRange(days, LocalDate.of(2026, 10, 30), 7).size)
        assertEquals(30, SleepInsights.inRange(days, LocalDate.of(2026, 10, 30), 30).size)
        assertEquals(90, SleepInsights.inRange(days, LocalDate.of(2026, 10, 30), 90).size)
    }

    @Test fun usualBedtimeAveragesAcrossMidnight() {
        val days = listOf(bed.withHour(23).withMinute(30), bed.plusDays(1).withHour(0).withMinute(30), bed.plusDays(2).withHour(0).withMinute(0))
            .map { SleepDay(it.toLocalDate(), night(it, LIGHT to 400), null, null) }
        assertEquals(0, SleepInsights.averages(days, zone).usualBedtimeMinute)
        assertEquals(400, SleepInsights.averages(days, zone).asleepMinutes)
    }

    @Test fun compareSetsTheNightAgainstEarlierNights() {
        val earlier = (1..3).map { SleepDay(bed.minusDays(it.toLong()).toLocalDate(), night(bed.minusDays(it.toLong()), LIGHT to 200, DEEP to 60), null, null) }
        val tonight = SleepDay(bed.toLocalDate(), night(bed, LIGHT to 240, DEEP to 30), null, null)
        val comparison = SleepInsights.compare(tonight, earlier + tonight, zone).associateBy { it.stage }
        assertEquals(40, comparison.getValue(LIGHT).delta)
        assertEquals(-30, comparison.getValue(DEEP).delta)
    }

    @Test fun aWakeAfterAStepChangeIsNoticedOnlyWhenItRepeats() {
        // Step change at 60 min; the wake starts 2 min after it.
        fun day(daysBack: Long, wake: Boolean): SleepDay {
            val start = bed.minusDays(daysBack)
            val sleep = if (wake) night(start, LIGHT to 62, AWAKE to 5, DEEP to 100) else night(start, LIGHT to 62, DEEP to 105)
            return SleepDay(start.toLocalDate(), sleep, record("r$daysBack", start, start.plusHours(8)), plan(start, 66 to 60, 60 to 120))
        }
        val once = listOf(day(0, true), day(1, false), day(2, false))
        assertNull(SleepInsights.noticed(once[0], once))
        val twice = listOf(day(0, true), day(1, false), day(2, true))
        val noticed = SleepInsights.noticed(twice[0], twice)!!
        assertEquals(2, noticed.minutesAfter)
        assertEquals(60, noticed.temperature)
        assertEquals(2, noticed.nights)
        assertEquals(3, noticed.ofNights)
    }

    @Test fun shortAndOverlappingStagesAreCountedOnceBeforeRounding() {
        val start = bed.toInstant()
        val pieces = List(6) { SleepStage(start.plusSeconds(it * 30L), start.plusSeconds(it * 30L + 30), LIGHT) }
        val tracker = SleepNight(start, start.plusSeconds(180), pieces + pieces.reversed() +
            SleepStage(start.minusSeconds(5), start.plusSeconds(300), SLEEPING))
        val result = SleepInsights.figures(tracker)
        assertEquals(3, result.asleepMinutes)
        assertEquals(mapOf(LIGHT to 3), result.stageMinutes)
        assertEquals(100, result.efficiencyPercent)
        assertEquals(1, SleepInsights.figures(tracker.copy(stages = pieces.take(1))).asleepMinutes)
    }

    @Test fun eachStageNeedsTwoMeasuredNightsAndAnAbsentStageDoesNotMeanZero() {
        fun day(back: Long, stage: Int) = SleepDay(bed.minusDays(back).toLocalDate(),
            night(bed.minusDays(back), stage to 20), null, null)
        val earlier = listOf(day(1, DEEP), day(2, SLEEPING))
        val selected = day(0, DEEP)
        assertEquals(20, SleepInsights.averages(earlier, zone).stageMinutes[DEEP])
        assertTrue(SleepInsights.compare(selected, earlier, zone).isEmpty())
        val at = bed.minusDays(3).toInstant()
        val brief = day(3, DEEP).copy(sleep = SleepNight(at, at.plusSeconds(120),
            listOf(SleepStage(at, at.plusSeconds(15), DEEP))))
        val comparison = SleepInsights.compare(selected, earlier + brief, zone).single()
        assertEquals(10, comparison.averageMinutes)
        assertEquals(2, comparison.samples)
        assertTrue(SleepInsights.compare(day(0, LIGHT), earlier + brief, zone).isEmpty())
    }

    @Test fun aRepeatedWakeNeedsDistinctDatesAnOutputChangeAndExactContinuousTiming() {
        fun day(back: Long, offset: Long = 600, changed: Boolean = true, gap: Long = 0): SleepDay {
            val start = bed.minusDays(back)
            val at = start.toInstant()
            val wake = at.plusSeconds(3600 + offset)
            val sleep = SleepNight(at, at.plusSeconds(8000), listOf(
                SleepStage(at, wake.minusSeconds(gap), LIGHT),
                SleepStage(wake, wake.plusSeconds(20), AWAKE),
                SleepStage(wake.plusSeconds(20), wake.plusSeconds(100), AWAKE),
                SleepStage(wake.plusSeconds(100), at.plusSeconds(8000), DEEP)))
            return SleepDay(start.toLocalDate(), sleep, null, plan(start, 64 to 60, (if (changed) 66 else 64) to 100))
        }
        val now = day(0)
        assertNull(SleepInsights.noticed(now, listOf(now, day(0))))
        for (invalid in listOf(day(1, 601), day(1, 0, false), day(1, -10), day(1, gap = 1))) {
            assertNull(SleepInsights.noticed(now, listOf(now, invalid)))
        }
        assertEquals(10, SleepInsights.noticed(now, listOf(now, day(1, 0), day(1)))!!.minutesAfter)
        assertEquals(2, SleepInsights.noticed(now, listOf(now, day(1), day(1)))!!.ofNights)
    }

    @Test fun demoNightsAreStableAndPlausible() {
        val first = DemoSleep.nights(LocalDate.of(2026, 10, 30), 7, zone)
        assertEquals(first, DemoSleep.nights(LocalDate.of(2026, 10, 30), 7, zone))
        first.forEach { night ->
            val figures = SleepInsights.figures(night)
            assert(figures.asleepMinutes in 240..600) { "asleep ${figures.asleepMinutes}" }
        }
    }
}
