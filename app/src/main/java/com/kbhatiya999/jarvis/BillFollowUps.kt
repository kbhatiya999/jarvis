package com.kbhatiya999.jarvis

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.domain.BillFollowUp
import com.kbhatiya999.jarvis.domain.Faint
import com.kbhatiya999.jarvis.domain.GeminiTalk
import java.time.Instant
import java.time.ZoneId

/**
 * 145/40.130 Scheduler and silent notification poster for the optional one-time next-morning
 * bill follow-up (Agreed 2026-12-27 #13).
 *
 * Guarantees:
 * - At most one silent notice per bill across every Later, time change, and restart.
 * - Survives reboot / update / clock / timezone changes ([rearm]).
 * - Never posts during quiet hours, silence, Payment mode, or the 24 h heavy-moment pause.
 * - Done / Not needed / Delete cancels the alarm and notice; Undo restores it.
 * - Lock screen shows "Jarvis reminder" only (no bill words, no Done action while locked).
 */
internal object BillFollowUps {
    const val PREFIX_TIMED = "bill-rem:"
    const val PREFIX_COACH = "bill-plan:"

    private const val TIMED_NOTIF_BASE = 400_000
    private const val COACH_NOTIF_BASE = 500_000
    private const val NOTIF_SPAN = 100_000

    fun timedNotifId(reminderId: String): Int =
        TIMED_NOTIF_BASE + (reminderId.hashCode() and 0x7FFFFFFF) % NOTIF_SPAN

    fun coachNotifId(itemId: String): Int =
        COACH_NOTIF_BASE + (itemId.hashCode() and 0x7FFFFFFF) % NOTIF_SPAN

    /** True when app notifications or the reminders/quiet channels are turned off. */
    fun notificationsOff(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return true
        val nm = context.getSystemService(NotificationManager::class.java) ?: return true
        val planOff = nm.getNotificationChannel(GeminiCoachAlarms.PLAN_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        val quietOff = nm.getNotificationChannel(Notices.QUIET)?.importance == NotificationManager.IMPORTANCE_NONE
        return planOff || quietOff
    }

    /**
     * Returns 9:00 AM on the calendar day after [lastRingAtMs] in the phone's time zone,
     * moved forward past quiet hours via [VoiceSnapshot.nextQuietEndMs].
     */
    fun nextMorningAfter(context: Context, lastRingAtMs: Long): Long {
        val zone = ZoneId.systemDefault()
        val nextDayNineAm = Instant.ofEpochMilli(lastRingAtMs)
            .atZone(zone)
            .toLocalDate()
            .plusDays(1)
            .atTime(BillFollowUp.DEFAULT_MORNING_HOUR, 0)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        return VoiceSnapshot.nextQuietEndMs(context, nextDayNineAm)
    }

    /** Opts a timed reminder in ("Yes, once") or out ("No") and returns the updated reminder. */
    fun enableForTimed(context: Context, reminderId: String, enabled: Boolean): TimedReminders.Reminder? {
        val app = context.applicationContext
        val tr = AndroidPlatform.jarvis(app).agent.timedReminders
        val cur = tr.items.value.firstOrNull { it.id == reminderId && it.status != TimedReminders.Status.CANCELLED }
            ?: return null
        val atMs = if (enabled) nextMorningAfter(app, cur.billLastRangAt ?: cur.at) else null
        return tr.setBillFollowUp(reminderId, enabled, atMs)
    }

    /** Opts a saved-plan / CoachItem reminder in ("Yes, once") or out ("No"). */
    fun enableForCoach(context: Context, itemId: String, enabled: Boolean): GeminiTalk.CoachItem? {
        val app = context.applicationContext
        val cur = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId } ?: return null
        if (cur.billFollowUpSent) return cur
        val updated = GeminiTalkStore.updateCoachItem(app, itemId) { item ->
            if (enabled) {
                val anchor = item.billLastRangAtMs ?: item.preNudgeAtMs ?: item.dueMs ?: System.currentTimeMillis()
                item.copy(
                    billFollowUp = true,
                    billFollowUpAtMs = nextMorningAfter(app, anchor),
                )
            } else {
                item.copy(
                    billFollowUp = false,
                    billFollowUpAtMs = null,
                )
            }
        } ?: return null
        syncCoachItem(app, updated)
        return updated
    }

