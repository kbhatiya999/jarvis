package com.kbhatiya999.jarvis

import android.app.Activity
import android.app.AlarmManager
import android.app.UiModeManager
import android.content.res.Configuration
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.kbhatiya999.jarvis.core.Capability
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.Presence
import com.kbhatiya999.jarvis.core.memory.ProactiveHost
import com.kbhatiya999.jarvis.core.memory.Senses
import com.kbhatiya999.jarvis.domain.NudgePolicy
import com.kbhatiya999.jarvis.domain.PrivacyPolicy
import kotlinx.coroutines.runBlocking

/**
 * Android's half of Jarvis speaking up on its own: what the phone senses right now (a call, Do Not Disturb, a locked screen, headphones, the
 * charger), and how a talk reaches the person when it cannot be spoken (a notification with Talk and an inline Reply). Raw signals stay here;
 * only the plain summary goes to the model.
 */
class AndroidProactive(private val context: Context) : ProactiveHost {
    override val asksFirst: Boolean get() = true

    override fun senses(): Senses = read(needActive = true)

    /** 112/1.1 The same facts for the reminder card, which does not need active mode. */
    fun sensesForCard(): Senses = read(needActive = false)

    private fun read(needActive: Boolean): Senses {
        val ctx = VoiceSnapshot.of(context, needActive = needActive)
        val decision = com.kbhatiya999.jarvis.core.VoicePolicy.decide(
            com.kbhatiya999.jarvis.core.VoiceRequest(com.kbhatiya999.jarvis.core.VoiceKind.SENSE_CHECK, needActive = needActive),
            ctx,
        )
        val whyNot = if (decision.allowed) null else decision.reason // 116/1.1
        val audio = context.getSystemService(AudioManager::class.java)
        val battery = context.getSystemService(BatteryManager::class.java)
        val charging = battery?.isCharging == true
        val unmetered = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false
        val call = ctx.inCall && !ctx.speakOnCalls
        val notes = buildList {
            if (ctx.ringing) add("the phone is ringing")
            if (call) add("on a call")
            if (ctx.dnd) add("Do Not Disturb")
            if (!ctx.screenOn) add("screen off")
            if (ctx.locked) add("locked")
            if (ctx.headphones) add("headphones on")
            if (charging) add(Memory.CHARGING)
            if (unmetered) add(Memory.UNMETERED)
        }
        // 30/4.1 the free signals about the person, all read on the phone, none sent anywhere
        val now = System.currentTimeMillis()
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        // 42/1.1 Only trust screenOffSince while ActiveModeService is actually running and watching screen broadcasts.
        val offSince = if (ActiveModeService.running && !ctx.screenOn) ActiveModeService.screenOffSince else null
        val asleep = !ctx.screenOn && Presence.asleep(offSince?.let { now - it }, charging, hour)
        val percent = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val carUi = context.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_CAR
        val carLink = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && Presence.looksLikeCar(it.productName?.toString()) }
        return Senses(
            canSpeak = decision.allowed, whyNot = whyNot, headphones = ctx.headphones, notes = notes,
            asleep = asleep, nextAlarmMs = context.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime,
            inUse = ctx.screenOn && !ctx.locked, car = carUi || carLink,
            batteryLow = Presence.batteryLow(percent, charging),
        )
    }

    override fun snapshot() = com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot(
        call = CallPath.otherCall(context.getSystemService(AudioManager::class.java)),
        doNotDisturb = context.getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL,
        screenOffSince = if (!ActiveModeService.running || context.getSystemService(PowerManager::class.java)?.isInteractive == true) null else ActiveModeService.screenOffSince,
        hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY),
    )

    override fun offerTalk(text: String, shown: String, openScreen: String?) =
        talkNotice(text, shown, openScreen, PrivacyPolicy.isSensitive(null, text, shown))

    override fun offerPrivateTalk(text: String, shown: String, openScreen: String?) = talkNotice(text, shown, openScreen, true)

    private fun talkNotice(text: String, shown: String, openScreen: String?, sensitive: Boolean) {
        val talk = PendingIntent.getActivity(
            context, REQ_TALK,
            Intent(context, TalkActivity::class.java).putExtra(TalkActivity.EXTRA_CONTEXT, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val tap = openScreen?.let { screen ->
            PendingIntent.getActivity(
                context, REQ_OPEN_SCREEN,
                Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        notify(NOTE_TALK, "Jarvis", shown, listOf(NotificationCompat.Action.Builder(0, "Talk", talk).build(), replyAction()), tap, allowFullScreenStage = true, sensitive = sensitive)
    }

    override fun offerHandOff(prompt: String) {
        // 36/3.1 The request waits in the tray; the tap opens the Gemini tab, the one place that hands it over (nothing is copied or opened from a notification).
        val tab = PendingIntent.getActivity(
            context, REQ_COPY,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, "gemini").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        notify(NOTE_TALK, "Jarvis: this needs a deeper look", "It is queued. Tap to open Send to Gemini and review it.",
            listOf(NotificationCompat.Action.Builder(0, "Send to Gemini", tab).build()), tab)
    }

    override fun answer(text: String) = notify(NOTE_TALK, "Jarvis", text, listOf(replyAction()), sensitive = PrivacyPolicy.isSensitive(null, text))

    private fun replyAction(): NotificationCompat.Action {
        val reply = PendingIntent.getBroadcast(
            context, REQ_REPLY, Intent(context, WakeReplyReceiver::class.java),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT, // mutable: the system fills in the typed reply
        )
        return NotificationCompat.Action.Builder(0, "Reply", reply)
            .addRemoteInput(RemoteInput.Builder(KEY_REPLY).setLabel("Your answer").build())
            .setAllowGeneratedReplies(false)
            .build()
    }

    private fun notify(
        id: Int,
        title: String,
        text: String,
        actions: List<NotificationCompat.Action>,
        tap: PendingIntent? = null,
        allowFullScreenStage: Boolean = false,
        explicitPurpose: com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose? = null,
        sensitive: Boolean? = null,
    ) {
        if (AndroidPlatform.denied(Capability.NOTIFY, context) != null) return // 115/1.1 blocked by active mode
        // 145/40.116 Pause proactive persona/coaching notices for 24 h after a heavy moment.
        if (HeavyMomentStore.isCoachingPaused(context)) return
        val nm = context.getSystemService(NotificationManager::class.java)
        // 145/40.117 Inside quiet hours, other app notices stay silent (no sound, vibration, full screen, or overlay).
        val inQuiet = VoiceSnapshot.isQuietHourAt(context, System.currentTimeMillis())
        val targetChannel = if (inQuiet) Notices.QUIET else CHANNEL
        if (inQuiet) Notices.ensureQuiet(nm) else nm.createNotificationChannel(NotificationChannel(CHANNEL, "Jarvis speaking up", NotificationManager.IMPORTANCE_HIGH))
        val open = tap ?: PendingIntent.getActivity(
            context, REQ_OPEN,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val settings = AndroidPlatform.jarvis(context).memory.settings
        val plugin = settings.activePersonaPlugin()
        val purpose = explicitPurpose ?: inferStagePurpose(title, text)
        val shownTitle = if (!FanExtras.on(context) || plugin.id == com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID) title else "${plugin.badgeLabel ?: plugin.displayName} · $title"
        val shownText = text
        val isSensitive = sensitive ?: PrivacyPolicy.isSensitive(null, title, text)
        val b = NotificationCompat.Builder(context, targetChannel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(shownTitle)
            .setContentText(shownText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(shownText))
            .setContentIntent(open)
            .setGroup(NudgePolicy.NUDGE_GROUP_KEY)
            .setAutoCancel(true)
            .apply {
                if (inQuiet) {
                    setPriority(NotificationCompat.PRIORITY_LOW)
                    setSound(null)
                    setVibrate(null)
                }
            }
        LockScreenNotifications.apply(context, b, targetChannel, isSensitive)
        if (!inQuiet && allowFullScreenStage && plugin.id != com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID) {
            val stagePi = PendingIntent.getActivity(
                context,
                REQ_STAGE,
                FullScreenPersonaAlertActivity.intent(context, purpose, title, text).putExtra(FullScreenPersonaAlertActivity.EXTRA_SENSITIVE, isSensitive),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            b.setFullScreenIntent(stagePi, true)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
        }
        actions.forEach { b.addAction(it) }
        try {
            nm.notify(id, b.build())
            val summary = NotificationCompat.Builder(context, targetChannel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("Jarvis")
                .setContentText("Notifications")
                .setGroup(NudgePolicy.NUDGE_GROUP_KEY)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setContentIntent(open)
                .setAutoCancel(true)
            LockScreenNotifications.apply(context, summary, targetChannel, sensitive = false)
            nm.notify(NudgePolicy.NUDGE_SUMMARY_ID, summary.build())
            if (!inQuiet && allowFullScreenStage) ReminderCard.show(context, title, text) // 112/1.1 over other apps while the phone is in use
        } catch (e: SecurityException) {
            JarvisLog.w("Proactive", "notifications are not allowed", e)
        }
    }

    private fun inferStagePurpose(title: String, text: String): com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose {
        val low = "$title $text".lowercase()
        return when {
            "deadline" in low || "cutoff" in low || "overdue" in low || "due" in low || "overrun" in low ->
                com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose.URGENCY_NUDGE
            "morning" in low || "wake" in low ->
                com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose.WAKE_GREETING
            "done" in low || "completed" in low ->
                com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose.CELEBRATION_DONE
            else -> com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose.RANDOM_STAGE
        }
    }

    companion object {
        const val CHANNEL = "speaking_up"
        const val KEY_REPLY = "reply"
        const val NOTE_TALK = 4201
        private const val REQ_TALK = 41; private const val REQ_REPLY = 42; private const val REQ_COPY = 43; private const val REQ_OPEN = 44; private const val REQ_OPEN_SCREEN = 45; private const val REQ_STAGE = 46

        /** Plan 75b (#34): Post a real `setFullScreenIntent` Stage Alert notification (or preview directly when unlocked). */
        fun postPersonaStageAlert(
            context: Context,
            purpose: com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose,
            title: String,
            body: String,
        ) {
            if (AndroidPlatform.denied(Capability.NOTIFY, context) != null) return // 115/1.1 blocked by active mode
            // 145/40.116 Pause proactive persona/coaching notices for 24 h after a heavy moment.
            if (HeavyMomentStore.isCoachingPaused(context)) return
            AndroidProactive(context).notify(
                NOTE_TALK,
                title,
                body,
                emptyList(),
                allowFullScreenStage = true,
                explicitPurpose = purpose,
            )
        }
    }
}

/** A reply typed into a "Jarvis" notification: answered in the background (a model run takes many seconds), the answer comes back as a notification. */
class WakeReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(AndroidProactive.KEY_REPLY)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        // 145/40.116 Heavy-moment safeguard on notification reply: stop before any network/model/memory call; put words in draft.
        if (HeavyMomentStore.triggerIfHeavy(
                context = context.applicationContext,
                rawWords = text,
                putInDraft = true,
                launchActivity = true,
            )
        ) {
            return
        }
        if (AndroidPlatform.paymentOn(context)) { // 115/1.1 Payment mode: tell the user instead of dropping silently in ReplyWorker
            Toast.makeText(context.applicationContext, "Stopped while paying: reply was not sent.", Toast.LENGTH_LONG).show()
            return
        }
        // Show at once that it was taken, so the notification's spinner stops.
        AndroidProactive(context).answer("Working on it…")
        WorkManager.getInstance(context).enqueue(
            OneTimeWorkRequestBuilder<ReplyWorker>()
                .setInputData(Data.Builder().putString(ReplyWorker.KEY_TEXT, text).build())
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build(),
        )
    }
}

class ReplyWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        if (AndroidPlatform.payment) return Result.success() // 107/1.1 Payment mode: nothing is posted
        val text = inputData.getString(KEY_TEXT) ?: return Result.success()
        runBlocking(kotlinx.coroutines.Dispatchers.Main) {
            if (AndroidPlatform.paymentOn(applicationContext)) return@runBlocking // 107/1.1 Payment mode: nothing is posted
            AndroidPlatform.jarvis(applicationContext).memory.replyFromNotification(text)
        }
        return Result.success()
    }

    override fun getForegroundInfo(): ForegroundInfo = thinking(applicationContext)

    companion object {
        const val KEY_TEXT = "text"
    }
}

/**
 * The alarm of a wake-up: thinking takes many seconds (reading memory, a model call), longer than a broadcast may run, so it runs as expedited
 * work and the process stays alive until the wake is done.
 */
class WakeWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        if (AndroidPlatform.payment) return Result.success() // 107/1.1 Payment mode: nothing is posted
        val id = inputData.getString(KEY_ID) ?: return Result.success()
        runBlocking(kotlinx.coroutines.Dispatchers.Main) {
            val job = AgentAndroid.onWakeAlarm(applicationContext, id)
            job?.join()
        }
        return Result.success()
    }

    override fun getForegroundInfo(): ForegroundInfo = thinking(applicationContext)

    companion object {
        const val KEY_ID = "id"

        fun enqueue(context: Context, id: String) {
            WorkManager.getInstance(context).enqueue(
                OneTimeWorkRequestBuilder<WakeWorker>()
                    .setInputData(Data.Builder().putString(KEY_ID, id).build())
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build(),
            )
        }
    }
}

/** Only on Android 11 and older, where expedited work runs as a foreground service: a quiet notification while Jarvis thinks. */
private fun thinking(context: Context): ForegroundInfo {
    val nm = context.getSystemService(NotificationManager::class.java)
    nm.createNotificationChannel(NotificationChannel("thinking", "Jarvis thinking", NotificationManager.IMPORTANCE_MIN))
    val n = NotificationCompat.Builder(context, "thinking").setSmallIcon(R.drawable.ic_notification).setContentTitle("Jarvis is thinking").setOngoing(true).build()
    return ForegroundInfo(4202, n)
}


