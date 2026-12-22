package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicLong

/**
 * 111/1.9 The single place that decides how a line of speech is spoken:
 * uses [MartinVoice] when the Martin James voice is enabled and its files are present,
 * otherwise falls back to [SystemVoice].
 * Also owns listener hold ([ActiveModeService.holdListener]) and the per-utterance timeout.
 */
object Speaker {
    private val main = Handler(Looper.getMainLooper())
    private val tokenGen = AtomicLong(0L)
    private val lock = Any()

    @Volatile private var activeToken = 0L
    @Volatile private var activeUsingMartin = false
    @Volatile private var speaking = false
    @Volatile private var listenerHeld = false
    @Volatile private var activeCallback: ((Boolean, String) -> Unit)? = null
    @Volatile private var activeTimeout: Runnable? = null

    /** True while a [say] utterance or a [MartinVoice] streaming turn is active. */
    val active: Boolean
        get() = speaking || MartinVoice.busyMs() > 0L

    /** True when speech output is currently routed to the on-device voice converter. */
    fun usesConvertedVoice(context: Context): Boolean =
        MartinVoice.enabled(context) && RvcEngine.available(context)

    /**
     * Speaks [text] through [MartinVoice] when enabled and available, else [SystemVoice].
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
        onDone: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        if (text.isBlank()) {
            main.post { onDone(false, "nothing to say") }
            return
        }
        stop()

        val useMartin = usesConvertedVoice(context)
        val token = synchronized(lock) {
            val t = tokenGen.incrementAndGet()
            activeToken = t
            activeUsingMartin = useMartin
            speaking = true
            activeCallback = onDone
            if (holdListener) {
                listenerHeld = true
            }
            t
        }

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

        if (useMartin) {
            MartinVoice.speak(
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
        val (cb, releaseHold, stopMartin, stopSystem) = synchronized(lock) {
            tokenGen.incrementAndGet()
            activeTimeout?.let { main.removeCallbacks(it) }
            activeTimeout = null
            val wasSpeaking = speaking
            val wasMartin = activeUsingMartin
            val wasHold = listenerHeld
            val callback = activeCallback
            speaking = false
            activeUsingMartin = false
            listenerHeld = false
            activeCallback = null
            StopPlan(
                cb = callback,
                releaseHold = wasHold,
                stopMartin = (wasSpeaking && wasMartin) || MartinVoice.busyMs() > 0L,
                stopSystem = wasSpeaking && !wasMartin,
            )
        }
        if (stopMartin) MartinVoice.stop()
        if (stopSystem) SystemVoice.stop()
        if (releaseHold) ActiveModeService.holdListener(false)
        if (cb != null) main.post { cb(false, "stopped") }
    }

    private fun finish(token: Long, ok: Boolean, note: String, stopEngine: Boolean) {
        val (cb, releaseHold, stopMartin, stopSystem) = synchronized(lock) {
            if (activeToken != token || !speaking) return
            tokenGen.incrementAndGet()
            activeTimeout?.let { main.removeCallbacks(it) }
            activeTimeout = null
            val wasMartin = activeUsingMartin
            val wasHold = listenerHeld
            val callback = activeCallback
            speaking = false
            activeUsingMartin = false
            listenerHeld = false
            activeCallback = null
            StopPlan(
                cb = callback,
                releaseHold = wasHold,
                stopMartin = stopEngine && wasMartin,
                stopSystem = stopEngine && !wasMartin,
            )
        }
        if (stopMartin) MartinVoice.stop()
        if (stopSystem) SystemVoice.stop()
        if (releaseHold) ActiveModeService.holdListener(false)
        if (cb != null) main.post { cb(ok, note) }
    }

    private data class StopPlan(
        val cb: ((Boolean, String) -> Unit)?,
        val releaseHold: Boolean,
        val stopMartin: Boolean,
        val stopSystem: Boolean,
    )
}
