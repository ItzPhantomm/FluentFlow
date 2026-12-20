package com.fluentflow.app.overlay

import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.fluentflow.app.MainActivity
import com.fluentflow.app.data.AppRepository

/**
 * Android Quick Settings tile to toggle the Floating Pill from anywhere
 * with zero background battery overhead.
 */
class FluentTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(MainActivity.EXTRA_ACTION, MainActivity.ACTION_OPEN_SETTINGS)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(
                    android.app.PendingIntent.getActivity(
                        this,
                        101,
                        intent,
                        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
            return
        }

        val repo = AppRepository(this)
        val prefs = repo.loadPrefs()
        if (FloatingBubbleService.isRunning) {
            FloatingBubbleService.stop(this)
            repo.savePrefs(prefs.copy(bubbleEnabled = false))
        } else {
            FloatingBubbleService.start(this)
            repo.savePrefs(prefs.copy(bubbleEnabled = true))
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val active = FloatingBubbleService.isRunning
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "FluentFlow"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) "Pill active" else "Tap to start"
        }
        tile.updateTile()
    }
}
