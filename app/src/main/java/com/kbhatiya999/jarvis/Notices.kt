package com.kbhatiya999.jarvis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build

/**
 * 145/40.54 The two notice channels for the next-three plan (docs/design-v2/19-next-three.md, A1):
 * - [QUIET]: silent notices (no sound, no vibration).
 * - [RINGING]: loud alarm-stream notices (alarm sound, vibration, visible in phone settings).
 */
object Notices {
    const val QUIET = "jarvis_quiet"
    const val RINGING = "jarvis_ringing"
    /** D-126: During Payment mode, leave-now alerts make no sound, vibrate hard, and show prominently. */
    const val VIBRATE_ONLY = "jarvis_ringing_vibrate"

    fun ensure(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureQuiet(nm)
        ensureRinging(nm)
        ensureVibrateOnly(nm)
    }

    fun ensureQuiet(nm: NotificationManager) {
        if (nm.getNotificationChannel(QUIET) != null) return
        val ch = NotificationChannel(QUIET, "Quiet", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Silent notices and receipts."
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        nm.createNotificationChannel(ch)
    }

    fun ensureRinging(nm: NotificationManager) {
        if (nm.getNotificationChannel(RINGING) != null) return
        val alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val ch = NotificationChannel(RINGING, "Ringing", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Loud alerts for leaving on time and timed reminders."
            setSound(alarmSound, attrs)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 400)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        nm.createNotificationChannel(ch)
    }

    fun ensureVibrateOnly(nm: NotificationManager) {
        if (nm.getNotificationChannel(VIBRATE_ONLY) != null) return
        val ch = NotificationChannel(VIBRATE_ONLY, "Urgent (vibrate only)", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Silent hard-vibrating alerts shown while stopped for paying."
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 600, 200, 600, 200, 600)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        nm.createNotificationChannel(ch)
    }

    /** Plain-English warning when the Ringing channel cannot alert the person, or null if OK. */
    fun ringingWarning(context: Context): String? {
        val nm = context.getSystemService(NotificationManager::class.java)
            ?: return "Notifications unavailable — leave-time alarms cannot alert you."
        if (!nm.areNotificationsEnabled()) {
            return "Notifications are off — leave-time alarms cannot alert you."
        }
        val ch = nm.getNotificationChannel(RINGING)
        if (ch != null && ch.importance == NotificationManager.IMPORTANCE_NONE) {
            return "The Ringing channel is muted — leave-time alarms cannot alert you."
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val alarms = context.getSystemService(android.app.AlarmManager::class.java)
            if (alarms == null || !alarms.canScheduleExactAlarms()) {
                return "Exact alarms are not allowed — leave-time alarms may ring late."
            }
        }
        return null
    }
}
