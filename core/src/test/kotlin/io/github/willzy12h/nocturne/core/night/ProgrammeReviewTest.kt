package io.github.willzy12h.nocturne.core.night

import io.github.willzy12h.nocturne.core.link.*
import io.github.willzy12h.nocturne.core.plan.*
import io.github.willzy12h.nocturne.core.protocol.*
import io.github.willzy12h.nocturne.core.store.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.ZonedDateTime

class ProgrammeReviewTest {
    private val start = ZonedDateTime.parse("2026-12-18T23:30Z")
    private val wake = start.plusMinutes(450)
    private val profile = Profile("sample", "Sample", start = listOf(Phase(Mode.COOL, 44, 70, 30)),
        middle = Middle(Mode.COOL, 50, 25, 44, 44, 3), wake = listOf(Phase(Mode.HEAT, 60, 30, 20)),
        afterWake = listOf(Phase(Mode.COOL, 44, 40, 20)))
    private val base = PlanCompiler.compile(profile, start, wake)
    @Test fun sameEveningAlarmMoveKeepsQuietAndSkipButCannotLeakToTomorrow() {
        val settings = io.github.willzy12h.nocturne.core.store.Settings()
        val i = base.steps.indexOfFirst { it.block == Block.WAKE }
        val edits = TonightStageFans(TonightStageFans.signature(base, profile, settings), mapOf(i to 0),
            quietLimit = 30, restoreFans = mapOf(i to 30), originalWake = wake.toString(),
            evening = settings.manualNightDate(start).toString())
        val moved = PlanCompiler.compile(profile, start, wake.plusMinutes(30))
        val trial = edits.applyTo(moved, profile, settings)
        assertEquals(TonightStageFans.signature(moved, profile, settings),
            TonightStageFans.signature(trial, profile, settings))
        assertEquals(30, trial.quietLimit)
        assertEquals(0, trial.steps[i].fanPercent)
        assertEquals(30, trial.steps[i].restorePercent)
        assertEquals(40, trial.moment(trial.wake).row?.fanPercent)
        val later = PlanCompiler.compile(profile, start.plusDays(1), wake.plusDays(1))
        assertEquals(later, edits.applyTo(later, profile, settings))
        assertEquals(moved, edits.applyTo(moved, profile.copy(name = "Changed"), settings))
    }

    @Test fun suggestionsCompileAtTheActualDurationAndNeverRewriteTheRequestedWake() {
        val settings = io.github.willzy12h.nocturne.core.store.Settings()
        val alternatives = NightPreview.alternatives(profile, start, wake, settings)
        assertEquals(listOf(wake.minusMinutes(1), wake.plusMinutes(1)), alternatives.map { it.wake })
        assertEquals(listOf(wake.plusMinutes(19), wake.plusMinutes(21)), alternatives.map { it.end })
        assertEquals(start.plusHours(1), NightPreview.alternatives(profile, start, start, settings).single().wake)
        assertEquals(start.plusHours(18), NightPreview.alternatives(profile, start, start.plusDays(1), settings).single().wake)
    }

    private fun night(plan: Plan, p: Profile = profile) = ActiveNight("example", p.id, start.toString(), plan.wake.toString(),
        false, 2, plan.wakeUpStart.toString(), plan.end.toString(), "demo", p,
        confidence = Confidence.CONFIRMED, applied = AppliedProgram.from(plan))
    private fun report(plan: Plan, i: Int): DeviceStatus {
        val s = plan.steps[i]
        return DeviceStatus(s.minutes * 60, 44, s.step.temperature, s.step.mode, s.step.fanStep, 719, 38, 86,
            44, 0, DeviceStatus.Extra(false, false, i + 1, 0))
    }
    private val runner = NightRunner(BedJetController(DemoBedJet { start }) { start }) { start }

