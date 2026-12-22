package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.kbhatiya999.jarvis.core.JarvisLog
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 111/1.8, 111/1.9 Pure voice-conversion pipeline plus streaming sentence queue:
 * 1) Synthesizes each sentence to a temporary WAV through [SystemVoice.synthesizeToFile].
 * 2) Runs the on-device voice converter ([RvcEngine]) on that WAV.
 * 3) Plays the converted audio with `AudioTrack` (`MODE_STATIC`, `USAGE_ASSISTANT` / `CONTENT_TYPE_SPEECH`).
 *
 * Callers can stream text deltas ([beginStream], [enqueue], [endStream]) for live conversations,
 * or speak a full string with [speak] (which calls `beginStream`, `enqueue`, and `endStream`).
 * If anything is missing or fails, falls back to speaking directly through [SystemVoice]
 * and keeps the reason in the log and completion note.
 */
object MartinVoice {
    private const val TAG = "MartinVoice"
    private const val PREFS = "jarvis_voice"
    private const val KEY_ENABLED = "martin_voice"
    private const val MAX_SENTENCE_CHARS = 200
    private const val FALLBACK_SPEAK_TIMEOUT_MS = 45_000L
    private const val MIN_BUSY_MS = 1_500L
    private const val MS_PER_QUEUED_CHAR = 67L

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "martin-voice").apply { isDaemon = true }
    }
    private val generation = AtomicLong(0L)
    private val focusToken = Any()
    private val stateLock = Any()

    private val buffer = StringBuilder()
    private val queue = ArrayDeque<String>()

    private var streamGen = 0L
    private var streamApp: Context? = null
    private var streamRate = 1f
    private var streamPitch = 1f
    private var streamPitchShift = 0f
    private var streamTotalChars = 0
    private var streamCallback: ((Boolean, String) -> Unit)? = null
    private var streamOpen = false
    private var draining = false
    private var workerActive = false
    private var sentenceIndex = 0
    private var usedFallback = false
    private var fallbackReason = ""
    private var converterBroken = false
    private var hasFocus = false
    private var playEndsAtMs = 0L

    @Volatile private var activeTrack: AudioTrack? = null

    fun enabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, value: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, value).apply()
    }

    /**
     * Starts a streaming speech turn. Text deltas fed via [enqueue] are cut at sentence
     * boundaries (`.`, `!`, `?`, or newline) or at [MAX_SENTENCE_CHARS] on a space, and
     * converted/played sequentially on the single worker thread. Call [endStream] when done.
     */
    fun beginStream(context: Context) {
        beginStreamInternal(context, rate = 1f, pitch = 1f, pitchShiftSemitones = 0f, onDone = null)
    }

    private fun beginStreamInternal(
        context: Context,
        rate: Float,
        pitch: Float,
        pitchShiftSemitones: Float,
        onDone: ((Boolean, String) -> Unit)?,
    ) {
        val app = context.applicationContext
        stop()
        val filesAvailable = RvcEngine.available(app)
        synchronized(stateLock) {
            val gen = generation.incrementAndGet()
            streamGen = gen
            streamApp = app
            streamRate = rate
            streamPitch = pitch
            streamPitchShift = pitchShiftSemitones
            streamTotalChars = 0
            streamCallback = onDone
            streamOpen = true
            draining = false
            workerActive = false
            sentenceIndex = 0
            usedFallback = false
            converterBroken = !filesAvailable
            fallbackReason = if (converterBroken) "voice files missing" else ""
            hasFocus = false
            playEndsAtMs = 0L
            buffer.clear()
            queue.clear()
        }
        if (!filesAvailable) {
            JarvisLog.i(TAG, "voice converter files missing; using system voice")
        }
    }

    /** Accumulates a text delta and queues any completed sentences for playback in order. */
    fun enqueue(delta: String) {
        if (delta.isEmpty()) return
        val genToKick: Long?
        synchronized(stateLock) {
            if (!streamOpen) return
            streamTotalChars += delta.length
            buffer.append(delta)
            val ready = extractReadySentences(buffer, MAX_SENTENCE_CHARS)
            for (s in ready) queue.addLast(s)
            genToKick = if (queue.isNotEmpty() && !draining) {
                draining = true
                streamGen
            } else {
                null
            }
        }
        if (genToKick != null) {
            worker.execute { drain(genToKick) }
        }
    }

    /** Flushes any remaining partial sentence and marks the current stream complete. */
    fun endStream() {
        val genToKick: Long?
        val finishNow: Triple<Context, ((Boolean, String) -> Unit)?, String>?
        val finishGen: Long
        synchronized(stateLock) {
            if (!streamOpen) return
            streamOpen = false
            val tail = buffer.toString().trim()
            buffer.clear()
            if (tail.isNotEmpty()) {
                queue.addLast(tail)
            }
            finishGen = streamGen
            if (queue.isNotEmpty() && !draining) {
                draining = true
                genToKick = streamGen
                finishNow = null
            } else if (!draining && !workerActive && queue.isEmpty()) {
                val app = streamApp
                val cb = streamCallback
                val note = completionNoteLocked()
                streamCallback = null
                finishNow = if (app != null) Triple(app, cb, note) else null
                genToKick = null
            } else {
                genToKick = null
                finishNow = null
            }
        }
        if (genToKick != null) {
            worker.execute { drain(genToKick) }
        } else if (finishNow != null) {
            val (app, cb, note) = finishNow
            releaseFocus(app, finishGen)
            if (cb != null) main.post { cb(true, note) }
        }
    }

    /** Speaks [text] in the Martin James voice; [onDone] is called once on the main thread. */
    fun speak(
        context: Context,
        text: String,
        rate: Float = 1f,
        pitch: Float = 1f,
        pitchShiftSemitones: Float = 0f,
        onDone: (Boolean, String) -> Unit = { _, _ -> },
    ) {
        if (text.isBlank()) {
            main.post { onDone(false, "nothing to say") }
            return
        }
        beginStreamInternal(context, rate, pitch, pitchShiftSemitones, onDone)
        enqueue(text)
        endStream()
    }

    /**
     * Estimated remaining speech in milliseconds (queued text, active conversion, or playback):
     * returns `0` when idle, otherwise at least [MIN_BUSY_MS] so live sessions keep the echo guard up.
     */
    fun busyMs(): Long = synchronized(stateLock) {
        val trackLeft = (playEndsAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        val queuedChars = queue.sumOf { it.length } + buffer.length
        val idle = !workerActive && !draining && queue.isEmpty() && !streamOpen && trackLeft == 0L
        if (idle) return 0L
        maxOf(MIN_BUSY_MS, trackLeft + queuedChars * MS_PER_QUEUED_CHAR)
    }

    /** Drops queued sentences and stops any active conversion or playback immediately. */
    fun stop() {
        val app: Context?
        val cb: ((Boolean, String) -> Unit)?
        val hadFocus: Boolean
        synchronized(stateLock) {
            generation.incrementAndGet()
            app = streamApp
            cb = streamCallback
            hadFocus = hasFocus
            streamCallback = null
            streamOpen = false
            draining = false
            workerActive = false
            hasFocus = false
            playEndsAtMs = 0L
            buffer.clear()
            queue.clear()
        }
        val track = activeTrack
        if (track != null) {
            try { track.pause() } catch (_: Exception) {}
            try { track.stop() } catch (_: Exception) {}
        }
        SystemVoice.stop()
        if (hadFocus && app != null) AudioFocus.release(app, focusToken)
        if (cb != null) main.post { cb(false, "stopped") }
    }

    private fun drain(gen: Long) {
        val app: Context
        val rate: Float
        val pitch: Float
        val pitchShift: Float
        val needFocus: Boolean
        synchronized(stateLock) {
            if (generation.get() != gen || streamGen != gen) return
            app = streamApp ?: return
            rate = streamRate
            pitch = streamPitch
            pitchShift = streamPitchShift
            workerActive = true
            needFocus = !hasFocus
            if (needFocus) hasFocus = true
        }

        if (needFocus) {
            val focusRes = AudioFocus.acquire(app, focusToken) { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    if (generation.get() == gen) stop()
                }
            }
            if (focusRes != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                JarvisLog.w(TAG, "audio focus not granted ($focusRes); continuing")
            }
        }

        try {
            while (true) {
                val sentence: String
                val idx: Int
                val useFallbackNow: Boolean
                var releaseAndDone: Pair<((Boolean, String) -> Unit)?, String>? = null
                synchronized(stateLock) {
                    if (generation.get() != gen || streamGen != gen) return
                    val next = queue.removeFirstOrNull()
                    if (next == null) {
                        draining = false
                        workerActive = false
                        if (!streamOpen) {
                            val cb = streamCallback
                            val note = completionNoteLocked()
                            streamCallback = null
                            hasFocus = false
                            playEndsAtMs = 0L
                            releaseAndDone = cb to note
                        } else {
                            return
                        }
                        sentence = ""
                        idx = -1
                        useFallbackNow = false
                    } else {
                        sentence = next
                        idx = sentenceIndex++
                        useFallbackNow = converterBroken
                    }
                }
                releaseAndDone?.let { (cb, note) ->
                    AudioFocus.release(app, focusToken)
                    if (cb != null) main.post { cb(true, note) }
                    return
                }

                if (useFallbackNow) {
                    synchronized(stateLock) { if (streamGen == gen) usedFallback = true }
                    val ok = SystemVoice.speakBlocking(
                        context = app,
                        text = sentence,
                        rate = rate,
                        pitch = pitch,
                        utteranceId = "mv-fb-$gen-$idx",
                        usage = AudioAttributes.USAGE_ASSISTANT,
                        timeoutMs = FALLBACK_SPEAK_TIMEOUT_MS,
                        shouldContinue = { generation.get() == gen },
                    )
                    if (!ok && generation.get() == gen) {
                        fail(gen, app, "system voice failed")
                        return
                    }
                    continue
                }

                val wavFile = File(app.cacheDir, "martin-voice-$gen-$idx.wav")
                var converted: RvcEngine.Result? = null
                try {
                    val synthErr = SystemVoice.synthesizeToFile(
                        context = app,
                        text = sentence,
                        outFile = wavFile,
                        utteranceId = "mv-syn-$gen-$idx",
                        rate = rate,
                        pitch = pitch,
                        usage = AudioAttributes.USAGE_ASSISTANT,
                        shouldContinue = { generation.get() == gen },
                    )
                    if (generation.get() != gen) return
                    if (synthErr != null) {
                        throw IllegalStateException("synthesizeToFile failed: $synthErr")
                    }
                    converted = RvcEngine.convert(app, wavFile, pitchShiftSemitones = pitchShift)
                } catch (t: Throwable) {
                    if (generation.get() != gen) return
                    JarvisLog.w(TAG, "voice converter failed; falling back to system voice: ${t.message}", t)
                    synchronized(stateLock) {
                        if (streamGen == gen) {
                            usedFallback = true
                            converterBroken = true
                            fallbackReason = "${t.javaClass.simpleName}: ${t.message.orEmpty().take(200)}"
                        }
                    }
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
                        synchronized(stateLock) {
                            if (streamGen == gen) {
                                usedFallback = true
                                converterBroken = true
                                fallbackReason = "playback: ${t.javaClass.simpleName}: ${t.message.orEmpty().take(160)}"
                            }
                        }
                        val ok = SystemVoice.speakBlocking(
                            context = app,
                            text = sentence,
                            rate = rate,
                            pitch = pitch,
                            utteranceId = "mv-fb-$gen-$idx",
                            usage = AudioAttributes.USAGE_ASSISTANT,
                            timeoutMs = FALLBACK_SPEAK_TIMEOUT_MS,
                            shouldContinue = { generation.get() == gen },
                        )
                        if (!ok && generation.get() == gen) {
                            fail(gen, app, "playback and fallback failed")
                            return
                        }
                    }
                } else {
                    val ok = SystemVoice.speakBlocking(
                        context = app,
                        text = sentence,
                        rate = rate,
                        pitch = pitch,
                        utteranceId = "mv-fb-$gen-$idx",
                        usage = AudioAttributes.USAGE_ASSISTANT,
                        timeoutMs = FALLBACK_SPEAK_TIMEOUT_MS,
                        shouldContinue = { generation.get() == gen },
                    )
                    if (!ok && generation.get() == gen) {
                        fail(gen, app, "system voice fallback failed")
                        return
                    }
                }
            }
        } catch (t: Throwable) {
            if (generation.get() == gen) {
                JarvisLog.w(TAG, "unexpected speech error: ${t.message}", t)
                fail(gen, app, t.message ?: "unexpected error")
            }
        }
    }

    private fun fail(gen: Long, app: Context, note: String) {
        val cb: ((Boolean, String) -> Unit)?
        val hadFocus: Boolean
        synchronized(stateLock) {
            if (generation.get() != gen || streamGen != gen) return
            generation.incrementAndGet()
            cb = streamCallback
            hadFocus = hasFocus
            streamCallback = null
            streamOpen = false
            draining = false
            workerActive = false
            hasFocus = false
            playEndsAtMs = 0L
            buffer.clear()
            queue.clear()
        }
        if (hadFocus) AudioFocus.release(app, focusToken)
        if (cb != null) main.post { cb(false, note) }
    }

    private fun releaseFocus(app: Context, gen: Long) {
        val release = synchronized(stateLock) {
            if (streamGen == gen && hasFocus) {
                hasFocus = false
                true
            } else {
                false
            }
        }
        if (release) AudioFocus.release(app, focusToken)
    }

    private fun completionNoteLocked(): String =
        if (usedFallback) "$streamTotalChars characters (system voice fallback: $fallbackReason)"
        else "$streamTotalChars characters"

    private fun extractReadySentences(buf: StringBuilder, maxChars: Int): List<String> {
        val out = ArrayList<String>()
        while (buf.isNotEmpty()) {
            var cut = -1
            for (i in buf.indices) {
                val c = buf[i]
                if (c == '\n') {
                    cut = i + 1
                    break
                }
                if (c == '.' || c == '!' || c == '?') {
                    if (i == buf.lastIndex || buf[i + 1].isWhitespace()) {
                        cut = i + 1
                        break
                    }
                }
            }
            if (cut > maxChars || (cut == -1 && buf.length >= maxChars)) {
                val limit = minOf(buf.length, maxChars)
                val spaceIdx = (limit - 1 downTo 0).firstOrNull { buf[it].isWhitespace() } ?: -1
                cut = if (spaceIdx > 0) spaceIdx + 1 else limit
            }
            if (cut <= 0) break
            val piece = buf.substring(0, cut).trim()
            buf.delete(0, cut)
            if (piece.isNotEmpty()) out += piece
        }
        return out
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
            val durationMs = pcm.size * 1000L / sampleRate
            synchronized(stateLock) {
                if (generation.get() == gen) playEndsAtMs = SystemClock.elapsedRealtime() + durationMs
            }
            track.play()
            val deadline = System.currentTimeMillis() + durationMs + 300L
            while (generation.get() == gen && System.currentTimeMillis() < deadline) {
                val head = try { track.playbackHeadPosition.toLong() and 0xffffffffL } catch (_: IllegalStateException) { break }
                if (head >= pcm.size) break
                try { Thread.sleep(25L) } catch (_: InterruptedException) { break }
            }
        } finally {
            synchronized(stateLock) {
                if (generation.get() == gen) playEndsAtMs = 0L
            }
            if (activeTrack === track) activeTrack = null
            try { track.stop() } catch (_: Exception) {}
            try { track.release() } catch (_: Exception) {}
        }
    }
}
