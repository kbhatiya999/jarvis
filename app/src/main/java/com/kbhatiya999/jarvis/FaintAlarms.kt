package com.kbhatiya999.jarvis

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.domain.Faint
import com.kbhatiya999.jarvis.domain.KeptPlan
import com.kbhatiya999.jarvis.domain.PrivacyPolicy

/**
 * 145/40.51 Standalone exact alarms for Piece A faint AND confirmed (`YES`) dates (docs/design-v2/17-first-piece.md, A6).
 * Fixed notification with NO model call, sound enabled, **Yes** (for faint) and **Wrong date** (inline reply).
 * Never silently dropped by Payment mode, never silently cancelled when missed, and still armed when notifications are off.
 */
object FaintAlarms {
    const val PREFIX = "faint:"
    const val CHANNEL = "jarvis_faint"
    const val ACTION_YES = "com.kbhatiya999.jarvis.action.FAINT_YES"
    const val ACTION_WRONG_DATE = "com.kbhatiya999.jarvis.action.FAINT_WRONG_DATE"
    const val EXTRA_FAINT_ID = "faint_id"
    const val KEY_NEW_DATE = "new_date"
    private const val MISSED_PREFS = "jarvis_faint_missed"

    sealed class ArmResult {
        data object Exact : ArmResult()
        data object Inexact : ArmResult()
        data class Failed(val reason: String) : ArmResult()
    }

