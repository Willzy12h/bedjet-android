package io.github.willzy12h.nocturne.core.store

import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.night.AppliedProgram
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.plan.Block
import io.github.willzy12h.nocturne.core.protocol.Mode
import java.time.ZonedDateTime
import kotlinx.serialization.Serializable

@Serializable
enum class EventKind { STARTED, RETIMED, SNOOZED, EXTENDED, STOPPED, ENDED, UNIT_NOTICE, ERROR, REMOTE_CHANGE, RECOVERED, MORNING_FEEDBACK, MORNING_SUGGESTION_APPLIED, TEMPORARY }

@Serializable
enum class MorningComfort { TOO_HOT, JUST_RIGHT, TOO_COLD }

@Serializable
enum class Bedding { CLOUD_SHEET, UNDER_DUVET }

/** Times are ISO-8601 zoned date-times, as `ZonedDateTime.toString()` writes them. */
@Serializable
data class HistoryEvent(val at: String, val kind: EventKind, val detail: String, val comfort: MorningComfort? = null,
    val bedding: Bedding? = null)

@Serializable
data class RecordedStep(val block: Block, val mode: Mode, val temperature: Int, val fanPercent: Int, val startsAt: String, val minutes: Int) {
    // WAIT still carries protocol placeholders in old backups and active programmes.
    val outputPercent: Int? get() = when {
        mode == Mode.WAIT -> 0
        mode.usesFan -> fanPercent
        else -> null
    }
    val targetTemperature: Int? get() = temperature.takeIf { mode.usesTemperature }
}

@Serializable
data class TempSample(val at: String, val room: Int, val air: Int)

/** One night: what was planned, and what happened. */
@Serializable
data class NightRecord(
    val id: String,
    val profileId: String,
    val profileName: String,
    val startedAt: String,
    val wakeAt: String,
    val wakeFromAlarm: Boolean,
    val steps: List<RecordedStep> = emptyList(),
    val events: List<HistoryEvent> = emptyList(),
    val temperatures: List<TempSample> = emptyList(),
    /** The BedJet the night ran on, as a [DeviceId]; [Migrations.UNKNOWN_DEVICE] for nights saved before this was recorded. */
    val deviceId: String = Migrations.UNKNOWN_DEVICE,
    val revisions: List<AppliedProgram> = emptyList(),
    /** Kept for equipment diagnostics, excluded from real sleep views and integrations. */
    val isTestRun: Boolean = false,
    /** Set only after this app receives confirmation of the real BedJet's programme. Legacy/imported data has no proof. */
    val bedJetRunConfirmed: Boolean = false,
    /** Natural completion of that confirmed programme, persisted through the local ending journal. */
    val confirmedCompletionAt: String? = null,
    /** Monotonic provider version; a successful upsert is acknowledged separately. */
    val healthExportVersion: Long = 0,
    val healthExportedVersion: Long = 0,
    val isNap: Boolean = false,
    /** Receipt time of a standby report from this BedJet while ending the run. */
    val standbyObservedAt: String? = null,
    /** Most recent saved report matching the running programme, possibly earlier than the actual stop. */
    val lastRunningObservedAt: String? = null,
    val isQuickPreset: Boolean = false,
)

object History {
    /** A live recovery prompt needs a confirmed start and a recorded issue in the currently tracked programme. */
    fun currentRecoveryIssue(record: NightRecord, active: ActiveNight?, selectedDevice: String?): HistoryEvent? {
        if (active == null || selectedDevice == null || !record.bedJetRunConfirmed || record.isTestRun ||
            active.recordId != record.id || active.confidence != Confidence.UNKNOWN || active.trackingManual ||
            !DeviceId.same(active.deviceId, selectedDevice) || !DeviceId.same(record.deviceId, selectedDevice)
        ) return null
        val started = record.events.lastOrNull { it.kind == EventKind.STARTED } ?: return null
        val startedAt = runCatching { ZonedDateTime.parse(started.at).toInstant() }.getOrNull() ?: return null
        return record.events.asReversed().takeWhile { it.kind != EventKind.STARTED && it.kind != EventKind.RECOVERED }
            .firstOrNull { event ->
                event.kind == EventKind.ERROR && event.detail.isNotBlank() &&
                    runCatching { ZonedDateTime.parse(event.at).toInstant() >= startedAt }.getOrDefault(false)
            }
    }

    /** How long nights are kept, in days, unless Settings › Sleep chooses another of [KEEP_OPTIONS]. */
    const val DEFAULT_KEEP_DAYS = 90
    val KEEP_OPTIONS = listOf(7, 30, 90, 365)

    /** [keepDays] outside [KEEP_OPTIONS] falls back to [DEFAULT_KEEP_DAYS], so a bad value can never delete everything. */
    fun keepDays(saved: Int): Int = saved.takeIf { it in KEEP_OPTIONS } ?: DEFAULT_KEEP_DAYS

    fun prune(records: List<NightRecord>, now: ZonedDateTime, keepDays: Int = DEFAULT_KEEP_DAYS): List<NightRecord> {
        val cutoff = now.minusDays(keepDays(keepDays).toLong())
        return records.filter { runCatching { ZonedDateTime.parse(it.startedAt) }.getOrNull()?.isAfter(cutoff) ?: false }
    }

    fun addEvent(records: List<NightRecord>, id: String, event: HistoryEvent, standbyObservedAt: String? = null): List<NightRecord> =
        records.map { record ->
            if (record.id != id) record else record.copy(events = record.events + event,
                standbyObservedAt = standbyObservedAt?.takeUnless { record.isTestRun || DeviceId.isDemo(record.deviceId) }
                    ?: record.standbyObservedAt)
        }

    /** The nights run on [deviceId]. */
    fun forDevice(records: List<NightRecord>, deviceId: String): List<NightRecord> = records.filter { it.deviceId == deviceId }

    /** Every night except the demo unit's, for views that should show only real ones. Nothing is deleted. */
    fun withoutDemo(records: List<NightRecord>): List<NightRecord> = records.filterNot { DeviceId.isDemo(it.deviceId) }
}
