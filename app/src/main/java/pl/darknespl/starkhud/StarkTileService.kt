package pl.darknespl.starkhud

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile that opens the Stark control panel from Android's shade. */
class StarkTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        updateTile()
    }

    // PendingIntent variant is used on Android 14+; Intent variant is the
    // only available API on older supported versions.
    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java)
            .putExtra("open_panel", "shade")
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(
                this,
                731,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val prefs = Prefs(this)
        tile.label = "Stark HUD"
        tile.contentDescription = "Otwórz panel kontrolny Stark HUD"
        tile.state = if (prefs.tylkoStark || prefs.fullHud) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        try {
            tile.icon = Icon.createWithResource(this, R.drawable.ic_launcher)
        } catch (_: Exception) {
        }
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = if (prefs.tylkoStark) "TYLKO STARK" else "Panel kontrolny"
        }
        tile.updateTile()
    }
}
