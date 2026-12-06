package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.willzy12h.nocturne.R

@Composable
internal fun HeaderTemperatures(model: AppViewModel, onClick: () -> Unit) {
    val settings by model.settings.collectAsStateWithLifecycle()
    val reading by model.status.collectAsStateWithLifecycle()
    val link by model.linkState.collectAsStateWithLifecycle()
    val live by model.hasLiveStatus.collectAsStateWithLifecycle()
    val recent by model.readingFresh.collectAsStateWithLifecycle()
    val current = reading.takeIf { remoteReportIsCurrent(link, live, settings.demoMode, recent) }
    val missing = stringResource(R.string.bedside_missing)
    val air = current?.let { tempText(it.actualTemperature, settings.fahrenheit) } ?: missing
    val room = current?.let { tempText(it.ambientTemperature, settings.fahrenheit) } ?: missing
    val spoken = if (current == null) stringResource(R.string.bedside_readings_unavailable)
        else stringResource(R.string.remote_air_room, air, room)
    Row(Modifier.heightIn(min = 48.dp).nocturneFocusRing().clickable(role = Role.Button,
        onClickLabel = stringResource(R.string.remote_device_report), onClick = onClick)
        .testTag("header-readings").semantics { contentDescription = spoken }.padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        HeaderReading(stringResource(R.string.bedside_air), air)
        HeaderReading(stringResource(R.string.bedside_room), room)
    }
}

@Composable
private fun HeaderReading(name: String, value: String) {
    Column(Modifier.clearAndSetSemantics { }) {
        Text(name, color = paletteTokens.ink2, style = MaterialTheme.typography.labelMedium)
        Text(value, color = paletteTokens.ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
    }
}
