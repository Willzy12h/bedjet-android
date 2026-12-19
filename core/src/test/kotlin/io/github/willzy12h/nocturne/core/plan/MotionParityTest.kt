package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.store.*
import java.time.ZonedDateTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class MotionParityTest {
    private val start = ZonedDateTime.parse("2026-12-18T23:30Z")
    private val wake = start.plusMinutes(450)

    @Test fun whenTheFanCurveCollapsesTheEditedIntervalKeepsItsOwnTime() {
        val profile = Presets.hotSleeper
        val base = PlanCompiler.compile(profile, start, wake)
        val edited = base.copy(steps = base.steps.mapIndexed { i, step ->
            if (i == 2) step.withFan(0, profile.limits) else step
        })
        for (shift in listOf(-30L, 30L)) {
            val moved = PlanCompiler.replan(profile, edited, start.plusHours(1), wake.plusMinutes(shift))!!
            val skip = moved.steps.single { it.step.mode == Mode.WAIT }
            assertEquals(start.plusMinutes(75), skip.startsAt)
            assertEquals(start.plusMinutes(if (shift < 0) 170 else 190), skip.endsAt)
            assertEquals(25, skip.restorePercent)
            assertEquals(null, skip.targetTemperature)
            assertEquals(25, moved.moment(skip.endsAt).row?.fanPercent)
            assertEquals(wake.plusMinutes(shift + 30), moved.end)
            assertTrue(moved.steps.zipWithNext().all { (a, b) -> a.endsAt == b.startsAt })
            assertTrue(moved.steps.filter { it.step.endsAtClockTime }.all { it.endsAt == moved.wakeUpStart })
        }
        assertEquals(25, base.steps[2].fanPercent)
        assertThrows<PlanException> { PlanCompiler.replan(profile, edited, start.plusMinutes(365), wake.minusMinutes(30)) }
    }

    @Test fun theExactClockBoundaryUsesADurationWithoutMakingTheSendGuardLessStrict() {
        val profile = Presets.summerCool
        val plan = PlanCompiler.compile(profile, start, wake)
        for (left in 9..11) {
            val earlier = wake.minusMinutes(30)
            val now = earlier.minusMinutes(20L + left)
            val moved = PlanCompiler.replan(profile, plan, now, earlier)!!
            assertEquals(left > PlanCompiler.MIN_CLOCK_TIME_STEP, moved.steps.first().step.endsAtClockTime)
            assertEquals(earlier.minusMinutes(20), moved.steps.first().endsAt)
            assertEquals(earlier, moved.wake)
        }
    }

    @Test fun legacyNapRemainsRecoverableButCannotBeRun() {
        val turbo = Phase(Mode.TURBO, 86, 100, 10)
        for (preset in listOf(NapPreset(opening = listOf(turbo, turbo.copy(minutes = 1))),
            NapPreset(opening = listOf(turbo, turbo)), NapPreset(untilWake = null))) {
            val bundle = BackupBundle(createdAt = start.toString(), profiles = Presets.all,
                settings = Settings(napPreset = preset))
            assertTrue(NapProgramme.needsReview(preset))
            assertThrows<PlanException> { NapProgramme.plan(preset, start) }
            val bytes = BackupCodec.verifiedBytes(BackupCodec.portable(bundle))
            val restored = BackupCodec.decode(bytes.decodeToString())
            assertEquals(bundle, restored)
            assertTrue(NapProgramme.needsReview(restored.settings.napPreset))
            val invalid = bundle.copy(settings = bundle.settings.copy(napPreset = preset.copy(
                opening = listOf(turbo.copy(fanPercent = 95), turbo))))
            assertThrows<BackupException> { BackupCodec.verifiedBytes(BackupCodec.portable(invalid)) }
        }
    }

    @Test fun anOverlongSavedNapNeedsReviewEvenIfANearerAlarmCouldShortenIt() {
        for (inherit in listOf(false, true)) {
            val preset = NapPreset(durationMinutes = NapProgramme.MAX_MINUTES + 1, useProfileOpening = inherit)
            val bundle = BackupBundle(createdAt = start.toString(), profiles = Presets.all,
                settings = Settings(napPreset = preset))
            val restored = BackupCodec.decode(BackupCodec.verifiedBytes(BackupCodec.portable(bundle)).decodeToString())
            assertEquals(preset, restored.settings.napPreset)
            assertTrue(NapProgramme.needsReview(preset))
            assertFalse(NapProgramme.canStart(preset))
            assertTrue(NapProgramme.canStart(preset.copy(durationMinutes = NapProgramme.MAX_MINUTES)))
            assertThrows<PlanException> { NapProgramme.plan(preset, start, start.plusMinutes(30), Presets.summerCool) }
            assertNull(NapProgramme.validate(preset.copy(durationMinutes = NapProgramme.MAX_MINUTES)))
        }
    }

    @Test fun scheduledCoolingAndSkippedStageSurviveRoundTrip() {
        val preset = NapPreset(afterWake = emptyList(), cooling = Phase(Mode.COOL, 49, 55, 15), skippedOpenings = setOf(1))
        val bundle = BackupBundle(createdAt = start.toString(), profiles = Presets.all, settings = Settings(napPreset = preset))
        val copy = BackupCodec.decode(BackupCodec.verifiedBytes(BackupCodec.portable(bundle)).decodeToString()).settings.napPreset
        val plan = NapProgramme.plan(copy, start)
        assertEquals(0, plan.steps[1].fanPercent)
        assertEquals(30, plan.steps[1].restorePercent)
        assertEquals(70, plan.steps[1].skippedControls?.temperature)
        assertEquals(55, plan.steps.last().fanPercent)
        assertEquals(49, plan.steps.last().targetTemperature)
        assertEquals(plan.wake.plusMinutes(15), plan.end)
        assertNotNull(NapProgramme.validate(preset.copy(cooling = preset.cooling!!.copy(minutes = 16))))
        assertNotNull(NapProgramme.validate(preset.copy(skippedOpenings = setOf(9))))
    }
}
