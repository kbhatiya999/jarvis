package com.kbhatiya999.jarvis

import android.app.AlarmManager
import android.app.Notification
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
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.memory.local.ContainmentGate
import com.kbhatiya999.jarvis.domain.GeminiTalk
import com.kbhatiya999.jarvis.domain.KeptPlan

/**
 * W33 + W44 + W46 + W55: Exact alarms for single reminders on plans and items kept on this phone or from Gemini.
 *
 * Rules live in [GeminiTalk] and [KeptPlan] (`:domain`):
 * - At most ONE reminder per item (never schedules a second post-due alarm).
 * - Only armed after the person chose or saw the time stated before it was set.
 * - Plan reminders use [PLAN_CHANNEL] (`"Plan reminders"`, high importance, notification sound, vibration,
 *   own notification group [PLAN_GROUP], never bypassing Do Not Disturb); other follow-up notices stay on
 *   [CHANNEL] (`"Project follow-ups"`).
 * - One-tap "Stop reminder" action on the notification cancels the reminder immediately.
 * - Moves scheduled times out of quiet hours (`VoiceSnapshot.nextQuietEndMs`).
 * - Returns an honest error string when notifications are off, the channel is muted, or AlarmManager fails.
 * - Reschedules once when skipped due to quiet hours, silence, or Payment mode so nothing is silently lost.
 * - Never uses the word "missed" or builds an overdue pile.
 * - Zero model calls.
 */
object GeminiCoachAlarms {
    const val PREFIX_PRE = "gcoach:pre:"
    const val PREFIX_POST = "gcoach:post:"
    const val CHANNEL = "jarvis_gemini_coach"
    const val PLAN_CHANNEL = "jarvis_plan_reminders"
    const val PLAN_GROUP = "jarvis_plan_reminders"
    const val ACTION_YES = "com.kbhatiya999.jarvis.action.GCOACH_YES"
    const val ACTION_NOT_YET = "com.kbhatiya999.jarvis.action.GCOACH_NOT_YET"
    const val ACTION_STOP = "com.kbhatiya999.jarvis.action.GCOACH_STOP"
    const val EXTRA_ITEM_ID = "gcoach_id"

    private const val PAYMENT_RETRY_MS = 15 * 60_000L

    /** Arms pending coaching alarms for [item]. Returns an honest warning/error string, or null if OK. */
    fun arm(context: Context, item: GeminiTalk.CoachItem, lateAfterReboot: Boolean = false): String? {
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java)
            ?: return "Alarm service is unavailable on this phone."
        val nm = app.getSystemService(NotificationManager::class.java)
        val now = System.currentTimeMillis()
        cancel(app, item.id)
        if (item.remindersUndone || item.answer != null || item.needsConfirm) return null
        val due = item.dueMs ?: return null
        val isPlan = isPlanReminder(app, item)
        val channelId = if (isPlan) PLAN_CHANNEL else CHANNEL
        val hasPendingPre = !item.preNudgeSent && !item.preNudgeDismissed && item.preNudgeAtMs != null
        if (nm != null && hasPendingPre) ensureChannel(nm, isPlan)

        val notifWarning = when {
            nm == null || !nm.areNotificationsEnabled() ->
                "Notifications are off — reminder is scheduled but cannot alert you until allowed."
            nm.getNotificationChannel(channelId)?.importance == NotificationManager.IMPORTANCE_NONE ->
                if (isPlan) {
                    "Plan reminder notifications are muted — reminder cannot alert you."
                } else {
                    "Project follow-up notifications are muted — reminder cannot alert you."
                }
            else -> null
        }

