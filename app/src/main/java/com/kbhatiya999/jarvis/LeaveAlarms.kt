package com.kbhatiya999.jarvis

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import com.kbhatiya999.jarvis.living.FirstPiece
import java.time.Instant
import java.time.ZoneId

/**
 * 145/40.54 Standalone loud leave-now alarms (docs/design-v2/19-next-three.md, A2).
 *
 * Behind [FirstPiece.on]:
 * - Replaces the `cal:` alarm for any appointment with a leave time (never both).
 * - Own id prefix ([PREFIX]), retry prefix ([RETRY_PREFIX]), and SharedPreferences store.
 * - Sound repeats until answered or swiped ([Notification.FLAG_INSISTENT]).
 * - If not answered/swiped, rings once more 5 minutes later ([RETRY_DELAY_MS]).
 * - Rings in Payment mode (routed before the Payment check in [AgentAlarmReceiver]).
 * - Never calls `ReminderCard` (no drawing over other apps) and sends nothing to any model.
 * - Added between leave time and start time: rings at once (once per occurrence).
 * - Re-armed on restart, update, or clock/time-zone change via [AgentRearmReceiver].
 * - Off switch cancels all `leave:` alarms and hands control back to [CalendarAlarms].
 */
object LeaveAlarms {
    const val PREFIX = "leave:"
    const val RETRY_PREFIX = "leave-retry:"
    const val ACTION_DISMISS = "com.kbhatiya999.jarvis.action.LEAVE_DISMISS"
    const val EXTRA_ALARM_ID = "leave_alarm_id"
    const val RETRY_DELAY_MS = 5 * 60_000L

    private const val STORE = "leave_alarms"
    private const val FIRED_PREFS = "leave_alarms_fired"
    /** D-126: unanswered leave-now alerts that stayed silent during Payment mode, persisted across restarts. */
    private const val PENDING_PAYMENT_PREFS = "leave_alarms_after_payment"

    data class Entry(
        val id: String,
        val leaveMs: Long,
        val startMs: Long,
        val title: String,
        val text: String,
        val isPrivate: Boolean,
    )

    /** Plain-English warning when leave-time alarms cannot ring reliably, or null if OK. */
    fun armWarning(context: Context): String? {
        if (!FirstPiece.on(context)) return null
        return Notices.ringingWarning(context)
    }

    /**
     * Replaces the saved leave-time alarm plan with [entries].
     * When [FirstPiece.on] is false, cancels every saved leave-time alarm and clears the store.
     */
    fun plan(context: Context, entries: List<Entry>) {
        val app = context.applicationContext
        val store = app.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val fired = app.getSharedPreferences(FIRED_PREFS, Context.MODE_PRIVATE)
        val alarms = app.getSystemService(AlarmManager::class.java)

        if (!FirstPiece.on(app)) {
            clearAll(app, store, alarms)
            return
        }

        Notices.ensure(app)
        if (!AndroidPlatform.paymentOn(app)) {
            afterPayment(app)
        }
        val now = System.currentTimeMillis()
        val wanted = LinkedHashMap<String, Entry>()
        for (e in entries) {
            if (e.startMs <= now) continue
            wanted[e.id] = e
        }

        // Cancel alarms that are no longer wanted.
        for (oldId in store.all.keys) {
            if (oldId !in wanted) {
                cancelAlarm(app, alarms, oldId)
                cancelAlarm(app, alarms, retryIdOf(oldId))
            }
        }

        val edit = store.edit()
        for (oldId in store.all.keys) {
            if (oldId !in wanted) edit.remove(oldId)
        }
        val firedEdit = fired.edit()
        for (e in wanted.values) {
            val safeTitle = e.title.replace('\n', ' ')
            edit.putString(e.id, "${e.leaveMs}\n${e.startMs}\n${e.text}\n$safeTitle\n${if (e.isPrivate) "1" else "0"}")
            if (e.leaveMs <= now) {
                // Added after leave time but before start: ring at once (once per occurrence).
                if (!fired.getBoolean(e.id, false)) {
                    firedEdit.putBoolean(e.id, true)
                    fire(app, e.id, isRetry = false)
                }
            } else {
                armOne(app, alarms, e.id, e.leaveMs)
            }
        }
        edit.apply()
        firedEdit.apply()
    }

