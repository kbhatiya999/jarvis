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
import com.kbhatiya999.jarvis.domain.PrivacyPolicy

/**
 * 145/40.51 Standalone exact alarms for Piece A faint dates (docs/design-v2/17-first-piece.md, A6).
 * Fixed notification with NO model call, sound enabled, **Yes** and **Wrong date** (inline reply).
 * Never silently dropped by Payment mode: routed before the Payment-mode block in [AgentAlarmReceiver].
 */
object FaintAlarms {
    const val PREFIX = "faint:"
    const val CHANNEL = "jarvis_faint"
    const val ACTION_YES = "com.kbhatiya999.jarvis.action.FAINT_YES"
    const val ACTION_WRONG_DATE = "com.kbhatiya999.jarvis.action.FAINT_WRONG_DATE"
    const val EXTRA_FAINT_ID = "faint_id"
    const val KEY_NEW_DATE = "new_date"

    sealed class ArmResult {
        data object Exact : ArmResult()
        data object Inexact : ArmResult()
        data class Failed(val reason: String) : ArmResult()
    }

    /** Plain-English warning when alarms cannot be armed reliably on this phone, or null if OK. */
    fun armWarning(context: Context): String? {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm != null && !nm.areNotificationsEnabled()) {
            return "Notifications are off — faint dates cannot alert you."
        }
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (alarms == null) {
            return "Alarm service unavailable — faint dates cannot ring."
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarms.canScheduleExactAlarms()) {
            return "Exact alarms are not allowed — faint dates may ring late."
        }
        return null
    }

    /** Syncs OS alarms with all faint items in [PhoneFaint]. */
    fun sync(context: Context) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        val items = PhoneFaint.list(app)
        val alarms = app.getSystemService(AlarmManager::class.java)
        val nm = app.getSystemService(NotificationManager::class.java)
        val notifOff = nm != null && !nm.areNotificationsEnabled()
        val errors = HashMap<String, String?>()

        for (item in items) {
            val alarmId = PREFIX + item.id
            val at = item.dateMs
            if (item.state != Faint.State.FAINT || at == null || at <= now) {
                cancel(app, alarms, alarmId)
                errors[item.id] = null
                continue
            }
            if (notifOff) {
                cancel(app, alarms, alarmId)
                errors[item.id] = "Notifications are off"
                continue
            }
            when (val res = armOne(app, alarms, alarmId, at)) {
                ArmResult.Exact -> errors[item.id] = null
                ArmResult.Inexact -> errors[item.id] = "Exact alarm not allowed; may ring late"
                is ArmResult.Failed -> errors[item.id] = res.reason
            }
        }
        PhoneFaint.setArmErrors(app, errors)
    }

    /** Called by [AgentRearmReceiver] after reboot, app update, or clock/time-zone change. */
    fun rearm(context: Context) {
        runCatching { sync(context.applicationContext) }
            .onFailure { JarvisLog.w("FaintAlarms", "rearm failed", it) }
    }

    /** Fires a fixed, no-model notification for a faint dated item (never blocked by Payment mode). */
    fun fire(context: Context, alarmId: String) {
        val app = context.applicationContext
        val faintId = alarmId.removePrefix(PREFIX)
        val item = PhoneFaint.list(app).firstOrNull { it.id == faintId } ?: return
        if (item.state != Faint.State.FAINT) return

        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(nm)

        val notifId = alarmId.hashCode()
        val sensitive = item.keepHere || PrivacyPolicy.isSensitive(null, item.words)
        val body = listOfNotNull(item.dateLabel, "Not confirmed").joinToString(" · ")
        val openIntent = PendingIntent.getActivity(
            app,
            notifId,
            Intent(app, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val yesAction = buildYesAction(app, item.id, notifId)
        val wrongDateAction = buildWrongDateAction(app, item.id, notifId)

        val builder = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(item.words)
            .setContentText(body)
            .setContentIntent(openIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
            .setVibrate(longArrayOf(0, 250, 120, 250))
            .setAutoCancel(true)

        // Reuse LockScreenNotifications pattern, but locked title always says "not confirmed".
        val preview = PrivacyPolicy.lockScreenPreview(
            sensitive = sensitive,
            ordinaryTitle = "Reminder, not confirmed",
            ordinaryText = "Unlock to confirm or fix date",
        )
        val lockedTitle = if (preview.sensitive) "Important reminder, not confirmed" else preview.title
        val lockedActions = if (preview.sensitive) listOf(wrongDateAction) else listOf(yesAction, wrongDateAction)
        val publicVersion = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(lockedTitle)
            .setContentText("Unlock to confirm or fix date")
            .setSubText(if (preview.sensitive) "Important" else null)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .apply { lockedActions.forEach { addAction(it) } }
            .build()

        builder.addAction(yesAction)
        builder.addAction(wrongDateAction)
        builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        builder.setPublicVersion(publicVersion)

        runCatching { nm.notify(notifId, builder.build()) }
            .onFailure { JarvisLog.w("FaintAlarms", "notify failed for $faintId", it) }
    }

    /** Small fixed feedback when a typed notification reply could not be read as a date. */
    fun notifyUnreadableDate(context: Context, faintId: String) {
        val app = context.applicationContext
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(nm)
        val notifId = (PREFIX + faintId + ":retry").hashCode()
        val builder = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Could not read that date")
            .setContentText("Open Note to fix it.")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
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
        // RemoteInput requires FLAG_MUTABLE on Android 12+.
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
            description = "Fixed, no-model reminders for dates not yet confirmed."
            setSound(soundUri, attrs)
            enableVibration(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        nm.createNotificationChannel(ch)
    }
}
