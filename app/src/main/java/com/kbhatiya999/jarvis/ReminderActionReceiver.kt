package com.kbhatiya999.jarvis

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.kbhatiya999.jarvis.core.JarvisLog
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

/** Handles silent "Done" and "Not now" taps from reminder notifications (including on the lock screen). */
class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext
        val notificationId = intent.getIntExtra(ReminderActions.EXTRA_NOTIFICATION_ID, 0)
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
                    ReminderActions.ACTION_DONE -> actions.done(itemId)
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
