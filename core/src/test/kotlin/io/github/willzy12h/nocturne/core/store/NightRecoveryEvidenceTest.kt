package io.github.willzy12h.nocturne.core.store

import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.Confidence
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NightRecoveryEvidenceTest {
    private val target = "ble:AA:BB:CC:DD:EE:FF"
    private val started = HistoryEvent("2026-12-06T22:00Z", EventKind.STARTED, "Confirmed")
    private val issue = HistoryEvent("2026-12-06T23:00Z", EventKind.ERROR, "Transition unconfirmed")
    private val saved = NightRecord("night", "profile", "Cool", started.at, "2026-12-07T07:00Z", false,
        events = listOf(started, issue), deviceId = target, bedJetRunConfirmed = true)
    private val active = ActiveNight(saved.id, saved.profileId, saved.startedAt, saved.wakeAt, false, 2,
        saved.wakeAt, saved.wakeAt, deviceId = target)

    @Test fun onlyTheMatchingInterruptedCurrentNightOffersRecovery() {
        assertEquals(issue, History.currentRecoveryIssue(saved, active, target))
        assertNull(History.currentRecoveryIssue(saved, null, target))
        assertNull(History.currentRecoveryIssue(saved, active.copy(recordId = "other"), target))
        assertNull(History.currentRecoveryIssue(saved, active, "ble:00:11:22:33:44:55"))
    }

    @Test fun aNormalRecoveredOrLegacyNightDoesNotReofferAnOldIssue() {
        assertNull(History.currentRecoveryIssue(saved, active.copy(confidence = Confidence.CONFIRMED), target))
        assertNull(History.currentRecoveryIssue(saved.copy(bedJetRunConfirmed = false), active, target))
        val recovered = HistoryEvent("2026-12-06T23:10Z", EventKind.RECOVERED, "Recovered")
        assertNull(History.currentRecoveryIssue(saved.copy(events = saved.events + recovered), active, target))
        assertNull(History.currentRecoveryIssue(saved.copy(events = listOf(issue)), active, target))
    }

    @Test fun preStartGuidanceUsesARecordedMarkerAndDoesNotGuessFromLegacyText() {
        val legacy = BackupCodec.json.decodeFromString(LoggedNotice.serializer(),
            """{"at":"2026-12-06T22:00Z","kind":"PROBLEM","title":"Automatic start","text":"Skipped"}""")
        assertFalse(NotificationLog.hasSkippedAutomaticStart(listOf(legacy)))
        val recordedSkip = legacy.copy(automaticStartSkippedBeforeRun = true)
        val savedSkip = BackupCodec.json.decodeFromString(LoggedNotice.serializer(),
            BackupCodec.json.encodeToString(LoggedNotice.serializer(), recordedSkip))
        assertTrue(NotificationLog.hasSkippedAutomaticStart(listOf(savedSkip)))
    }
}