    /** Re-arms all saved leave-time alarms after restart, update, or clock/time-zone change. */
    fun rearm(context: Context) {
        val app = context.applicationContext
        val store = app.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val fired = app.getSharedPreferences(FIRED_PREFS, Context.MODE_PRIVATE)
        val alarms = app.getSystemService(AlarmManager::class.java)

        if (!FirstPiece.on(app)) {
            clearAll(app, store, alarms)
            return
        }

        Notices.ensure(app)
        if (!AndroidPlatform.paymentOn(app)) {
            afterPayment(app)
        }
        val now = System.currentTimeMillis()
        for ((id, raw) in store.all) {
            val entry = parse(id, raw) ?: continue
            if (entry.startMs <= now) continue
            if (entry.leaveMs <= now) {
                if (!fired.getBoolean(id, false)) {
                    fired.edit().putBoolean(id, true).apply()
                    fire(app, id, isRetry = false)
                }
            } else {
                armOne(app, alarms, id, entry.leaveMs)
            }
        }
    }

    /**
     * Fires a leave-now notification (never calls ReminderCard, zero model calls).
     * D-126: during Payment mode, makes NO sound, vibrates hard, shows prominently, and queues itself
     * in [PENDING_PAYMENT_PREFS] so [afterPayment] rings it out loud as soon as Payment mode ends if unanswered.
     */
    fun fire(context: Context, alarmId: String, isRetry: Boolean) {
        val app = context.applicationContext
        if (!FirstPiece.on(app)) return
        val baseId = if (isRetry) alarmId.removePrefix(RETRY_PREFIX).let { PREFIX + it } else alarmId
        val store = app.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val entry = parse(baseId, store.getString(baseId, null)) ?: return
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        val inPayment = AndroidPlatform.paymentOn(app)
        val channelId = if (inPayment) {
            Notices.ensureVibrateOnly(nm)
            Notices.VIBRATE_ONLY
        } else {
            Notices.ensureRinging(nm)
            Notices.RINGING
        }

        app.getSharedPreferences(FIRED_PREFS, Context.MODE_PRIVATE).edit().putBoolean(baseId, true).apply()
        val pendingPayment = app.getSharedPreferences(PENDING_PAYMENT_PREFS, Context.MODE_PRIVATE)
        if (inPayment) {
            pendingPayment.edit().putBoolean(baseId, true).apply()
        } else {
            pendingPayment.edit().remove(baseId).apply()
        }

        val notifId = baseId.hashCode()
        val sensitive = entry.isPrivate || PrivacyPolicy.isSensitive(null, entry.title, entry.text)
        val openIntent = PendingIntent.getActivity(
            app,
            notifId,
            Intent(app, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val dismissIntent = PendingIntent.getBroadcast(
            app,
            notifId * 4 + 3,
            Intent(app, LeaveDismissReceiver::class.java)
                .setAction(ACTION_DISMISS)
                .putExtra(EXTRA_ALARM_ID, baseId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val alarmSound = if (inPayment) null else (
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            )
        val vibratePattern = if (inPayment) longArrayOf(0, 600, 200, 600, 200, 600) else longArrayOf(0, 400, 200, 400, 200, 400)

        val bodyText = if (isRetry) "${entry.text} (second ring)" else entry.text
        val builder = NotificationCompat.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(entry.title)
            .setContentText(bodyText)
            .setContentIntent(openIntent)
            .setDeleteIntent(dismissIntent)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setSound(alarmSound)
            .setVibrate(vibratePattern)
            .setAutoCancel(true)

        val preview = PrivacyPolicy.lockScreenPreview(
            sensitive = sensitive,
            ordinaryTitle = "Time to leave",
            ordinaryText = bodyText,
        )
        val publicVersion = NotificationCompat.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(preview.title)
            .setContentText(preview.text)
            .setSubText(if (preview.sensitive) "Important" else null)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(openIntent)
            .setDeleteIntent(dismissIntent)
            .setAutoCancel(true)
            .build()

        builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        builder.setPublicVersion(publicVersion)

        val notification = builder.build()
        // Repeat sound until answered or swiped away (outside Payment mode only; D-126).
        if (!inPayment) {
            notification.flags = notification.flags or Notification.FLAG_INSISTENT
        }
        runCatching { nm.notify(notifId, notification) }
            .onFailure { JarvisLog.w("LeaveAlarms", "notify failed for $baseId", it) }

        // If not answered/swiped, ring once more 5 minutes later (no more; D-126).
        if (!isRetry) {
            val retryAt = System.currentTimeMillis() + RETRY_DELAY_MS
            if (retryAt < entry.startMs + 60_000L) {
                armOne(app, app.getSystemService(AlarmManager::class.java), retryIdOf(baseId), retryAt)
            }
        }
    }

    /** D-126: When Payment mode ends (by any path or after restart), ring any unanswered leave-now alerts out loud. */
    fun afterPayment(context: Context) {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) return
        val pendingPrefs = app.getSharedPreferences(PENDING_PAYMENT_PREFS, Context.MODE_PRIVATE)
        val ids = pendingPrefs.all.keys.toList()
        if (ids.isEmpty()) return
        pendingPrefs.edit().clear().apply()
        if (!FirstPiece.on(app)) return
        for (baseId in ids) {
            fire(app, baseId, isRetry = true)
        }
    }

    /** Called when the leave-now notification is swiped or answered: cancels the 5-minute retry and post-payment ring. */
    fun cancelRetry(context: Context, baseId: String) {
        val app = context.applicationContext
        app.getSharedPreferences(PENDING_PAYMENT_PREFS, Context.MODE_PRIVATE).edit().remove(baseId).apply()
        cancelAlarm(app, app.getSystemService(AlarmManager::class.java), retryIdOf(baseId))
    }

    /** Builds a [LeaveAlarms.Entry] for a [CalendarAlarms] appointment with a leave time. */
    fun entryFor(
        id: String,
        leaveMs: Long,
        startMs: Long,
        title: String,
        isBill: Boolean,
        isPrivate: Boolean,
    ): Entry {
        val time = Instant.ofEpochMilli(startMs).atZone(ZoneId.systemDefault()).toLocalTime()
        val label = if (isBill) {
            "Leave now · bill due at %02d:%02d".format(time.hour, time.minute)
        } else {
            "Leave now for %02d:%02d".format(time.hour, time.minute)
        }
        return Entry(
            id = "$PREFIX$id:$leaveMs",
            leaveMs = leaveMs,
            startMs = startMs,
            title = title,
            text = label,
            isPrivate = isPrivate,
        )
    }

    private fun retryIdOf(baseId: String): String = RETRY_PREFIX + baseId.removePrefix(PREFIX)

    private fun clearAll(context: Context, store: android.content.SharedPreferences, alarms: AlarmManager?) {
        for (oldId in store.all.keys) {
            cancelAlarm(context, alarms, oldId)
            cancelAlarm(context, alarms, retryIdOf(oldId))
        }
        store.edit().clear().apply()
        context.getSharedPreferences(PENDING_PAYMENT_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun parse(id: String, raw: Any?): Entry? {
        val parts = (raw as? String)?.split('\n', limit = 5) ?: return null
        if (parts.size < 4) return null
        val leaveMs = parts[0].toLongOrNull() ?: return null
        val startMs = parts[1].toLongOrNull() ?: return null
        val text = parts[2]
        val title = parts[3]
        val isPrivate = if (parts.size >= 5) parts[4] != "0" else true
        return Entry(id, leaveMs, startMs, title, text, isPrivate)
    }

    private fun armOne(context: Context, alarms: AlarmManager?, id: String, atMs: Long) {
        if (alarms == null) return
        val pi = alarmPendingIntent(context, id)
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            }
        } catch (e: SecurityException) {
            JarvisLog.w("LeaveAlarms", "security exception arming $id", e)
        } catch (e: Exception) {
            JarvisLog.w("LeaveAlarms", "failed arming $id", e)
        }
    }

    private fun cancelAlarm(context: Context, alarms: AlarmManager?, id: String) {
        alarms?.cancel(alarmPendingIntent(context, id))
    }

    private fun alarmPendingIntent(context: Context, id: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, AgentAlarmReceiver::class.java).setData(Uri.parse("jarvis-alarm:" + Uri.encode(id))),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

/** Handles swipe-dismiss on a leave-now notification so the 5-minute repeat does not ring after dismissal. */
class LeaveDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(LeaveAlarms.EXTRA_ALARM_ID) ?: return
        LeaveAlarms.cancelRetry(context, id)
    }
}
