package io.github.willzy12h.nocturne.core.night

import io.github.willzy12h.nocturne.core.link.BedJetController
import io.github.willzy12h.nocturne.core.link.SourcedStatus
import io.github.willzy12h.nocturne.core.link.DemoBedJet
import io.github.willzy12h.nocturne.core.plan.*
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.BackupBundle
import io.github.willzy12h.nocturne.core.store.BackupCodec
import io.github.willzy12h.nocturne.core.store.NightRecord
import io.github.willzy12h.nocturne.core.store.Settings
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.ZonedDateTime

class StageFanChangeTest {
    @Test fun oneNightTemperatureKeepsScheduleAndIsBoundToTheReviewedProfile() {
        val settings = Settings(demoMode = true)
        val id = TonightStageFans.signature(plan, profile, settings)
        val edit = TonightStageFans(id, mapOf(0 to 55), mapOf(0 to 47))
        val changed = edit.applyTo(plan, profile, settings)
        assertEquals(47, changed.steps.first().step.temperature)
        assertEquals(10, changed.steps.first().step.fanStep)
        assertEquals(plan.wake, changed.wake)
        assertEquals(44, profile.start.first().temperature)
        assertEquals(id, TonightStageFans.signature(changed, profile, settings))
        assertEquals(plan, edit.applyTo(plan, profile.copy(name = "Other"), settings))
        assertThrows<PlanException> { edit.copy(temperatures = mapOf(0 to 99)).applyTo(plan, profile, settings) }
    }

    @Test fun changedTemperatureUsesTheSameFreshReceiptAndRetainsAllBoundaries() {
        val request = edit.copy(values = emptyMap(), temperatures = mapOf(2 to 49))
        val result = (request.prepare(night, at, reading) as Preparation.Ready).change
        assertEquals(49, result.plan.steps.first().step.temperature)
        assertEquals(plan.steps.drop(2).map { it.endsAt }, result.plan.steps.map { it.endsAt })
        assertEquals(wake, result.plan.wake)
        assertTrue(request.prepare(night, at, reading.copy(extra = null)) is Preparation.Refused)
        assertTrue(request.copy(temperatures = mapOf(1 to 49)).prepare(night, at, reading) is Preparation.Refused)
        assertTrue(request.copy(temperatures = mapOf(2 to 87)).prepare(night, at, reading) is Preparation.Refused)
    }

    private val start = ZonedDateTime.parse("2026-12-05T22:00Z")
    private val wake = start.plusHours(8)
    private val profile = Profile("test", "Test", start = listOf(Phase(Mode.COOL, 44, 30, 30)),
        middle = Middle(Mode.COOL, 60, 20, 44, 50, 3), wake = listOf(Phase(Mode.HEAT, 60, 40, 15)),
        limits = ProfileLimits(minFan = 20, maxFan = 80))
    private val plan = PlanCompiler.compile(profile, start, wake)
    private val night = ActiveNight("night", profile.id, start.toString(), wake.toString(), false, 2,
        plan.wakeUpStart.toString(), plan.end.toString(), "demo", profile, confidence = Confidence.CONFIRMED,
        applied = AppliedProgram.from(plan))
    private val at = plan.steps[2].startsAt.plusMinutes(10)
    private val current = plan.steps[2].step
    private val reading = DeviceStatus((plan.steps[2].minutes - 10) * 60, 44, current.temperature, current.mode, current.fanStep,
        719, 38, 86, 44, 0, DeviceStatus.Extra(false, false, 3, 0))
    private val edit = StageFanChange(night.identity, night.deviceId, 2, mapOf(2 to 0, 3 to 75))

    @Test fun plannedChangesApplyToOnlyTheSelectedProfileShapeDeviceAndDatedWake() {
        val settings = Settings(demoMode = true)
        val signature = TonightStageFans.signature(plan, profile, settings)
        val edits = TonightStageFans(signature, mapOf(2 to 0))
        val changed = edits.applyTo(plan, profile, settings)
        assertEquals(Mode.WAIT, changed.steps[2].step.mode)
        assertEquals(plan.steps[3], changed.steps[3])
        assertEquals(plan.steps[2].endsAt, changed.steps[2].endsAt)
        assertEquals(plan.steps[2].step.mode, changed.steps[2].withFan(40, profile.limits).step.mode)
        assertEquals(plan, edits.applyTo(plan, profile.copy(name = "Changed"), settings))
        assertEquals(plan, edits.applyTo(plan, profile, settings.copy(demoMode = false)))
        val tomorrow = PlanCompiler.compile(profile, start.plusDays(1), wake.plusDays(1))
        assertEquals(tomorrow, edits.applyTo(tomorrow, profile, settings))
        val runner = NightRunner(BedJetController(DemoBedJet { start }) { start }) { start }
        val result = runner.prepareStart(profile, null, 2, night.deviceId, null, null,
            TonightOverride(wake.toString(), start.toString()), settings.copy(tonightStageFans = edits)) as Preparation.Ready
        assertEquals(changed, result.change.plan)
        assertThrows<PlanException> { edits.copy(values = mapOf(1 to 5)).applyTo(plan, profile, settings) }
    }

