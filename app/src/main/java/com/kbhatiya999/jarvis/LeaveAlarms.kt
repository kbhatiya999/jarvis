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
 * 145/40.54 Standalone loud leave-now alarms (docs/design-v2/19-next-three.md, A2; D-126).
 *
 * Behind [FirstPiece.on]:
 * - Replaces the `cal:` alarm for any appointment with a leave time (never both).
 * - Own id prefix ([PREFIX]), retry prefix ([RETRY_PREFIX]), and SharedPreferences stores.
 * - Sound repeats until answered, tapped, or swiped ([Notification.FLAG_INSISTENT]).
 * - If not answered/tapped/swiped, rings once more 5 minutes later ([RETRY_DELAY_MS]); retries persist across restart.
 * - During Payment mode: NO sound, vibrates hard, shows prominently on [Notices.VIBRATE_ONLY], and rings out loud
 *   when Payment mode ends (by any path or after restart) if still unanswered. Already-sounding alerts entering
 *   Payment mode are cancelled, reposted vibrate-only, and queued to ring after.
 * - Missed alerts (past start without firing) are reported once via [MissedReminders.show].
 * - Never calls `ReminderCard` (no drawing over other apps) and sends nothing to any model.
 */
object LeaveAlarms {
    const val PREFIX = "leave:"
    const val RETRY_PREFIX = "leave-retry:"
    const val ACTION_DISMISS = "com.kbhatiya999.jarvis.action.LEAVE_DISMISS"
    const val ACTION_OPEN = "com.kbhatiya999.jarvis.action.LEAVE_OPEN"
    const val EXTRA_ALARM_ID = "leave_alarm_id"
    const val RETRY_DELAY_MS = 5 * 60_000L

    private const val STORE = "leave_alarms"
    private const val FIRED_PREFS = "leave_alarms_fired"
    private const val PENDING_PAYMENT_PREFS = "leave_alarms_after_payment"
    private const val RETRY_PREFS = "leave_alarms_retries"
    private const val ACTIVE_PREFS = "leave_alarms_active"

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
     * When [FirstPiece.on] is false, cancels every saved leave-time alarm, notice, and retry.
     */
    fun plan(context: Context, entries: List<Entry>) {
        val app = context.applicationContext
        val store = app.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val fired = app.getSharedPreferences(FIRED_PREFS, Context.MODE_PRIVATE)
        val alarms = app.getSystemService(AlarmManager::class.java)
        val nm = app.getSystemService(NotificationManager::class.java)

        if (!FirstPiece.on(app)) {
            clearAll(app, store, alarms, nm)
            return
        }

        Notices.ensure(app)
        val now = System.currentTimeMillis()
        val wanted = LinkedHashMap<String, Entry>()
        for (e in entries) {
            if (e.startMs <= now) continue
            wanted[e.id] = e
        }

        // Report missed unfired entries and cancel deleted/moved alarms.
        // Keep unanswered active notices and queued post-Payment rings until handled or Payment ends.
        val pendingPayment = app.getSharedPreferences(PENDING_PAYMENT_PREFS, Context.MODE_PRIVATE)
        val activePrefs = app.getSharedPreferences(ACTIVE_PREFS, Context.MODE_PRIVATE)
        val oldIds = store.all.keys.toList()
        val storeEdit = store.edit()
        for (oldId in oldIds) {
            if (oldId !in wanted) {
                val oldEntry = parse(oldId, store.getString(oldId, null))
                val keepUnanswered = oldEntry != null && oldEntry.startMs <= now &&
                    (pendingPayment.getBoolean(oldId, false) || activePrefs.getBoolean(oldId, false))
                if (keepUnanswered) continue
                if (oldEntry != null && oldEntry.startMs <= now && !fired.getBoolean(oldId, false)) {
                    reportMissed(app, oldEntry, fired)
                }
                cancelAllFor(app, alarms, nm, oldId)
                storeEdit.remove(oldId)
            }
        }

        // Persist wanted entries BEFORE firing so fire() always finds the record.
        val toFireNow = ArrayList<String>()
        val toArm = ArrayList<Pair<String, Long>>()
        for (e in wanted.values) {
            val safeTitle = e.title.replace('\n', ' ')
            storeEdit.putString(e.id, "${e.leaveMs}\n${e.startMs}\n${e.text}\n$safeTitle\n${if (e.isPrivate) "1" else "0"}")
            if (e.leaveMs <= now) {
                if (!fired.getBoolean(e.id, false)) toFireNow.add(e.id)
            } else {
                toArm.add(e.id to e.leaveMs)
                // 145/40.117 Calendar-sourced leave alarms inside quiet hours ask silently earlier in the day.
                if (VoiceSnapshot.isQuietHourAt(app, e.leaveMs)) {
                    QuietHoursApprovals.scheduleOrWarnNow(
                        context = app,
                        itemId = e.id.substringBeforeLast(':'),
                        atMs = e.leaveMs,
                        title = safeTitle,
                        isPrivate = e.isPrivate,
                    )
                }
            }
        }
        storeEdit.commit()

        for ((id, at) in toArm) {
            armOne(app, alarms, id, at)
        }
        for (id in toFireNow) {
            fire(app, id, isRetry = false)
        }
    }

