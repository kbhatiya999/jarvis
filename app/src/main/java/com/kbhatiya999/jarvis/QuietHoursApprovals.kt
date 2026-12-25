package com.kbhatiya999.jarvis

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import com.kbhatiya999.jarvis.domain.QuietHoursRule
import java.time.Instant
import java.time.ZoneId

/**
 * 145/40.117 Phone-only store and silent-prompt scheduler for unknown-author memory items
 * (`CalendarAlarms`, `FaintAlarms`, `LeaveAlarms`) whose scheduled time falls inside quiet hours.
 *
 * Keys approvals and warned markers by `(itemId, atMs)` so moving an item asks again.
 */
object QuietHoursApprovals {
    const val PREFIX_WARN = "qh-warn:"
    const val ACTION_RING_IT = "com.kbhatiya999.jarvis.action.QUIET_HOURS_RING_IT"
    const val EXTRA_ITEM_ID = "qh_item_id"
    const val EXTRA_AT_MS = "qh_at_ms"

    private const val PREFS = "jarvis_quiet_hours_approvals"
    private const val APPROVED_PREFIX = "ok:"
    private const val WARNED_PREFIX = "warned:"
    private const val PAYLOAD_PREFIX = "data:"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isDndOn(context: Context): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
    }

    /** Plain note shown where the person picks a time inside quiet hours (null outside quiet hours). */
    fun pickedTimeNote(context: Context, atMs: Long): String? =
        QuietHoursRule.pickedTimeNote(
            inQuietHours = VoiceSnapshot.isQuietHourAt(context, atMs),
            dndOn = isDndOn(context),
        )

    fun isApproved(context: Context, itemId: String, atMs: Long): Boolean =
        prefs(context).getBoolean(APPROVED_PREFIX + QuietHoursRule.approvalKey(itemId, atMs), false)

    fun hasWarned(context: Context, itemId: String, atMs: Long): Boolean =
        prefs(context).getBoolean(WARNED_PREFIX + QuietHoursRule.approvalKey(itemId, atMs), false)

    fun approve(context: Context, itemId: String, atMs: Long, notifId: Int = 0) {
        val app = context.applicationContext
        val key = QuietHoursRule.approvalKey(itemId, atMs)
        prefs(app).edit().putBoolean(APPROVED_PREFIX + key, true).apply()
        if (notifId != 0) {
            app.getSystemService(NotificationManager::class.java)?.cancel(notifId)
        }
        JarvisLog.i("QuietHours", "approved ring in quiet hours for $itemId")
    }

    private fun markWarned(context: Context, key: String) {
        prefs(context).edit().putBoolean(WARNED_PREFIX + key, true).apply()
    }

    /**
     * Picks a non-quiet hour earlier in the day before [itemAtMs].
     * If no future non-quiet slot remains before [itemAtMs] (item appeared too late or inside quiet hours),
     * returns [nowMs] so the silent question posts immediately.
     */
    fun earlierWarnTimeMs(context: Context, nowMs: Long, itemAtMs: Long): Long {
        if (itemAtMs <= nowMs) return nowMs
        val zone = ZoneId.systemDefault()
        val itemZdt = Instant.ofEpochMilli(itemAtMs).atZone(zone)
        var cursor = itemZdt.withMinute(0).withSecond(0).withNano(0)
        // Walk backward up to 24 h to find the latest non-quiet hour strictly before itemAtMs.
        repeat(24) {
            cursor = cursor.minusHours(1)
            val ms = cursor.toInstant().toEpochMilli()
            if (ms <= nowMs) return nowMs
            if (!VoiceSnapshot.isQuietHourAt(context, ms)) {
                return ms
            }
        }
        return nowMs
    }

    /**
     * Schedules one silent earlier-in-the-day prompt for an unknown-author item inside quiet hours,
     * or posts it immediately and silently when too late to warn earlier.
     */
    fun scheduleOrWarnNow(
        context: Context,
        itemId: String,
        atMs: Long,
        title: String,
        isPrivate: Boolean,
    ) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        if (atMs <= now) return
        if (!VoiceSnapshot.isQuietHourAt(app, atMs)) return
        if (isApproved(app, itemId, atMs) || hasWarned(app, itemId, atMs)) return

        val key = QuietHoursRule.approvalKey(itemId, atMs)
        val safeTitle = title.replace('\n', ' ')
        prefs(app).edit()
            .putString(PAYLOAD_PREFIX + key, "$atMs\n$itemId\n$safeTitle\n${if (isPrivate) "1" else "0"}")
            .apply()

        val warnAt = earlierWarnTimeMs(app, now, atMs)
        if (QuietHoursRule.shouldWarnNow(now, atMs, warnAt, alreadyWarned = false, alreadyApproved = false)) {
            postWarn(app, key, itemId, atMs, safeTitle, isPrivate)
        } else {
            runCatching { AlarmScheduler(app).schedule(PREFIX_WARN + key, warnAt, "") }
                .onFailure { JarvisLog.w("QuietHours", "failed scheduling warn for $itemId", it) }
        }
    }

    /** After reboot, app update, or clock/zone change, reschedule pending silent prompts. */
    fun rearm(context: Context) {
        val app = context.applicationContext
        val p = prefs(app)
        val now = System.currentTimeMillis()
        val edit = p.edit()
        for ((prefKey, value) in p.all) {
            if (!prefKey.startsWith(PAYLOAD_PREFIX)) continue
            val key = prefKey.removePrefix(PAYLOAD_PREFIX)
            val raw = value as? String ?: continue
            val parts = raw.split('\n', limit = 4)
            if (parts.size < 3) { edit.remove(prefKey); continue }
            val atMs = parts[0].toLongOrNull() ?: run { edit.remove(prefKey); continue }
            val itemId = parts[1]
            val title = parts[2]
            val isPrivate = if (parts.size >= 4) parts[3] != "0" else true
            if (atMs <= now) {
                edit.remove(prefKey)
                edit.remove(APPROVED_PREFIX + key)
                edit.remove(WARNED_PREFIX + key)
                continue
            }
            if (isApproved(app, itemId, atMs) || hasWarned(app, itemId, atMs)) continue
            if (!VoiceSnapshot.isQuietHourAt(app, atMs)) continue
            val warnAt = earlierWarnTimeMs(app, now, atMs)
            if (QuietHoursRule.shouldWarnNow(now, atMs, warnAt, alreadyWarned = false, alreadyApproved = false)) {
                postWarn(app, key, itemId, atMs, title, isPrivate)
            } else {
                runCatching { AlarmScheduler(app).schedule(PREFIX_WARN + key, warnAt, "") }
                    .onFailure { JarvisLog.w("QuietHours", "failed rearming warn for $itemId", it) }
            }
        }
        edit.apply()
    }

    /** Alarm callback when the earlier-in-the-day prompt time arrives. */
    fun fireWarn(context: Context, alarmId: String) {
        val app = context.applicationContext
        val key = alarmId.removePrefix(PREFIX_WARN)
        val raw = prefs(app).getString(PAYLOAD_PREFIX + key, null) ?: return
        val parts = raw.split('\n', limit = 4)
        if (parts.size < 3) return
        val atMs = parts[0].toLongOrNull() ?: return
        val itemId = parts[1]
        val title = parts[2]
        val isPrivate = if (parts.size >= 4) parts[3] != "0" else true
        val now = System.currentTimeMillis()
        if (isApproved(app, itemId, atMs) || hasWarned(app, itemId, atMs) || atMs <= now) return
        if (!VoiceSnapshot.isQuietHourAt(app, atMs)) return
        postWarn(app, key, itemId, atMs, title, isPrivate)
    }

    private fun postWarn(
        app: Context,
        key: String,
        itemId: String,
        atMs: Long,
        title: String,
        isPrivate: Boolean,
    ) {
        markWarned(app, key)
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        Notices.ensureQuiet(nm)
        val notifId = (PREFIX_WARN + key).hashCode()
        val sensitive = isPrivate || PrivacyPolicy.isSensitive(null, title)
        val open = PendingIntent.getActivity(
            app,
            notifId,
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val ringIntent = Intent(app, ReminderActionReceiver::class.java)
            .setAction(ACTION_RING_IT)
            .putExtra(EXTRA_ITEM_ID, itemId)
            .putExtra(EXTRA_AT_MS, atMs)
            .putExtra(ReminderActions.EXTRA_NOTIFICATION_ID, notifId)
        val ringPi = PendingIntent.getBroadcast(
            app,
            notifId * 2 + 1,
            ringIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val ringAction = NotificationCompat.Action.Builder(0, QuietHoursRule.RING_IT_ACTION, ringPi)
            .setShowsUserInterface(false)
            .build()

        val builder = NotificationCompat.Builder(app, Notices.QUIET)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(QuietHoursRule.askPromptTitle(title))
            .setContentText("Scheduled for ${PhoneClock.describe(atMs)}. Without a yes it stays silent.")
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSound(null)
            .setVibrate(null)
            .setAutoCancel(true)
            .addAction(ringAction)

        LockScreenNotifications.apply(app, builder, Notices.QUIET, sensitive, actions = listOf(ringAction))
        runCatching { nm.notify(notifId, builder.build()) }
            .onFailure { JarvisLog.w("QuietHours", "failed posting quiet-hours prompt for $itemId", it) }
    }
}
