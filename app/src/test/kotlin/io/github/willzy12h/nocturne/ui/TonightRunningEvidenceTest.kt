package io.github.willzy12h.nocturne.ui

import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.LinkState
import io.github.willzy12h.nocturne.core.link.SourcedStatus
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.AppliedProgram
import io.github.willzy12h.nocturne.core.night.ChangeKind
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.night.PendingChange
import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.plan.PlannedStep
import io.github.willzy12h.nocturne.core.protocol.DeviceStatus
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.ProgramStep
import io.github.willzy12h.nocturne.night.NightStatus
import io.github.willzy12h.nocturne.night.PendingRetime
import io.github.willzy12h.nocturne.night.RuntimeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZonedDateTime

class TonightRunningEvidenceTest {
    private val start = ZonedDateTime.parse("2026-11-27T23:30:00Z")
    private val now = start.plusMinutes(10)
    private val wake = start.plusHours(7)
    private val target = "ble:AA:BB:CC:DD:EE:FF"
    private val cool = ProgramStep(Mode.COOL, 7, 44, 1, 0)
    private val plan = Plan(start, wake, listOf(
        PlannedStep(Block.MIDDLE, cool, start, 60),
        PlannedStep(Block.MIDDLE, cool.copy(fanStep = 5, hours = 6), start.plusHours(1), 360),
        PlannedStep(Block.AFTER_WAKE, cool.copy(hours = 0, minutes = 10), wake, 10),
    ))
    private val night = ActiveNight("record", "profile", start.toString(), wake.toString(), true, 0,
        wake.toString(), plan.end.toString(), deviceId = target, applied = AppliedProgram.from(plan), confidence = Confidence.CONFIRMED)
    private val reported = DeviceStatus(3000, 45, 44, Mode.COOL, 7, 719, 38, 86, 46, 0,
        DeviceStatus.Extra(true, false, 1, 0))

    @Test fun pauseRequiresAReportedWaitOnTheMatchingUnitAndStep() {
        val waitStep = plan.steps.first().copy(step = cool.copy(mode = Mode.WAIT))
        val pause = night.copy(applied = AppliedProgram.from(plan.copy(steps = listOf(waitStep) + plan.steps.drop(1))))
        val wait = reported.copy(mode = Mode.WAIT)
        fun verified(reading: DeviceStatus?, device: String = target) =
            tonightRunningEvidence(pause, Confidence.CONFIRMED, device, reading, now).confirmedPause
        assertEquals(true, verified(wait))
        assertEquals(false, verified(null))
        assertEquals(false, verified(reported))
        assertEquals(false, verified(wait, "ble:11:22:33:44:55:66"))
        assertEquals(false, verified(wait.copy(extra = wait.extra?.copy(programStep = 2))))
    }

    @Test fun aFreshMatchingReceiptCanPlaceTheCurrentMarker() {
        val evidence = tonightRunningEvidence(night, Confidence.CONFIRMED, target, reported, now)
        assertEquals(0, evidence.stepIndex)
        assertEquals(reported, evidence.currentReading)
        assertEquals(now, evidence.markerAt)
        assertEquals(plan, evidence.confirmedPlan)
    }

    @Test fun aSavedPlanAloneCannotPlaceTheCurrentMarker() {
        val evidence = tonightRunningEvidence(night, Confidence.CONFIRMED, target, null, now)
        assertNull(evidence.stepIndex)
        assertNull(evidence.currentReading)
        assertNull(evidence.markerAt)
        assertEquals(plan, evidence.confirmedPlan)
    }

    @Test fun changedFanOrActiveStepCannotBePresentedAsThisNight() {
        val mismatches = listOf(reported.copy(fanStep = 8), reported.copy(extra = reported.extra?.copy(programStep = 2)))
        for (report in mismatches) {
            val evidence = tonightRunningEvidence(night, Confidence.CONFIRMED, target, report, now)
            assertNull(evidence.stepIndex)
            assertNull(evidence.currentReading)
        }
    }

