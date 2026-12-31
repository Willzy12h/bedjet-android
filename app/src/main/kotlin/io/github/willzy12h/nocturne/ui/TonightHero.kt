package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.DeviceId
import io.github.willzy12h.nocturne.core.store.EventKind
import io.github.willzy12h.nocturne.core.store.NightRecord
import io.github.willzy12h.nocturne.sleep.SleepInsights
import java.time.ZonedDateTime

/** Use an actual ending event from this morning on the selected unit. A planned wake alone is insufficient. */
internal fun morningRecord(records: List<NightRecord>, now: ZonedDateTime, target: String?): NightRecord? {
    if (now.hour >= 12 || target == null) return null
    return records.asSequence().filter { !it.isQuickPreset && !it.isTestRun && !it.isNap && DeviceId.same(it.deviceId, target) }
        .mapNotNull { record ->
            val end = record.events.asSequence().filter { it.kind == EventKind.ENDED || it.kind == EventKind.STOPPED }
                .mapNotNull { runCatching { ZonedDateTime.parse(it.at).withZoneSameInstant(now.zone) }.getOrNull() }
                .filter { !it.isAfter(now) && it.toLocalDate() == now.toLocalDate() }.maxOrNull()
            end?.let { it to record }
        }.maxByOrNull { it.first }?.second
}

@Composable
internal fun Modifier.lakeSurface(): Modifier {
    val tokens = paletteTokens
    val surface = tokens.surface.compositeOver(tokens.ground)
    return background(Brush.linearGradient(listOf(
        if (tokens.dark) tokens.accent.copy(alpha = .055f).compositeOver(surface) else surface,
        if (tokens.dark) tokens.ground.copy(alpha = .42f).compositeOver(surface) else surface
    )))
}

@Composable
internal fun LakeBackdrop(modifier: Modifier = Modifier, dawn: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    val tokens = paletteTokens
    val shape = RoundedCornerShape(20.dp)
    val shade = if (tokens.dark) Color(0xFF191B30) else Color(0xFFF5F2FA)
    Box(modifier.fillMaxWidth().clip(shape).background(shade).then(if (dawn) Modifier.border(1.dp, tokens.outline, shape) else Modifier)
    ) {
        Image(painterResource(if (dawn) R.drawable.dawn_lake else R.drawable.midnight_lake), null,
            Modifier.matchParentSize(), contentScale = ContentScale.Crop, alignment = Alignment.CenterEnd)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(shade.copy(alpha = if (tokens.dark) .96f else .97f),
            shade.copy(alpha = if (tokens.dark) .82f else .93f), shade.copy(alpha = if (tokens.dark) .24f else .845f)))))
        content()
    }
}

@Composable
internal fun LakePanel(modifier: Modifier = Modifier, dawn: Boolean = false, compact: Boolean = false,
    insetLayout: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    LakeBackdrop(modifier.testTag(if (dawn) "morning-hero" else "tonight-hero"), dawn) {
        val inset = when { insetLayout -> 3.dp; compact -> 6.dp; else -> 16.dp }
        val gap = when { insetLayout -> 0.dp; compact -> 2.dp; else -> 6.dp }
        Column(Modifier.fillMaxWidth().padding(horizontal = if (compact) 15.dp else 20.dp, vertical = inset),
            verticalArrangement = Arrangement.spacedBy(gap), content = content)
    }
}

@Composable
internal fun MorningRecap(model: AppViewModel, record: NightRecord, now: ZonedDateTime, onHistory: () -> Unit) {
    val tokens = paletteTokens
    val evidence = SleepInsights.bedJetEvidence(record)
    LakePanel(dawn = true) {
        Text(stringResource(R.string.midnight_morning_recap), style = MaterialTheme.typography.labelLarge, color = tokens.ink2)
        val outcome = when {
            record.events.lastOrNull { it.kind == EventKind.ENDED || it.kind == EventKind.STOPPED }?.kind == EventKind.STOPPED ->
                R.string.tonight_running_night_ended
            evidence.standby == null && (evidence.lastRunning != null || evidence.lastReading != null) -> R.string.midnight_report_gap
            else -> R.string.midnight_good_morning
        }
        Text(stringResource(outcome), style = MaterialTheme.typography.headlineLarge, color = tokens.ink)
        Text(record.profileName, style = MaterialTheme.typography.bodyLarge, color = tokens.ink)
        val end = evidence.standby
        Text(if (end == null) stringResource(R.string.midnight_no_standby)
            else stringResource(R.string.sleep_observed_standby, Format.dayClock(end.atZone(now.zone))),
            style = MaterialTheme.typography.bodyMedium, color = tokens.ink)
        MorningCheckInAction(model, record)
        AccentLink(stringResource(R.string.midnight_view_history), onHistory)
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(tokens.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.midnight_overnight_activity), style = MaterialTheme.typography.titleLarge, color = tokens.ink)
        BedJetEvidenceText(record, now.zone)
        record.events.filter { it.kind in setOf(EventKind.RETIMED, EventKind.TEMPORARY, EventKind.ERROR) }.takeLast(3).forEach {
            Text(stringResource(R.string.history_event, Format.dayClock(it.at), eventKindName(it.kind), it.detail),
                style = MaterialTheme.typography.bodyMedium, color = tokens.ink2)
        }
    }
}


/** Compact routes preserve the same History/recap click handlers and take a full, labelled touch row. */
@Composable
internal fun TonightHistoryAction(title: String, modifier: Modifier = Modifier, dawn: Boolean = false,
    expanded: Boolean = false, detail: String? = null, weekly: Boolean = false, paired: Boolean = false,
    summary: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val tokens = paletteTokens
    val shape = RoundedCornerShape(24.dp)
    val fill = if (!tokens.dark) tokens.surface else if (weekly) Color(0xFF192942) else Color(0xFF1B1B34)
    val state = stringResource(if (expanded) R.string.weekly_expanded else R.string.weekly_collapsed)
    val action = if (dawn) stringResource(if (expanded) R.string.midnight_hide_recap else R.string.midnight_show_recap) else null
    Box(modifier.fillMaxWidth().clip(shape).background(fill).border(1.dp, tokens.outline, shape)
        .semantics { stateDescription = state }.clickable(role = Role.Button, onClickLabel = action, onClick = onClick)) {
        Image(painterResource(if (dawn) R.drawable.dawn_lake else R.drawable.midnight_lake), null,
            Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(
            fill, fill.copy(alpha = .86f), fill.copy(alpha = if (tokens.dark) .46f else .88f),
        ))))
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .padding(horizontal = if (paired) 9.dp else 12.dp, vertical = if (paired) 2.dp else 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (paired) 4.dp else 8.dp)) {
            if (!weekly) androidx.compose.material3.Icon(painterResource(if (dawn) R.drawable.ic_nc_sun else R.drawable.ic_nc_moon),
                null, Modifier.size(if (paired) 16.dp else 20.dp), tint = tokens.visible(when {
                    dawn -> tokens.warn
                    weekly -> tokens.cool
                    else -> tokens.ink
                }, fill))
            Column(Modifier.weight(1f)) {
                if (summary != null) summary()
                else Text(title, color = tokens.ink,
                    style = if (paired) MaterialTheme.typography.labelMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                        else MaterialTheme.typography.labelLarge)
                if (detail != null) Text(detail, color = tokens.ink2, style = MaterialTheme.typography.bodySmall)
            }
            androidx.compose.material3.Icon(painterResource(if (expanded) R.drawable.ic_nc_chevron_down else R.drawable.ic_nc_chevron_next),
                null, Modifier.size(16.dp), tint = tokens.ink)
        }
    }
}
