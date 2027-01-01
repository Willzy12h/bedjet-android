package io.github.willzy12h.nocturne.core.store

import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.core.plan.NapPreset
import io.github.willzy12h.nocturne.core.plan.WakingDayRule
import io.github.willzy12h.nocturne.core.protocol.Mode
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import java.io.File
import java.time.DayOfWeek

/**
 * Profiles, settings and a backup file written by each released version, read the way this version reads them.
 * An update that couldn't read one would show the built-in profiles and default settings instead of the person's own.
 * Add the new version's files to `saved-data/` at each release (AGENTS.md says how).
 */
class SavedDataCompatibilityTest {
    private val versions: List<File> = File(requireNotNull(javaClass.getResource("/saved-data")).toURI())
        .listFiles { file -> file.isDirectory }.orEmpty().sortedBy { it.name }

    @Test fun `beta 8 keeps the remembered Cool settings in local data and backups`() {
        val saved = versions.single { it.name == "1.1.0-beta.8" }
        val settings = BackupCodec.json.decodeFromString(Settings.serializer(), File(saved, "settings.json").readText())
        val backup = BackupCodec.decode(File(saved, "backup.json").readText())
        val expected = ManualControls("ble:02:00:00:00:00:08", Mode.COOL, temperature = 46, fanStep = 11)
        assertEquals(expected, settings.manualFor(settings.targetDevice, Mode.COOL))
        assertEquals(expected, backup.settings.manualFor(backup.settings.targetDevice, Mode.COOL))
        assertEquals(NapPreset(), settings.napPreset)
        assertEquals(settings.napPreset, backup.settings.napPreset)
        assertEquals(BackupCodec.SCHEMA, backup.schema)
        assertTrue(backup.history.none { it.isNap })
    }

    @Test fun `beta 9 keeps the edited nap and observed BedJet history`() {
        val saved = versions.single { it.name == "1.1.0-beta.9" }
        val settings = BackupCodec.json.decodeFromString(Settings.serializer(), File(saved, "settings.json").readText())
        val backup = BackupCodec.decode(File(saved, "backup.json").readText())
        assertEquals(NapPreset(durationMinutes = 105), settings.napPreset)
        assertEquals(settings, backup.settings)
        val nap = backup.history.single { it.isNap }
        assertEquals("2026-11-20T14:54:00Z", nap.lastRunningObservedAt)
        assertEquals("2026-11-20T14:55:00Z", nap.standbyObservedAt)
    }

    @Test fun `upgrade keeps the previous release plan and leaves scheduled reminders off`() {
        val previous = versions.single { it.name == "1.4.2" }
        val candidate = versions.single { it.name == "1.4.3" }
        fun settings(version: File) =
            BackupCodec.json.decodeFromString(Settings.serializer(), File(version, "settings.json").readText())
        fun backup(version: File) = BackupCodec.decode(File(version, "backup.json").readText())
            .also(BackupValidator::requireValid)

        val oldSettings = settings(previous)
        val oldBackup = backup(previous)
        assertEquals(oldSettings, oldBackup.settings)
        assertEquals(false, oldSettings.platform.scheduledStartReminder)
        assertEquals(25, oldSettings.platform.reminderMinutes)
        assertEquals(AutoStartMode.BEFORE_WAKE, oldSettings.platform.autoStart?.mode)
        assertEquals(450, oldSettings.platform.autoStart?.minutesBeforeWake)
        assertTrue(oldSettings.quietNightNotification)
        assertTrue(oldSettings.stageBarsByDuration)
        assertEquals("own-1", oldSettings.weeklySchedule?.profileIdFor(java.time.DayOfWeek.TUESDAY))
        assertEquals("synthetic-cool", oldSettings.customPresets.single().id)
        val guarded = oldBackup.profiles.single { it.id == "preset-summer" }.wakeSource
        assertTrue(guarded.usesWakeGuard)
        assertEquals(435, guarded.defaultWakeMinute)

        val newSettings = settings(candidate)
        val newBackup = backup(candidate)
        assertEquals(oldSettings.copy(platform = oldSettings.platform.copy(scheduledStartReminder = true)), newSettings)
        assertEquals(oldBackup.copy(settings = newSettings), newBackup)
    }

