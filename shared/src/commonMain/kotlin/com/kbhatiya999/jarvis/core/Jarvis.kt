package com.kbhatiya999.jarvis.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Everything Jarvis knows and does, shared by the Android and iOS apps. One instance per app
 * process: call [setUp] once at startup with the platform, then use [shared]. Main thread only.
 */
class Jarvis private constructor(override val platform: Platform) : VoiceHost {
    override val memoryOn: Boolean get() = memory.enabled
    override val voiceTools: VoiceTools get() = tools
    override val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** 22/2.2: the chats, one thread each (a voice talk, a typed session, a friend, the Gemini app, background activity). */
    val chats = Chats(platform)

    /** The old standing reminders list: Android no longer shows, says or edits it. It stays only because the on-hold iPhone app still reads it; delete it when that app is revisited. */
    val reminders = Reminders(platform.store("jarvis_reminders"))
    val contacts = Contacts(platform.store("jarvis_contacts"))
    val identity: Identity by lazy { Identity.load(platform) }
    val inbox = Inbox(this)
    val relay = Relay(this)
    /** Jarvis waking itself at a time and acting (core/agent): timed reminders now, goals next. */
    val agent = com.kbhatiya999.jarvis.core.agent.Agent(platform, scope)

    /** The Gemini app talking through Jarvis (bridge/ in this repo). */
    val bridge = GeminiBridge(this)

    /** v3: the memory in Neo4j through the Jarvis skill, run here or handed to the Gemini app (docs/v3). */
    val memory = com.kbhatiya999.jarvis.core.memory.Memory(this)

    /** 134/1.1 Application-layer facade for screens (narrow per-area interfaces over [memory]; flaw A5). */
    val app: com.kbhatiya999.jarvis.core.app.AppFacade by lazy { com.kbhatiya999.jarvis.core.app.MemoryAppFacade(memory) }
    val tools = Tools(this)
    val active = ActiveMode(this)

    /** 15/3.1: set by the Android app: switches off, active and hyper mode for the voice model's `set_listen_mode`. Null where the platform cannot. */
    var listenModeHost: ListenModeHost? = null

    /** 16/3.2: where talks' microphone audio is kept (set by the Android app); null: none is kept. */
    override var talkAudio: TalkAudioStore? = null

    init { memory.resetLimitsOnce() }

    init {
        agent.onDecision = { chats.note(Message.DECISION, it) }
    }

    /** The Gemini API key, kept by the platform as a secret. */
    val apiKey = Watchable(platform.secrets.get("api_key")?.takeIf { it.isNotBlank() })

    /** The phone's own language (BCP-47), set by the platform: for logs and as a suggestion, not what Jarvis uses. */
    var languageCode: String = "en-IN"

    /** The languages the user speaks to Jarvis (default English (India), Hindi): what Gemini hears and speaks. */
    override val languages = Languages(platform.store("jarvis_languages"))

    /** Called after a message from a contact arrives (e.g. active mode says it out loud). */
    var onMessageArrived: (() -> Unit)? = null

    /** Plan 75 (#32): Called when the active persona plugin changes by voice or settings so the UI theme updates live. */
    var onPersonaPluginChanged: ((com.kbhatiya999.jarvis.core.persona.PersonaPlugin) -> Unit)? = null

    /** 145/40.139 Called when a live voice talk exhausts every usable Gemini key (posts notification + single spoken line). */
    var onLiveKeysExhausted: ((com.kbhatiya999.jarvis.domain.KeyErrorKind) -> Unit)? = null

    enum class LiveKeyState { READY, ALL_RESTING, MISSING }

    /** Ensures the active Gemini key for live talks is not currently resting; switches to the next non-resting saved key if needed. */
    fun ensureUsableLiveGeminiKey(): LiveKeyState {
        val now = platform.nowMillis()
        val settings = memory.settings
        val entries = settings.keyEntries(dev.freellm.Provider.GEMINI).filter { it.hasKey }
        if (entries.isEmpty()) {
            return if (!apiKey.value.isNullOrBlank()) LiveKeyState.READY else LiveKeyState.MISSING
        }
        val active = settings.activeKey(dev.freellm.Provider.GEMINI)
        if (active != null && active.hasKey && settings.keyRestUntil(dev.freellm.Provider.GEMINI, active.id, now) == 0L) {
            return LiveKeyState.READY
        }
        val next = entries.firstOrNull { settings.keyRestUntil(dev.freellm.Provider.GEMINI, it.id, now) == 0L }
        if (next != null) {
            settings.useKey(dev.freellm.Provider.GEMINI, next.id)
            JarvisLog.i("Live", "switched to non-resting Gemini key \"${next.label}\" before live talk")
            return LiveKeyState.READY
        }
        return LiveKeyState.ALL_RESTING
    }