    @Test fun quietAndSkippedHeatFollowWakeThroughResumeAndRetiming() {
        val settings = Settings(demoMode = true)
        val edits = TonightStageFans(TonightStageFans.signature(base, profile, settings),
            mapOf(4 to 0), mapOf(4 to 62), quietLimit = 30, restoreFans = mapOf(4 to 35))
        val plan = edits.applyTo(base, profile, settings)
        assertEquals(listOf(30, 30, 30, 25, 0, 40), plan.steps.map { it.fanPercent })
        val offer = stopTracking(night(plan), "test", start.plusMinutes(5), 7).resumeOffer!!
        val resumed = (runner.resume(offer, start.plusMinutes(6), 7) as Preparation.Ready).change.plan
        val revised = PlanCompiler.replan(profile, resumed, start.plusMinutes(7), wake.plusMinutes(30))!!
        val saved = AppliedProgram.from(revised)
        val read = BackupCodec.json.decodeFromString(AppliedProgram.serializer(),
            BackupCodec.json.encodeToString(AppliedProgram.serializer(), saved)).plan()!!
        assertEquals(revised, read)
        val skip = read.moment(wake.plusMinutes(10))
        assertEquals(0, skip.row!!.fanPercent)
        assertNull(skip.row!!.targetTemperature)
        assertEquals(35, skip.row!!.restorePercent)
        assertEquals(62, skip.row!!.withFan(35, profile.limits).step.temperature)
        assertEquals(wake.plusMinutes(30), skip.nextAir)
        assertEquals(40, read.moment(skip.nextAir!!).row!!.fanPercent)
        assertNull(read.moment(wake.plusMinutes(50)).row)
        assertEquals(70, read.withQuietLimit(null, profile.limits).steps.first().fanPercent)
        assertEquals(70, profile.start.first().fanPercent)
    }

    @Test fun quietIsReversibleAndConsecutiveSkipsOnlyResumeAtTheNextRealOutput() {
        val n = night(base)
        val request = StageFanChange(n.identity, "demo", 0, mapOf(0 to 0, 1 to 0), changeQuiet = 30)
        val changed = (request.prepare(n, start, report(base, 0)) as Preparation.Ready).change
        assertEquals(base.steps[2].startsAt, changed.plan.moment(start).nextAir)
        val remove = StageFanChange(changed.intended.identity, "demo", 0, emptyMap(), changeQuiet = 0)
        val cleared = (remove.prepare(changed.intended, start, report(changed.plan, 0)) as Preparation.Ready).change
        assertEquals(listOf(0, 0, 40, 25, 30, 40), cleared.plan.steps.map { it.fanPercent })
        assertEquals(base.end, cleared.plan.end)
        assertNull(cleared.plan.quietLimit)
    }

    @Test fun aWholeResetCanClearAnOlderLimitEvenWhenThereWereNoStepEdits() {
        val capped = base.withQuietLimit(30, profile.limits)
        val running = night(capped)
        assertNull(running.restoreStages(0, 0))
        val request = requireNotNull(running.restoreStages(0))
        assertEquals(0, request.changeQuiet)
        val reset = (request.prepare(running, start, report(capped, 0)) as Preparation.Ready).change
        assertNull(reset.plan.quietLimit)
        assertEquals(base.steps.map { it.fanPercent }, reset.plan.steps.map { it.fanPercent })
        assertEquals(capped.wake, reset.plan.wake)
        assertEquals(capped.end, reset.plan.end)
        assertNull(running.restoreStages(capped.steps.lastIndex))
    }

    @Test fun aTemporaryReturnNeedsARealNewMatchingProgressReceipt() {
        val temp = (runner.prepareTemporary(night(base), night(base).identity, ActionPreset(Mode.HEAT, 60, 25, 5))
            as Preparation.Ready).change.intended
        val plan = temp.applied.plan()!!
        val now = start.plusMinutes(5)
        val (index, _) = plan.stepAt(now)!!
        val request = StageFanChange(temp.identity, "demo", index, mapOf(index to 45))
        val boundary = StatusReceiptOrder.next()
        val fresh = SourcedStatus("demo", report(plan, index))
        assertNull(request.afterReturn(temp, now, fresh, fresh.receiptOrder))
        assertNull(request.afterReturn(temp, now, fresh.copy(progressReceiptOrder = boundary), boundary))
        assertNull(request.afterReturn(temp, now, fresh.copy(source = "other"), boundary))
        assertNull(request.afterReturn(temp, now.minusSeconds(1), fresh, boundary))
        assertNull(request.afterReturn(temp.copy(revision = 99), now, fresh, boundary))
        val returned = request.afterReturn(temp, now, fresh, boundary)!!
        assertNull(returned.temporary)
        assertEquals(temp.applied.programSteps, returned.applied.programSteps)
        assertTrue(request.prepare(returned, now, fresh.status) is Preparation.Ready)
    }

