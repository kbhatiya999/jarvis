package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import com.kbhatiya999.jarvis.core.ConversationFeed
import com.kbhatiya999.jarvis.core.ConversationState
import java.util.concurrent.atomic.AtomicLong

/**
 * 111/1.9, 111/1.31 The single place that decides how a line of speech is spoken:
 * 1) [DirectVoice] when the Martin James voice is enabled, mode is `"direct"`, and the `martin` small voice files exist.
 * 2) [MartinVoice] (voice converter) when enabled and converter files exist.
 * 3) [SystemVoice] otherwise.
 * Also owns listener hold ([ActiveModeService.holdListener]) and the per-utterance timeout.
 */
object Speaker {
    private const val PREFS = "jarvis_voice"
    const val KEY_MODE = "martin_voice_mode"
    const val MODE_DIRECT = "direct"
    const val MODE_CONVERTED = "converted"

    private val main = Handler(Looper.getMainLooper())
    private val tokenGen = AtomicLong(0L)
    private val lock = Any()

    @Volatile private var activeToken = 0L
    @Volatile private var activeBackend: SpeechBackend? = null
    @Volatile private var speaking = false
    @Volatile private var listenerHeld = false
    @Volatile private var activeCallback: ((Boolean, String) -> Unit)? = null
    @Volatile private var activeTimeout: Runnable? = null

    /** True while a [say] utterance or any backend streaming turn is active. */
    val active: Boolean
        get() = speaking || DirectVoice.busyMs() > 0L || MartinVoice.busyMs() > 0L

    fun mode(context: Context): String {
        val saved = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, MODE_DIRECT)
        return if (saved == MODE_CONVERTED) MODE_CONVERTED else MODE_DIRECT
    }

    fun setMode(context: Context, value: String) {
        val normalized = if (value == MODE_CONVERTED) MODE_CONVERTED else MODE_DIRECT
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODE, normalized).apply()
    }

    /** Returns the custom [SpeechBackend] to use right now, or null for [SystemVoice]. */
    fun selectedBackend(context: Context, personaId: String? = null): SpeechBackend? {
        if (!MartinVoice.enabled(context, personaId)) return null
        if (mode(context) == MODE_DIRECT && DirectVoice.available(context)) return DirectVoice
        if (RvcEngine.available(context)) return MartinVoice
        return null
    }

    /** True when speech output is currently routed to [DirectVoice] or [MartinVoice]. */
    fun usesConvertedVoice(context: Context): Boolean = selectedBackend(context) != null

    /**
     * Speaks [text] through [selectedBackend] when available, else [SystemVoice].
     * [onDone] is called exactly once on the main thread with `(ok, note)`.
     */
    fun say(
        context: Context,
        text: String,
        rate: Float = 1f,
        pitch: Float = 1f,
        utteranceId: String = SystemVoice.nextId("spk"),
        usage: Int = AudioAttributes.USAGE_ASSISTANT,
        timeoutMs: Long = SystemVoice.DEFAULT_SPEAK_TIMEOUT_MS,
        holdListener: Boolean = false,
        personaId: String? = null,
        onDone: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        if (text.isBlank()) {
            main.post { onDone(false, "nothing to say") }
            return
        }
        stop()

        val backend = selectedBackend(context, personaId)
        val token = synchronized(lock) {
            val t = tokenGen.incrementAndGet()
            activeToken = t
            activeBackend = backend
            speaking = true
            activeCallback = onDone
            ConversationFeed.sayLine(text)

        if (holdListener) {
                listenerHeld = true
            }
            t
        }

        ConversationFeed.sayLine(text)

        if (holdListener) {
            ActiveModeService.holdListener(true)
        }

        if (timeoutMs > 0L) {
            val r = Runnable {
                val shouldStop = synchronized(lock) { activeToken == token && speaking }
                if (shouldStop) {
                    finish(token, false, "it took too long", stopEngine = true)
                }
            }
            synchronized(lock) {
                if (activeToken == token) {
                    activeTimeout = r
                    main.postDelayed(r, timeoutMs)
                }
            }
        }

        val doneHandler: (Boolean, String) -> Unit = { ok, note ->
            finish(token, ok, note, stopEngine = false)
        }

        if (backend != null) {
            backend.speak(
                context = context,
                text = text,
                rate = rate,
                pitch = pitch,
                onDone = doneHandler,
            )
        } else {
            SystemVoice.speak(
                context = context,
                text = text,
                rate = rate,
                pitch = pitch,
                utteranceId = utteranceId,
                usage = usage,
                timeoutMs = timeoutMs,
                onDone = doneHandler,
            )
        }
    }

    /** Stops whatever speech is currently playing (one-shot or streaming). */
    fun stop() {
        val plan = synchronized(lock) {
            tokenGen.incrementAndGet()
            activeTimeout?.let { main.removeCallbacks(it) }
            activeTimeout = null
            val wasSpeaking = speaking
            val backend = activeBackend
            val wasHold = listenerHeld
            val callback = activeCallback
            speaking = false
            activeBackend = null
            listenerHeld = false
            activeCallback = null
            StopPlan(
                wasSpeaking = wasSpeaking,
                cb = callback,
                releaseHold = wasHold,
                backendToStop = backend,
                stopAllCustom = true,
                stopSystem = wasSpeaking && backend == null,
            )
        }
        if (plan.wasSpeaking) {
            ConversationFeed.finishLine(cutOff = true, nextState = ConversationState.Idle)
        }
        if (plan.stopAllCustom) {
            if (plan.backendToStop === DirectVoice || DirectVoice.busyMs() > 0L) DirectVoice.stop()
            if (plan.backendToStop === MartinVoice || MartinVoice.busyMs() > 0L) MartinVoice.stop()
        } else {
            plan.backendToStop?.stop()
        }
        if (plan.stopSystem) SystemVoice.stop()
        if (plan.releaseHold) ActiveModeService.holdListener(false)
        if (plan.cb != null) main.post { plan.cb(false, "stopped") }
    }

    private fun finish(token: Long, ok: Boolean, note: String, stopEngine: Boolean) {
        val plan = synchronized(lock) {
            if (activeToken != token || !speaking) return
            tokenGen.incrementAndGet()
            activeTimeout?.let { main.removeCallbacks(it) }
            activeTimeout = null
            val backend = activeBackend
            val wasHold = listenerHeld
            val callback = activeCallback
            speaking = false
            activeBackend = null
            listenerHeld = false
            activeCallback = null
            StopPlan(
                wasSpeaking = true,
                cb = callback,
                releaseHold = wasHold,
                backendToStop = if (stopEngine) backend else null,
                stopAllCustom = false,
                stopSystem = stopEngine && backend == null,
            )
        }
        ConversationFeed.finishLine(cutOff = !ok, nextState = ConversationState.Idle)
        plan.backendToStop?.stop()
        if (plan.stopSystem) SystemVoice.stop()
        if (plan.releaseHold) ActiveModeService.holdListener(false)
        if (plan.cb != null) main.post { plan.cb(ok, note) }
    }

    private data class StopPlan(
        val wasSpeaking: Boolean,
        val cb: ((Boolean, String) -> Unit)?,
        val releaseHold: Boolean,
        val backendToStop: SpeechBackend?,
        val stopAllCustom: Boolean,
        val stopSystem: Boolean,
    )
}
