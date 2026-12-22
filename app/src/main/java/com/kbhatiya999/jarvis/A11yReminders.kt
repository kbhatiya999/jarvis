package com.kbhatiya999.jarvis

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings as AndroidSettings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 72/1.4, 72/1.6, 72/1.8 Manages the silent standing OFF notification (`a11y-off-v1`),
 * inexact `AlarmManager.setAndAllowWhileIdle` ladder reminders (`a11y-remind-v1`, no sound/vibration,
 * capped at 4 heads-ups, respecting 22:30–07:00 quiet hours and DND), and "Still paying" snooze.
 */
internal object A11yReminders {
    private const val OFF_CHANNEL = "a11y-off-v1"
    private const val REMIND_CHANNEL = "a11y-remind-v1"
    private const val OFF_NOTIFICATION_ID = 12
    private const val TEN_MIN_MS = 10 * 60_000L
    private const val SIXTY_MIN_MS = 60 * 60_000L
    private const val THIRTY_MIN_MS = 30 * 60_000L
    private const val MAX_HEADSUPS = 4
    private const val QUIET_START_MIN = 22 * 60 + 30
    private const val QUIET_END_MIN = 7 * 60
    const val ACTION_STILL_PAYING = "com.kbhatiya999.jarvis.ACTION_A11Y_STILL_PAYING"
    const val ACTION_REMINDER_ALARM = "com.kbhatiya999.jarvis.ACTION_A11Y_REMINDER_ALARM"

    private val hhmmFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

    /** 72/1.4 Posts the silent, dismissible standing notification while Accessibility is OFF. */
    fun postStandingOff(context: Context, sinceMs: Long, sinceBoot: Boolean) {
        if (AndroidPlatform.paymentOn(context)) return // 107/1.1 Payment mode: nothing is posted
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannels(nm)
        val notification = buildOffNotification(context, OFF_CHANNEL, sinceMs, sinceBoot, headsUp = false)
        nm.notify(OFF_NOTIFICATION_ID, notification)
    }

    /** 72/1.6 Posts a silent heads-up reminder if interactive, unlocked, outside quiet hours, outside DND, and under cap. */
    private fun postHeadsUp(context: Context, sinceMs: Long, sinceBoot: Boolean): Boolean {
        if (AndroidPlatform.paymentOn(context)) return false // 107/1.1 Payment mode: nothing is posted
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannels(nm)
        // Cancel first so SystemUI re-binds to the HIGH-importance channel without leaving a duplicate.
        nm.cancel(OFF_NOTIFICATION_ID)
        val notification = buildOffNotification(context, REMIND_CHANNEL, sinceMs, sinceBoot, headsUp = true)
        nm.notify(OFF_NOTIFICATION_ID, notification)
        return true
    }

    /** 72/1.4, 72/1.6 Cancels the OFF notification and any scheduled reminder alarms when Accessibility comes ON. */
    fun cancelAll(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(OFF_NOTIFICATION_ID)
        cancelAlarm(context)
    }