    /** Re-arms all saved leave-time alarms AND retries after restart, update, or clock/time-zone change. */
    fun rearm(context: Context) {
        val app = context.applicationContext
        val store = app.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val fired = app.getSharedPreferences(FIRED_PREFS, Context.MODE_PRIVATE)
        val retries = app.getSharedPreferences(RETRY_PREFS, Context.MODE_PRIVATE)
        val alarms = app.getSystemService(AlarmManager::class.java)
        val nm = app.getSystemService(NotificationManager::class.java)

        if (!FirstPiece.on(app)) {
            clearAll(app, store, alarms, nm)
            return
        }

        Notices.ensure(app)
        if (!AndroidPlatform.paymentOn(app)) {
            afterPayment(app)
        }
        val now = System.currentTimeMillis()
        val pendingPayment = app.getSharedPreferences(PENDING_PAYMENT_PREFS, Context.MODE_PRIVATE)
        val activePrefs = app.getSharedPreferences(ACTIVE_PREFS, Context.MODE_PRIVATE)
        val storeEdit = store.edit()
        for (id in store.all.keys.toList()) {
            val entry = parse(id, store.getString(id, null)) ?: continue
            if (entry.startMs <= now) {
                val keepUnanswered = pendingPayment.getBoolean(id, false) || activePrefs.getBoolean(id, false)
                if (keepUnanswered) continue
                if (!fired.getBoolean(id, false)) {
                    reportMissed(app, entry, fired)
                }
                cancelAllFor(app, alarms, nm, id)
                storeEdit.remove(id)
                continue
            }
            if (entry.leaveMs <= now) {
                if (!fired.getBoolean(id, false)) {
                    fire(app, id, isRetry = false)
                }
            } else {
                armOne(app, alarms, id, entry.leaveMs)
            }
        }
        storeEdit.commit()

        // Re-arm pending 5-minute retries after restart.
        for (baseId in retries.all.keys.toList()) {
            val retryAt = retries.getLong(baseId, 0L)
            val entry = parse(baseId, store.getString(baseId, null))
            if (entry == null || retryAt <= 0L || now >= entry.startMs + 60_000L) {
                retries.edit().remove(baseId).apply()
                continue
            }
            if (retryAt <= now) {
                retries.edit().remove(baseId).apply()
                fire(app, retryIdOf(baseId), isRetry = true)
            } else {
                armOne(app, alarms, retryIdOf(baseId), retryAt)
            }
        }
    }

    /**
     * D-126: Entering Payment mode silences any currently sounding insistent leave-now alert,
     * reposts it on [Notices.VIBRATE_ONLY] (no sound, hard vibrate, prominent), and queues it
     * to ring out loud when Payment mode ends if still unanswered.
     */
    fun onEnterPayment(context: Context) {
        val app = context.applicationContext
        if (!FirstPiece.on(app)) return
        val active = app.getSharedPreferences(ACTIVE_PREFS, Context.MODE_PRIVATE)
        val ids = active.all.keys.toList()
        if (ids.isEmpty()) return
        val nm = app.getSystemService(NotificationManager::class.java)
        for (baseId in ids) {
            nm?.cancel(baseId.hashCode())
            post(app, baseId, isRetry = true, forceVibrateOnly = true, scheduleRetry = false)
        }
    }