    /** Rests the active Gemini key after a live failure and switches to the next untried non-resting key (never logging secrets). */
    fun rotateLiveGeminiKey(
        triedIds: MutableSet<String>,
        failedKind: com.kbhatiya999.jarvis.domain.KeyErrorKind,
    ): String? {
        val now = platform.nowMillis()
        val settings = memory.settings
        val p = dev.freellm.Provider.GEMINI
        val active = settings.activeKey(p)
        val failedGroup = active?.let { settings.keyGroup(p, it.id) }
        if (active != null) {
            triedIds += active.id
            val restMs = when (failedKind) {
                com.kbhatiya999.jarvis.domain.KeyErrorKind.CREDITS_DEPLETED -> LIVE_CREDITS_REST_MS
                com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY -> LIVE_REFUSED_REST_MS
                else -> LIVE_LIMIT_REST_MS
            }
            settings.restKey(p, active.id, now + restMs)
            if (failedKind == com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY) {
                settings.setKeyRefused(p, active.id, true)
            }
            val pingKind = when (failedKind) {
                com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY -> dev.freellm.PingKind.KEY
                else -> dev.freellm.PingKind.QUOTA
            }
            val note = when (failedKind) {
                com.kbhatiya999.jarvis.domain.KeyErrorKind.CREDITS_DEPLETED -> "Prepayment credits depleted"
                com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY -> "API key rejected"
                else -> "Live voice limit reached"
            }
            settings.noteKeyHealth(p, active.id, ok = false, note = note, kind = pingKind)
            JarvisLog.w("Live", "rested Gemini key \"${active.label}\" after ${failedKind.name.lowercase()}")
        }
        val entries = settings.keyEntries(p).filter { it.hasKey }
        val activeIdx = if (active != null) entries.indexOfFirst { it.id == active.id }.coerceAtLeast(0) else 0
        val ordered = entries.drop(activeIdx + 1) + entries.take(activeIdx)
        val next = ordered.firstOrNull { entry ->
            entry.id !in triedIds &&
                settings.keyRestUntil(p, entry.id, now) == 0L &&
                (failedKind == com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY || failedGroup == null || settings.keyGroup(p, entry.id) != failedGroup)
        } ?: return null
        val secret = settings.keyValue(p, next.id)?.takeIf { it.isNotBlank() } ?: return null
        triedIds += next.id
        settings.useKey(p, next.id)
        JarvisLog.i("Live", "rotated live Gemini key to \"${next.label}\"")
        return secret
    }

    fun saveApiKey(key: String) {
        val k = key.trim()
        platform.secrets.set("api_key", k)
        apiKey.value = k.ifBlank { null }
    }

    /** Persona, the user's contacts, memory, plus optional instructions for this session. */
    fun systemPrompt(extra: String? = null): String = buildString {
        append(Prompts.PERSONA)
        append("\n\n").append(Prompts.context(contacts.contacts.value, contacts.myName.value, languages.codes.value))
        // All reminders go through memory (:Want.next_nudge_at / PhoneChange) when memory is on.
        if (!memory.enabled) append("\nThe current local time is ").append(agent.clock.nowForPrompt()).append('.')
        else append("\nThe current local time is ").append(agent.clock.nowForPrompt()).append('.')
        if (memory.screenNow.isNotBlank()) append("\n\nTHEIR SCREEN ").append(memory.screenNow)
        append("\n\nCOACHING: decide and lead. Ask before anything destructive or outward. No \"Sir\" and no set commands. Match their English or Hinglish when talking; store clean English. Ask about speech you did not catch; never act on a guess. When they must pick, call offer_choices with at most three options and your recommendation.")
        memory.voiceContext()?.let {
            append("\n\nNOW BRIEF ").append(it)
        }
        // 16/2.3: a long talk is not a reason to hand over; the owner wants to stay in it.
        if (memory.enabled) {
            append("\nIf they say to take this to Gemini, or want something only Gemini can do (deep research, long documents), call hand_to_gemini with the topic in their words, then follow its result: never say Gemini is open or that something is handed over before the result says so. A long talk by itself is no reason to hand over: stay in it.")
            append("\nIf they ask you to make a note or save a question/topic for Gemini, call quick_capture (or consult_mind(kind=\"note\")) in that same turn—never claim you made a note or saved it for Gemini without calling a capture/note tool.")
        }
        if (extra != null) append("\n\n").append(extra)
        append("\n\n").append(Prompts.REPLY_CONTRACT)
        // 22/4.2: not the whole chat: the end of the typed thread this talk continues, or the titles of the last few chats.
        val earlier = chats.voiceContext()
        if (earlier.isNotEmpty()) append("\n\n").append(Prompts.MEMORY_INTRO).append('\n').append(earlier)
    }

