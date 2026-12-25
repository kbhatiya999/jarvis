package com.kbhatiya999.jarvis

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.kbhatiya999.jarvis.core.JarvisLog
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject

/**
 * 111/1.31 Fast direct streaming speech backend using sherpa-onnx v2.0.4 `OfflineTts` (Piper/VITS)
 * for our own synthetic Martin James voice (AI), loaded lazily from
 * `context.getExternalFilesDir("voice-direct")/martin/` (`model.onnx`, `tokens.txt`,
 * `espeak-ng-data/`, and optional `voice.json` supplying `length_scale`, `noise_scale`,
 * `noise_scale_w`, and `label`).
 *
 * Streams each generated chunk straight into an `AudioTrack` (`MODE_STREAM`, `USAGE_ASSISTANT` /
 * `CONTENT_TYPE_SPEECH`) with a fixed `0.9f` gain to avoid clipping and 250 ms of silence after a sentence that ends in . ! ? (180 ms
 * after a chunk cut mid-sentence). Falls back to [SystemVoice] on any error and keeps the reason in the log
 * and done note.
 */
object DirectVoice : SpeechBackend {
    private const val TAG = "DirectVoice"
    const val MODEL_DIR = "voice-direct"
    const val VOICE_NAME = "martin"
    private const val MAX_SENTENCE_CHARS = 200
    private const val DEFAULT_LENGTH_SCALE = 1.0f
    private const val DEFAULT_NOISE_SCALE = 0.667f
    private const val DEFAULT_NOISE_SCALE_W = 0.8f
    private const val SENTENCE_PAUSE_MS = 180
    private const val SENTENCE_END_PAUSE_MS = 250
    private val SENTENCE_END_CHARS = setOf('.', '!', '?', '\u2026')
    private const val OUTPUT_GAIN = 0.9f
    private const val FALLBACK_SPEAK_TIMEOUT_MS = 45_000L
    private const val MIN_BUSY_MS = 1_500L
    private const val MS_PER_QUEUED_CHAR = 67L
    private const val QUEUE_POLL_MS = 50L

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "direct-voice").apply { isDaemon = true }
    }
    private val generation = AtomicLong(0L)
    private val focusToken = Any()
    private val stateLock = Any()
    private val ttsLock = Any()

    private var cachedTts: OfflineTts? = null
    private var cachedVoiceSignature: String? = null
    private var cachedSampleRate = 22050

    private var activeStream: StreamState? = null
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile var lastFirstAudioMs: Long? = null
        private set

    private data class SentenceJob(val index: Int, val text: String, val tEnqueueMs: Long)

    data class Status(val available: Boolean, val modelBytes: Long, val label: String?)

    private data class VoiceConfig(
        val lengthScale: Float = DEFAULT_LENGTH_SCALE,
        val noiseScale: Float = DEFAULT_NOISE_SCALE,
        val noiseScaleW: Float = DEFAULT_NOISE_SCALE_W,
        val label: String? = null,
    )

    private class VoiceFiles(
        val name: String,
        val dir: File,
        val onnx: File,
        val tokens: File,
        val dataDir: File,
        val voiceJson: File,
        val lengthScale: Float,
        val noiseScale: Float,
        val noiseScaleW: Float,
        val label: String?,
    )

    private class StreamState(
        val gen: Long,
        val app: Context,
        val rate: Float,
        val pitch: Float,
        val onDone: ((Boolean, String) -> Unit)?,
        val voice: VoiceFiles?,
    ) {
        val buffer = StringBuilder()
        val textQueue = LinkedBlockingQueue<SentenceJob>()
        val finishCalled = AtomicBoolean(false)
        val firstAudioStarted = AtomicBoolean(false)

        @Volatile var streamStartMs = 0L
        @Volatile var workerThread: Thread? = null
        @Volatile var playEndsAtMs = 0L
        @Volatile var writtenFrames = 0L
        @Volatile var trackRate = 0

        var streamOpen = true
        var started = false
        var workerActive = false
        var sentenceIndex = 0
        var totalChars = 0
        var usedFallback = false
        var broken = voice == null
        var fallbackReason = if (voice == null) "direct voice files missing" else ""
        var hasFocus = false
    }

    fun rootDir(context: Context): File? =
        context.applicationContext.getExternalFilesDir(MODEL_DIR)

    fun voiceDir(context: Context): File? =
        rootDir(context)?.let { File(it, VOICE_NAME) }

    /** True when the fixed `voice-direct/martin` folder has its required files on the phone. */
    fun available(context: Context): Boolean {
        BundledVoice.ensureAsync(context)
        return hasRequiredFiles(voiceDir(context))
    }

    /** Returns file presence, `model.onnx` size, and optional `voice.json` label for settings UI. */
    fun status(context: Context): Status {
        BundledVoice.ensureAsync(context)
        val voice = resolveVoiceFiles(context) ?: return Status(available = false, modelBytes = 0L, label = null)
        return Status(available = true, modelBytes = voice.onnx.length(), label = voice.label)
    }

    /** Releases the cached native `OfflineTts` instance to free memory. Safe to call repeatedly. */
    fun release() {
        synchronized(ttsLock) {
            try { cachedTts?.release() } catch (_: Exception) {}
            cachedTts = null
            cachedVoiceSignature = null
        }
        JarvisLog.i(TAG, "event=released")
    }

    override fun beginStream(context: Context) {
        beginStreamInternal(context, rate = 1f, pitch = 1f, onDone = null)
    }

    private fun beginStreamInternal(
        context: Context,
        rate: Float,
        pitch: Float,
        onDone: ((Boolean, String) -> Unit)?,
    ) {
        val app = context.applicationContext
        stop()
        lastFirstAudioMs = null
        val voice = resolveVoiceFiles(app)
        synchronized(stateLock) {
            val gen = generation.incrementAndGet()
            activeStream = StreamState(gen, app, rate, pitch, onDone, voice)
        }
        if (voice == null) {
            JarvisLog.i(TAG, "event=unavailable reason=direct_voice_files_missing")
        }
    }

    override fun enqueue(delta: String) {
        if (delta.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        var startWorker: StreamState? = null
        var logStreamStart = false
        var voiceName = "none"
        var gen = 0L
        val enqueuedLogs = ArrayList<SentenceJob>()
        synchronized(stateLock) {
            val state = activeStream ?: return
            if (!state.streamOpen || generation.get() != state.gen) return
            gen = state.gen
            voiceName = state.voice?.name ?: "none"
            if (state.streamStartMs == 0L) {
                state.streamStartMs = now
                logStreamStart = true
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
                state.workerActive = true
                startWorker = state
            }
        }
        if (logStreamStart) {
            JarvisLog.i(TAG, "event=stream_start gen=$gen voice=$voiceName")
        }
        for (job in enqueuedLogs) {
            JarvisLog.i(TAG, "event=t_enqueue gen=$gen idx=${job.index} t_ms=${job.tEnqueueMs} chars=${job.text.length}")
        }
        startWorker?.let { launchWorker(it) }
    }

    override fun endStream() {
        var startWorker: StreamState? = null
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
                state.workerActive = true
                startWorker = state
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
        startWorker?.let { launchWorker(it) }
        finishEmpty?.let { (state, cb, note) ->
            releaseFocus(state)
            if (cb != null) main.post { cb(true, note) }
        }
    }

    override fun speak(
        context: Context,
        text: String,
        rate: Float,
        pitch: Float,
        onDone: (Boolean, String) -> Unit,
    ) {
        if (text.isBlank()) {
            main.post { onDone(false, "nothing to say") }
            return
        }
        beginStreamInternal(context, rate, pitch, onDone)
        enqueue(text)
        endStream()
    }

    override fun busyMs(): Long = synchronized(stateLock) {
        val state = activeStream ?: return 0L
        if (generation.get() != state.gen) return 0L
        val trackLeft = (state.playEndsAtMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        val queuedChars = state.textQueue.sumOf { it.text.length } + state.buffer.length
        val idle = !state.workerActive && state.textQueue.isEmpty() && !state.streamOpen && trackLeft == 0L
        if (idle) return 0L
        maxOf(MIN_BUSY_MS, trackLeft + queuedChars * MS_PER_QUEUED_CHAR)
    }

    override fun stop() {
        val state: StreamState?
        val cb: ((Boolean, String) -> Unit)?
        val hadFocus: Boolean
        synchronized(stateLock) {
            generation.incrementAndGet()
            state = activeStream
            activeStream = null
            if (state != null) {
                state.streamOpen = false
                state.workerActive = false
                state.playEndsAtMs = 0L
                state.buffer.clear()
                state.textQueue.clear()
                hadFocus = state.hasFocus
                state.hasFocus = false
                cb = if (state.finishCalled.compareAndSet(false, true)) state.onDone else null
            } else {
                hadFocus = false
                cb = null
            }
        }
        state?.let {
            try { it.workerThread?.interrupt() } catch (_: Exception) {}
        }
        val track = activeTrack
        if (track != null) {
            try { track.pause() } catch (_: Exception) {}
            try { track.flush() } catch (_: Exception) {}
            try { track.stop() } catch (_: Exception) {}
        }
        SystemVoice.stop()
        if (hadFocus && state != null) AudioFocus.release(state.app, focusToken)
        if (cb != null) main.post { cb(false, "stopped") }
    }

    private fun launchWorker(state: StreamState) {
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
        worker.execute { runWorker(state) }
    }

    private fun runWorker(state: StreamState) {
        state.workerThread = Thread.currentThread()
        var track: AudioTrack? = null
        var prevExpectedEndMs = 0L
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

                val useFallback = synchronized(stateLock) { state.broken }
                if (useFallback) {
                    // Drain any audio already written to the stream track before system-voice fallback.
                    track?.let { waitTrackDrain(it, state) }
                    if (!playFallback(state, job.index, job.text, "system voice failed")) return
                    prevExpectedEndMs = SystemClock.elapsedRealtime()
                    continue
                }

                val voice = state.voice
                if (voice == null) {
                    markBroken(state, "direct voice files missing")
                    if (!playFallback(state, job.index, job.text, "system voice fallback failed")) return
                    prevExpectedEndMs = SystemClock.elapsedRealtime()
                    continue
                }

                var sentenceOk = false
                try {
                    val (engine, sampleRate) = getOrLoadTts(voice)
                    if (generation.get() != state.gen) break

                    if (track == null || state.trackRate != sampleRate) {
                        track?.let {
                            waitTrackDrain(it, state)
                            releaseTrack(it)
                        }
                        val createdTrack = buildStreamTrack(sampleRate)
                        createdTrack.play()
                        track = createdTrack
                        activeTrack = createdTrack
                        state.trackRate = sampleRate
                        state.writtenFrames = 0L
                    }
                    val activeOut = track ?: error("AudioTrack not ready")

                    var firstChunkSeen = false
                    var sentenceSamples = 0L
                    val genStartMs = SystemClock.elapsedRealtime()
                    val speed = state.rate.coerceIn(0.5f, 2.0f)

                    synchronized(ttsLock) {
                        if (generation.get() != state.gen) return
                        // 111/1.37 an explicit Function1 object, not a lambda: the native code looks up invoke([F)Ljava/lang/Integer; and a desugared lambda
                        // has only the generic invoke(Object), which aborted the app (NoSuchMethodError) on the first phone test.
                        val chunkCallback = object : (FloatArray) -> Int {
                            override fun invoke(chunk: FloatArray): Int {
                            if (generation.get() != state.gen) return 0
                            if (chunk.isNotEmpty()) {
                                val pcm = floatToPcm16(chunk, OUTPUT_GAIN)
                                val nowMs = SystemClock.elapsedRealtime()
                                if (!firstChunkSeen) {
                                    firstChunkSeen = true
                                    val tMs = (nowMs - state.streamStartMs).coerceAtLeast(0L)
                                    JarvisLog.i(TAG, "event=t_first_chunk gen=${state.gen} idx=${job.index} t_ms=$tMs")
                                    if (state.firstAudioStarted.compareAndSet(false, true)) {
                                        lastFirstAudioMs = tMs
                                        JarvisLog.i(TAG, "event=first_audio gen=${state.gen} first_audio_ms=$tMs")
                                    }
                                    if (prevExpectedEndMs > 0L) {
                                        val gapMs = (nowMs - prevExpectedEndMs).coerceAtLeast(0L)
                                        JarvisLog.i(TAG, "event=gap gen=${state.gen} idx=${job.index} gap_ms=$gapMs")
                                    }
                                }
                                try {
                                    val written = activeOut.write(pcm, 0, pcm.size)
                                    if (written > 0) {
                                        sentenceSamples += written.toLong()
                                        state.writtenFrames += written.toLong()
                                        updatePlayEnd(state, activeOut, sampleRate, nowMs)
                                    }
                                } catch (e: IllegalStateException) {
                                    if (generation.get() != state.gen) return 0
                                    throw e
                                }
                            }
                            return if (generation.get() == state.gen) 1 else 0
                        }
                        }
                        engine.generateWithCallback(job.text, 0, speed, chunkCallback)
                    }

                    if (generation.get() != state.gen) break

                    if (sentenceSamples == 0L) {
                        // 111/1.32 the streaming call returned nothing (seen on the first phone test): log it and try the plain call
                        JarvisLog.w(TAG, "event=no_chunks gen=${state.gen} idx=${job.index} chars=${job.text.length}; trying plain generate")
                        try {
                            val plain = synchronized(ttsLock) { engine.generate(job.text, 0, speed) }
                            JarvisLog.i(TAG, "event=plain_generate samples=${plain.samples.size} sample_rate=${plain.sampleRate}")
                            if (plain.samples.isNotEmpty() && generation.get() == state.gen) {
                                val pcm = floatToPcm16(plain.samples, OUTPUT_GAIN)
                                val written = activeOut.write(pcm, 0, pcm.size)
                                if (written > 0) {
                                    sentenceSamples += written.toLong()
                                    state.writtenFrames += written.toLong()
                                    updatePlayEnd(state, activeOut, sampleRate, SystemClock.elapsedRealtime())
                                }
                            }
                        } catch (e: Exception) {
                            JarvisLog.w(TAG, "event=plain_generate_failed ${e.javaClass.simpleName}: ${e.message}")
                        }
                    }

                    val genDoneMs = SystemClock.elapsedRealtime()
                    val genMs = genDoneMs - genStartMs
                    val speechMs = sentenceSamples * 1000L / sampleRate
                    val rtf = genMs.toDouble() / speechMs.coerceAtLeast(1L)
                    JarvisLog.i(
                        TAG,
                        "event=sentence_done gen=${state.gen} idx=${job.index} audio_ms=$speechMs gen_ms=$genMs rtf=${"%.2f".format(Locale.US, rtf)}",
                    )

                    val pauseMs = if (job.text.trimEnd().lastOrNull() in SENTENCE_END_CHARS) SENTENCE_END_PAUSE_MS else SENTENCE_PAUSE_MS
                    val pauseFrames = sampleRate * pauseMs / 1000
                    if (pauseFrames > 0) {
                        val silence = ShortArray(pauseFrames)
                        try {
                            val written = activeOut.write(silence, 0, silence.size)
                            if (written > 0) {
                                state.writtenFrames += written.toLong()
                                updatePlayEnd(state, activeOut, sampleRate, SystemClock.elapsedRealtime())
                            }
                        } catch (_: IllegalStateException) {
                            if (generation.get() != state.gen) break
                        }
                    }
                    prevExpectedEndMs = maxOf(SystemClock.elapsedRealtime(), state.playEndsAtMs)
                    sentenceOk = true
                } catch (t: Throwable) {
                    if (generation.get() != state.gen) break
                    val reason = "${t.javaClass.simpleName}: ${t.message.orEmpty().take(200)}"
                    JarvisLog.w(TAG, "event=direct_failed idx=${job.index} reason=$reason", t)
                    markBroken(state, reason)
                }

                if (!sentenceOk && generation.get() == state.gen) {
                    track?.let {
                        waitTrackDrain(it, state)
                        releaseTrack(it)
                        track = null
                    }
                    if (!playFallback(state, job.index, job.text, "system voice fallback failed")) return
                    prevExpectedEndMs = SystemClock.elapsedRealtime()
                }
            }

            if (generation.get() == state.gen) {
                track?.let { waitTrackDrain(it, state) }
                val note = synchronized(stateLock) { completionNoteLocked(state) }
                finishStream(state, ok = true, note = note)
            }
        } catch (t: Throwable) {
            if (generation.get() == state.gen) {
                JarvisLog.w(TAG, "event=worker_error reason=${t.message}", t)
                finishStream(state, ok = false, note = t.message ?: "unexpected error")
            }
        } finally {
            track?.let { releaseTrack(it) }
            state.workerThread = null
            synchronized(stateLock) {
                state.workerActive = false
                if (activeStream === state) state.playEndsAtMs = 0L
            }
            Thread.interrupted()
        }
    }

    private fun getOrLoadTts(voice: VoiceFiles): Pair<OfflineTts, Int> = synchronized(ttsLock) {
        val signature = "${voice.dir.absolutePath}:${voice.onnx.lastModified()}:${voice.onnx.length()}:" +
            "${voice.voiceJson.lastModified()}:${voice.lengthScale}:${voice.noiseScale}:${voice.noiseScaleW}"
        val existing = cachedTts
        if (existing != null && cachedVoiceSignature == signature) {
            return existing to cachedSampleRate
        }
        try { existing?.release() } catch (_: Exception) {}
        cachedTts = null
        cachedVoiceSignature = null

        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val loadStart = SystemClock.elapsedRealtime()
        val vits = OfflineTtsVitsModelConfig(
            model = voice.onnx.absolutePath,
            lexicon = "",
            tokens = voice.tokens.absolutePath,
            dataDir = voice.dataDir.absolutePath,
            dictDir = "",
            noiseScale = voice.noiseScale,
            noiseScaleW = voice.noiseScaleW,
            lengthScale = voice.lengthScale,
        )
        val modelCfg = OfflineTtsModelConfig(
            vits = vits,
            numThreads = threads,
            debug = true, // 111/1.32: native sherpa messages go to logcat (tag sherpa-onnx) while the first phone test runs
            provider = "cpu",
        )
        val ttsCfg = OfflineTtsConfig(
            model = modelCfg,
            maxNumSentences = 1,
        )
        val created = OfflineTts(assetManager = null, config = ttsCfg)
        val sr = created.sampleRate().coerceAtLeast(8000)
        val loadMs = SystemClock.elapsedRealtime() - loadStart
        cachedTts = created
        cachedVoiceSignature = signature
        cachedSampleRate = sr
        val rt = Runtime.getRuntime()
        val javaUsedKb = (rt.totalMemory() - rt.freeMemory()) / 1024L
        val javaMaxKb = rt.maxMemory() / 1024L
        val pssKb = try { Debug.getPss() } catch (_: Throwable) { -1L }
        JarvisLog.i(
            TAG,
            "event=cold_load_ms cold_load_ms=$loadMs voice=${voice.name} sample_rate=$sr threads=$threads " +
                "length_scale=${voice.lengthScale} noise_scale=${voice.noiseScale} noise_scale_w=${voice.noiseScaleW} " +
                "mem_pss_kb=$pssKb java_used_kb=$javaUsedKb java_max_kb=$javaMaxKb",
        )
        created to sr
    }

    private fun updatePlayEnd(state: StreamState, track: AudioTrack, sampleRate: Int, nowMs: Long) {
        val played = try { track.playbackHeadPosition.toLong() and 0xffffffffL } catch (_: IllegalStateException) { state.writtenFrames }
        val leftFrames = (state.writtenFrames - played).coerceAtLeast(0L)
        state.playEndsAtMs = nowMs + leftFrames * 1000L / sampleRate
    }

    private fun waitTrackDrain(track: AudioTrack, state: StreamState) {
        val target = state.writtenFrames
        val sampleRate = state.trackRate.coerceAtLeast(8000)
        if (target <= 0L) return
        val maxWaitMs = (target * 1000L / sampleRate) + 400L
        val deadline = SystemClock.elapsedRealtime() + maxWaitMs
        while (generation.get() == state.gen && SystemClock.elapsedRealtime() < deadline) {
            val head = try { track.playbackHeadPosition.toLong() and 0xffffffffL } catch (_: IllegalStateException) { break }
            if (head >= target) break
            try { Thread.sleep(20L) } catch (_: InterruptedException) { break }
        }
    }

    private fun releaseTrack(track: AudioTrack) {
        if (activeTrack === track) activeTrack = null
        try { track.pause() } catch (_: Exception) {}
        try { track.flush() } catch (_: Exception) {}
        try { track.stop() } catch (_: Exception) {}
        try { track.release() } catch (_: Exception) {}
    }

    private fun buildStreamTrack(sampleRate: Int): AudioTrack {
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(sampleRate / 10 * 2)
        val bufBytes = maxOf(minBuf * 4, sampleRate * 2)
        return AudioTrack.Builder()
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
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(bufBytes)
            .build()
    }

    private fun playFallback(state: StreamState, idx: Int, text: String, failedNote: String): Boolean {
        if (generation.get() != state.gen) return false
        val nowMs = SystemClock.elapsedRealtime()
        val tMs = (nowMs - state.streamStartMs).coerceAtLeast(0L)
        if (state.firstAudioStarted.compareAndSet(false, true)) {
            JarvisLog.i(TAG, "event=first_audio gen=${state.gen} first_audio_ms=$tMs fallback=true")
        }
        JarvisLog.i(TAG, "event=t_first_chunk gen=${state.gen} idx=$idx t_ms=$tMs fallback=true")
        val ok = SystemVoice.speakBlocking(
            context = state.app,
            text = text,
            rate = state.rate,
            pitch = state.pitch,
            utteranceId = "dv-fb-${state.gen}-$idx",
            usage = AudioAttributes.USAGE_ASSISTANT,
            timeoutMs = FALLBACK_SPEAK_TIMEOUT_MS,
            shouldContinue = { generation.get() == state.gen },
        )
        if (!ok && generation.get() == state.gen) {
            finishStream(state, ok = false, note = failedNote)
            return false
        }
        return generation.get() == state.gen
    }

    private fun markBroken(state: StreamState, reason: String) {
        synchronized(stateLock) {
            if (activeStream === state) {
                state.usedFallback = true
                state.broken = true
                state.fallbackReason = reason
            }
        }
    }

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
            state.workerActive = false
            state.playEndsAtMs = 0L
            state.buffer.clear()
            state.textQueue.clear()
            hadFocus = state.hasFocus
            state.hasFocus = false
            cb = state.onDone
        }
        if (!ok) {
            SystemVoice.stop()
        }
        if (hadFocus) AudioFocus.release(state.app, focusToken)
        if (cb != null) main.post { cb(ok, note) }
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

    private fun floatToPcm16(input: FloatArray, gain: Float): ShortArray {
        if (input.isEmpty()) return ShortArray(0)
        val out = ShortArray(input.size)
        for (i in input.indices) {
            val scaled = (input[i] * gain).coerceIn(-1f, 1f)
            out[i] = (scaled * 32767f).toInt().toShort()
        }
        return out
    }

    private fun hasRequiredFiles(dir: File?): Boolean {
        if (dir == null || !dir.isDirectory) return false
        return File(dir, "model.onnx").isFile &&
            File(dir, "tokens.txt").isFile &&
            File(dir, "espeak-ng-data").isDirectory
    }

    private fun resolveVoiceFiles(context: Context): VoiceFiles? {
        val dir = voiceDir(context) ?: return null
        if (!hasRequiredFiles(dir)) return null
        val onnx = File(dir, "model.onnx")
        val tokens = File(dir, "tokens.txt")
        val dataDir = File(dir, "espeak-ng-data")
        val voiceJson = File(dir, "voice.json")
        val cfg = readVoiceConfig(voiceJson)
        return VoiceFiles(
            name = VOICE_NAME,
            dir = dir,
            onnx = onnx,
            tokens = tokens,
            dataDir = dataDir,
            voiceJson = voiceJson,
            lengthScale = cfg.lengthScale,
            noiseScale = cfg.noiseScale,
            noiseScaleW = cfg.noiseScaleW,
            label = cfg.label,
        )
    }

    private fun readVoiceConfig(file: File): VoiceConfig {
        if (!file.isFile) return VoiceConfig()
        return try {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val lengthScale = json.optDouble("length_scale", Double.NaN)
                .takeIf { it.isFinite() && it > 0.0 }?.toFloat() ?: DEFAULT_LENGTH_SCALE
            val noiseScale = json.optDouble("noise_scale", Double.NaN)
                .takeIf { it.isFinite() && it >= 0.0 }?.toFloat() ?: DEFAULT_NOISE_SCALE
            val noiseScaleW = json.optDouble("noise_scale_w", Double.NaN)
                .takeIf { it.isFinite() && it >= 0.0 }?.toFloat() ?: DEFAULT_NOISE_SCALE_W
            val label = json.optString("label").takeIf { it.isNotBlank() }
            VoiceConfig(
                lengthScale = lengthScale,
                noiseScale = noiseScale,
                noiseScaleW = noiseScaleW,
                label = label,
            )
        } catch (t: Throwable) {
            JarvisLog.w(TAG, "event=voice_json_invalid reason=${t.javaClass.simpleName}: ${t.message.orEmpty().take(120)}")
            VoiceConfig()
        }
    }
}
