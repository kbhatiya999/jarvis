package com.kbhatiya999.jarvis

import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import com.kbhatiya999.jarvis.domain.FullScreenRule

/** T113 The one switch every persona moment asks, off until you turn it on. T118: the phone's side of [FullScreenRule]. */
object FanExtras {
    private const val PREFS = "jarvis_fan"

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun on(context: Context): Boolean = prefs(context).getBoolean("on", false)

    fun set(context: Context, on: Boolean) = prefs(context).edit().putBoolean("on", on).apply()

    /** A small persona touch (a picture, a line) may be shown now. */
    fun small(context: Context, privateItem: Boolean = false): Boolean =
        on(context) && !privateItem && !AndroidPlatform.paymentOn(context) && !locked(context) && !doNotDisturb(context) && !inCall(context) &&
            AndroidPlatform.jarvis(context).memory.settings.quietUntil < System.currentTimeMillis()

    private fun locked(context: Context) = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    private fun doNotDisturb(context: Context) =
        (context.getSystemService(NotificationManager::class.java)?.currentInterruptionFilter ?: 0) > NotificationManager.INTERRUPTION_FILTER_ALL

    private fun inCall(context: Context): Boolean {
        val mode = context.getSystemService(AudioManager::class.java)?.mode ?: return false
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_RINGTONE
    }

    private fun paymentApps(context: Context): Set<String> = try {
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay")), 0).map { it.activityInfo.packageName }.toSet()
    } catch (e: Exception) {
        emptySet()
    }

    private fun day() = java.time.LocalDate.now().toString()

    /** Null when the full screen may appear now; otherwise why the plain card is used. */
    fun whyPlain(context: Context, kind: FullScreenRule.Kind, privateItem: Boolean): String? {
        val p = prefs(context)
        val today = day()
        val last = p.getLong("last", 0L)
        val car = context.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_CAR
        return FullScreenRule.whyPlain(
            kind,
            FullScreenRule.Now(
                extrasOn = on(context),
                paymentMode = AndroidPlatform.paymentOn(context),
                inCall = inCall(context),
                doNotDisturb = doNotDisturb(context),
                carMode = car,
                mediaPlaying = context.getSystemService(AudioManager::class.java)?.isMusicActive == true,
                privateItem = privateItem,
                locked = locked(context),
                frontApp = if (AppWatcher.isEnabled(context)) AppWatcher.front else null,
                paymentApps = paymentApps(context) + context.packageName, // never over Jarvis itself (ADR-034)
                takenToday = if (p.getString("day", null) == today) p.getInt("count", 0) else 0,
                finishedToday = p.getString("finished", null) == today,
                minutesSinceLast = if (last == 0L) null else (System.currentTimeMillis() - last) / 60_000L,
            ),
        )
    }

    /** A take-over happened; asked-for ones are not counted. */
    fun took(context: Context, kind: FullScreenRule.Kind) {
        if (kind == FullScreenRule.Kind.ASKED) return
        val p = prefs(context)
        val today = day()
        val count = if (p.getString("day", null) == today) p.getInt("count", 0) else 0
        p.edit().putString("day", today).putInt("count", count + 1).putLong("last", System.currentTimeMillis())
            .apply { if (kind == FullScreenRule.Kind.FINISHED) putString("finished", today) }.apply()
    }
}
