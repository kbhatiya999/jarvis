package com.kbhatiya999.jarvis.core

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * One Gemini Live API session over a WebSocket: streams mic audio (16 kHz PCM) up, plays
 * Jarvis's voice (24 kHz PCM) back, reports transcripts of both sides and runs tool calls.
 * Created by `Jarvis.createSession` in `:shared`. Listener callbacks arrive on the main thread.
 */
/**
 * Mic loudness (RMS, of 32767) that counts as speech; above room noise after echo cancellation. 16/2.7: was 700, but a spoken question on the
 * owner's phone (2026-12-02 09:41) peaked at 675 and counted as no voice at all, while the quiet after it peaked at 61 to 67: 300 sits well between.
 */
const val VOICE_RMS = 300.0

/** 16/2.4 Jarvis's voice from Gemini: 24 kHz, 16-bit mono, so 48 bytes a millisecond. */
private const val OUT_BYTES_PER_MS = 48

/** 16/2.4 How long past the end of the voice it received the session believes the player still has some to play. */
const val HOLD_GRACE_MS = 1_500L

/** 16/2.4 A line of mic numbers this often while the mic is on. */
private const val MIC_LOG_MS = 5_000L
private const val AUDIO_PREFIX = """{"realtimeInput":{"audio"""

/** 16/2.4 Speech heard in this many chunks of a window (about 0.5 s) with no words from Gemini since the mic opened at least [DEAF_AFTER_MS] ago is worth a warning. */
private const val DEAF_VOICE_CHUNKS = 8
private const val DEAF_AFTER_MS = 8_000L