    /** Plain-English warning when alarms/notifications cannot ring reliably on this phone, or null if OK. */
    fun armWarning(context: Context): String? {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm == null || !nm.areNotificationsEnabled()) {
            return "Notifications are off — dates cannot alert you until allowed."
        }
        val ch = nm.getNotificationChannel(CHANNEL)
        if (ch != null && ch.importance == NotificationManager.IMPORTANCE_NONE) {
            return "The reminder notification channel is muted — dates cannot alert you."
        }
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (alarms == null) {
            return "Alarm service unavailable — dates cannot ring."
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) {
            return "Exact alarms are not allowed — dates may ring late."
        }
        return null
    }

    /** Syncs OS alarms for both `FAINT` and `YES` items; posts overdue alerts instead of silently dropping missed times. */
    fun sync(context: Context) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val items = PhoneFaint.list(app)
        val alarms = app.getSystemService(AlarmManager::class.java)
        val nm = app.getSystemService(NotificationManager::class.java)
        val missedPrefs = app.getSharedPreferences(MISSED_PREFS, Context.MODE_PRIVATE)
        val notifOff = nm == null || !nm.areNotificationsEnabled()
        val channelOff = nm?.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        val errors = HashMap<String, String?>()

        for (item in items) {
            if (KeptPlan.isCoachedSource(item.source)) continue // W33/W46: managed via GeminiCoachAlarms.
            val alarmId = PREFIX + item.id
            val at = item.dateMs
            val active = item.state == Faint.State.FAINT || item.state == Faint.State.YES
            if (!active || at == null) {
                cancel(app, alarms, alarmId)
                missedPrefs.edit().remove(item.id).apply()
                errors[item.id] = null
                continue
            }
            if (at <= now) {
                // Missed time: never silently cancel; post once per scheduled timestamp as overdue.
                cancel(app, alarms, alarmId)
                if (missedPrefs.getLong(item.id, -1L) != at) {
                    missedPrefs.edit().putLong(item.id, at).apply()
                    fire(app, alarmId, overdue = true)
                }
                errors[item.id] = when {
                    notifOff -> "Missed while notifications were off"
                    channelOff -> "Missed while reminder channel was muted"
                    else -> "Overdue — time passed"
                }
                continue
            }
            // Still arm the OS alarm even if notifications/channel are currently off so it rings once re-enabled.
            val armRes = armOne(app, alarms, alarmId, at)
            // 145/40.117 Unknown-author dated items inside quiet hours ask silently earlier in the day.
            if (VoiceSnapshot.isQuietHourAt(app, at)) {
                QuietHoursApprovals.scheduleOrWarnNow(
                    context = app,
                    itemId = PREFIX + item.id,
                    atMs = at,
                    title = item.words,
                    isPrivate = item.keepHere || PrivacyPolicy.isSensitive(null, item.words),
                )
            }
            errors[item.id] = when {
                notifOff -> "Notifications are off — alarm armed but cannot alert"
                channelOff -> "Reminder channel is muted — alarm armed but cannot alert"
                armRes is ArmResult.Exact -> null
                armRes is ArmResult.Inexact -> "Exact alarm not allowed; may ring late"
                armRes is ArmResult.Failed -> armRes.reason
                else -> null
            }
        }
        PhoneFaint.setArmErrors(app, errors)
    }

    /** Called by [AgentRearmReceiver] after reboot, app update, or clock/time-zone change. */
    fun rearm(context: Context) {
        runCatching { sync(context.applicationContext) }
            .onFailure { JarvisLog.w("FaintAlarms", "rearm failed", it) }
    }

    /** Fires a fixed, no-model notification for a faint or confirmed dated item (never blocked by Payment mode). */
    fun fire(context: Context, alarmId: String, overdue: Boolean = false) {
        val app = context.applicationContext
        val faintId = alarmId.removePrefix(PREFIX)
        val item = PhoneFaint.list(app).firstOrNull { it.id == faintId } ?: return
        val active = item.state == Faint.State.FAINT || item.state == Faint.State.YES
        if (!active) return

        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        // 145/40.117 Inside quiet hours, faint items stay silent unless the person tapped "Ring it".
        val itemAtMs = item.dateMs ?: 0L
        val quietApproved = itemAtMs > 0L && QuietHoursApprovals.isApproved(app, PREFIX + item.id, itemAtMs)
        val quietSilentOnly = com.kbhatiya999.jarvis.domain.QuietHoursRule.memoryAlarmDelivery(
            inQuietHours = VoiceSnapshot.isQuietHourAt(app, System.currentTimeMillis()),
            approved = quietApproved,
        ) == com.kbhatiya999.jarvis.domain.QuietHoursRule.MemoryAlarmDelivery.SILENT_ONLY
        val targetChannel = if (quietSilentOnly) Notices.QUIET else CHANNEL
        if (quietSilentOnly) Notices.ensureQuiet(nm) else ensureChannel(nm)

        val isConfirmed = item.state == Faint.State.YES
        val notifId = alarmId.hashCode()
        val sensitive = item.keepHere || PrivacyPolicy.isSensitive(null, item.words)
        val body = buildList {
            if (overdue) add("Overdue")
            item.dateLabel?.let { add(it) }
            if (!isConfirmed) add("Not confirmed")
        }.joinToString(" · ").ifEmpty { if (isConfirmed) "Reminder" else "Not confirmed" }

        val openIntent = PendingIntent.getActivity(
            app,
            notifId,
            Intent(app, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val yesAction = if (!isConfirmed) buildYesAction(app, item.id, notifId) else null
        val wrongDateAction = buildWrongDateAction(app, item.id, notifId)

        val builder = NotificationCompat.Builder(app, targetChannel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(item.words)
            .setContentText(body)
            .setContentIntent(openIntent)
            .setPriority(if (quietSilentOnly) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .apply {
                if (quietSilentOnly) {
                    setSound(null)
                    setVibrate(null)
                } else {
                    setCategory(NotificationCompat.CATEGORY_ALARM)
                    setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
                    setVibrate(longArrayOf(0, 250, 120, 250))
                }
            }

        val ordinaryLockedTitle = when {
            overdue && isConfirmed -> "Overdue reminder"
            overdue -> "Overdue reminder, not confirmed"
            isConfirmed -> "Reminder"
            else -> "Reminder, not confirmed"
        }
        val sensitiveLockedTitle = when {
            overdue && isConfirmed -> "Overdue important reminder"
            overdue -> "Overdue important reminder, not confirmed"
            isConfirmed -> "Important reminder"
            else -> "Important reminder, not confirmed"
        }
        val preview = PrivacyPolicy.lockScreenPreview(
            sensitive = sensitive,
            ordinaryTitle = ordinaryLockedTitle,
            ordinaryText = "Unlock to view or fix date",
        )
        val lockedTitle = if (preview.sensitive) sensitiveLockedTitle else preview.title
        val lockedActions = buildList {
            if (!preview.sensitive && yesAction != null) add(yesAction)
            add(wrongDateAction)
        }
        val publicVersion = NotificationCompat.Builder(app, targetChannel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(lockedTitle)
            .setContentText("Unlock to view or fix date")
            .setSubText(if (preview.sensitive) "Important" else null)
            .setPriority(if (quietSilentOnly) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .apply { if (!quietSilentOnly) setCategory(NotificationCompat.CATEGORY_ALARM) }
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .apply { lockedActions.forEach { addAction(it) } }
            .build()

        yesAction?.let { builder.addAction(it) }
        builder.addAction(wrongDateAction)
        builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        builder.setPublicVersion(publicVersion)

        runCatching { nm.notify(notifId, builder.build()) }
            .onFailure { JarvisLog.w("FaintAlarms", "notify failed for $faintId", it) }
    }

    /** Small fixed feedback when a typed notification reply is unreadable or in the past, with a tap target to open the app. */
    fun notifyUnreadableDate(context: Context, faintId: String) {
        val app = context.applicationContext
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        val inQuiet = VoiceSnapshot.isQuietHourAt(app, System.currentTimeMillis())
        val targetChannel = if (inQuiet) Notices.QUIET else CHANNEL
        if (inQuiet) Notices.ensureQuiet(nm) else ensureChannel(nm)
        val notifId = (PREFIX + faintId + ":retry").hashCode()
        val openIntent = PendingIntent.getActivity(
            app,
            notifId,
            Intent(app, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(app, targetChannel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Could not use that date")
            .setContentText("Type a future date or tap to open Note.")
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .setPriority(if (inQuiet) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT)
            .apply { if (inQuiet) { setSound(null); setVibrate(null) } }
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        runCatching { nm.notify(notifId, builder.build()) }
    }

    private fun armOne(context: Context, alarms: AlarmManager?, alarmId: String, atMs: Long): ArmResult {
        if (alarms == null) return ArmResult.Failed("Alarm service unavailable")
        val pi = alarmPendingIntent(context, alarmId)
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
                ArmResult.Exact
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
                ArmResult.Inexact
            }
        } catch (e: SecurityException) {
            JarvisLog.w("FaintAlarms", "security exception arming $alarmId", e)
            ArmResult.Failed("Alarm permission blocked")
        } catch (e: Exception) {
            JarvisLog.w("FaintAlarms", "failed arming $alarmId", e)
            ArmResult.Failed("Could not arm alarm")
        }
    }

    private fun cancel(context: Context, alarms: AlarmManager?, alarmId: String) {
        alarms?.cancel(alarmPendingIntent(context, alarmId))
    }

    private fun alarmPendingIntent(context: Context, id: String): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, AgentAlarmReceiver::class.java).setData(Uri.parse("jarvis-alarm:" + Uri.encode(id))),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun buildYesAction(context: Context, faintId: String, notifId: Int): NotificationCompat.Action {
        val intent = Intent(context, ReminderActionReceiver::class.java)
            .setAction(ACTION_YES)
            .putExtra(EXTRA_FAINT_ID, faintId)
            .putExtra(ReminderActions.EXTRA_NOTIFICATION_ID, notifId)
        val pi = PendingIntent.getBroadcast(
            context,
            notifId * 4 + 1,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(0, "Yes", pi)
            .setShowsUserInterface(false)
            .build()
    }

    private fun buildWrongDateAction(context: Context, faintId: String, notifId: Int): NotificationCompat.Action {
        val remoteInput = RemoteInput.Builder(KEY_NEW_DATE)
            .setLabel("Type new date (e.g. Friday 5pm)")
            .build()
        val intent = Intent(context, ReminderActionReceiver::class.java)
            .setAction(ACTION_WRONG_DATE)
            .putExtra(EXTRA_FAINT_ID, faintId)
            .putExtra(ReminderActions.EXTRA_NOTIFICATION_ID, notifId)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pi = PendingIntent.getBroadcast(context, notifId * 4 + 2, intent, flags)
        return NotificationCompat.Action.Builder(0, "Wrong date", pi)
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL) != null) return
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val ch = NotificationChannel(CHANNEL, "Faint dates (unconfirmed)", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Fixed, no-model reminders for dates kept on this phone."
            setSound(soundUri, attrs)
            enableVibration(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        nm.createNotificationChannel(ch)
    }
}
