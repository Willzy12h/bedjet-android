package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.night.ConnectingCommand
import java.time.ZonedDateTime

/** UI only. No timers, inferred command successes or subscriptions to the radio. */
@Composable
internal fun operationText(tap: ConnectingCommand?): String? {
    if (tap == null) return null
    val phase by tap.phase.collectAsStateWithLifecycle()
    if (phase == ConnectingCommand.Phase.CANCELLED || phase == ConnectingCommand.Phase.REPLACE) return null
    return stringResource(when {
        tap.off -> R.string.quiet_ending
        tap.startsNight -> R.string.lake_starting
        tap.resumesNight -> R.string.lake_resuming
        else -> R.string.quiet_updating
    })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TonightHeading(status: String?, positive: Boolean, manual: Mode?,
    remote: () -> Unit, off: () -> Unit, cancel: (() -> Unit)?) {
    val tokens = paletteTokens
    FlowRow(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center) {
        Text(stringResource(R.string.wake_tonight_heading),
            Modifier.align(Alignment.CenterVertically).semantics { heading() },
            style = MaterialTheme.typography.titleLarge.copy(fontSize = 23.sp, lineHeight = 27.sp), color = tokens.ink)
        Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
            if (manual != null && status == null) {
                Text(stringResource(R.string.quiet_remote, modeName(manual)),
                    Modifier.testTag("tonight-remote").nocturneFocusRing()
                        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.quiet_remote_open), onClick = remote)
                        .heightIn(min = 48.dp).wrapContentHeight().padding(horizontal = 6.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    color = tokens.ink, style = MaterialTheme.typography.titleSmall)
                NocturneTextButton(onClick = off, modifier = Modifier.testTag("tonight-remote-off")) {
                    Text(stringResource(R.string.runtime_command_off))
                }
            } else if (status != null) {
                Text(status, Modifier.weight(1f, fill = false).testTag("tonight-hero-status")
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .background(tokens.ground.copy(alpha = .90f), RoundedCornerShape(20.dp))
                    .padding(horizontal = 9.dp, vertical = 3.dp),
                    color = if (positive) tokens.readableText(tokens.connected, tokens.ground) else tokens.ink,
                    style = MaterialTheme.typography.titleSmall)
                if (cancel != null) NocturneTextButton(onClick = cancel,
                    modifier = Modifier.testTag("tonight-cancel"), contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TonightClock(wake: ZonedDateTime?, source: String, compact: Boolean, running: Boolean,
    newNight: Boolean, onDetails: (() -> Unit)?) {
    if (wake == null) {
        if (onDetails != null) NocturneTextButton(onDetails) { Text(stringResource(R.string.wake_details)) }
        return
    }
    val style = MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings = "tnum",
        fontSize = if (compact) 41.sp else 36.sp, lineHeight = if (compact) 46.sp else 40.sp)
    val measurer = rememberTextMeasurer()
    val reserved = with(LocalDensity.current) {
        listOf(8, 20, 10, 22).maxOf {
            measurer.measure(Format.clockOfDay(it * 60 + 48), style, maxLines = 1).size.width
        }.toDp() + 2.dp
    }
    val tokens = paletteTokens
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.Center,
        maxItemsInEachRow = if (compact) 2 else 1) {
        Text(Format.clock(wake), Modifier.widthIn(min = reserved).testTag("tonight-hero-wake"),
            style = style, color = tokens.ink)
        Column(Modifier.weight(1f).heightIn(min = 48.dp)
            .testTag(if (running) "tonight-fixed-wake" else "tonight-wake-source")
            .then(if (onDetails == null) Modifier else Modifier.nocturneFocusRing()
                .clickable(role = Role.Button, onClickLabel = stringResource(if (running) R.string.parity_change_wake
                    else R.string.wake_details), onClick = onDetails)),
            verticalArrangement = Arrangement.Center) {
            // Keep the source on its own line when a different Resume wake becomes available.
            val heading = if (newNight) R.string.review_new_wake_day else R.string.studio_wake_day
            Text(stringResource(heading, Format.shortDay(wake)),
                style = MaterialTheme.typography.titleSmall, color = tokens.ink)
            Text(source, maxLines = if (compact) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium, color = tokens.ink2)
        }
    }
}