    @Test fun aZeroMinutePrefixCannotSplitAnUninterruptedHeatRun() {
        val high = Phase(Mode.HEAT, 80, 100, 30)
        val second = high.copy(minutes = 31, fanPercent = 95)
        val plan = QuickPreset("q", "Quick", listOf(high, second)).plan(start)
        val n = night(plan).copy(isQuickPreset = true)
        val change = StageFanChange(n.identity, "demo", 1, mapOf(1 to 100))
        val result = change.prepare(n, plan.steps[1].startsAt, report(plan, 1)) as Preparation.Refused
        assertTrue(result.reason.contains("1 min"), result.reason)
    }

    @Test fun customNapCannotResetTurboButExplicitRepeatStillWorks() {
        val turbo = Phase(Mode.TURBO, 86, 100, 10)
        assertNotNull(NapProgramme.validate(NapPreset(opening = listOf(turbo, turbo))))
        val p = profile.copy(start = emptyList(), middle = Middle(Mode.TURBO, 50, 25, 86, 86, 4))
        val scheduled = PlanCompiler.compile(p, start, wake)
        fun total(plan: Plan) = plan.steps.filter { it.step.mode == Mode.TURBO }.sumOf { it.minutes }
        assertEquals(10, total(scheduled))
        assertEquals(6, total(PlanCompiler.replan(p, scheduled, start.plusMinutes(4), wake.plusMinutes(30))!!))
        assertEquals(0, total(PlanCompiler.replan(p, scheduled, start.plusMinutes(40), wake.plusMinutes(30))!!))
        val repeat = p.copy(turboChain = TurboChain.REPEAT_TURBO)
        assertEquals(40, total(PlanCompiler.compile(repeat, start, start.plusMinutes(60))))
    }

    @Test fun resetRestoresOnlyRemainingControlsAndKeepsTheRevisedWake() {
        val first = base.steps.first()
        val edited = base.copy(steps = base.steps.mapIndexed { i, row ->
            when (i) {
                0 -> first.withFan(15, profile.limits)
                2 -> row.withStageValues(55, 48, profile.limits)
                4 -> row.withStageValues(35, 62, profile.limits).withFan(0, profile.limits)
                else -> row
            }
        })
        val active = night(edited)
        val now = edited.steps[1].startsAt
        assertNull(active.restoreStages(1, 0))
        val request = active.restoreStages(1)!!
        assertEquals(setOf(2, 4), request.values.keys)
        val reset = (request.prepare(active, now, report(edited, 1)) as Preparation.Ready).change
        assertEquals(base.steps.drop(1).map { it.fanPercent }, reset.plan.steps.map { it.fanPercent })
        assertEquals(base.steps.drop(1).map { it.targetTemperature }, reset.plan.steps.map { it.targetTemperature })
        assertTrue(reset.plan.steps.none { it.fanSource != null })
        assertEquals(15, edited.steps[0].fanPercent)
        assertEquals(base.wake, reset.plan.wake)
        assertEquals(base.end, reset.plan.end)
        assertNull(reset.intended.restoreStages(0))
        assertTrue(request.prepare(active.copy(revision = 99), now, report(edited, 1)) is Preparation.Stale)
        assertNull(active.copy(trackingManual = true).restoreStages(1))
        assertNull(active.copy(isNap = true).restoreStages(1))
        assertEquals(setOf(4), active.restoreStages(1, 4)!!.values.keys)
    }

    @Test fun anInheritedTurboIsPreservedWhenEditingLaterAirflow() {
        val capped = profile.copy(start = listOf(Phase(Mode.TURBO, 86, 100, 10), Phase(Mode.COOL, 44, 40, 20)),
            limits = ProfileLimits(maxFan = 60))
        val nap = NapPreset(useProfileOpening = true)
        val original = NapProgramme.plan(nap, start, selectedProfile = capped)
        val n = night(original, NapProgramme.snapshot("Nap", nap, capped)).copy(isNap = true)
        val change = StageFanChange(n.identity, "demo", 0, mapOf(1 to 45))
        val result = change.prepare(n, start, report(original, 0)) as Preparation.Ready
        assertEquals(listOf(60, 45), result.change.plan.steps.map { it.fanPercent })
        assertTrue(change.copy(values = mapOf(0 to 55)).prepare(n, start, report(original, 0)) is Preparation.Refused)
    }
}
