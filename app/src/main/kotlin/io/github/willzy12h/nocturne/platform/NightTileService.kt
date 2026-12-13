package io.github.willzy12h.nocturne.platform

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.willzy12h.nocturne.R
import io.github.willzy12h.nocturne.core.night.ActiveNight
import io.github.willzy12h.nocturne.core.night.Confidence
import io.github.willzy12h.nocturne.core.protocol.Mode
import io.github.willzy12h.nocturne.widget.quickSurfaceReading
import io.github.willzy12h.nocturne.graph
import io.github.willzy12h.nocturne.ui.MainActivity

/** Navigation never takes a radio lease. Tonight's existing controls own the quick action and confirmation. */
class NightTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val saved = graph.repository.activeNight.value
        val report = quickSurfaceReading(this, saved, allowLive = true)
        val current = saved?.takeIf { report.manual || report.step?.usesFan == true }
        val knownIdle = saved == null && report.fresh?.mode == Mode.STANDBY
        qsTile?.apply {
            state = state(current, knownIdle)
            subtitle = getString(when {
                report.step == Mode.WAIT -> R.string.tonight_planned_pause
                current?.isNap == true -> R.string.nap_running
                current?.isQuickPreset == true -> R.string.lake_running
                else -> subtitle(current, knownIdle)
            })
            updateTile()
        }
    }
    // The PendingIntent overload exists only on API34+. The deprecated call is limited to API31–33.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        val intent=openIntent(this)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this,0,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else startActivityAndCollapse(intent)
    }
    companion object {
        fun subtitle(night: ActiveNight?, knownIdle: Boolean): Int = when {
            // A kept manual run is not a night programme waking anyone.
            night?.confidence == Confidence.CONFIRMED && night.trackingManual -> R.string.feature_manual_running
            night?.confidence == Confidence.CONFIRMED -> R.string.feature_running
            night == null && knownIdle -> R.string.feature_idle
            else -> R.string.feature_unknown
        }
        fun state(night: ActiveNight?, knownIdle: Boolean): Int =
            if (night?.confidence == Confidence.CONFIRMED) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        fun openIntent(context: Context) = Intent(context, MainActivity::class.java)
            .putExtra("openTonight",true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}
