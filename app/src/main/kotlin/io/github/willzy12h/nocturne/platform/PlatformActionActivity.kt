package io.github.willzy12h.nocturne.platform

import androidx.core.net.toUri
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.NightIdentity
import io.github.willzy12h.nocturne.core.plan.NightPreview
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.night.*
import io.github.willzy12h.nocturne.service.BedJetService
import io.github.willzy12h.nocturne.ui.captureQuickAction
import io.github.willzy12h.nocturne.ui.showTemporaryActionDialog
import io.github.willzy12h.nocturne.ui.nativeActionDialogContext
import io.github.willzy12h.nocturne.ui.nativeDialogPalette
import io.github.willzy12h.nocturne.ui.styleNativeDialog
import java.time.format.DateTimeFormatter

/** Private, explicit widget/reminder preview. Existing-night identity comes from the rendered widget intent. */
class PlatformActionActivity : ComponentActivity() {
    private fun AlertDialog.Builder.showPalette(): AlertDialog = show().also { styleNativeDialog(it, nativeDialogPalette(this@PlatformActionActivity, graph)) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val command=intent.getStringExtra("command")?.let { runCatching { NightActions.Command.valueOf(it) }.getOrNull() } ?: NightActions.Command.START_NIGHT
        val profileId=intent.getStringExtra("profile")
        val repo=graph.repository
        if (profileId != null && repo.profile(profileId) == null) {
            AlertDialog.Builder(nativeActionDialogContext(this, graph)).setMessage(R.string.feature_deleted_profile).setPositiveButton(android.R.string.ok){_,_->finish()}.setOnCancelListener{finish()}.showPalette()
            return
        }
        val dynamic=command == NightActions.Command.START_NIGHT && profileId == null
        val request=if (intent.getBooleanExtra("rendered",false) && !dynamic) readRequest(intent)
            else graph.actions.capture(command,profileId,requireIdentity=true)
        val profile=profileId?.let(repo::profile) ?: repo.tonightsProfile()
        val now=graph.now(); val settings=repo.settings.value
        val alarm=AlarmSource.describe(this,settings)
        val preview=profile?.let { NightPreview.forStartNow(it,now,alarm?.time,settings.resolveWakeOverride(now),settings,alarm?.creator) }
        if (command in setOf(NightActions.Command.OFF, NightActions.Command.END_NIGHT) && repo.activeNight.value != null) {
            // Retained widget PendingIntents still enter this activity after the P4 widget upgrade.
            AlertDialog.Builder(nativeActionDialogContext(this, graph)).setTitle(R.string.widget_confirm_off).setMessage(R.string.runtime_confirm_stop)
                .setNegativeButton(R.string.feature_cancel) { _, _ -> finish() }
                .setNeutralButton(R.string.feature_open_tonight) { _, _ -> startActivity(NightTileService.openIntent(this)); finish() }
                .setPositiveButton(NightActions.commandLabel(this, command)) { _, _ -> runRequest(request, true) }
                .setOnCancelListener { finish() }.showPalette()
            return
        }
        val replacement=ReplacementPolicy.decide(command,repo.activeNight.value).needsConfirmation
        if (command != NightActions.Command.START_NIGHT && !replacement) {
            runRequest(request, false)
            return
        }
        if (replacement) captureQuickAction(graph, request.copy(origin = CommandOrigin.WIDGET))?.let { captured ->
            showTemporaryActionDialog(this, graph, captured, R.string.feature_cancel,
                openTonight = { startActivity(NightTileService.openIntent(this)); finish() }) { selected ->
                runRequest(selected, selected.replacementConfirmed)
            }
            return
        }
        val description=if (command == NightActions.Command.START_NIGHT) {
            preview?.refusalText(this) ?: profile?.let { getString(R.string.feature_preview_wake,it.name,preview?.wake?.time?.let(io.github.willzy12h.nocturne.ui.Format::dayClock)) }
                ?: getString(R.string.feature_deleted_profile)
        } else getString(when(command) {
            NightActions.Command.BOOST -> R.string.feature_boost
            NightActions.Command.TURBO -> R.string.feature_turbo
            NightActions.Command.COOL -> R.string.feature_cool
            NightActions.Command.WARM -> R.string.feature_warm
            else -> R.string.feature_continue
        })
        val dialog=AlertDialog.Builder(nativeActionDialogContext(this, graph)).setTitle(if (replacement) R.string.feature_replace else R.string.feature_preview)
            .setMessage(description).setNegativeButton(R.string.feature_cancel){_,_->finish()}
            .setNeutralButton(R.string.feature_open_tonight){_,_->startActivity(NightTileService.openIntent(this));finish()}
            .setOnCancelListener{finish()}
        val guarded = command == NightActions.Command.START_NIGHT && profile?.let { io.github.willzy12h.nocturne.core.plan.AlarmPolicy(settings).requiresWakeConfirmation(it) } == true
        val reviewed = if (guarded) request.copy(reviewedProfileHash = reviewedProfileHash(requireNotNull(profile)),
            reviewedGuardedAlarm = alarm.takeIf { preview?.wake?.fromAlarm == true }) else request
        if (guarded && preview?.durationProblem == io.github.willzy12h.nocturne.core.plan.NightDurationProblem.CONFIRM_WAKE) {
            dialog.setPositiveButton(R.string.tonight_choose_wake_and_start) { _, _ ->
                val initial = preview.wake.time
                android.app.TimePickerDialog(nativeActionDialogContext(this, graph), { _, hour, minute ->
                    val wake = io.github.willzy12h.nocturne.core.plan.WakeResolver.nextOccurrence(hour * 60 + minute, graph.now())
                    runRequest(reviewed.copy(confirmedShortcutWake = wake), replacement)
                }, initial.hour, initial.minute, io.github.willzy12h.nocturne.ui.Format.twentyFourHour)
                    .apply { setOnCancelListener { finish() }; show(); styleNativeDialog(this, nativeDialogPalette(this@PlatformActionActivity, graph)) }
            }
        } else if (command != NightActions.Command.START_NIGHT || preview?.plan != null)
            dialog.setPositiveButton(R.string.feature_continue) { _, _ -> runRequest(reviewed, replacement) }
        dialog.showPalette()
    }
    private fun runRequest(request: CommandRequest, replacement: Boolean) {
            val admission = graph.repository.operationAdmission.tryCommand()
            if (admission == null) {
                showResult(getString(R.string.import_command_blocked))
                return
            }
            val progress=AlertDialog.Builder(nativeActionDialogContext(this, graph)).setMessage(R.string.feature_working)
                .setOnCancelListener{finish()}.showPalette()
            val job = lifecycleScope.launch {
                try {
                val message = try {
                    BedJetService.runOwned(this@PlatformActionActivity, notifyFailures=false) {
                        if (request.command in setOf(NightActions.Command.OFF, NightActions.Command.END_NIGHT)) {
                            // A widget approval belongs to its captured night; generic emergency Off remains separate.
                            graph.actions.remote(getString(R.string.runtime_off), endsNight = true,
                                target = request.deviceId, expected = request.expected,
                                confirms = { it.mode == Mode.STANDBY }) { it.stop() }
                        } else graph.actions.execute(request.copy(replacementConfirmed=replacement))
                    }.message
                } catch (_: kotlinx.coroutines.TimeoutCancellationException) { getString(R.string.feature_operation_timeout)
                } catch (e: kotlinx.coroutines.CancellationException) { throw e
                } catch (e: Exception) { e.message ?: getString(R.string.runtime_failed) }
                if (!isFinishing) showResult(message)
                } finally {
                    progress.dismiss()
                    admission.close()
                }
            }
            // A destroyed Activity can cancel the launch before its body starts.
            job.invokeOnCompletion { admission.close() }
    }
    private fun showResult(message: String) {
        AlertDialog.Builder(nativeActionDialogContext(this, graph)).setTitle(R.string.feature_result).setMessage(message)
            .setPositiveButton(android.R.string.ok){_,_->finish()}
            .setOnCancelListener{finish()}.showPalette()
    }
    companion object {
        fun intent(context: Context, request: CommandRequest) = Intent(context,PlatformActionActivity::class.java)
            .putExtra("rendered",true).putExtra("command",request.command.name).putExtra("profile",request.profileId)
            .putExtra("device",request.deviceId).putExtra("night",request.expected?.nightId)
            .putExtra("revision",request.expected?.revision ?: -1).putExtra("strict",request.requireIdentity)
            // Glance/PendingIntent equality must not replace an older widget's identity with a newer one.
            .setData("nocturne://widget/${request.command}/${request.profileId}/${request.deviceId}/${request.expected?.nightId}/${request.expected?.revision}".toUri())
        fun readRequest(intent: Intent) = CommandRequest(
            NightActions.Command.valueOf(intent.getStringExtra("command")!!),intent.getStringExtra("profile"),intent.getStringExtra("device"),
            intent.getStringExtra("night")?.let { NightIdentity(it,intent.getIntExtra("revision",-1)) },intent.getBooleanExtra("strict",true))
    }
}
