package io.github.willzy12h.nocturne.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.ble.GattLink
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.link.LinkState
import io.github.willzy12h.nocturne.core.link.SourcedStatus
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.night.NightIdentity
import io.github.willzy12h.nocturne.core.plan.Plan
import java.time.Duration
import java.time.ZonedDateTime
import io.github.willzy12h.nocturne.core.store.Settings
import io.github.willzy12h.nocturne.core.store.deviceId
import io.github.willzy12h.nocturne.night.NightStatus
import kotlinx.coroutines.delay

internal data class TonightResume(val startedMs: Long, val afterReceipt: Long)
internal enum class TonightRefreshState { HOLDING, CHECKING, UNAVAILABLE }
internal data class TonightRefresh(val state: TonightRefreshState? = null, val heldIndex: Int? = null,
    val freshEvidence: TonightRunningEvidence? = null)

internal data class TonightStageKey(val night: NightIdentity, val target: String, val linkEpoch: Long)

internal fun tonightStageKey(night: ActiveNight?, target: String?, linkEpoch: Long): TonightStageKey? =
    night?.takeIf { target != null && DeviceId.same(it.deviceId, target) && it.actualEnd == null &&
        it.pending == null && !it.isNap && !it.isQuickPreset && !it.isTestRun && !it.trackingManual &&
        it.confidence == Confidence.CONFIRMED
    }?.let { TonightStageKey(it.identity, requireNotNull(target), linkEpoch) }

internal fun freshTonightProgress(report: SourcedStatus?, target: String?, resume: TonightResume?): Boolean =
    report != null && resume != null && DeviceId.same(report.source, target) &&
        report.measuredAtElapsedMs?.let { it >= resume.startedMs } == true &&
        (report.progressReceiptOrder ?: 0L) > resume.afterReceipt

private data class HeldTonightStage(val index: Int, val measuredMs: Long, val foregroundReceipt: Long)

internal fun heldHeroIndex(plan: Plan?, index: Int, now: ZonedDateTime, ageMs: Long): Int? =
    index.takeIf { ageMs in 0 until firstReportBudgetMs && plan?.stepAt(now)?.first == it }

internal val firstReportBudgetMs = GattLink.Timings().firstStatusMs

internal fun tonightRefreshState(link: LinkState, live: Boolean, elapsed: Long, heldStageAge: Long?): TonightRefreshState? =
    when {
        link == LinkState.CONNECTING -> TonightRefreshState.CHECKING
        link != LinkState.READY -> TonightRefreshState.UNAVAILABLE
        live -> null
        elapsed >= READING_RECENT_MS -> TonightRefreshState.UNAVAILABLE
        heldStageAge != null && heldStageAge in 0 until firstReportBudgetMs -> TonightRefreshState.HOLDING
        else -> TonightRefreshState.CHECKING
    }

/** A remembered stage is presentation only. The existing link and foreground demand obtain the next report. */
@Composable
internal fun rememberTonightRefresh(model: AppViewModel, night: ActiveNight?, status: NightStatus, settings: Settings,
    evidence: TonightRunningEvidence, foreground: Boolean): TonightRefresh {
    val target = settings.deviceId()
    val epoch by model.tonightLinkEpoch.collectAsState()
    val key = tonightStageKey(night, target, epoch)
    if (settings.demoMode || key == null) return TonightRefresh()

    val link by model.linkState.collectAsState()
    val resume by model.tonightResume.collectAsState()
    val report by model.tonightReports.collectAsStateWithLifecycle(initialValue = null)
    val command by model.commandBusy.collectAsStateWithLifecycle()
    val bluetoothOff by model.bluetoothOff.collectAsStateWithLifecycle()
    val runtime by model.runtime.collectAsStateWithLifecycle()
    val canKeep = link == LinkState.READY && !bluetoothOff && target !in runtime.releasedDevices &&
        command.runningLabel == null && command.queuedCount == 0 && status.confidence == Confidence.CONFIRMED
    var held by remember(key, canKeep) { mutableStateOf<HeldTonightStage?>(null) }
    val since = resume
    val reading = report
    val freshProgress = freshTonightProgress(reading, target, since)
    if (foreground && canKeep && evidence.currentReading != null && freshProgress) {
        val fresh = tonightRunningEvidence(night, status.confidence, target, reading?.status, model.now())
        val index = fresh.stepIndex
        if (index != null) {
            SideEffect { held = HeldTonightStage(index, requireNotNull(reading?.measuredAtElapsedMs),
                requireNotNull(since).afterReceipt) }
            return TonightRefresh(freshEvidence = fresh)
        }
    }
    // A fresh but non-matching report supersedes the held stage as well.
    if (held != null && freshProgress) SideEffect { held = null }
    // Keep the same text through a short foreground refresh, never through a phase boundary.
    // A new or conflicting receipt, an explicit command or a changed link invalidates the hold.
    val cached = held?.takeIf { !freshProgress && since != null && it.foregroundReceipt < since.afterReceipt &&
        (reading == null || DeviceId.same(reading.source, target)) &&
        evidence.confirmedPlan?.stepAt(model.now())?.first == it.index }
    var now by remember(since, cached) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(foreground, since, cached, link) {
        if (!foreground || since == null || link != LinkState.READY) return@LaunchedEffect
        val stageEnd = cached?.let { evidence.confirmedPlan?.steps?.getOrNull(it.index)?.endsAt }
        val boundary = stageEnd?.let { SystemClock.elapsedRealtime() + Duration.between(model.now(), it).toMillis() }
        val deadlines = listOfNotNull(cached?.measuredMs?.plus(firstReportBudgetMs), boundary,
            since.startedMs + READING_RECENT_MS).sorted()
        for (deadline in deadlines) {
            delay((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0))
            now = SystemClock.elapsedRealtime()
        }
    }
    val availableLink = if (bluetoothOff || target in runtime.releasedDevices) LinkState.BLUETOOTH_OFF else link
    val elapsed = since?.let { now - it.startedMs } ?: 0L
    val state = tonightRefreshState(availableLink, live = false, elapsed,
        cached?.takeIf { since != null && foreground && canKeep }?.let { now - it.measuredMs })
    val heldIndex = cached?.takeIf { state == TonightRefreshState.HOLDING }?.let {
        heldHeroIndex(evidence.confirmedPlan, it.index, model.now(), now - it.measuredMs)
    }
    return TonightRefresh(state, heldIndex)
}
