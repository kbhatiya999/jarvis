package com.kbhatiya999.jarvis

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.kbhatiya999.jarvis.core.JarvisLog

/** 144/1.1 A reminder that could not ring (phone off, Payment mode) is said to be missed, never dropped in silence. Not spoken. */
internal object MissedReminders {
    fun show(context: Context, id: String, what: String, atMs: Long) {
        val nm = context.getSystemService(NotificationManager::class.java)
        CalendarAlarms.channel(nm)
        val open = PendingIntent.getActivity(context, 3, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, CalendarAlarms.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(what)
            .setContentText("Missed: was due ${PhoneClock.describe(atMs)}")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(id.hashCode(), n)
        JarvisLog.w("Reminders", "missed $id by ${(System.currentTimeMillis() - atMs) / 60_000} min")
    }

    /** Payment mode just ended: report what came due inside it, then set the rest again. */
    fun afterPayment(context: Context) {
        CalendarAlarms.reportMissed(context, 0L)
        val agent = AndroidPlatform.jarvis(context).agent
        agent.dropDueAsMissed()
        agent.rearm()
    }
}