    @Test fun anotherTargetOrPendingWriteCannotSupplyAConfirmedPlan() {
        assertNull(tonightRunningEvidence(night, Confidence.CONFIRMED, "ble:11:22:33:44:55:66", reported, now).confirmedPlan)
        val pending = night.copy(confidence = Confidence.PENDING)
        assertNull(tonightRunningEvidence(pending, Confidence.PENDING, target, reported, now).confirmedPlan)
    }

    @Test fun aPendingAlarmShowsTheRequestedWakeSeparatelyFromTheLastConfirmedPlan() {
        val moved = wake.minusMinutes(30)
        val queued = PendingRetime("change", night.identity, target, moved.toString(), "clock", wake.toString())
        val pending = pendingTonightWakeChange(night, NightStatus(Confidence.PENDING, null),
            RuntimeState(retime = queued), target, moved)
        assertEquals(moved, pending?.requestedWake)
        assertEquals(true, pending?.isPhoneAlarm)
        assertEquals(wake, pending?.lastConfirmedPlan?.wake)
        assertEquals(plan.end, pending?.lastConfirmedPlan?.end)
    }

    @Test fun retimeInFlightRetainsTheAppliedSnapshotAndRejectsObsoleteRequests() {
        val moved = wake.minusMinutes(30)
        val requesting = night.copy(confidence = Confidence.PENDING, pending = PendingChange("change", ChangeKind.RETIME,
            moved.toString(), now.toString(), wake.toString(), night.identity))
        val status = NightStatus(Confidence.PENDING, null)
        assertEquals(plan, pendingTonightWakeChange(requesting, status, RuntimeState(), target, moved)?.lastConfirmedPlan)
        val obsolete = PendingRetime("change", night.identity.copy(revision = night.revision + 1), target,
            moved.toString(), "clock", wake.toString())
        assertNull(pendingTonightWakeChange(night, status, RuntimeState(retime = obsolete), target, moved))
    }

    @Test fun aFreshStartDoesNotInheritAConfirmedProgramme() {
        val starting = night.copy(applied = AppliedProgram(), confidence = Confidence.PENDING,
            pending = PendingChange("start", ChangeKind.START, wake.toString(), now.toString(), wake.toString()))
        val status = NightStatus(Confidence.PENDING, null)
        assertNull(pendingTonightWakeChange(starting, status, RuntimeState(), target, wake))
        assertNull(tonightRunningEvidence(starting, status.confidence, target, reported, now).confirmedPlan)
    }

    @Test fun thePhoneMinuteLabelFollowsClockRolloverAndAdjustmentInsideTheVerifiedStep() {
        val before = now.plusSeconds(59)
        val evidence = tonightRunningEvidence(night, Confidence.CONFIRMED, target, reported, before)
        assertEquals("23:40", Format.clock(requireNotNull(tonightPhoneTime(evidence, before))))
        assertEquals("23:41", Format.clock(requireNotNull(tonightPhoneTime(evidence, before.plusSeconds(1)))))
        assertEquals("23:38", Format.clock(requireNotNull(tonightPhoneTime(evidence, now.minusMinutes(2)))))
        assertNull(tonightPhoneTime(evidence, start.plusHours(1)))
    }

    @Test fun thePhoneClockCannotProvideAMarkerWhenTheTargetHasNoFreshReport() {
        val disconnected = tonightRunningEvidence(night, Confidence.CONFIRMED, target, null, now)
        val otherTarget = tonightRunningEvidence(night, Confidence.CONFIRMED, "ble:00:11:22:33:44:55", reported, now)
        assertNull(tonightPhoneTime(disconnected, now.plusMinutes(1)))
        assertNull(tonightPhoneTime(otherTarget, now.plusMinutes(1)))
    }