    /** Fires a leave-now notification (never calls ReminderCard, zero model calls). */
    fun fire(context: Context, alarmId: String, isRetry: Boolean) {
        val app = context.applicationContext
        if (!FirstPiece.on(app)) return
        val baseId = if (isRetry) alarmId.removePrefix(RETRY_PREFIX).let { PREFIX + it } else alarmId
        if (isRetry) {
            app.getSharedPreferences(RETRY_PREFS, Context.MODE_PRIVATE).edit().remove(baseId).apply()
        }
        post(
            app = app,
            baseId = baseId,
            isRetry = isRetry,
            forceVibrateOnly = AndroidPlatform.paymentOn(app),
            scheduleRetry = !isRetry,
        )
    }

    private fun post(
        app: Context,
        baseId: String,
        isRetry: Boolean,
        forceVibrateOnly: Boolean,
        scheduleRetry: Boolean,
    ) {
        val store = app.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        val entry = parse(baseId, store.getString(baseId, null)) ?: return
        // 145/40.57 Re-check inherited put-off / closed state at ring time (fail-open if catalogue unavailable).
        val itemId = baseId.removePrefix(PREFIX).substringBeforeLast(':').takeIf { it.isNotBlank() }
        val catById = runCatching { AndroidPlatform.jarvis(app).memory.livingCatalogue().associateBy { it.id } }.getOrDefault(emptyMap())
        val decision = com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.checkById(itemId, catById, System.currentTimeMillis(), entry.title)
        if (!decision.show) return
        val baseEntryText = com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.withContext(entry.text, decision)
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        // 145/40.117 Inside quiet hours, unknown-author leave alarms stay silent unless approved with "Ring it".
        val quietSilentOnly = com.kbhatiya999.jarvis.domain.QuietHoursRule.memoryAlarmDelivery(
            inQuietHours = VoiceSnapshot.isQuietHourAt(app, System.currentTimeMillis()),
            approved = QuietHoursApprovals.isApproved(app, baseId.substringBeforeLast(':'), entry.leaveMs),
        ) == com.kbhatiya999.jarvis.domain.QuietHoursRule.MemoryAlarmDelivery.SILENT_ONLY
        val channelId = when {
            quietSilentOnly -> {
                Notices.ensureQuiet(nm)
                Notices.QUIET
            }
            forceVibrateOnly -> {
                Notices.ensureVibrateOnly(nm)
                Notices.VIBRATE_ONLY
            }
            else -> {
                Notices.ensureRinging(nm)
                Notices.RINGING
            }
        }

        val notifId = baseId.hashCode()
        val sensitive = entry.isPrivate || PrivacyPolicy.isSensitive(null, entry.title, entry.text)
        val openIntent = PendingIntent.getActivity(
            app,
            notifId * 4 + 1,
            Intent(app, MainActivity::class.java)
                .setAction(ACTION_OPEN)
                .putExtra(EXTRA_ALARM_ID, baseId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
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
        val alarmSound = if (quietSilentOnly || forceVibrateOnly) null else (
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            )
        val vibratePattern = when {
            quietSilentOnly -> null
            forceVibrateOnly -> longArrayOf(0, 600, 200, 600, 200, 600)
            else -> longArrayOf(0, 400, 200, 400, 200, 400)
        }

        val bodyText = if (isRetry) "$baseEntryText (second ring)" else baseEntryText
        val builder = NotificationCompat.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(entry.title)
            .setContentText(bodyText)
            .setContentIntent(openIntent)
            .setDeleteIntent(dismissIntent)
            .setPriority(if (quietSilentOnly) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_MAX)
            .apply { if (!quietSilentOnly) setCategory(NotificationCompat.CATEGORY_ALARM) }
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
            .setPriority(if (quietSilentOnly) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_MAX)
            .apply { if (!quietSilentOnly) setCategory(NotificationCompat.CATEGORY_ALARM) }
            .setContentIntent(openIntent)
            .setDeleteIntent(dismissIntent)
            .setAutoCancel(true)
            .build()

        builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        builder.setPublicVersion(publicVersion)

        val notification = builder.build()
        if (!quietSilentOnly && !forceVibrateOnly) {
            notification.flags = notification.flags or Notification.FLAG_INSISTENT
        }

        // Mark fired only AFTER notify() succeeds so a failed post can be retried.
        val notified = runCatching { nm.notify(notifId, notification) }
            .onFailure { JarvisLog.w("LeaveAlarms", "notify failed for $baseId", it) }
            .isSuccess
        if (!notified) return

        app.getSharedPreferences(FIRED_PREFS, Context.MODE_PRIVATE).edit().putBoolean(baseId, true).apply()
        app.getSharedPreferences(ACTIVE_PREFS, Context.MODE_PRIVATE).edit().putBoolean(baseId, true).apply()
        val pendingPayment = app.getSharedPreferences(PENDING_PAYMENT_PREFS, Context.MODE_PRIVATE)
        if (forceVibrateOnly) {
            pendingPayment.edit().putBoolean(baseId, true).apply()
        } else {
            pendingPayment.edit().remove(baseId).apply()
        }

        // Single 5-minute repeat (no more; D-126), persisted so restart keeps it.
        if (scheduleRetry) {
            val retryAt = System.currentTimeMillis() + RETRY_DELAY_MS
            if (retryAt < entry.startMs + 60_000L) {
                app.getSharedPreferences(RETRY_PREFS, Context.MODE_PRIVATE).edit().putLong(baseId, retryAt).apply()
                armOne(app, app.getSystemService(AlarmManager::class.java), retryIdOf(baseId), retryAt)
            }
        }
    }

    /** D-126: When Payment mode ends (by any path or after restart), ring unanswered leave-now alerts out loud. */
    fun afterPayment(context: Context) {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) return
        val pendingPrefs = app.getSharedPreferences(PENDING_PAYMENT_PREFS, Context.MODE_PRIVATE)
        val ids = pendingPrefs.all.keys.toList()
        if (ids.isEmpty()) return
        pendingPrefs.edit().clear().apply()
        if (!FirstPiece.on(app)) return
        for (baseId in ids) {
            post(app, baseId, isRetry = true, forceVibrateOnly = false, scheduleRetry = false)
        }
    }

    /** Called from [MainActivity] when a leave-now notification is tapped (avoids notification trampoline). */
    fun handleTap(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_OPEN) return
        val id = intent.getStringExtra(EXTRA_ALARM_ID) ?: return
        cancelRetry(context, id)
        context.getSystemService(NotificationManager::class.java)?.cancel(id.hashCode())
    }