    /** A new voice session with the current API key; call connect() on it. */
    fun createSession(
        systemPrompt: String,
        listener: LiveSession.Listener,
        speakOnly: Boolean = false,
        interruptible: Boolean = true,
        toolsOverride: VoiceTools? = null,
        followMemory: Boolean = true,
    ): LiveSession {
        ensureUsableLiveGeminiKey()
        val triedKeyIds = mutableSetOf<String>()
        memory.settings.activeKey(dev.freellm.Provider.GEMINI)?.id?.let { triedKeyIds += it }
        return LiveSession(this, apiKey.value ?: "", systemPrompt, listener, speakOnly, interruptible, toolsOverride = toolsOverride).also { s ->
            s.onRotateKey = { failedKind, _ -> rotateLiveGeminiKey(triedKeyIds, failedKind) }
            s.onAllKeysExhausted = { kind -> onLiveKeysExhausted?.invoke(kind) }
            if (followMemory) {
                // 15/2.3: words said when a talk is cut (no turn end) are kept as said, whatever the voice model made of them.
                s.onSpeechKept = { words -> memory.keepSaid(words) }
                // 16/3.1: the whole talk goes into the inbox as one Capture when it ends.
                s.onTalkEnded = { talk ->
                    // 145/30.1 every talk is kept, questions too
                    val taken = memory.captureTalk(talk)
                    chats.voiceClosed(talk)
                    // 22/3.6: a talk captured or queued has its words in the inbox, under the id it has as a Capture: its thread may be pruned.
                    if (taken && talk.turns.any { it.user.isNotBlank() }) chats.captured(talk.id, talk.captureId ?: talk.id)
                }
                s.onTurnLogged = { talk -> memory.followTalk(talk) }
                memory.talkStarted() // 16/4.7
                // 16/5.1: the owner's names as the transcription's vocabulary; a model that refuses them is remembered and not sent them again.
                val people = (listOf(contacts.myName.value) + contacts.contacts.value.map { it.name }).filter { it.isNotBlank() }
                s.vocabulary = memory.vocabulary(people, LiveSession.MODEL)
                s.talk.names = memory.knownNames(people) // 16/5.3
                s.onVocabularyRefused = { why -> memory.settings.vocabularyRefusedBy = LiveSession.MODEL; JarvisLog.w("Jarvis", "the live model refused the vocabulary: $why") }
            } else {
                // 145/40.139 Coach reminder talks suppress background memory follow/whisper/sweep so unrelated questions or duplicate changes never intrude.
                s.talk.whisper = null
                s.onTalkEnded = { talk -> chats.voiceClosed(talk) }
            }
            chats.openVoice(s.talk) // 22/3.1: the talk's own thread; its origin is the talk's `where` once the first line is kept
        }
    }

    /** Accepts a contact request: adds the contact and delivers its message. */
    fun acceptRequest(request: ContactRequest) {
        if (contacts.add(request.name, request.address) == null) inbox.receive(request.name, request.text)
    }

    companion object {
        private const val LIVE_LIMIT_REST_MS = 15 * 60_000L
        private const val LIVE_CREDITS_REST_MS = 6 * 3_600_000L
        private const val LIVE_REFUSED_REST_MS = 24 * 3_600_000L
        private var instance: Jarvis? = null

        fun setUp(platform: Platform): Jarvis = instance ?: Jarvis(platform).also {
            instance = it
            // A platform that set up its own log (Android: file + logcat) keeps it; otherwise lines go to its log().
            if (JarvisLog.sink == null) JarvisLog.sink = LogSink { level, tag, message -> platform.log("${level.letter}/$tag: $message") }
        }

        /** 22/6.1, tests only: a new Jarvis on [platform] that is not the shared one, so a test starts with no chats and no settings of another test's. */
        internal fun fresh(platform: Platform): Jarvis = Jarvis(platform)

        val shared: Jarvis get() = instance ?: error("Jarvis.setUp(platform) first")
    }
}
