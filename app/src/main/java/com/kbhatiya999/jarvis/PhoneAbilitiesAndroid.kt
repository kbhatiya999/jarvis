package com.kbhatiya999.jarvis

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.domain.LockedVoiceTrial
import com.kbhatiya999.jarvis.domain.PhoneAbilities
import kotlinx.coroutines.delay

/**
 * 145/40.136 (V1, ADR-046): The single Android adapter that builds [PhoneAbilities.FactsSnapshot]
 * from real device facts, owns the offline speech-model download, announces state changes through
 * [SystemVoice] (honoring existing quiet/payment/call/DND holds and never speaking over a talk or
 * busy voice), vibrates + shows text when media volume is 0, and alerts once per cause if the
 * listener stops while it should be on.
 *
 * Privacy: everything stays on the phone; never logs audio or spoken words.
 */
object PhoneAbilitiesController {
    private const val TAG = "Abilities"
    private const val PREFS = "jarvis_hearing_state"
    private const val KEY_LAST_DEAD_CAUSE = "last_dead_cause"
    private const val KEY_LAST_SPOKEN_CAUSE = "last_spoken_cause"
    private const val KEY_MODEL_LOAD_FAIL = "model_load_failed_reason"
    private const val HEARING_ALERT_CHANNEL = "jarvis_hearing_alert"
    private const val HEARING_ALERT_NOTIF_ID = 49401

    private val main = Handler(Looper.getMainLooper())

    /** Bumped on every relevant state change so Compose UI refreshes immediately. */
    var revision by mutableIntStateOf(0)
        private set

    /** 0..1 while downloading the offline speech model, else null. */
    var downloadProgress by mutableStateOf<Float?>(null)
        private set

    /** Plain error from the last download attempt, or null. */
    var downloadError by mutableStateOf<String?>(null)
        private set

    /** Last hearing status message shown on screen (for volume 0 or visual fallback). */
    var lastNotice by mutableStateOf<String?>(null)
        private set

    @Volatile private var autoDownloadAttemptedThisOpen = false
    @Volatile private var awaitingReadyAnnouncement = false
    @Volatile private var cachedTtsAvailable: Boolean? = null
    @Volatile private var vmTalkCapturing = false
    @Volatile private var talkLaunchPending = false
    @Volatile private var micHookInstalled = false

    fun bump() {
        val run: () -> Unit = { revision++ }
        if (Looper.myLooper() == Looper.getMainLooper()) run() else main.post(run)
    }

    fun dismissNotice() {
        val run: () -> Unit = { lastNotice = null; revision++ }
        if (Looper.myLooper() == Looper.getMainLooper()) run() else main.post(run)
    }

    /** Wires [MicHub.onRecordingChanged] once using applicationContext so both wake and talk paths update live. */
    fun ensureMicHook(context: Context) {
        if (micHookInstalled) return
        val app = context.applicationContext
        micHookInstalled = true
        MicHub.onRecordingChanged = { rec -> onMicRecordingChanged(app, rec) }
    }

    fun setVmTalkCapturing(context: Context, capturing: Boolean) {
        ensureMicHook(context)
        vmTalkCapturing = capturing
        bump()
    }