    /** Syncs (or cancels) the OS morning alarm and any posted notice for a [TimedReminders.Reminder]. */
    fun syncTimedReminder(context: Context, r: TimedReminders.Reminder) {
        val app = context.applicationContext
        val alarmId = PREFIX_TIMED + r.id
        if (!r.billFollowUp || r.billFollowUpSent || r.status == TimedReminders.Status.CANCELLED) {
            cancelAlarm(app, alarmId)
            if (!r.billFollowUp || r.status == TimedReminders.Status.CANCELLED) {
                app.getSystemService(NotificationManager::class.java)?.cancel(timedNotifId(r.id))
            }
            return
        }
        val now = System.currentTimeMillis()
        val rawTarget = r.billFollowUpAt ?: nextMorningAfter(app, r.billLastRangAt ?: r.at)
        val target = resolveSafeScheduleMs(app, rawTarget, now)
        if (target != r.billFollowUpAt) {
            AndroidPlatform.jarvis(app).agent.timedReminders.updateBillFollowUpAt(r.id, target)
        }
        scheduleAlarm(app, alarmId, target)
    }

    /** Syncs (or cancels) the OS morning alarm and any posted notice for a [GeminiTalk.CoachItem]. */
    fun syncCoachItem(context: Context, item: GeminiTalk.CoachItem) {
        val app = context.applicationContext
        val alarmId = PREFIX_COACH + item.id
        val unanswered = item.answer == null && !item.remindersUndone && !item.needsConfirm
        if (!item.billFollowUp || item.billFollowUpSent || !unanswered) {
            cancelAlarm(app, alarmId)
            if (!item.billFollowUp || !unanswered) {
                app.getSystemService(NotificationManager::class.java)?.cancel(coachNotifId(item.id))
            }
            return
        }
        val anchor = item.billLastRangAtMs ?: item.preNudgeAtMs ?: item.dueMs ?: return
        val now = System.currentTimeMillis()
        val rawTarget = item.billFollowUpAtMs ?: nextMorningAfter(app, anchor)
        val target = resolveSafeScheduleMs(app, rawTarget, now)
        if (target != item.billFollowUpAtMs) {
            GeminiTalkStore.updateCoachItem(app, item.id) { it.copy(billFollowUpAtMs = target) }
        }
        scheduleAlarm(app, alarmId, target)
    }

    fun cancelTimed(context: Context, reminderId: String) {
        val app = context.applicationContext
        cancelAlarm(app, PREFIX_TIMED + reminderId)
        app.getSystemService(NotificationManager::class.java)?.cancel(timedNotifId(reminderId))
    }

    fun cancelCoach(context: Context, itemId: String) {
        val app = context.applicationContext
        cancelAlarm(app, PREFIX_COACH + itemId)
        app.getSystemService(NotificationManager::class.java)?.cancel(coachNotifId(itemId))
    }

    /** Alarm receiver entry point for [PREFIX_TIMED] and [PREFIX_COACH]. */
    fun fire(context: Context, alarmId: String) {
        when {
            alarmId.startsWith(PREFIX_TIMED) -> fireTimed(context.applicationContext, alarmId.removePrefix(PREFIX_TIMED))
            alarmId.startsWith(PREFIX_COACH) -> fireCoach(context.applicationContext, alarmId.removePrefix(PREFIX_COACH))
        }
    }