        var scheduleError: String? = null
        val preAt = item.preNudgeAtMs
        if (!item.preNudgeSent && !item.preNudgeDismissed && preAt != null) {
            if (preAt > now) {
                val safePre = VoiceSnapshot.nextQuietEndMs(app, preAt)
                if (safePre < due || preAt >= due) {
                    val res = scheduleOne(app, alarms, PREFIX_PRE + item.id, safePre)
                    if (res != null) scheduleError = res
                } else {
                    scheduleError = "Did not schedule: quiet hours moved it past the date."
                }
            } else {
                val label = PhoneFaint.formatDateLabel(preAt)
                if (lateAfterReboot && now - preAt < GeminiTalk.UNDATED_OFFER_MS) {
                    val paymentOn = AndroidPlatform.paymentOn(app)
                    val silenced = QuietMode.on(app)
                    val quietHours = VoiceSnapshot.isQuietHourAt(app, now)
                    if (paymentOn || silenced || quietHours) {
                        val retryAt = when {
                            paymentOn -> now + PAYMENT_RETRY_MS
                            silenced -> (AndroidPlatform.jarvis(app).memory.settings.quietUntil + 60_000L).coerceAtLeast(now + 60_000L)
                            else -> VoiceSnapshot.nextQuietEndMs(app, now + 60_000L)
                        }
                        val safeRetry = VoiceSnapshot.nextQuietEndMs(app, retryAt)
                        val inWindow = safeRetry < due || (preAt >= due && safeRetry - preAt < GeminiTalk.UNDATED_OFFER_MS)
                        if (inWindow) {
                            val res = scheduleOne(app, alarms, PREFIX_PRE + item.id, safeRetry)
                            if (res != null) scheduleError = res
                        } else {
                            scheduleError = "Did not ring: $label."
                        }
                    } else {
                        // Post the late reminder once instead of dropping it silently (never says "missed").
                        fire(app, PREFIX_PRE + item.id, isLate = true)
                        return notifWarning
                    }
                } else {
                    scheduleError = "Did not ring: $label."
                }
            }
        }
        // W44: At most ONE reminder per thing — never arm PREFIX_POST.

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
            GeminiTalkStore.coachItems(app).forEach { arm(app, it, lateAfterReboot = true) }
        }.onFailure {
            JarvisLog.w("GeminiCoachAlarms", "rearm failed", it)
        }
    }

    fun fire(context: Context, alarmId: String, isLate: Boolean = false) {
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
        val itemPreAt = item.preNudgeAtMs
        val allowLate = isLate && itemPreAt != null && now - itemPreAt < GeminiTalk.UNDATED_OFFER_MS
        val canFireNow = if (allowLate) {
            !isAfter && item.answer == null && !item.remindersUndone && !item.needsConfirm &&
                !item.preNudgeSent && !item.preNudgeDismissed &&
                !paymentOn && !silenced && !quietHours && !contained
        } else {
            GeminiTalk.canFireAlarm(checked, ctx, isAfter = isAfter)
        }
        if (!canFireNow) {
            // Fix #6/#7: when skipped for quiet hours, silence, or Payment mode, reschedule (including at-the-time reminders within 24 h).
            if (!isAfter && item.answer == null && !item.remindersUndone && !item.needsConfirm && !contained && !item.preNudgeSent && !item.preNudgeDismissed) {
                val retryAt = when {
                    paymentOn -> now + PAYMENT_RETRY_MS
                    silenced -> (AndroidPlatform.jarvis(app).memory.settings.quietUntil + 60_000L).coerceAtLeast(now + 60_000L)
                    quietHours -> VoiceSnapshot.nextQuietEndMs(app, now + 60_000L)
                    else -> null
                }
                val due = item.dueMs
                val preAt = item.preNudgeAtMs
                if (retryAt != null && due != null && preAt != null) {
                    val safeRetry = VoiceSnapshot.nextQuietEndMs(app, retryAt)
                    val inWindow = safeRetry < due || (preAt >= due && safeRetry - preAt < GeminiTalk.UNDATED_OFFER_MS)
                    if (inWindow) {
                        val alarms = app.getSystemService(AlarmManager::class.java)
                        if (alarms != null) {
                            scheduleOne(app, alarms, alarmId, safeRetry)
                        }
                    } else {
                        GeminiTalkStore.updateCoachItem(app, item.id) {
                            it.copy(armError = "Did not ring: ${PhoneFaint.formatDateLabel(preAt)}.")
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
        val isPlan = isPlanReminder(app, item, isAfter = isAfter)
        val channelId = if (isPlan) PLAN_CHANNEL else CHANNEL
        ensureChannel(nm, isPlan)
        if (nm.getNotificationChannel(channelId)?.importance == NotificationManager.IMPORTANCE_NONE) {
            GeminiTalkStore.updateCoachItem(app, item.id) {
                it.copy(
                    armError = if (isPlan) {
                        "Plan reminder notifications are muted."
                    } else {
                        "Project follow-up notifications are muted."
                    },
                )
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
        val title = if (isLate) "Reminder (late)" else "Reminder"
        val step = item.nextStep?.takeIf { it.isNotBlank() }
        val baseBody = if (step != null && step != item.title) {
            "${item.title}\nNext step: $step"
        } else {
            item.title
        }
        val lateNote = if (isLate) {
            item.preNudgeAtMs?.let { "\nSet for ${PhoneFaint.formatDateLabel(it)}" }.orEmpty()
        } else {
            ""
        }
        val body = baseBody + lateNote

        val actions = listOf(
            action(app, item.id, notifId, ACTION_STOP, KeptPlan.STOP_REMINDER, offset = 3),
        )

        val builder = NotificationCompat.Builder(app, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openIntent)
            .setPriority(if (isPlan || preview.sensitive) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .apply {
                if (isPlan) {
                    setCategory(NotificationCompat.CATEGORY_REMINDER)
                    setGroup(PLAN_GROUP)
                    setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                }
                actions.forEach { addAction(it) }
            }

        val publicVersion = NotificationCompat.Builder(app, channelId)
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

    /**
     * W55: Plan reminders (kept on this phone, even if later linked to memory) use [PLAN_CHANNEL]
     * and [PLAN_GROUP]; memory-only follow-ups and legacy post-due check-ins stay on [CHANNEL].
     */
    private fun isPlanReminder(app: Context, item: GeminiTalk.CoachItem, isAfter: Boolean = false): Boolean =
        !isAfter && (!item.fromMemory || PhoneFaint.list(app).any { it.id == item.id && KeptPlan.isCoachedSource(it.source) })

    private fun ensureChannel(nm: NotificationManager, isPlan: Boolean) {
        if (isPlan) ensurePlanChannel(nm) else ensureFollowUpChannel(nm)
    }

    private fun ensurePlanChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(PLAN_CHANNEL) != null) return
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        nm.createNotificationChannel(
            NotificationChannel(PLAN_CHANNEL, "Plan reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminders you chose for plans kept on this phone."
                setSound(soundUri, attrs)
                enableVibration(true)
                setBypassDnd(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
    }

    private fun ensureFollowUpChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Project follow-ups", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "One heads-up before and one check-in after dated items taken to Gemini."
            },
        )
    }
}
