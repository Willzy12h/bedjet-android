package io.github.willzy12h.nocturne.night

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.os.PersistableBundle
import io.github.willzy12h.nocturne.Graph
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.plan.NapPreset
import io.github.willzy12h.nocturne.core.store.LoggedNotice
import io.github.willzy12h.nocturne.core.store.NoticeKind
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.diagnostics.RadioEvent
import io.github.willzy12h.nocturne.diagnostics.RadioSource
import io.github.willzy12h.nocturne.platform.AutoStartTicket
import io.github.willzy12h.nocturne.platform.ChargerJobs
import kotlinx.coroutines.flow.update
import io.github.willzy12h.nocturne.service.BedJetService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.time.Duration
import java.time.ZonedDateTime
import java.util.UUID

/** Only the reviewed phone, unit, programme and minute may use this one-shot job. */
internal data class ScheduledNap(
    val id: String, val device: String, val slot: Int, val generation: Long, val presetHash: String,
    val profileHash: String?, val start: String, val end: String, val duration: Int?,
    val alarmAt: String?, val alarmCreator: String?, val alarmUid: Int?, val coolMinutes: Int = 0,
    /** Private, bounded snapshot of the reviewed programme. A missing copy identifies a legacy job. */
    val programme: NapPreset? = null,
    /** Only the specifically reviewed Auto-start occurrences, never a repeating weekday. */
    val skips: List<String> = emptyList(),
) {
    val off: ZonedDateTime get() = ZonedDateTime.parse(end).plusMinutes(coolMinutes.toLong())
    fun reviewedStarts(graph: Graph): Boolean =
        napOverlaps(graph, ZonedDateTime.parse(start), off).all { it.ticket.fingerprint in skips }

    fun usesOpening(profile: io.github.willzy12h.nocturne.core.plan.Profile): Boolean =
        profileHash != null && profileHash == reviewedProfileHash(profile)

    fun matchesPreset(saved: NapPreset): Boolean = hash(saved) == presetHash

    fun matchesProgramme(graph: Graph): Boolean {
        val settings = graph.repository.settings.value
        val at = ZonedDateTime.parse(start)
        if (settings.deviceId() != device || settings.workingSlot != slot || !matchesPreset(settings.napPreset) ||
            at.zone != graph.now().zone || graph.repository.runtime.value.generation != generation) return false
        return if ((programme ?: settings.napPreset).useProfileOpening)
            graph.repository.tonightsProfile(at)?.let(::usesOpening) == true
        else profileHash == null
    }

    /** The one-shot job is removed after delivery. A move later on the same date
     * is a new occurrence, so never turn the reviewed starts into whole-night skips. */
    suspend fun retainReviewedStarts(graph: Graph) {
        if (skips.isEmpty()) return
        graph.repository.updateAutomation { state ->
            val additions = skips.map { SKIP_PREFIX + it }.filterNot { it in state.claims }
            state.copy(claims = (state.claims + additions).takeLast(256))
        }
    }

    fun due(now: ZonedDateTime): Boolean {
        val at = ZonedDateTime.parse(start)
        return !now.isBefore(at) && now.isBefore(at.plusMinutes(1)) && now.isBefore(ZonedDateTime.parse(end))
    }

    fun request(graph: Graph): NightActions.NapStart? {
        val settings = graph.repository.settings.value
        if (pending(graph) != this || graph.sessions.released.value || !matchesProgramme(graph) ||
            graph.repository.activeNight.value != null || !reviewedStarts(graph)) return null
        val selected = programme ?: settings.napPreset
        if (!io.github.willzy12h.nocturne.core.plan.NapProgramme.canStart(selected)) return null
        val profile = graph.repository.tonightsProfile().takeIf { selected.useProfileOpening }
        if (profile?.let(::reviewedProfileHash) != profileHash) return null
        val alarm = if (alarmAt == null) null else {
            AlarmSource.describe(graph.context, settings)?.takeIf {
                it.time.isEqual(ZonedDateTime.parse(alarmAt)) && it.creator == alarmCreator && it.creatorUid == alarmUid
            } ?: return null
        }
        return graph.actions.captureNap(profile, alarm?.time ?: ZonedDateTime.parse(end), alarm,
            coolMinutes = coolMinutes, programme = selected)
    }

    companion object {
        const val JOB_ID = -6102
        private const val MAX_PROGRAMME_CHARS = 6_000
        private fun hash(preset: NapPreset): String = MessageDigest.getInstance("SHA-256")
            .digest(Json.encodeToString(preset).toByteArray()).joinToString("") { "%02x".format(it) }
        fun pending(graph: Graph): ScheduledNap? = pending(graph.context)
        private const val SKIP_PREFIX = "nap-skip:"
        fun deliveredSkip(graph: Graph, ticket: AutoStartTicket): Boolean =
            SKIP_PREFIX + ticket.fingerprint in graph.repository.automation.value.claims
        fun skips(graph: Graph, ticket: AutoStartTicket): Boolean =
            deliveredSkip(graph, ticket) || pending(graph)?.skips?.contains(ticket.fingerprint) == true
        fun reservedStarts(graph: Graph): Set<String> = buildSet {
            pending(graph)?.let { addAll(it.skips) }
            graph.repository.automation.value.claims.forEach {
                if (it.startsWith(SKIP_PREFIX)) add(it.removePrefix(SKIP_PREFIX))
            }
        }
        fun pending(context: android.content.Context): ScheduledNap? =
            context.getSystemService(JobScheduler::class.java)?.getPendingJob(JOB_ID)?.extras?.let(::read)
        fun read(extras: PersistableBundle): ScheduledNap? = with(extras) {
            val start = getString("start") ?: return null
            val end = getString("end") ?: return null
            if (runCatching { ZonedDateTime.parse(start); ZonedDateTime.parse(end) }.isFailure) return null
            val programme = if (containsKey("programme")) {
                val encoded = getString("programme")?.takeIf { it.length <= MAX_PROGRAMME_CHARS } ?: return null
                runCatching { Json.decodeFromString(NapPreset.serializer(), encoded) }.getOrNull() ?: return null
            } else null
            val skips = getStringArray("skips")?.toList().orEmpty()
            if (skips.size > 8 || skips.any { !it.matches(Regex("[0-9a-f]{64}")) }) return null
            ScheduledNap(getString("id") ?: return null, getString("device") ?: return null, getInt("slot"), getLong("generation"),
                getString("preset") ?: return null, getString("profile"), start, end, getInt("duration").takeIf { containsKey("duration") },
                getString("alarm"), getString("creator"), getInt("uid").takeIf { containsKey("uid") }, getInt("cool"), programme, skips)
        }
        @Synchronized fun cancel(graph: Graph, expected: String): Boolean {
            val previous = pending(graph)?.takeIf { it.id == expected } ?: return false
            cancel(graph.context, expected)
            graph.napRevision.update { it + 1 }
            if (previous.skips.isNotEmpty()) ChargerJobs.sync(graph)
            return true
        }
        @Synchronized fun cancel(context: android.content.Context, expected: String) {
            if (pending(context)?.id == expected) context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        }
        @Synchronized fun schedule(graph: Graph, nap: NightActions.NapStart, start: ZonedDateTime, end: ZonedDateTime,
            reviewed: List<NapOverlap> = emptyList(), expected: ScheduledNap? = pending(graph)): ScheduledNap? {
            val target = nap.request.deviceId ?: return null
            if (pending(graph) != expected || (expected != null && expected.device != target)) return null
            val latency = Duration.between(graph.now(), start).toMillis()
            if (latency <= 0 || !end.isAfter(start) || graph.sessions.released.value || !graph.actions.napStillCurrent(nap, start)) return null
            val planned = runCatching { io.github.willzy12h.nocturne.core.plan.NapProgramme.plan(nap.programmePreset,
                start, nap.programmeWake, nap.profile, nap.coolMinutes) }.getOrNull() ?: return null
            if (!planned.wake.isEqual(end) || napOverlaps(graph, start, planned.end) != reviewed) return null
            val ticket = ScheduledNap(UUID.randomUUID().toString(), target, nap.slot, graph.repository.runtime.value.generation,
                hash(nap.sourcePreset), nap.profile?.let(::reviewedProfileHash), start.toString(), end.toString(),
                nap.durationOverride, nap.alarm?.time?.toString(), nap.alarm?.creator, nap.alarm?.creatorUid,
                nap.coolMinutes, nap.preset, reviewed.map { it.ticket.fingerprint })
            val encoded = Json.encodeToString(nap.preset)
            if (encoded.length > MAX_PROGRAMME_CHARS) return null
            val extras = PersistableBundle().apply {
                putString("programme", encoded)
                if (ticket.skips.isNotEmpty()) putStringArray("skips", ticket.skips.toTypedArray())
                putString("id", ticket.id)
                putString("device", ticket.device)
                putInt("slot", ticket.slot)
                putLong("generation", ticket.generation)
                putString("preset", ticket.presetHash)
                putString("profile", ticket.profileHash)
                putString("start", ticket.start)
                putString("end", ticket.end)
                putInt("cool", ticket.coolMinutes)
                ticket.duration?.let { putInt("duration", it) }
                putString("alarm", ticket.alarmAt)
                putString("creator", ticket.alarmCreator)
                ticket.alarmUid?.let { putInt("uid", it) }
            }
            if (!enqueue(graph, extras, latency)) return null
            graph.napRevision.update { it + 1 }
            if (ticket.skips.isNotEmpty() || expected?.skips?.isNotEmpty() == true) ChargerJobs.sync(graph)
            return ticket
        }

        private fun enqueue(graph: Graph, extras: PersistableBundle, latency: Long): Boolean {
            if (latency <= 0L) return false
            val job = JobInfo.Builder(JOB_ID, ComponentName(graph.context, NapJobService::class.java))
                .setMinimumLatency(latency).setOverrideDeadline(latency).setPersisted(true).setExtras(extras).build()
            return graph.context.getSystemService(JobScheduler::class.java).schedule(job) == JobScheduler.RESULT_SUCCESS
        }

        /** A changed Auto-start may only reserve time against the same, still future booking. */
        fun approveStarts(graph: Graph, expected: ScheduledNap, starts: List<NapOverlap>): Boolean =
            replaceStarts(graph, expected, starts.map { it.ticket.fingerprint })

        @Synchronized fun replaceStarts(graph: Graph, expected: ScheduledNap, hashes: List<String>): Boolean {
            val extras = graph.context.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID)?.extras ?: return false
            if (read(extras) != expected || graph.sessions.released.value || hashes.size > 8 ||
                graph.repository.settings.value.deviceId() != expected.device ||
                (hashes.isNotEmpty() && !expected.matchesProgramme(graph))) return false
            val update = PersistableBundle(extras).apply {
                putStringArray("skips", hashes.toTypedArray())
            }
            val ok = enqueue(graph, update, Duration.between(graph.now(), ZonedDateTime.parse(expected.start)).toMillis())
            if (ok) graph.napRevision.update { it + 1 }
            return ok
        }
    }
}

