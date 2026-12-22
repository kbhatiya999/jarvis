package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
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
import java.util.concurrent.atomic.AtomicLong

/**
 * 111/1.8 Stopgap Martin James voice on the phone:
 * 1) Synthesizes a line to a temporary WAV with the system Android `TextToSpeech` (default locale).
 * 2) Runs the on-device voice converter ([RvcEngine]) on that WAV.
 * 3) Plays the converted audio with `AudioTrack` (`MODE_STATIC`, `USAGE_ASSISTANT` / `CONTENT_TYPE_SPEECH`).
 * Long text is split into sentences of at most ~200 characters and converted/played sequentially.
 * If anything is missing or fails, falls back silently to speaking directly with the system voice
 * and logs why via [JarvisLog].
 */
object MartinVoice {
    private const val TAG = "MartinVoice"
    private const val PREFS = "jarvis_voice"
    private const val KEY_ENABLED = "martin_voice"
    private const val MAX_SENTENCE_CHARS = 200
    private const val TTS_INIT_TIMEOUT_S = 15L
    private const val SYNTH_TIMEOUT_S = 30L
    private const val FALLBACK_SPEAK_TIMEOUT_S = 45L

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "martin-voice").apply { isDaemon = true }
    }
    private val generation = AtomicLong(0L)
    private val focusToken = Any()

    private val ttsLock = Any()
    @Volatile private var tts: TextToSpeech? = null
    private val pendingLatches = ConcurrentHashMap<String, CountDownLatch>()
    private val pendingErrors = ConcurrentHashMap<String, String>()

    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var activeCallback: ((Boolean, String) -> Unit)? = null
    @Volatile private var activeApp: Context? = null

    fun enabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, value: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, value).apply()
    }

    /** Speaks [text] in the Martin James voice; [onDone] is called once on the main thread. */
    fun speak(
        context: Context,
        text: String,
        pitchShiftSemitones: Float = 0f,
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

        val sentences = splitIntoSentences(text, MAX_SENTENCE_CHARS)
        worker.execute {
            runSpeech(app, gen, sentences, text.length, pitchShiftSemitones)
        }
    }

    /** Stops any queued or active Martin James voice playback immediately. */
    fun stop() {
        generation.incrementAndGet()
        val track = activeTrack
        if (track != null) {
            try { track.pause() } catch (_: Exception) {}
            try { track.stop() } catch (_: Exception) {}
        }
        synchronized(ttsLock) {
            try { tts?.stop() } catch (_: Exception) {}
        }
        activeApp?.let { AudioFocus.release(it, focusToken) }
        val cb = activeCallback
        activeCallback = null
        if (cb != null) main.post { cb(false, "stopped") }
    }

    private fun runSpeech(
        app: Context,
        gen: Long,
        sentences: List<String>,
        totalChars: Int,
        pitchShiftSemitones: Float,
    ) {
        var usedFallback = false
        var converterBroken = !RvcEngine.available(app)
        if (converterBroken) {
            JarvisLog.i(TAG, "voice converter files missing; using system voice")
        }

        val focusRes = AudioFocus.acquire(app, focusToken) { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                if (generation.get() == gen) stop()
            }
        }
        if (focusRes != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            JarvisLog.w(TAG, "audio focus not granted ($focusRes); continuing")
        }

        try {
            val engine = getOrCreateTts(app)
            if (engine == null) {
                finish(gen, app, false, "system TextToSpeech did not start")
                return
            }
            if (generation.get() != gen) return

            for ((idx, sentence) in sentences.withIndex()) {
                if (generation.get() != gen) return

                if (converterBroken) {
                    usedFallback = true
                    if (!speakDirect(engine, sentence, "mv-fb-$gen-$idx", gen)) {
                        finish(gen, app, false, "system voice failed")
                        return
                    }
                    continue
                }

                val wavFile = File(app.cacheDir, "martin-voice-$gen-$idx.wav")
                var converted: RvcEngine.Result? = null
                try {
                    val synthErr = synthesizeToFile(engine, sentence, wavFile, "mv-syn-$gen-$idx")
                    if (generation.get() != gen) return
                    if (synthErr != null) {
                        throw IllegalStateException("synthesizeToFile failed: $synthErr")
                    }
                    converted = RvcEngine.convert(app, wavFile, pitchShiftSemitones = pitchShiftSemitones)
                } catch (t: Throwable) {
                    if (generation.get() != gen) return
                    JarvisLog.w(TAG, "voice converter failed; falling back to system voice: ${t.message}", t)
                    usedFallback = true
                    converterBroken = true
                } finally {
                    try { if (wavFile.exists()) wavFile.delete() } catch (_: Exception) {}
                }

                if (generation.get() != gen) return

                if (converted != null) {
                    try {
                        playStatic(converted.audio, converted.sampleRate, gen)
                    } catch (t: Throwable) {
                        if (generation.get() != gen) return
                        JarvisLog.w(TAG, "AudioTrack playback failed; falling back to system voice: ${t.message}", t)
                        usedFallback = true
                        converterBroken = true
                        if (!speakDirect(engine, sentence, "mv-fb-$gen-$idx", gen)) {
                            finish(gen, app, false, "playback and fallback failed")
                            return
                        }
                    }
                } else {
                    if (!speakDirect(engine, sentence, "mv-fb-$gen-$idx", gen)) {
                        finish(gen, app, false, "system voice fallback failed")
                        return
                    }
                }
            }

            if (generation.get() == gen) {
                val note = if (usedFallback) "$totalChars characters (system voice fallback)" else "$totalChars characters"
                finish(gen, app, true, note)
            }
        } catch (t: Throwable) {
            JarvisLog.w(TAG, "unexpected speech error: ${t.message}", t)
            finish(gen, app, false, t.message ?: "unexpected error")
        } finally {
            if (generation.get() == gen) {
                AudioFocus.release(app, focusToken)
            }
        }
    }

    private fun finish(gen: Long, app: Context, ok: Boolean, note: String) {
        if (generation.get() != gen) return
        AudioFocus.release(app, focusToken)
        val cb = activeCallback ?: return
        activeCallback = null
        main.post { cb(ok, note) }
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
                if (utteranceId != null) pendingLatches.remove(utteranceId)?.countDown()
            }
            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (utteranceId != null) {
                    pendingErrors[utteranceId] = "stopped"
                    pendingLatches.remove(utteranceId)?.countDown()
                }
            }
            @Deprecated("old API")
            override fun onError(utteranceId: String?) {
                if (utteranceId != null) {
                    pendingErrors[utteranceId] = "error"
                    pendingLatches.remove(utteranceId)?.countDown()
                }
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId != null) {
                    pendingErrors[utteranceId] = "error ($errorCode)"
                    pendingLatches.remove(utteranceId)?.countDown()
                }
            }
        })
        tts = engine
        engine
    }

    private fun synthesizeToFile(engine: TextToSpeech, text: String, outFile: File, utteranceId: String): String? {
        val latch = CountDownLatch(1)
        pendingErrors.remove(utteranceId)
        pendingLatches[utteranceId] = latch
        val rc = engine.synthesizeToFile(text, null, outFile, utteranceId)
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
    }

    private fun speakDirect(engine: TextToSpeech, text: String, utteranceId: String, gen: Long): Boolean {
        if (generation.get() != gen) return false
        val latch = CountDownLatch(1)
        pendingErrors.remove(utteranceId)
        pendingLatches[utteranceId] = latch
        val rc = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (rc != TextToSpeech.SUCCESS) {
            pendingLatches.remove(utteranceId)
            JarvisLog.w(TAG, "system voice speak refused text ($rc)")
            return false
        }
        val done = try {
            latch.await(FALLBACK_SPEAK_TIMEOUT_S, TimeUnit.SECONDS)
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
    }

    private fun playStatic(samples: FloatArray, sampleRate: Int, gen: Long) {
        val pcm = floatToPcm16(samples)
        if (pcm.isEmpty()) return
        val bytes = pcm.size * 2
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(bytes)
            .build()
        activeTrack = track
        try {
            val written = track.write(pcm, 0, pcm.size)
            if (written <= 0) error("AudioTrack.write returned $written")
            if (generation.get() != gen) return
            track.play()
            val durationMs = pcm.size * 1000L / sampleRate
            val deadline = System.currentTimeMillis() + durationMs + 300L
            while (generation.get() == gen && System.currentTimeMillis() < deadline) {
                val head = try { track.playbackHeadPosition.toLong() and 0xffffffffL } catch (_: IllegalStateException) { break }
                if (head >= pcm.size) break
                try { Thread.sleep(25L) } catch (_: InterruptedException) { break }
            }
        } finally {
            if (activeTrack === track) activeTrack = null
            try { track.stop() } catch (_: Exception) {}
            try { track.release() } catch (_: Exception) {}
        }
    }
}
