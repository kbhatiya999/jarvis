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
 * 71b/1.2 Quick Settings tile for toggling Jarvis Hyper Mode (Active + continuous listener)
 * directly from the notification shade.
 */
class HyperModeTileService : TileService() {
    override fun onStartListening() {
        if (AndroidPlatform.paymentOn(this)) { // 107/1.1 Payment mode: nothing listens
            qsTile?.apply {
                state = Tile.STATE_UNAVAILABLE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) subtitle = "Stopped while paying"
                updateTile()
            }
            return
        }
        applyTileState(ActiveModeService.running && Settings(this).hyper)
    }

    override fun onClick() {
        if (AndroidPlatform.paymentOn(this)) return // 107/1.1 Payment mode: nothing listens
        val settings = Settings(this)
        if (ActiveModeService.running && settings.hyper) {
            settings.hyper = false
            ActiveModeService.refreshWake(this)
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
        runUnlocked { startOrLaunchHyperMode() }
    }

    private fun startOrLaunchHyperMode() {
        val settings = Settings(this)
        settings.activeEnabled = true
        settings.hyper = true
        if (ActiveModeService.running) {
            ActiveModeService.refreshWake(this)
            applyTileState(true)
        } else if (ActiveModeService.start(this)) {
            ActiveModeService.refreshWake(this)
            applyTileState(true)
        } else {
            val intent = Intent(MainActivity.ACTION_START_HYPER_MODE)
                .setPackage(packageName)
            launchActivity(intent, REQ_START_HYPER)
        }
    }

    private fun runUnlocked(block: () -> Unit) {
        if (isLocked) unlockAndRun(block) else block()
    }

    private fun applyTileState(active: Boolean) {
        qsTile?.apply {
            state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = if (active) "On · Tap to turn off" else "Off · Tap to turn on"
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
        const val REQ_START_HYPER = 16
        const val REQ_PERMISSIONS = 17
    }
}
