package com.kbhatiya999.jarvis

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** 107/1.1 Quick Settings tile for Payment mode: one tap on, one tap off (off puts listening back through the gate). No timer from the tile; the notice has "+30 min". */
class PaymentTileService : TileService() {
    override fun onStartListening() = apply(AndroidPlatform.paymentOn(this))

    override fun onClick() {
        if (AndroidPlatform.paymentOn(this)) {
            PaymentSwitch.exit(this, restore = true)
            apply(false)
        } else {
            PaymentSwitch.enter(this, 0)
            apply(true)
        }
    }

    private fun apply(on: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
