package io.github.willzy12h.nocturne.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import java.time.ZonedDateTime

/** Only the minute label uses this clock. Alarm polling and the report-derived stage are independent. */
@Composable
internal fun rememberTonightPhoneTime(active: Boolean, now: () -> ZonedDateTime): State<ZonedDateTime> {
    val context = LocalContext.current
    val currentClock by rememberUpdatedState(now)
    val time = remember { mutableStateOf(now()) }
    DisposableEffect(context, active) {
        if (!active) onDispose { }
        else {
            time.value = currentClock()
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    time.value = currentClock()
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            }
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            onDispose { context.unregisterReceiver(receiver) }
        }
    }
    return time
}

/** The clock can refresh the label within a verified step, but never advance its confirmation. */
internal fun tonightPhoneTime(evidence: TonightRunningEvidence, phoneTime: ZonedDateTime): ZonedDateTime? {
    val plan = evidence.confirmedPlan ?: return null
    val step = evidence.stepIndex ?: return null
    return phoneTime.takeIf { evidence.markerAt != null && plan.stepAt(it)?.first == step }
}