    private fun fireTimed(app: Context, reminderId: String) {
        val tr = AndroidPlatform.jarvis(app).agent.timedReminders
        val r = tr.items.value.firstOrNull { it.id == reminderId } ?: return
        val now = System.currentTimeMillis()
        val lastRingAt = r.billLastRangAt ?: r.at
        val effectiveAt = r.billFollowUpAt ?: nextMorningAfter(app, lastRingAt).also {
            tr.updateBillFollowUpAt(reminderId, it)
        }
        val decision = BillFollowUp.decideFire(
            optedIn = r.billFollowUp,
            alreadySent = r.billFollowUpSent,
            unanswered = r.status != TimedReminders.Status.CANCELLED,
            nowMs = now,
            followUpAtMs = effectiveAt,
            lastRingAtMs = lastRingAt,
            paymentMode = AndroidPlatform.paymentOn(app),
            inQuietHours = VoiceSnapshot.isQuietHourAt(app, now),
            silenced = QuietMode.on(app),
            heavyPaused = HeavyMomentStore.isCoachingPaused(app, now),
        )
        when (decision) {
            BillFollowUp.FireDecision.CANCEL -> {
                cancelTimed(app, reminderId)
            }
            BillFollowUp.FireDecision.NOT_YET -> {
                val target = r.billFollowUpAt ?: nextMorningAfter(app, lastRingAt)
                if (target > now) scheduleAlarm(app, PREFIX_TIMED + reminderId, target)
            }
            BillFollowUp.FireDecision.DEFER_PAYMENT -> {
                // Leave unsent with no tight retry loop; MissedReminders.afterPayment calls rearm().
            }
            BillFollowUp.FireDecision.DEFER_QUIET -> {
                val retry = quietDeferralMs(app, now)
                tr.updateBillFollowUpAt(reminderId, retry)
                scheduleAlarm(app, PREFIX_TIMED + reminderId, retry)
            }
            BillFollowUp.FireDecision.DEFER_HEAVY_PAUSE -> {
                val retry = heavyDeferralMs(app, now)
                tr.updateBillFollowUpAt(reminderId, retry)
                scheduleAlarm(app, PREFIX_TIMED + reminderId, retry)
            }
            BillFollowUp.FireDecision.POST_NOW -> {
                val nm = app.getSystemService(NotificationManager::class.java) ?: return
                if (!nm.areNotificationsEnabled() ||
                    nm.getNotificationChannel(Notices.QUIET)?.importance == NotificationManager.IMPORTANCE_NONE
                ) {
                    return
                }
                // Mark sent BEFORE notify() so concurrent triggers can never double-post.
                if (!tr.markBillFollowUpSent(reminderId)) return
                val notifId = timedNotifId(reminderId)
                val doneAction = buildBroadcastAction(
                    context = app,
                    reqCode = notifId * 4 + 1,
                    action = TypedReminderActions.ACTION_DONE,
                    label = BillFollowUp.ACTION_DONE,
                    notifId = notifId,
                    extraKey = TypedReminderActions.EXTRA_REMINDER_ID,
                    extraValue = reminderId,
                )
                val laterAction = buildBroadcastAction(
                    context = app,
                    reqCode = notifId * 4 + 2,
                    action = TypedReminderActions.ACTION_LATER,
                    label = BillFollowUp.ACTION_LATER,
                    notifId = notifId,
                    extraKey = TypedReminderActions.EXTRA_REMINDER_ID,
                    extraValue = reminderId,
                )
                postSilentBillNotice(app, nm, notifId, r.text, doneAction, laterAction)
            }
        }
    }