    /** Called when the leave-now notification is tapped or swiped: stops retry and post-Payment ring. */
    fun cancelRetry(context: Context, baseId: String) {
        val app = context.applicationContext
        app.getSharedPreferences(ACTIVE_PREFS, Context.MODE_PRIVATE).edit().remove(baseId).apply()
        app.getSharedPreferences(PENDING_PAYMENT_PREFS, Context.MODE_PRIVATE).edit().remove(baseId).apply()
        app.getSharedPreferences(RETRY_PREFS, Context.MODE_PRIVATE).edit().remove(baseId).apply()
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

    private fun reportMissed(app: Context, entry: Entry, fired: android.content.SharedPreferences) {
        fired.edit().putBoolean(entry.id, true).apply()
        val itemId = entry.id.removePrefix(PREFIX).substringBeforeLast(':').takeIf { it.isNotBlank() }
        MissedReminders.show(app, entry.id, entry.title, entry.leaveMs, isPrivate = entry.isPrivate, itemId = itemId)
    }

    private fun cancelAllFor(app: Context, alarms: AlarmManager?, nm: NotificationManager?, baseId: String) {
        cancelAlarm(app, alarms, baseId)
        cancelAlarm(app, alarms, retryIdOf(baseId))
        nm?.cancel(baseId.hashCode())
        app.getSharedPreferences(ACTIVE_PREFS, Context.MODE_PRIVATE).edit().remove(baseId).apply()
        app.getSharedPreferences(PENDING_PAYMENT_PREFS, Context.MODE_PRIVATE).edit().remove(baseId).apply()
        app.getSharedPreferences(RETRY_PREFS, Context.MODE_PRIVATE).edit().remove(baseId).apply()
    }

    private fun retryIdOf(baseId: String): String = RETRY_PREFIX + baseId.removePrefix(PREFIX)

    private fun clearAll(
        context: Context,
        store: android.content.SharedPreferences,
        alarms: AlarmManager?,
        nm: NotificationManager?,
    ) {
        for (oldId in store.all.keys.toList()) {
            cancelAllFor(context, alarms, nm, oldId)
        }
        store.edit().clear().apply()
        context.getSharedPreferences(PENDING_PAYMENT_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences(RETRY_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        context.getSharedPreferences(ACTIVE_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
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

/** Handles swipe-dismiss on a leave-now notification so retry and post-Payment ring stop. */
class LeaveDismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(LeaveAlarms.EXTRA_ALARM_ID) ?: return
        LeaveAlarms.cancelRetry(context, id)
    }
}
