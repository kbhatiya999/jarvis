package com.kbhatiya999.jarvis

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.kbhatiya999.jarvis.core.ListenMode
import com.kbhatiya999.jarvis.core.PaymentMode
import com.kbhatiya999.jarvis.core.SetupGate

/**
 * 107/1.1 Entering and leaving Payment mode. While it is on, Jarvis listens to nothing, posts nothing and reads nothing from other apps (the pause checks read
 * `AndroidPlatform.payment`); the one thing it posts is its own quiet standing notice, with Exit and +30 min. Nothing here uses the microphone, and leaving never
 * switches listening on by itself: only a tap or a "yes" does, and only if the gate (`SetupGate.gate`) says the permissions are there.
 */
internal object PaymentSwitch {
    private const val CHANNEL = "payment-mode-v1"
    private const val NOTICE_ID = 7107
    private const val OVER_ID = 7108
    const val ACTION_EXIT = "com.kbhatiya999.jarvis.PAYMENT_EXIT"
    const val ACTION_PLUS = "com.kbhatiya999.jarvis.PAYMENT_PLUS_30"
    const val ACTION_TIMER = "com.kbhatiya999.jarvis.PAYMENT_TIMER"
    const val ACTION_BACK_ON = "com.kbhatiya999.jarvis.PAYMENT_BACK_ON"

