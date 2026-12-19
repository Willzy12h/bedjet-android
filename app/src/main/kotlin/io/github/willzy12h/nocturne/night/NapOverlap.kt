package io.github.willzy12h.nocturne.night

import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.core.plan.AlarmPolicy
import io.github.willzy12h.nocturne.core.plan.NightPreview
import io.github.willzy12h.nocturne.core.plan.Profile
import io.github.willzy12h.nocturne.core.plan.TonightOverride
import io.github.willzy12h.nocturne.core.store.AutoStartSettings
import io.github.willzy12h.nocturne.platform.AutoStartPlan
import io.github.willzy12h.nocturne.platform.AutoStartSchedule
import io.github.willzy12h.nocturne.platform.AutoStartTicket
import io.github.willzy12h.nocturne.platform.AutoStartWakeSource
import io.github.willzy12h.nocturne.platform.ChargerJobs
import java.time.ZonedDateTime

/** The same wake resolution for a reviewed overlap and for actual automatic delivery. */
internal fun automaticProgramme(graph: Graph, profile: Profile, automatic: AutoStartPlan?, at: ZonedDateTime) = run {
    val settings = graph.repository.settings.value
    val alarm = AlarmSource.describe(graph.context, settings)
    val guarded = AlarmPolicy(settings).requiresWakeConfirmation(profile) &&
        automatic?.wakeSource == AutoStartWakeSource.ALARM
    val override = settings.resolveWakeOverride(at).takeUnless { guarded }
        ?: automatic?.wakeAt?.let { TonightOverride(it.toString(), at.toString()) }
    NightPreview.forStartNow(profile, at, alarm?.time, override, settings, alarm?.creator, automatic?.startAt)
}

internal data class NapOverlap(val ticket: AutoStartTicket, val name: String, val off: ZonedDateTime)

/** A nap can cross midnight and overlap two different custom weekdays. Include both
 * programmes' after-wake steps. Touching endpoints are not overlaps. */
internal fun napOverlaps(graph: Graph, start: ZonedDateTime, off: ZonedDateTime,
    config: AutoStartSettings = AutoStartSchedule.settings(graph)): List<NapOverlap> {
    if (!config.enabled || graph.repository.settings.value.demoMode || !off.isAfter(start)) return emptyList()
    val result = mutableListOf<NapOverlap>()
    val now = graph.now()
    var from = now.minusMinutes(15).plusNanos(1)
    // A start chosen in the time picker is at most one day ahead. Bound iteration
    // also for malformed persisted extras, repeated local times and defensive callers.
    repeat(8) {
        val next = AutoStartSchedule.next(graph, from, config) ?: return result
        if (next.startAt.isBefore(from) || !next.startAt.isBefore(off)) return result
        if (!AutoStartSchedule.claimed(graph, next.key) && !ScheduledNap.deliveredSkip(graph, next.ticket())) {
            val planned = automaticProgramme(graph, next.profile, next, maxOf(now, next.startAt)).plan
            if (planned != null && planned.end.isAfter(start)) {
                result += NapOverlap(next.ticket(), next.profile.name, planned.end)
            }
        }
        from = next.startAt.plusNanos(1)
    }
    return result
}

internal sealed interface AutoStartEdit {
    data object Applied : AutoStartEdit
    data object Changed : AutoStartEdit
    data class Review(val prior: AutoStartSettings, val updated: AutoStartSettings, val booking: ScheduledNap,
        val overlaps: List<NapOverlap>) : AutoStartEdit
}

/** Re-read the dated starts and the nap inside the settings writer. A positive response
 * authorises only the list that was shown, even if a picker or permission prompt took time. */
internal suspend fun saveAutomaticSchedule(graph: Graph, expected: AutoStartSettings?, target: String?,
    approved: AutoStartEdit.Review? = null, transform: (AutoStartSettings) -> AutoStartSettings): AutoStartEdit {
    var result: AutoStartEdit = AutoStartEdit.Changed
    var reservation: AutoStartEdit.Review? = null
    try {
        graph.repository.updateSettings { current ->
            val before = AutoStartSchedule.settings(graph)
            if (current.demoMode || (expected != null && (before != expected || current.targetDevice != target)))
                return@updateSettings current
            val next = transform(before)
            if (next.validationErrors().isNotEmpty() || (next.enabled && graph.repository.profile(next.profileId!!) == null))
                return@updateSettings current
            val booking = ScheduledNap.pending(graph)?.takeIf { it.device == current.targetDevice &&
                ZonedDateTime.parse(it.start).isAfter(graph.now()) }
            val check = booking?.let {
                AutoStartEdit.Review(before, next, it, napOverlaps(graph, ZonedDateTime.parse(it.start), it.off, next))
            }
            if (approved != null && check != approved) return@updateSettings current
            if (check != null && approved == null && check.overlaps.any { it.ticket.fingerprint !in check.booking.skips }) {
                result = check
                return@updateSettings current
            }
            if (check != null && check.booking.skips != check.overlaps.map { it.ticket.fingerprint }) {
                if (!ScheduledNap.approveStarts(graph, check.booking, check.overlaps)) return@updateSettings current
                reservation = check
            }
            result = AutoStartEdit.Applied
            current.copy(platform = current.platform.copy(autoStart = next, chargerAutoStart = false, chargerDevice = null))
        }
    } finally {
        // A failed settings write must not drop the previously agreed skips. Never
        // replace a different job if the booking was cancelled or replaced meanwhile.
        reservation?.let { change ->
            if (graph.repository.settings.value.platform.autoStart != change.updated) {
                val booked = change.booking.copy(skips = change.overlaps.map { it.ticket.fingerprint })
                ScheduledNap.replaceStarts(graph, booked, change.booking.skips)
            }
        }
    }
    if (result == AutoStartEdit.Applied) ChargerJobs.sync(graph)
    return result
}