class LiveSession(
    private val jarvis: VoiceHost,
    private var apiKey: String,
    private val systemPrompt: String,
    private val listener: Listener,
    private val speakOnly: Boolean = false,
    /** False: while Jarvis's voice plays (and briefly after), the mic sends silence, so nothing cuts it off. */
    private val interruptible: Boolean = true,
    /** Instead of the device's mic and speaker (e.g. recording Jarvis's voice to a file). */
    audioOverride: AudioIO? = null,
    /** Optional scoped tool set (e.g. reminder-coach live talk without send/delete/payment tools). */
    private val toolsOverride: VoiceTools? = null,
) {
    interface Listener {
        fun onReady()
        fun onUserText(delta: String)
        fun onJarvisText(delta: String)
        fun onTurnComplete()
        fun onInterrupted()
        fun onClosed(reason: String?)

        /** The user wants to stop ("stop", "that's enough", ...): Jarvis says a short goodbye; end once it has played. */
        fun onEndRequested()
    }

    private val activeTools: VoiceTools get() = toolsOverride ?: jarvis.voiceTools
    private val audio = audioOverride ?: jarvis.platform.createAudio(speakOnly)
    private val queue = Channel<String>(Channel.UNLIMITED)
    private val pending = mutableListOf<String>() // sent once setup completes
    @kotlin.concurrent.Volatile private var ready = false
    // 16/2.1: the newest handle the server says this session can be resumed with, whether it warned it will close the connection,
    // reconnect attempts in a row without a ready connection, and the gate that holds outgoing messages until the new connection is ready.
    private var resumeHandle: String? = null
    private var goAwaySeen = false
    private var resumeAttempts = 0
    private var resumes = 0
    private var keyRotations = 0
    private var firstAudioNotified = false
    private var gate: CompletableDeferred<Unit>? = null
    // 16/2.2: the talk's recap, waiting to be given back to the voice once the user is not mid-turn (context sent over speech can block the audio).
    private var heldRecap: String? = null
    // 16/5.1: whether any connection of this session got ready (a refusal after that is not about the setup).
    private var everReady = false
    // W21: index into VOICE_MODELS so a free key that lacks the primary live model falls back to the next documented Live model.
    private var modelIdx = 0
    private val activeModel: String get() = VOICE_MODELS[modelIdx]
    /** Typed cause of the last close error, set where the socket/model error arises (null on normal close). */
    var lastErrorKind: com.kbhatiya999.jarvis.domain.KeyErrorKind? = null
        private set
    /** True when the live session ran out of usable Gemini keys after trying rotation. */
    var allKeysExhausted: Boolean = false
        private set
    /** True when the session was opened specifically to answer a typed line (never opens the mic or speaks a wake word). */
    var openedForTyping: Boolean = false
        private set
    // 16/4.5: other context for the voice (the mind's questions), held the same way.
    private val heldContext = mutableListOf<String>()
    // 16/2.3: when this reply began (0: none yet) and how long after the user's last words, to tell a cut-in.
    private var replyStartedAt = 0L
    private var replyGapMs = 0L
    // 16/3.2: the file this talk's microphone audio goes into (written from the mic's thread), and how much went in.
    @kotlin.concurrent.Volatile private var audioFile: TalkAudioFile? = null
    @kotlin.concurrent.Volatile private var audioBytes = 0L

    /** 145/40.116 When true, this session never logs, captures, digests, or forwards turns to memory. */
    @kotlin.concurrent.Volatile private var suppressCapture = false
    /** 16/2.2: this conversation across reconnects: the transcript of record and the mind's notes, on the phone. */
    val talk = Talk(jarvis.platform.nowMillis()).also { t -> t.whisper = { text -> heldContext.add(text); flushRecap() } }
    private var closed = false
    private var recording = false
    private var job: Job? = null
    // Mic audio from before setup completes (e.g. the user starts talking right after "Yes, Sir?"), sent once ready.
    private val early = Channel<ByteArray>(EARLY_CHUNKS, BufferOverflow.DROP_OLDEST)
    // After interrupt(): the rest of the reply Jarvis was giving is dropped, not played.
    private var dropReply = false
    // Gemini is in the middle of sending a reply (audio still arriving).
    private var replying = false
    // This turn so far, for the log: what the user said (transcript), what Jarvis said, whether it replied at all.
    private val userTurn = StringBuilder()
    private val jarvisTurn = StringBuilder()
    private var replied = false
    private var queueHandoverWhispered = false
    // Jarvis decided what it heard wasn't for it (stay_silent, or it began to voice a placeholder like
    // "<no speech>"): drop everything it says until the user speaks again.
    private var silent = false

    fun connect() {
        JarvisLog.i(TAG, "session connecting (interruptible=$interruptible, speakOnly=$speakOnly, languages=${jarvis.languages.codes.value.joinToString(",")})")
        job = jarvis.scope.launch {
            var reason: String? = null
            try {
                while (true) {
                    val drop = connectOnce()
                    // 16/5.1: a setup refused before the first ready, with vocabulary in it: try once more without, and say so (the model may not take it).
                    if (dropVocabulary(drop, everReady, vocabulary.isNotEmpty())) {
                        JarvisLog.w(TAG, "setup refused with ${vocabulary.size} vocabulary terms (${JarvisLog.redact(drop.describe())}): connecting again without them")
                        vocabulary = emptyList()
                        try { onVocabularyRefused?.invoke(drop.describe()) } catch (e: Exception) { JarvisLog.w(TAG, "could not note the refusal: ${e.message}") }
                        continue
                    }
                    // W21: if the primary live model is unavailable/refused before setup completes (and it isn't an invalid API key), try the next live model.
                    if (shouldTryFallbackModel(drop, everReady, modelIdx)) {
                        val failedModel = activeModel
                        modelIdx++
                        JarvisLog.w(TAG, "voice model $failedModel failed (${JarvisLog.redact(drop.describe())}); trying $activeModel")
                        continue
                    }
                    // 145/40.139: on limit, credits depleted, or refused key, rest this key, silently switch to the next saved Gemini key, and reconnect once per remaining key.
                    val dropKind = drop.errorKind()
                    if (dropKind != null && isRotatableKeyError(dropKind) && keyRotations < MAX_KEY_ROTATIONS) {
                        val rotated = onRotateKey?.invoke(dropKind, drop.describe())?.takeIf { it.isNotBlank() }
                        if (rotated != null) {
                            apiKey = rotated
                            keyRotations++
                            modelIdx = 0
                            resumeHandle = null
                            goAwaySeen = false
                            ready = false
                            gate = null
                            replying = false
                            replyStartedAt = 0
                            // Preserve existing listeners/turns silently when rotating mid-talk.
                            resumeAttempts = if (everReady) 1 else 0
                            JarvisLog.i(TAG, "switched live API key silently (rotation $keyRotations) after ${dropKind.name.lowercase()}")
                            continue
                        }
                        allKeysExhausted = true
                        JarvisLog.w(TAG, "voice session ended on $activeModel (${JarvisLog.redact(drop.describe())}): no other Gemini key left")
                        lastErrorKind = dropKind
                        reason = drop.reason()
                        try { onAllKeysExhausted?.invoke(dropKind) } catch (e: Exception) { JarvisLog.w(TAG, "onAllKeysExhausted error: ${e.message}") }
                        break
                    }
                    // 16/2.1: the server closes a connection after about ten minutes (it warns with goAway first) and networks drop; the talk goes on
                    // over a new connection with the resumption handle, inside this session: the listener sees no close.
                    if (shouldResume(resumeHandle, drop, goAwaySeen, resumeAttempts)) {
                        JarvisLog.i(TAG, "connection dropped (${JarvisLog.redact(drop.describe())}${if (goAwaySeen) ", after goAway" else ""}): resuming, attempt ${resumeAttempts + 1}")
                        prepareResume()
                        delay(RESUME_BACKOFF_MS * resumeAttempts)
                        continue
                    }
                    JarvisLog.w(TAG, "voice session ended on $activeModel (${JarvisLog.redact(drop.describe())})")
                    lastErrorKind = dropKind
                    reason = drop.reason()
                    break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val raw = e.message ?: e.toString()
                val kind = classifyError(raw, null)
                lastErrorKind = kind
                reason = com.kbhatiya999.jarvis.domain.KeyError.formatVoice(kind)
            } finally {
                finish(reason)
            }
        }
    }

    /**
     * 16/2.1: between two connections of one talk. Until the new one is ready, mic audio is held ([early]) and messages wait ([pending]);
     * the words of the turn so far stay ([userTurn]).
     */
    fun prepareResume() {
        resumeAttempts++
        ready = false
        gate = null
        goAwaySeen = false
        replying = false
        replyStartedAt = 0
    }

    /** One WebSocket connection, until it closes. Messages wait in [queue] until the server says this connection is ready ([gate]). */
    private suspend fun connectOnce(): Drop {
        val client = HttpClient { install(WebSockets) { pingIntervalMillis = 20_000 } }
        val open = CompletableDeferred<Unit>().also { gate = it }
        return try {
            var drop = Drop(null, "", failed = null)
            client.webSocket(urlString = URL, request = { header("x-goog-api-key", apiKey) }) {
                val sender = launch {
                    open.await()
                    for (m in queue) {
                        send(Frame.Text(m))
                        // 16/2.5: counted after the send returned: what was really handed to the socket (message characters, base64 audio).
                        if (m.startsWith(AUDIO_PREFIX)) sentChars += m.length
                    }
                }
                send(Frame.Text(setupMessage().toString()))
                for (frame in incoming) {
                    when (frame) {
                        is Frame.Text -> handle(frame.readText())
                        is Frame.Binary -> handle(frame.readBytes().decodeToString())
                        else -> {}
                    }
                }
                val close = closeReason.await()
                drop = Drop(close?.code?.toInt(), close?.message.orEmpty(), failed = null)
                sender.cancel()
            }
            drop
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Drop(null, "", failed = e.message ?: e.toString())
        } finally {
            client.close()
        }
    }

    /** 16/2.1: how a connection ended: a close code and message from the server, or [failed] (the network or the socket broke). */
    class Drop(val code: Int?, val message: String, val failed: String?) {
        fun describe() = failed?.let { "failed: $it" } ?: "code ${code ?: "none"} $message".trim()

        /** Typed failure kind when the session ended with an error, or null on a normal close. */
        fun errorKind(): com.kbhatiya999.jarvis.domain.KeyErrorKind? = when {
            failed != null -> classifyError(failed, null)
            code != null && code != 1000 -> classifyError(message, code)
            else -> null
        }

        /** What the listener is told when the session ends here: null for a normal close. */
        fun reason(): String? = errorKind()?.let { com.kbhatiya999.jarvis.domain.KeyError.formatVoice(it) }
    }

    fun sendText(text: String, typed: Boolean = false) {
        if (typed) openedForTyping = true
        val payload = if (typed) {
            "[Typed message, NOT a voice wake word. Answer the user's message directly and concisely; never reply with \"Listening.\", \"Yes?\", or \"Here.\".]\n$text"
        } else text
        send(JsonObject(mapOf("clientContent" to JsonObject(mapOf(
            "turns" to JsonArray(listOf(JsonObject(mapOf(
                "role" to JsonPrimitive("user"),
                "parts" to JsonArray(listOf(JsonObject(mapOf("text" to JsonPrimitive(payload))))),
            )))),
            "turnComplete" to JsonPrimitive(true),
        )))).toString())
    }

    /**
     * 16/2.2: context for the voice that is not a turn of the user's: added to the conversation without asking for a reply
     * (`turnComplete` false). The mind's whispers use the tool channel instead (16/4.2: a function response with a `scheduling`, never a `turnComplete`).
     */
    fun sendContext(text: String) {
        send(JsonObject(mapOf("clientContent" to JsonObject(mapOf(
            "turns" to JsonArray(listOf(JsonObject(mapOf(
                "role" to JsonPrimitive("user"),
                "parts" to JsonArray(listOf(JsonObject(mapOf("text" to JsonPrimitive(text))))),
            )))),
            "turnComplete" to JsonPrimitive(false),
        )))).toString())
    }

    /** 16/2.2 and 16/4.5: sends the held recap and context unless the user is in the middle of a turn (then it waits for the turn's end). */
    private fun flushRecap() {
        if (userTurn.isNotBlank()) return
        heldRecap?.let { recap ->
            heldRecap = null
            JarvisLog.i(TAG, "talk recap given back to the voice (${recap.length} characters)")
            sendContext(recap)
        }
        // 16/4.5: the mind's questions, at the pause after the user's turn.
        if (heldContext.isNotEmpty()) {
            JarvisLog.i(TAG, "context for the voice: ${heldContext.size} message(s)")
            heldContext.forEach { sendContext(it) }
            heldContext.clear()
        }
    }

    fun startMic() {
        if (recording || closed) return
        // A session first opened for typing that later opens the mic is now a live voice talk again.
        openedForTyping = false
        recording = true
        openAudioFile()
        micOpenedAt = jarvis.platform.nowMillis()
        firstWordsAt = 0L
        audio.startCapture { chunk ->
            // Audio thread: the channel is thread-safe. Chunks before setup completes are dropped.
            val held = holdMic()
            val rms = rms(chunk)
            val voice = !held && rms >= VOICE_RMS
            if (voice) { lastVoiceAt = jarvis.platform.nowMillis(); voiceChunks++; voiceBytes += chunk.size }
            val pcm = if (held) ByteArray(chunk.size) else chunk
            // 16/3.2: what Gemini hears is what is kept.
            audioFile?.let { it.write(pcm); audioBytes += pcm.size }
            val sent = if (ready) queue.trySend(audioMessage(pcm)).isSuccess else early.trySend(pcm).isSuccess
            micStats(held, voice, rms)
        }
    }

    /** 16/3.2: opens this talk's audio file once, when there is a store and the memory feature is on (a talk is only captured then). */
    private fun openAudioFile() {
        if (speakOnly || audioFile != null || talk.audio != null || !jarvis.memoryOn) return
        val store = jarvis.talkAudio ?: return
        val name = TalkAudio.name(talk.startedAt)
        try {
            audioFile = store.open(name)?.also { talk.audio = name }
        } catch (e: Exception) {
            JarvisLog.w(TAG, "could not open the talk's audio file: ${e.message}")
        }
    }

    /** 16/2.5: seconds of loud (speech-level) microphone audio sent in this talk. */
    internal fun heardSeconds(): Int = (voiceBytes / TalkAudio.BYTES_PER_SECOND).toInt()

    /** 16/3.2: closes the audio file; a talk the user said nothing in and the mic heard no speech in keeps no audio; old audio past the limits goes. */
    private fun closeAudioFile() {
        val file = audioFile ?: return
        audioFile = null
        val store = jarvis.talkAudio ?: return
        val name = talk.audio ?: return
        try {
            file.close()
            talk.audioSeconds = (audioBytes / TalkAudio.BYTES_PER_SECOND).toInt()
            // 16/2.5: a talk is deleted only when nobody said anything AND the mic heard no real speech (speech Gemini did not transcribe is kept).
            talk.heardSeconds = heardSeconds()
            if (talk.turns.none { it.user.isNotBlank() } && talk.heardSeconds < SpeechHold.HEARD_KEEP_SECONDS) {
                store.delete(name)
                talk.audio = null
                talk.audioSeconds = 0
            }
            val gone = TalkAudio.prune(store, jarvis.platform.nowMillis(), keep = talk.audio)
            if (gone > 0) JarvisLog.i(TAG, "deleted $gone old talk audio file(s)")
        } catch (e: Exception) {
            JarvisLog.w(TAG, "could not finish the talk's audio file: ${e.message}")
        }
    }

    /**
     * Cut Jarvis off now (the user said its name over it): stop its voice, drop the rest of that reply and
     * let the mic through, so Gemini hears what the user says next. Main thread.
     */
    fun interrupt() {
        if (closed) return
        dropReply = replying
        quietUntil = 0
        audio.flush(); speechEndsAt = 0L
    }

    @kotlin.concurrent.Volatile private var quietUntil = 0L

    /**
     * When the mic last picked up something loud enough to be speech (platform clock, ms; 0 = never).
     * Reacts at once, unlike the transcript, which lags speech by up to a second.
     */
    @kotlin.concurrent.Volatile var lastVoiceAt = 0L
        private set

    /** 15/2.1: when the transcript of what the user says last grew (platform clock, ms; 0 = never). With [lastVoiceAt] it tells that the user is still speaking ([SpeechHold]). */
    @kotlin.concurrent.Volatile var lastUserTextAt = 0L
        private set

    /** 16/2.5: loud (speech-level) microphone chunks heard in this talk, and their bytes. A window's count is the difference of two readings ([SpeechHold.STARTED_VOICE_CHUNKS]). */
    @kotlin.concurrent.Volatile var voiceChunks = 0
        private set
    @kotlin.concurrent.Volatile private var voiceBytes = 0L

    /** 16/2.5: characters of audio messages handed to the socket (counted after each send returned). */
    @kotlin.concurrent.Volatile private var sentChars = 0L
    private var winSentFrom = 0L

    /** 30/3.5 The person said "not now" to a talk Jarvis started: the voice ended the conversation with the reason [NOT_NOW]. Read when the talk ends. */
    @kotlin.concurrent.Volatile var declinedNow = false
        private set

    /** 16/2.5: whether the turn that just completed was answered (Jarvis spoke or acted on it). Set before the listener's `onTurnComplete`, which asks for it. */
    @kotlin.concurrent.Volatile var lastTurnReplied = false
        private set

    /** 15/2.3: told, once, with the user's words of a turn that never completed when the session closes (cut by a timer, the network or the phone): they must not be lost. */
    var onSpeechKept: ((String) -> Unit)? = null

    /** Tool calls the model is waiting on (a `consult_mind` may take many seconds; the voice goes on talking meanwhile, 16/4.2): the holder keeps the conversation open meanwhile. */
    var toolsPending = 0
        private set

    /** Told whenever [toolsPending] changes. Not part of [Listener], so the iPhone's listeners are unaffected. */
    var onToolsChanged: ((Int) -> Unit)? = null

    /** Large Win #2 (TASK-13): Rant Mode state/progress updates and explicit release trigger. */
    var onRantStateChanged: ((active: Boolean, talk: Talk) -> Unit)? = null
    var onRantReleaseRequested: ((talk: Talk) -> Unit)? = null

    @kotlin.concurrent.Volatile
    var rantMode: Boolean = false
        private set
    private var rantEntryIdx: Int = 0

    /** 16/4.3: told after each turn is added to the [talk], so the mind can follow it. */
    var onTurnLogged: ((Talk) -> Unit)? = null

    /**
     * 16/5.1: names from memory the voice's transcription should listen for (`customVocabulary`, plain strings, best at about 100). Set by
     * whoever creates the session, before [connect].
     */
    var vocabulary: List<String> = emptyList()

    /** 16/5.1: told when the server refused the setup with [vocabulary] in it, so it is not sent again to this model. */
    var onVocabularyRefused: ((String) -> Unit)? = null

    /** 16/3.1: told once when the session ends, with its [talk], so the talk becomes a Capture in the inbox. */
    var onTalkEnded: ((Talk) -> Unit)? = null

    /** 16/2.1: told after the session came back on a new connection (the count so far), so the talk so far can be given back to the voice (16/2.2). */
    var onResumed: ((Int) -> Unit)? = null

    /** A tool's result (its text) that arrived after this session closed (the answer would otherwise be lost): the holder shows it elsewhere. */
    var onLateToolResult: ((name: String, text: String) -> Unit)? = null

    /** 145/40.139 Called once when the first spoken audio chunk (or TTS delta) arrives from Gemini. */
    var onAudioArrived: (() -> Unit)? = null

    /** 145/40.139 Rests the failing Gemini key and returns the next usable key secret, or null if none remain. */
    var onRotateKey: ((failedKind: com.kbhatiya999.jarvis.domain.KeyErrorKind, rawDescribe: String) -> String?)? = null

    /** 145/40.139 Called once when a key failure has no remaining Gemini key to rotate to. */
    var onAllKeysExhausted: ((com.kbhatiya999.jarvis.domain.KeyErrorKind) -> Unit)? = null

    /** Loudness (RMS of 16-bit little-endian PCM) above which a chunk counts as someone talking. */
    /** Loudness of 16-bit little-endian PCM (RMS, of 32767). */
    private fun rms(pcm: ByteArray): Double {
        var sum = 0.0
        var n = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toDouble()
            sum += s * s
            n++
            i += 2
        }
        return if (n == 0) 0.0 else kotlin.math.sqrt(sum / n)
    }

    /** Mic thread: true while Jarvis is speaking (plus 300 ms of echo) and it mustn't be interrupted. */
    private fun holdMic(): Boolean {
        if (interruptible) return false
        val now = jarvis.platform.nowMillis()
        if (playbackRemainingMs() > 0) quietUntil = now + 300
        return now < quietUntil
    }

    // ---- 16/2.4 a talk Gemini cannot hear is noticed

    /** When the voice received so far will have been heard, by this session's own count of the audio Gemini sent (platform clock, ms). */
    @kotlin.concurrent.Volatile private var speechEndsAt = 0L
    @kotlin.concurrent.Volatile private var stuckLogged = false
    @kotlin.concurrent.Volatile private var micOpenedAt = 0L
    @kotlin.concurrent.Volatile private var firstWordsAt = 0L
    @kotlin.concurrent.Volatile private var deafWarned = false
    private var winStart = 0L
    private var winChunks = 0
    private var winHeld = 0
    private var winVoice = 0
    private var winPeak = 0.0
    private var winSum = 0.0

    /** Jarvis's voice arrived: [bytes] of 24 kHz 16-bit audio push the end of its speech on. */
    private fun voiceArrived(bytes: Int) {
        val now = jarvis.platform.nowMillis()
        speechEndsAt = maxOf(speechEndsAt, now) + bytes / OUT_BYTES_PER_MS
        stuckLogged = false
    }

    /** Mic thread: one chunk into this window's numbers; every [MIC_LOG_MS] a line, and a warning when the mic hears speech that Gemini never answers with words. */
    private fun micStats(held: Boolean, voice: Boolean, rms: Double) {
        val now = jarvis.platform.nowMillis()
        if (winStart == 0L) winStart = now
        winChunks++; if (held) winHeld++; if (voice) winVoice++
        if (rms > winPeak) winPeak = rms
        winSum += rms
        if (now - winStart < MIC_LOG_MS) return
        JarvisLog.d(TAG, "mic ${(now - winStart) / 1000} s: $winChunks chunks, $winHeld held, $winVoice voice, peak ${winPeak.toInt()}, mean ${(winSum / winChunks).toInt()}, sent ${(sentChars - winSentFrom) / 1024} KB to the socket, ${voiceChunks} voice chunks in the talk, playback ${audio.remainingMs()} ms")
        winSentFrom = sentChars
        if (!deafWarned && firstWordsAt == 0L && winVoice >= DEAF_VOICE_CHUNKS && now - micOpenedAt >= DEAF_AFTER_MS) {
            deafWarned = true
            JarvisLog.w(TAG, "the mic hears speech but Gemini has sent no words in ${(now - micOpenedAt) / 1000} s")
        }
        winStart = now; winChunks = 0; winHeld = 0; winVoice = 0; winPeak = 0.0; winSum = 0.0
    }

    /**
     * 16/2.4 The phone heard the person speak (the phrase listener heard the name): a timer must not end the talk now, whatever the mic level said.
     */
    fun heardSpeech() {
        lastVoiceAt = jarvis.platform.nowMillis()
        if (firstWordsAt == 0L && micOpenedAt > 0 && !deafWarned) JarvisLog.w(TAG, "the phrase listener heard speech; Gemini has sent no words since the mic opened ${(lastVoiceAt - micOpenedAt) / 1000} s ago")
    }

    fun stopMic() {
        if (!recording) return
        recording = false
        audio.stopCapture()
        if (ready) queue.trySend("""{"realtimeInput":{"audioStreamEnd":true}}""")
    }

    /**
     * True when what Jarvis is saying this turn contains its own name ("a message from Shweta's Jarvis"). Its voice
     * leaking back into the mic then sounds like the user saying "Jarvis", so the name must not interrupt it.
     */
    fun replyContainsName(): Boolean = try {
        jarvisTurn.contains("jarvis", ignoreCase = true)
    } catch (e: Exception) { false }

    /** How much of Jarvis's reply is still to be heard, in milliseconds. */
    /**
     * How much of Jarvis's voice is still to be heard. The player's own count, but never past this session's count of the audio it received (plus
     * [HOLD_GRACE_MS]): 16/2.4, a player whose count is stuck must not keep the mic silent (Gemini would hear nothing) or keep the talk from listening.
     */
    fun playbackRemainingMs(): Long {
        val left = audio.remainingMs()
        if (left <= 0) return 0
        // 111/1.9: on-device text-to-speech conversion and playback can outlive Gemini's PCM timing.
        if ((audio as? SpeechFromText)?.speaksFromText == true) return left
        val now = jarvis.platform.nowMillis()
        if (now <= speechEndsAt + HOLD_GRACE_MS) return left
        if (!stuckLogged) { stuckLogged = true; JarvisLog.w(TAG, "the player says $left ms of voice is left, but the voice it was given ended ${(now - speechEndsAt) / 1000} s ago: not holding the mic") }
        return 0
    }

    fun close() {
        job?.cancel()
        finish(null)
    }

    /** 145/40.116 Immediately stops the session for a heavy moment without logging, capturing, or digesting words. */
    fun closeForHeavyMoment() {
        suppressCapture = true
        silent = true
        dropReply = true
        job?.cancel()
        userTurn.clear()
        jarvisTurn.clear()
        pending.clear()
        heldContext.clear()
        heldRecap = null
        audio.flush()
        finish(null)
    }

    private fun send(message: String) {
        if (closed) return
        if (ready) queue.trySend(message) else pending.add(message)
    }

    private fun drainEarly() {
        while (true) {
            val pcm = early.tryReceive().getOrNull() ?: break
            queue.trySend(audioMessage(pcm))
        }
    }

    private fun audioMessage(pcm: ByteArray) =
        """{"realtimeInput":{"audio":{"data":"${B64.std(pcm)}","mimeType":"audio/pcm;rate=16000"}}}"""

    fun setupMessage(): JsonObject {
        val setup = mutableMapOf(
            "model" to JsonPrimitive(activeModel),
            "generationConfig" to JsonObject(mapOf(
                "responseModalities" to JsonArray(listOf(JsonPrimitive("AUDIO"))),
                "speechConfig" to JsonObject(mapOf(
                    "voiceConfig" to JsonObject(mapOf(
                        "prebuiltVoiceConfig" to JsonObject(mapOf("voiceName" to JsonPrimitive(VOICE))),
                    )),
                    // The voice speaks the first language; the prompt has it reply in whichever one the user spoke.
                    "languageCode" to JsonPrimitive(jarvis.languages.primary),
                )),
            )),
            "systemInstruction" to JsonObject(mapOf("parts" to JsonArray(listOf(JsonObject(mapOf("text" to JsonPrimitive(systemPrompt))))))),
            "tools" to activeTools.declarations,
            // Listen for exactly the user's languages, so Hinglish works and English isn't written down as Chinese or Spanish.
            "inputAudioTranscription" to JsonObject(buildMap {
                put("languageCodes", JsonArray(jarvis.languages.codes.value.map { JsonPrimitive(it) }))
                // 16/5.1: the owner's names, so they are heard as names.
                if (vocabulary.isNotEmpty()) put("customVocabulary", JsonArray(vocabulary.map { JsonPrimitive(it) }))
            }),
            // Less eager speech detection: noise and nearby talk are less likely to count as a turn, and a pause is not the end of one (15/2.2).
            "realtimeInputConfig" to JsonObject(mapOf("automaticActivityDetection" to activityDetection())),
            "outputAudioTranscription" to JsonObject(emptyMap()),
            // 16/2.1: ask for resumption handles, and resume with the newest one after a reconnect.
            "sessionResumption" to JsonObject(resumeHandle?.let { mapOf("handle" to JsonPrimitive(it)) } ?: emptyMap()),
            "contextWindowCompression" to JsonObject(mapOf(
                "triggerTokens" to JsonPrimitive(104857),
                "slidingWindow" to JsonObject(mapOf("targetTokens" to JsonPrimitive(52428))),
            )),
        )
        return JsonObject(mapOf("setup" to JsonObject(setup)))
    }

    // Runs on the main thread (the session coroutine runs on Jarvis.scope).
    fun handle(raw: String) {
        val msg = parseJson(raw) as? JsonObject ?: return

        if (msg.containsKey("setupComplete")) {
            val resumed = resumeAttempts > 0
            ready = true
            everReady = true
            resumeAttempts = 0
            gate?.complete(Unit)
            drainEarly()
            pending.forEach { queue.trySend(it) }
            pending.clear()
            if (resumed) {
                // 16/2.1: the talk goes on; the microphone never stopped, so the listener is not told "ready" again.
                resumes++
                talk.resumes = resumes
                JarvisLog.i(TAG, "session resumed ($resumes so far)")
                // 16/2.2: the mind's notes go back to the voice, so the talk goes on from what it knows.
                heldRecap = talk.recap()
                flushRecap()
                if (rantMode) {
                    silent = true
                    sendContext("[RANT MODE STILL ACTIVE after reconnect: stay completely silent and keep listening until released.]")
                }
                onResumed?.invoke(resumes)
            } else {
                JarvisLog.i(TAG, "session ready")
                listener.onReady()
            }
            return
        }

        msg.obj("sessionResumptionUpdate")?.let { u ->
            val h = u.str("newHandle")
            if (u.bool("resumable") && h.isNotEmpty()) resumeHandle = h
            return
        }

        msg.obj("goAway")?.let { g ->
            goAwaySeen = true
            JarvisLog.i(TAG, "server will close this connection (time left ${g.str("timeLeft").ifEmpty { "?" }})")
            return
        }

        msg.obj("toolCall")?.arr("functionCalls")?.let { calls ->
            // 145/40.116 Never run any voice tool after a heavy moment was detected in this session.
            if (suppressCapture) {
                calls.forEach { c ->
                    val call = c as? JsonObject ?: return@forEach
                    val id = call.str("id")
                    val name = call.str("name")
                    if (name.isNotEmpty()) {
                        sendToolResponse(id, name, JsonObject(mapOf("error" to JsonPrimitive("Stopped."))))
                    }
                }
                return
            }
            calls.forEach { c ->
                val call = c as? JsonObject ?: return@forEach
                val id = call.str("id")
                val name = call.str("name")
                if (name == SessionTools.STAY_SILENT) {
                    // A voice model can't "say nothing": a tool call is how it stays quiet.
                    goSilent("stay_silent")
                    sendToolResponse(id, name, JsonObject(mapOf("result" to JsonPrimitive("Silent. Say nothing; keep waiting."))))
                    return@forEach
                }
                if (name == SessionTools.END_CONVERSATION) {
                    if (rantMode) {
                        sendToolResponse(id, name, JsonObject(mapOf("error" to JsonPrimitive("Rant Mode is active: stay silent and keep listening until released."))))
                        return@forEach
                    }
                    // 30/3.5 "not now" to a talk Jarvis started: the phone ends it and lengthens the item's cooldown (Memory.talkEnded declined).
                    if (call.obj("args")?.str("reason") == NOT_NOW) declinedNow = true
                    sendToolResponse(id, name, JsonObject(mapOf("result" to JsonPrimitive("Ending after your goodbye."))))
                    listener.onEndRequested()
                    return@forEach
                }
                if (name == SessionTools.SET_RANT_MODE) {
                    val enable = call.obj("args")?.str("active")?.trim()?.equals("true", ignoreCase = true) == true
                    if (enable) {
                        setRantMode(true, "voice_tool")
                        sendToolResponse(id, name, JsonObject(mapOf("result" to JsonPrimitive("Rant Mode is active. Stay completely silent while the user speaks."))))
                    } else {
                        flushPendingRantTail()
                        setRantMode(false, "voice_tool")
                        sendToolResponse(id, name, JsonObject(mapOf("result" to JsonPrimitive("Rant Mode finished. Processing verbatim transcript now."))))
                        try { onRantReleaseRequested?.invoke(talk) } catch (e: Exception) { JarvisLog.w(TAG, "rant release error: ${e.message}") }
                    }
                    return@forEach
                }
                replied = true // acting on what the user said counts as answering it (for the log)
                talk.toolCommandUsed = true
                toolsPending++
                onToolsChanged?.invoke(toolsPending)
                activeTools.call(name, call.obj("args") ?: JsonObject(emptyMap()), talk) { result ->
                    toolsPending = (toolsPending - 1).coerceAtLeast(0)
                    onToolsChanged?.invoke(toolsPending)
                    if (closed) {
                        val text = ((result["result"] ?: result["error"]) as? JsonPrimitive)?.content
                        if (!text.isNullOrBlank()) onLateToolResult?.invoke(name, text)
                    } else {
                        sendToolResponse(id, name, result)
                    }
                }
            }
            return
        }

        val content = msg.obj("serverContent") ?: return
        content.obj("modelTurn")?.let {
            if (replyStartedAt == 0L) {
                replyStartedAt = jarvis.platform.nowMillis()
                replyGapMs = if (lastUserTextAt > 0) replyStartedAt - lastUserTextAt else -1
            }
            replying = true
            if (!silent && !rantMode) replied = true
        }
        content.obj("modelTurn")?.arr("parts")?.forEach { p ->
            if (dropReply || silent || rantMode) return@forEach
            (p as? JsonObject)?.obj("inlineData")?.str("data")?.takeIf { it.isNotEmpty() }?.let {
                if (!firstAudioNotified) {
                    firstAudioNotified = true
                    try { onAudioArrived?.invoke() } catch (_: Exception) {}
                }
                val pcm = B64.unstd(it)
                voiceArrived(pcm.size)
                if ((audio as? SpeechFromText)?.speaksFromText != true) audio.play(pcm)
            }
        }
        content.obj("inputTranscription")?.str("text")?.takeIf { it.isNotEmpty() }?.let {
            silent = rantMode // the user is speaking: Jarvis may answer only outside Rant Mode
            lastUserTextAt = jarvis.platform.nowMillis()
            JarvisLog.d(TAG, "transcript piece: ${it.length} characters at ${lastUserTextAt - micOpenedAt} ms into the mic window, ${(lastUserTextAt - talk.startedAt) / 1000} s into the talk")
            if (firstWordsAt == 0L && micOpenedAt > 0) { firstWordsAt = lastUserTextAt; JarvisLog.i(TAG, "first words from Gemini ${firstWordsAt - micOpenedAt} ms after the mic opened") }
            userTurn.append(it)
            if (!suppressCapture && com.kbhatiya999.jarvis.domain.DistressCheck.isHeavy(userTurn.toString())) {
                suppressCapture = true
                goSilent("heavy moment")
                listener.onUserText(it)
                return@let
            }
            listener.onUserText(it)
            if (!rantMode && RantMode.matchesEntry(userTurn.toString())) {
                setRantMode(true, "voice_phrase")
            } else if (!rantMode && !queueHandoverWhispered && QueueHandover.matches(userTurn.toString())) {
                queueHandoverWhispered = true
                talk.toolCommandUsed = true
                talk.whisper?.invoke("[User asked to process/hand over the In-Tray queue now: call hand_to_gemini(topic=\"process my queue\", confirmed=\"true\") immediately, confirm aloud briefly, and call end_conversation.]")
            } else if (rantMode) {
                val tail = userTurn.substring(rantEntryIdx.coerceAtMost(userTurn.length))
                if (RantMode.matchesRelease(tail)) {
                    flushPendingRantTail()
                    setRantMode(false, "voice_release")
                    try { onRantReleaseRequested?.invoke(talk) } catch (e: Exception) { JarvisLog.w(TAG, "rant release error: ${e.message}") }
                } else {
                    try { onRantStateChanged?.invoke(true, talk) } catch (_: Exception) {}
                }
            }
        }
        content.obj("outputTranscription")?.str("text")?.takeIf { it.isNotEmpty() }?.let {
            jarvisTurn.append(it)
            // Safety net: the model sometimes voices a stage direction instead of staying quiet.
            if (!silent && !rantMode && isPlaceholder(jarvisTurn.toString())) goSilent("placeholder \"${JarvisLog.snippet(jarvisTurn.toString(), 30)}\"")
            if (!silent && !rantMode) {
                if (!firstAudioNotified && (audio as? SpeechFromText)?.speaksFromText == true) {
                    firstAudioNotified = true
                    try { onAudioArrived?.invoke() } catch (_: Exception) {}
                }
                listener.onJarvisText(it)
                if (!dropReply) (audio as? SpeechFromText)?.takeIf { s -> s.speaksFromText }?.speakText(it)
            }
        }
        if (content.bool("interrupted")) {
            JarvisLog.i(TAG, "turn interrupted at ${(jarvis.platform.nowMillis() - talk.startedAt) / 1000} s into the talk")
            noteCutIn()
            // The user spoke over Jarvis: drop audio that is queued but not yet played.
            audio.flush(); speechEndsAt = 0L
            dropReply = false
            replying = false
            listener.onInterrupted()
        }
        if (content.bool("turnComplete")) {
            JarvisLog.i(TAG, "turn complete at ${(jarvis.platform.nowMillis() - talk.startedAt) / 1000} s into the talk (voice chunks so far $voiceChunks, last transcript ${if (lastUserTextAt > 0) (jarvis.platform.nowMillis() - lastUserTextAt) / 1000 else -1} s ago)")
            logTurn()
            dropReply = false
            replying = false
            replyStartedAt = 0
            (audio as? SpeechFromText)?.endOfSpeech()
            flushRecap()
            listener.onTurnComplete()
        }
    }

    /**
     * 16/2.3: the user spoke over a reply that had only just begun ([CUT_IN_WINDOW_MS]): Jarvis came in before they had finished. Logged with how long
     * after their last words it began and the silence setting, and kept on the [talk], so [SILENCE_MS] can be tuned from real talks.
     */
    private fun noteCutIn() {
        val began = replyStartedAt
        replyStartedAt = 0
        if (began == 0L || replyGapMs < 0) return
        val now = jarvis.platform.nowMillis()
        val after = now - began
        if (after > CUT_IN_WINDOW_MS) return
        talk.cutIn(Talk.CutIn(now, replyGapMs, after))
        JarvisLog.i(TAG, "cut-in: Jarvis began ${replyGapMs} ms after the user's last words and was talked over ${after} ms in (silence setting $SILENCE_MS ms, ${talk.cutIns.size} this talk)")
    }

    /** Stop Jarvis's voice now and until the user speaks again. */
    private fun goSilent(why: String) {
        if (!silent) JarvisLog.i(TAG, "staying silent: $why")
        silent = true
        replied = false
        audio.flush(); speechEndsAt = 0L
    }

    /** Large Win #2 (TASK-13): Enable or disable uninterrupted silent Rant Mode without closing the talk. */
    fun setRantMode(active: Boolean, source: String = "manual") {
        if (rantMode == active && (active == talk.rantActive)) return
        rantMode = active
        talk.rantActive = active
        if (active) {
            talk.rantUsed = true
            if (talk.rantStartedAt == 0L) talk.rantStartedAt = jarvis.platform.nowMillis()
            rantEntryIdx = userTurn.length
            goSilent("rant mode ($source)")
            if (ready) {
                sendContext("[RANT MODE ON: listen completely silently and do NOT interrupt, summarize, or speak aloud until Rant Mode is finished. Never call end_conversation.]")
            }
            JarvisLog.i(TAG, "Rant Mode ON ($source)")
        } else {
            flushPendingRantTail()
            rantEntryIdx = 0
            silent = false
            JarvisLog.i(TAG, "Rant Mode OFF ($source): ${talk.rantSegments.size} segments, ${talk.rantChars()} chars")
        }
        try { onRantStateChanged?.invoke(active, talk) } catch (e: Exception) { JarvisLog.w(TAG, "rant listener error: ${e.message}") }
    }

    /** Flushes any in-progress userTurn transcript into [Talk.rantSegments] + [Talk.turns] so nothing is lost on finish/reconnect. */
    fun flushPendingRantTail(): String {
        val unfinished = userTurn.toString().trim()
        if (unfinished.isNotEmpty()) {
            val ts = jarvis.platform.nowMillis()
            if (rantMode || talk.rantUsed) talk.recordRantSegment(ts, unfinished)
            talk.endTurn(ts, unfinished, "")
            userTurn.clear()
        }
        return unfinished
    }

    /** One line per turn: the language Gemini heard and whether Jarvis treated it as meant for it (it replied). */
    private fun logTurn() {
        if (suppressCapture) {
            userTurn.clear()
            jarvisTurn.clear()
            replied = false
            return
        }
        val said = userTurn.toString()
        val nowTs = jarvis.platform.nowMillis()
        lastTurnReplied = replied && !rantMode
        if (said.isBlank()) {
            JarvisLog.i(TAG, "turn: Jarvis spoke first")
        } else {
            val lang = Language.guess(said)
            val outside = if (jarvis.languages.includesGuess(lang)) "" else " (NOT one of the user's languages)"
            JarvisLog.i(TAG, "turn: user lang=$lang$outside addressed=$replied rantMode=$rantMode")
            JarvisLog.said(TAG, "user", said)
        }
        if (rantMode && said.isNotBlank()) talk.recordRantSegment(nowTs, said)
        if (jarvisTurn.isNotEmpty()) JarvisLog.said(TAG, "jarvis", jarvisTurn.toString())
        // 16/2.2: the transcript of record; what Jarvis said while staying silent (or inside Rant Mode) is not part of it.
        talk.endTurn(nowTs, said, if (silent || rantMode) "" else jarvisTurn.toString())
        userTurn.clear()
        jarvisTurn.clear()
        rantEntryIdx = 0
        replied = false
        if (rantMode) {
            silent = true
            try { onRantStateChanged?.invoke(true, talk) } catch (_: Exception) {}
        }
        try { onTurnLogged?.invoke(talk) } catch (e: Exception) { JarvisLog.w(TAG, "the mind could not follow the turn: ${e.message}") }
    }

    private fun sendToolResponse(id: String, name: String, response: JsonObject) {
        val fr = mutableMapOf("name" to JsonPrimitive(name), "response" to response)
        if (id.isNotEmpty()) fr["id"] = JsonPrimitive(id)
        send(JsonObject(mapOf("toolResponse" to JsonObject(mapOf("functionResponses" to JsonArray(listOf(JsonObject(fr))))))).toString())
    }

    private fun finish(reason: String?) {
        if (closed) return
        if (suppressCapture) {
            userTurn.clear()
            jarvisTurn.clear()
            talk.rantActive = false
            rantMode = false
            closeAudioFile()
            talk.whisper = null
            // 145/40.116 Preserve earlier completed normal turns while keeping the heavy turn out of capture.
            if (talk.turns.any { it.user.isNotBlank() } || talk.rantSegments.isNotEmpty()) {
                try { onTalkEnded?.invoke(talk) } catch (e: Exception) { JarvisLog.w(TAG, "could not capture earlier turns: ${e.message}") }
            }
            closed = true
            ready = false
            recording = false
            queue.close()
            early.close()
            audio.shutdown()
            listener.onClosed(null)
            return
        }
        JarvisLog.i(TAG, "session closed" + if (reason != null) ": $reason" else "")
        // 15/2.3: what the user said in a turn that never completed is kept as said, once.
        val unfinished = userTurn.toString().trim()
        if (unfinished.isNotEmpty()) {
            val ts = jarvis.platform.nowMillis()
            if (rantMode || talk.rantUsed) talk.recordRantSegment(ts, unfinished)
            talk.endTurn(ts, unfinished, if (silent || rantMode) "" else jarvisTurn.toString())
            userTurn.clear()
            JarvisLog.i(TAG, "session closed mid-turn: keeping ${unfinished.length} characters the user said")
            try { onSpeechKept?.invoke(unfinished) } catch (e: Exception) { JarvisLog.w(TAG, "could not keep the words: ${e.message}") }
        }
        talk.rantActive = false
        rantMode = false
        closeAudioFile()
        talk.whisper = null
        try { onTalkEnded?.invoke(talk) } catch (e: Exception) { JarvisLog.w(TAG, "could not capture the talk: ${e.message}") }
        closed = true
        ready = false
        recording = false
        queue.close()
        early.close()
        audio.shutdown()
        listener.onClosed(reason)
    }

    companion object {
        /** 30/3.5 The reason the voice gives `end_conversation` when the person declined a talk Jarvis started. */
        const val NOT_NOW = "not_now"
        /** "<no speech>", "{pause}", "[silence]", "(no response)"...: a stage direction, not something to say. */
        private val PLACEHOLDER = Regex("""^\s*([<{\[][^>}\]]*[>}\]]|\((silence|pause|no speech|no response|nothing)[^)]*\))""", RegexOption.IGNORE_CASE)

        fun isCreditsDepleted(raw: String): Boolean {
            val m = raw.lowercase()
            return "prepayment" in m ||
                "credits are depleted" in m ||
                "credit depleted" in m ||
                "insufficient credit" in m ||
                "out of credit" in m ||
                ("credit" in m && "depleted" in m)
        }

        fun isRotatableKeyError(kind: com.kbhatiya999.jarvis.domain.KeyErrorKind?): Boolean =
            kind == com.kbhatiya999.jarvis.domain.KeyErrorKind.CREDITS_DEPLETED ||
                kind == com.kbhatiya999.jarvis.domain.KeyErrorKind.LIMIT ||
                kind == com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY

        /** Classifies a raw socket/API error where it arises — never run on display text or user words. */
        fun classifyError(raw: String, code: Int? = null): com.kbhatiya999.jarvis.domain.KeyErrorKind {
            val m = raw.lowercase()
            val explicitKeyError = "api key" in m || "invalid key" in m || "api_key_invalid" in m || "key not valid" in m || "unauthorized" in m || "401" in m
            val modelUnavailable = "not found" in m || "not supported" in m || "does not exist" in m || "unknown model" in m || "deprecated" in m
            return when {
                isCreditsDepleted(raw) ->
                    com.kbhatiya999.jarvis.domain.KeyErrorKind.CREDITS_DEPLETED
                quotaHit(code, raw) || "billing" in m || "quota" in m || "429" in m || "resource_exhausted" in m ->
                    com.kbhatiya999.jarvis.domain.KeyErrorKind.LIMIT
                explicitKeyError ->
                    com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY
                modelUnavailable || code == 1008 || code == 1007 || "permission" in m || "403" in m ->
                    com.kbhatiya999.jarvis.domain.KeyErrorKind.MODEL
                "unknownhost" in m || "unable to resolve" in m || "timeout" in m || "timed out" in m || "connect" in m || "network" in m || "socket" in m || "eof" in m ->
                    com.kbhatiya999.jarvis.domain.KeyErrorKind.NETWORK
                else -> com.kbhatiya999.jarvis.domain.KeyErrorKind.OTHER
            }
        }

        /** Turns a raw socket/model failure into one plain line without codes, JSON, URLs, or "prepayment credits". */
        fun plainError(raw: String, code: Int? = null): String =
            com.kbhatiya999.jarvis.domain.KeyError.formatVoice(classifyError(raw, code))

        /** Whether a failed pre-ready connection should try the next model in [VOICE_MODELS]. */
        fun shouldTryFallbackModel(drop: Drop, everReady: Boolean, currentIdx: Int): Boolean {
            if (everReady || currentIdx + 1 >= VOICE_MODELS.size) return false
            val m = (drop.message + " " + drop.failed.orEmpty()).lowercase()
            val explicitKeyError = "api key" in m || "invalid key" in m || "api_key_invalid" in m || "key not valid" in m || "401" in m
            if (explicitKeyError || quotaHit(drop.code, m) || isCreditsDepleted(m)) return false
            return drop.code == 1007 || drop.code == 1008 || drop.code == 1003 ||
                "not found" in m || "not supported" in m || "unknown model" in m || "does not exist" in m
        }

        private fun closeReason(code: Int, message: String) = plainError(message, code)

        private fun quotaHit(code: Int?, message: String): Boolean {
            val m = message.lowercase()
            return code == 1011 && ("exhausted" in m || "credit" in m || "depleted" in m || "prepayment" in m || "quota" in m)
        }

        /**
         * 16/2.1: whether a dropped connection is resumed. Only with a resumable handle, and not after [MAX_RESUME_ATTEMPTS] tries in a row without a ready
         * connection, the free-tier limit, or a refused request (1007 invalid, 1008 policy, e.g. a bad key). Then: after the server's goAway warning, a broken
         * connection, or any close that is not a normal one (1000).
         */
        /** 16/5.1: the setup was refused (1007, invalid argument) before any connection got ready, and it carried vocabulary: try without. */
        fun dropVocabulary(drop: Drop, everReady: Boolean, hasVocabulary: Boolean): Boolean =
            hasVocabulary && !everReady && drop.code == 1007

        fun shouldResume(handle: String?, drop: Drop, goAway: Boolean, attempts: Int): Boolean = when {
            handle.isNullOrEmpty() -> false
            attempts >= MAX_RESUME_ATTEMPTS -> false
            quotaHit(drop.code, drop.message) || isCreditsDepleted(drop.message) -> false
            drop.code == 1007 || drop.code == 1008 -> false
            goAway || drop.failed != null -> true
            else -> drop.code != 1000
        }

        fun isPlaceholder(text: String) =
            PLACEHOLDER.containsMatchIn(text) || text.trim().lowercase().let { it.startsWith("no speech") || it == "silence" }

        /**
         * 15/2.2: when Gemini decides a turn is over. Speech starts only on a clear voice (LOW), and a turn ends only after a real silence: low sensitivity to the end of speech and
         * [SILENCE_MS] of quiet, so a pause to think in the middle of a long speech does not hand the turn to Jarvis (it used to be 900 ms).
         */
        fun activityDetection() = JsonObject(mapOf(
            "startOfSpeechSensitivity" to JsonPrimitive("START_SENSITIVITY_LOW"),
            "endOfSpeechSensitivity" to JsonPrimitive("END_SENSITIVITY_LOW"),
            "silenceDurationMs" to JsonPrimitive(SILENCE_MS),
        ))

        const val MODEL = "models/gemini-3.8-live"
        /** W21: primary live model first, followed by the documented GA Live fallback. */
        val VOICE_MODELS = listOf(MODEL, "models/gemini-live-1")
        const val VOICE = "Charon"
        private const val TAG = "Live"
        const val SILENCE_MS = 2000 // 15/2.2: a pause of two seconds, not a breath, ends a turn
        const val MAX_RESUME_ATTEMPTS = 3
        const val MAX_KEY_ROTATIONS = 5
        const val CUT_IN_WINDOW_MS = 3000L // 16/2.3: talked over this soon after it began, Jarvis came in too early
        private const val RESUME_BACKOFF_MS = 500L
        private const val EARLY_CHUNKS = 160 // about 10 s of 64 ms chunks
        private const val URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    }
}