    private fun fireCoach(app: Context, itemId: String) {
        val item = GeminiTalkStore.coachItems(app).firstOrNull { it.id == itemId } ?: return
        val planExists = PhoneFaint.list(app).any { it.id == itemId && it.state != Faint.State.NOT_DOING }
        val unanswered = item.answer == null && !item.remindersUndone && !item.needsConfirm &&
            (!item.fromMemory || planExists || item.preNudgeAtMs != null) &&
            (item.fromMemory || planExists)
        val now = System.currentTimeMillis()
        val lastRingAt = item.billLastRangAtMs ?: item.preNudgeAtMs ?: item.dueMs
        val effectiveAt = item.billFollowUpAtMs ?: lastRingAt?.let { nextMorningAfter(app, it) }?.also { at ->
            GeminiTalkStore.updateCoachItem(app, itemId) { it.copy(billFollowUpAtMs = at) }
        }
        val decision = BillFollowUp.decideFire(
            optedIn = item.billFollowUp,
            alreadySent = item.billFollowUpSent,
            unanswered = unanswered,
            nowMs = now,
            followUpAtMs = effectiveAt,
            lastRingAtMs = lastRingAt,
            paymentMode = AndroidPlatform.paymentOn(app),
            inQuietHours = VoiceSnapshot.isQuietHourAt(app, now),
            silenced = QuietMode.on(app),
            heavyPaused = HeavyMomentStore.isCoachingPaused(app, now),
        )
        when (decision) {
            BillFollowUp.FireDecision.CANCEL -> {
                cancelCoach(app, itemId)
            }
            BillFollowUp.FireDecision.NOT_YET -> {
                val target = item.billFollowUpAtMs ?: lastRingAt?.let { nextMorningAfter(app, it) } ?: return
                if (target > now) scheduleAlarm(app, PREFIX_COACH + itemId, target)
            }
            BillFollowUp.FireDecision.DEFER_PAYMENT -> {
                // Leave unsent; MissedReminders.afterPayment calls rearm().
            }
            BillFollowUp.FireDecision.DEFER_QUIET -> {
                val retry = quietDeferralMs(app, now)
                GeminiTalkStore.updateCoachItem(app, itemId) { it.copy(billFollowUpAtMs = retry) }
                scheduleAlarm(app, PREFIX_COACH + itemId, retry)
            }
            BillFollowUp.FireDecision.DEFER_HEAVY_PAUSE -> {
                val retry = heavyDeferralMs(app, now)
                GeminiTalkStore.updateCoachItem(app, itemId) { it.copy(billFollowUpAtMs = retry) }
                scheduleAlarm(app, PREFIX_COACH + itemId, retry)
            }
            BillFollowUp.FireDecision.POST_NOW -> {
                val nm = app.getSystemService(NotificationManager::class.java) ?: return
                if (!nm.areNotificationsEnabled() ||
                    nm.getNotificationChannel(Notices.QUIET)?.importance == NotificationManager.IMPORTANCE_NONE
                ) {
                    return
                }
                var marked = false
                GeminiTalkStore.updateCoachItem(app, itemId) { cur ->
                    if (cur.billFollowUpSent) {
                        cur
                    } else {
                        marked = true
                        cur.copy(billFollowUpSent = true, billFollowUpAtMs = null)
                    }
                }
                if (!marked) return
                cancelAlarm(app, PREFIX_COACH + itemId)
                val notifId = coachNotifId(itemId)
                val doneAction = buildBroadcastAction(
                    context = app,
                    reqCode = notifId * 4 + 1,
                    action = GeminiCoachAlarms.ACTION_DONE,
                    label = BillFollowUp.ACTION_DONE,
                    notifId = notifId,
                    extraKey = GeminiCoachAlarms.EXTRA_ITEM_ID,
                    extraValue = itemId,
                )
                val laterAction = buildBroadcastAction(
                    context = app,
                    reqCode = notifId * 4 + 2,
                    action = GeminiCoachAlarms.ACTION_LATER,
                    label = BillFollowUp.ACTION_LATER,
                    notifId = notifId,
                    extraKey = GeminiCoachAlarms.EXTRA_ITEM_ID,
                    extraValue = itemId,
                )
                postSilentBillNotice(app, nm, notifId, item.title, doneAction, laterAction)
            }
        }
    }

    /** Re-arms (or delivers due deferred) morning bill notes after reboot, update, clock change, or Payment mode exit. */
    fun rearm(context: Context) {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        runCatching {
            val tr = AndroidPlatform.jarvis(app).agent.timedReminders
            tr.items.value.filter { it.billFollowUp && !it.billFollowUpSent && it.status != TimedReminders.Status.CANCELLED }
                .forEach { r ->
                    val target = r.billFollowUpAt ?: nextMorningAfter(app, r.billLastRangAt ?: r.at)
                    if (target <= now) {
                        fireTimed(app, r.id)
                    } else {
                        syncTimedReminder(app, r)
                    }
                }
        }.onFailure { JarvisLog.w("BillFollowUps", "timed rearm failed", it) }

        runCatching {
            GeminiTalkStore.coachItems(app)
                .filter { it.billFollowUp && !it.billFollowUpSent && it.answer == null && !it.remindersUndone && !it.needsConfirm }
                .forEach { item ->
                    val anchor = item.billLastRangAtMs ?: item.preNudgeAtMs ?: item.dueMs ?: return@forEach
                    val target = item.billFollowUpAtMs ?: nextMorningAfter(app, anchor)
                    if (target <= now) {
                        fireCoach(app, item.id)
                    } else {
                        syncCoachItem(app, item)
                    }
                }
        }.onFailure { JarvisLog.w("BillFollowUps", "coach rearm failed", it) }
    }

