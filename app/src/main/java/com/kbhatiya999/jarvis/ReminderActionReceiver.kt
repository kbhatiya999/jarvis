package com.kbhatiya999.jarvis

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.kbhatiya999.jarvis.core.Capability
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.domain.KeptPlan
import com.kbhatiya999.jarvis.domain.KeptWords
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import com.kbhatiya999.jarvis.living.CardSayActivity
import com.kbhatiya999.jarvis.living.LivingPhoneData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * T17: Silent "Done" and "Not now" notification actions for single-item reminders and nudges.
 * Safe to attach to lock-screen public versions because the labels carry no private item words.
 */
internal object ReminderActions {
    const val ACTION_DONE = "com.kbhatiya999.jarvis.action.REMINDER_DONE"
    const val ACTION_NOT_NOW = "com.kbhatiya999.jarvis.action.REMINDER_NOT_NOW"
    const val EXTRA_ITEM_ID = "item_id"
    const val EXTRA_NOTIFICATION_ID = "notification_id"
    const val NOT_NOW_MINUTES = 60

    /** The same "Done" the notification sends, for the card and the full screen. */
    fun doneIntent(context: Context, itemId: String, notificationId: Int): Intent =
        Intent(context, ReminderActionReceiver::class.java).setAction(ACTION_DONE).putExtra(EXTRA_ITEM_ID, itemId).putExtra(EXTRA_NOTIFICATION_ID, notificationId)

    fun build(context: Context, itemId: String?, notificationId: Int): List<NotificationCompat.Action> {
        val cleanId = itemId?.trim().orEmpty()
        if (cleanId.isEmpty()) return emptyList()
        return listOf(
            action(context, cleanId, notificationId, ACTION_DONE, "Done", requestOffset = 1),
            action(context, cleanId, notificationId, ACTION_NOT_NOW, "Not now", requestOffset = 2),
            CardSayActivity.action(context, cleanId, notificationId),
        )
    }

    private fun action(
        context: Context,
        itemId: String,
        notificationId: Int,
        action: String,
        label: String,
        requestOffset: Int,
    ): NotificationCompat.Action {
        val intent = Intent(context, ReminderActionReceiver::class.java)
            .setAction(action)
            .putExtra(EXTRA_ITEM_ID, itemId)
            .putExtra(EXTRA_NOTIFICATION_ID, notificationId)
        val reqCode = notificationId * 4 + requestOffset
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(0, label, pi)
            .setShowsUserInterface(false)
            .build()
    }
}

/**
 * 145/40.123 "Done" and "Later" actions for typed reminders (`TimedReminders` with `aboutId == null`).
 * Extras carry only the reminder id and notification id (never the reminder words).
 */
internal object TypedReminderActions {
    const val ACTION_DONE = "com.kbhatiya999.jarvis.action.TYPED_REMINDER_DONE"
    const val ACTION_LATER = "com.kbhatiya999.jarvis.action.TYPED_REMINDER_LATER"
    const val EXTRA_REMINDER_ID = "typed_reminder_id"
    const val LOCK_TITLE = "Jarvis reminder"
    private const val NOTIF_ID_BASE = 200_000
    private const val NOTIF_ID_SPAN = 100_000

    fun notificationId(reminderId: String): Int =
        NOTIF_ID_BASE + (reminderId.hashCode() and 0x7FFFFFFF) % NOTIF_ID_SPAN

    /** 145/40.124 + 145/40.130 Cancels the typed-reminder notice, any missed-reminder notice, and any morning bill note for [reminderId]. */
    fun cancelNotice(context: Context, reminderId: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(notificationId(reminderId))
        nm.cancel(TimedReminders.timerId(reminderId).hashCode())
        nm.cancel(BillFollowUps.timedNotifId(reminderId))
    }

