package com.kbhatiya999.jarvis

import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.LiveSession
import com.kbhatiya999.jarvis.core.ActiveMode
import com.kbhatiya999.jarvis.core.Prompts
import com.kbhatiya999.jarvis.core.SpeechHold
import com.kbhatiya999.jarvis.core.AsleepWake
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.telecom.TelecomManager
import com.kbhatiya999.jarvis.core.JarvisLog
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Active mode. Runs as a microphone foreground service (started while the app is open, which is
 * what lets it use the mic later from the background). When AppWatcher reports an app opening,
 * Jarvis speaks up on its own, then listens for your answer (8 seconds by default); silence ends the session. With voice commands on,
 * it also listens (offline) for "Jarvis wake up", "Jarvis power down" and "Jarvis" to cut it off.
 */
class ActiveModeService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var settings: Settings
    private lateinit var jarvis: Jarvis
    private var session: LiveSession? = null
    private var token = Any()
    /** 22/3.1: writes the lines of this service's talk, in the talk's own thread. */
    private var writer: Chats.Writer? = null
    private var micOn = false
    private var focusToken: Any? = null
    private var pendingOutcome: com.kbhatiya999.jarvis.core.agent.Outcome.Speak? = null
    private var openingSpeechPending = false
    private val endSession = Runnable { sessionCapReached() }
    private val lockScreenCapTimeout = Runnable {
        val s = session ?: return@Runnable
        if (locked() && s.rantMode != true && isPassiveLockMediaSource(sessionSource)) {
            JarvisLog.i(TAG, "ending passive lock-screen talk at ${com.kbhatiya999.jarvis.core.SpeechHold.MAX_LOCK_SCREEN_CAPTURE_SECONDS}s cap")
            end(reason = "lock-screen 45s capture cap")
        }
    }

    /** 15/2.1: the 3-minute cap does not cut someone off mid-speech: while they speak it looks again soon (up to [SpeechHold.CEILING_MS] in all). */
    private fun sessionCapReached() {
        val s = session
        val now = System.currentTimeMillis()
        if (s != null && !SpeechHold.mayEnd(now, s.lastVoiceAt, s.lastUserTextAt, sessionStartedAt, s.voiceChunks, rantMode = s.rantMode)) {
            main.postDelayed(endSession, SpeechHold.RECHECK_MS)
        } else {
            // 16/2.5: past the 3 minutes a talk ends only after a real quiet ([SpeechHold.TALK_QUIET_MS]), or at the ceiling.
            if (s != null) logCeiling(now, s)
            end(reason = "reached the 3-minute limit")
        }
    }

    /** 16/2.5: the ceiling cut a talk that was still being heard: say so, clearly. */
    private fun logCeiling(now: Long, s: LiveSession) {
        if (SpeechHold.ceilingReached(now, sessionStartedAt) && SpeechHold.speaking(now, s.lastVoiceAt, s.lastUserTextAt))
            JarvisLog.w(TAG, "talk ended by the ${SpeechHold.CEILING_MS / 60_000}-minute ceiling while the person was still being heard (last voice ${(now - s.lastVoiceAt) / 1000} s ago)")
    }

    // 15/3.1: "turn it off" by voice while a talk is going: the talk finishes (the goodbye is said), then the service stops.
    private var stopWhenTalkEnds = false
    private val endAfterGoodbye = Runnable { end(reason = "goodbye") }
    private var sessionStartedAt = 0L
    // A talk Jarvis started on its own ends by telling the memory whether the person answered (it backs off when ignored).
    private var sessionSource = ""
    private var userSpokeThisTalk = false
    // 30/3.2 An addressed turn: the person spoke and Jarvis treated it as meant for it (LiveSession.lastTurnReplied). This, not any transcript (a TV), is what "answered" means for the ledger and the back-off.
    private var addressedThisTalk = false
    private var micOpenedInTalkAt = 0L
    // 30/3.5 A talk Jarvis opened ends after SpeakPolicy.OPENED_TALK_MAX_MS after the mic opens unless the person speaks.
    private val openedTalkLimit: Runnable = Runnable {
        val s = session ?: return@Runnable
        if (sessionSource != com.kbhatiya999.jarvis.core.memory.Memory.WAKE_SOURCE) return@Runnable
        if (s.rantMode) {
            main.postDelayed(openedTalkLimit, SpeechHold.RECHECK_MS)
            return@Runnable
        }
        val now = System.currentTimeMillis()
        if (!SpeechHold.openedTalkExpired(
                nowMs = now,
                micOpenedAt = micOpenedInTalkAt,
                maxWaitMs = com.kbhatiya999.jarvis.core.memory.SpeakPolicy.OPENED_TALK_MAX_MS,
                userSpokeText = userSpokeThisTalk,
                lastVoiceAt = s.lastVoiceAt,
                voiceChunks = s.voiceChunks,
                toolsPending = s.toolsPending,
            )
        ) {
            if (micOpenedInTalkAt > 0L && (s.lastVoiceAt >= micOpenedInTalkAt || s.voiceChunks > 0)) {
                userSpokeThisTalk = true
            } else if (micOpenedInTalkAt <= 0L || s.toolsPending > 0 || now - micOpenedInTalkAt < com.kbhatiya999.jarvis.core.memory.SpeakPolicy.OPENED_TALK_MAX_MS) {
                main.postDelayed(openedTalkLimit, SpeechHold.RECHECK_MS)
            }
            return@Runnable
        }
        end(reason = "the talk Jarvis opened got no word in ${com.kbhatiya999.jarvis.core.memory.SpeakPolicy.OPENED_TALK_MAX_MS / 1000} s")
    }
    // Logs Google's audio during a conversation (is Gemini still talking after waking Jarvis?).
    private val otherAudio by lazy { OtherAudioLog(getSystemService(AudioManager::class.java)) }
    // The user spoke this turn / Jarvis answered this turn.
    private var userTurnOpen = false
    private var jarvisSpoke = false
    // 16/2.5: the answer window: when it opened, when it ends and the talk's voice chunk count then (a window's own count is the difference).
    private var windowStartedAt = 0L

    /** 16/2.6: when the talk started waiting for the tool answers now pending (0 when none is). */
    private var toolsPendingSince = 0L
    private var waitLogged = false
    private var windowEndsAt = 0L
    private var windowVoiceBase = 0
    // The last "phrase listener" state written to the log, so only changes are logged.
    private var lastWakeState: String? = null
    // When the screen last went off, and the last unlock (some phones send the unlock signal several times).
    private var screenOffAt = 0L
    private var unlockedAt = 0L
    private val screen = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val now = System.currentTimeMillis()
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> { screenOffAt = now; screenOffSince = now; JarvisLog.i(TAG, "screen off") }
                Intent.ACTION_USER_PRESENT -> {
                    screenOffSince = null
                    if (now - unlockedAt < UNLOCK_DEDUPE_MS) return
                    unlockedAt = now
                    val idle = if (screenOffAt > 0) now - screenOffAt else 0L
                    JarvisLog.i(TAG, "phone unlocked (idle ${idle / 60_000} min)")
                    // 30/5.1 the first unlock after the quiet window, once a day, is the morning: Jarvis wakes for the brief (the gate and the batch decide how it is said)
                    jarvis.memory.onUnlocked()
                }
                Intent.ACTION_SCREEN_ON -> { screenOffSince = null; JarvisLog.i(TAG, "screen on, ${if (locked()) "locked" else "unlocked"}") }
                else -> {}
            }
            // The memory's State slots follow what the phone notices (coarse, rate-limited; nothing raw leaves the phone).
            jarvis.memory.proactiveHost?.snapshot()?.let { jarvis.memory.senseChanged(it) }
        }
    }
    private var streaming = false
    private var listenMs = ActiveMode.DEFAULT_LISTEN * 1000L
    @Volatile private var wake: WakeListener? = null
    /** 13/6.3 Jarvis is saying a request into Gemini Live: its own "Jarvis" listener is off meanwhile, so it does not wake itself (the request may contain the name). */
    private var heldForSpeech = false
    /** 42/1.3 Jarvis is handing over to Gemini: hold the wake listener & stop mic capture until the session ends cleanly. */
    private var heldForLaunch = false
    // "That's enough": end once Jarvis's goodbye has played instead of listening again.
    private var endAfterTurn = false
    // Why voice commands are resting to save battery (night, low battery, Battery Saver), or null.
    private var wakePaused: String? = null
    private val power = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshWake()
    }
    private val recheckWake: Runnable = Runnable { refreshWake() }
    private var destroyed = false
    @Volatile private var stoppedExplicitly = false
    @Volatile private var micOpenFailed = false
    private var shownText: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        jarvis = AndroidPlatform.jarvis(this)
        createChannel()
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("Watching for app launches"), type)
        } catch (e: Exception) {
            // e.g. mic permission missing, or started from the background.
            JarvisLog.w(TAG, "Cannot start active mode", e)
            // 27/1.3: the owner's choice stays on (it used to be cleared here, so one refused background start switched active mode off for good);
            // the next visible moment (the app, Jarvis Talk, the asleep notification's tap) starts it again.
            noteStartFailed(this)
            PhoneAbilitiesController.onListenerDied(
                context = applicationContext,
                causeKey = "service_start_failed",
                message = "I couldn't start listening. Tap to try again.",
            )
            stopSelf()
            return
        }
        state(this).edit().remove(KEY_START_FAILED).apply() // 27/1.3: it runs now
        if (AndroidPlatform.paymentOn(this)) { // 107/1.1 Payment mode: nothing listens
            stoppedExplicitly = true
            stopSelf()
            return
        }
        instance = this
        PhoneAbilitiesController.ensureMicHook(applicationContext)
        MicHub.onOpenFailed = {
            main.post {
                if (instance === this && !destroyed) {
                    micOpenFailed = true
                    wake?.stop()
                    wake = null
                    holdWake(false)
                    if (session == null) update(idleText())
                    if (!AndroidPlatform.paymentOn(applicationContext) && settings.activeEnabled) {
                        PhoneAbilitiesController.onListenerDied(
                            context = applicationContext,
                            causeKey = "mic_open_failed",
                            message = "I can't hear you. The microphone could not start.",
                        )
                    } else {
                        PhoneAbilitiesController.bump()
                    }
                }
            }
        }
        PhoneAbilitiesController.bump()
        screenOffSince = null
        jarvis.onMessageArrived = { messageArrived() }
        jarvis.memory.onPrepareGeminiLaunch = { releaseAudioForHandoff() }
        jarvis.relay.acquireStream()
        streaming = true
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        registerReceiver(power, filter)
        registerReceiver(screen, android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
        })
        JarvisLog.i(TAG, "active mode started, ${if (locked()) "locked" else "unlocked"}")
        refreshWake()
    }

    private fun locked() = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    /** 67/1.1 True when external media playback (music, podcast, video audio) is active on the device. */
    private fun externalMediaPlaying() = getSystemService(AudioManager::class.java).isMusicActive

    private fun isPassiveLockMediaSource(source: String): Boolean =
        source == "wake phrase" || source == com.kbhatiya999.jarvis.core.memory.Memory.WAKE_SOURCE

    /** Starts or stops listening for "Jarvis ..." to match the setting (and the model being there). */
    private fun refreshWake() {
        if (instance !== this || destroyed) return
        main.removeCallbacks(recheckWake)
        if (AndroidPlatform.paymentOn(this)) { // 107/1.1 Payment mode: nothing listens
            wake?.stop()
            wake = null
            holdWake(false)
            return
        }
        val mode = jarvis.active.wakeMode
        val hyper = jarvis.active.hyper
        val modelUsable = WakeListener.Models.ready(this) && PhoneAbilitiesController.savedLoadFailure(this) == null
        val ready = (hyper || mode != ActiveMode.WAKE_OFF) && modelUsable
        val always = ready && jarvis.active.listensAlways
        wakePaused = if (always) pauseReason() else null
        // Night starts and ends on the clock: look again in a while.
        if (always) main.postDelayed(recheckWake, WAKE_RECHECK_MS)
        // Listening all the time, or (also while "always" rests to save battery) only during a conversation, so
        // "Jarvis power down" and "Jarvis" to cut it off still work. startSession() and end() look again.
        val want = !heldForSpeech && !heldForLaunch && ready && ((always && wakePaused == null) || session != null)
        // Discard a dead WakeListener object (e.g. after model load failure) so refreshWake can recreate it.
        if (wake != null && wake?.alive != true) {
            wake?.stop()
            wake = null
        }
        if (want && wake == null) {
            micOpenFailed = false
            wake = WakeListener(
                this,
                onName = { main.post { nameSaid() } },
            ).also { it.start() }
        } else if (!want && wake != null) {
            wake?.stop()
            wake = null
        }
        holdWake(hyper && wake?.alive == true)
        val why = when {
            hyper && !ready -> "hyper mode needs the speech model"
            hyper -> "hyper: always listening"
            mode == ActiveMode.WAKE_OFF -> "voice commands are off"
            !ready -> "speech model not downloaded"
            always && wakePaused != null -> "resting: $wakePaused"
            always -> "always on"
            else -> "only during conversations"
        }
        val state = "${if (wake?.alive == true) "listening" else "not listening"} ($why)"
        if (state != lastWakeState) {
            lastWakeState = state
            JarvisLog.i(TAG, "phrase listener: $state")
        }
        if (session == null) update(idleText())
        PhoneAbilitiesController.bump()
    }

    /** 10/5.2: in hyper mode keep the CPU awake while the phrase listener runs, so it hears the name with the screen off. Re-taken at every look (about every 5 minutes) so it can never be stuck on. */
    private fun holdWake(hold: Boolean) {
        if (!hold) {
            hyperLock?.let { if (it.isHeld) it.release() }
            return
        }
        if (AndroidPlatform.payment) return // 107/1.1 Payment mode: nothing listens
        val lock = hyperLock ?: getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "jarvis:hyper").also { it.setReferenceCounted(false); hyperLock = it }
        lock.acquire(WAKE_RECHECK_MS * 3)
    }
    private var hyperLock: android.os.PowerManager.WakeLock? = null

    private fun idleText() = when {
        jarvis.active.hyper && wake?.alive == true -> "Hyper: say \"Jarvis\" any time"
        wake?.alive == true -> "Say \"Jarvis\""
        wakePaused != null -> "Resting ($wakePaused): say \"Hey Google, open Jarvis Talk\""
        else -> "Say \"Hey Google, open Jarvis Talk\" to talk"
    }

    private fun pauseReason(): String? {
        val battery = registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
        val percent = if (level < 0 || scale <= 0) -1 else level * 100 / scale
        val charging = (battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val saver = getSystemService(android.os.PowerManager::class.java).isPowerSaveMode
        return jarvis.active.wakePauseReason(Calendar.getInstance().get(Calendar.HOUR_OF_DAY), percent, charging, saver)
    }

    /** "Hey Jarvis" (said to Google's routine, or the name heard offline): Jarvis answers at once (a clip, no network), then listens. Also on the lock screen. */
    private fun wakePhrase() {
        if (session != null) {
            alreadyAwake()
            return
        }
        JarvisLog.i(TAG, "wake attempt (${if (wakeForced) "routine" else "phrase"}): ${if (locked()) "locked" else "unlocked"}, " +
            "audio mode ${getSystemService(AudioManager::class.java).mode}")
        val skip = when {
            VoiceChatService.running -> "voice chat is open"
            OneJarvis.coach != null || CoachVoiceService.isLiveSessionActive -> "reminder coach talk is open"
            (if (wakeForced) phoneCall() else inCall()) -> "in a call"
            !wakeForced && locked() && externalMediaPlaying() -> "locked while external media is playing"
            jarvis.apiKey.value == null -> "no API key"
            else -> null
        }
        if (skip != null) {
            JarvisLog.i(TAG, "wake skipped: $skip")
            if (wakeForced) RoutineWakeStore.record(this, packageName, com.kbhatiya999.jarvis.core.WakeOutcome.SKIPPED, skip) // 27/4.2
            return
        }
        // 30/5.2 a Home routine's "Hey Jarvis" is the person starting a talk (an addressed turn: what Jarvis had just raised counts as answered) and the first of the day opens with the morning brief
        val opening = if (wakeForced) jarvis.memory.routineOpening() else null
        startSession(
            "The user woke you by voice (\"Hey Jarvis\"; the phone may be locked or in another app); you have already " +
                "answered them. Listen and help, briefly. If they only woke you with no request yet, reply in 1-2 words " +
                "(e.g. \"Yes?\" or \"Listening.\"). They may ask you to send a message: send it right away " +
                "with send_message unless it's unclear." + (opening?.let { " " + it.instructions } ?: ""),
            cue = opening?.cue,
            countsForCooldown = false,
            source = if (wakeForced) "routine wake" else "wake phrase",
        )
        val t = token
        update("Listening")
        chime(Chime.Kind.WAKE) { if (t === token) main.post(startListening) }
    }

    /**
     * "Jarvis wake up" while it's already up: say so (two beeps), so you're never left
     * wondering which it was. Stops whatever it was saying and listens afresh.
     */
    private fun alreadyAwake() {
        val s = session ?: return
        JarvisLog.i(TAG, "wake: already awake")
        s.interrupt()
        main.removeCallbacks(listenTimeout)
        main.removeCallbacks(startListening)
        // Mic off while it answers, so Gemini doesn't hear the clip and reply to it.
        if (micOn) {
            s.stopMic()
            micOn = false
        }
        main.removeCallbacks(endSession)
        main.postDelayed(endSession, MAX_SESSION_MS)
        update("Listening")
        val t = token
        chime(Chime.Kind.ALREADY) { if (t === token) main.post(startListening) }
    }

    /** Plays [kind] unless chimes are turned off or quiet is on; [done] runs either way. */
    private fun chime(kind: Chime.Kind, done: () -> Unit = {}) {
        val d = com.kbhatiya999.jarvis.core.VoicePolicy.decide(
            com.kbhatiya999.jarvis.core.VoiceRequest(com.kbhatiya999.jarvis.core.VoiceKind.CHIME),
            VoiceSnapshot.of(this),
        )
        if (d.allowed) Chime.play(kind, done) else done() // 116/1.1
    }

    /**
     * A wake from a Google Home routine arrives while Google is still answering ("OK", a chime) and may still
     * hold the audio. Wait until it's quiet (up to [ROUTINE_QUIET_MAX_MS]) so Jarvis's own reply is heard
     * rather than lost under, or ducked by, Google's.
     */
    private fun wakeAfterGoogle() {
        main.removeCallbacks(routineWait)
        routineWaitStart = System.currentTimeMillis()
        com.kbhatiya999.jarvis.core.stage.StageEvents.emit(com.kbhatiya999.jarvis.core.stage.CoachStageEvent.FocusStart) // 76/7.1 a routine window starts
        JarvisLog.i(TAG, "routine wake: waiting for Google to finish")
        main.post(routineWait)
    }

    private var routineWaitStart = 0L
    private val routineWait: Runnable = object : Runnable {
        override fun run() {
            val waited = System.currentTimeMillis() - routineWaitStart
            val audio = getSystemService(AudioManager::class.java)
            // Music or a game playing on doesn't count; Google's voice, chimes and notifications do.
            val talking = audio.activePlaybackConfigurations.any {
                it.audioAttributes.usage !in setOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME)
            }
            val busy = CallPath.modeBusy(audio) || talking
            if (busy && waited < ROUTINE_QUIET_MAX_MS) {
                main.postDelayed(this, ROUTINE_POLL_MS)
                return
            }
            JarvisLog.i(TAG, "routine wake after ${waited} ms" + if (busy) " (still busy: mode ${audio.mode})" else "")
            // You asked out loud: Google's voice session leaving a voice-chat mode set mustn't block it.
            wakeForced = true
            wakePhrase()
            wakeForced = false
        }
    }
    private var wakeForced = false

    /** "Jarvis power down": stop at once, even mid-sentence, acknowledge, and go back to waiting for the phrase. */
    private fun powerDown() {
        when {
            session != null -> {
                session?.interrupt()
                end(sound = false, reason = "power down")
            }
            VoiceChatService.running -> VoiceChatService.onStopRequested?.invoke()
            else -> return // nothing to stop
        }
        chime(Chime.Kind.SLEEP)
        com.kbhatiya999.jarvis.core.stage.StageEvents.emit(com.kbhatiya999.jarvis.core.stage.CoachStageEvent.CalmRecovery) // 76/7.1 put to sleep
    }

    /** "Jarvis" over Jarvis's voice: with that interrupt setting, cut it off and listen. */
    private fun nameSaid() {
        val s = session
        if (s == null) {
            // Idle and always listening: the name wakes Jarvis (not twice within ten seconds, so a voice on the TV does not start talk after talk).
            val now = System.currentTimeMillis()
            if (jarvis.active.wakesOnName(now, lastNameWake, sessionOpen = false)) { lastNameWake = now; wakePhrase() }
            else JarvisLog.i(TAG, "name heard, not waking: ${jarvis.active.nameIgnoredReason(now, lastNameWake, sessionOpen = false)}")
            return
        }
        // 16/2.4 the phone heard the person: the talk stays open even if the mic level or Gemini's transcript says nobody spoke
        s.heardSpeech()
        if (jarvis.active.interruptMode != ActiveMode.INTERRUPT_NAME) return
        if (s.playbackRemainingMs() <= 0) return // not speaking: the mic already reaches Gemini
        if (s.replyContainsName()) { // Jarvis's own voice saying "Jarvis" (echo), not the user
            JarvisLog.i(TAG, "name heard while Jarvis is saying its own name: not an interruption")
            return
        }
        s.interrupt()
        main.removeCallbacks(startListening)
        main.post(startListening)
    }

    private var lastNameWake = 0L

    /** A phone call ringing or in progress (not just an app holding a voice-chat audio mode). */
    private fun phoneCall(): Boolean {
        val mode = getSystemService(AudioManager::class.java).mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_RINGTONE
    }

    private fun inCall(): Boolean {
        val audio = getSystemService(AudioManager::class.java)
        return CallPath.otherCall(audio) || audio.mode == AudioManager.MODE_RINGTONE
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (AndroidPlatform.paymentOn(this)) { // 107/1.1 Payment mode: nothing listens
            holdWake(false)
            if (intent?.action == ACTION_STOP || intent?.action == ACTION_STOP_AFTER_TALK) {
                stoppedExplicitly = true
                settings.activeEnabled = false
                PhoneAbilitiesController.onExplicitStop(applicationContext)
            }
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> {
                stoppedExplicitly = true
                settings.activeEnabled = false
                PhoneAbilitiesController.onExplicitStop(applicationContext)
                stopSelf()
            }
            ACTION_STOP_AFTER_TALK -> if (session != null) stopWhenTalkEnds = true else {
                stoppedExplicitly = true
                settings.activeEnabled = false
                PhoneAbilitiesController.onExplicitStop(applicationContext)
                stopSelf()
            }
            ACTION_TEST -> appOpened("Jarvis test", force = true)
            ACTION_TALK -> talk(intent.getStringExtra(EXTRA_CONTEXT))
            ACTION_REFRESH -> refreshWake()
            ACTION_RESTART_WAKE -> {
                micOpenFailed = false
                wake?.stop()
                wake = null
                refreshWake()
            }
            ACTION_WAKE -> if (intent.getBooleanExtra(EXTRA_ROUTINE, false)) wakeAfterGoogle() else wakePhrase()
            ACTION_SLEEP -> powerDown()
            ACTION_TOGGLE_RANT -> toggleRantFromService()
            ACTION_FINISH_RANT -> finishRantFromService()
        }
        // Not sticky: a restart by the system would come from the background, where the mic is not allowed.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        val wasActiveInstance = instance === this
        val wasExplicit = stoppedExplicitly
        destroyed = true
        main.removeCallbacks(recheckWake)
        main.removeCallbacks(routineWait)
        if (wasActiveInstance) try { unregisterReceiver(power); unregisterReceiver(screen) } catch (e: IllegalArgumentException) { }
        wake?.stop()
        wake = null
        holdWake(false)
        Chime.stop()
        end(sound = false, reason = "service stopped")
        if (streaming) jarvis.relay.releaseStream()
        streaming = false
        if (wasActiveInstance) {
            instance = null
            MicHub.onOpenFailed = null
            screenOffSince = null
            jarvis.onMessageArrived = null
            jarvis.memory.onPrepareGeminiLaunch = null
            if (!wasExplicit && settings.activeEnabled && !AndroidPlatform.paymentOn(this)) {
                PhoneAbilitiesController.onListenerDied(
                    context = applicationContext,
                    causeKey = "service_destroyed",
                    message = "I stopped listening. Tap to start again.",
                )
            } else {
                PhoneAbilitiesController.bump()
            }
        }
        super.onDestroy()
    }

    private fun appOpened(pkgOrName: String, force: Boolean = false) {
        if (AndroidPlatform.payment) return // 107/1.1 Payment mode: nothing listens
        if (session != null) return
        if (OneJarvis.chat != null || OneJarvis.coach != null) return // another live talk has Jarvis's attention
        // Speak only when there is something to say: opening an app is not a reason for Jarvis to talk.
        if (!jarvis.inbox.hasPending()) return
        if (!force && !allowedNow(pkgOrName)) return
        if (jarvis.apiKey.value == null) return
        val name = appLabel(pkgOrName)
        JarvisLog.d(TAG) { "app opened: $pkgOrName" }
        startSession(jarvis.active.appOpenedPrompt(name, now()), ActiveMode.cue(name), source = "app opened")
    }

    /** A message from another Jarvis arrived: say it now if that's appropriate, else it waits for the next app open. */
    private fun messageArrived() {
        if (AndroidPlatform.payment) return // 107/1.1 Payment mode: nothing listens
        if (OneJarvis.coach != null) return // leave incoming messages for after the reminder coach talk
        val s = session ?: OneJarvis.chat // the chat screen's conversation counts: one Jarvis at a time
        if (s != null) {
            val pending = jarvis.inbox.takePending()
            if (pending.isNotEmpty()) {
                s.sendText("(New message just arrived: ${pending.joinToString(" | ")}. Relay it to the user now and ask if they'd like to reply.)")
            }
            return
        }
        // On the lock screen too, unless turned off (the phone is often locked when a message comes in).
        if (!allowedNow("", ignoreCooldown = true, allowLocked = jarvis.active.speakWhenLocked)) return
        val pending = jarvis.inbox.takePending()
        if (pending.isEmpty()) return
        startSession(Prompts.relay(pending, now()), "(Messages just arrived. Relay them now.)", source = "incoming message")
    }

    /**
     * The agent (core/agent) wants Jarvis to say something now, e.g. a timed reminder the user set. Also on the lock
     * screen (they asked for it), but not in a call or with Do Not Disturb on: then false, and the agent notifies.
     */
    private fun speakForAgent(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak): Boolean {
        val kind = when {
            o.source == com.kbhatiya999.jarvis.core.agent.TimedReminders.SOURCE -> com.kbhatiya999.jarvis.core.VoiceKind.TIMED_REMINDER
            o.proactive -> com.kbhatiya999.jarvis.core.VoiceKind.PROACTIVE_TALK
            else -> com.kbhatiya999.jarvis.core.VoiceKind.AGENT_REPLY
        }
        val isPrivate = !o.voiceOk || LockScreenNotifications.isItemSensitive(this, o.aboutId, o.fallbackText)
        val d = com.kbhatiya999.jarvis.core.VoicePolicy.decide(
            com.kbhatiya999.jarvis.core.VoiceRequest(kind, isPrivate = isPrivate, voiceOk = o.voiceOk, text = o.fallbackText),
            VoiceSnapshot.of(this),
        )
        if (!d.allowed) {
            JarvisLog.i(TAG, "can't speak for ${o.source}: ${d.reason}")
            return false
        }
        if (OneJarvis.coach != null) {
            JarvisLog.i(TAG, "deferring ${o.source}: reminder coach talk is open")
            return false
        }
        val s = session ?: OneJarvis.chat // one Jarvis at a time: join the conversation that's going
        if (s != null) {
            // The same instructions a fresh conversation would get (e.g. ask why if they can't), not just "tell them".
            s.sendText("(${o.prompt})")
            // 22 (follow-up to 21/3.5): a wake told inside a talk that is going makes it a wake talk: end() then calls Memory.talkEnded, and only what the person says from now on counts as the answer.
            if (s === session && isOpeningTrackSource(o.source)) {
                sessionSource = o.source
                userSpokeThisTalk = false
                addressedThisTalk = false
                pendingOutcome = o
                openingSpeechPending = true
            }
            JarvisLog.i(TAG, "${o.source} told inside the ${if (s === session) "active mode" else "chat"} conversation")
            return true
        }
        if (!isOpeningTrackSource(o.source) && o.fallbackText.isNotBlank() && Speaker.usesConvertedVoice(this)) {
            Speaker.say(this, o.fallbackText, holdListener = true) { ok, note ->
                JarvisLog.i(TAG, "${o.source} Martin James voice: ${if (ok) "spoke" else "fallback"} ($note)")
            }
            return true
        }
        startSession(o.prompt, o.cue, countsForCooldown = false, source = o.source, outcome = o)
        return true
    }

    private fun isOpeningTrackSource(source: String): Boolean =
        source == com.kbhatiya999.jarvis.core.memory.Memory.WAKE_SOURCE ||
            source == com.kbhatiya999.jarvis.core.agent.TimedReminders.SOURCE

    /** Why Jarvis can't speak up right now, or null if it can. */
    private fun cantSpeak(): String? {
        val d = com.kbhatiya999.jarvis.core.VoicePolicy.decide(
            com.kbhatiya999.jarvis.core.VoiceRequest(com.kbhatiya999.jarvis.core.VoiceKind.AGENT_REPLY),
            VoiceSnapshot.of(this),
        )
        return if (d.allowed) null else d.reason // 116/1.1
    }

    /** Talk from the notification or Quick Settings tile, also on the lock screen: Jarvis answers, then listens. */
    private fun talk(about: String? = null) {
        if (session != null || jarvis.apiKey.value == null) return
        if (about != null) {
            // "Talk" on a notification Jarvis sent when it could not speak: pick that talk up now.
            startSession(com.kbhatiya999.jarvis.core.Prompts.wakeTalk(about, now()), "(You are starting this conversation: say it now.)", countsForCooldown = false, source = com.kbhatiya999.jarvis.core.memory.Memory.WAKE_SOURCE)
            return
        }
        startSession(
            "The user tapped Talk (the phone may be locked or in another app) because they want to talk to you. " +
                "Listen and help briefly.",
            "(The user wants to talk. Reply in 1-2 words, e.g. \"Yes?\" or \"Listening.\", then wait.)",
            countsForCooldown = false,
            source = "talk",
        )
    }

    private fun now() = SimpleDateFormat("h:mm a, EEEE", Locale.getDefault()).format(Date())

    /** [cue] makes Jarvis speak first; null when it already answered (a clip) and should just listen. */
    private fun startSession(
        prompt: String,
        cue: String?,
        countsForCooldown: Boolean = true,
        source: String,
        outcome: com.kbhatiya999.jarvis.core.agent.Outcome.Speak? = null,
    ) {
        if (jarvis.apiKey.value == null) return
        if (OneJarvis.chat != null || OneJarvis.coach != null) {
            JarvisLog.w(TAG, "session start refused ($source): another live talk holds the conversation")
            return
        }
        // Never two at once: a conversation this replaces is ended first.
        if (session != null) end(sound = false, reason = "replaced by $source")
        JarvisLog.i(TAG, "session start: $source, ${if (locked()) "locked" else "unlocked"} (holder: active mode)")
        sessionStartedAt = System.currentTimeMillis()
        sessionSource = source
        userSpokeThisTalk = false
        addressedThisTalk = false
        pendingOutcome = outcome?.takeIf { isOpeningTrackSource(source) }
        openingSpeechPending = pendingOutcome != null
        micOpenedInTalkAt = 0L
        userTurnOpen = false
        jarvisSpoke = false
        toolsPendingSince = 0L // 16/2.6
        waitLogged = false
        if (countsForCooldown) jarvis.active.markSpoke()
        // A talk Jarvis started gives the person longer to answer: they were not expecting it.
        listenMs = jarvis.active.listenSeconds * 1000L // one wait for the answer, in every talk
        val t = Any().also { token = it }
        micOn = false
        endAfterTurn = false
        heldForLaunch = false
        requestFocus()
        update("Speaking")
        session = jarvis.createSession(jarvis.systemPrompt(prompt), Callbacks(t), interruptible = jarvis.active.interruptible).also {
            // While a tool call runs (memory can take many seconds) nobody is expected to speak: hold every timer that would end the talk.
            it.onToolsChanged = { n -> main.post { if (t === token) toolsChanged(n) } }
            it.onRantStateChanged = { active, talkObj -> main.post { if (t === token) onRantChanged(active, talkObj) } }
            it.onRantReleaseRequested = { talkObj -> main.post { if (t === token) finishRantFromService(talkObj) } }
            val talkThread = it.talk.id
            it.onLateToolResult = { name, text -> main.post { lateToolResult(name, text, talkThread) } }
            // 16/3.1: where the talk happened, kept on its Capture.
            it.talk.where = "${if (locked()) "lock screen" else "unlocked"}, $source"
            if (isPassiveLockMediaSource(source) && locked() && externalMediaPlaying()) {
                it.talk.passiveLockScreenMedia = true
            }
            writer = jarvis.chats.writerFor(it.talk) // 22/3.1: the origin of the thread is where the talk began
            com.kbhatiya999.jarvis.core.ConversationFeed.startTalk(
                if (cue != null) com.kbhatiya999.jarvis.core.ConversationState.Speaking
                else com.kbhatiya999.jarvis.core.ConversationState.Listening,
            )
            it.connect()
            // Cue for Jarvis to start talking. Not stored in memory.
            if (cue != null) it.sendText(cue)
        }
        main.postDelayed(endSession, MAX_SESSION_MS)
        main.removeCallbacks(lockScreenCapTimeout)
        if (locked() && isPassiveLockMediaSource(source)) {
            main.postDelayed(lockScreenCapTimeout, com.kbhatiya999.jarvis.core.SpeechHold.MAX_LOCK_SCREEN_CAPTURE_SECONDS * 1_000L)
        }
        // 30/3.5 Clear any prior limit; startListening arms openedTalkLimit once opening speech ends and the mic opens.
        main.removeCallbacks(openedTalkLimit)
        otherAudio.start()
        refreshWake() // "only during conversations": start listening for "Jarvis power down"
    }

    private fun allowedNow(pkg: String, ignoreCooldown: Boolean = false, allowLocked: Boolean = false): Boolean {
        val kind = if (allowLocked) com.kbhatiya999.jarvis.core.VoiceKind.INCOMING_MESSAGE else com.kbhatiya999.jarvis.core.VoiceKind.APP_OPENED
        val d = com.kbhatiya999.jarvis.core.VoicePolicy.decide(
            com.kbhatiya999.jarvis.core.VoiceRequest(kind, ignoreCooldown = ignoreCooldown),
            VoiceSnapshot.of(this, pkg = pkg, ignoreCooldown = ignoreCooldown),
        )
        if (!d.allowed) JarvisLog.i(TAG, "not speaking up: ${d.reason}") // 116/1.1
        return d.allowed
    }

    private inner class Callbacks(private val t: Any) : LiveSession.Listener {
        private fun live() = t === token
        override fun onReady() {}

        private val userTurnBuf = StringBuilder()
        override fun onUserText(delta: String) {
            if (!live()) return
            SongPlaybackService.pause(this@ActiveModeService)
            userTurnBuf.append(delta)
            val soFar = userTurnBuf.toString()
            // 145/40.116 Heavy-moment safeguard on live voice transcript (incl. orb): stop immediately, no capture/digest/model.
            if (HeavyMomentStore.shouldIntercept(soFar)) {
                val hasEarlierTurns = session?.talk?.turns?.any { it.user.isNotBlank() } == true
                // 145/40.116 Drop any earlier deltas of this heavy turn from the writer before closing/digesting.
                writer?.dropCurrentUserTurn()
                userTurnBuf.setLength(0)
                session?.closeForHeavyMoment()
                end(sound = false, reason = "heavy moment", suppressDigest = !hasEarlierTurns)
                HeavyMomentStore.triggerIfHeavy(
                    context = this@ActiveModeService,
                    rawWords = soFar,
                    fromVoice = true,
                    putInDraft = true,
                    launchActivity = true,
                )
                return
            }
            writer?.userDelta(delta)
            com.kbhatiya999.jarvis.core.ConversationFeed.delta(
                com.kbhatiya999.jarvis.core.SpeakerWho.YOU,
                delta,
                state = com.kbhatiya999.jarvis.core.ConversationState.Listening,
            )
            userSpokeThisTalk = true
            openingSpeechPending = false
            main.removeCallbacks(openedTalkLimit)
            // They're talking: push the answer window forward on every delta so long pauses or
            // multi-turn speech never run into a stale one-shot timeout before Gemini replies.
            userTurnOpen = true
            val now = System.currentTimeMillis()
            val rantOn = session?.rantMode == true
            val wait = SpeechHold.extendedReplyWaitMs(now, windowEndsAt, REPLY_WAIT_MS, rantMode = rantOn)
            windowEndsAt = maxOf(windowEndsAt, now + wait)
            main.removeCallbacks(listenTimeout)
            main.postDelayed(listenTimeout, wait)
            update(if (rantOn) "Rant Mode (${session?.talk?.rantSegments?.size ?: 0} seg)" else "Listening")
        }

        override fun onJarvisText(delta: String) {
            if (!live()) return
            SongPlaybackService.pause(this@ActiveModeService)
            writer?.jarvisDelta(delta)
            com.kbhatiya999.jarvis.core.ConversationFeed.delta(
                com.kbhatiya999.jarvis.core.SpeakerWho.JARVIS,
                delta,
                state = com.kbhatiya999.jarvis.core.ConversationState.Speaking,
            )
            jarvisSpoke = true
            main.removeCallbacks(listenTimeout)
            update("Speaking")
        }

        override fun onTurnComplete() {
            if (!live()) return
            val spoken = userTurnBuf.toString()
            userTurnBuf.setLength(0)
            if (spoken.isNotBlank()) VoiceQuickCommands.handle(this@ActiveModeService, spoken)
            writer?.closeTurn()
            com.kbhatiya999.jarvis.core.ConversationFeed.finishTurn(
                cutOff = false,
                nextState = if (micOn || session?.rantMode == true) {
                    com.kbhatiya999.jarvis.core.ConversationState.Listening
                } else {
                    com.kbhatiya999.jarvis.core.ConversationState.Speaking
                },
            )
            val heardUser = userTurnOpen
            val addressed = session?.lastTurnReplied ?: jarvisSpoke // 16/2.5: a turn answered by a tool call was meant for Jarvis too
            if (heardUser && addressed) {
                addressedThisTalk = true // 30/3.2
                openingSpeechPending = false
            }
            userTurnOpen = false
            jarvisSpoke = false
            val wait = session?.playbackRemainingMs() ?: 0
            if (endAfterTurn) {
                // It said goodbye: end once that has played.
                main.removeCallbacks(listenTimeout)
                main.removeCallbacks(startListening)
                main.postDelayed(endAfterGoodbye, wait + 300)
                return
            }
            if (heardUser && !addressed) {
                // Speech that wasn't for Jarvis (or user paused mid-thought so Gemini stayed quiet):
                // keep at least listenMs open while the mic is active so an older listenTimeout doesn't cut off mid-thought.
                JarvisLog.i(TAG, "heard speech not meant for Jarvis: keeping listen window open")
                if (micOn && !endAfterTurn) {
                    val now = System.currentTimeMillis()
                    val rantOn = session?.rantMode == true
                    val base = if (rantOn) SpeechHold.RANT_QUIET_MS else listenMs
                    val ext = SpeechHold.staySilentExtendMs(now, windowEndsAt, base)
                    windowEndsAt = maxOf(windowEndsAt, now + ext)
                    main.removeCallbacks(listenTimeout)
                    main.postDelayed(listenTimeout, ext)
                }
                return
            }
            if (session?.rantMode == true) {
                main.removeCallbacks(startListening)
                main.post(startListening)
                return
            }
            // Once Jarvis has finished speaking, open the mic and give the user time to answer.
            main.removeCallbacks(startListening)
            main.postDelayed(startListening, wait + 300)
        }

        override fun onInterrupted() {
            if (!live()) return
            writer?.closeTurn()
            com.kbhatiya999.jarvis.core.ConversationFeed.finishTurn(
                cutOff = true,
                nextState = com.kbhatiya999.jarvis.core.ConversationState.Listening,
            )
        }

        override fun onEndRequested() {
            if (!live()) return
            endAfterTurn = true
            // In case the goodbye never comes.
            main.removeCallbacks(endSession)
            main.postDelayed(endAfterGoodbye, END_FALLBACK_MS)
        }

        override fun onClosed(reason: String?) {
            if (!live()) return
            if (reason != null) JarvisLog.w(TAG, "session closed: $reason")
            end(reason = if (reason != null) "connection closed" else "closed by Gemini", cannotWhy = reason)
        }
    }

    /**
     * The answer window ran out. While the person is still speaking (the mic hears speech, or the transcript is still growing) the talk stays open however long they go on, up to
     * [SpeechHold.CEILING_MS] (15/2.1; it used to give up about ten seconds after the window).
     */
    private val listenTimeout: Runnable = Runnable {
        val s = session
        val now = System.currentTimeMillis()
        // 16/2.5: only this window's words and voice count as "started talking"; once started, 8 s of real quiet ends it.
        val text = if (s != null && s.lastUserTextAt >= windowStartedAt) s.lastUserTextAt else 0L
        if (s != null && SpeechHold.waitingForAnswer(now, s.toolsPending, toolsPendingSince) && !SpeechHold.ceilingReached(now, sessionStartedAt)) {
            // 16/2.6: they are quiet because they are waiting for the answer they asked for (startListening re-arms this timer after Jarvis's turn even while a tool runs).
            if (!waitLogged) { waitLogged = true; JarvisLog.i(TAG, "quiet, but waiting for ${s.toolsPending} answer(s): talk kept open") }
            main.postDelayed(listenTimeout, SpeechHold.RECHECK_MS)
        } else if (s != null && !SpeechHold.mayEnd(now, s.lastVoiceAt, text, sessionStartedAt, s.voiceChunks - windowVoiceBase, rantMode = s.rantMode)) {
            main.postDelayed(listenTimeout, SpeechHold.RECHECK_MS)
        } else {
            if (s != null) logCeiling(now, s)
            end(reason = "nobody spoke to Jarvis in time")
        }
    }

    private val startListening: Runnable = Runnable {
        val s = session ?: return@Runnable
        // Only once Jarvis has finished reading out loud: the listening time starts after its last word.
        val left = s.playbackRemainingMs()
        if (left > 0) {
            main.postDelayed(startListening, left + 300)
            return@Runnable
        }
        if (!micOn) {
            s.startMic()
            micOn = true
        }
        openingSpeechPending = false
        pendingOutcome = null
        val now = System.currentTimeMillis()
        if (micOpenedInTalkAt == 0L) {
            micOpenedInTalkAt = now
            if (sessionSource == com.kbhatiya999.jarvis.core.memory.Memory.WAKE_SOURCE &&
                !SpeechHold.hasUserSpeech(userSpokeThisTalk, s.lastVoiceAt, micOpenedInTalkAt, s.voiceChunks)
            ) {
                main.removeCallbacks(openedTalkLimit)
                main.postDelayed(openedTalkLimit, com.kbhatiya999.jarvis.core.memory.SpeakPolicy.OPENED_TALK_MAX_MS)
            }
        }
        update("Listening")
        com.kbhatiya999.jarvis.core.ConversationFeed.setState(com.kbhatiya999.jarvis.core.ConversationState.Listening)
        windowStartedAt = now
        windowEndsAt = windowStartedAt + listenMs
        windowVoiceBase = s.voiceChunks
        main.removeCallbacks(listenTimeout)
        main.postDelayed(listenTimeout, listenMs)
    }

    /** A tool call started or finished. While any is pending the answer window and the session cap are held; afterwards the cap restarts. */
    private fun toolsChanged(pending: Int) {
        if (pending > 0) {
            if (toolsPendingSince == 0L) toolsPendingSince = System.currentTimeMillis()
            main.removeCallbacks(listenTimeout)
            main.removeCallbacks(endSession)
            // 16/2.6: the timer still runs, so an answer that never comes ends the talk after SpeechHold.ANSWER_WAIT_MS of waiting.
            main.postDelayed(listenTimeout, SpeechHold.RECHECK_MS)
            update("Thinking")
            com.kbhatiya999.jarvis.core.ConversationFeed.setState(com.kbhatiya999.jarvis.core.ConversationState.Thinking)
        } else {
            if (toolsPendingSince > 0) JarvisLog.i(TAG, "answer(s) in after ${(System.currentTimeMillis() - toolsPendingSince) / 1000} s")
            toolsPendingSince = 0L
            waitLogged = false
            main.removeCallbacks(endSession)
            main.postDelayed(endSession, MAX_SESSION_MS)
            // 16/2.6: a fresh answer window from now (after anything Jarvis then says), not what was left of the one that ran while waiting.
            main.removeCallbacks(startListening)
            main.postDelayed(startListening, 300)
        }
    }

    /** A tool's answer came after the talk had ended: it goes to the chat and a notification, so it isn't lost. */
    private fun lateToolResult(name: String, text: String, talkThread: String) {
        JarvisLog.i(TAG, "late result from $name: ${text.length} chars")
        // 22/3.5: into the thread of the talk that asked for it (a thread that was deleted meanwhile makes a new one), not whatever thread is current.
        jarvis.chats.add(talkThread, Message.JARVIS, text)
        if (AndroidPlatform.payment) return // 107/1.1 Payment mode: nothing listens
        // 30/3.1 the notification asks the gate (an answer to the person's own question is always admitted; the ledger counts it)
        if (jarvis.memory.admit(com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin.LATE_RESULT, "late-result", text.take(60)).interrupts) jarvis.platform.notify("Jarvis", text.take(300))
    }

    /** Ends the conversation; [sound] plays the falling "stopped listening" tone (not on power down / shutdown). */
    private fun end(
        sound: Boolean = true,
        reason: String = "ended",
        interruptedOutcome: com.kbhatiya999.jarvis.core.agent.Outcome.Speak? = null,
        cannotWhy: String? = null,
        suppressDigest: Boolean = false,
    ) {
        val hadSession = session != null
        val endedWakeTalk = session != null && sessionSource == com.kbhatiya999.jarvis.core.memory.Memory.WAKE_SOURCE
        val answered = userSpokeThisTalk
        // 30/3.2 "answered" for the ledger and the back-off is an addressed turn; 30/3.5 "not now" is the voice's end_conversation reason.
        val addressed = addressedThisTalk
        val declined = session?.declinedNow == true
        pendingOutcome = null
        openingSpeechPending = false
        main.removeCallbacks(openedTalkLimit)
        if (session != null) JarvisLog.i(TAG, "session end: $reason, after ${(System.currentTimeMillis() - sessionStartedAt) / 1000} s")
        if (sound && session != null && !destroyed) chime(Chime.Kind.SLEEP)
        otherAudio.stop()
        main.removeCallbacks(endAfterGoodbye)
        main.removeCallbacks(endSession)
        main.removeCallbacks(lockScreenCapTimeout)
        main.removeCallbacks(listenTimeout)
        main.removeCallbacks(startListening)
        token = Any()
        val isPassiveMediaContext = isPassiveLockMediaSource(sessionSource) && locked() && externalMediaPlaying()
        session?.let { s ->
            if (isPassiveMediaContext) {
                s.talk.passiveLockScreenMedia = true
            }
        }
        val lastErrKind = session?.lastErrorKind
        session?.close()
        session = null
        micOn = false
        micOpenedInTalkAt = 0L
        if (!suppressDigest) writer?.closeTurn()
        else writer = null
        if (hadSession) {
            if (cannotWhy != null) com.kbhatiya999.jarvis.core.ConversationFeed.cannot(cannotWhy, lastErrKind)
            else com.kbhatiya999.jarvis.core.ConversationFeed.endTalk()
        }
        endAfterTurn = false
        heldForLaunch = false
        abandonFocus()
        jarvis.memory.updateRantUi(false)
        if (instance === this) refreshWake()
        sessionSource = ""
        if (!suppressDigest) {
            if (interruptedOutcome != null) jarvis.memory.talkInterrupted(interruptedOutcome)
            else if (endedWakeTalk) jarvis.memory.talkEnded(addressed, declined)
            // Whatever was said that never reached memory is kept by a digest a minute later.
            if (answered) jarvis.memory.conversationEnded()
        }
        if (stopWhenTalkEnds) {
            stopWhenTalkEnds = false
            stoppedExplicitly = true
            settings.activeEnabled = false
            PhoneAbilitiesController.onExplicitStop(applicationContext)
            stopSelf()
        }
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }

    private fun requestFocus() {
        val sessionToken = token
        focusToken = sessionToken
        AudioFocus.acquire(this, sessionToken) { change ->
            if (sessionToken === token) handleAudioFocusChange(change)
        }
    }

    private fun handleAudioFocusChange(change: Int) {
        if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK || change == AudioManager.AUDIOFOCUS_GAIN) return
        if (change != AudioManager.AUDIOFOCUS_LOSS && change != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) return
        val outcome = pendingOutcome ?: return
        val s = session ?: return
        if (!openingSpeechPending || userSpokeThisTalk || addressedThisTalk) return
        if (!isOpeningTrackSource(sessionSource)) return
        JarvisLog.i(TAG, "opening $sessionSource interrupted by audio focus ($change): stopping playback and falling back")
        s.interrupt()
        end(sound = false, reason = "interrupted by audio focus", interruptedOutcome = outcome)
    }

    private fun abandonFocus() {
        focusToken?.let { AudioFocus.release(this, it) }
        focusToken = null
    }

    private fun createChannel() {
        val channel = NotificationChannel(CHANNEL, "Active mode", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ActiveModeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val talk = PendingIntent.getService(
            this, 2, Intent(this, ActiveModeService::class.java).setAction(ACTION_TALK), PendingIntent.FLAG_IMMUTABLE
        )
        val finishRantPi = PendingIntent.getService(
            this, 3, Intent(this, ActiveModeService::class.java).setAction(ACTION_FINISH_RANT), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (session?.rantMode == true) "Jarvis · Rant Mode (Silent)" else "Jarvis active")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC) // Talk works from the lock screen
            .addAction(0, if (session?.rantMode == true) "Finish Rant" else "Talk", if (session?.rantMode == true) finishRantPi else talk)
            .addAction(0, "Turn off", stop)
            .build()
    }

    private fun onRantChanged(active: Boolean, talkObj: com.kbhatiya999.jarvis.core.Talk) {
        jarvis.memory.updateRantUi(active, talkObj)
        if (active) {
            main.removeCallbacks(openedTalkLimit)
            val s = session
            if (s != null && !micOn) {
                main.removeCallbacks(startListening)
                main.post(startListening)
            }
            val now = System.currentTimeMillis()
            windowEndsAt = maxOf(windowEndsAt, now + SpeechHold.RANT_QUIET_MS)
            main.removeCallbacks(listenTimeout)
            main.postDelayed(listenTimeout, SpeechHold.RANT_QUIET_MS)
            update("Rant Mode · ${talkObj.rantSegments.size} seg · ${talkObj.rantChars()} ch")
        } else {
            update(if (micOn) "Listening" else idleText())
        }
    }

    private fun toggleRantFromService() {
        val s = session
        if (s == null) {
            talk()
            session?.setRantMode(true, "service_toggle")
            return
        }
        s.setRantMode(!s.rantMode, "service_toggle")
    }

    private fun finishRantFromService(talkOverride: com.kbhatiya999.jarvis.core.Talk? = null) {
        val s = session
        val talkObj = talkOverride ?: s?.talk ?: return
        s?.flushPendingRantTail()
        s?.setRantMode(false, "service_finish")
        jarvis.memory.finishRantAndHandOff(talkObj)
        end(sound = true, reason = "rant finished")
    }

    private fun update(text: String) {
        if (AndroidPlatform.payment) return // 107/1.1 Payment mode: nothing listens
        if (text == shownText) return // battery updates call this often
        shownText = text
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    companion object {
        private const val TAG = "Active"
        private const val CHANNEL = "active_mode"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "com.kbhatiya999.jarvis.STOP"
        private const val ACTION_STOP_AFTER_TALK = "com.kbhatiya999.jarvis.STOP_AFTER_TALK"
        private const val ACTION_TEST = "com.kbhatiya999.jarvis.TEST"
        private const val ACTION_TALK = "com.kbhatiya999.jarvis.TALK"
        private const val ACTION_REFRESH = "com.kbhatiya999.jarvis.REFRESH_WAKE"
        private const val ACTION_RESTART_WAKE = "com.kbhatiya999.jarvis.RESTART_WAKE"
        private const val ACTION_WAKE = "com.kbhatiya999.jarvis.WAKE"
        private const val ACTION_SLEEP = "com.kbhatiya999.jarvis.SLEEP"
        private const val ACTION_TOGGLE_RANT = "com.kbhatiya999.jarvis.TOGGLE_RANT"
        private const val ACTION_FINISH_RANT = "com.kbhatiya999.jarvis.FINISH_RANT"
        private const val EXTRA_ROUTINE = "routine"
        private const val EXTRA_CONTEXT = "context"
        private const val ROUTINE_POLL_MS = 250L
        private const val ROUTINE_QUIET_MAX_MS = 6_000L
        private const val END_FALLBACK_MS = 8_000L
        private const val WAKE_RECHECK_MS = 5 * 60_000L

        private const val REPLY_WAIT_MS = 10_000L
        private const val MAX_SESSION_MS = 3 * 60_000L
        private const val UNLOCK_DEDUPE_MS = 10_000L

        @Volatile
        private var instance: ActiveModeService? = null

        /** When the screen went off (null while it is on): the senses use it to tell a long night from a short pause. */
        @Volatile
        var screenOffSince: Long? = null

        val running get() = instance != null

        /** True while the offline "Jarvis" listener thread is alive. */
        val wakeAlive: Boolean get() = instance?.wake?.alive == true

        /** True while the wake listener is loading its offline model or waiting for [MicHub] to finish opening. */
        val wakeStarting: Boolean
            get() = instance?.let { svc ->
                val w = svc.wake ?: return@let false
                w.isLoading || (w.alive && !MicHub.recording && MicHub.starting && !svc.micOpenFailed)
            } == true

        /** True while the wake listener is intentionally paused (speaking, locked trial, or Gemini hand-off). */
        val wakeHeld: Boolean get() = instance?.let { it.heldForSpeech || it.heldForLaunch } == true

        /** True while a live talk session is actively capturing mic audio. */
        val sessionMicActive: Boolean get() = instance?.let { it.session != null && it.micOn } == true

        /** Reason the wake listener is resting to save battery, or null. */
        val wakePausedReason: String? get() = instance?.wakePaused

        /** True only when [MicHub] is actively recording for either wake listening or a live talk. */
        fun isListenerRecording(): Boolean = MicHub.recording && (wakeAlive || sessionMicActive)

        /** A conversation is going now (Jarvis is awake): the Wake button shows it. Read on the main thread, like the rest of the service's state. */
        val awake: Boolean get() = instance?.session != null

        /** Like saying "Jarvis power down": stops the conversation at once and goes back to waiting for the phrase (the Wake button's second tap). */
        fun sleep(context: Context) {
            context.startService(Intent(context, ActiveModeService::class.java).setAction(ACTION_SLEEP))
        }

        /** 13/6.3 Holds (true) or releases the "Jarvis" listener while the Gemini helper speaks into Gemini Live. Main thread; does nothing when active mode is off. */
        fun holdListener(hold: Boolean) {
            val s = instance ?: return
            if (s.heldForSpeech == hold) return
            s.heldForSpeech = hold
            s.refreshWake()
        }

        /** 145/40.137 Takes the listener hold only if no other caller already holds it; returns true iff acquired. Main thread. */
        fun acquireListenerHold(): Boolean {
            val s = instance ?: return false
            if (s.heldForSpeech || s.heldForLaunch) return false
            s.heldForSpeech = true
            s.refreshWake()
            return true
        }

        /** 42/1.3 Releases mic capture and wake listener right before auto-launching Gemini, then closes session & abandons audio focus after the brief goodbye plays (or fallback timeout). Main thread. */
        fun releaseAudioForHandoff() {
            val s = instance ?: return
            s.main.removeCallbacks(s.startListening)
            s.main.removeCallbacks(s.listenTimeout)
            s.heldForLaunch = true
            s.session?.stopMic()
            s.micOn = false
            s.endAfterTurn = true
            s.refreshWake()
            if (s.session != null) {
                val wait = (s.session?.playbackRemainingMs() ?: 0L).coerceAtLeast(0L)
                s.main.removeCallbacks(s.endAfterGoodbye)
                s.main.postDelayed(s.endAfterGoodbye, wait + 2_500L)
            }
        }

        /** 86/3.2 A tapped choice goes into the running talk. False when there is none. */
        fun say(text: String): Boolean = instance?.session?.let { it.sendText(text); true } ?: false

        /** The chat screen is starting its conversation: end active mode's, so only one Jarvis talks. Main thread. */
        fun endForChat() {
            CoachVoiceService.endLiveForOtherTalk("the chat screen took over")
            val s = instance ?: return
            if (s.session != null) s.end(sound = false, reason = "the chat screen took over")
        }

        /** For the agent: say [o] now if active mode is on and it's a good moment; false → the agent notifies. Main thread. */
        fun speak(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak): Boolean {
            // 86/2.1 ask first: Jarvis never starts talking by itself. Refusing here sends it as a notification with a Talk button.
            val kind = if (o.source == com.kbhatiya999.jarvis.core.agent.TimedReminders.SOURCE) com.kbhatiya999.jarvis.core.VoiceKind.TIMED_REMINDER
                else if (o.proactive) com.kbhatiya999.jarvis.core.VoiceKind.PROACTIVE_TALK
                else com.kbhatiya999.jarvis.core.VoiceKind.AGENT_REPLY
            if (com.kbhatiya999.jarvis.core.VoicePolicy.isAskFirst(kind)) return false
            instance?.let { return it.speakForAgent(o) }
            if (AndroidPlatform.payment) return false // 107/1.1 Payment mode: nothing listens
            if (OneJarvis.coach != null) return false
            // Active mode is off, but the chat screen is talking: say it there.
            val chat = OneJarvis.chat ?: return false
            chat.sendText("(${o.prompt})")
            return true
        }

        /** Called by AppWatcher on the main thread. */
        fun onAppOpened(pkg: String) {
            instance?.appOpened(pkg)
        }

        /**
         * Starts the service; false when Android refused (27/1.3: `ForegroundServiceStartNotAllowedException` from the background, or anything else), so a caller can fall
         * back instead of crashing. The owner's "active mode on" is never cleared by a refusal: the next visible moment starts it.
         */
        fun start(context: Context): Boolean {
            if (AndroidPlatform.paymentOn(context)) return false // 107/1.1 Payment mode: nothing listens
            return try {
                context.startForegroundService(Intent(context, ActiveModeService::class.java))
                true
            } catch (e: Exception) {
                JarvisLog.w(TAG, "Android refused to start active mode", e)
                noteStartFailed(context)
                false
            }
        }

        /** 27/1.3: when a start last failed (0 = never, or it has run since). The routine page shows it. */
        fun lastStartFailedAt(context: Context): Long = state(context).getLong(KEY_START_FAILED, 0L)

        internal fun noteStartFailed(context: Context) = state(context).edit().putLong(KEY_START_FAILED, System.currentTimeMillis()).apply()

        private fun state(context: Context) = context.getSharedPreferences("jarvis_active_state", Context.MODE_PRIVATE)
        private const val KEY_START_FAILED = "start_failed_at"

        /**
         * 27/1.1: a routine wanted Jarvis but active mode's service is stopped (Android won't let it start the mic from the background). Say so with a
         * notification whose tap opens Jarvis Talk: a tap is allowed to start the mic, so it does what the routine could not.
         */
        fun notifyAsleep(context: Context) {
            if (AndroidPlatform.paymentOn(context)) return // 107/1.1 Payment mode: nothing listens
            val (title, text) = AsleepWake.note(Settings(context).activeEnabled)
            val nm = context.getSystemService(NotificationManager::class.java)
            val inQuiet = VoiceSnapshot.isQuietHourAt(context, System.currentTimeMillis())
            val targetChannel = if (inQuiet) Notices.QUIET else ASLEEP_CHANNEL
            if (inQuiet) Notices.ensureQuiet(nm) else nm.createNotificationChannel(NotificationChannel(ASLEEP_CHANNEL, "Jarvis could not wake", NotificationManager.IMPORTANCE_HIGH))
            val tap = PendingIntent.getActivity(
                context, REQ_ASLEEP,
                Intent(context, TalkActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val n = androidx.core.app.NotificationCompat.Builder(context, targetChannel)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(if (inQuiet) androidx.core.app.NotificationCompat.PRIORITY_LOW else androidx.core.app.NotificationCompat.PRIORITY_HIGH)
                .apply {
                    if (inQuiet) {
                        setSound(null)
                        setVibrate(null)
                    } else {
                        setCategory(androidx.core.app.NotificationCompat.CATEGORY_REMINDER)
                    }
                }
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setTimeoutAfter(10 * 60_000L)
                .build()
            try { nm.notify(NOTE_ASLEEP, n) } catch (e: SecurityException) { JarvisLog.w(TAG, "cannot post the asleep notification", e) }
            JarvisLog.w(TAG, "routine wake found active mode stopped: posted \"$title\"")
        }

        private const val ASLEEP_CHANNEL = "wake_missed"
        private const val NOTE_ASLEEP = 4301
        private const val REQ_ASLEEP = 51

        fun stop(context: Context) {
            instance?.stoppedExplicitly = true
            PhoneAbilitiesController.onExplicitStop(context)
            context.stopService(Intent(context, ActiveModeService::class.java))
        }

        /** 145/40.128 Stops the wake-word listener, clears pending wake checks, releases the wake lock, and stops the service immediately. */
        fun stopForPayment(context: Context) {
            instance?.let { svc ->
                svc.stoppedExplicitly = true
                svc.wake?.stop()
                val clear = {
                    svc.main.removeCallbacks(svc.recheckWake)
                    svc.main.removeCallbacks(svc.routineWait)
                    svc.wake?.stop()
                    svc.wake = null
                    svc.holdWake(false)
                }
                if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) clear() else svc.main.post(clear)
            }
            stop(context)
        }

        /** 15/3.1: stops active mode once the talk that is going ends (at once when none is): the voice model's "turn it off" must not cut its own goodbye. */
        fun stopAfterTalk(context: Context) {
            if (running) context.startService(Intent(context, ActiveModeService::class.java).setAction(ACTION_STOP_AFTER_TALK))
        }

        /** Only while the service runs (it holds the mic): Jarvis greets you and listens. */
        fun talk(context: Context) {
            if (AndroidPlatform.paymentOn(context)) return // 107/1.1 Payment mode: nothing listens
            context.startService(Intent(context, ActiveModeService::class.java).setAction(ACTION_TALK))
        }

        /** Picks up a talk Jarvis wanted to start ([about] is what it wanted to say): only while the service runs. */
        fun talk(context: Context, about: String?) {
            if (AndroidPlatform.paymentOn(context)) return // 107/1.1 Payment mode: nothing listens
            context.startService(Intent(context, ActiveModeService::class.java).setAction(ACTION_TALK).apply { if (about != null) putExtra(EXTRA_CONTEXT, about) })
        }

        /** Like saying "Jarvis wake up": an instant reply, then it listens (e.g. from a Google Home routine). */
        fun wake(context: Context, fromRoutine: Boolean = false) {
            if (AndroidPlatform.paymentOn(context)) return // 107/1.1 Payment mode: nothing listens
            context.startService(
                Intent(context, ActiveModeService::class.java).setAction(ACTION_WAKE).putExtra(EXTRA_ROUTINE, fromRoutine)
            )
        }

        /** The wake phrase setting changed (or its model arrived). */
        fun refreshWake(context: Context) {
            if (AndroidPlatform.paymentOn(context)) { // 107/1.1 Payment mode: nothing listens
                instance?.let { it.main.post { it.refreshWake() } }
                return
            }
            if (running) context.startService(Intent(context, ActiveModeService::class.java).setAction(ACTION_REFRESH))
        }

        /** Explicitly stops, discards, and recreates the wake listener inside a running service. */
        fun restartWake(context: Context) {
            if (AndroidPlatform.paymentOn(context)) return
            if (running) context.startService(Intent(context, ActiveModeService::class.java).setAction(ACTION_RESTART_WAKE))
            else start(context)
        }

        fun test(context: Context) {
            context.startService(Intent(context, ActiveModeService::class.java).setAction(ACTION_TEST))
        }

        fun isRanting(): Boolean = instance?.session?.rantMode == true

        fun toggleRant(context: Context) {
            context.startService(Intent(context, ActiveModeService::class.java).setAction(ACTION_TOGGLE_RANT))
        }

        fun finishRant(context: Context) {
            context.startService(Intent(context, ActiveModeService::class.java).setAction(ACTION_FINISH_RANT))
        }
    }
}
