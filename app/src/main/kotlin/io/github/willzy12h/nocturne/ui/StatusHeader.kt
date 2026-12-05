package io.github.willzy12h.nocturne.ui

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.link.LinkState

internal enum class HeaderConnection(@StringRes val text: Int) {
    CONNECTED(R.string.status_connected),
    CONNECTING(R.string.uat_connecting),
    DISCONNECTED(R.string.status_disconnected),
    BLUETOOTH_OFF(R.string.status_bluetooth_off),
    DEMO(R.string.status_demo),
}

internal fun headerConnection(demo: Boolean, selected: Boolean, released: Boolean,
    bluetoothOff: Boolean, state: LinkState, currentReport: Boolean): HeaderConnection = when {
    demo -> HeaderConnection.DEMO
    bluetoothOff || state == LinkState.BLUETOOTH_OFF -> HeaderConnection.BLUETOOTH_OFF
    !selected || released || state == LinkState.UNAUTHORIZED -> HeaderConnection.DISCONNECTED
    state == LinkState.READY && currentReport -> HeaderConnection.CONNECTED
    state == LinkState.READY || state == LinkState.CONNECTING -> HeaderConnection.CONNECTING
    else -> HeaderConnection.DISCONNECTED
}

/** A status dot is always accompanied by the explicit connection text. */
internal fun connectionSymbolColour(state: HeaderConnection, tokens: PaletteTokens): Color = when (state) {
    HeaderConnection.CONNECTED -> tokens.visible(tokens.connected)
    HeaderConnection.CONNECTING -> tokens.visible(tokens.warn)
    HeaderConnection.BLUETOOTH_OFF -> tokens.visible(tokens.outOfReach)
    HeaderConnection.DISCONNECTED, HeaderConnection.DEMO -> tokens.ink2
}