@android.annotation.SuppressLint("SpecifyJobSchedulerIdRange")
class NapJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<String, Job>()
    override fun onStartJob(params: JobParameters): Boolean {
        val ticket = ScheduledNap.read(params.extras) ?: return false
        if (params.jobId != ScheduledNap.JOB_ID || ticket.id in jobs) return false
        val trace = graph.bluetoothTrace
        val task = trace.task(RadioSource.NAP)
        trace.event(RadioEvent.JOB_START, task)
        val job = scope.launch(task, start = CoroutineStart.LAZY) {
            try {
                val outcome = execute(ticket)
                if (outcome != null && !outcome.succeeded) recordFailure(outcome.message)
                if (outcome?.succeeded == true && ticket.skips.isNotEmpty()) {
                    try {
                        ticket.retainReviewedStarts(graph)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        recordFailure(getString(R.string.motion_clash_save_failed))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                recordFailure(e.planMessage(this@NapJobService) ?: getString(R.string.runtime_failed))
            } finally {
                if (jobs.remove(ticket.id) != null) jobFinished(params, false)
                graph.napRevision.update { it + 1 }
                if (ticket.skips.isNotEmpty()) ChargerJobs.sync(graph)
            }
        }
        jobs[ticket.id] = job
        job.invokeOnCompletion { cause ->
            if (cause is CancellationException) trace.event(RadioEvent.CANCELLED, task)
            trace.completed(RadioEvent.JOB_END, task)
        }
        job.start()
        return true
    }
    private suspend fun execute(ticket: ScheduledNap): CommandOutcome? {
        val admission = graph.repository.operationAdmission.tryCommand()
        try {
            if (!graph.repository.claimAutomation("scheduled-nap:${ticket.id}")) return null
            fun missed(reason: Int) = CommandOutcome(OutcomeKind.REFUSED, getString(reason), announceInApp = false)
            if (!ticket.due(graph.now())) return missed(R.string.nap_missed_time)
            if (admission == null || graph.actions.busy.value.runningLabel != null ||
                graph.repository.activeNight.value != null) return missed(R.string.nap_missed_busy)
            val request = ticket.request(graph) ?: return missed(R.string.nap_missed_changed)
            return if (ticket.device == DeviceId.DEMO && graph.repository.settings.value.demoMode)
                graph.actions.startNap(request, ticket)
            else BedJetService.runJobOwned(graph) { graph.actions.startNap(request, ticket) }
        } finally { admission?.close() }
    }
    private suspend fun recordFailure(detail: String) {
        graph.repository.addNotice(LoggedNotice(graph.now().toString(), NoticeKind.PROBLEM,
            getString(R.string.nap_scheduled_title), detail))
    }
    override fun onStopJob(params: JobParameters): Boolean {
        ScheduledNap.read(params.extras)?.let { jobs.remove(it.id)?.cancel() }
        return false
    }
    override fun onDestroy() { jobs.clear(); scope.cancel(); super.onDestroy() }
}
