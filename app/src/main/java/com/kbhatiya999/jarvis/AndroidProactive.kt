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
        val audio = context.getSystemService(AudioManager::class.java)
        val nm = context.getSystemService(NotificationManager::class.java)
        val locked = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        val screenOn = context.getSystemService(PowerManager::class.java)?.isInteractive == true
        val ringing = audio.mode == AudioManager.MODE_RINGTONE
        // A call only holds Jarvis back when the person chose that (Active mode, "Speak up during calls"; on by default).
        val call = CallPath.otherCall(audio) && !Settings(context).speakOnCalls
        val dnd = nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        val silent = audio.ringerMode == AudioManager.RINGER_MODE_SILENT
        val headphones = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type in setOf(
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                AudioDeviceInfo.TYPE_USB_HEADSET,
            ) || (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        val battery = context.getSystemService(BatteryManager::class.java)
        val charging = battery?.isCharging == true
        val unmetered = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false
        val speakWhenLocked = Settings(context).speakWhenLocked
        val speakerOk = AndroidPlatform.jarvis(context).active.speakWithoutHeadphones
        val aloudAtAll = AndroidPlatform.jarvis(context).active.speakAloud.aloudAtAll
        val whyNot = when {
            needActive && !ActiveModeService.running -> "active mode is off"
            ringing -> "the phone is ringing"
            call -> "on a call"
            dnd -> "Do Not Disturb is on"
            silent -> "the phone is on silent"
            !aloudAtAll -> "Speak aloud is set to Notifications only" // 110/1.3
            locked && !speakWhenLocked -> "the phone is locked"
            !headphones && !speakerOk -> "no headphones on, and speaking aloud on the speaker is off"
            else -> null
        }
        val notes = buildList {
            if (ringing) add("the phone is ringing")
            if (call) add("on a call")
            if (dnd) add("Do Not Disturb")
            if (!screenOn) add("screen off")
            if (locked) add("locked")
            if (headphones) add("headphones on")
            if (charging) add(Memory.CHARGING)
            if (unmetered) add(Memory.UNMETERED)
        }
        // 30/4.1 the free signals about the person, all read on the phone, none sent anywhere
        val now = System.currentTimeMillis()
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        // 42/1.1 Only trust screenOffSince while ActiveModeService is actually running and watching screen broadcasts.
        val offSince = if (ActiveModeService.running && !screenOn) ActiveModeService.screenOffSince else null
        val asleep = !screenOn && Presence.asleep(offSince?.let { now - it }, charging, hour)
        val percent = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        val carUi = context.getSystemService(UiModeManager::class.java)?.currentModeType == Configuration.UI_MODE_TYPE_CAR
        val carLink = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP && Presence.looksLikeCar(it.productName?.toString()) }
        return Senses(
            canSpeak = whyNot == null, whyNot = whyNot, headphones = headphones, notes = notes,
            asleep = asleep, nextAlarmMs = context.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.triggerTime,
            inUse = screenOn && !locked, car = carUi || carLink,
            batteryLow = Presence.batteryLow(percent, charging),
        )
    }

    override fun snapshot() = com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot(
        call = CallPath.otherCall(context.getSystemService(AudioManager::class.java)),
        doNotDisturb = context.getSystemService(NotificationManager::class.java).currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL,
        screenOffSince = if (!ActiveModeService.running || context.getSystemService(PowerManager::class.java)?.isInteractive == true) null else ActiveModeService.screenOffSince,
        hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY),
    )

    override fun offerTalk(text: String, shown: String, openScreen: String?) {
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
        notify(NOTE_TALK, "Jarvis", shown, listOf(NotificationCompat.Action.Builder(0, "Talk", talk).build(), replyAction()), tap, allowFullScreenStage = true)
    }

    override fun offerHandOff(prompt: String) {
        // 36/3.1 The request waits in the tray; the tap opens the Gemini tab, the one place that hands it over (nothing is copied or opened from a notification).
        val tab = PendingIntent.getActivity(
            context, REQ_COPY,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, "gemini").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        notify(NOTE_TALK, "Jarvis: this needs a deeper look", "It is queued. Tap to open the Gemini tab and hand it over.",
            listOf(NotificationCompat.Action.Builder(0, "Open the Gemini tab", tab).build()), tab)
    }

    override fun answer(text: String) = notify(NOTE_TALK, "Jarvis", text, listOf(replyAction()))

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
    ) {
        if (AndroidPlatform.denied(Capability.NOTIFY, context) != null) return // 115/1.1 blocked by active mode
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Jarvis speaking up", NotificationManager.IMPORTANCE_HIGH))
        val open = tap ?: PendingIntent.getActivity(
            context, REQ_OPEN,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val settings = AndroidPlatform.jarvis(context).memory.settings
        val plugin = settings.activePersonaPlugin()
        val purpose = explicitPurpose ?: inferStagePurpose(title, text)
        val shownTitle = if (plugin.id == com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID) title else "${plugin.badgeLabel ?: plugin.displayName} · $title"
        val shownText = text
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(shownTitle)
            .setContentText(shownText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(shownText))
            .setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
        if (allowFullScreenStage && plugin.id != com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID) {
            val stagePi = PendingIntent.getActivity(
                context,
                REQ_STAGE,
                FullScreenPersonaAlertActivity.intent(context, purpose, title, text),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            b.setFullScreenIntent(stagePi, true)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
        }
        actions.forEach { b.addAction(it) }
        try {
            nm.notify(id, b.build())
            if (allowFullScreenStage) ReminderCard.show(context, title, text) // 112/1.1 over other apps while the phone is in use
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
        if (AndroidPlatform.paymentOn(context)) { // 115/1.1 Payment mode: tell the user instead of dropping silently in ReplyWorker
            Toast.makeText(context.applicationContext, "Payment mode is on: reply was not sent.", Toast.LENGTH_LONG).show()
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


