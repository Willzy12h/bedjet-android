package io.github.willzy12h.nocturne.core.store

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RestoreJournalFilesTest {
    @Test fun acceptsEveryPreviouslyReadableSetInEitherOrder() {
        val existingSets = listOf(
            listOf("profiles.json", "settings.json", "history.json", "slot-backups.json"),
            listOf("profiles.json", "history.json"),
            listOf("settings.json", "active-night.json", "runtime.json"),
            listOf("profiles.json"),
            listOf("profiles.json", "settings.json"),
        )
        for (files in existingSets) {
            assertTrue(RestoreJournalFiles.supports(files), files.toString())
            assertTrue(RestoreJournalFiles.supports(files.reversed()), files.toString())
        }
    }

    @Test fun rejectsUnsupportedCombinationsDuplicatesAndUnknownPaths() {
        assertFalse(RestoreJournalFiles.supports(listOf("settings.json", "runtime.json")))
        assertFalse(RestoreJournalFiles.supports(listOf("profiles.json", "profiles.json")))
        assertFalse(RestoreJournalFiles.supports(listOf("../profiles.json")))
        assertFalse(RestoreJournalFiles.supports(emptyList()))
    }
}