    /** 145/40.124 Shared "Will remind you at <time>." wording for the notice's Later and home card's Later/change-time. */
    fun formatWillRemindAt(atMs: Long, nowMs: Long): String {
        val label = if (atMs - nowMs > 12 * 60 * 60_000L) {
            PhoneFaint.formatDateLabel(atMs)
        } else {
            PhoneFaint.formatTimeLabel(atMs)
        }
        return "Will remind you at $label."
    }

    fun build(context: Context, reminderId: String, notificationId: Int): List<NotificationCompat.Action> = listOf(
        action(context, reminderId, notificationId, ACTION_DONE, "Done", requestOffset = 1),
        action(context, reminderId, notificationId, ACTION_LATER, "Later", requestOffset = 2),
        CardSayActivity.action(context, KeptWords.thingOfReminder(reminderId, null), notificationId),
    )

    fun activeNotificationTitle(context: Context, notifId: Int): String? {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return null
        return runCatching {
            nm.activeNotifications
                .firstOrNull { it.id == notifId }
                ?.notification?.extras
                ?.getCharSequence(NotificationCompat.EXTRA_TITLE)
                ?.toString()
                ?.takeIf { it.isNotBlank() && it != LOCK_TITLE && it != PrivacyPolicy.LOCK_IMPORTANT_TITLE }
        }.getOrNull()
    }

    /** Re-posts the original typed reminder silently with its words, Done/Later actions, lock-screen rule, and [error] as body. */
    fun postKeptNotice(
        context: Context,
        reminderId: String,
        notifId: Int,
        words: String,
        error: String,
        sensitive: Boolean,
    ) {
        if (AndroidPlatform.denied(Capability.NOTIFY, context) != null) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        Notices.ensureQuiet(nm)
        val open = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val actions = build(context, reminderId, notifId)
        val builder = NotificationCompat.Builder(context, Notices.QUIET)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(words)
            .setGroup("typed-reminder-$notifId")
            .setContentText(error)
            .setStyle(NotificationCompat.BigTextStyle().bigText(error))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        LockScreenNotifications.apply(
            context = context,
            builder = builder,
            channelId = Notices.QUIET,
            sensitive = sensitive,
            ordinaryTitle = LOCK_TITLE,
            ordinaryText = "",
            actions = actions,
        )
        // LockScreenNotifications raises priority for sensitive notices; keep this re-post silent and low priority.
        builder
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setSound(null)
            .setVibrate(null)
        nm.notify(notifId, builder.build())
    }

    fun postLaterReplacement(
        context: Context,
        notifId: Int,
        title: String,
        body: String?,
        sensitive: Boolean,
    ) {
        if (AndroidPlatform.denied(Capability.NOTIFY, context) != null) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        Notices.ensureQuiet(nm)
        val open = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(context, Notices.QUIET)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setGroup("typed-reminder-$notifId")
            .apply { if (!body.isNullOrBlank()) setContentText(body) }
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        LockScreenNotifications.apply(
            context = context,
            builder = builder,
            channelId = Notices.QUIET,
            sensitive = sensitive,
            ordinaryTitle = LOCK_TITLE,
            ordinaryText = "",
        )
        // LockScreenNotifications raises priority for sensitive notices; keep this replacement silent and low priority.
        builder
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setSound(null)
            .setVibrate(null)
        nm.notify(notifId, builder.build())
    }

    private fun action(
        context: Context,
        reminderId: String,
        notificationId: Int,
        action: String,
        label: String,
        requestOffset: Int,
    ): NotificationCompat.Action {
        val intent = Intent(context, ReminderActionReceiver::class.java)
            .setAction(action)
            .putExtra(EXTRA_REMINDER_ID, reminderId)
            .putExtra(ReminderActions.EXTRA_NOTIFICATION_ID, notificationId)
        val reqCode = notificationId * 4 + requestOffset
        val pi = PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Action.Builder(0, label, pi)
            .setShowsUserInterface(false)
            .build()
    }
}

