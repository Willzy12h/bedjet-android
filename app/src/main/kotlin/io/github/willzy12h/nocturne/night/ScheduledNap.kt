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
    val alarmAt: String?, val alarmCreator: String?, val alarmUid: Int?, val coolMinutes: Int = 0,
) {
    fun usesOpening(profile: io.github.willzy12h.nocturne.core.plan.Profile): Boolean =
        profileHash != null && profileHash == reviewedProfileHash(profile)

    fun due(now: ZonedDateTime): Boolean {
        val at = ZonedDateTime.parse(start)
        return !now.isBefore(at) && now.isBefore(at.plusMinutes(1)) && now.isBefore(ZonedDateTime.parse(end))
    }

    fun request(graph: Graph): NightActions.NapStart? {
        val settings = graph.repository.settings.value
        if (pending(graph) != this || graph.sessions.released.value ||
            ZonedDateTime.parse(start).zone != graph.now().zone) return null
        if (settings.deviceId() != device || settings.workingSlot != slot || hash(settings.napPreset) != presetHash ||
            graph.repository.runtime.value.generation != generation || graph.repository.activeNight.value != null) return null
        val profile = graph.repository.tonightsProfile().takeIf { settings.napPreset.useProfileOpening }
        if (profile?.let(::reviewedProfileHash) != profileHash) return null
        val alarm = if (alarmAt == null) null else {
            AlarmSource.describe(graph.context, settings)?.takeIf {
                it.time.isEqual(ZonedDateTime.parse(alarmAt)) && it.creator == alarmCreator && it.creatorUid == alarmUid
            } ?: return null
        }
        return graph.actions.captureNap(profile, alarm?.time ?: ZonedDateTime.parse(end), alarm, coolMinutes = coolMinutes)
    }

    companion object {
        const val JOB_ID = -6102
        private fun hash(preset: NapPreset): String = MessageDigest.getInstance("SHA-256")
            .digest(Json.encodeToString(preset).toByteArray()).joinToString("") { "%02x".format(it) }
        fun pending(graph: Graph): ScheduledNap? = pending(graph.context)
        fun pending(context: android.content.Context): ScheduledNap? =
            context.getSystemService(JobScheduler::class.java)?.getPendingJob(JOB_ID)?.extras?.let(::read)
        fun read(extras: PersistableBundle): ScheduledNap? = with(extras) {
            val start = getString("start") ?: return null
            val end = getString("end") ?: return null
            if (runCatching { ZonedDateTime.parse(start); ZonedDateTime.parse(end) }.isFailure) return null
            ScheduledNap(getString("id") ?: return null, getString("device") ?: return null, getInt("slot"), getLong("generation"),
                getString("preset") ?: return null, getString("profile"), start, end, getInt("duration").takeIf { containsKey("duration") },
                getString("alarm"), getString("creator"), getInt("uid").takeIf { containsKey("uid") }, getInt("cool"))
        }
        fun cancel(graph: Graph, expected: String) = cancel(graph.context, expected)
        @Synchronized fun cancel(context: android.content.Context, expected: String) {
            if (pending(context)?.id == expected) context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        }
        @Synchronized fun schedule(graph: Graph, nap: NightActions.NapStart, start: ZonedDateTime, end: ZonedDateTime): ScheduledNap? {
            val target = nap.request.deviceId ?: return null
            val latency = Duration.between(graph.now(), start).toMillis()
            if (latency <= 0 || !end.isAfter(start) || graph.sessions.released.value || !graph.actions.napStillCurrent(nap, start)) return null
            val planned = runCatching { io.github.willzy12h.nocturne.core.plan.NapProgramme.plan(nap.programmePreset,
                start, nap.programmeWake, nap.profile, nap.coolMinutes) }.getOrNull() ?: return null
            if (!planned.wake.isEqual(end)) return null
            val ticket = ScheduledNap(UUID.randomUUID().toString(), target, nap.slot, graph.repository.runtime.value.generation,
                hash(nap.preset), nap.profile?.let(::reviewedProfileHash), start.toString(), end.toString(),
                nap.durationOverride, nap.alarm?.time?.toString(), nap.alarm?.creator, nap.alarm?.creatorUid, nap.coolMinutes)
            val extras = PersistableBundle().apply {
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
                if (outcome != null && !outcome.succeeded) recordFailure(outcome.message)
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
