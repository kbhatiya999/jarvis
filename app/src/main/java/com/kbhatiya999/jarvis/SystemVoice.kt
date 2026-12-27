package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.kbhatiya999.jarvis.core.JarvisLog
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 111/1.9 The only owner of Android's [TextToSpeech] instance in the app.
 * Handles lazy initialization with timeout, per-call rate/pitch/audio attributes/utterance id,
 * synthesis to WAV for the voice converter, direct playback (async and blocking), stop, and shutdown.
 */
object SystemVoice {
    private const val TAG = "SystemVoice"
    private const val TTS_INIT_TIMEOUT_S = 15L
    private const val SYNTH_TIMEOUT_S = 30L
    const val DEFAULT_SPEAK_TIMEOUT_MS = 45_000L

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "system-voice").apply { isDaemon = true }
    }
    private val ttsLock = Any()
    private val idCounter = AtomicLong(0L)
    private val generation = AtomicLong(0L)
    private val activeBlocking = AtomicInteger(0)
    private val focusToken = Any()

    /** True while [SystemVoice] is speaking, initializing speech, or synthesizing audio. */
    val isBusy: Boolean
        get() = activeUtteranceId != null || activeBlocking.get() > 0 || pendingLatches.isNotEmpty() || pendingAsync.isNotEmpty()

    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var activeCallback: ((Boolean, String) -> Unit)? = null
    @Volatile private var activeTimeout: Runnable? = null
    @Volatile private var activeApp: Context? = null
    @Volatile private var activeUtteranceId: String? = null

    private val pendingLatches = ConcurrentHashMap<String, CountDownLatch>()
    private val pendingErrors = ConcurrentHashMap<String, String>()
    private val pendingAsync = ConcurrentHashMap<String, (Boolean, String) -> Unit>()

    fun nextId(prefix: String = "sv"): String = "$prefix-${idCounter.incrementAndGet()}"

    /**
     * Speaks [text] through Android [TextToSpeech] on the background worker.
     * [onDone] is called exactly once on the main thread.
     */
    fun speak(
        context: Context,
        text: String,
        rate: Float = 1f,
        pitch: Float = 1f,
        utteranceId: String = nextId("sv"),
        usage: Int = AudioAttributes.USAGE_ASSISTANT,
        timeoutMs: Long = DEFAULT_SPEAK_TIMEOUT_MS,
        onDone: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        val app = context.applicationContext
        if (text.isBlank()) {
            main.post { onDone(false, "nothing to say") }
            return
        }
        stop()
        val gen = generation.incrementAndGet()
        activeApp = app
        activeCallback = onDone
        activeUtteranceId = utteranceId

        val timeoutRunnable = Runnable {
            if (generation.get() == gen) {
                finishAsync(gen, false, "it took too long", stopEngine = true)
            }
        }
        activeTimeout = timeoutRunnable
        if (timeoutMs > 0L) {
            main.postDelayed(timeoutRunnable, timeoutMs)
        }

        worker.execute {
            if (generation.get() != gen) return@execute
            val focusRes = AudioFocus.acquire(app, focusToken) { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    if (generation.get() == gen) stop()
                }
            }
            if (focusRes != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                JarvisLog.w(TAG, "audio focus not granted ($focusRes); continuing")
            }

            val engine = getOrCreateTts(app)
            if (engine == null) {
                finishAsync(gen, false, "the phone's voice did not start", stopEngine = false)
                return@execute
            }
            if (generation.get() != gen) {
                AudioFocus.release(app, focusToken)
                return@execute
            }

            val doneForUtterance: (Boolean, String) -> Unit = { ok, note ->
                finishAsync(gen, ok, if (ok) "${text.length} characters" else note, stopEngine = false)
            }
            pendingAsync[utteranceId] = doneForUtterance

            val rc = synchronized(ttsLock) {
                if (generation.get() != gen) {
                    pendingAsync.remove(utteranceId)
                    AudioFocus.release(app, focusToken)
                    return@execute
                }
                try {
                    engine.setSpeechRate(rate)
                    engine.setPitch(pitch)
                    engine.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(usage)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
                } catch (e: Exception) {
                    JarvisLog.w(TAG, "TextToSpeech.speak threw: ${e.message}")
                    TextToSpeech.ERROR
                }
            }
            if (rc != TextToSpeech.SUCCESS) {
                pendingAsync.remove(utteranceId)
                finishAsync(gen, false, "the phone's voice refused the text", stopEngine = false)
            }
        }
    }

    /**
     * Blocking variant for sequential playback on a caller-owned worker thread (e.g. [MartinVoice]).
     * Returns true when [text] finished speaking cleanly.
     */
    internal fun speakBlocking(
        context: Context,
        text: String,
        rate: Float = 1f,
        pitch: Float = 1f,
        utteranceId: String = nextId("svb"),
        usage: Int = AudioAttributes.USAGE_ASSISTANT,
        timeoutMs: Long = DEFAULT_SPEAK_TIMEOUT_MS,
        shouldContinue: () -> Boolean = { true },
    ): Boolean {
        if (!shouldContinue()) return false
        activeBlocking.incrementAndGet()
        try {
            val engine = getOrCreateTts(context.applicationContext) ?: return false
            if (!shouldContinue()) return false

            val latch = CountDownLatch(1)
            pendingErrors.remove(utteranceId)
            pendingLatches[utteranceId] = latch

            val rc = synchronized(ttsLock) {
                if (!shouldContinue()) {
                    pendingLatches.remove(utteranceId)
                    return false
                }
                try {
                    engine.setSpeechRate(rate)
                    engine.setPitch(pitch)
                    engine.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(usage)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
                } catch (e: Exception) {
                    JarvisLog.w(TAG, "TextToSpeech.speak threw: ${e.message}")
                    TextToSpeech.ERROR
                }
            }
            if (rc != TextToSpeech.SUCCESS) {
                pendingLatches.remove(utteranceId)
                JarvisLog.w(TAG, "system voice speak refused text ($rc)")
                return false
            }
            val done = try {
                latch.await(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                false
            }
            pendingLatches.remove(utteranceId)
            val err = pendingErrors.remove(utteranceId)
            if (!done) {
                JarvisLog.w(TAG, "system voice speak timed out")
                return false
            }
            if (err != null) {
                JarvisLog.w(TAG, "system voice speak failed: $err")
                return false
            }
            return true
        } finally {
            activeBlocking.decrementAndGet()
        }
    }

    /**
     * Synthesizes [text] into [outFile] (WAV). Must be called off the main thread.
     * Returns null on success, or a short error description on failure.
     */
    fun synthesizeToFile(
        context: Context,
        text: String,
        outFile: File,
        utteranceId: String = nextId("syn"),
        rate: Float = 1f,
        pitch: Float = 1f,
        usage: Int = AudioAttributes.USAGE_ASSISTANT,
        shouldContinue: () -> Boolean = { true },
    ): String? {
        if (!shouldContinue()) return "stopped"
        activeBlocking.incrementAndGet()
        try {
            val engine = getOrCreateTts(context.applicationContext) ?: return "system TextToSpeech did not start"
            if (!shouldContinue()) return "stopped"

            val latch = CountDownLatch(1)
            pendingErrors.remove(utteranceId)
            pendingLatches[utteranceId] = latch

            val rc = synchronized(ttsLock) {
                if (!shouldContinue()) {
                    pendingLatches.remove(utteranceId)
                    return "stopped"
                }
                try {
                    engine.setSpeechRate(rate)
                    engine.setPitch(pitch)
                    engine.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(usage)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    )
                    engine.synthesizeToFile(text, null, outFile, utteranceId)
                } catch (e: Exception) {
                    JarvisLog.w(TAG, "synthesizeToFile threw: ${e.message}")
                    TextToSpeech.ERROR
                }
            }
            if (rc != TextToSpeech.SUCCESS) {
                pendingLatches.remove(utteranceId)
                return "enqueue returned $rc"
            }
            val done = try {
                latch.await(SYNTH_TIMEOUT_S, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                false
            }
            pendingLatches.remove(utteranceId)
            val err = pendingErrors.remove(utteranceId)
            if (!done) return "timeout"
            if (err != null) return err
            if (!outFile.isFile || outFile.length() <= 44L) return "empty wav output"
            return null
        } finally {
            activeBlocking.decrementAndGet()
        }
    }

    /** Stops any active playback or synthesis immediately and releases waiting callers. */
    fun stop() {
        generation.incrementAndGet()
        activeTimeout?.let { main.removeCallbacks(it) }
        activeTimeout = null
        activeUtteranceId?.let { pendingAsync.remove(it) }
        activeUtteranceId = null

        synchronized(ttsLock) {
            try { tts?.stop() } catch (_: Exception) {}
        }

        val keys = pendingLatches.keys.toList()
        for (k in keys) {
            pendingErrors[k] = "stopped"
            pendingLatches.remove(k)?.countDown()
        }

        activeApp?.let { AudioFocus.release(it, focusToken) }
        val cb = activeCallback
        activeCallback = null
        if (cb != null) main.post { cb(false, "stopped") }
    }

    /** Stops active playback and tears down the underlying [TextToSpeech] instance. */
    fun shutdown() {
        stop()
        synchronized(ttsLock) {
            try { tts?.shutdown() } catch (_: Exception) {}
            tts = null
        }
    }

    private fun finishAsync(gen: Long, ok: Boolean, note: String, stopEngine: Boolean) {
        if (generation.get() != gen) return
        generation.incrementAndGet()
        activeTimeout?.let { main.removeCallbacks(it) }
        activeTimeout = null
        activeUtteranceId?.let { pendingAsync.remove(it) }
        activeUtteranceId = null
        if (stopEngine) {
            synchronized(ttsLock) {
                try { tts?.stop() } catch (_: Exception) {}
            }
        }
        activeApp?.let { AudioFocus.release(it, focusToken) }
        val cb = activeCallback
        activeCallback = null
        if (cb != null) main.post { cb(ok, note) }
    }

    private fun getOrCreateTts(app: Context): TextToSpeech? = synchronized(ttsLock) {
        tts?.let { return it }
        val ready = CountDownLatch(1)
        var ok = false
        var created: TextToSpeech? = null
        main.post {
            try {
                created = TextToSpeech(app) { status ->
                    ok = status == TextToSpeech.SUCCESS
                    ready.countDown()
                }
            } catch (e: Exception) {
                JarvisLog.w(TAG, "failed to construct TextToSpeech: ${e.message}")
                ready.countDown()
            }
        }
        val finished = try {
            ready.await(TTS_INIT_TIMEOUT_S, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            false
        }
        val engine = created
        if (!finished || !ok || engine == null) {
            JarvisLog.w(TAG, "TextToSpeech init failed (finished=$finished, ok=$ok)")
            try { engine?.shutdown() } catch (_: Exception) {}
            return null
        }
        try {
            val res = engine.setLanguage(Locale.getDefault())
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                JarvisLog.w(TAG, "default locale ${Locale.getDefault()} not supported by TTS ($res); using engine default")
            }
        } catch (_: Exception) {}
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (utteranceId == null) return
                pendingLatches.remove(utteranceId)?.countDown()
                pendingAsync.remove(utteranceId)?.invoke(true, "spoken")
            }
            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (utteranceId == null) return
                pendingErrors[utteranceId] = "stopped"
                pendingLatches.remove(utteranceId)?.countDown()
                pendingAsync.remove(utteranceId)?.invoke(false, "stopped")
            }
            @Deprecated("old API")
            override fun onError(utteranceId: String?) {
                if (utteranceId == null) return
                pendingErrors[utteranceId] = "error"
                pendingLatches.remove(utteranceId)?.countDown()
                pendingAsync.remove(utteranceId)?.invoke(false, "the phone's voice failed")
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId == null) return
                pendingErrors[utteranceId] = "error ($errorCode)"
                pendingLatches.remove(utteranceId)?.countDown()
                pendingAsync.remove(utteranceId)?.invoke(false, "the phone's voice failed ($errorCode)")
            }
        })
        tts = engine
        engine
    }
}