/** Handles silent "Done" and "Not now" taps from reminder notifications (including on the lock screen). */
class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext
        val notificationId = intent.getIntExtra(ReminderActions.EXTRA_NOTIFICATION_ID, 0)
        // 145/40.123 Typed reminder notification actions (Done / Later; extras carry only ids).
        if (action == TypedReminderActions.ACTION_DONE) {
            val reminderId = intent.getStringExtra(TypedReminderActions.EXTRA_REMINDER_ID)?.trim().orEmpty()
            val cancelId = when {
                notificationId != 0 -> notificationId
                reminderId.isNotEmpty() -> TypedReminderActions.notificationId(reminderId)
                else -> 0
            }
            val nm = context.getSystemService(NotificationManager::class.java)
            if (cancelId != 0) nm?.cancel(cancelId)
            if (reminderId.isNotEmpty()) {
                nm?.cancel(TimedReminders.timerId(reminderId).hashCode())
                nm?.cancel(TypedReminderActions.notificationId(reminderId))
                nm?.cancel(BillFollowUps.timedNotifId(reminderId))
            }
            if (reminderId.isEmpty()) return
            val pending = goAsync()
            CoroutineScope(Dispatchers.Main).launch {
                try {
                    val jarvis = AndroidPlatform.jarvis(app)
                    val before = jarvis.agent.timedReminders.items.value.firstOrNull { it.id == reminderId }
                    if (jarvis.agent.timedReminders.dismiss(reminderId) && before != null) {
                        TurnBookBox.doneReminder(app, before)
                    }
                } catch (e: Exception) {
                    JarvisLog.w("ReminderAction", "typed done failed for $reminderId", e)
                } finally {
                    pending.finish()
                }
            }
            return
        }
        if (action == TypedReminderActions.ACTION_LATER) {
            val reminderId = intent.getStringExtra(TypedReminderActions.EXTRA_REMINDER_ID)?.trim().orEmpty()
            if (reminderId.isEmpty()) return
            val useNotifId = if (notificationId != 0) notificationId else TypedReminderActions.notificationId(reminderId)
            val pending = goAsync()
            CoroutineScope(Dispatchers.Main).launch {
                var lastWords: String? = null
                var lastSensitive = false
                try {
                    val jarvis = AndroidPlatform.jarvis(app)
                    val reminder = jarvis.agent.timedReminders.items.value.firstOrNull { it.id == reminderId }
                    if (reminder == null) {
                        val keptWords = TypedReminderActions.activeNotificationTitle(app, useNotifId)
                        val errText = "Could not move reminder: the original reminder was not found."
                        if (keptWords != null) {
                            TypedReminderActions.postKeptNotice(
                                context = app,
                                reminderId = reminderId,
                                notifId = useNotifId,
                                words = keptWords,
                                error = errText,
                                sensitive = PrivacyPolicy.isSensitive(null, keptWords),
                            )
                        } else {
                            TypedReminderActions.postLaterReplacement(
                                context = app,
                                notifId = useNotifId,
                                title = "Could not move reminder",
                                body = "The original reminder could not be found.",
                                sensitive = false,
                            )
                        }
                        return@launch
                    }
                    if (reminder.status != TimedReminders.Status.PENDING &&
                        reminder.status != TimedReminders.Status.SAID &&
                        reminder.status != TimedReminders.Status.MISSED
                    ) {
                        return@launch
                    }
                    lastWords = reminder.text
                    lastSensitive = PrivacyPolicy.isSensitive(null, reminder.text)
                    val now = System.currentTimeMillis()
                    val laterAt = VoiceSnapshot.nextQuietEndMs(app, now + KeptPlan.LATER_MS)
                    val carriedBillAt = if (reminder.billFollowUp && !reminder.billFollowUpSent) {
                        BillFollowUps.nextMorningAfter(app, laterAt)
                    } else {
                        null
                    }
                    when (val res = jarvis.agent.timedReminders.addAt(
                        text = reminder.text,
                        atMs = laterAt,
                        aboutId = reminder.aboutId,
                        billFollowUp = reminder.billFollowUp,
                        billFollowUpSent = reminder.billFollowUpSent,
                        billFollowUpAt = carriedBillAt,
                    )) {
                        is TimedReminders.Result.Ok -> {
                            KeptWordsBox.follow(
                                app,
                                KeptWords.thingOfReminder(reminderId, reminder.aboutId),
                                KeptWords.thingOfReminder(res.reminder.id, res.reminder.aboutId),
                            )
                            if (res.reminder.id != reminderId) {
                                jarvis.agent.timedReminders.dismiss(reminderId)
                            }
                            val missedId = TimedReminders.timerId(reminderId).hashCode()
                            val billId = BillFollowUps.timedNotifId(reminderId)
                            val nm = app.getSystemService(NotificationManager::class.java)
                            if (missedId != useNotifId) nm?.cancel(missedId)
                            if (billId != useNotifId) nm?.cancel(billId)
                            TypedReminderActions.postLaterReplacement(
                                context = app,
                                notifId = useNotifId,
                                title = reminder.text,
                                body = TypedReminderActions.formatWillRemindAt(res.reminder.at, now),
                                sensitive = lastSensitive,
                            )
                        }
                        is TimedReminders.Result.Error -> {
                            TypedReminderActions.postKeptNotice(
                                context = app,
                                reminderId = reminderId,
                                notifId = useNotifId,
                                words = reminder.text,
                                error = res.message,
                                sensitive = lastSensitive,
                            )
                        }
                    }
                } catch (e: Exception) {
                    JarvisLog.w("ReminderAction", "typed later failed for $reminderId", e)
                    val words = lastWords ?: TypedReminderActions.activeNotificationTitle(app, useNotifId)
                    val errText = "Could not move reminder. Please try again."
                    if (words != null) {
                        runCatching {
                            TypedReminderActions.postKeptNotice(
                                context = app,
                                reminderId = reminderId,
                                notifId = useNotifId,
                                words = words,
                                error = errText,
                                sensitive = if (lastWords != null) lastSensitive else PrivacyPolicy.isSensitive(null, words),
                            )
                        }
                    } else {
                        runCatching {
                            TypedReminderActions.postLaterReplacement(
                                context = app,
                                notifId = useNotifId,
                                title = "Could not move reminder",
                                body = errText,
                                sensitive = false,
                            )
                        }
                    }
                } finally {
                    pending.finish()
                }
            }
            return
        }
        // 145/40.117 "Ring it" approval for an unknown-author memory item scheduled inside quiet hours.
        if (action == QuietHoursApprovals.ACTION_RING_IT) {
            val qhItemId = intent.getStringExtra(QuietHoursApprovals.EXTRA_ITEM_ID)?.trim().orEmpty()
            val qhAtMs = intent.getLongExtra(QuietHoursApprovals.EXTRA_AT_MS, 0L)
            if (qhItemId.isNotEmpty() && qhAtMs > 0L) {
                QuietHoursApprovals.approve(app, qhItemId, qhAtMs, notificationId)
            }
            return
        }
        // 145/40.51 Faint-date notice actions (Yes / Wrong date with inline reply, zero model calls).
        if (action == FaintAlarms.ACTION_YES || action == FaintAlarms.ACTION_WRONG_DATE) {
            val faintId = intent.getStringExtra(FaintAlarms.EXTRA_FAINT_ID)?.trim().orEmpty()
            if (faintId.isEmpty()) return
            when (action) {
                FaintAlarms.ACTION_YES -> {
                    if (notificationId != 0) {
                        context.getSystemService(NotificationManager::class.java)?.cancel(notificationId)
                    }
                    PhoneFaint.confirm(app, faintId)
                }
                FaintAlarms.ACTION_WRONG_DATE -> {
                    val typed = RemoteInput.getResultsFromIntent(intent)
                        ?.getCharSequence(FaintAlarms.KEY_NEW_DATE)
                        ?.toString()
                        ?.trim()
                        .orEmpty()
                    if (typed.isEmpty() || !PhoneFaint.fixDateFromWords(app, faintId, typed)) {
                        // Keep the original notice so the date is never lost; post retry feedback with tap target.
                        FaintAlarms.notifyUnreadableDate(app, faintId)
                    } else if (notificationId != 0) {
                        context.getSystemService(NotificationManager::class.java)?.cancel(notificationId)
                    }
                }
            }
            return
        }
        // W33 + W44 + W50 + D-139: Coaching / plan reminder notification actions (Done / Later / Stop reminder / Swipe / Yes / Not yet, zero model calls).
        if (action == GeminiCoachAlarms.ACTION_DONE) {
            val coachId = intent.getStringExtra(GeminiCoachAlarms.EXTRA_ITEM_ID)?.trim().orEmpty()
            if (coachId.isEmpty()) return
            GeminiTalkController.doneReminder(app, coachId)
            return
        }
        if (action == GeminiCoachAlarms.ACTION_LATER) {
            val coachId = intent.getStringExtra(GeminiCoachAlarms.EXTRA_ITEM_ID)?.trim().orEmpty()
            if (coachId.isEmpty()) return
            GeminiTalkController.laterReminder(app, coachId)
            return
        }
        if (action == GeminiCoachAlarms.ACTION_SWIPE) {
            val coachId = intent.getStringExtra(GeminiCoachAlarms.EXTRA_ITEM_ID)?.trim().orEmpty()
            if (coachId.isEmpty()) return
            GeminiCoachAlarms.onSwipe(app, coachId)
            return
        }
        if (action == GeminiCoachAlarms.ACTION_STOP) {
            val coachId = intent.getStringExtra(GeminiCoachAlarms.EXTRA_ITEM_ID)?.trim().orEmpty()
            if (coachId.isEmpty()) return
            if (notificationId != 0) {
                context.getSystemService(NotificationManager::class.java)?.cancel(notificationId)
            }
            GeminiTalkController.stopReminder(app, coachId)
            return
        }
        if (action == GeminiCoachAlarms.ACTION_YES || action == GeminiCoachAlarms.ACTION_NOT_YET) {
            val coachId = intent.getStringExtra(GeminiCoachAlarms.EXTRA_ITEM_ID)?.trim().orEmpty()
            if (coachId.isEmpty()) return
            if (notificationId != 0) {
                context.getSystemService(NotificationManager::class.java)?.cancel(notificationId)
            }
            GeminiTalkController.answerItem(app, coachId, happened = action == GeminiCoachAlarms.ACTION_YES)
            return
        }
        val itemId = intent.getStringExtra(ReminderActions.EXTRA_ITEM_ID)?.trim().orEmpty()
        if (itemId.isEmpty()) return
        if (notificationId != 0) {
            context.getSystemService(NotificationManager::class.java)?.cancel(notificationId)
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val actions = LivingPhoneData(AndroidPlatform.jarvis(app))
                when (action) {
                    ReminderActions.ACTION_DONE -> {
                        if (actions.done(itemId) != com.kbhatiya999.jarvis.living.Outcome.NOT_SAVED) {
                            TurnBookBox.done(app, itemId)
                        }
                    }
                    ReminderActions.ACTION_NOT_NOW -> {
                        actions.snooze(itemId, ReminderActions.NOT_NOW_MINUTES)
                        // 145/39.5 (row 75): ring again, the alarm that fired is gone
                        val jarvis = AndroidPlatform.jarvis(app)
                        val title = jarvis.memory.livingCatalogue().firstOrNull { it.id == itemId }?.title ?: "Your reminder"
                        jarvis.agent.timedReminders.armForStep(title, System.currentTimeMillis() + ReminderActions.NOT_NOW_MINUTES * 60_000L, null, itemId)
                    }
                }
            } catch (e: Exception) {
                JarvisLog.w("ReminderAction", "action $action failed for $itemId", e)
            } finally {
                pending.finish()
            }
        }
    }
}