    fun setTalkLaunchPending(pending: Boolean) {
        talkLaunchPending = pending
        bump()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    internal fun savedLoadFailure(context: Context): String? =
        prefs(context).getString(KEY_MODEL_LOAD_FAIL, null)

    internal fun noteModelLoadFailed(context: Context, reason: String) {
        val clean = reason.trim().ifBlank { "could not open the file" }.take(80)
        prefs(context).edit().putString(KEY_MODEL_LOAD_FAIL, clean).apply()
        bump()
        onListenerDied(
            context = context,
            causeKey = "model_load_failed",
            message = "I can't hear you. The speech file failed to load.",
        )
    }

    internal fun clearModelLoadFailure(context: Context) {
        val p = prefs(context)
        if (p.contains(KEY_MODEL_LOAD_FAIL)) {
            p.edit().remove(KEY_MODEL_LOAD_FAIL).apply()
            bump()
        }
    }

    private fun clearDeadCause(context: Context) {
        val p = prefs(context)
        if (p.contains(KEY_LAST_DEAD_CAUSE)) {
            p.edit().remove(KEY_LAST_DEAD_CAUSE).apply()
        }
    }

    private fun savedLastSpokenCause(context: Context): String? =
        prefs(context).getString(KEY_LAST_SPOKEN_CAUSE, null)

    private fun saveLastSpokenCause(context: Context, causeKey: String) {
        prefs(context).edit().putString(KEY_LAST_SPOKEN_CAUSE, causeKey).apply()
    }

    private fun clearSpokenCause(context: Context) {
        val p = prefs(context)
        if (p.contains(KEY_LAST_SPOKEN_CAUSE)) {
            p.edit().remove(KEY_LAST_SPOKEN_CAUSE).apply()
        }
    }

    fun onExplicitStop(context: Context) {
        clearDeadCause(context)
        clearSpokenCause(context)
        awaitingReadyAnnouncement = false
        runCatching {
            context.applicationContext.getSystemService(NotificationManager::class.java)
                ?.cancel(HEARING_ALERT_NOTIF_ID)
        }
        bump()
    }

    fun onModeEnabled(context: Context) {
        val app = context.applicationContext
        ensureMicHook(app)
        awaitingReadyAnnouncement = true
        clearDeadCause(app)
        clearSpokenCause(app)
        bump()
        val report = evaluate(app)
        if (report.shouldAutoDownloadModel) {
            autoDownloadAttemptedThisOpen = true
            startDownload(app, manual = false)
        }
    }

    /** Restarts listening for real — even if [ActiveModeService] is already running with a dead or stuck wake listener. */
    fun restartListening(context: Context) {
        val app = context.applicationContext
        ensureMicHook(app)
        val jarvis = AndroidPlatform.jarvis(app)
        jarvis.active.enabled = true
        clearDeadCause(app)
        clearSpokenCause(app)
        clearModelLoadFailure(app)
        awaitingReadyAnnouncement = true
        bump()
        if (ActiveModeService.running) {
            ActiveModeService.restartWake(app)
        } else {
            ActiveModeService.start(app)
        }
    }

    /**
     * Called once per foreground open (after any pending talk launch and ActiveModeService start have been requested).
     * Auto-download retries once per foreground open; spoken warnings repeat only when the cause changes.
     */
    fun onAppOpened(context: Context, talkStarting: Boolean = false) {
        val app = context.applicationContext
        ensureMicHook(app)
        autoDownloadAttemptedThisOpen = false
        cachedTtsAvailable = null
        bump()
        val initial = evaluate(app)
        if (initial.snapshot.paymentPause || initial.snapshot.chosenMode == PhoneAbilities.ChosenListenMode.OFF) {
            return
        }
        if (initial.shouldAutoDownloadModel && !autoDownloadAttemptedThisOpen) {
            autoDownloadAttemptedThisOpen = true
            startDownload(app, manual = false)
            return
        }
        if (talkStarting || isTalkOrVoiceBusy(app)) return

        // If the service was just asked to start (cold launch), give onCreate() a moment before speaking a problem.
        val startingNow = !initial.snapshot.listenerServiceAlive &&
            initial.snapshot.micPermission &&
            initial.snapshot.speechModel is PhoneAbilities.SpeechModelState.Ready &&
            !initial.snapshot.listenerStartFailed
        if (startingNow) {
            main.postDelayed({
                if (isTalkOrVoiceBusy(app)) return@postDelayed
                speakCurrentFailureOnce(app)
            }, 1_500L)
            return
        }
        speakCurrentFailureOnce(app)
    }

    private fun speakCurrentFailureOnce(app: Context) {
        val report = evaluate(app)
        val causeKey = report.hearFailureCauseKey() ?: return
        val why = report.spokenAtOpenWhy() ?: return
        if (savedLastSpokenCause(app) == causeKey) return
        if (speakOrVibrateAndShow(app, why)) {
            saveLastSpokenCause(app, causeKey)
        }
    }

    /** Single owner for downloading the ~40 MB offline speech model. */
    fun startDownload(context: Context, manual: Boolean = true) {
        val app = context.applicationContext
        ensureMicHook(app)
        if (downloadProgress != null) return
        if (!manual && !evaluate(app).shouldAutoDownloadModel) return
        main.post {
            if (downloadProgress != null) return@post
            downloadError = null
            downloadProgress = 0f
            awaitingReadyAnnouncement = true
            bump()
            speakOrVibrateAndShow(app, PhoneAbilities.SAY_GETTING_HEARING)
            Thread({
                var last = 0f
                val error = WakeListener.Models.download(app) { p ->
                    if (p - last >= 0.01f || p >= 1f) {
                        last = p
                        main.post {
                            downloadProgress = p.coerceIn(0f, 1f)
                            revision++
                        }
                    }
                }
                main.post {
                    downloadProgress = null
                    if (error != null) {
                        val plain = plainDownloadError(error)
                        downloadError = plain
                        awaitingReadyAnnouncement = false
                        bump()
                        val causeKey = "model_download_failed:$plain"
                        if (savedLastSpokenCause(app) != causeKey) {
                            if (speakOrVibrateAndShow(app, "Getting my hearing failed. $plain")) {
                                saveLastSpokenCause(app, causeKey)
                            }
                        }
                    } else {
                        downloadError = null
                        clearModelLoadFailure(app)
                        clearDeadCause(app)
                        clearSpokenCause(app)
                        bump()
                        val jarvis = AndroidPlatform.jarvis(app)
                        if (!AndroidPlatform.paymentOn(app) &&
                            jarvis.active.enabled &&
                            granted(app, Manifest.permission.RECORD_AUDIO)
                        ) {
                            if (ActiveModeService.running) {
                                ActiveModeService.refreshWake(app)
                            } else if (MainActivity.inForeground) {
                                ActiveModeService.start(app)
                            }
                        }
                        maybeAnnounceReady(app)
                    }
                }
            }, "jarvis-model-download").start()
        }
    }

    /** Called by MicHub whenever actual AudioRecord capture starts or stops. */
    fun onMicRecordingChanged(context: Context, recording: Boolean) {
        val app = context.applicationContext
        bump()
        if (recording) maybeAnnounceReady(app)
    }

    private fun maybeAnnounceReady(app: Context) {
        main.post {
            val report = evaluate(app)
            if (!report.hearName.works || !report.isListening) return@post
            if (report.snapshot.talkCapturing) return@post
            clearDeadCause(app)
            clearSpokenCause(app)
            runCatching {
                app.getSystemService(NotificationManager::class.java)?.cancel(HEARING_ALERT_NOTIF_ID)
            }
            if (awaitingReadyAnnouncement) {
                if (speakOrVibrateAndShow(app, PhoneAbilities.SAY_CAN_HEAR_NOW)) {
                    awaitingReadyAnnouncement = false
                }
            }
        }
    }

    /**
     * Called when the listener dies, fails to start, fails to load the speech model, or fails to open the mic
     * while it should be on. Announces at most once per [causeKey], never in a loop.
     */
    fun onListenerDied(context: Context, causeKey: String, message: String) {
        val app = context.applicationContext
        bump()
        if (AndroidPlatform.paymentOn(app)) return
        val p = prefs(app)
        if (p.getString(KEY_LAST_DEAD_CAUSE, null) == causeKey) return
        p.edit().putString(KEY_LAST_DEAD_CAUSE, causeKey).apply()
        awaitingReadyAnnouncement = true
        postDeathNotification(app, message)
        if (savedLastSpokenCause(app) != causeKey) {
            if (speakOrVibrateAndShow(app, message)) {
                saveLastSpokenCause(app, causeKey)
            }
        }
    }

    /** Builds the pure facts snapshot from real device and service state. */
    fun buildSnapshot(context: Context): PhoneAbilities.FactsSnapshot {
        val app = context.applicationContext
        ensureMicHook(app)
        val jarvis = AndroidPlatform.jarvis(app)
        val active = jarvis.active
        val audio = app.getSystemService(AudioManager::class.java)
        val nm = app.getSystemService(NotificationManager::class.java)

        val progress = downloadProgress
        val dlErr = downloadError
        val loadErr = savedLoadFailure(app)
        val modelState: PhoneAbilities.SpeechModelState = when {
            progress != null -> PhoneAbilities.SpeechModelState.Downloading(progress)
            dlErr != null -> PhoneAbilities.SpeechModelState.DownloadFailed(dlErr)
            loadErr != null -> PhoneAbilities.SpeechModelState.LoadFailed(loadErr)
            WakeListener.Models.ready(app) -> PhoneAbilities.SpeechModelState.Ready
            else -> PhoneAbilities.SpeechModelState.Missing
        }

        val chosenMode = when {
            !active.enabled -> PhoneAbilities.ChosenListenMode.OFF
            active.hyper -> PhoneAbilities.ChosenListenMode.ALWAYS
            else -> PhoneAbilities.ChosenListenMode.ACTIVE
        }
        val mediaVolZero = (audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0) == 0
        val dndOn = nm != null && nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        val inCall = audio != null && (CallPath.otherCall(audio) || audio.mode == AudioManager.MODE_RINGTONE)
        val talkCapturing = isTalkCapturing()

        return PhoneAbilities.FactsSnapshot(
            speechModel = modelState,
            listenerServiceAlive = ActiveModeService.running,
            listenerRecording = ActiveModeService.isListenerRecording(),
            listenerStarting = ActiveModeService.wakeStarting,
            listenerHeld = ActiveModeService.wakeHeld,
            talkCapturing = talkCapturing,
            listenerStartFailed = ActiveModeService.lastStartFailedAt(app) > 0L,
            micPermission = granted(app, Manifest.permission.RECORD_AUDIO),
            notificationsPermission = areNotificationsEnabled(app),
            chosenMode = chosenMode,
            alwaysNeedsName = active.listensAlways,
            paymentPause = AndroidPlatform.paymentOn(app),
            network = readNetworkKind(app),
            mediaVolumeZero = mediaVolZero,
            ttsAvailable = hasTtsEngine(app),
            aloudAtAll = active.speakAloud.aloudAtAll,
            quietHoursPaused = ActiveModeService.wakePausedReason != null,
            quietPauseReason = ActiveModeService.wakePausedReason,
            voiceQuietUntilActive = QuietMode.on(app),
            dndOn = dndOn,
            inCall = inCall,
        )
    }

    fun evaluate(context: Context): PhoneAbilities.Report =
        PhoneAbilities.evaluate(buildSnapshot(context))

    private fun isTalkCapturing(): Boolean =
        MicHub.recording && (ActiveModeService.sessionMicActive || vmTalkCapturing || VoiceChatService.running || CoachVoiceService.isLiveSessionActive)

    private fun isTalkOrVoiceBusy(context: Context): Boolean =
        talkLaunchPending ||
            ActiveModeService.awake ||
            ActiveModeService.sessionMicActive ||
            vmTalkCapturing ||
            VoiceChatService.running ||
            CoachVoiceService.isLiveSessionActive ||
            OneJarvis.coach != null ||
            OneJarvis.chat != null ||
            SystemVoice.isBusy ||
            isTalkCapturing()

    fun readNetworkKind(context: Context): PhoneAbilities.NetworkKind {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return PhoneAbilities.NetworkKind.NONE
        val net = cm.activeNetwork ?: return PhoneAbilities.NetworkKind.NONE
        val caps = cm.getNetworkCapabilities(net) ?: return PhoneAbilities.NetworkKind.NONE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return PhoneAbilities.NetworkKind.NONE
        val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) && !cm.isActiveNetworkMetered
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                if (unmetered) PhoneAbilities.NetworkKind.WIFI else PhoneAbilities.NetworkKind.METERED_WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> PhoneAbilities.NetworkKind.MOBILE
            unmetered -> PhoneAbilities.NetworkKind.WIFI
            else -> PhoneAbilities.NetworkKind.MOBILE
        }
    }

    private fun hasTtsEngine(context: Context): Boolean {
        cachedTtsAvailable?.let { return it }
        val ok = runCatching {
            val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
            context.packageManager.queryIntentServices(intent, 0).isNotEmpty()
        }.getOrDefault(true)
        cachedTtsAvailable = ok
        return ok
    }

    /**
     * Speaks [text] through [SystemVoice] using the app's existing quiet, payment, call, and DND holds,
     * and never speaks over a live talk, pending talk launch, active recording, or busy [SystemVoice].
     * When media volume is 0, vibrates and shows the message instead of speaking silently.
     *
     * Returns true if the message was actually delivered (spoken or vibrated+shown), false if held.
     */
    private fun speakOrVibrateAndShow(context: Context, text: String): Boolean {
        val app = context.applicationContext
        if (AndroidPlatform.paymentOn(app)) return false
        if (isTalkOrVoiceBusy(app)) {
            JarvisLog.i(TAG, "hearing message held (talk or voice busy)")
            return false
        }
        val snap = VoiceSnapshot.of(app, needActive = false)
        val held = LockedVoiceTrial.holdReason(
            paymentMode = snap.paymentMode,
            inCall = snap.inCall || snap.ringing,
            dnd = snap.dnd,
        )
        if (held != null || snap.quietUntilActive || snap.quietHoursNow || !snap.aloudAtAll) {
            JarvisLog.i(TAG, "hearing message held from speech (${held ?: "quiet"})")
            return false
        }
        main.post {
            lastNotice = text
            revision++
        }
        val am = app.getSystemService(AudioManager::class.java)
        val mediaVol = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
        if (mediaVol == 0) {
            vibrateOnce(app)
            main.post {
                Toast.makeText(app, text, Toast.LENGTH_LONG).show()
            }
            return true
        }
        SystemVoice.speak(
            context = app,
            text = text,
            usage = AudioAttributes.USAGE_MEDIA,
            timeoutMs = 15_000L,
        )
        return true
    }

    private fun vibrateOnce(context: Context) {
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Vibrator::class.java)
            }
            if (vib != null && vib.hasVibrator()) {
                vib.vibrate(VibrationEffect.createOneShot(220L, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }

    private fun postDeathNotification(context: Context, text: String) {
        if (AndroidPlatform.paymentOn(context)) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val inQuiet = QuietMode.on(context) ||
            VoiceSnapshot.isQuietHourAt(context, System.currentTimeMillis()) ||
            nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        val channelId = if (inQuiet) {
            Notices.ensureQuiet(nm)
            Notices.QUIET
        } else {
            ensureAlertChannel(nm)
            HEARING_ALERT_CHANNEL
        }
        val open = PendingIntent.getActivity(
            context,
            HEARING_ALERT_NOTIF_ID,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Jarvis can't hear you")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(if (inQuiet) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .setAutoCancel(true)
            .apply {
                if (inQuiet) {
                    setSilent(true)
                } else {
                    setDefaults(NotificationCompat.DEFAULT_SOUND or NotificationCompat.DEFAULT_VIBRATE)
                }
            }
            .build()
        try {
            nm.notify(HEARING_ALERT_NOTIF_ID, n)
        } catch (e: SecurityException) {
            JarvisLog.w(TAG, "cannot post hearing alert notification", e)
        }
    }

    private fun ensureAlertChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(HEARING_ALERT_CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                HEARING_ALERT_CHANNEL,
                "Listening alerts",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Alerts if Jarvis stops listening while it should be on."
                enableVibration(true)
            },
        )
    }

    private fun plainDownloadError(raw: String): String {
        val m = raw.lowercase()
        return when {
            "unknownhost" in m || "resolve" in m || "connect" in m || "network" in m -> "Check your internet."
            "timeout" in m || "timed out" in m -> "The download timed out."
            "space" in m || "enospc" in m -> "Not enough space on this phone."
            "save" in m -> "Could not save the speech file."
            "empty" in m -> "The download came back empty."
            else -> raw.removePrefix("Download failed: ").removePrefix("Download failed ").trim().ifBlank { "Please try again." }.take(80)
        }
    }

    /** Raises media volume slightly so the user can hear spoken prompts and trial questions. */
    fun raiseMediaVolume(context: Context) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (cur == 0) {
            val target = (max / 2).coerceAtLeast(1)
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
        } else {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
        }
        bump()
    }
}

/** Reactive Compose observer for [PhoneAbilities.Report]. Refreshes on state changes, resume, and every 2s. */
@Composable
internal fun rememberPhoneAbilities(vm: JarvisViewModel): PhoneAbilities.Report {
    val context = LocalContext.current
    val rev = PhoneAbilitiesController.revision
    var tick by remember { mutableLongStateOf(0L) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000L)
            tick++
        }
    }
    return remember(rev, tick, vm.settings.activeEnabled, vm.settings.hyper, vm.listening) {
        PhoneAbilitiesController.evaluate(context)
    }
}
