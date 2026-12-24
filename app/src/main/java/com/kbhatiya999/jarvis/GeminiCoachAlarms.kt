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
 * - Moves scheduled times out of quiet hours (`VoiceSnapshot.nextQuietEndMs`).
 * - Returns an honest error string when notifications are off, the channel is muted, or AlarmManager fails.
 * - Reschedules once when skipped due to quiet hours, silence, or Payment mode so nothing is silently lost.
 * - Marks `preNudgeSent` / `postAskSent` independently of home-card dismissal/answer so tapping or swiping
 *   the notification never loses the question.
 * - Zero model calls.
 */
object GeminiCoachAlarms {
    const val PREFIX_PRE = "gcoach:pre:"
    const val PREFIX_POST = "gcoach:post:"
    const val CHANNEL = "jarvis_gemini_coach"
    const val ACTION_YES = "com.kbhatiya999.jarvis.action.GCOACH_YES"
    const val ACTION_NOT_YET = "com.kbhatiya999.jarvis.action.GCOACH_NOT_YET"
    const val EXTRA_ITEM_ID = "gcoach_id"

    private const val PAYMENT_RETRY_MS = 15 * 60_000L

    /** Arms pending coaching alarms for [item]. Returns an honest warning/error string, or null if OK. */
    fun arm(context: Context, item: GeminiTalk.CoachItem): String? {
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java)
            ?: return "Alarm service is unavailable on this phone."
        val nm = app.getSystemService(NotificationManager::class.java)
        val now = System.currentTimeMillis()
        cancel(app, item.id)
        if (item.remindersUndone || item.answer != null || item.needsConfirm) return null
        val due = item.dueMs ?: return null

        val notifWarning = when {
            nm == null || !nm.areNotificationsEnabled() ->
                "Notifications are off — reminders are scheduled but cannot alert you until allowed."
            nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE ->
                "Project follow-up notifications are muted — reminders cannot alert you."
            else -> null
        }

        var scheduleError: String? = null
        val preAt = item.preNudgeAtMs
        if (!item.preNudgeSent && !item.preNudgeDismissed && preAt != null && preAt > now) {
            val safePre = VoiceSnapshot.nextQuietEndMs(app, preAt)
            if (safePre < due) {
                val res = scheduleOne(app, alarms, PREFIX_PRE + item.id, safePre)
                if (res != null) scheduleError = res
            }
        }
        val postAt = item.postAskAtMs
        if (!item.postAskSent && postAt != null && postAt > now) {
            val safePost = VoiceSnapshot.nextQuietEndMs(app, postAt)
            val res = scheduleOne(app, alarms, PREFIX_POST + item.id, safePost)
            if (res != null) scheduleError = scheduleError ?: res
        }

        val finalError = scheduleError ?: notifWarning
        if (item.armError != finalError) {
            GeminiTalkStore.updateCoachItem(app, item.id) { it.copy(armError = finalError) }
        }
        return finalError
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
        val paymentOn = AndroidPlatform.paymentOn(app)
        val silenced = QuietMode.on(app)
        val quietHours = VoiceSnapshot.isQuietHourAt(app, now)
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
            paymentMode = paymentOn,
            silenced = silenced,
            quietHours = quietHours,
        )
        val checked = item.copy(contained = contained)
        if (!GeminiTalk.canFireAlarm(checked, ctx, isAfter = isAfter)) {
            // Fix #6: when skipped for quiet hours, silence, or Payment mode, reschedule so the alert is not silently lost.
            if (item.answer == null && !item.remindersUndone && !item.needsConfirm && !contained) {
                val retryAt = when {
                    paymentOn -> now + PAYMENT_RETRY_MS
                    silenced -> (AndroidPlatform.jarvis(app).memory.settings.quietUntil + 60_000L).coerceAtLeast(now + 60_000L)
                    quietHours -> VoiceSnapshot.nextQuietEndMs(app, now + 60_000L)
                    else -> null
                }
                val due = item.dueMs
                if (retryAt != null && due != null && (isAfter || retryAt < due)) {
                    val alarms = app.getSystemService(AlarmManager::class.java)
                    if (alarms != null) {
                        val safeRetry = VoiceSnapshot.nextQuietEndMs(app, retryAt)
                        if (isAfter || safeRetry < due) {
                            scheduleOne(app, alarms, alarmId, safeRetry)
                        }
                    }
                }
            }
            JarvisLog.i("GeminiCoachAlarms", "deferred $alarmId due to quiet/payment/containment/already sent")
            return
        }

        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.areNotificationsEnabled()) {
            GeminiTalkStore.updateCoachItem(app, item.id) {
                it.copy(armError = "Notifications were off when this reminder was due.")
            }
            return
        }
        ensureChannel(nm)
        if (nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
            GeminiTalkStore.updateCoachItem(app, item.id) {
                it.copy(armError = "Project follow-up notifications are muted.")
            }
            return
        }

        // Fix #8: mark notification sent (so the OS alarm never fires twice), leaving preNudgeDismissed/answer untouched
        // so tapping or swiping the notification never loses the home card question.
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

    /** Returns null on success or a plain error message on failure. */
    private fun scheduleOne(context: Context, alarms: AlarmManager, alarmId: String, atMs: Long): String? {
        val pi = alarmIntent(context, alarmId)
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            }
            null
        } catch (e: Exception) {
            JarvisLog.w("GeminiCoachAlarms", "schedule failed for $alarmId", e)
            "Could not schedule the reminder on this phone."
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
