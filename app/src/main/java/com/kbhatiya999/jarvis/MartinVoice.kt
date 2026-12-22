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
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 111/1.8, 111/1.9, 111/1.10 Two-stage voice-conversion pipeline plus streaming sentence queue:
 * - Producer thread (`martin-voice-producer`): synthesizes each sentence through
 *   [SystemVoice.synthesizeToFile], runs the on-device voice converter ([RvcEngine]) on that single
 *   thread only, applies [warmPlayback] + 250 ms trailing pause, and enqueues PCM into a bounded
 *   queue (capacity 2).
 * - Player thread (`martin-voice-player`): drains the bounded queue in order and plays converted
 *   PCM via `AudioTrack` (`MODE_STATIC`, `USAGE_ASSISTANT` / `CONTENT_TYPE_SPEECH`) or plays
 *   system-voice fallback sentences strictly in order so they never overlap.
 *
 * Conversion of sentence N+1 overlaps playback of sentence N. If the first sentence is not ready
 * within 400 ms of the first enqueue, a gentle 150 ms sine lead-in plays once per turn.
 */
object MartinVoice {
    private const val TAG = "MartinVoice"
    private const val PREFS = "jarvis_voice"
    private const val KEY_ENABLED = "martin_voice"
    private const val MAX_SENTENCE_CHARS = 200
    private const val FALLBACK_SPEAK_TIMEOUT_MS = 45_000L
    private const val MIN_BUSY_MS = 1_500L
    private const val MS_PER_QUEUED_CHAR = 67L
    private const val READY_QUEUE_CAPACITY = 2
    private const val QUEUE_POLL_MS = 50L
    private const val PRE_ROLL_POLL_MS = 25L
    private const val PRE_ROLL_DELAY_MS = 400L
    private const val SENTENCE_PAUSE_MS = 250
    private const val PRE_ROLL_RATE = 24000