    @Test fun headlineSeparatesOutputsPausesPendingChangesAndUncertainty() {
        fun title(mode: Mode? = null, confidence: Confidence = Confidence.CONFIRMED,
            kind: ChangeKind? = null, state: TonightRefreshState? = null) =
            tonightHeroTitle(mode, confidence, kind, state)
        assertEquals(R.string.lake_running, title(Mode.COOL))
        assertEquals(R.string.tonight_planned_pause, title(Mode.WAIT))
        assertEquals(R.string.lake_starting, title(null, Confidence.PENDING, ChangeKind.START))
        assertEquals(R.string.lake_resuming, title(null, Confidence.PENDING, ChangeKind.RESUME))
        for (edit in listOf(ChangeKind.REAPPLY, ChangeKind.STAGE_FAN)) {
            assertEquals(R.string.quiet_change_pending, title(null, Confidence.PENDING, edit))
            assertEquals(R.string.tonight_refresh_unavailable, title(null, Confidence.UNKNOWN, edit))
        }
        assertEquals(R.string.lake_start_failed, title(null, Confidence.FAILED, ChangeKind.START))
        assertEquals(R.string.tonight_refresh_unavailable, title(null, Confidence.UNKNOWN, ChangeKind.START))
        assertEquals(R.string.tonight_refresh_checking, title(state = TonightRefreshState.CHECKING))
        assertEquals(R.string.tonight_refresh_unavailable, title(state = TonightRefreshState.UNAVAILABLE))
        assertEquals(R.string.tonight_refresh_unavailable, title())
    }

    @Test fun aBriefHoldCannotAdvanceOrExtendAStage() {
        assertEquals(0, heldHeroIndex(plan, 0, now, 120))
        assertNull(heldHeroIndex(plan, 0, start.plusMinutes(60), 120))
        assertNull(heldHeroIndex(plan, 0, now, firstReportBudgetMs))
        assertNull(heldHeroIndex(plan, 0, now, -1))
        assertNull(heldHeroIndex(null, 0, now, 120))
    }

    @Test fun aBriefForegroundRefreshHoldsOnlyAnExistingStage() {
        assertEquals(TonightRefreshState.HOLDING, tonightRefreshState(LinkState.READY, false, 0, 200))
        assertEquals(TonightRefreshState.CHECKING, tonightRefreshState(LinkState.READY, false, 0, null))
        assertEquals(TonightRefreshState.CHECKING,
            tonightRefreshState(LinkState.READY, false, firstReportBudgetMs, firstReportBudgetMs))
    }

    @Test fun checkingEndsOnFailureOrTheExistingReadingTimeout() {
        assertEquals(TonightRefreshState.CHECKING, tonightRefreshState(LinkState.CONNECTING, false, 0, 200))
        for (link in listOf(LinkState.SEARCHING, LinkState.BLUETOOTH_OFF, LinkState.UNAUTHORIZED)) {
            assertEquals(TonightRefreshState.UNAVAILABLE, tonightRefreshState(link, false, 0, 200))
        }
        assertEquals(TonightRefreshState.UNAVAILABLE,
            tonightRefreshState(LinkState.READY, false, READING_RECENT_MS, null))
        assertNull(tonightRefreshState(LinkState.READY, true, READING_RECENT_MS, null))
    }

    @Test fun theStageKeyCannotSurviveAnotherNightDeviceOrKnownDisconnect() {
        val key = requireNotNull(tonightStageKey(night, target, 0))
        org.junit.Assert.assertNotEquals(key, tonightStageKey(night.copy(recordId = "next"), target, 0))
        org.junit.Assert.assertNotEquals(key, tonightStageKey(night.copy(revision = 1), target, 0))
        org.junit.Assert.assertNotEquals(key, tonightStageKey(night, target, 1))
        assertNull(tonightStageKey(night, "ble:00:11:22:33:44:55", 0))
        assertNull(tonightStageKey(night.copy(actualEnd = wake.toString()), target, 0))
        assertNull(tonightStageKey(night.copy(confidence = Confidence.PENDING), target, 0))
    }

    @Test fun onlyNewProgressFromTheSelectedDeviceSupersedesTheHeldStage() {
        val resume = TonightResume(100, 10)
        val live = SourcedStatus(target, reported, receiptOrder = 11, measuredAtElapsedMs = 101)
        assertEquals(true, freshTonightProgress(live, target, resume))
        assertEquals(false, freshTonightProgress(live.copy(progressReceiptOrder = 10), target, resume))
        assertEquals(false, freshTonightProgress(live.copy(measuredAtElapsedMs = 99), target, resume))
        assertEquals(false, freshTonightProgress(live.copy(source = null), target, resume))
        assertEquals(false, freshTonightProgress(live, "ble:00:11:22:33:44:55", resume))
    }
}