    /** Turns Payment mode on; [minutes] 15 or 30 sets a timer, 0 means none. */
    fun enter(context: Context, minutes: Int) {
        val app = context.applicationContext
        val jarvis = AndroidPlatform.jarvis(app)
        val s = jarvis.memory.settings
        if (s.paymentMode) return
        val listening = ListenMode.of(jarvis.active.enabled && ActiveModeService.running, jarvis.active.hyper)
        s.paymentSavedListen = PaymentMode.encode(listening)
        s.paymentOverPending = false
        s.paymentUntilMs = PaymentMode.untilMs(System.currentTimeMillis(), minutes)
        s.paymentMode = true
        AndroidPlatform.setPaymentNow(true)
        // listening stops at once, not after the talk
        jarvis.active.hyper = false
        jarvis.active.enabled = false
        ActiveModeService.stopForPayment(app)
        LockedVoiceTrialRunner.holdForPayment(app)
        CoachVoiceRunner.stopForPayment(app)
        MicHub.stopAll()
        GeminiAccountWatcher.onEnterPayment()
        SongPlaybackService.stopIfPaymentMode(app)
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            VoiceChatService.onStopRequested?.invoke()
        } else {
            android.os.Handler(android.os.Looper.getMainLooper()).post { VoiceChatService.onStopRequested?.invoke() }
        }
        VoiceChatService.stop(app)
        PersonaAudioVault.stopPlayback()
        val nm = app.getSystemService(NotificationManager::class.java)
        val keep = android.app.Notification.FLAG_ONGOING_EVENT or android.app.Notification.FLAG_FOREGROUND_SERVICE
        // 144/1.2 unread reminders stay in the shade: switching Payment mode on is not having dealt with them
        val reminders = setOf(CalendarAlarms.CHANNEL, AndroidProactive.CHANNEL, Notices.RINGING, Notices.VIBRATE_ONLY, FaintAlarms.CHANNEL)
        nm.activeNotifications.filter { n -> n.notification.flags and keep == 0 && n.notification.channelId !in reminders }.forEach { n -> nm.cancel(n.tag, n.id) }
        LeaveAlarms.onEnterPayment(app) // D-126: silence already-sounding alerts and repost vibrate-only
        nm.cancel(OVER_ID)
        schedule(app, s.paymentUntilMs)
        showNotice(app, s.paymentUntilMs)
    }

    /** Turns it off. With [restore] the saved listening comes back through the gate; the result says what stopped it, if anything. */
    fun exit(context: Context, restore: Boolean): PaymentMode.Restore {
        val app = context.applicationContext
        val jarvis = AndroidPlatform.jarvis(app)
        val s = jarvis.memory.settings
        s.paymentMode = false
        AndroidPlatform.setPaymentNow(false)
        s.paymentUntilMs = 0L
        s.paymentOverPending = false
        schedule(app, 0L)
        val nm = app.getSystemService(NotificationManager::class.java)
        nm.cancel(NOTICE_ID); nm.cancel(OVER_ID)
        MissedReminders.afterPayment(app) // 144/1.1
        LeaveAlarms.afterPayment(app) // D-126
        return if (restore) restoreListening(app) else PaymentMode.Restore(ListenMode.OFF, emptyList())
    }

    /** "+30 min" on the standing notice. */
    fun plusThirty(context: Context) {
        val app = context.applicationContext
        val s = AndroidPlatform.jarvis(app).memory.settings
        if (!s.paymentMode) return
        s.paymentUntilMs = PaymentMode.extended(s.paymentUntilMs, System.currentTimeMillis())
        schedule(app, s.paymentUntilMs)
        showNotice(app, s.paymentUntilMs)
    }

    /** The timer ran out: Payment mode is over, and one quiet notice asks "Want me back?". Listening is not switched on by itself. */
    fun timerEnded(context: Context) {
        val app = context.applicationContext
        val s = AndroidPlatform.jarvis(app).memory.settings
        if (!PaymentMode.expired(s.paymentMode, s.paymentUntilMs, System.currentTimeMillis())) return
        s.paymentMode = false
        AndroidPlatform.setPaymentNow(false)
        s.paymentUntilMs = 0L
        val saved = PaymentMode.decode(s.paymentSavedListen)
        s.paymentOverPending = saved != ListenMode.OFF
        app.getSystemService(NotificationManager::class.java).cancel(NOTICE_ID)
        val b = base(app, "Ready to start again").setContentText(if (saved == ListenMode.OFF) "Jarvis is back." else "Start listening again?").setAutoCancel(true)
        if (saved != ListenMode.OFF) b.addAction(0, PaymentMode.START_AGAIN, action(app, ACTION_BACK_ON))
        app.getSystemService(NotificationManager::class.java).notify(OVER_ID, b.build())
        MissedReminders.afterPayment(app) // 144/1.1
        LeaveAlarms.afterPayment(app) // D-126
    }

    /** 144/1.1 A restart drops the Payment mode timer too: set it again, or end the mode if it ran out meanwhile. */
    fun rearmTimer(context: Context) {
        val app = context.applicationContext
        val s = AndroidPlatform.jarvis(app).memory.settings
        if (!s.paymentMode || s.paymentUntilMs <= 0) return
        if (PaymentMode.expired(s.paymentMode, s.paymentUntilMs, System.currentTimeMillis())) timerEnded(app) else schedule(app, s.paymentUntilMs)
    }

    /** "Yes" to "Want me back?". */
    fun backOn(context: Context) {
        val app = context.applicationContext
        val s = AndroidPlatform.jarvis(app).memory.settings
        s.paymentOverPending = false
        app.getSystemService(NotificationManager::class.java).cancel(OVER_ID)
        restoreListening(app)
    }

    /** Called when the app opens: if the timer ran out while the process was gone, end the mode now. */
    fun settleIfExpired(context: Context) = timerEnded(context)

    private fun restoreListening(app: Context): PaymentMode.Restore {
        val jarvis = AndroidPlatform.jarvis(app)
        val s = jarvis.memory.settings
        val saved = PaymentMode.decode(s.paymentSavedListen)
        val r = PaymentMode.restore(saved, facts(app, s.geminiHomeConfirmed))
        if (r.mode != ListenMode.OFF) {
            jarvis.active.hyper = r.mode == ListenMode.HYPER
            jarvis.active.enabled = true
            ActiveModeService.start(app)
        } else if (r.missing.isNotEmpty()) {
            val why = r.missing.joinToString(", ") { it.title }
            app.getSystemService(NotificationManager::class.java).notify(
                OVER_ID,
                base(app, "Jarvis is back").setContentText("Listening is still off. Still needed: $why. Open Jarvis to set it up.").setAutoCancel(true).build(),
            )
        }
        return r
    }

    /** What the phone says now, for the gate. Only the facts the listening features read matter here. */
    private fun facts(app: Context, geminiHomeConfirmed: Boolean): SetupGate.Facts {
        val p = readPermissionStatus(app)
        return SetupGate.Facts(
            microphone = p.microphone, notifications = p.notifications, notificationAccess = p.notificationAccess, accessibility = p.accessibility, battery = p.batteryUnrestricted,
            assistantApp = SelfCheck.assistantAppInstalled(app), homeApp = SelfCheck.homeAppInstalled(app), geminiHomeConfirmed = geminiHomeConfirmed, routineWoke = RoutineWakeStore.everWoke(app),
        )
    }

    private fun channel(app: Context) {
        val c = NotificationChannel(CHANNEL, PaymentMode.TITLE, NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null); enableVibration(false) }
        app.getSystemService(NotificationManager::class.java).createNotificationChannel(c)
    }

    private fun base(app: Context, title: String): NotificationCompat.Builder {
        channel(app)
        val open = PendingIntent.getActivity(app, 7107, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setSilent(true).setContentIntent(open)
    }

    private fun action(app: Context, action: String): PendingIntent =
        PendingIntent.getBroadcast(app, action.hashCode(), Intent(app, PaymentReceiver::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun showNotice(app: Context, untilMs: Long) {
        val detail = PaymentMode.stoppedLine(com.kbhatiya999.jarvis.living.FirstPiece.on(app))
        val b = base(app, PaymentMode.TITLE_ON)
            .setContentText(PaymentMode.STOPPED_SHORT)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setOngoing(true)
            .addAction(0, PaymentMode.START_AGAIN, action(app, ACTION_EXIT))
            .addAction(0, "+30 min", action(app, ACTION_PLUS))
        if (untilMs > 0) b.setWhen(untilMs).setUsesChronometer(true).setChronometerCountDown(true).setShowWhen(true)
        app.getSystemService(NotificationManager::class.java).notify(NOTICE_ID, b.build())
    }

    private fun schedule(app: Context, untilMs: Long) {
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(app, ACTION_TIMER.hashCode(), Intent(app, PaymentReceiver::class.java).setAction(ACTION_TIMER), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (untilMs <= 0) am.cancel(pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, untilMs, pi)
    }
}

/** 107/1.1 The buttons on Payment mode's notices, and its timer. Not exported. */
class PaymentReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            PaymentSwitch.ACTION_EXIT -> PaymentSwitch.exit(context, restore = true)
            PaymentSwitch.ACTION_PLUS -> PaymentSwitch.plusThirty(context)
            PaymentSwitch.ACTION_TIMER -> PaymentSwitch.timerEnded(context)
            PaymentSwitch.ACTION_BACK_ON -> PaymentSwitch.backOn(context)
        }
    }
}
