package com.kbhatiya999.jarvis

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.memory.local.ContainmentGate
import com.kbhatiya999.jarvis.domain.GeminiTalk

/**
 * W33: Exact alarms for coaching on dated items kept from or arrived via Gemini hand-offs.
 *
 * Rules live in [GeminiTalk] (`:domain`):
 * - At most ONE pre-nudge before the date (with one next step) and ONE "Did it happen?" question after.
 * - Respects Payment mode, quiet/silence (`QuietMode`), quiet hours (`VoiceSnapshot.isQuietHourAt`),
 *   put-off/closed containment (`ContainmentGate`), and lock-screen privacy (`LockScreenNotifications`).
 * - Every alarm set is announced explicitly in the UI with a one-tap Undo button.
 * - Zero model calls.
 */
object GeminiCoachAlarms {
    const val PREFIX_PRE = "gcoach:pre:"
    const val PREFIX_POST = "gcoach:post:"
    const val CHANNEL = "jarvis_gemini_coach"
    const val ACTION_YES = "com.kbhatiya999.jarvis.action.GCOACH_YES"
    const val ACTION_NOT_YET = "com.kbhatiya999.jarvis.action.GCOACH_NOT_YET"
    const val EXTRA_ITEM_ID = "gcoach_id"

    fun arm(context: Context, item: GeminiTalk.CoachItem) {
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        val now = System.currentTimeMillis()
        cancel(app, item.id)
        if (item.remindersUndone || item.answer != null || item.dueMs == null) return

        val preAt = item.preNudgeAtMs
        if (!item.preNudgeSent && preAt != null && preAt > now) {
            scheduleOne(app, alarms, PREFIX_PRE + item.id, preAt)
        }
        val postAt = item.postAskAtMs
        if (!item.postAskSent && postAt != null && postAt > now) {
            scheduleOne(app, alarms, PREFIX_POST + item.id, postAt)
        }
    }

    fun cancel(context: Context, itemId: String) {
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        alarms.cancel(alarmIntent(app, PREFIX_PRE + itemId))
        alarms.cancel(alarmIntent(app, PREFIX_POST + itemId))
    }

    /** Re-arms pending coaching alarms after reboot, app update, or clock change. */
    fun rearm(context: Context) {
        val app = context.applicationContext
        runCatching {
            GeminiTalkStore.coachItems(app).forEach { arm(app, it) }
        }.onFailure {
            JarvisLog.w("GeminiCoachAlarms", "rearm failed", it)
        }
    }

    fun fire(context: Context, alarmId: String) {
        val app = context.applicationContext
        val isAfter = alarmId.startsWith(PREFIX_POST)
        val itemId = when {
            isAfter -> alarmId.removePrefix(PREFIX_POST)
            alarmId.startsWith(PREFIX_PRE) -> alarmId.removePrefix(PREFIX_PRE)
            else -> return
        }
        val item = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId } ?: return
        val now = System.currentTimeMillis()
        val contained = if (!item.aboutId.isNullOrBlank()) {
            val catById = runCatching {
                AndroidPlatform.jarvis(app).memory.livingCatalogue().associateBy { it.id }
            }.getOrDefault(emptyMap())
            !ContainmentGate.checkById(item.aboutId, catById, now, item.title).show
        } else {
            false
        }
        val ctx = GeminiTalk.CoachContext(
            nowMs = now,
            paymentMode = AndroidPlatform.paymentOn(app),
            silenced = QuietMode.on(app),
            quietHours = VoiceSnapshot.isQuietHourAt(app, now),
        )
        val checked = item.copy(contained = contained)
        if (!GeminiTalk.canFireAlarm(checked, ctx, isAfter = isAfter)) {
            JarvisLog.i("GeminiCoachAlarms", "skipped $alarmId due to quiet/payment/containment/already sent")
            return
        }

        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.areNotificationsEnabled()) return
        ensureChannel(nm)

        // Mark sent before notifying so the same item can never pester twice.
        if (isAfter) {
            GeminiTalkStore.markPostAskSent(app, item.id)
        } else {
            GeminiTalkStore.markPreNudgeSent(app, item.id)
        }

        val notifId = alarmId.hashCode()
        val openIntent = PendingIntent.getActivity(
            app,
            notifId,
            Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val preview = GeminiTalk.lockScreenPreview(item, isAfter = isAfter)
        val title = if (isAfter) "Did it happen?" else "Coming up"
        val body = if (isAfter) {
            item.title
        } else {
            val step = item.nextStep?.takeIf { it.isNotBlank() } ?: GeminiTalk.extractNextStep(item.title, item.title)
            "${item.title}\nNext step: $step"
        }

        val actions = if (isAfter) {
            listOf(
                action(app, item.id, notifId, ACTION_YES, "Yes", offset = 1),
                action(app, item.id, notifId, ACTION_NOT_YET, "Not yet", offset = 2),
            )
        } else {
            emptyList()
        }

        val builder = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openIntent)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .apply { actions.forEach { addAction(it) } }

        val publicVersion = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(preview.title)
            .setContentText(preview.text)
            .setSubText(if (preview.sensitive) "Important" else null)
            .setPriority(if (preview.sensitive) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(if (preview.sensitive) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(openIntent)
            .setAutoCancel(true)
            .apply { if (!preview.sensitive) actions.forEach { addAction(it) } }
            .build()

        builder
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
        if (preview.sensitive) {
            builder.setPriority(NotificationCompat.PRIORITY_HIGH)
        }

        runCatching { nm.notify(notifId, builder.build()) }
            .onFailure { JarvisLog.w("GeminiCoachAlarms", "notify failed for $itemId", it) }
    }

    private fun action(
        context: Context,
        itemId: String,
        notifId: Int,
        actionName: String,
        label: String,
        offset: Int,
    ): NotificationCompat.Action {
        val intent = Intent(context, ReminderActionReceiver::class.java)
            .setAction(actionName)
            .putExtra(EXTRA_ITEM_ID, itemId)
            .putExtra(ReminderActions.EXTRA_NOTIFICATION_ID, notifId)
        val pi = PendingIntent.getBroadcast(
            context,
            notifId * 4 + offset,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(0, label, pi)
            .setShowsUserInterface(false)
            .build()
    }

    private fun scheduleOne(context: Context, alarms: AlarmManager, alarmId: String, atMs: Long) {
        val pi = alarmIntent(context, alarmId)
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            }
        }.onFailure {
            JarvisLog.w("GeminiCoachAlarms", "schedule failed for $alarmId", it)
        }
    }

    private fun alarmIntent(context: Context, alarmId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, AgentAlarmReceiver::class.java)
                .setData(Uri.parse("jarvis-alarm:" + Uri.encode(alarmId))),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Project follow-ups", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "One heads-up before and one check-in after dated items taken to Gemini."
            },
        )
    }
}
