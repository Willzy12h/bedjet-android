package io.github.willzy12h.nocturne.ui

import android.content.Context
import android.content.Intent
import io.github.willzy12h.nocturne.night.CommandRequest
import io.github.willzy12h.nocturne.night.CommandOrigin
import io.github.willzy12h.nocturne.night.NightAlarms
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.store.deviceId
import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.util.TypedValue
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.night.NightActions
import io.github.willzy12h.nocturne.night.boostDescription
import io.github.willzy12h.nocturne.service.BedJetService
import io.github.willzy12h.nocturne.platform.PlatformActionActivity

/** Exported for launcher shortcuts and Samsung Routines/Bixby: every command needs a visible confirmation. */
class ShortcutActivity : Activity() {
    companion object {
        private const val EXTRA_CAPTURED = "capturedConfirmation"
        private const val EXTRA_TARGET = "confirmationTarget"
        fun confirmationIntent(context: Context, request: CommandRequest): Intent =
            Intent(context, ShortcutActivity::class.java).putExtra("command", request.command.name)
                .putExtra("profile", request.profileId).putExtra(EXTRA_CAPTURED, true).putExtra(EXTRA_TARGET, request.deviceId)
                .putExtra(BedJetService.EXTRA_RESUME_OFFER, request.reviewedResumeOffer)
                .putExtra(NightAlarms.EXTRA_NIGHT, request.expected?.nightId)
                .putExtra(NightAlarms.EXTRA_REVISION, request.expected?.revision ?: -1)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val command = intent.getStringExtra("command")?.let { runCatching { NightActions.Command.valueOf(it) }.getOrNull() }
        if (command == null) { finish(); return }
        val current = graph.actions.capture(command, intent.getStringExtra("profile"), requireIdentity = true)
        // Notification requests retain render-time identity. External extras never waive confirmation.
        val fromNotification = intent.getBooleanExtra(EXTRA_CAPTURED, false)
        val captured = if (fromNotification) current.copy(
            deviceId = intent.getStringExtra(EXTRA_TARGET), expected = NightAlarms.identity(intent),
            reviewedResumeOffer = intent.getStringExtra(BedJetService.EXTRA_RESUME_OFFER)) else current
        if (command == NightActions.Command.RESUME && !graph.actions.hasReviewedResumeOffer(captured)) {
            android.widget.Toast.makeText(this, R.string.runtime_resume_expired, android.widget.Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val source = captured.copy(origin = if (fromNotification) CommandOrigin.NOTIFICATION else CommandOrigin.SHORTCUT)
        PlatformActionActivity.wakeReviewIntent(this, source)?.let {
            startActivity(it)
            finish()
            return
        }
        val quick = captureQuickAction(graph, source)
        if (graph.repository.activeNight.value != null && quick != null) {
            showTemporaryActionDialog(this, graph, quick, android.R.string.cancel) { selected ->
                BedJetService.start(this, selected); finish()
            }
            return
        }
        // Idle shortcuts still show an approval. Its wording and service request share this captured preset.
        val reviewed = quick?.end ?: captured
        val repo = graph.repository
        val requestedProfile = if (command == NightActions.Command.START_NIGHT) {
            if (reviewed.profileId != null) repo.profile(reviewed.profileId) else repo.tonightsProfile()
        } else null
        val active = repo.activeNight.value
        val approved = reviewed.copy(reviewedProfileHash = requestedProfile?.let { io.github.willzy12h.nocturne.night.reviewedProfileHash(it) },
            profileId = requestedProfile?.id ?: reviewed.profileId,
            origin = if (fromNotification) CommandOrigin.NOTIFICATION else CommandOrigin.SHORTCUT,
            replacementConfirmed = true)
        val title = when (command) {
            NightActions.Command.END_NIGHT -> R.string.guard_title
            NightActions.Command.RESUME -> R.string.guard_resume_title
            else -> R.string.runtime_confirm_title
        }
        val dialogContext = nativeActionDialogContext(this, graph)
        val padding = (24 * resources.displayMetrics.density).toInt()
        val dialog = AlertDialog.Builder(dialogContext)
            // Native DialogTitle caps itself at two lines; preserve the complete wording at large text.
            .setCustomTitle(TextView(dialogContext).apply {
                setText(title)
                setTextAppearance(android.R.style.TextAppearance_Material_Title)
                setTextColor(nativeDialogPalette(this@ShortcutActivity, graph).tokens.ink.toArgb())
                setPadding(padding, padding, padding, 0)
                isAccessibilityHeading = true
            })
            .setMessage(buildList {
                add(when (command) {
                    NightActions.Command.END_NIGHT -> getString(R.string.runtime_confirm_stop)
                    NightActions.Command.RESUME -> getString(R.string.guard_resume_body)
                    NightActions.Command.BOOST -> getString(R.string.runtime_confirm_command,
                        boostDescription(this@ShortcutActivity, requireNotNull(reviewed.actionPreset).minutes))
                    else -> getString(R.string.runtime_confirm_command, NightActions.commandLabel(this@ShortcutActivity, command))
                })
                add(shortcutTarget(graph, reviewed.deviceId))
                val tracked = when (command) {
                    NightActions.Command.RESUME -> repo.runtime.value.resumeOffer?.night
                    NightActions.Command.END_NIGHT -> active
                    else -> null
                }
                if (tracked != null && !tracked.isTestRun && !tracked.isQuickPreset && !tracked.trackingManual)
                    add(getString(R.string.confirmed_schedule, tracked.profile?.name ?: getString(R.string.tonights_night),
                        Format.clock(tracked.wakeAt), Format.clock(tracked.endsAt)))
                if (command == NightActions.Command.START_NIGHT) {
                    add(requestedProfile?.let { getString(R.string.shortcut_profile, it.name) } ?: getString(R.string.runtime_profile_deleted))
                    if (active != null) add(getString(R.string.shortcut_replaces,
                        active.profile?.name ?: repo.profile(active.profileId)?.name ?: getString(R.string.tonights_night)))
                }
            }.joinToString("\n"))
            .setPositiveButton(NightActions.commandLabel(this@ShortcutActivity, command)) { _, _ ->
                val profileValid = command != NightActions.Command.START_NIGHT ||
                    (requestedProfile != null && repo.profile(requestedProfile.id) == requestedProfile)
                val offerValid = command != NightActions.Command.RESUME || graph.actions.hasReviewedResumeOffer(approved)
                if (repo.settings.value.deviceId() == approved.deviceId && repo.activeNight.value?.identity == approved.expected &&
                    profileValid && offerValid)
                    BedJetService.start(this, approved)
                else android.widget.Toast.makeText(this, R.string.shortcut_changed, android.widget.Toast.LENGTH_LONG).show()
                finish()
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .create()
        dialog.setTitle(title)
        dialog.show()
        styleNativeDialog(dialog, nativeDialogPalette(this, graph))
        val minimumTarget = (48 * resources.displayMetrics.density).toInt()
        for (id in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE)) {
            dialog.getButton(id).apply {
                minimumHeight = minimumTarget
                minimumWidth = minimumTarget
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            }
        }
    }
}


internal fun shortcutTarget(graph: io.github.willzy12h.nocturne.Graph, device: String?): String {
    val context = graph.context
    val name = when {
        device == null -> context.getString(R.string.shortcut_no_target)
        DeviceId.isDemo(device) -> context.getString(R.string.settings_demo)
        else -> graph.bleLink.deviceNameFor(device)?.let { "$it (…${device.takeLast(5)})" } ?: device
    }
    return context.getString(R.string.shortcut_target, name)
}
