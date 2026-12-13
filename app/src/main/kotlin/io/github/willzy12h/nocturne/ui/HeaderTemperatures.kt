package io.github.willzy12h.nocturne.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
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
import androidx.compose.ui.semantics.stateDescription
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
    val bluetoothOff by model.bluetoothOff.collectAsStateWithLifecycle()
    val released by model.graph.sessions.released.collectAsStateWithLifecycle()
    val current = reading.takeIf { (settings.demoMode || settings.targetDevice != null) &&
        remoteReportIsCurrent(link, live, settings.demoMode, recent, released, bluetoothOff) }
    val missing = stringResource(R.string.bedside_missing)
    val air = current?.let { tempText(it.actualTemperature, settings.fahrenheit) } ?: missing
    val room = current?.let { tempText(it.ambientTemperature, settings.fahrenheit) } ?: missing
    val connection = headerConnection(settings.demoMode, settings.targetDevice != null, released,
        bluetoothOff, link, current != null)
    val connectionLabel = stringResource(connection.text)
    val spoken = if (current == null) connectionLabel
        else stringResource(R.string.remote_air_room, air, room)
    Row(Modifier.heightIn(min = 48.dp).nocturneFocusRing().clickable(role = Role.Button,
        onClickLabel = stringResource(R.string.remote_device_report), onClick = onClick)
        .testTag("header-readings").semantics {
            contentDescription = spoken
            if (current != null) stateDescription = connectionLabel
        }.padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        val airLabel = stringResource(R.string.bedside_air)
        val roomLabel = stringResource(R.string.bedside_room)
        val valueStyle = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum")
        val labelStyle = MaterialTheme.typography.labelMedium
        val fullValue = tempText(255, settings.fahrenheit).replace(Regex("[0-9]"), "8")
        val measure = rememberTextMeasurer()
        val width = with(LocalDensity.current) {
            maxOf(measure.measure(fullValue, valueStyle).size.width,
                measure.measure(airLabel, labelStyle).size.width, measure.measure(roomLabel, labelStyle).size.width).toDp() + 1.dp
        }
        val indicator = when (connection) {
            HeaderConnection.DISCONNECTED, HeaderConnection.BLUETOOTH_OFF -> paletteTokens.visible(paletteTokens.bad)
            else -> connectionSymbolColour(connection, paletteTokens)
        }
        Dot(indicator, sizeDp = 7)
        HeaderReading(airLabel, air, Modifier.width(width), valueStyle)
        HeaderReading(roomLabel, room, Modifier.width(width), valueStyle)
    }
}

@Composable
private fun HeaderReading(name: String, value: String, modifier: Modifier, style: androidx.compose.ui.text.TextStyle) {
    Column(modifier.clearAndSetSemantics { }, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(name, color = paletteTokens.ink2, style = MaterialTheme.typography.labelMedium)
        Text(value, color = paletteTokens.ink, style = style, maxLines = 1, softWrap = false)
    }
}
