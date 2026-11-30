package com.kbhatiya999.jarvis.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Everything Jarvis knows and does, shared by the Android and iOS apps. One instance per app
 * process: call [setUp] once at startup with the platform, then use [shared]. Main thread only.
 */
class Jarvis private constructor(val platform: Platform) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val conversation = Conversation(platform)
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
    val tools = Tools(this)
    val active = ActiveMode(this)

    init { memory.resetLimitsOnce() }

    init {
        agent.onDecision = { conversation.addDecision(it) }
    }

    /** The Gemini API key, kept by the platform as a secret. */
    val apiKey = Watchable(platform.secrets.get("api_key")?.takeIf { it.isNotBlank() })

    /** The phone's own language (BCP-47), set by the platform: for logs and as a suggestion, not what Jarvis uses. */
    var languageCode: String = "en-IN"

    /** The languages the user speaks to Jarvis (default English (India), Hindi): what Gemini hears and speaks. */
    val languages = Languages(platform.store("jarvis_languages"))

    /** Called after a message from a contact arrives (e.g. active mode says it out loud). */
    var onMessageArrived: (() -> Unit)? = null

    fun saveApiKey(key: String) {
        val k = key.trim()
        platform.secrets.set("api_key", k)
        apiKey.value = k.ifBlank { null }
    }

    /** Persona, the user's contacts, memory, plus optional instructions for this session. */
    fun systemPrompt(extra: String? = null): String = buildString {
        append(Prompts.PERSONA)
        append("\n\n").append(Prompts.context(contacts.contacts.value, contacts.myName.value, languages.codes.value))
        // With memory on, "remind me at 6" goes to the graph through ask_jarvis, so the phone and Gemini share it; the local list is only the fallback.
        if (!memory.enabled) append("\n").append(Prompts.timedContext(agent.clock.nowForPrompt(), agent.timedReminders.describePending()))
        // With memory on the clock is still needed, to turn "for an hour" or "till 5" into the time go_quiet takes.
        else append("\nThe current local time is ").append(agent.clock.nowForPrompt()).append('.')
        memory.voiceContext()?.let {
            append("\n\nWHAT YOU KNOW FROM THE USER'S MEMORY ").append(it)
            append("\nAnswer questions about what is planned, due or recent from this at once. Anything that should change their memory or plans goes through ask_jarvis.")
        }
        if (memory.enabled) append("\nIf they want a long discussion, to go deeper, or say to take this to Gemini, call hand_to_gemini with the topic in their words, then follow its result: never say Gemini is open or that something is handed over before the result says so.")
        if (extra != null) append("\n\n").append(extra)
        val memory = conversation.memoryText()
        if (memory.isNotEmpty()) append("\n\n").append(Prompts.MEMORY_INTRO).append('\n').append(memory)
    }

    /** A new voice session with the current API key; call connect() on it. */
    fun createSession(
        systemPrompt: String,
        listener: LiveSession.Listener,
        speakOnly: Boolean = false,
        interruptible: Boolean = true,
    ) = LiveSession(this, apiKey.value ?: "", systemPrompt, listener, speakOnly, interruptible)

    /** Accepts a contact request: adds the contact and delivers its message. */
    fun acceptRequest(request: ContactRequest) {
        if (contacts.add(request.name, request.address) == null) inbox.receive(request.name, request.text)
    }

    companion object {
        private var instance: Jarvis? = null

        fun setUp(platform: Platform): Jarvis = instance ?: Jarvis(platform).also {
            instance = it
            // A platform that set up its own log (Android: file + logcat) keeps it; otherwise lines go to its log().
            if (JarvisLog.sink == null) JarvisLog.sink = LogSink { level, tag, message -> platform.log("${level.letter}/$tag: $message") }
        }

        val shared: Jarvis get() = instance ?: error("Jarvis.setUp(platform) first")
    }
}