    @Test fun `beta backs up wake rules while unconfigured backups keep their old shape`() {
        val previous = versions.single { it.name == "1.4.3" }
        val candidate = versions.single { it.name == "1.4.4-beta.1" }
        val oldBackup = BackupCodec.decode(File(previous, "backup.json").readText())
        assertEquals(null, oldBackup.settings.wakeProtection)
        val oldShape = BackupCodec.json.parseToJsonElement(BackupCodec.encode(oldBackup)).jsonObject
            .getValue("settings").jsonObject
        assertTrue("wakeProtection" !in oldShape)
        assertTrue("tonightWakeWindow" !in oldShape)

        val settings = BackupCodec.json.decodeFromString(Settings.serializer(), File(candidate, "settings.json").readText())
        val restored = BackupCodec.decode(File(candidate, "backup.json").readText()).also(BackupValidator::requireValid)
        assertEquals(settings, restored.settings)
        val protection = requireNotNull(settings.wakeProtection)
        assertEquals(WakingDayRule(435, 390, 480), protection.rule(DayOfWeek.MONDAY))
        assertEquals(WakingDayRule(525, 480, 570), protection.rule(DayOfWeek.SATURDAY))
    }

    @Test fun `upgrading from 1_4_4 preserves immediate airflow until explicitly changed`() {
        fun read(version: String): BackupBundle {
            val directory = versions.single { it.name == version }
            val backup = BackupCodec.decode(File(directory, "backup.json").readText())
            val settings = BackupCodec.json.decodeFromString(Settings.serializer(), File(directory, "settings.json").readText())
            assertEquals(settings, backup.settings)
            assertEquals(backup, BackupCodec.decode(BackupCodec.encode(backup)))
            return backup
        }
        val installed = read("1.4.4")
        val optedIn = read("2.0.0")
        assertEquals(false, installed.settings.gradualFan)
        assertEquals(false, "gradualFan" in BackupCodec.json.parseToJsonElement(BackupCodec.encode(installed))
            .jsonObject.getValue("settings").jsonObject)
        assertEquals(installed.copy(createdAt = optedIn.createdAt, settings = installed.settings.copy(gradualFan = true)), optedIn)
    }

    @Test fun `2_1_2 restores the selected wake preference and keeps the previous alarm default on upgrade`() {
        fun read(name: String): BackupBundle {
            val dir = versions.single { it.name == name }
            val settings = BackupCodec.json.decodeFromString(Settings.serializer(), File(dir, "settings.json").readText())
            return BackupCodec.decode(File(dir, "backup.json").readText()).also { assertEquals(settings, it.settings) }
        }
        val old = read("2.1.1")
        val current = read("2.1.2")
        assertEquals(WakePreference.FOLLOW_PHONE, old.settings.wakePreference)
        assertEquals(old.copy(createdAt = current.createdAt,
            settings = old.settings.copy(wakePreference = WakePreference.CONFIRM_PHONE)), current)
    }

    @TestFactory fun `every released version's saved data still reads`(): List<DynamicTest> {
        assertTrue(versions.size >= 4, "saved-data holds a folder per released version")
        return versions.map { version ->
            DynamicTest.dynamicTest(version.name) {
                val profiles = BackupCodec.json.decodeFromString(ListSerializer(Profile.serializer()), File(version, "profiles.json").readText())
                val settings = BackupCodec.json.decodeFromString(Settings.serializer(), File(version, "settings.json").readText())
                val backup = BackupCodec.decode(File(version, "backup.json").readText())
                // What each file was written with, so nothing the person changed falls back to a default unnoticed.
                val summer = profiles.first { it.id == "preset-summer" }
                assertEquals(Triple("Summer, cooler", setOf(6, 7), 70), Triple(summer.name, summer.days, summer.middle.fanStart))
                assertEquals(setOf(1, 2, 3), profiles.first { it.id == "own-1" }.days)
                assertEquals(1 to true, settings.workingSlot to settings.fahrenheit)
                assertEquals(profiles, backup.profiles)
                assertEquals(1 to true, backup.settings.workingSlot to backup.settings.fahrenheit)
            }
        }
    }
}
