package com.kbhatiya999.jarvis

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

/**
 * 71/1.3 Quick Settings tile for toggling Jarvis Active Mode directly from the notification shade.
 * Lights up (`STATE_ACTIVE`) while `ActiveModeService` is running; falls back to `MainActivity`
 * (`ACTION_START_ACTIVE_MODE` or `permissions`) when mic permission is missing or Android blocks
 * microphone foreground-service start from the QS context.
 */
class ActiveModeTileService : TileService() {
    override fun onStartListening() {
        if (AndroidPlatform.paymentOn(this)) { // 107/1.1 Payment mode: nothing listens
            qsTile?.apply {
                state = Tile.STATE_UNAVAILABLE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = "Stopped while paying"
                updateTile()
            }
            return
        }
        applyTileState(ActiveModeService.running)
    }

    override fun onClick() {
        if (AndroidPlatform.paymentOn(this)) return // 107/1.1 Payment mode: nothing listens
        if (ActiveModeService.running) {
            val settings = Settings(this)
            settings.activeEnabled = false
            settings.hyper = false
            ActiveModeService.stop(this)
            applyTileState(false)
            return
        }
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!mic) {
            val intent = Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN, "permissions")
            runUnlocked { launchActivity(intent, REQ_PERMISSIONS) }
            return
        }
        runUnlocked { startOrLaunchActiveMode() }
    }

    private fun startOrLaunchActiveMode() {
        Settings(this).activeEnabled = true
        if (ActiveModeService.start(this)) {
            applyTileState(true)
        } else {
            val intent = Intent(MainActivity.ACTION_START_ACTIVE_MODE)
                .setPackage(packageName)
            launchActivity(intent, REQ_START_ACTIVE)
        }
    }

    private fun runUnlocked(block: () -> Unit) {
        if (isLocked) unlockAndRun(block) else block()
    }

    private fun applyTileState(running: Boolean) {
        qsTile?.apply {
            state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = if (running) "On · Tap to turn off" else "Off · Tap to turn on"
            }
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun launchActivity(intent: Intent, requestCode: Int) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                PendingIntent.getActivity(
                    this,
                    requestCode,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private companion object {
        const val REQ_START_ACTIVE = 14
        const val REQ_PERMISSIONS = 15
    }
}
