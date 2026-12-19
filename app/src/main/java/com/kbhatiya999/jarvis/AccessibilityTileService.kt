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
        // 72/1.8 Reconcile observed state, dot, notification, and alarms when tile starts listening.
        A11yState.reconcile(this)
        applyTileState(A11yState.current)
    }

    override fun onClick() {
        if (GeminiAccountWatcher.isEnabled(this)) {
            // 72/1.9 Mark Pending and wait for observer confirmation; never show Off first.
            GeminiAccountWatcher.disable(this)
            applyTileState(A11yState.current)
            return
        }
        if (isLocked) unlockAndRun { openA11ySettings() } else openA11ySettings()
    }

    private fun applyTileState(ui: A11yUi) {
        qsTile?.apply {
            state = if (ui is A11yUi.Off) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = when (ui) {
                    A11yUi.On -> "On · Tap to turn off"
                    is A11yUi.Pending -> "Turning off…"
                    A11yUi.StuckOn -> "Still on · Try again"
                    is A11yUi.Off -> {
                        val mins = ((System.currentTimeMillis() - ui.sinceMs).coerceAtLeast(0L) / 60_000L)
                        "Off $mins min"
                    }
                }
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
