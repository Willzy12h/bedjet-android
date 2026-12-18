package io.github.willzy12h.nocturne.core.store

import io.github.willzy12h.nocturne.core.night.AppliedProgram
import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.core.plan.Plan
import io.github.willzy12h.nocturne.core.plan.PlannedStep
import io.github.willzy12h.nocturne.core.plan.Presets
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.core.protocol.ProgramStep
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.ZonedDateTime

class HistoryArchiveTest {
    private val at = ZonedDateTime.parse("2026-12-18T22:30Z")

    private fun history(count: Int): BackupBundle {
        val profile = Presets.summerCool
        val rows = List(count) { index ->
            val start = at.minusDays(index.toLong())
            val wake = start.plusMinutes(440)
            val plan = Plan(start, wake, List(11) { i ->
                PlannedStep(Block.MIDDLE, ProgramStep(Mode.COOL, 6, 44, 0, 40),
                    start.plusMinutes(i * 40L), 40)
            })
            val applied = AppliedProgram.from(plan)
            val updates = if (index % 7 == 0) listOf(applied, applied.copy(revision = 1)) else listOf(applied)
            NightRecord("id-$index", profile.id, "A longer name with a moon ☾", start.toString(), wake.toString(), false,
                steps = applied.steps, revisions = updates,
                events = listOf(HistoryEvent(start.toString(), EventKind.RETIMED, "Checked wake")),
                temperatures = listOf(TempSample(start.toString(), 43, 44)))
        }
        return BackupBundle(createdAt = at.toString(), profiles = listOf(profile), settings = Settings(), history = rows)
    }

    @Test fun ordinaryCopiesRemainLegacyReadable() {
        val small = history(90)
        assertEquals(BackupCodec.encode(small), BackupCodec.portable(small))
        assertEquals(small, BackupCodec.decode(BackupCodec.portable(small)))
    }

    @Test fun aYearSurvivesPortableAndAtomicSnapshotRoundTrips(@TempDir dir: Path) {
        val year = history(365)
        val archive = BackupCodec.portable(year)
        assertTrue(archive.contains("\"archiveVersion\":1"))
        assertTrue(BackupCodec.verifiedBytes(archive).size <= BackupValidator.MAX_BYTES)
        assertEquals(year, BackupCodec.decode(archive))
        val store = SnapshotStore(dir) { at }
        val info = store.save(year, "My checked copy", false)
        assertEquals(year, store.load(info.id))
        store.redactHistory { it.id != "id-300" }
        assertEquals(year.history.filterNot { it.id == "id-300" }, store.load(info.id)!!.history)
    }

    @Test fun mixedOrInterruptedPartsCannotBeRestoredOrReplaceTheGoodSnapshot(@TempDir dir: Path) {
        val bundle = history(93)
        val store = SnapshotStore(dir) { at }
        val good = store.save(bundle, "Good", true)
        val archive = HistoryArchive.pack(bundle)
        val start = archive.lastIndexOf("\"data\":[\"") + "\"data\":[\"".length
        val altered = archive.replaceRange(start, start + 1, if (archive[start] == 'X') "Y" else "X")
        for (bad in listOf(altered, archive.dropLast(32), archive.replace("\"records\":93", "\"records\":92"))) {
            assertThrows(BackupException::class.java) { BackupCodec.verifiedBytes(bad) }
        }
        val badBundle = bundle.copy(history = bundle.history + bundle.history.first())
        assertThrows(BackupException::class.java) { store.save(badBundle, "Bad", true) }
        assertEquals(listOf(good), store.list())
        assertEquals(bundle, store.load(good.id))
    }
}