    private fun resolveSafeScheduleMs(app: Context, rawTargetMs: Long, nowMs: Long): Long {
        if (rawTargetMs > nowMs) {
            return VoiceSnapshot.nextQuietEndMs(app, rawTargetMs)
        }
        val base = (nowMs + 60_000L).let { candidate ->
            if (HeavyMomentStore.isCoachingPaused(app, nowMs)) {
                maxOf(candidate, HeavyMomentStore.pauseUntilMs(app) + 60_000L)
            } else {
                candidate
            }
        }
        val withSilence = if (QuietMode.on(app)) {
            maxOf(base, AndroidPlatform.jarvis(app).memory.settings.quietUntil + 60_000L)
        } else {
            base
        }
        return VoiceSnapshot.nextQuietEndMs(app, withSilence)
    }

    private fun quietDeferralMs(app: Context, nowMs: Long): Long {
        val base = if (QuietMode.on(app)) {
            (AndroidPlatform.jarvis(app).memory.settings.quietUntil + 60_000L).coerceAtLeast(nowMs + 60_000L)
        } else {
            nowMs + 60_000L
        }
        return VoiceSnapshot.nextQuietEndMs(app, base)
    }

    private fun heavyDeferralMs(app: Context, nowMs: Long): Long {
        val afterPause = (HeavyMomentStore.pauseUntilMs(app) + 60_000L).coerceAtLeast(nowMs + 60_000L)
        return VoiceSnapshot.nextQuietEndMs(app, afterPause)
    }

    private fun buildBroadcastAction(
        context: Context,
        reqCode: Int,
        action: String,
        label: String,
        notifId: Int,
        extraKey: String,
        extraValue: String,
    ): NotificationCompat.Action {
        val intent = Intent(context, ReminderActionReceiver::class.java)
            .setAction(action)
            .putExtra(extraKey, extraValue)
            .putExtra(ReminderActions.EXTRA_NOTIFICATION_ID, notifId)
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

    /**
     * Posts one silent notice on [Notices.QUIET] with exact Agreed 2026-12-27 #13 copy:
     * - Title: "You asked for one more reminder: <words>"
     * - Actions: Done / Later
     * - Lock screen public version: "Jarvis reminder" only (no bill words, no Done while locked).
     *   (Sets public version directly instead of [LockScreenNotifications.apply] because bills match
     *   sensitive money words, which would otherwise replace "Jarvis reminder" with "Important reminder".)
     */
    private fun postSilentBillNotice(
        app: Context,
        nm: NotificationManager,
        notifId: Int,
        words: String,
        doneAction: NotificationCompat.Action,
        laterAction: NotificationCompat.Action,
    ) {
        Notices.ensureQuiet(nm)
        val open = PendingIntent.getActivity(
            app,
            notifId,
            Intent(app, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val publicVersion = NotificationCompat.Builder(app, Notices.QUIET)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(BillFollowUp.LOCK_TITLE)
            .setContentText("")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setSilent(true)
            .setSound(null)
            .setVibrate(null)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(laterAction)
            .build()
        val notification = NotificationCompat.Builder(app, Notices.QUIET)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(BillFollowUp.noticeTitle(words))
            .setGroup("bill-followup-$notifId")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setSound(null)
            .setVibrate(null)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(doneAction)
            .addAction(laterAction)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .build()
        runCatching { nm.notify(notifId, notification) }
            .onFailure { JarvisLog.w("BillFollowUps", "notify failed for $notifId", it) }
    }

    private fun scheduleAlarm(context: Context, alarmId: String, atMs: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = alarmIntent(context, alarmId)
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            }
        }.onFailure { JarvisLog.w("BillFollowUps", "schedule failed for $alarmId", it) }
    }

    private fun cancelAlarm(context: Context, alarmId: String) {
        context.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(context, alarmId))
    }

    private fun alarmIntent(context: Context, alarmId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, AgentAlarmReceiver::class.java)
                .setData(Uri.parse("jarvis-alarm:" + Uri.encode(alarmId))),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
