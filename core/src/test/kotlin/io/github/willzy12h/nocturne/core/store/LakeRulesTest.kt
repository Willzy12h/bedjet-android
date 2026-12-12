package io.github.willzy12h.nocturne.core.store

import io.github.willzy12h.nocturne.core.protocol.Mode
import java.time.ZonedDateTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class LakeRulesTest {
    @Test fun quietLakeFixtureReopensAllOptionalFields() {
        val text = requireNotNull(javaClass.getResource("/saved-data/1.4.4-beta.3/backup.json")).readText()
        val data = BackupCodec.decode(text)
        BackupValidator.requireValid(data)
        assertEquals(mapOf("FRIDAY" to 1380, "MONDAY" to 1260), data.settings.platform.autoStart?.fixedByDay)
        assertEquals(90, data.settings.manualFor("ble:02:00:00:00:00:42", Mode.COOL)?.minutes)
        assertEquals(48, data.settings.tonightStageFans?.temperatures?.get(2))
        assertEquals(data, BackupCodec.decode(BackupCodec.encode(data)))
    }

    @Test fun midnightAndSpringClockChangeUseTheLocalStartDay() {
        val rule = AutoStartSettings(fixedByDay = mapOf("SUNDAY" to 0))
        val saturday = ZonedDateTime.parse("2026-03-28T23:59:00Z[Europe/London]")
        assertEquals(saturday.plusMinutes(1), rule.nextFixedStart(saturday))
        assertEquals(2, rule.copy(fixedByDay = mapOf("SUNDAY" to 90)).nextFixedStart(saturday).hour)
    }

    @Test fun startDateUsesItsOwnClockEvenWhenYesterdayHadALaterTime() {
        val rule = AutoStartSettings(fixedByDay = mapOf("FRIDAY" to 1410, "SATURDAY" to 1170))
        val friday = ZonedDateTime.parse("2026-12-11T20:00Z")
        assertEquals(friday.plusMinutes(210), rule.nextFixedStart(friday))
        assertEquals(friday.plusMinutes(1410), rule.nextFixedStart(friday.plusHours(4).minusSeconds(1)))
        assertEquals(friday.plusDays(2).plusMinutes(150), rule.nextFixedStart(friday.plusDays(1)))
        assertTrue(rule.copy(fixedByDay = mapOf("FRIDAY" to 1440)).validationErrors().isNotEmpty())
        assertTrue(rule.copy(fixedByDay = mapOf("UNKNOWN" to 0)).validationErrors().isNotEmpty())
    }

    @Test fun manualTimerMemoryIsScopedAndSurvivesChangingTheFan() {
        val device = "ble:00:11:22:33:44:55"
        val settings = Settings().rememberManual(ManualControls(device, Mode.COOL, minutes = 90))
            .rememberManual(ManualControls(device, Mode.COOL, fanStep = 7))
        assertEquals(90, settings.manualFor(device, Mode.COOL)?.minutes)
        assertNull(settings.manualFor(device, Mode.HEAT))
        assertNull(settings.manualFor("ble:00:11:22:33:44:66", Mode.COOL))
        assertFalse(ManualControls(device, Mode.TURBO, minutes = 20).valid())
        assertFalse(ManualControls(device, Mode.COOL, minutes = 0).valid())
        assertFalse(ManualControls("demo", Mode.COOL, minutes = 90).valid())
    }
}