    /** 72/1.6 Schedules the next inexact alarm (`setAndAllowWhileIdle`) for dot ladder crossing and/or heads-up reminder. */
    fun scheduleNext(context: Context, sinceMs: Long, force: Boolean = false) {
        if (AndroidPlatform.paymentOn(context)) return // 107/1.1 Payment mode: nothing is posted
        if (GeminiAccountWatcher.isEnabled(context)) {
            cancelAlarm(context)
            return
        }
        val now = System.currentTimeMillis()
        val existingAt = A11yState.nextAlarmAt(context)
        if (!force && existingAt > now) return

        val count = A11yState.headsupCount(context)
        val snoozeUntil = A11yState.snoozeUntil(context)
        val nextAt = computeNextAlarmAt(now, sinceMs, count, snoozeUntil)
        if (nextAt == null) {
            cancelAlarm(context)
            return
        }
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextAt, alarmPendingIntent(context))
        A11yState.setNextAlarmAt(context, nextAt)
    }

    /** 72/1.6 Handles an alarm firing: resyncs dot first, then posts heads-up if eligible, and schedules next alarm. */
    fun onAlarmFired(context: Context) {
        if (AndroidPlatform.paymentOn(context)) return // 107/1.1 Payment mode: nothing is posted
        A11yState.reconcile(context)
        val state = A11yState.current
        if (state !is A11yUi.Off) {
            cancelAll(context)
            return
        }
        val now = System.currentTimeMillis()
        val elapsed = (now - state.sinceMs).coerceAtLeast(0L)
        val count = A11yState.headsupCount(context)
        val snoozeUntil = A11yState.snoozeUntil(context)
        if (elapsed >= TEN_MIN_MS && count < MAX_HEADSUPS && now >= snoozeUntil && canPostHeadsUpNow(context, now)) {
            if (postHeadsUp(context, state.sinceMs, state.sinceBoot)) {
                A11yState.incrementHeadsupCount(context)
            }
        }
        scheduleNext(context, state.sinceMs, force = true)
    }

    /** 72/1.6 Bonus unlock path: at most one heads-up per 30 min while OFF past 10 min. */
    fun onUserPresent(context: Context) {
        val state = A11yState.current
        if (state !is A11yUi.Off) return
        val now = System.currentTimeMillis()
        val elapsed = (now - state.sinceMs).coerceAtLeast(0L)
        if (elapsed < TEN_MIN_MS) return
        if (A11yState.headsupCount(context) >= MAX_HEADSUPS) return
        if (now < A11yState.snoozeUntil(context)) return
        if (now - A11yState.lastUserPresentHeadsupAt(context) < THIRTY_MIN_MS) return
        if (!canPostHeadsUpNow(context, now)) return

        if (postHeadsUp(context, state.sinceMs, state.sinceBoot)) {
            A11yState.setLastUserPresentHeadsupAt(context, now)
            A11yState.incrementHeadsupCount(context)
            scheduleNext(context, state.sinceMs, force = true)
        }
    }

    /** 72/1.4, 72/1.6 Snoozes the next heads-up reminder 30 min without resetting `a11y_off_since` or the dot ladder. */
    fun onStillPaying(context: Context) {
        A11yState.ensureInit(context)
        if (GeminiAccountWatcher.isEnabled(context)) {
            cancelAll(context)
            return
        }
        val now = System.currentTimeMillis()
        A11yState.setSnoozeUntil(context, now + THIRTY_MIN_MS)
        val state = A11yState.current
        val sinceMs = (state as? A11yUi.Off)?.sinceMs ?: A11yState.offSnapshot(context).sinceMs
        val sinceBoot = (state as? A11yUi.Off)?.sinceBoot ?: A11yState.offSnapshot(context).sinceBoot
        // Dismiss any active heads-up banner and restore silent standing notification.
        context.getSystemService(NotificationManager::class.java)?.cancel(OFF_NOTIFICATION_ID)
        postStandingOff(context, sinceMs, sinceBoot)
        scheduleNext(context, sinceMs, force = true)
    }

    private fun computeNextAlarmAt(now: Long, sinceMs: Long, headsupCount: Int, snoozeUntil: Long): Long? {
        val t10 = sinceMs + TEN_MIN_MS
        val t60 = sinceMs + SIXTY_MIN_MS
        if (headsupCount >= MAX_HEADSUPS) {
            return if (now < t60) t60 else null
        }
        val base = when {
            now < t10 -> t10
            headsupCount == 0 -> if (now < t60) minOf(t60, now + THIRTY_MIN_MS) else now + THIRTY_MIN_MS
            now < t60 -> t60
            else -> now + THIRTY_MIN_MS
        }
        val afterSnooze = maxOf(base, snoozeUntil)
        val nextHeadsUpAt = if (isQuietHours(afterSnooze)) nextQuietEndMs(afterSnooze) else afterSnooze
        // Ensure dot ladder milestones (10m amber, 60m red) still trigger a dot resync even during snooze/quiet hours.
        if (now < t10 && t10 < nextHeadsUpAt) return t10
        if (now < t60 && t60 < nextHeadsUpAt) return t60
        return nextHeadsUpAt
    }

    private fun canPostHeadsUpNow(context: Context, now: Long): Boolean {
        if (AndroidPlatform.paymentOn(context)) return false // 107/1.1 Payment mode: nothing is posted
        val pm = context.getSystemService(PowerManager::class.java)
        val km = context.getSystemService(KeyguardManager::class.java)
        if (pm?.isInteractive != true || km?.isKeyguardLocked == true) return false
        if (isQuietHours(now)) return false
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm != null && nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) return false
        return true
    }

    private fun isQuietHours(atMs: Long): Boolean {
        val zdt = Instant.ofEpochMilli(atMs).atZone(ZoneId.systemDefault())
        val minuteOfDay = zdt.hour * 60 + zdt.minute
        return minuteOfDay >= QUIET_START_MIN || minuteOfDay < QUIET_END_MIN
    }

    private fun nextQuietEndMs(atMs: Long): Long {
        val zone = ZoneId.systemDefault()
        val zdt = Instant.ofEpochMilli(atMs).atZone(zone)
        val minuteOfDay = zdt.hour * 60 + zdt.minute
        val targetDate = if (minuteOfDay < QUIET_END_MIN) zdt.toLocalDate() else zdt.toLocalDate().plusDays(1)
        return targetDate.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
    }

    private fun ensureChannels(nm: NotificationManager) {
        nm.createNotificationChannel(
            NotificationChannel(OFF_CHANNEL, "Accessibility off", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(REMIND_CHANNEL, "Accessibility reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    private fun buildOffNotification(
        context: Context,
        channelId: String,
        sinceMs: Long,
        sinceBoot: Boolean,
        headsUp: Boolean,
    ): android.app.Notification {
        val hhmm = Instant.ofEpochMilli(sinceMs).atZone(ZoneId.systemDefault()).toLocalTime().format(hhmmFormatter)
        val title = "Accessibility off since $hhmm"
        val text = if (sinceBoot) {
            "Off since boot. Jarvis cannot wake you or hand over until it is on."
        } else {
            "Jarvis cannot wake you or hand over until it is on."
        }
        val turnOnIntent = PendingIntent.getActivity(
            context,
            14,
            Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stillPayingIntent = PendingIntent.getBroadcast(
            context,
            15,
            Intent(context, A11yOffReceiver::class.java).setAction(ACTION_STILL_PAYING),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_a11y_status_off)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(false)
            .setAutoCancel(false)
            .setSound(null)
            .setVibrate(longArrayOf())
            .setDefaults(0)
            .setSilent(!headsUp)
            .setOnlyAlertOnce(!headsUp)
            .setPriority(if (headsUp) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_LOW)
            .setContentIntent(turnOnIntent)
            .addAction(0, "Turn on", turnOnIntent)
            .addAction(0, "Still paying", stillPayingIntent)
            .build()
    }

    private fun cancelAlarm(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java)
        am?.cancel(alarmPendingIntent(context))
        A11yState.setNextAlarmAt(context, 0L)
    }

    private fun alarmPendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        17,
        Intent(context, A11yReminderReceiver::class.java).setAction(ACTION_REMINDER_ALARM),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** 72/1.4 Handles the "Still paying" action on the OFF notification / heads-up reminder. */
class A11yOffReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == A11yReminders.ACTION_STILL_PAYING) {
            A11yReminders.onStillPaying(context)
        }
    }
}

/** 72/1.6 Handles the inexact `setAndAllowWhileIdle` ladder/reminder alarm. */
class A11yReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        A11yReminders.onAlarmFired(context)
    }
}

/** 72/1.8 Re-reads Accessibility state, restores off-since stamp (or boot time), re-arms alarms, and resyncs dot/notification after boot or app update. */
class A11yRearmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            A11yState.onBootOrReplace(context)
        }
    }
}
