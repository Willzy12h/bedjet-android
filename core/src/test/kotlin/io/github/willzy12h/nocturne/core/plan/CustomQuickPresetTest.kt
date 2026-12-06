package io.github.willzy12h.nocturne.core.plan

import io.github.willzy12h.nocturne.core.protocol.*
import io.github.willzy12h.nocturne.core.store.*
import java.time.ZonedDateTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CustomQuickPresetTest {
    private val start = ZonedDateTime.parse("2026-10-25T01:55:00+01:00[Europe/London]")
    private val sequence = QuickPreset("quiet", "Turbo, rest and cool",
        listOf(Mode.TURBO, Mode.WAIT, Mode.COOL).map(QuickPreset.Companion::defaultStep))

    @Test fun orderedSequenceSurvivesBackupAndUsesHardwareWait() {
        val bundle = BackupBundle(createdAt = start.toString(), profiles = emptyList(), settings = Settings(customPresets = listOf(sequence)))
        val saved = BackupCodec.decode(BackupCodec.encode(bundle)).settings.customPresets.single()
        assertEquals(sequence, saved)
        assertEquals(emptyList<String>(), BackupValidator.validate(bundle))
        val plan = saved.plan(start)
        assertEquals(listOf(ProgramStep(Mode.TURBO, 19, 86, 0, 10), ProgramStep(Mode.WAIT, 0, 80, 0, 10),
            ProgramStep(Mode.COOL, 5, 44, 0, 30)), plan.programSteps)
        assertEquals(start.plusMinutes(50), plan.end)
        assertEquals(null, CommandSafety.programme(StoredProgram(saved.name, plan.programSteps), start.toLocalTime()))
        assertTrue(BackupCodec.json.decodeFromString(Settings.serializer(), "{}").customPresets.isEmpty())
    }

    @Test fun zeroFanMakesATimedPauseAndInvalidSettingsAreRefused() {
        val cool = sequence.steps.last()
        val chosenOff = sequence.copy(steps = listOf(cool.copy(fanPercent = 0, minutes = 17)))
        assertEquals(ProgramStep(Mode.WAIT, 0, 80, 0, 17), chosenOff.plan(start).programSteps.single())
        val invalid = listOf(cool.copy(temperature = 45), cool.copy(fanPercent = 4), cool.copy(minutes = 720),
            sequence.steps.first().copy(minutes = 9), sequence.steps.first().copy(fanPercent = 0))
        invalid.forEach { assertNotNull(sequence.copy(steps = listOf(it)).problem()) }
        assertNotNull(sequence.copy(steps = List(33) { cool }).problem())
        assertNotNull(sequence.copy(steps = List(2) { sequence.steps.first() }).problem())
        val duplicate = BackupBundle(createdAt = start.toString(), profiles = emptyList(),
            settings = Settings(customPresets = listOf(sequence, sequence)))
        assertTrue(BackupValidator.validate(duplicate).isNotEmpty())
    }
}
