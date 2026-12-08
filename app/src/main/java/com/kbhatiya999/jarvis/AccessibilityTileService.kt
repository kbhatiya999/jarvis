package com.kbhatiya999.jarvis

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile for Jarvis's unified Accessibility service: lights up (`STATE_ACTIVE`) when on
 * and dims (`STATE_INACTIVE`) when off, giving unmistakable ON/OFF feedback and 1-tap Turn off before payments.
 */
class AccessibilityTileService : TileService() {
    override fun onStartListening() {
        val on = GeminiAccountWatcher.isEnabled(this)
        if (!on) GeminiAccountWatcher.cancelActiveNotification(this)
        applyTileState(on)
    }

    override fun onClick() {
        if (GeminiAccountWatcher.isEnabled(this)) {
            GeminiAccountWatcher.disable(this)
            applyTileState(false)
            return
        }
        if (isLocked) unlockAndRun { openA11ySettings() } else openA11ySettings()
    }

    private fun applyTileState(on: Boolean) {
        qsTile?.apply {
            state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = if (on) "On · Tap to turn off" else "Off · Tap to turn on"
            }
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openA11ySettings() {
        val intent = Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 13, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

/** Handles the "Turn off" action on the standing Accessibility status notification. */
class AccessibilityDisableReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        GeminiAccountWatcher.disable(context)
    }
}