    @Test fun currentOffAndFutureFanUseOneReadBackProgrammeAndKeepClockBoundaries() = runTest {
        val prepared = (edit.prepare(night, at, reading) as Preparation.Ready).change
        assertEquals(Mode.WAIT, prepared.plan.steps[0].step.mode)
        assertTrue(prepared.plan.steps[0].step.endsAtClockTime)
        assertEquals(14, prepared.plan.steps[1].step.fanStep)
        assertEquals(plan.steps.drop(2).map { it.endsAt }, prepared.plan.steps.map { it.endsAt })
        assertEquals(plan.steps.last(), prepared.plan.steps.last())
        assertEquals(3, prepared.plan.firstStageNumber)
        assertEquals(night.wakeAt, prepared.intended.wakeAt)
        val link = DemoBedJet { at }
        link.connect()
        val runner = NightRunner(BedJetController(link) { at }) { at }
        var stored = night
        val outcome = runner.apply(prepared, { stored }, publish = { stored = it })
        assertTrue(outcome is NightMutation.Applied, outcome.toString())
        assertEquals(prepared.plan.programSteps, link.slots[2]?.steps)
        assertEquals(Confidence.CONFIRMED, stored.confidence)
        assertEquals(prepared.plan, stored.applied.plan())
        assertEquals(current.mode, stored.applied.plan()!!.steps.first().withFan(30, profile.limits).step.mode)
    }

    @Test fun strictBackupKeepsNumericStepKeysAndOriginalControls() {
        val settings = Settings(stageBarsByDuration = true)
        val fans = TonightStageFans(TonightStageFans.signature(plan, profile, settings), mapOf(2 to 0))
        val revision = AppliedProgram.from(fans.applyTo(plan, profile, settings))
        val record = NightRecord("n", profile.id, profile.name, start.toString(), wake.toString(), false, revisions = listOf(revision))
        val backup = BackupBundle(createdAt = start.toString(), profiles = listOf(profile),
            settings = settings.copy(tonightStageFans = fans), history = listOf(record))
        val restored = BackupCodec.decode(BackupCodec.encode(backup))
        assertEquals(fans, restored.settings.tonightStageFans)
        assertEquals(revision.fanSources, restored.history.single().revisions.single().fanSources)
    }

    @Test fun guardedStartAcceptsOnlyTheDeliberateProgressResetOnTheSameReceipt() {
        val checked = SourcedStatus("demo", reading)
        val cleared = checked.copy(status = reading.copy(extra = null), progressReceiptOrder = null)
        assertTrue(edit.stillMatches(plan, cleared, checked, at))
        assertFalse(edit.stillMatches(plan, cleared, null, at))
        assertFalse(edit.stillMatches(plan, cleared.copy(receiptOrder = checked.receiptOrder + 1), checked, at))
        assertFalse(edit.stillMatches(plan, cleared.copy(status = cleared.status.copy(mode = Mode.STANDBY)), checked, at))
        assertFalse(edit.stillMatches(plan, checked.copy(status = reading.copy(fanStep = 0)), checked, at))
    }

    @Test fun evenAMatchingReportCannotAuthoriseAnEditInTheFinalMinute() {
        val end = plan.steps[2].endsAt
        val boundary = end.minusMinutes(1)
        for (request in listOf(edit, edit.copy(values = mapOf(3 to 0)))) {
            fun prepare(seconds: Int) = request.prepare(night, end.minusSeconds(seconds.toLong()),
                reading.copy(remainingSeconds = seconds))
            val allowed = (prepare(61) as Preparation.Ready).change
            assertEquals(boundary, ZonedDateTime.parse(allowed.request.deadline))
            assertEquals(end, allowed.plan.steps.first().endsAt)
            assertTrue(prepare(60) is Preparation.Refused)
            assertTrue(prepare(59) is Preparation.Refused)
        }
    }

    @Test fun futureOnlyEditLeavesCurrentOutputAndRefusesStaleMissingOrMismatchingReports() {
        val future = edit.copy(values = mapOf(3 to 0))
        val change = (future.prepare(night, at, reading) as Preparation.Ready).change
        assertEquals(current.mode, change.plan.steps.first().step.mode)
        assertEquals(current.fanStep, change.plan.steps.first().step.fanStep)
        assertEquals(Mode.WAIT, change.plan.steps[1].step.mode)
        assertTrue(edit.prepare(night.copy(revision = 3), at, reading) is Preparation.Stale)
        assertTrue(edit.prepare(night, at, reading.copy(remainingSeconds = 10)) is Preparation.Refused)
        assertTrue(edit.prepare(night, at, reading.copy(extra = null)) is Preparation.Refused)
        assertTrue(edit.prepare(night, at, reading.copy(fanStep = current.fanStep + 1)) is Preparation.Refused)
        assertTrue(edit.prepare(night, at, reading.copy(mode = Mode.STANDBY)) is Preparation.Refused)
        assertTrue(edit.copy(values = mapOf(1 to 0)).prepare(night, at, reading) is Preparation.Refused)
        assertTrue(edit.prepare(night, plan.steps[2].endsAt.minusSeconds(30), reading) is Preparation.Refused)
        assertTrue(edit.copy(values = mapOf(2 to 90)).prepare(night, at, reading) is Preparation.Refused)
    }
}
