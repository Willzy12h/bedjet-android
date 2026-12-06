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
    val alarmAt: String?, val alarmCreator: String?, val alarmUid: Int?,
) {
    fun due(now: ZonedDateTime): Boolean {
        val at = ZonedDateTime.parse(start)
        return !now.isBefore(at) && now.isBefore(at.plusMinutes(1)) && now.isBefore(ZonedDateTime.parse(end))
    }

    fun request(graph: Graph): NightActions.NapStart? {
        val settings = graph.repository.settings.value
        if (pending(graph)?.id != id) return null
        if (settings.deviceId() != device || settings.workingSlot != slot || hash(settings.napPreset) != presetHash ||
            graph.repository.runtime.value.generation != generation || graph.repository.activeNight.value != null) return null
        val profile = graph.repository.tonightsProfile().takeIf { settings.napPreset.useProfileOpening }
        if (profile?.let(::reviewedProfileHash) != profileHash) return null
        val alarm = if (alarmAt == null) null else {
            AlarmSource.describe(graph.context, settings)?.takeIf {
                it.time.isEqual(ZonedDateTime.parse(alarmAt)) && it.creator == alarmCreator && it.creatorUid == alarmUid
            } ?: return null
        }
        return graph.actions.captureNap(profile, alarm?.time ?: ZonedDateTime.parse(end), alarm)
    }

    companion object {
        const val JOB_ID = -6102
        private fun hash(preset: NapPreset): String = MessageDigest.getInstance("SHA-256")
            .digest(Json.encodeToString(preset).toByteArray()).joinToString("") { "%02x".format(it) }
        fun pending(graph: Graph): ScheduledNap? =
            graph.context.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID)?.extras?.let(::read)
        fun read(extras: PersistableBundle): ScheduledNap? = with(extras) {
            val start = getString("start") ?: return null
            val end = getString("end") ?: return null
            if (runCatching { ZonedDateTime.parse(start); ZonedDateTime.parse(end) }.isFailure) return null
            ScheduledNap(getString("id") ?: return null, getString("device") ?: return null, getInt("slot"), getLong("generation"),
                getString("preset") ?: return null, getString("profile"), start, end, getInt("duration").takeIf { containsKey("duration") },
                getString("alarm"), getString("creator"), getInt("uid").takeIf { containsKey("uid") })
        }
        fun cancel(graph: Graph, expected: String) {
            if (pending(graph)?.id == expected) graph.context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        }
        fun schedule(graph: Graph, nap: NightActions.NapStart, start: ZonedDateTime, end: ZonedDateTime): ScheduledNap? {
            val target = nap.request.deviceId ?: return null
            val latency = Duration.between(graph.now(), start).toMillis()
            if (latency <= 0 || !end.isAfter(start) || !graph.actions.napStillCurrent(nap)) return null
            val ticket = ScheduledNap(UUID.randomUUID().toString(), target, nap.slot, graph.repository.runtime.value.generation,
                hash(nap.preset), nap.profile?.let(::reviewedProfileHash), start.toString(), end.toString(),
                nap.durationOverride, nap.alarm?.time?.toString(), nap.alarm?.creator, nap.alarm?.creatorUid)
            val extras = PersistableBundle().apply {
                putString("id", ticket.id)
                putString("device", ticket.device)
                putInt("slot", ticket.slot)
                putLong("generation", ticket.generation)
                putString("preset", ticket.presetHash)
                putString("profile", ticket.profileHash)
                putString("start", ticket.start)
                putString("end", ticket.end)
                ticket.duration?.let { putInt("duration", it) }
                putString("alarm", ticket.alarmAt)
                putString("creator", ticket.alarmCreator)
                ticket.alarmUid?.let { putInt("uid", it) }
            }
            val job = JobInfo.Builder(JOB_ID, ComponentName(graph.context, NapJobService::class.java))
                .setMinimumLatency(latency).setOverrideDeadline(latency).setPersisted(true).setExtras(extras).build()
            val result = graph.context.getSystemService(JobScheduler::class.java).schedule(job)
            return ticket.takeIf { result == JobScheduler.RESULT_SUCCESS }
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
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val outcome = execute(ticket)
                if (outcome != null && outcome.kind in setOf(OutcomeKind.UNKNOWN, OutcomeKind.FAILED)) recordFailure(outcome.message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                recordFailure(e.planMessage(this@NapJobService) ?: getString(R.string.runtime_failed))
            } finally {
                if (jobs.remove(ticket.id) != null) jobFinished(params, false)
            }
        }
        jobs[ticket.id] = job
        job.start()
        return true
    }
    private suspend fun execute(ticket: ScheduledNap): CommandOutcome? {
        val admission = graph.repository.operationAdmission.tryCommand() ?: return null
        try {
            if (!graph.repository.claimAutomation("scheduled-nap:${ticket.id}")) return null
            val request = ticket.request(graph)
            if (request == null || !ticket.due(graph.now()) || graph.actions.busy.value.runningLabel != null)
                return null
            return if (ticket.device == DeviceId.DEMO && graph.repository.settings.value.demoMode)
                graph.actions.startNap(request, ticket)
            else BedJetService.runJobOwned(graph) { graph.actions.startNap(request, ticket) }
        } finally { admission.close() }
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