    private val main = Handler(Looper.getMainLooper())
    private val producerExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "martin-voice-producer").apply { isDaemon = true }
    }
    private val playerExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "martin-voice-player").apply { isDaemon = true }
    }
    private val generation = AtomicLong(0L)
    private val coldLoadLogged = AtomicBoolean(false)
    private val focusToken = Any()
    private val stateLock = Any()

    private var activeStream: StreamState? = null
    @Volatile private var activeTrack: AudioTrack? = null

    private data class SentenceJob(val index: Int, val text: String, val tEnqueueMs: Long)

    private sealed class ReadyItem(val gen: Long, val index: Int) {
        class Audio(
            gen: Long,
            index: Int,
            val text: String,
            val pcm: ShortArray,
            val sampleRate: Int,
            val audioMs: Long,
        ) : ReadyItem(gen, index)

        class Fallback(
            gen: Long,
            index: Int,
            val text: String,
            val rate: Float,
            val pitch: Float,
            val failedNote: String,
        ) : ReadyItem(gen, index)

        class End(gen: Long) : ReadyItem(gen, -1)
    }

    private class StreamState(
        val gen: Long,
        val app: Context,
        val rate: Float,
        val pitch: Float,
        val pitchShift: Float,
        val onDone: ((Boolean, String) -> Unit)?,
        filesAvailable: Boolean,
    ) {
        val buffer = StringBuilder()
        val textQueue = LinkedBlockingQueue<SentenceJob>()
        val readyQueue = ArrayBlockingQueue<ReadyItem>(READY_QUEUE_CAPACITY)
        val readyAudioMs = AtomicLong(0L)
        val finishCalled = AtomicBoolean(false)
        val firstAudioStarted = AtomicBoolean(false)
        val wantPreRoll = AtomicBoolean(false)
        val preRollPlayed = AtomicBoolean(false)

        @Volatile var preRollRunnable: Runnable? = null
        @Volatile var streamStartMs = 0L
        @Volatile var producerThread: Thread? = null
        @Volatile var playerThread: Thread? = null
        @Volatile var playEndsAtMs = 0L
        @Volatile var lastSentenceEndMs = 0L

        var streamOpen = true
        var started = false
        var producerActive = false
        var playerActive = false
        var sentenceIndex = 0
        var totalChars = 0
        var usedFallback = false
        var converterBroken = !filesAvailable
        var fallbackReason = if (!filesAvailable) "voice files missing" else ""
        var hasFocus = false
    }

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
     * converted/played through the two-stage pipeline. Call [endStream] when done.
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
            activeStream = StreamState(gen, app, rate, pitch, pitchShiftSemitones, onDone, filesAvailable)
        }
        if (!filesAvailable) {
            JarvisLog.i(TAG, "event=converter_unavailable reason=voice_files_missing")
        }
    }

    /** Accumulates a text delta and queues any completed sentences for the producer thread. */
    fun enqueue(delta: String) {
        if (delta.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        var startPipeline: StreamState? = null
        var logStreamStart = false
        val enqueuedLogs = ArrayList<SentenceJob>()
        val gen: Long
        synchronized(stateLock) {
            val state = activeStream ?: return
            if (!state.streamOpen || generation.get() != state.gen) return
            gen = state.gen
            if (state.streamStartMs == 0L) {
                state.streamStartMs = now
                logStreamStart = true
                val r = Runnable {
                    if (generation.get() == state.gen && !state.firstAudioStarted.get()) {
                        state.wantPreRoll.set(true)
                    }
                }
                state.preRollRunnable = r
                main.postDelayed(r, PRE_ROLL_DELAY_MS)
            }
            val tMs = now - state.streamStartMs
            state.totalChars += delta.length
            state.buffer.append(delta)
            val ready = extractReadySentences(state.buffer, MAX_SENTENCE_CHARS)
            for (s in ready) {
                val job = SentenceJob(state.sentenceIndex++, s, tMs)
                state.textQueue.offer(job)
                enqueuedLogs += job
            }
            if (state.textQueue.isNotEmpty() && !state.started) {
                state.started = true
                state.producerActive = true
                state.playerActive = true
                startPipeline = state
            }
        }
        if (logStreamStart) {
            JarvisLog.i(TAG, "event=stream_start gen=$gen")
        }
        for (job in enqueuedLogs) {
            JarvisLog.i(TAG, "event=t_enqueue gen=$gen idx=${job.index} t_ms=${job.tEnqueueMs} chars=${job.text.length}")
        }
        startPipeline?.let { launchPipeline(it) }
    }

    /** Flushes any remaining partial sentence and marks the current stream complete. */
    fun endStream() {
        var startPipeline: StreamState? = null
        var tailJob: SentenceJob? = null
        var finishEmpty: Triple<StreamState, ((Boolean, String) -> Unit)?, String>? = null
        var gen = 0L
        val now = SystemClock.elapsedRealtime()
        synchronized(stateLock) {
            val state = activeStream ?: return
            if (!state.streamOpen || generation.get() != state.gen) return
            gen = state.gen
            state.streamOpen = false
            val tail = state.buffer.toString().trim()
            state.buffer.clear()
            if (tail.isNotEmpty()) {
                if (state.streamStartMs == 0L) state.streamStartMs = now
                val job = SentenceJob(state.sentenceIndex++, tail, now - state.streamStartMs)
                state.textQueue.offer(job)
                tailJob = job
            }
            if (!state.started && state.textQueue.isNotEmpty()) {
                state.started = true
                state.producerActive = true
                state.playerActive = true
                startPipeline = state
            } else if (!state.started && state.textQueue.isEmpty()) {
                if (state.finishCalled.compareAndSet(false, true)) {
                    val cb = state.onDone
                    val note = completionNoteLocked(state)
                    activeStream = null
                    finishEmpty = Triple(state, cb, note)
                }
            }
        }
        tailJob?.let { job ->
            JarvisLog.i(TAG, "event=t_enqueue gen=$gen idx=${job.index} t_ms=${job.tEnqueueMs} chars=${job.text.length}")
        }
        startPipeline?.let { launchPipeline(it) }
        finishEmpty?.let { (state, cb, note) ->
            cancelPreRoll(state)
            releaseFocus(state)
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
     * Estimated remaining speech in milliseconds (queued text, buffered PCM, active conversion,
     * or playback): returns `0` when idle, otherwise at least [MIN_BUSY_MS].
     */
    fun busyMs(): Long = synchronized(stateLock) {
        val state = activeStream ?: return 0L
        if (generation.get() != state.gen) return 0L
        val trackLeft = (state.playEndsAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        val queuedTextChars = state.textQueue.sumOf { it.text.length } + state.buffer.length
        val readyMs = state.readyAudioMs.get().coerceAtLeast(0L)
        val idle = !state.producerActive && !state.playerActive && state.textQueue.isEmpty() &&
            state.readyQueue.isEmpty() && !state.streamOpen && trackLeft == 0L
        if (idle) return 0L
        maxOf(MIN_BUSY_MS, trackLeft + readyMs + queuedTextChars * MS_PER_QUEUED_CHAR)
    }

    /** Drops queued sentences, stops playback, and signals both pipeline threads to exit promptly. */
    fun stop() {
        val state: StreamState?
        val cb: ((Boolean, String) -> Unit)?
        val hadFocus: Boolean
        synchronized(stateLock) {
            generation.incrementAndGet()
            state = activeStream
            activeStream = null
            if (state != null) {
                state.streamOpen = false
                state.producerActive = false
                state.playerActive = false
                state.playEndsAtMs = 0L
                state.buffer.clear()
                state.textQueue.clear()
                state.readyQueue.clear()
                state.readyAudioMs.set(0L)
                hadFocus = state.hasFocus
                state.hasFocus = false
                cb = if (state.finishCalled.compareAndSet(false, true)) state.onDone else null
            } else {
                hadFocus = false
                cb = null
            }
        }
        state?.let {
            cancelPreRoll(it)
            try { it.producerThread?.interrupt() } catch (_: Exception) {}
            try { it.playerThread?.interrupt() } catch (_: Exception) {}
        }
        val track = activeTrack
        if (track != null) {
            try { track.pause() } catch (_: Exception) {}
            try { track.stop() } catch (_: Exception) {}
        }
        SystemVoice.stop()
        if (hadFocus && state != null) AudioFocus.release(state.app, focusToken)
        if (cb != null) main.post { cb(false, "stopped") }
    }

    private fun launchPipeline(state: StreamState) {
        val needFocus = synchronized(stateLock) {
            if (generation.get() != state.gen || state.hasFocus) false
            else { state.hasFocus = true; true }
        }
        if (needFocus) {
            val focusRes = AudioFocus.acquire(state.app, focusToken) { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    if (generation.get() == state.gen) stop()
                }
            }
            if (focusRes != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                JarvisLog.w(TAG, "event=audio_focus_denied code=$focusRes")
            }
        }
        producerExecutor.execute { runProducer(state) }
        playerExecutor.execute { runPlayer(state) }
    }

    private fun runProducer(state: StreamState) {
        state.producerThread = Thread.currentThread()
        try {
            while (generation.get() == state.gen) {
                val job = try {
                    state.textQueue.poll(QUEUE_POLL_MS, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                }
                if (generation.get() != state.gen) break
                if (job == null) {
                    val done = synchronized(stateLock) { !state.streamOpen && state.textQueue.isEmpty() }
                    if (done) break
                    continue
                }

                val useFallbackNow = synchronized(stateLock) { state.converterBroken }
                if (useFallbackNow) {
                    synchronized(stateLock) { if (activeStream === state) state.usedFallback = true }
                    val item = ReadyItem.Fallback(
                        gen = state.gen,
                        index = job.index,
                        text = job.text,
                        rate = state.rate,
                        pitch = state.pitch,
                        failedNote = "system voice failed",
                    )
                    if (!offerReady(state, item)) break
                    continue
                }

                val wavFile = File(state.app.cacheDir, "martin-voice-${state.gen}-${job.index}.wav")
                var converted: RvcEngine.Result? = null
                var synthMs = 0L
                try {
                    val synthStart = SystemClock.elapsedRealtime()
                    val synthErr = SystemVoice.synthesizeToFile(
                        context = state.app,
                        text = job.text,
                        outFile = wavFile,
                        utteranceId = "mv-syn-${state.gen}-${job.index}",
                        rate = state.rate,
                        pitch = state.pitch,
                        usage = AudioAttributes.USAGE_ASSISTANT,
                        shouldContinue = { generation.get() == state.gen },
                    )
                    val synthDone = SystemClock.elapsedRealtime()
                    synthMs = synthDone - synthStart
                    if (generation.get() != state.gen) break
                    JarvisLog.i(
                        TAG,
                        "event=t_synth_done gen=${state.gen} idx=${job.index} t_ms=${synthDone - state.streamStartMs} synth_ms=$synthMs",
                    )
                    if (synthErr != null) {
                        throw IllegalStateException("synthesizeToFile failed: $synthErr")
                    }

                    val convertStart = SystemClock.elapsedRealtime()
                    converted = RvcEngine.convert(state.app, wavFile, pitchShiftSemitones = state.pitchShift)
                    val convertDone = SystemClock.elapsedRealtime()
                    val convertMs = convertDone - convertStart
                    val speechMs = converted.audio.size * 1000L / converted.sampleRate
                    val rtf = (synthMs + convertMs).toDouble() / speechMs.coerceAtLeast(1L)
                    val coldPart = if (coldLoadLogged.compareAndSet(false, true)) " cold_load_ms=$convertMs" else ""
                    JarvisLog.i(
                        TAG,
                        "event=t_convert_done gen=${state.gen} idx=${job.index} t_ms=${convertDone - state.streamStartMs} convert_ms=$convertMs audio_ms=$speechMs rtf=${"%.2f".format(Locale.US, rtf)}$coldPart",
                    )
                } catch (t: Throwable) {
                    if (generation.get() != state.gen) break
                    JarvisLog.w(TAG, "event=converter_failed idx=${job.index} reason=${t.javaClass.simpleName}: ${t.message.orEmpty().take(200)}", t)
                    synchronized(stateLock) {
                        if (activeStream === state) {
                            state.usedFallback = true
                            state.converterBroken = true
                            state.fallbackReason = "${t.javaClass.simpleName}: ${t.message.orEmpty().take(200)}"
                        }
                    }
                } finally {
                    try { if (wavFile.exists()) wavFile.delete() } catch (_: Exception) {}
                }

                if (generation.get() != state.gen) break

                if (converted != null) {
                    val warmed = warmPlayback(converted.audio, converted.sampleRate)
                    val padded = appendSilence(warmed, converted.sampleRate, SENTENCE_PAUSE_MS)
                    val pcm = floatToPcm16(padded)
                    val audioMs = pcm.size * 1000L / converted.sampleRate
                    state.readyAudioMs.addAndGet(audioMs)
                    val item = ReadyItem.Audio(
                        gen = state.gen,
                        index = job.index,
                        text = job.text,
                        pcm = pcm,
                        sampleRate = converted.sampleRate,
                        audioMs = audioMs,
                    )
                    if (!offerReady(state, item)) {
                        state.readyAudioMs.addAndGet(-audioMs)
                        break
                    }
                } else {
                    val item = ReadyItem.Fallback(
                        gen = state.gen,
                        index = job.index,
                        text = job.text,
                        rate = state.rate,
                        pitch = state.pitch,
                        failedNote = "system voice fallback failed",
                    )
                    if (!offerReady(state, item)) break
                }
            }

            if (generation.get() == state.gen) {
                offerReady(state, ReadyItem.End(state.gen))
            }
        } catch (t: Throwable) {
            if (generation.get() == state.gen) {
                JarvisLog.w(TAG, "event=producer_error reason=${t.message}", t)
                finishStream(state, ok = false, note = t.message ?: "unexpected error")
            }
        } finally {
            state.producerThread = null
            synchronized(stateLock) { state.producerActive = false }
            Thread.interrupted()
        }
    }

    private fun runPlayer(state: StreamState) {
        state.playerThread = Thread.currentThread()
        try {
            while (generation.get() == state.gen) {
                val waitMs = if (!state.firstAudioStarted.get() && !state.preRollPlayed.get()) {
                    PRE_ROLL_POLL_MS
                } else {
                    QUEUE_POLL_MS
                }
                val item = try {
                    state.readyQueue.poll(waitMs, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                }
                if (generation.get() != state.gen) break

                if (item == null) {
                    if (!state.firstAudioStarted.get() &&
                        state.wantPreRoll.compareAndSet(true, false) &&
                        state.preRollPlayed.compareAndSet(false, true)
                    ) {
                        playPreRoll(state)
                    }
                    continue
                }

                if (item is ReadyItem.End) {
                    val note = synchronized(stateLock) { completionNoteLocked(state) }
                    finishStream(state, ok = true, note = note)
                    return
                }

                if (item is ReadyItem.Audio) {
                    state.readyAudioMs.addAndGet(-item.audioMs)
                    try {
                        playConverted(state, item)
                    } catch (t: Throwable) {
                        if (generation.get() != state.gen) break
                        JarvisLog.w(TAG, "event=playback_failed idx=${item.index} reason=${t.javaClass.simpleName}: ${t.message.orEmpty().take(160)}", t)
                        synchronized(stateLock) {
                            if (activeStream === state) {
                                state.usedFallback = true
                                state.converterBroken = true
                                state.fallbackReason = "playback: ${t.javaClass.simpleName}: ${t.message.orEmpty().take(160)}"
                            }
                        }
                        if (!playFallback(state, item.index, item.text, state.rate, state.pitch, "playback and fallback failed")) {
                            return
                        }
                    }
                } else if (item is ReadyItem.Fallback) {
                    if (!playFallback(state, item.index, item.text, item.rate, item.pitch, item.failedNote)) {
                        return
                    }
                }
            }
        } catch (t: Throwable) {
            if (generation.get() == state.gen) {
                JarvisLog.w(TAG, "event=player_error reason=${t.message}", t)
                finishStream(state, ok = false, note = t.message ?: "unexpected error")
            }
        } finally {
            state.playerThread = null
            synchronized(stateLock) {
                state.playerActive = false
                if (activeStream === state) state.playEndsAtMs = 0L
            }
            Thread.interrupted()
        }
    }

    private fun offerReady(state: StreamState, item: ReadyItem): Boolean {
        while (generation.get() == state.gen) {
            val offered = try {
                state.readyQueue.offer(item, QUEUE_POLL_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                return false
            }
            if (offered) return true
        }
        return false
    }

    private fun markPlaybackStart(state: StreamState, idx: Int, nowMs: Long) {
        if (state.firstAudioStarted.compareAndSet(false, true)) {
            cancelPreRoll(state)
            state.wantPreRoll.set(false)
            JarvisLog.i(TAG, "event=first_audio gen=${state.gen} first_audio_ms=${(nowMs - state.streamStartMs).coerceAtLeast(0L)}")
        }
        val prevEnd = state.lastSentenceEndMs
        if (prevEnd > 0L) {
            JarvisLog.i(TAG, "event=gap gen=${state.gen} idx=$idx gap_ms=${(nowMs - prevEnd).coerceAtLeast(0L)}")
        }
    }

    private fun playFallback(
        state: StreamState,
        idx: Int,
        text: String,
        rate: Float,
        pitch: Float,
        failedNote: String,
    ): Boolean {
        if (generation.get() != state.gen) return false
        val startMs = SystemClock.elapsedRealtime()
        markPlaybackStart(state, idx, startMs)
        JarvisLog.i(TAG, "event=t_first_write gen=${state.gen} idx=$idx t_ms=${(startMs - state.streamStartMs).coerceAtLeast(0L)} fallback=true")
        val ok = SystemVoice.speakBlocking(
            context = state.app,
            text = text,
            rate = rate,
            pitch = pitch,
            utteranceId = "mv-fb-${state.gen}-$idx",
            usage = AudioAttributes.USAGE_ASSISTANT,
            timeoutMs = FALLBACK_SPEAK_TIMEOUT_MS,
            shouldContinue = { generation.get() == state.gen },
        )
        state.lastSentenceEndMs = SystemClock.elapsedRealtime()
        if (!ok && generation.get() == state.gen) {
            finishStream(state, ok = false, note = failedNote)
            return false
        }
        return generation.get() == state.gen
    }

    private fun playConverted(state: StreamState, item: ReadyItem.Audio) {
        val pcm = item.pcm
        if (pcm.isEmpty()) return
        val track = buildStaticTrack(item.sampleRate, pcm.size * 2)
        activeTrack = track
        try {
            val written = track.write(pcm, 0, pcm.size)
            if (written <= 0) error("AudioTrack.write returned $written")
            if (generation.get() != state.gen) return
            val nowMs = SystemClock.elapsedRealtime()
            markPlaybackStart(state, item.index, nowMs)
            JarvisLog.i(
                TAG,
                "event=t_first_write gen=${state.gen} idx=${item.index} t_ms=${(nowMs - state.streamStartMs).coerceAtLeast(0L)}",
            )
            synchronized(stateLock) {
                if (activeStream === state && generation.get() == state.gen) {
                    state.playEndsAtMs = nowMs + item.audioMs
                }
            }
            track.play()
            val deadline = SystemClock.elapsedRealtime() + item.audioMs + 300L
            while (generation.get() == state.gen && SystemClock.elapsedRealtime() < deadline) {
                val head = try { track.playbackHeadPosition.toLong() and 0xffffffffL } catch (_: IllegalStateException) { break }
                if (head >= pcm.size) break
                try { Thread.sleep(20L) } catch (_: InterruptedException) { break }
            }
            if (generation.get() == state.gen) {
                state.lastSentenceEndMs = SystemClock.elapsedRealtime()
            }
        } finally {
            synchronized(stateLock) {
                if (activeStream === state && generation.get() == state.gen) state.playEndsAtMs = 0L
            }
            if (activeTrack === track) activeTrack = null
            try { track.stop() } catch (_: Exception) {}
            try { track.release() } catch (_: Exception) {}
        }
    }

    private fun playPreRoll(state: StreamState) {
        val pcm = floatToPcm16(generatePreRoll(sampleRate = PRE_ROLL_RATE))
        if (pcm.isEmpty() || generation.get() != state.gen || state.firstAudioStarted.get()) return
        val durationMs = pcm.size * 1000L / PRE_ROLL_RATE
        val track = try {
            buildStaticTrack(PRE_ROLL_RATE, pcm.size * 2)
        } catch (t: Throwable) {
            JarvisLog.w(TAG, "event=preroll_failed reason=${t.message}")
            return
        }
        activeTrack = track
        try {
            if (track.write(pcm, 0, pcm.size) <= 0) return
            if (generation.get() != state.gen || state.firstAudioStarted.get()) return
            track.play()
            val deadline = SystemClock.elapsedRealtime() + durationMs + 100L
            while (generation.get() == state.gen && SystemClock.elapsedRealtime() < deadline) {
                val head = try { track.playbackHeadPosition.toLong() and 0xffffffffL } catch (_: IllegalStateException) { break }
                if (head >= pcm.size) break
                try { Thread.sleep(15L) } catch (_: InterruptedException) { break }
            }
        } catch (_: Throwable) {
        } finally {
            if (activeTrack === track) activeTrack = null
            try { track.stop() } catch (_: Exception) {}
            try { track.release() } catch (_: Exception) {}
        }
    }

    private fun buildStaticTrack(sampleRate: Int, bytes: Int): AudioTrack = AudioTrack.Builder()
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

    private fun finishStream(state: StreamState, ok: Boolean, note: String) {
        val cb: ((Boolean, String) -> Unit)?
        val hadFocus: Boolean
        synchronized(stateLock) {
            if (!state.finishCalled.compareAndSet(false, true)) return
            if (activeStream === state) {
                generation.incrementAndGet()
                activeStream = null
            }
            state.streamOpen = false
            state.producerActive = false
            state.playerActive = false
            state.playEndsAtMs = 0L
            state.buffer.clear()
            state.textQueue.clear()
            state.readyQueue.clear()
            state.readyAudioMs.set(0L)
            hadFocus = state.hasFocus
            state.hasFocus = false
            cb = state.onDone
        }
        cancelPreRoll(state)
        if (!ok) {
            try { state.producerThread?.interrupt() } catch (_: Exception) {}
            try { state.playerThread?.interrupt() } catch (_: Exception) {}
            SystemVoice.stop()
        }
        if (hadFocus) AudioFocus.release(state.app, focusToken)
        if (cb != null) main.post { cb(ok, note) }
    }

    private fun cancelPreRoll(state: StreamState) {
        state.preRollRunnable?.let { main.removeCallbacks(it) }
        state.preRollRunnable = null
    }

    private fun releaseFocus(state: StreamState) {
        val release = synchronized(stateLock) {
            if (state.hasFocus) {
                state.hasFocus = false
                true
            } else {
                false
            }
        }
        if (release) AudioFocus.release(state.app, focusToken)
    }

    private fun completionNoteLocked(state: StreamState): String =
        if (state.usedFallback) "${state.totalChars} characters (system voice fallback: ${state.fallbackReason})"
        else "${state.totalChars} characters"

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
}
