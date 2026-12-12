package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.ThreadIds
import com.kbhatiya999.jarvis.core.ThreadKind
import com.kbhatiya999.jarvis.core.agent.UtcClock
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.kbhatiya999.jarvis.core.Screens
import com.kbhatiya999.jarvis.core.ScreenRequest
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.core.memory.local.JournalReader
import com.kbhatiya999.jarvis.core.memory.local.JournalStore
import com.kbhatiya999.jarvis.core.memory.local.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import dev.freellm.Account
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.FreeRouter
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.Connection
import dev.freellm.LlmEvent
import dev.freellm.LlmExhausted
import dev.freellm.LlmRequest
import dev.freellm.RunPolicy
import dev.freellm.RunState
import dev.freellm.FreeLlm
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.ToolCall

/** What happened to one request. */
sealed interface Answer {
    /** The skill ran here; [text] is its reply. */
    data class Replied(val text: String, val wrote: Boolean) : Answer

    /** The prompt is on the clipboard and Gemini was opened (or offered): a spoken request or an alarm, where nobody is looking at the chat. */
    data class HandedOff(val note: String) : Answer

    /** The chat now shows a card with this prompt and a button that copies it and opens Gemini. Nothing was copied yet. */
    data class HandOffCard(val prompt: String) : Answer

    /** The request does not use memory (or memory is unavailable): the caller answers it as before, without memory. */
    data class UseVoice(val reason: String) : Answer

    /** Queued; it will run when the app next opens. */
    data class Deferred(val reason: String) : Answer

    data class Failed(val message: String) : Answer

    /** 16/6.3: it needs Gemini and goes there with its talk when the talk ends ([TalkHandOff]); nothing was copied yet. */
    data class WithTalk(val why: String) : Answer
}

/**
 * The memory feature of v3 (docs/v3/03-android-thin-client.md): routes each request that might need memory (run the Jarvis skill
 * here on a model, hand it to the Gemini app, answer from voice only, or wait) and runs it. Main thread only, like the rest of
 * [Jarvis]. Every routing choice is written to the chat as a decision line with its reason (Charter H1).
 */
class Memory internal constructor(
    private val jarvis: Jarvis,
    graphOverride: GraphStore? = null,
    private val chatOverride: ChatClient? = null,
) {
    val settings = MemorySettings(jarvis.platform, { jarvis.apiKey.value }) { jarvis.saveApiKey(it) }.also { it.lockPowerOnce() }

    /** The phone's own writes that could not reach the graph yet (raw words, outcomes, sensed State, digests). */
    val queue = com.kbhatiya999.jarvis.core.memory.local.WriteQueue(jarvis.platform)

    private val copyStore = com.kbhatiya999.jarvis.core.memory.local.PhoneCopyStore(jarvis.platform)

    /** 21/3.1 What the phone changed and Gemini has not applied yet: the phone's own change log. Never written to real records; sent to Gemini as `PhoneChange` nodes (21/4.1). */
    val changes = com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog(jarvis.platform)

    /** 21/2.1 The base of the phone's copy: what the real records said at the last read, replaced whole by every read (graph-owned; the phone never edits it). Null until the first read. */
    private var base: com.kbhatiya999.jarvis.core.memory.local.PhoneCopy? = copyStore.load()
    private var baseSet: com.kbhatiya999.jarvis.core.memory.local.WorkingSet? = base?.toWorkingSet()

    /** 21/3.2 Which entries the real records changed after the entry was made (conflicts) and which items are gone (orphans), as of the last view. */
    class CopyReport(val conflicts: Set<String> = emptySet(), val orphans: Set<String> = emptySet())
    val copyReport = com.kbhatiya999.jarvis.core.Watchable(CopyReport())

    /**
     * 21/2.2 What Jarvis already knows, as the phone sees it: the base with the change log laid over it ([com.kbhatiya999.jarvis.core.memory.local.Overlay]). Today, the wake planner, the model's
     * prompts, the word index and the voice context all read this, so they see what the phone changed at once and a read of the real records cannot lose it. Null until first read. Screens watch it.
     */
    val workingSet = com.kbhatiya999.jarvis.core.Watchable(baseSet?.let { com.kbhatiya999.jarvis.core.memory.local.Overlay.view(it, changes.all(), jarvis.platform.nowMillis()) })

    private val journalStore = JournalStore(jarvis.platform)

    /** The journal as the Journal screen shows it (09/2.1): what was last read from the graph, the entries still waiting in the outbox first. A copy for the screen; the graph holds the truth. */
    /** 10/6.1: a message the model read as a journal entry waits here, unwritten, until the person says Private, Normal or Not a journal. Survives a restart. */
    val journalAsk = com.kbhatiya999.jarvis.core.Watchable<JournalAsk?>(loadJournalAsk())
    val journalEntries = com.kbhatiya999.jarvis.core.Watchable(JournalReader.merge(journalStore.entries(connectionKey()), queue.items()))
    private var journalReadAt = journalStore.readAt()

    /** Called after the working set was read again (the wake-ups re-plan from it). */
    var onWorkingSet: ((com.kbhatiya999.jarvis.core.memory.local.WorkingSet) -> Unit)? = null

    /** True in the run that reset the limits of an install that already had settings (12/2.2): the Jarvis page says so until it is dismissed. */
    val limitsWereReset = com.kbhatiya999.jarvis.core.Watchable(false)

    /** 30/5.1 True when this start turned quiet nights and the evening wrap on for an install that had them off (once): the screen says so. */
    val rhythmWasTurnedOn = com.kbhatiya999.jarvis.core.Watchable(false)

    init {
        // Jarvis's own wake-ups are one feature of the agent: an exact alarm, re-armed after a reboot, handled once.
        jarvis.agent.register(WakeFeature(this))
        jarvis.agent.onProactiveDelivered = { onProactiveDelivered(it) }
        jarvis.agent.onProactiveUndelivered = { undelivered(it) }
        jarvis.agent.timedReminders.onSaid = { r -> recordTimerSaid(r.aboutId, r.text, r.at, r.id) }
        onWorkingSet = { planNextWake() }
    }

    /** 12/2.2: once per install every speaking limit goes to none (also on a fresh install, where it only marks it done). Called by [Jarvis] once active mode exists. */
    internal fun resetLimitsOnce() {
        val hadSettings = jarvis.active.hasSettings
        if (jarvis.active.resetLimitsOnce() && hadSettings) limitsWereReset.value = true
        settings.resetLimitsOnce()
        // 30/5.1 then the day's rhythm: quiet nights and the evening wrap on (once; later choices stay)
        if (jarvis.active.resetRhythmOnce() && hadSettings) rhythmWasTurnedOn.value = true
    }


    /** Every item of memory by title, kept on the phone for the word search (never the vault). Screens watch it. */
    val catalogue = com.kbhatiya999.jarvis.core.Watchable(com.kbhatiya999.jarvis.core.memory.local.Catalogue.load(jarvis.platform))

    /** 31/3.1 The horizon of the plan-ahead engine: every active routine with its schedule, the pending steps and the appointments of the next 14 days (one read, kept in a file). Screens watch it. */
    val horizon = com.kbhatiya999.jarvis.core.Watchable(com.kbhatiya999.jarvis.core.memory.local.Horizon.load(jarvis.platform))

    private val http = HttpClient {
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            // The socket timeout must be set too: left alone the engine's default (about 10 s) cuts a model's answer off.
            requestTimeoutMillis = 120_000
            socketTimeoutMillis = 120_000
        }
    }

    /** Signing in to Aura's MCP server (OAuth). */
    val oauth = McpOAuth(http, jarvis.platform)
    private val mcpGraph = McpGraph(http, { settings.mcpUrl }, oauth)
    private val apiGraph = Neo4jClient(http) { settings.connection() }

    /**
     * Whichever way the user chose to reach the database, read each time so a change of mode applies at once. 16/3.4: without the wall; only the
     * owner's own actions in Settings (set up, back up, export, erase, convert) use it.
     */
    private val rawGraph: GraphStore = graphOverride ?: object : GraphStore {
        override suspend fun run(statement: String, params: JsonObject, write: Boolean) =
            (if (settings.connectionMode == ConnectionMode.OAUTH) mcpGraph else apiGraph).run(statement, params, write)
    }

    /** 16/3.4: the graph every feature uses: behind the inbox wall it refuses any write but a Capture ([WalledGraph]). */
    private val graph: GraphStore = WalledGraph(rawGraph) { settings.inboxWall }

    /** 16/3.4: reading memory, for the mind (16/4.7). */
    val reader: MemoryReader = GraphReader(graph)

    /** 16/3.4: the app's one write, a Capture into the inbox. */
    val captures: CaptureWriter = InboxWriter(graph, queue)
    // Every call to a model leaves a record (time, answered or why not): the ranking follows what was seen.
    /** The last model calls with their whole prompts and sizes, to read what filled a request (Settings, Help, Model calls). */
    val callLog = CallLog(jarvis.platform)
    /**
     * 25/6.7 Every call to a model goes through the `freellm` library ([FreeLlm], held by the kit): it reaches the providers with the app's HTTP client and the key in use, leases, counts and learns
     * from each call, and picks, retries and fails over; this class gives it what the app knows (the settings) and words what it tells back. The app's own layer around each call is [RecordingChat]
     * (the call log and the outcomes the settings keep, which rest a model that fails).
     */
    val freeTiers: FreeTierKit = FreeTierKit(
        settings, { jarvis.platform.nowMillis() }, { jarvis.agent.clock.describe(it) },
        connection = Connection(http, "Jarvis") { settings.key(it) }, fake = chatOverride,
        decorate = { inner ->
            RecordingChat(
                inner, { jarvis.platform.nowMillis() }, callLog,
                onLimit = { ref, d -> if (ref.isFreeLimited) settings.noteFreeLimit(jarvis.platform.nowMillis(), d) },
                route = { freeTiers.routeLine(it) },
            ) { ref, o -> settings.noteModelOutcome(ref, o) }
        },
    )
    private val chat: ChatClient = freeTiers.chat
    private val runtime = SkillRuntime(chat, graph).also { r ->
        r.searchHere = { words, privateAllowed -> searchText(words, privateAllowed) }
        r.fastReads = reader // 16/4.7
        r.limitOf = { tokenLimit(it) } // 19/4.1
        r.defaultZone = { jarvis.agent.clock.zoneName() }
    }

    /** 19/4.1 What one request to a model may come to, in tokens; null for no limit. 20/3.1: the room left in its allowance now ([FreeTierKit.tokenLimit]); [TokenBudget.limit] for a model with no limits known. */
    internal var tokenLimit: (ModelRef) -> Int? = { freeTiers.tokenLimit(it) }

    /** Set by the platform: the clipboard and the Gemini app. Null on iOS (on hold). */
    var handOffHost: HandOffHost? = null

    /** 42/1.3 Optional hook invoked right before auto-launching Gemini from a voice session to release mic/audio focus cleanly. */
    var onPrepareGeminiLaunch: (() -> Unit)? = null

    /** Set by the screen that is showing: asks the user before a destructive statement. Without it such statements are refused. */
    var confirmer: (suspend (String) -> Boolean)? = null

    /** The feature is on: the phone has a Neo4j login, or hand-off to Gemini is wanted. */
    val enabled get() = settings.enabled

    /** 16/3.3: the inbox wall is up: the app only adds Captures; only Gemini writes memory. */
    val wall get() = settings.inboxWall

    private var graphDownAt = 0L
    private val now get() = jarvis.platform.nowMillis()
    private fun quotaHit() = now < settings.geminiQuotaUntil

    /** The providers a Local run may use now: with the toggle off only Gemini, and not while its free limit is used up. */
    private fun usableProviders(): Set<Provider> =
        // 16/4.1: behind the wall the free pool's providers (Gemini, then Groq) are usable without "Run everything on this phone".
        (if (wall) settings.keys.intersect(ModelPool.PROVIDERS) else if (settings.powerful) settings.keys else settings.keys.intersect(setOf(Provider.GEMINI)))
            .let { if (quotaHit()) it - Provider.GEMINI else it }.toSet()

    /**
     * 16/4.1 + 20/4.1: the models of [role] that can be used now, best first: [FreeRouter] over the free-tier catalogue (grade, then room, then recent answers). [needsTools]: the request offers
     * tools; [estimate]: its size when known. When none can serve, one line per model says why (20/4.4).
     */
    fun poolOrder(role: ModelPool.Role, estimate: Int = FreeRouter.DEFAULT_ESTIMATE, needsTools: Boolean = true, background: Boolean = false): List<ModelRef> {
        if (role == ModelPool.Role.VOICE) return ModelPool.order(role) { ModelPool.blocked(it, now, settings.keys, emptySet(), { 0L }, { 0L }) }
        val plan = freeTiers.llm.plan(LlmRequest(duty = role.duty(), needsTools = needsTools, estimate = estimate, background = background))
        if (plan.models.isEmpty()) for (line in plan.why()) JarvisLog.i("Memory", "no ${role.name.lowercase()} model can serve: $line")
        return plan.models
    }

    /** 16/4.1 + 20/4.4: why [ref] cannot be used now, or null. */
    fun poolBlocked(ref: ModelRef): String? = freeTiers.llm.whyNot(ref)

    private fun input(source: Source, taskClass: TaskClass) = RouteInput(
        source = source,
        needsMemory = true,
        taskClass = taskClass,
        // 16/4.1: behind the wall a Groq key counts like "Run everything on this phone": the pool fails over to Groq instead of handing off.
        toggle = settings.powerful || (wall && Provider.GROQ in settings.keys),
        keys = settings.keys,
        neo4jConfigured = settings.neo4jConfigured,
        neo4jReachable = now - graphDownAt > GRAPH_RETRY_MS,
        geminiQuotaHit = quotaHit(),
        // Ticked models in the order to try: ranked (automatic), or the lists' order (by hand, where the one that last worked leads only after a failure).
        chosen = TaskClass.entries.associateWith { c ->
            // 16/4.1: behind the wall the pool's fixed order, not the ticked lists.
            if (wall) return@associateWith poolOrder(if (source == Source.WAKE) ModelPool.Role.LIGHT else ModelPool.Role.MIND, background = source == Source.WAKE)
            val ticked = settings.chosen(c)
            if (ticked.isEmpty()) emptyList() else if (settings.autoRanking) settings.ranked(c, now, background = source == Source.WAKE).map { it.ref } else ticked
        },
    )

    /** What the router would do now for a request from [source] (quick side first): for tests and the settings screen's "what would happen". */
    fun routeFor(source: Source, taskClass: TaskClass = TaskClass.LIGHT): Route = Router.route(input(source, taskClass))

    /**
     * Typed text from the chat. Runs it and, when memory handled it, returns the answer; for [Answer.UseVoice] the caller sends the text to the
     * voice session as before. Never throws.
     */
    fun askAsync(text: String, threadId: String? = null, done: (Answer) -> Unit) {
        askJob = jarvis.scope.launch {
            done(try {
                ask(text, Source.TEXT, threadId = threadId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "ask failed", e)
                Answer.Failed(e.message ?: e::class.simpleName ?: "error")
            } finally {
                working.value = null
            })
        }
    }

    /** What the request in progress is doing right now (null when none): the chat header shows it. */
    val working = com.kbhatiya999.jarvis.core.Watchable<String?>(null)
    private var askJob: kotlinx.coroutines.Job? = null

    /** Where work that outlives a request runs (a deep answer promised by voice, a wake). Tests replace it with one that runs at once. */
    internal var scope: kotlinx.coroutines.CoroutineScope = jarvis.scope

    /** One skill run at a time: a wake never runs alongside a typed or spoken request (they would plan over each other). */
    internal val runLock = Mutex()

    /** Stops the request in progress. Whatever a tool call already wrote stays (the chat shows each one as "saved"). */
    fun cancelAsk() {
        askJob?.cancel()
        askJob = null
        working.value = null
        jarvis.chats.note(Message.ROUTE, "stopped by you · anything a tool call above shows as saved stays saved")
    }

    /** A line in the chat about what is happening (a failure, a tool call), also in the log. */
    private fun trace(line: String) {
        JarvisLog.i("Memory", line.take(200))
        jarvis.chats.note(Message.ROUTE, line)
    }

    /**
     * A request in plain words. No classifier: the quick side (a ticked light model) runs it with the skill's contract and decides itself whether it
     * needs the deep side. If it does, the deep side runs it: a ticked heavy model on this phone when "Run everything on this phone" is on, else the
     * Gemini app. A spoken request never waits for the deep side: Jarvis says it will come back, and the answer arrives later.
     */
    suspend fun ask(request: String, source: Source, voice: VoiceAsk? = null, threadId: String? = voice?.talk?.id): Answer =
        // 22/3.3: the request knows its thread (the chat it was typed in, the talk it was said in) for as long as it runs: what it notes (a caption, a decision, a hand-off card) and its reply go there.
        runLock.withLock {
            voiceAsk = voice
            val before = jarvis.chats.runThread
            if (threadId != null) jarvis.chats.runThread = threadId
            try { askNow(request, source) } finally { voiceAsk = null; jarvis.chats.runThread = before }
        }.also { scheduleTalkRecord() }

    /** 16/6.3: a voice talk's question being asked: its talk and the owner's own words (the request itself carries more framing). */
    class VoiceAsk(val talk: com.kbhatiya999.jarvis.core.Talk, val words: String)

    /** The voice question [ask] is running now (under [runLock]), so a hand-off can go with its talk instead. */
    private var voiceAsk: VoiceAsk? = null

    private suspend fun askNow(request: String, source: Source): Answer {
        val text = request.trim()
        if (text.isEmpty()) return Answer.UseVoice("empty request")
        com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.matchSwitchCommand(text, settings.personaPluginPacks())?.let { matched ->
            settings.activePersonaPluginId = matched.id
            jarvis.onPersonaPluginChanged?.invoke(matched)
            val reply = com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.activationConfirmation(matched)
            if (source == Source.TEXT || source == Source.NOTIFICATION) {
                jarvis.chats.add(jarvis.chats.current(), Message.JARVIS, reply)
                jarvis.chats.markSaidDigested(jarvis.chats.runThread ?: jarvis.chats.current(), text)
            }
            jarvis.chats.note(Message.ROUTE, "persona · switched to ${matched.displayName} on-device (no capture queued)")
            return Answer.Replied(reply, wrote = false)
        }
        working.value = "Reading your request…"
        // Offload first: the phone talks, reminds and keeps track; the work goes to Gemini unless the person said "you handle it yourself".
        // 16/3.3: behind the wall the edit lane (which writes) is off; the skill answers read-only, and a typed request (the chat, a Today action, a
        // notification reply) goes into the inbox as a Capture with its answer. A spoken one is already in its talk's Capture.
        if (wall) {
            // 21/3.4 the edit lane runs again behind the wall (when "Offload to Gemini first" says so): its changes are entries in the phone's change log, never writes.
            val before = changes.all().map { it.id }.toSet()
            val answer = if (Offload.applies(settings.offloadFirst, source, handOffHost != null)) editFirst(text, source) else askOnPhone(text, source)
            if (source == Source.TEXT || source == Source.NOTIFICATION) {
                // 22/3.6: a typed exchange is not a Capture of its own: its thread is one Capture, written once the chat has been quiet ([captureTypedThreads]).
                val made = changes.all().filter { it.id !in before }.map { it.id }
                val tid = jarvis.chats.runThread
                if (tid != null && made.isNotEmpty()) typedMade.getOrPut(tid) { mutableListOf() } += made
                // 67/2: Skip queueing :Capture / changesReady on read-only EditPlan Q&A turns with empty typedMade.
                if (made.isNotEmpty() || answer !is Answer.Replied) scheduleTypedCapture()
            }
            return answer
        }
        if (Offload.applies(settings.offloadFirst, source, handOffHost != null)) return editFirst(text, source)
        return askOnPhone(text, source)
    }

    /** 22/3.6: the PhoneChange ids a typed thread's exchanges made, kept for the note of its Capture. */
    private val typedMade = HashMap<String, MutableList<String>>()
    private var typedJob: kotlinx.coroutines.Job? = null

    /** After a typed exchange behind the wall: once nothing was said for [Talks.IDLE_MS] the chat's lines are captured (a newer line moves it later). */
    private fun scheduleTypedCapture() {
        typedJob?.cancel()
        typedJob = launchQuietly {
            kotlinx.coroutines.delay(Talks.IDLE_MS + 1_000L)
            captureTypedThreads()
        }
    }

    /**
     * 22/3.6: behind the wall every typed thread is ONE Capture (not one per request): its lines memory has not had (the thread's undigested lines), once the thread has been quiet for [Talks.IDLE_MS], or at
     * once with [force] (a hand-off). The Capture's id is the thread's id (`captureId`); lines added after it was written go in a later one, `<thread>-<time of its last line>`. The lines are marked had and
     * the thread is marked captured when it is queued, so a restart does not write it twice; a thread the phone was closed on is picked up when the app opens.
     */
    internal fun captureTypedThreads(force: Boolean = false) {
        if (!wall || !enabled || !settings.neo4jConfigured || !settings.graphReady) return
        val chats = jarvis.chats
        for (t in chats.ofKind(ThreadKind.TYPED)) {
            if (!force && now - t.lastAt < Talks.IDLE_MS) continue
            val lines = chats.undigested(t.id)
            if (lines.none { it.fromUser }) continue
            val id = if (t.captureId == null) t.id else "${t.id}-${lines.last().time}"
            val talk = com.kbhatiya999.jarvis.core.Talk(lines.first().time).apply {
                where = "chat (typed)"
                captureId = id
                var user = StringBuilder(); var jarvisSaid = StringBuilder(); var at = lines.first().time
                fun flush() { if (user.isNotEmpty() || jarvisSaid.isNotEmpty()) endTurn(at, user.toString(), jarvisSaid.toString()); user = StringBuilder(); jarvisSaid = StringBuilder() }
                for (m in lines) {
                    if (m.fromUser) { if (jarvisSaid.isNotEmpty()) flush(); if (user.isEmpty()) at = m.time else user.append('\n'); user.append(m.text) }
                    else { if (jarvisSaid.isNotEmpty()) jarvisSaid.append('\n'); jarvisSaid.append(m.text) }
                }
                flush()
                typedMade.remove(t.id)?.takeIf { it.isNotEmpty() }?.let { notes = "Changes this chat made on the phone (PhoneChange ids, applied by you from the change log): ${it.joinToString(", ")}" }
            }
            if (captureTalk(talk)) {
                chats.markDigested(t.id, lines.map { it.uid }.toSet())
                chats.captured(t.id, id)
            }
        }
    }

    /** The quick side on the phone: reads the graph with the skill (14/2.4: the planned list is not the truth), and escalates to the deep side when it is big. */
    private suspend fun askOnPhone(text: String, source: Source): Answer {
        val eventId = capture(text, source)
        return when (val quick = attempt(text, source, TaskClass.LIGHT, RunKind.QUICK, eventId = eventId)) {
            is Attempt.Done -> quick.answer
            is Attempt.Escalated -> escalate(text, source, quick.reason, quick.saved, eventId)
        }
    }

    /**
     * Writes the user's own words as a raw Event before any model runs (`by: 'phone'`), so what was said is never lost and the model files FROM
     * it. Returns its id when it landed now; when the graph cannot be reached the write waits in [queue] and the run gets no id. A spoken request
     * captures what the person said (the voice transcript), not the voice model's rewording.
     */
    private suspend fun capture(text: String, source: Source, idWhenQueued: Boolean = false, verbatim: Boolean = false): String? {
        if (source == Source.WAKE || !settings.neo4jConfigured || !settings.graphReady) return null
        // 16/3.3: behind the wall the user's words reach memory only through a Capture (the talk's, or the chat's).
        if (wall) return null
        val words = if (source == Source.VOICE && !verbatim) recentUserWords() ?: text else text
        // Memory has had these words now (or will, from the queue): a conversation digest does not need them again.
        jarvis.chats.markSaidDigested(jarvis.chats.runThread ?: jarvis.chats.voiceThread() ?: jarvis.chats.peekTyped(), words)
        val w = com.kbhatiya999.jarvis.core.memory.local.SaidWords.said(
            com.kbhatiya999.jarvis.core.memory.local.SaidWords.newId(), words, now, source.name.lowercase(),
        )
        return try {
            if (graph.run(w.statement, w.params, write = true).rows.isNotEmpty()) w.id else { queue.add(w); w.id.takeIf { idWhenQueued } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GraphException) {
            if (e.unreachable) graphDownAt = now
            queue.add(w)
            w.id.takeIf { idWhenQueued }
        }
    }

    /**
     * 16/3.1: a talk ended: it goes into the inbox as one `:Capture` ([Inbox]), straight to the graph or into the queue when the graph cannot be
     * reached. A talk where the user said nothing is not captured. Not when the memory feature is off or the graph is not set up.
     */
    fun captureTalk(talk: com.kbhatiya999.jarvis.core.Talk): Boolean {
        if (!enabled || !settings.neo4jConfigured || !settings.graphReady) return false
        if (talk.rantDispatched) return true
        if (com.kbhatiya999.jarvis.core.LockMediaGuard.shouldSuppressCapture(talk)) {
            JarvisLog.i("Memory", "lock-screen media capture suppressed (${talk.id}, ${talk.turns.size} turn(s))")
            return false
        }
        if (com.kbhatiya999.jarvis.core.CaptureHygiene.isFillerUserSpeech(talk)) {
            JarvisLog.i("Memory", "filler capture suppressed (${talk.id}, ${talk.turns.size} turn(s))")
            return false
        }
        val said = talk.turns.any { it.user.isNotBlank() } || talk.rantSegments.isNotEmpty()
        if (!said && !talk.rantUsed && !talk.rantActive) return false
        if (!said && talk.heardSeconds < com.kbhatiya999.jarvis.core.SpeechHold.HEARD_KEEP_SECONDS) return false // 16/2.5: heard speech with no transcript is still captured
        val endedAt = now
        scope.launch {
            // 16/4.3: behind the wall the mind's notes and list catch up with the end of the talk first, so the Capture has them.
            if (wall && said) { followTalkNow(talk, force = true); sweepTalk(talk) }
            val c = Inbox.of(talk, endedAt) ?: return@launch
            val added = captures.add(c)
            JarvisLog.i("Memory", "talk captured into the inbox (${c.transcript.length} characters, ${talk.turns.size} turns): ${added.name.lowercase()}")
            // 16/6.3: a talk with a question for Gemini goes there now, with its notes; otherwise it waits as "N changes ready" (16/6.2).
            if (wall && talk.forGemini.isNotEmpty()) handOffTalk(c, talk)
            else if (wall) changesReady(ChangesReady.of(c, Questions.mark(talk.proposals), endedAt))
        }
        return true
    }

    /**
     * 16/6.2: a talk was captured (written, or queued to be written): it joins the talks waiting for Gemini, and the phone says how many changes
     * wait, in a notification (a tap hands off: [handOffReady]) and as a line in the chat. Not when the setting is off.
     */
    internal fun changesReady(r: ChangesReady.Ready) {
        settings.addChangesReady(r)
        if (!settings.changesReadyNotice) return
        val list = settings.changesReady()
        val phone = changes.all().count { it.waiting && it.transport == Transport.PHONE_CHANGE }
        val title = ChangesReady.title(list, phone)
        jarvis.chats.note(Message.ROUTE, "$title for Gemini · ${ChangesReady.text(list, phone).substringBefore(". Tap")}")
        // 30/4.3 no notification per talk any more: the chat line and the list above are kept, the Waiting for Gemini card on Today shows the total and the sort time posts at most one notification a day ([dailyNotice]).
    }

    /**
     * 16/6.2: the "N changes ready" tap (the app is in front): the existing hand-off, to the Gemini app or the web as the Gemini switch says, with
     * Gemini asked to file the waiting talks ([ChangesReady.prompt]). The list is cleared once copied; Gemini finds any waiting Capture itself, so
     * nothing is lost if the prompt is not sent. Returns one line to tell the person.
     */
    fun handOffReady(interactive: Boolean = true, target: GeminiTarget = GeminiTarget.DEFAULT): String {
        val host = handOffHost ?: return "This device cannot open Gemini."
        val list = settings.changesReady()
        if (list.isEmpty()) { host.clearChangesReady(); return "Nothing from your talks is waiting for Gemini." }
        handOffStarted() // 30/4.3
        val prompt = ChangesReady.prompt(list, jarvis.agent.clock.nowForPrompt())
        val note = host.handOff(prompt, interactive, target)
        settings.addHandedOverReady(list)
        settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(prompt), now))
        settings.clearChangesReady()
        host.clearChangesReady()
        jarvis.chats.note(Message.ROUTE, "copied for Gemini · ${ChangesReady.title(list)} · file them there; I will look at memory when you are back")
        scheduleFollowUp()
        return note
    }

    /**
     * 15/2.3: a voice talk was cut while the person was speaking (a timer, the network, the phone), so the words of that turn never reached a model or memory. They are written as
     * said, exactly, like any spoken request (the graph, or the queue when it cannot be reached). Not when the memory feature is off.
     */
    fun keepSaid(words: String) {
        val said = words.trim()
        // 16/3.3: the talk's Capture keeps the words of a cut turn (16/3.1).
        if (said.isEmpty() || !enabled || wall) return
        jarvis.scope.launch {
            try {
                capture(said, Source.VOICE, verbatim = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "could not keep the words of a cut talk: ${e.message}")
            }
        }
    }

    /** Which database the phone reads now: a working set read from another one is stale. */
    private fun connectionKey() = if (settings.connectionMode == ConnectionMode.OAUTH) "mcp:" + settings.mcpUrl else "api:" + settings.neo4jUrl + "/" + settings.neo4jDatabase

    /** The working set (the view: the base and the phone's changes), if it was read from the database the phone uses now. */
    fun currentWorkingSet(): com.kbhatiya999.jarvis.core.memory.local.WorkingSet? = workingSet.value?.takeIf { it.connection == connectionKey() }

    /** 21/2.2 The view again, after the base was replaced or the log changed. Nothing without a base (a test that set the view by hand keeps it). */
    internal fun recomputeView() {
        val b = baseSet ?: return
        val r = com.kbhatiya999.jarvis.core.memory.local.Overlay.apply(b, changes.all(), now, catalogueItems(), jarvis.agent.clock::localDate)
        // 30/4.4 steps nobody raised in time lapse on the phone's copy and are shown nowhere; a hard deadline's step stays and goes to the climb (30/4.2)
        val (view, reduced) = PlanReducer.apply(r.view, now)
        lapsedHard = reduced.forClimb
        val fresh = reduced.lapsed.filter { lapseKey(it) !in settings.lapsedSeen() }
        if (fresh.isNotEmpty()) {
            settings.addLapsedSeen(fresh.map(::lapseKey))
            // 40/4.2 a planned step that passed without being done is one push back for its item (the BuJo migration)
            if (settings.neglectStart > 0) settings.saveNeglect(fresh.fold(settings.neglect()) { acc, l -> acc.postponed(l.aboutId, b.intentions.firstOrNull { it.aboutId == l.aboutId }?.about.orEmpty(), now, b.intentions.firstOrNull { it.aboutId == l.aboutId }?.visibility ?: "normal") }.prune(now))
            JarvisLog.i("Plan", "${fresh.size} step(s) lapsed on the phone's copy")
        }
        // 30/7.3 each lapsed step is told to Gemini once, as a `lapsed` change, but only when the skill that wrote the graph can apply it (the handshake says so)
        if (wall && Contract.supports(b.handshake, Contract.F_LAPSED)) {
            val sent = settings.lapsedSent()
            val toSend = Spoke.lapsedToSend(reduced.lapsed, settings.ledger(), sent, ::lapseKey)
            if (toSend.isNotEmpty()) { settings.addLapsedSent(toSend.map(::lapseKey)); lapseSink.lapsed(toSend) }
        }
        if (settings.skillPendingVerify && (b.handshake?.skillVersion ?: 0) >= Contract.EXPECTED_SKILL_VERSION) {
            settings.skillPendingVerify = false
        }
        workingSet.value = view
        copyReport.value = CopyReport(r.conflicts, r.orphans)
    }

    /** 30/4.4 The hard deadlines whose planned step is past its window, as of the last view: they are cards on Today and the morning brief asks about a passed one. */
    var lapsedHard: Set<String> = emptySet()
        private set

    private fun lapseKey(l: PlanReducer.Lapse) = l.moveId ?: "${l.aboutId}@${ReminderIdentity.minute(l.dueMs)}"

    /**
     * 30/7.3 The seam of 30/4.4, now connected: told once about each step that lapsed, it appends a `lapsed` change to the phone's log. It goes out through the inbox wall's existing change-log statement
     * ([PhoneSync]) like every other entry; Gemini's apply script closes the Move. Only called when the handshake says the skill can apply it.
     */
    var lapseSink: PlanReducer.Sink = PlanReducer.Sink { list ->
        for (l in list) changes.add(PhoneChange(
            "lapsed:${lapseKey(l)}", now, ChangeKind.LAPSED, ChangeTarget(l.aboutId, "planned", ""),
            buildMap { l.moveId?.let { put(PhoneChange.MOVE, it) }; put(PhoneChange.DUE, l.dueMs.toString()) }, "expired unraised", "wake",
        ))
        schedulePhoneSend()
    }

    /**
     * 30/7.3 The ledger's settled raises that Gemini has not heard about go to the log as `spoke` changes (item, step, channel, reaction, reason), at most [Spoke.MAX_BATCH] a time and only when the
     * handshake says the skill can apply them. Returns how many were added.
     */
    internal fun queueSpoke(): Int {
        if (!wall || !Contract.supports(currentWorkingSet()?.handshake, Contract.F_SPOKE)) return 0
        val sent = settings.spokeSent()
        val rows = Spoke.pending(settings.ledger(), sent).take(Spoke.MAX_BATCH)
        if (rows.isEmpty()) return 0
        for (c in Spoke.changes(rows, now)) changes.add(c)
        settings.addSpokeSent(rows.map(Spoke::id))
        return rows.size
    }

    /** A test seam: the base the real records would give (the view follows). */
    internal fun setBase(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet, syncVersion: Long? = null) {
        baseSet = ws
        base = com.kbhatiya999.jarvis.core.memory.local.PhoneCopy(emptyMap(), ws.readAt, ws.connection, ws.tz, syncVersion)
        recomputeView()
    }

    /** What the screens' old in-memory patches did, for the wall-off way: the view and the base change together (with no log they are the same). */
    private fun patchWs(f: (com.kbhatiya999.jarvis.core.memory.local.WorkingSet) -> com.kbhatiya999.jarvis.core.memory.local.WorkingSet) {
        workingSet.value?.let { workingSet.value = f(it) }
        baseSet = baseSet?.let(f)
    }

    /** 47/3.2 Patches cached Catalogue entries in place (used after direct !wall mutations). */
    private fun patchCatalogue(f: (List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry>) -> List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry>) {
        catalogue.value.takeIf { it.connection == connectionKey() }?.let { cur ->
            catalogue.value = cur.copy(items = f(cur.items))
        }
    }


    // ---- 21: the phone's copy, its change log, and the way the log reaches Gemini and the copy is replaced

    private val phoneWriter: PhoneChangeWriter by lazy { PhoneChangeSender(graph, queue) }
    private var phoneSendJob: kotlinx.coroutines.Job? = null
    private var lastPhoneSendOkAt: Long = 0L

    /** 21/4.1 The log changed: the entries go to Gemini about two minutes after the last change (a burst of taps is one write), or at the next [flushQueue]. */
    private fun schedulePhoneSend() {
        if (!wall) return
        phoneSendJob?.cancel()
        phoneSendJob = launchQuietly {
            kotlinx.coroutines.delay(PhoneSync.SEND_DELAY_MS)
            sendPhoneChanges()
        }
    }

    /** 21/4.1 Sends the unsent entries as `PhoneChange` nodes (one write), or keeps them in the outbox when the graph cannot be reached. Returns how many were sent or queued. */
    suspend fun sendPhoneChanges(): Int {
        if (!wall || !settings.neo4jConfigured || !settings.graphReady) return 0
        queueSpoke()
        val unsent = changes.unsent().filter { !it.queued }
        if (unsent.isEmpty()) return 0
        when (phoneWriter.add(unsent)) {
            PhoneChangesAdded.WRITTEN -> {
                lastPhoneSendOkAt = now
                changes.markSent(unsent.map { it.id })
            }
            PhoneChangesAdded.QUEUED -> changes.markQueued(unsent.map { it.id })
        }
        return unsent.size
    }

    /** Entries whose queued write has left the queue were sent. */
    private fun markQueuedSent() {
        val waiting = queue.items().filter { it.kind == PhoneSync.KIND }.map { it.id }.toSet()
        val done = changes.all().filter { it.queued && "phone-changes:${it.id}" !in waiting }.map { it.id }
        if (done.isNotEmpty()) changes.markSent(done)
    }

    /**
     * 21/5.2 What the real records say about the phone's entries (read with the working set): the entries Gemini settled, and the Captures it filed. Applied and rejected leave the overlay (they
     * stay as history); needs-asking is flagged; a new `PhoneSync.version` says Gemini applied the log, so the catalogue and the journal are read again and the chat says what it did.
     */
    private fun settleFromSync(info: com.kbhatiya999.jarvis.core.memory.local.PhoneSyncInfo?, before: Long?) {
        if (info == null) return
        val was = changes.all().associate { it.id to it.status }
        // 33/4.3 `sorted` is what older skills wrote for a filed Capture
        fun map(s: String) = when (s) { "applied", "filed", "sorted" -> ChangeStatus.APPLIED; "rejected", "discarded" -> ChangeStatus.REJECTED; "needs-asking" -> ChangeStatus.NEEDS_ASKING; else -> null }
        for (x in info.settled) map(x.status)?.let { changes.settle(x.id, it, x.note) }
        for (c in changes.all()) {
            val st = c.capture?.let { info.captures[it] }?.let(::map) ?: continue
            if (c.transport == Transport.CAPTURE) changes.settle(c.id, st, if (st == ChangeStatus.REJECTED) "Gemini found nothing to keep" else c.note)
        }
        val settledCaptures = info.captures.filterValues { map(it) in setOf(ChangeStatus.APPLIED, ChangeStatus.REJECTED) }.keys
        val hasSyncEvidence = info.version != null || info.captures.isNotEmpty()
        settings.settleHandedOverReady(settledCaptures, clearAll = info.capturesWaiting == 0)
        settings.settleChangesReady(settledCaptures, clearAll = info.capturesWaiting == 0 && hasSyncEvidence)
        val bumped = info.version != null && info.version != before
        // 46/1.3 + 67/2 If Neo4j reports zero unsettled :PhoneChange nodes, settle any local SENT changes (and sent-era UNSENT bookkeeping/raised) no longer waiting in the graph.
        if (info.unsettledChanges == 0) {
            for (c in changes.all()) {
                if (c.status == ChangeStatus.SENT || ((c.bookkeeping || c.kind == ChangeKind.RAISED) && c.status == ChangeStatus.UNSENT && lastPhoneSendOkAt > 0L && c.at <= lastPhoneSendOkAt)) {
                    changes.settle(c.id, ChangeStatus.APPLIED, c.note)
                }
            }
        }
        if (info.capturesWaiting == 0 && info.unsettledChanges == 0 && hasSyncEvidence) {
            settings.clearResolvedWaiting(settledCaptures, clearAll = true, bumped = bumped)
        }
        if (info.capturesWaiting == 0 && info.unsettledChanges == 0 && settings.waiting().isEmpty()) {
            settings.clearHandedOverReady()
            settings.lastSplitNotice = null
            settings.clearPendingHandOffs()
        }
        changes.prune(now)
        val newlySettled = changes.all().filter { was[it.id]?.let { w -> w != it.status } == true && (it.settled || it.status == ChangeStatus.NEEDS_ASKING) }
        if (newlySettled.isNotEmpty()) lastSettledAt = now // 33/4.4 an answer to a hand-off, even with no new Event
        // 33/5.1 a new settlement with no sync bump (an older skill) still means the records changed: the catalogue, the horizon and the journal are read again
        if (bumped || newlySettled.any { it.settled }) launchQuietly { refreshCatalogueIfStale(force = true); refreshHorizonIfStale(force = true); refreshJournal() }
        if (bumped) {
            val applied = newlySettled.count { it.status == ChangeStatus.APPLIED }
            val rejected = newlySettled.count { it.status == ChangeStatus.REJECTED }
            if (applied + rejected > 0) jarvis.chats.note(Message.DECISION, "Gemini went through what this phone changed: $applied applied" + (if (rejected > 0) ", $rejected not applied" else "") + ". My copy now matches your memory.")
            else jarvis.chats.note(Message.DECISION, "Gemini updated your memory: my copy now matches it.")
        }
    }

    /** 21/3.5 Jarvis raised the step about [about] (answered or not): recorded so it is not raised again. [answer] is [PhoneChange.RAISED_NOW] at the moment of speaking (local only) and answered or ignored when the talk ends. */
    private fun recordRaised(about: String, answer: String, action: String? = null): String {
        val last = changes.all().lastOrNull { it.kind == ChangeKind.RAISED && it.target.id == about }
        val inView = currentWorkingSet()?.intentions?.firstOrNull { it.aboutId == about }
        val target = last?.target ?: ChangeTarget(about, "planned", inView?.about.orEmpty(), inView?.visibility ?: "normal")
        val spokeAt = settings.wakeLog().lastSpokeAt
        val values = buildMap {
            put(PhoneChange.ANSWER, answer)
            (inView?.moveId ?: last?.values?.get(PhoneChange.MOVE))?.let { put(PhoneChange.MOVE, it) }
            (action ?: inView?.action ?: last?.values?.get(PhoneChange.ACTION))?.let { put(PhoneChange.ACTION, it) }
        }
        val local = answer == PhoneChange.RAISED_NOW || answer == PhoneChange.IGNORED
        val id = "raised:$about:$spokeAt" + if (local) ":now" else ""
        changes.add(PhoneChange(
            id, now, ChangeKind.RAISED, target, values, "Jarvis raised it", "wake",
            transport = if (local) Transport.LOCAL else Transport.PHONE_CHANGE,
        ))
        recomputeView()
        if (!local) schedulePhoneSend()
        return id
    }

    /**
     * 21/4.5 The words that ask Gemini to apply the phone's log: [ask.phone] in the skill listens for them. The prompt is the usual hand-off prompt with the count of what waits.
     */
    fun phoneChangesPrompt(): String {
        val n = phoneChangesWaiting()
        val request = "$PHONE_REQUEST: $n change${if (n == 1) "" else "s"} from the phone waiting"
        return HandOff.prompt(request, jarvis.agent.clock.nowForPrompt(), Source.TEXT, PHONE_WHY)
    }

    /** 21/4.5 "Check what the phone did": the changes are sent now, and the request goes to the Gemini tray with Gemini opened (the app or the web). Returns one line for the person. */
    suspend fun checkWhatThePhoneDid(target: GeminiTarget = GeminiTarget.DEFAULT): String {
        val host = handOffHost ?: return "This device cannot open Gemini."
        if (phoneChangesWaiting() == 0) return "Nothing changed on this phone is waiting for Gemini."
        try { sendPhoneChanges(); flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) { JarvisLog.w("Memory", "changes not sent before the check", e) }
        val n = phoneChangesWaiting()
        if (settings.waiting().none { it.text.startsWith(PHONE_REQUEST) }) addToTray("$PHONE_REQUEST: $n change${if (n == 1) "" else "s"} from the phone waiting", Source.TEXT, "phone changes: $PHONE_WHY", emptyList(), null)
        return copyWaiting(interactive = true, target = target)
    }

    /**
     * 21/3.6 Words that go to Gemini as a Capture (a journal entry, a note, shared text) also get an entry in the change log with the Capture's id and the transport CAPTURE: the Journal
     * screen and Today count them as waiting until the Capture's status says Gemini filed them (21/5.2). The Capture is named here, before it is written.
     */
    private fun recordCapture(talk: com.kbhatiya999.jarvis.core.Talk, kind: ChangeKind, source: String, target: ChangeTarget, words: String, values: Map<String, String> = emptyMap()) {
        val id = talk.captureId ?: SaidWords.newId().also { talk.captureId = it }
        // The words stay on the phone (a CAPTURE entry is never sent as a PhoneChange; the Capture carries them), so the screens can show what is waiting.
        changes.add(PhoneChange("capture:$id", now, kind, target, mapOf(PhoneChange.TEXT to words.take(2000)) + values, "", source, capture = id, transport = Transport.CAPTURE))
        recomputeView()
    }

    /** 21/3.7 A reminder set by voice on an exact phone timer: recorded for Gemini (it may offer to file it as a Task). Only behind the wall; otherwise the old paths stand. */
    fun noteTimedReminder(text: String, atMs: Long) {
        if (!wall || !enabled) return
        changes.add(PhoneChange(
            SaidWords.newId(), now, ChangeKind.TIMED_REMINDER, ChangeTarget(null, "reminder", text.take(120)),
            mapOf(PhoneChange.TEXT to text.take(200), PhoneChange.AT to atMs.toString()), text.take(200), "voice",
        ))
        recomputeView()
        schedulePhoneSend()
    }

    /** 21/3.6 Journal entries kept as Captures that Gemini has not filed yet, for the Journal screen. */
    private fun pendingJournalFromLog(): List<JournalEntry> = changes.all().filter { it.kind == ChangeKind.JOURNAL && it.transport == Transport.CAPTURE && !it.settled }
        .sortedByDescending { it.at }.map { JournalEntry(it.id, it.values[PhoneChange.TEXT].orEmpty(), it.at, emptyList(), it.target.visibility, pending = true) }

    /**
     * 21/6.1 "Clean my phone copy": entries Gemini has not been sent (and local ones) are dropped, entries sent and not settled are withdrawn (Gemini is told not to apply them), the exact
     * alarms the phone entries set are cancelled, and the copy is read again from the real records (the base, the catalogue and the journal). Returns what was done in one line.
     */
    suspend fun cleanPhoneCopy(): String {
        val all = changes.all().filter { !it.settled }
        val sent = all.filter { it.status == ChangeStatus.SENT || it.status == ChangeStatus.NEEDS_ASKING || it.queued }.filter { it.transport == Transport.PHONE_CHANGE && it.kind != ChangeKind.WITHDRAW }
        for (c in all) if (c.kind == ChangeKind.REMIND || c.kind == ChangeKind.FOLLOW_UP || c.kind == ChangeKind.LATER || c.kind == ChangeKind.WORKING_ON_IT) c.target.id?.let { jarvis.agent.timedReminders.cancelForAbout(it) }
        val dropped = all.filter { it.id !in sent.map { s -> s.id } && it.transport != Transport.CAPTURE }
        changes.remove { it.id in dropped.map { d -> d.id } }
        for (c in dropped) queue.remove("phone-changes:${c.id}")
        if (sent.isNotEmpty() && wall) {
            val w = PhoneChange(SaidWords.newId(), now, ChangeKind.WITHDRAW, ChangeTarget(null, "log", "withdrawn entries"), mapOf(PhoneChange.IDS to sent.joinToString(",") { it.id }), "cleaned on the phone", "today")
            changes.add(w)
            sendPhoneChanges()
        }
        recomputeView()
        refreshWorkingSet()
        launchQuietly { refreshCatalogueIfStale(force = true); refreshJournal() }
        planNextWake()
        return "Dropped ${dropped.size} change${if (dropped.size == 1) "" else "s"}" + (if (sent.isNotEmpty()) ", withdrew ${sent.size} that Gemini had not applied" else "") + ", and read your memory again."
    }

    /** 21/5.3 Withdraws one change Gemini has not applied (a conflict or an orphan, or one the person no longer wants). */
    suspend fun withdrawChange(id: String) {
        val c = changes.get(id) ?: return
        if (changes.undo(id)) { queue.remove("phone-changes:$id"); recomputeView(); return }
        if (c.settled) return
        changes.add(PhoneChange(SaidWords.newId(), now, ChangeKind.WITHDRAW, ChangeTarget(null, "log", "withdrawn entry"), mapOf(PhoneChange.IDS to id), "withdrawn on the phone", "today"))
        recomputeView()
        sendPhoneChanges()
    }

    /** 21/3.1 Takes an unsent entry back (Undo on Today). True when it was still unsent. */
    fun undoChange(id: String): Boolean {
        val c = changes.get(id)
        val ok = changes.undo(id)
        if (ok) {
            queue.remove("phone-changes:$id")
            c?.target?.id?.takeIf { c.kind == ChangeKind.REMIND || c.kind == ChangeKind.LATER || c.kind == ChangeKind.WORKING_ON_IT || c.kind == ChangeKind.FOLLOW_UP }?.let { jarvis.agent.timedReminders.cancelForAbout(it) }
            recomputeView()
            planNextWake()
        }
        return ok
    }

    /** Reads the working set again (one read). Keeps the last one when the read fails. Returns the new one, or null. */
    suspend fun refreshWorkingSet(): com.kbhatiya999.jarvis.core.memory.local.WorkingSet? {
        if (!settings.neo4jConfigured || !settings.graphReady) return null
        val tz = currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName()
        return try {
            if (queue.items().any { it.kind == "knob" } || queue.setAside().any { it.kind == "knob" }) {
                val dropped = queue.dropKind("knob")
                if (dropped > 0) JarvisLog.i("Memory", "cleared $dropped stale inboxWall-blocked knob write(s)")
            }
            val tracked = (changes.all().mapNotNull { it.capture } + settings.changesReady().map { it.capture } + settings.handedOverReady().map { it.capture }).distinct().takeLast(200)
            // 33/4.1 the entries sent and not seen settled are asked for by id, whatever their age
            val sentIds = changes.all().filter { it.transport == Transport.PHONE_CHANGE && (it.status == ChangeStatus.SENT || it.status == ChangeStatus.NEEDS_ASKING) }.sortedBy { it.at }.map { it.id }.takeLast(100)
            val row = com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.readRow(graph, tz, tracked, sentIds) ?: return null
            // 21/2.2 the base is replaced whole by what the real records say; the phone's changes are laid over it again.
            val fresh = com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.fromRow(row, now, connectionKey(), tz)
            val copy = com.kbhatiya999.jarvis.core.memory.local.PhoneCopy(row, fresh.readAt, fresh.connection, fresh.tz, fresh.sync?.version, fresh.maxUpdatedMs)
            val before = base?.syncVersion
            val beforeMaxUpd = base?.maxUpdatedMs ?: baseSet?.maxUpdatedMs
            copyStore.save(copy)
            base = copy
            baseSet = fresh
            // 30/6.3 the ledger is rebuilt under what it has from the graph's outcome history, so a reinstall keeps what the person did
            if (fresh.history.isNotEmpty()) settings.ledger().let { l -> l.withHistory(fresh.history).let { m -> if (m !== l) settings.saveLedger(m) } }
            settleFromSync(fresh.sync, before)
            recomputeView()
            val syncBumped = fresh.sync?.version != null && fresh.sync.version != before
            val maxUpdChanged = fresh.maxUpdatedMs != null && fresh.maxUpdatedMs != beforeMaxUpd
            val forceGraph = syncBumped || maxUpdChanged
            refreshCatalogueIfStale(force = forceGraph)
            refreshHorizonIfStale(force = forceGraph)
            if (forceGraph) recomputeView()
            val ws = workingSet.value ?: fresh
            reconcileDeadlineShifts(ws, forcePlan = forceGraph)
            confirmBasics(ws)
            fillTimezone(ws)
            onWorkingSet?.invoke(ws)
            admitSuggestions()
            admitReviews()
            ws
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is GraphException) { noteGraphError(e); if (e.unreachable) graphDownAt = now }
            JarvisLog.w("Memory", "working set not read: ${e.message}")
            null
        }
    }

    /**
     * A profile with a name but no timezone gets the phone's: every date Jarvis writes (and the Gemini app's, which reads the profile) depends on it.
     * Written once through the outbox, only into the gap (never over a value that is there), and said in the chat. Without this runs would use the
     * phone's zone anyway (see [SkillRuntime.defaultZone]), but Gemini would not.
     */
    private suspend fun fillTimezone(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet) {
        if (wall || !ws.ready || ws.profile.isEmpty() || ws.profile["timezone"] != null) return // 16/3.3: Gemini sets the profile
        val zone = jarvis.agent.clock.zoneName()
        if (zone == "UTC" || queue.items().any { it.id == "profile:timezone" }) return // no real zone known, or already on its way
        queue.add(com.kbhatiya999.jarvis.core.memory.local.ProfileWrites.timezone(zone, now))
        jarvis.chats.note(Message.DECISION, "Your profile had no timezone, so I set it to this phone's: $zone. Tell me if it is wrong.")
        try { flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) { JarvisLog.w("Memory", "timezone not sent", e) }
    }

    /** Reads the catalogue again when the copy is older than [Catalogue.MAX_AGE_MS] or from another database. Never throws. */
    suspend fun refreshCatalogueIfStale(force: Boolean = false) {
        val c = catalogue.value
        if (!force && c.connection == connectionKey() && now - c.readAt < com.kbhatiya999.jarvis.core.memory.local.Catalogue.MAX_AGE_MS) return
        if (!settings.neo4jConfigured || !settings.graphReady) return
        try {
            val items = com.kbhatiya999.jarvis.core.memory.local.Catalogue.read(graph)
            com.kbhatiya999.jarvis.core.memory.local.Catalogue.save(jarvis.platform, items, now, connectionKey())
            catalogue.value = com.kbhatiya999.jarvis.core.memory.local.Catalogue.Saved(items, now, connectionKey())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "catalogue not read: ${e.message}")
        }
    }

    /** 31/3.1 Reads the horizon again when it is older than [Horizon.MAX_AGE_MS] or from another database. Read-only, one statement. Never throws. */
    suspend fun refreshHorizonIfStale(force: Boolean = false) {
        val h = horizon.value
        if (!force && h.connection == connectionKey() && now - h.readAt < com.kbhatiya999.jarvis.core.memory.local.Horizon.MAX_AGE_MS) return
        if (!settings.neo4jConfigured || !settings.graphReady) return
        try {
            val fresh = com.kbhatiya999.jarvis.core.memory.local.Horizon.read(graph, now, connectionKey())
            com.kbhatiya999.jarvis.core.memory.local.Horizon.saveHorizon(jarvis.platform, fresh)
            horizon.value = fresh
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "horizon not read: ${e.message}")
        }
    }

    private var index: com.kbhatiya999.jarvis.core.memory.local.WordIndex? = null
    private var indexKey: List<Any?> = emptyList()

    /**
     * The phone's word search over memory's titles, the working set, the chats and raw words still waiting to be sent. Forgives typos and half
     * words. Private items are left out unless [privateAllowed]. The index is rebuilt only when one of its sources changed.
     */
    fun searchHere(words: String, privateAllowed: Boolean = true, limit: Int = 8): List<com.kbhatiya999.jarvis.core.memory.local.Hit> {
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }
        val ws = currentWorkingSet()
        val key = listOf(cat?.readAt, ws?.readAt, jarvis.chats.revision, queue.pending.value)
        val idx = index?.takeIf { key == indexKey } ?: com.kbhatiya999.jarvis.core.memory.local.WordIndex(
            com.kbhatiya999.jarvis.core.memory.local.LocalSearch.docs(cat?.items.orEmpty(), ws, jarvis.chats.allLines(), queue.items()) { jarvis.chats.hitId(it) },
        ).also { index = it; indexKey = key }
        return idx.search(words, limit, now) { privateAllowed || it.visibility == "normal" }
    }

    /** [searchHere] as plain lines, as the model and the chat's search box read it. */
    fun searchText(words: String, privateAllowed: Boolean = true): String =
        com.kbhatiya999.jarvis.core.memory.local.LocalSearch.format(searchHere(words, privateAllowed), jarvis.agent.clock::describe)

    /** Reads the working set when the copy is older than [maxAgeMs] (or missing). */
    suspend fun refreshIfStale(maxAgeMs: Long = 30 * 60_000L) {
        val ws = currentWorkingSet()
        if (ws == null || now - ws.readAt > maxAgeMs) refreshWorkingSet()
    }

    /** The working set as the model reads it, for a run on [model] (private items withheld from a third party unless allowed). */
    private fun knownFor(model: ModelRef): String = currentWorkingSet()?.let {
        val priv = !model.provider.thirdParty || settings.allowPrivate(model.provider)
        com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.render(it, jarvis.agent.clock::describe, priv) +
            (com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText.line(changes.all(), jarvis.agent.clock::describe, priv)?.let { l -> "\n$l" }.orEmpty())
    }.orEmpty()

    /**
     * For the voice model's instructions: the planned talks, short, so it can say what is planned next at once. It is a filtered window, not the truth (14/2.3).
     * Null when memory is off or nothing has been read yet. Anything that changes memory goes to the mind (consult_mind, 16/4.2).
     */
    fun voiceContext(): String? {
        if (!enabled) return null
        val ws = currentWorkingSet() ?: return null
        // 14/2.3 only the planned talks, labelled as a filtered window: how things stand goes to consult_mind, never from this.
        val changed = com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText.line(changes.all(), jarvis.agent.clock::describe, privateAllowed = true)?.let { "\n$it" }.orEmpty()
        val queueNote = LocalGraphContext.queueSummary(LocalGraphContext.queueSnapshotOf(queueView()))?.let { "\n$it" }.orEmpty()
        val extra = (changed + queueNote).take(VOICE_CONTEXT_MAX / 2)
        return com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.render(ws, jarvis.agent.clock::describe, privateAllowed = true, planOnly = true).take(VOICE_CONTEXT_MAX - extra.length) + extra
    }

    /** The profile and the `ready` guard from a recent working set, so a run does not read them again; null makes the run read them. */
    private fun profileFromWorkingSet(): Map<String, String>? = currentWorkingSet()
        ?.takeIf { it.profile.isNotEmpty() && now - it.readAt < 6 * 3_600_000L }
        ?.let { it.profile + ("ready" to if (it.ready) "1" else "0") }

    /** What the person last said in the voice conversation (its transcript in the chat), if it was within the last few minutes. */
    private fun recentUserWords(): String? = (jarvis.chats.runThread ?: jarvis.chats.voiceThread() ?: jarvis.chats.peekTyped())?.let { jarvis.chats.linesOf(it) }?.lastOrNull { it.role == Message.USER }
        ?.takeIf { now - it.time < 3 * 60_000L && it.text.isNotBlank() }?.text

    /** Sends the phone's queued writes when the memory is reachable and set up. Never throws. */
    suspend fun flushQueue() {
        if (!settings.neo4jConfigured || !settings.graphReady) return
        // 21/4.1: behind the wall the phone's change log goes out first (as one write), then what waited in the queue.
        if (wall) sendPhoneChanges()
        if (queue.pending.value == 0) return
        // 16/3.3: behind the wall only Captures and (21/4.2) the phone's changes leave the queue; older writes wait (not lost) in case the wall is switched off.
        val r = queue.flush(graph, only = if (wall) setOf(Inbox.KIND, PhoneSync.KIND, TieredWall.KIND) else null)
        if (wall) markQueuedSent()
        if (r.stoppedBecause != null) graphDownAt = now
        // Journal entries that waited for the graph have now been sent: the Journal screen stops saying "waiting".
        val waiting = queue.items().map { it.id }.toSet()
        if (journalEntries.value.any { it.pending && it.id !in waiting }) journalEntries.value = journalEntries.value.map { if (it.pending && it.id !in waiting) it.copy(pending = false) else it }
    }

    /** The network came back: send what waited, then run what was deferred. */
    fun onNetworkBack() {
        scope.launch {
            try {
                flushQueue()
                retryDeferred()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "after the network came back", e)
            }
        }
    }

    /** What one attempt at a request came to: an answer, or the quick side's hand-over to the deep side. */
    private sealed interface Attempt {
        data class Done(val answer: Answer) : Attempt
        data class Escalated(val reason: String, val saved: List<String>) : Attempt
    }

    /** Routes and runs [text] at one depth, moving to the next ticked model when one fails (quota, gone, busy, refused), as the library's failover allows ([FreeLlm.run]). */
    private suspend fun attempt(text: String, source: Source, taskClass: TaskClass, kind: RunKind, saved: List<String> = emptyList(), why: String? = null, eventId: String? = null): Attempt {
        var route = Router.route(input(source, taskClass))
        var tries = 0
        val state = RunState() // 25/6.2 what the failover has set aside and seen, kept across this method's own re-decisions
        val quiet = source == Source.WAKE
        while (true) {
            when (val r = route) {
                is Route.VoiceOnly -> return Attempt.Done(Answer.UseVoice(r.reason))
                is Route.Defer -> return Attempt.Done(defer(text, source, r.reason))
                Route.HandOff -> return Attempt.Done(handOff(text, source, why ?: if (taskClass == TaskClass.LIGHT) "no model is usable on this phone" else "needs the deep side", saved, eventId))
                is Route.Local -> try {
                    var used = r.model
                    // 25/6.2 the models after a failure: behind the wall the library ranks (a quick side for background looks, the mind otherwise); without it the owner's own ticked list, read again each time
                    val request = if (wall) LlmRequest(duty = if (quiet) dev.freellm.Duty.LIGHT else dev.freellm.Duty.HEAVY, needsTools = true, background = quiet, providers = usableProviders(), start = r.model)
                    else LlmRequest(order = { fallbackOrder(taskClass, background = quiet) }, providers = usableProviders(), start = r.model)
                    val result = freeTiers.llm.run(request, state, RunPolicy(reroute = true), { runEvent(it, quiet) }) { c ->
                        used = c.model
                        runLocal(text, source, taskClass, c.model, kind, saved, eventId)
                    }
                    // Memory changed: what Jarvis knows (and when it next speaks up) is read again.
                    if (result.wrote) refreshWorkingSet()
                    result.quietUntil?.let { setQuietUntil(it) }
                    // Out of calls without writing anything: the quick side could not finish, so the deep side may. After a write it answers what it has.
                    if (result.escalation != null) return Attempt.Escalated(result.escalation, result.saved)
                    if (kind == RunKind.QUICK && result.outOfCalls && !result.wrote) return Attempt.Escalated("the quick side ran out of steps", result.saved)
                    return Attempt.Done(answered(result, source, taskClass, used))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: LlmExhausted) {
                    // 25/6.2 a day's limit held a provider: the router decides again (it may hand the work to the Gemini app) with what the run has seen
                    if (e.held != null) {
                        jarvis.chats.note(Message.DECISION, "${e.held!!.label}'s free limit is used up for now; choosing another way.")
                        route = Router.route(input(source, taskClass))
                        continue
                    }
                    if (state.failures.isEmpty()) for (line in e.why) JarvisLog.i("Memory", "no model can serve: $line")
                    return Attempt.Done(Answer.Failed(giveUp(state.failures)))
                } catch (e: GraphException) {
                    noteGraphError(e)
                    JarvisLog.w("Memory", "graph failed: ${e.message}")
                    if (!e.unreachable || ++tries > 2) return Attempt.Done(Answer.Failed("Memory: " + (e.message ?: "the graph returned an error.")))
                    graphDownAt = now
                    route = Router.route(input(source, taskClass))
                }
            }
        }
    }

    /**
     * The quick side said this needs the deep side. Typed: run it deep now (heavy model) or hand it to the Gemini app, carrying what was already
     * saved. Spoken: never make the voice wait; say it will come back, and deliver the answer later (or hand it to Gemini at once).
     */
    private suspend fun escalate(text: String, source: Source, reason: String, saved: List<String>, eventId: String? = null): Answer {
        if (source != Source.WAKE) trace("needs the deep side: $reason")
        val route = Router.route(input(source, TaskClass.HEAVY))
        if (source == Source.VOICE && route is Route.Local) {
            val voice = voiceAsk // 16/6.3: the deep run comes later; a hand-off from it still goes with the talk
            scope.launch {
                runLock.withLock {
                    voiceAsk = voice
                    jarvis.chats.runThread = voice?.talk?.id // 22/3.3: the deep answer lands in the talk it was asked in
                    try {
                        when (val deep = attempt(text, source, TaskClass.HEAVY, RunKind.DEEP, saved, "deep: $reason", eventId)) {
                            is Attempt.Done -> when (val a = deep.answer) {
                                is Answer.Replied -> followUp(a.text)
                                is Answer.WithTalk -> followUp("That one goes to Gemini with this talk when it ends (${a.why}).")
                                else -> {}
                            }
                            is Attempt.Escalated -> {}
                        }
                    } finally { voiceAsk = null; jarvis.chats.runThread = null }
                }
            }
            return Answer.Replied("That needs proper thought. I'll work through it and come back to you shortly.", saved.isNotEmpty())
        }
        return when (val deep = attempt(text, source, TaskClass.HEAVY, RunKind.DEEP, saved, "deep: $reason", eventId)) {
            is Attempt.Done -> deep.answer
            is Attempt.Escalated -> Answer.Failed("The deep side could not take it: ${deep.reason}")
        }
    }

    /**
     * An answer that was promised for later (a deep run finished after the voice moved on): into the chat, and said aloud if Jarvis can speak now,
     * else a notification.
     */
    private fun followUp(text: String) {
        if (text.isBlank()) return
        jarvis.chats.note(Message.JARVIS, text)
        // 30/3.1 a deeper answer the person was promised is theirs: the gate only picks the channel (and writes the ledger).
        val way = admit(SpeakPolicy.Origin.ANSWER_READY, "answer-ready", text.take(60))
        val spoke = way is SpeakPolicy.Decision.Speak && jarvis.agent.output?.speak(
            com.kbhatiya999.jarvis.core.agent.Outcome.Speak(
                prompt = com.kbhatiya999.jarvis.core.Prompts.followUp(text, jarvis.agent.clock.nowForPrompt()),
                cue = "(Say it now.)", fallbackTitle = "Jarvis", fallbackText = text, source = "follow-up", why = "the deeper answer is ready",
            ),
        ) == true
        if (!spoke && way.interrupts) jarvis.platform.notify("Jarvis", text.take(300))
    }

    /** The person asked for quiet until a local time: no wake speaks before it. */
    private fun setQuietUntil(localTime: String) {
        quietUntilLocal(localTime)
    }

    /**
     * Quiet until [localTime] (YYYY-MM-DDTHH:MM, the person's time), asked for in words (typed, or by voice). Returns when it ends, or null when the time cannot be read or is not
     * in the future, and then nothing changes. The next look around is planned again, so the alarm does not sit at a time that is now quiet.
     */
    fun quietUntilLocal(localTime: String): Long? {
        val at = jarvis.agent.clock.parseLocal(localTime)?.takeIf { it > now } ?: return null
        settings.quietUntil = at
        JarvisLog.i("Memory", "quiet until ${jarvis.agent.clock.describe(at)}")
        planNextWake()
        return at
    }

    /**
     * The models to try for a kind of request, in order: ranked from what was seen of each (automatic, the default), or the one that last worked and then the lists' order
     * (by hand). Only ticked models are ever used as a fallback, so the person's choice is the limit; with nothing ticked the suggested ones are.
     */
    private fun fallbackOrder(taskClass: TaskClass, background: Boolean = false): List<ModelRef> =
        // 16/4.1: behind the wall the pool's fixed roles: the mind for what the person asks, light work in the background.
        if (wall) poolOrder(if (background) ModelPool.Role.LIGHT else ModelPool.Role.MIND, background = background)
        // A model held by the free allowance is certain to be refused (or is keeping the person's requests their share): it is not a fallback at all.
        else settings.ranked(taskClass, now, background).filter { it.state != ModelState.LIMIT }.map { it.ref }

    /** 19/7.4 How the failover waits for a model to come back; tests move the fake clock instead (the library calls it: [FreeTierKit.sleep]). */
    internal var sleep: suspend (Long) -> Unit
        get() = freeTiers.sleep
        set(v) { freeTiers.sleep = v }

    /** 25/6.2 What the library's failover tells the run as it goes, in the words the chat and the log use. [quiet]: a look around the person did not ask for says nothing in the chat. */
    private fun runEvent(e: LlmEvent, quiet: Boolean) {
        when (e) {
            is LlmEvent.Failed -> {
                JarvisLog.w("Memory", "model failed: ${e.error.brief} | ${e.error.message.orEmpty().replace(Regex("org_\\w+"), "org_…").take(320)}")
                if (!quiet) trace("✗ ${e.line}")
            }
            is LlmEvent.KeySwitched -> jarvis.chats.note(Message.DECISION, e.note)
            is LlmEvent.Waiting -> {
                JarvisLog.i("Memory", "waiting ${e.ms / 1000} s for ${e.model} (its limit lifts then)")
                if (!quiet) trace("waiting ${(e.ms + 999) / 1000} s for ${e.model}")
            }
            is LlmEvent.Trying -> if (!quiet) trace("trying ${e.model} instead")
            is LlmEvent.ProviderHeld -> {} // the run's caller decides again after a held provider (RunPolicy.reroute)
        }
    }

    /**
     * 25/6.2 [order] one model at a time ([FreeLlm.walk]): [block] runs with each until one returns its result; a refusal puts the key aside and the next model is tried; [onFailed] words
     * each failure for the log. [limit]: at most that many models. Null when none could (every one refused, or the list is empty). Anything but a refusal ends the walk as it is thrown.
     */
    private suspend fun <T : Any> tryEach(order: List<ModelRef>, limit: Int? = null, holdProvider: Boolean = false, onFailed: (LlmEvent.Failed) -> Unit, block: suspend (ModelRef) -> T): T? =
        tryEach(LlmRequest(order = { order }), limit, holdProvider, true, onFailed, block)

    /** [tryEach] over what the library ranks for [request] (a duty and what it needs) instead of a list the caller made. */
    private suspend fun <T : Any> tryEach(request: LlmRequest, limit: Int? = null, holdProvider: Boolean = false, noteWorked: Boolean = true, onFailed: (LlmEvent.Failed) -> Unit, block: suspend (ModelRef) -> T): T? = try {
        freeTiers.llm.walk(request, limit, holdProvider, noteWorked, { e ->
            when (e) {
                is LlmEvent.Failed -> onFailed(e)
                is LlmEvent.KeySwitched -> jarvis.chats.note(Message.DECISION, e.note)
                else -> {}
            }
        }) { c -> block(c.model) }
    } catch (e: LlmExhausted) {
        if (e.failures.isEmpty()) for (line in e.why) JarvisLog.i("Memory", "no model can serve: $line")
        null
    }

    /**
     * 25/6.2 [block]'s own failure, whatever it is, counts as the model's refusal when it is not a cancellation or a refusal already: the walk moves on to the next model, as the notes and the sweep did
     * when a model failed in any way or answered nothing usable.
     */
    private suspend fun <T> asRefusal(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: LlmException) {
        throw e
    } catch (e: Exception) {
        throw LlmException(e.message ?: e::class.simpleName ?: "error", unavailable = true)
    }

    /** 25/6.2 A call this class made itself to [model] failed with [e] (the mind's notes, the sweep, the digest): the library puts the key aside and moves to the provider's next one. */
    private fun noteFailed(model: ModelRef, e: Exception) {
        if (e is LlmException) freeTiers.llm.noteFailure(model, e) { if (it is LlmEvent.KeySwitched) jarvis.chats.note(Message.DECISION, it.note) }
    }

    private fun giveUp(failures: List<String>) =
        "No model answered, so nothing was saved. ${failures.joinToString("; ")}. Settings, Accounts and keys has a test that says which models each key can use."

    private suspend fun runLocal(text: String, source: Source, taskClass: TaskClass, model: ModelRef, kind: RunKind, saved: List<String>, eventId: String? = null): RunResult {
        val confirm: suspend (String) -> Boolean = if (source == Source.TEXT) (confirmer ?: { false }) else { _ -> false }
        val quiet = source == Source.WAKE
        val result = runtime.run(
            request = text,
            model = model,
            nowLocal = jarvis.agent.clock.nowForPrompt(),
            history = history(text),
            maxCalls = when (kind) { RunKind.QUICK -> QUICK_CALLS; RunKind.DEEP -> DEEP_CALLS; RunKind.WAKE -> WAKE_CALLS; RunKind.BRIEF -> Briefs.CALLS },
            allowPrivate = settings.allowPrivate(model.provider),
            confirm = confirm,
            onDecision = { jarvis.chats.note(Message.DECISION, it) },
            onStep = { working.value = it },
            onTrace = { if (!quiet) trace(it) },
            // A quick request should not wait minutes on a model that is not answering (it is replaced by the next one); a deep one may think longer.
            modelTimeoutMs = if (taskClass == TaskClass.LIGHT) LIGHT_TIMEOUT_MS else HEAVY_TIMEOUT_MS,
            kind = kind,
            readOnly = wall,
            alreadySaved = saved,
            voice = source == Source.VOICE,
            eventId = eventId,
            known = knownFor(model),
            profileOverride = profileFromWorkingSet(),
        )
        graphDownAt = 0
        settings.setLastWorking(taskClass, model)
        return result
    }

    /** A finished run becomes the answer: into the chat for typed requests, with its caption (H1). */
    private fun answered(result: RunResult, source: Source, taskClass: TaskClass, model: ModelRef): Answer {
        if ((source == Source.TEXT || source == Source.NOTIFICATION) && result.text.isNotBlank()) jarvis.chats.add(jarvis.chats.current(), Message.JARVIS, result.text)
        if (source != Source.WAKE) jarvis.chats.note(Message.ROUTE, routeCaption(model, taskClass, result))
        return Answer.Replied(result.text, result.wrote)
    }

    /** "ran here on Gemini gemini-3.8-flash · free · quick · 2 memory calls · saved": the caption under a reply (H1). */
    private fun routeCaption(model: ModelRef, taskClass: TaskClass, r: RunResult): String {
        val price = when (ModelCatalog.defaults.firstOrNull { it.ref == model }?.tier) {
            Tier.FREE -> "free"
            Tier.PAID -> "paid"
            else -> "price not checked"
        }
        return buildString {
            append("ran here on ${model.provider.label} ${model.id} · $price · ${if (taskClass == TaskClass.LIGHT) "quick" else "deep"}")
            if (settings.powerful) append(" · powerful models on")
            if (r.toolCalls > 0) append(" · ${r.toolCalls} memory call${if (r.toolCalls == 1) "" else "s"}")
            if (r.wrote) append(" · saved")
        }
    }

    /**
     * A hand-off card's button: everything waiting for Gemini goes out as one bundle (the card's own request is among it), Gemini opens, and Jarvis remembers to look at memory when the
     * person is back. A card whose request already left copies its own prompt again.
     */
    fun openGemini(prompt: String): String {
        val host = handOffHost ?: return "This device cannot open Gemini."
        handOffStarted() // 30/4.3
        if (settings.waiting().isNotEmpty()) return copyWaiting(interactive = true)
        val note = host.handOff(prompt, interactive = true)
        settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(prompt), now))
        jarvis.chats.note(Message.ROUTE, "copied for Gemini · carry on there; I will look at memory when you are back")
        scheduleFollowUp()
        return note
    }

    /**
     * Copies everything waiting for Gemini as one bundle and opens Gemini ([interactive]: the app is in front; else a notification carries the tap). What was copied is now sent, not
     * waiting: it is remembered so memory is read afterwards ([checkHandOffs]). With nothing waiting, it just opens Gemini. Returns one line to tell the person.
     */
    fun copyWaiting(interactive: Boolean, target: GeminiTarget = GeminiTarget.DEFAULT, copyOnly: Boolean = false, autoReturn: Boolean = false): String {
        val host = handOffHost ?: return "This device cannot open Gemini."
        handOffStarted() // 30/4.3 every caller is the person's own (a tap, a spoken request, a talk): what it brings is posted
        // 36/3.1 Nothing opens Gemini unless the person is in front of the Gemini tab and taps its button: a spoken request, a talk or a notification only queues and offers the tab.
        if (!interactive) return host.offerTab(settings.waiting().size)
        val totalBefore = settings.waiting().size
        val maxItems = Offload.maxItemsFor(settings.handoverBatchSize)
        val items = HandOff.bundled(settings.waiting(), jarvis.agent.clock.nowForPrompt(), maxItems)
        if (items.isEmpty()) {
            settings.lastSplitNotice = null
            return if (copyOnly) "Nothing is waiting to copy." else host.openGemini(interactive, target)
        }
        // 14/8.3 the conversation so far is written first, so Gemini can read it (talk=<id> in the context line).
        captureTypedThreads(force = true) // 22/3.6: the typed chats so far reach the inbox before Gemini is asked
        val bundle = HandOff.bundle(items, jarvis.agent.clock.nowForPrompt(), recordTalks(force = true), maxItems)
        val note = when {
            copyOnly -> host.copyOnly(bundle)
            autoReturn -> host.dispatchHandOff(bundle, interactive, target, autoReturn = true)
            else -> host.handOff(bundle, interactive, target)
        }
        if (note.startsWith("Queued.")) return note
        val batchSummary = if (items.size == 1) items.single().text else "${items.size} requests (e.g. ${items.first().text.take(40)})"
        settings.addPendingHandOff(PendingHandOff(batchSummary, now))
        if (items.size > 1 && items.any { it.text == Basics.REQUEST }) settings.addPendingHandOff(PendingHandOff(Basics.REQUEST, now))
        settings.removeWaiting(items)
        val rest = settings.waiting()
        val left = rest.size
        val splitNotice = if (left > 0) "Sent ${items.size} of $totalBefore — $left still queued (${rest.take(3).joinToString("; ") { it.text.take(40) }}${if (left > 3) "..." else ""})." else null
        settings.lastSplitNotice = splitNotice
        jarvis.chats.note(
            Message.ROUTE,
            "copied for Gemini · ${items.size} request${if (items.size == 1) "" else "s"} · carry on there; I will look at memory when you are back" +
                if (splitNotice != null) " · $splitNotice" else "",
        )
        scheduleFollowUp()
        return if (splitNotice != null) "$note $splitNotice" else note // 38/2.3
    }

    /** The "Gemini" button next to Send, and the pinned bar: the typed words go to Gemini at once, with everything else that waits. */
    fun askGeminiNowAsync(text: String, threadId: String? = null, open: Boolean = true, done: (String) -> Unit = {}) {
        val t = text.trim()
        if (t.isEmpty()) return
        jarvis.scope.launch {
            val note = try {
                runLock.withLock {
                    val before = jarvis.chats.runThread // 22/3.3
                    if (threadId != null) jarvis.chats.runThread = threadId
                    try {
                        val id = capture(t, Source.TEXT)
                        addToTray(t, Source.TEXT, "the person chose Gemini for this", emptyList(), id)
                        if (open) copyWaiting(interactive = true) else "Queued." // 36/1.3
                    } finally { jarvis.chats.runThread = before }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Could not hand it to Gemini: ${e.message ?: e::class.simpleName}"
            }
            done(note)
        }
    }

    /**
     * 34/1.4 The Gemini tab's "Reconnect Jarvis memory": Gemini on the web (the chosen account) gets [SkillUpdate.RECONNECT_REQUEST] typed and sent by the existing helper (13/4.3). It is remembered as a
     * hand-off, so when the person is back the phone reads memory at once ([onAppOpened]) and looks for what Gemini wrote ([checkHandOffs]); a follow-up wake is planned like any hand-off. Nothing is written to
     * the graph from here. Returns one line to tell the person.
     */
    fun reconnectJarvisMemory(): String {
        val host = handOffHost ?: return "This device cannot open Gemini."
        handOffStarted()
        val note = host.sendOnWeb(SkillUpdate.RECONNECT_REQUEST)
        settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(SkillUpdate.RECONNECT_REQUEST), now))
        jarvis.chats.note(Message.ROUTE, "reconnect · asked Gemini on the web: ${SkillUpdate.RECONNECT_REQUEST} · I will read memory again when you are back")
        scheduleFollowUp()
        return note
    }

    /** 54/1.1 Opens Gemini Skills on the web and runs the Accessibility helper to delete (if installed) and recreate the skill with current Name, Description, and Instructions. */
    fun recreateGeminiSkill(): String = recreateSkill(GeminiSkill.NAME)

    /** 58A: Recreates any registered [GeminiSkill.SkillSpec] by name/id without touching sibling skills. */
    fun recreateSkill(nameOrId: String): String {
        val host = handOffHost ?: return "This device cannot open Gemini."
        val spec = GeminiSkill.find(nameOrId) ?: return "Unknown skill: $nameOrId."
        val instructions = if (spec.name == GeminiSkill.NAME && (settings.convertStage == "FORMING" || settings.convertStage == "CHECKING")) {
            GeminiSkill.convertInstructions()
        } else {
            spec.instructions()
        }
        return host.recreateSkillOnWeb(spec.name, spec.description, instructions)
    }

    /** "Ask Gemini" with nothing pending: opens a new Gemini chat. */
    fun openGeminiEmpty(): String = copyWaiting(interactive = true)

    /** Drops one waiting request (the person does not want it offloaded), and says so in the chat. */
    fun dropWaiting(id: String) {
        settings.waiting().firstOrNull { it.id == id }?.let { jarvis.chats.note(Message.ROUTE, "dropped from the Gemini tray · ${it.text.take(60)}") }
        settings.dropWaiting(id)
    }

    /**
     * Keep trying to offload: what still waits for Gemini is put in front of the person again, as one card with the whole bundle, each time the app opens (not again while that same card is
     * the latest one). Nothing is dropped by age.
     */
    internal fun remindTray() {
        // 36/3.1 Nothing is put in front of the person in the chat any more: what waits is on the Gemini tab (a dot on the bar, the list, the hand-over button).
    }

    private fun addToTray(text: String, source: Source, why: String, saved: List<String>, captured: String?) {
        settings.addWaiting(TrayItem("t$now-${kotlin.random.Random.nextInt(10_000)}", text, now, source, why, saved, captured))
    }

    /** 38/4.1 True when a request with exactly this [text] waits in the tray (a Queue button shows as queued then). */
    fun isQueued(text: String): Boolean = settings.waiting().any { it.text == text }

    /** 38/4.1 Puts [text] in the tray unless it is there already: a Queue button tapped twice, or first, second, first, queues each request once. True when it was added now. */
    private fun queueOnce(text: String, why: String): Boolean {
        if (isQueued(text)) return false
        addToTray(text, Source.TEXT, why, emptyList(), null)
        return true
    }

    private val editLane = EditLane(chat)

    /**
     * The front door of a typed or spoken request: ONE cheap request in the edit lane ([SkillKit], [EditTools]). The model reads the words into a tool call (postpone, mark, remind, cancel a
     * step, quiet) and the phone makes the change itself with the skill's own write shapes; it answers in words (small talk, a question); or it says the request needs the deep side and the
     * request goes to the Gemini tray as before. No model usable, or every one failing, also counts as the deep side: offloading is the safe answer.
     */
    private suspend fun editFirst(text: String, source: Source): Answer {
        working.value = "Reading your request…"
        val usable = usableProviders()
        val order = fallbackOrder(TaskClass.LIGHT).filter { it.provider in usable }
        val ws = currentWorkingSet()
        val clock = jarvis.agent.clock
        class Planned(val model: ModelRef, val plan: EditPlan, val candidates: List<Candidate>)
        val planned = tryEach(order, limit = 3, onFailed = { JarvisLog.w("Memory", "edit lane: ${it.model.provider.label} failed: ${it.error.brief}") }) { model ->
            val allowPrivate = settings.allowPrivate(model.provider)
            val log = settings.wakeLog()
            val candidates = EditCandidates.build(ws, searchHere(text, allowPrivate, limit = 8), allowPrivate, justRaised = log.raisedAbout?.takeIf { now - log.raisedAt < JUST_RAISED_MS })
            val profile = profileFromWorkingSet() ?: emptyMap()
            val system = SkillKit.compose(
                Lane.EDIT, ws?.tz ?: clock.zoneName(), EditLane.profileText(profile), clock.nowForPrompt(), 1, thirdParty = model.provider.thirdParty,
                known = EditCandidates.render(candidates, clock::describe),
            )
            Planned(model, editLane.decide(model, system, history(text, EDIT_HISTORY), text, EDIT_TIMEOUT_MS) { words -> searchText(words, !model.provider.thirdParty || allowPrivate) }, candidates)
        }
        if (planned != null) {
            val (model, plan, candidates) = planned.let { Triple(it.model, it.plan, it.candidates) }
            settings.setLastWorking(TaskClass.LIGHT, model)
            return when (plan) {
                is EditPlan.Reply -> replied(plan.text, source, model, wrote = false)
                is EditPlan.Offload -> offload(text, source, "deep: ${plan.reason}", captured = capture(text, source))
                is EditPlan.Act -> act(plan.calls, candidates, text, source, model, ws)
                // 14/2.2 how things stand is read from the graph, never answered from the planned list; what is planned is listed by the phone itself.
                is EditPlan.Brief -> { JarvisLog.i("Memory", "routed: brief ${plan.kind.id}" + if (plan.force) " (forced)" else ""); briefNow(plan.kind, source, plan.force, text) }
                is EditPlan.Truth -> { JarvisLog.i("Memory", "routed: truth (read from the graph)"); askOnPhone(text, source) }
                is EditPlan.Plan -> { JarvisLog.i("Memory", "routed: plan (the planned list)"); replied(PlanAnswer.render(ws, clock::describe), source, model, wrote = false) }
                is EditPlan.Note -> note(text, source, model, plan.why)
                // 40/6.1 a what-if about today's timing is worked out by the phone itself (pure, read only, nothing is written and no date is chosen)
                is EditPlan.Ripple -> { JarvisLog.i("Memory", "routed: day ripple (worked out on the phone)"); replied(dayRipple(plan.what, plan.lateBy, plan.to), source, model, wrote = false) }
            }
        }
        return offload(text, source, "offloaded first: no model could read the request", captured = capture(text, source))
    }

    /**
     * 14/3.2 Asks Gemini to refresh the Basics: the request waits in the tray (once: not again while one waits or was sent within [Basics.REPEAT_GUARD_MS]). 30/4.3 It no longer copies the bundle and posts an
     * "Open Gemini" notification on its own: the request is one more thing waiting, shown on the Waiting for Gemini card, and the person's tap there (or the daily notification) carries it. True when a request was made now.
     */
    private fun askGeminiForBasics(why: String): Boolean {
        if (handOffHost == null) return false
        if (settings.waiting().any { it.text == Basics.REQUEST } || settings.pendingHandOffs().any { it.request == Basics.REQUEST && now - it.at < Basics.REPEAT_GUARD_MS }) return false
        addToTray(Basics.REQUEST, Source.WAKE, "basics refresh: $why", emptyList(), null)
        settings.basicsRequestedAt = now
        JarvisLog.i("Memory", "asked Gemini to refresh the basics ($why): waiting in the tray, on the Gemini card")
        return true
    }

    /**
     * 14/3.2 The person's "Refresh from Gemini": the same request, now, opening Gemini (the helper types it when allowed). Returns one line to tell them. The request is made even when one is waiting (it is
     * only not added twice).
     */
    fun refreshBasicsFromGemini(target: GeminiTarget = GeminiTarget.DEFAULT, open: Boolean = true): String {
        if (handOffHost == null) return "This device cannot open Gemini."
        val added = queueOnce(Basics.REQUEST, "basics refresh: asked from the phone") // 38/4.1
        settings.basicsRequestedAt = now
        return if (open) copyWaiting(interactive = true, target = target) else if (added) "Queued." else ALREADY_QUEUED // 36/1.3
    }

    private var talkJob: kotlinx.coroutines.Job? = null
    private var lastTalkId: String? = null
    private var lastTalkEnd = 0L

    /** 14/8.2 After a typed exchange: once nothing was said for [Talks.IDLE_MS] the talk is written (a newer line moves it later). */
    private fun scheduleTalkRecord() {
        talkJob?.cancel()
        talkJob = launchQuietly {
            kotlinx.coroutines.delay(Talks.IDLE_MS + 1_000L)
            recordTalks()
        }
    }

    /** A background step on the app's scope that logs a failure instead of throwing; without a main dispatcher (a unit test that did not set a scope) nothing is launched. */
    private fun launchQuietly(block: suspend () -> Unit): kotlinx.coroutines.Job? = try {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "a background step failed", e)
            }
        }
    } catch (e: IllegalStateException) {
        null
    }

    /**
     * 14/8 Writes the chat with Jarvis (typed and spoken) to long-term memory as `Talk` records, with no model request: the lines since the last one are grouped into talks (a silence of 30 minutes starts
     * another, [Talks.group]), each talk that has been quiet for [Talks.IDLE_MS] (or all of them with [force]: a hand-off, the end of a voice conversation) is bound to `shape.talk` with its lines, a one-line
     * summary, its source and the items it was about, and queued (so it is sent when the memory can be reached and never twice). Returns the id of the latest talk when it is still current (for `talk=` in a
     * hand-off), else null.
     */
    fun recordTalks(force: Boolean = false, hint: String? = null): String? {
        val current = { lastTalkId?.takeIf { now - lastTalkEnd < Talks.GAP_MS } }
        // 16/3.3: behind the wall talks reach memory as Captures, not as Talk records.
        if (!enabled || !settings.neo4jConfigured || wall) return current()
        // 22/4.4: one Talk record per thread (a thread is one talk), from the lines after its own `recordedUntil`; a thread is written once it has been quiet, or with [force].
        var wrote = false
        for (t in jarvis.chats.threads.value.filter { it.kind == ThreadKind.VOICE || it.kind == ThreadKind.TYPED }.sortedBy { it.startedAt }) {
            val lines = jarvis.chats.linesOf(t.id).filter { (it.role == Message.USER || it.role == Message.JARVIS) && it.time > t.recordedUntil && it.text.isNotBlank() }
                .map { Talks.Line(it.fromUser, it.text, it.time) }
            if (lines.isEmpty() || lines.none { it.fromUser }) continue
            if (!force && (jarvis.chats.voiceThread() == t.id || now - lines.last().at < Talks.IDLE_MS)) continue
            val g = lines
            val id = com.kbhatiya999.jarvis.core.memory.local.SaidWords.newId()
            val about = settings.talkAbout().filter { it.second >= g.first().at - Talks.GAP_MS && it.second <= g.last().at + Talks.IDLE_MS }.map { it.first }.distinct()
            val source = hint ?: if (t.kind == ThreadKind.VOICE) (if (g.first().fromUser) "voice" else "wake") else Talks.source(g)
            val b = Templates.bind(
                SkillParts.SHAPE_TALK, currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName(), "phone",
                mapOf("started" to g.first().at, "ended" to g.last().at, "source" to source, "summary" to Talks.summary(g), "lines" to Talks.linesOf(g), "about" to about), ids = listOf(id),
            )
            queue.add(com.kbhatiya999.jarvis.core.memory.local.QueuedWrite(id, "talk", b.statement, b.params, now))
            jarvis.chats.recordedThrough(t.id, g.last().at)
            settings.talksWrittenUntil = maxOf(settings.talksWrittenUntil, g.last().at)
            lastTalkId = id; lastTalkEnd = g.last().at; wrote = true
        }
        if (wrote) launchQuietly { flushQueue() }
        return current()
    }

    /**
     * 14/7 A brief of [kind] on the phone, unless it is too soon: the cooldown of its kind has not passed since the last run (then the last result is shown with its age and what changed since) and
     * [force] is false. It runs the same sequence Gemini runs, on the best model the person allows (heavy when "powerful models" is on, else the light ones), with [Briefs.CALLS] calls. With no
     * model or no memory to read it goes to the Gemini tray instead ([wanted] is the person's words). Every run is logged for tuning (14/7.5).
     */
    private suspend fun briefNow(kind: Briefs.Kind, source: Source, force: Boolean, wanted: String): Answer {
        val cooldownMin = settings.briefCooldownMinutes(kind)
        val cooldownMs = cooldownMin * 60_000L
        val last = settings.briefLast(kind)
        if (!force && last != null && !Briefs.canRun(last.at, now, cooldownMs)) {
            val text = Briefs.cachedReply(kind, last.text, last.at, now, cooldownMs, changesSince(last.at), jarvis.agent.clock::describe)
            if ((source == Source.TEXT || source == Source.NOTIFICATION)) jarvis.chats.add(jarvis.chats.current(), Message.JARVIS, text)
            jarvis.chats.note(Message.ROUTE, "shown from the last ${kind.title} · not run again: its cooldown is $cooldownMin min")
            return Answer.Replied(text, false)
        }
        val taskClass = if (settings.powerful) TaskClass.HEAVY else TaskClass.LIGHT
        val usable = usableProviders()
        val order = fallbackOrder(taskClass).filter { it.provider in usable }
        if (!settings.neo4jConfigured || !settings.graphReady || order.isEmpty()) return offload(wanted, source, "brief: this phone cannot run the ${kind.title} now", captured = capture(wanted, source))
        val done = try {
            tryEach(order, limit = 3, onFailed = { JarvisLog.w("Memory", "brief: ${it.model.provider.label} failed: ${it.error.brief}") }) { model ->
                val started = now
                working.value = "Running the ${kind.title}…"
                val r = runLocal(Briefs.request(kind), source, taskClass, model, RunKind.BRIEF, emptyList())
                val finished = now
                if (r.text.isNotBlank() && r.stopped == null) settings.saveBriefLast(kind, Briefs.Last(finished, r.text))
                settings.addBriefRun(Briefs.Run(kind.id, finished, "${model.provider.label} ${model.id}", r.toolCalls, ((finished - started) / 1000L).toInt(), r.wrote, cooldownMin, r.text.length))
                if (r.wrote) refreshWorkingSet()
                answered(r, source, taskClass, model)
            }
        } catch (e: GraphException) {
            noteGraphError(e)
            if (e.unreachable) graphDownAt = now
            null
        }
        if (done != null) return done
        return offload(wanted, source, "brief: no model could run the ${kind.title}", captured = capture(wanted, source))
    }

    /** The button's brief (Today): [force] ignores the cooldown. One run at a time, like every other. */
    suspend fun runBrief(kind: Briefs.Kind, source: Source = Source.TEXT, force: Boolean = true): Answer =
        runLock.withLock { briefNow(kind, source, force, "Run the ${kind.title}.") }

    /** What the person changed since [at], from what the chat says was saved ("Saved: Marked ... as done."): for the reply of a brief that is not run again. */
    private fun changesSince(at: Long): List<String> =
        jarvis.chats.noticesSince(at, "Saved: ").map { it.text.removePrefix("Saved: ").take(100) }

    /** 14/3.2 A Basics record newer than the last request means Gemini did it: say so in the chat once, with the time and who wrote it. */
    private fun confirmBasics(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet) {
        val asked = settings.basicsRequestedAt
        val at = ws.basicsAtMs ?: return
        if (asked <= 0 || at < asked) return
        settings.basicsRequestedAt = 0
        jarvis.chats.note(Message.DECISION, "Basics refreshed ${jarvis.agent.clock.describe(at)}" + (Basics.writer(ws.basicsBy)?.let { " by $it" } ?: "") + ".")
    }

    /**
     * 14/2.4 and 14/5.2 What the graph says about the item a planned talk is about ([PlanFacts]: why the talk is no longer true, its title, the words it came from, its repeat), or null when the graph
     * could not say (then the cache stands).
     */
    private suspend fun planFacts(aboutId: String): PlanFacts? {
        if (!settings.neo4jConfigured || !settings.graphReady) return null
        return try {
            val r = graph.run(PlanCheck.QUERY, JsonObject(mapOf("id" to JsonPrimitive(aboutId))))
            PlanCheck.facts(r.fields, r.rows.firstOrNull() ?: return null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Wake", "the plan could not be checked: ${e.message}")
            null
        }
    }

    /**
     * 14/5.4 and 14/5.5 A reminder talk ended with no answer: when the item repeats ([PlanFacts.repeatEveryMin]) and has repeats left, the next raise is planned (out of quiet hours) and the counter goes
     * down; with none left the person is told once that it stays on Today. Only for a reminder (action `remind`); a check-in does not repeat.
     */
    private suspend fun followUpUnanswered(aboutId: String) {
        val clock = jarvis.agent.clock
        val ws = currentWorkingSet()
        val intention = ws?.intentions?.firstOrNull { it.aboutId == aboutId }
        // 21/3.5 the view first: behind the wall the raised step already left the view (it was recorded as raised), so what it was comes from that entry; and a change the phone made to the item ends it.
        val raisedAction = if (wall) changes.all().lastOrNull { it.kind == ChangeKind.RAISED && it.target.id == aboutId }?.values?.get(PhoneChange.ACTION) else null
        val action = intention?.action ?: raisedAction
        if (action != null && action != "remind") return
        if (wall && changes.active().any { it.target.id == aboutId && it.kind in setOf(ChangeKind.DONE, ChangeKind.SKIPPED, ChangeKind.ACK_STEP, ChangeKind.CANCEL_STEP, ChangeKind.WORKING_ON_IT) && it.at > settings.wakeLog().lastSpokeAt - 60_000L }) return
        val facts = planFacts(aboutId) ?: return
        if (facts.gone != null) return
        val every = facts.repeatEveryMin ?: return
        val title = facts.title ?: intention?.about ?: return
        val cutoffMs = ws?.deadlines?.firstOrNull { it.id == aboutId }?.let { if (it.hard) it.dueMs else it.nudgeWindowMs ?: it.dueMs }
            ?: intention?.windowEndMs
            ?: changes.all().lastOrNull { it.target.id == aboutId }?.let { it.long(PhoneChange.WINDOW_END) ?: it.long(PhoneChange.DUE) }
        val next = ReminderFollowUp.afterAnswer(
            ReminderFollowUp.Reply.UNANSWERED,
            now,
            0L,
            every * 60_000L,
            facts.repeatLeft ?: 0,
            shift = { WakePlanner.firstAwake(it, wakeRules(), clock) },
            cutoffMs = cutoffMs,
        )
        if (next.planNext) {
            val vis = intention?.visibility ?: "normal"
            val about = "still waiting for your answer about $title"
            val applied = if (wall) PhoneEdits(changes, clock, { now }, "wake").followUp(aboutId, title, vis, about, next.atMs!!, every, next.repeatLeft, windowEndMs = cutoffMs)
            else EditWrites(graph, queue, clock, { now }, ws?.tz ?: clock.zoneName()).followUp(aboutId, title, vis, about, next.atMs!!, every, next.repeatLeft, windowEndMs = cutoffMs)
            if (applied.ok) {
                if (wall) { recomputeView(); schedulePhoneSend() }
                applied.planned?.let { if (!wall) patchPlanned(it); armExact(it) }
                jarvis.chats.note(Message.DECISION, "No answer about “$title”: " + applied.text)
                planNextWake()
            }
        } else if (next.sayRest) {
            jarvis.chats.note(Message.DECISION, "I asked about “$title” and heard nothing back: I will leave it on Today now.")
        }
    }

    private fun loadJournalAsk(): JournalAsk? = try {
        settings.journalAskJson?.let { raw ->
            val o = kotlinx.serialization.json.Json.parseToJsonElement(raw) as JsonObject
            val text = (o["text"] as? JsonPrimitive)?.contentOrNull ?: return null
            JournalAsk(
                text, (o["mood"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                (o["source"] as? JsonPrimitive)?.contentOrNull ?: "chat", (o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: 0L,
            )
        }
    } catch (e: Exception) { null }

    private fun setJournalAsk(ask: JournalAsk?) {
        journalAsk.value = ask
        settings.journalAskJson = ask?.let {
            buildJsonObject {
                put("text", it.text); put("source", it.source); put("at", it.at.toString())
                put("mood", JsonArray(it.mood.map { m -> JsonPrimitive(m) }))
            }.toString()
        }
    }

    /**
     * 10/6.2: the person's answer to "journal entry?". Private or Normal writes the entry with that visibility (the words exactly as said, no raw copy); Not a journal keeps the same words as
     * a note for Gemini to file. Returns one line to tell the person.
     */
    suspend fun answerJournalAsk(choice: JournalChoice): String {
        val ask = journalAsk.value ?: return "There is nothing waiting to be kept."
        return when (choice) {
            JournalChoice.PRIVATE, JournalChoice.NORMAL -> {
                val r = journal(ask.text, ask.mood, if (choice == JournalChoice.PRIVATE) "private" else "normal", ask.source)
                if (r.ok) setJournalAsk(null)
                r.text
            }
            JournalChoice.NOT_A_JOURNAL -> {
                val id = keepAsNote(ask.text, if (ask.source == "voice") Source.VOICE else Source.TEXT, "not a journal entry")
                setJournalAsk(null)
                if (id != null) "Kept as a note, queued for Gemini to file." else "Kept on the phone as a note, queued for Gemini to file; it reaches your memory when the connection is back."
            }
        }
    }

    /**
     * 11/3.6: text shared into Jarvis from another app (Share on a Gemini answer, then Jarvis): kept as said and queued for Gemini to file, like [note]. Returns the line for the person.
     */
    suspend fun keepShared(text: String): String {
        val words = text.trim().take(GeminiDrive.SHARED_MAX_CHARS)
        if (words.isEmpty()) return "There was nothing to keep."
        if (!enabled) return "Memory is not set up yet, so nothing was kept."
        // 21/3.6 behind the wall the shared text becomes a Capture (it used to reach the tray only), with an entry that shows it waiting.
        if (wall) {
            val talk = com.kbhatiya999.jarvis.core.Talk(now).apply { where = "shared from another app"; endTurn(now, "Shared from another app: $words", "") }
            recordCapture(talk, ChangeKind.NOTE, "chat", ChangeTarget(null, "note", words.take(60)), words)
            captureTalk(talk)
            return "Kept in your inbox: Gemini files it."
        }
        val id = keepAsNote(words, Source.TEXT, "shared from another app")
        return if (id != null) "Kept, and queued for Gemini to file." else "Kept on the phone and queued for Gemini to file; it reaches your memory when the connection is back."
    }

    fun keepSharedAsync(text: String, done: (String) -> Unit) { jarvis.scope.launch { done(keepShared(text)) } }

    /**
     * 13/3.2 Gemini's last answer, read from the page by the Gemini helper: shown in the chat as a Jarvis line with a caption, nothing else (not saved, no request, not logged beyond its length).
     */
    fun geminiAnswered(text: String, web: Boolean = true) {
        val body = text.trim()
        if (body.isEmpty()) return
        jarvis.chats.add(jarvis.chats.current(), Message.JARVIS, GeminiDrive.replyLine(body))
        jarvis.chats.note(Message.ROUTE, "read from Gemini ${if (web) "on the web" else "in the app"} · not saved · ${body.length} characters")
        JarvisLog.i("GeminiReply", "shown in the chat (${body.length} characters)")
    }

    /** 13/6.1 What the Gemini helper did (its one-line summary, or why it stopped), as a caption in the chat; the notification says it too. No model request, nothing saved. */
    fun geminiHelperSaid(line: String) {
        if (line.isBlank()) return
        jarvis.chats.note(Message.ROUTE, "Gemini helper · " + line.trim())
    }

    /** 11/3.2: opens the Gemini app and starts Gemini Live. */
    fun talkInGemini(): String = handOffHost?.talkInGemini() ?: "This device cannot open Gemini."

    /** 14/9.1 The mic button: Gemini opens (the app or the web, as the switch says) with its microphone listening. */
    fun micInGemini(target: GeminiTarget = GeminiTarget.DEFAULT): String = handOffHost?.micInGemini(target) ?: "This device cannot open Gemini."

    /** [answerJournalAsk] from the screen: runs it and reports the line when done. */
    fun answerJournalAskAsync(choice: JournalChoice, done: (String) -> Unit = {}) {
        jarvis.scope.launch { done(answerJournalAsk(choice)) }
    }

    /** Saves [words] as said and queues them for Gemini to file. Returns the Event's id, or null when it is still waiting in the outbox. */
    private suspend fun keepAsNote(words: String, source: Source, why: String): String? {
        val id = capture(words, source, idWhenQueued = true)
        addToTray(words, source, "kept: $why", listOf("kept on the phone as said; Gemini files it"), id)
        if (id != null) refreshWorkingSet()
        return id
    }

    /**
     * 10/1.1: something new to keep (a hurdle, a lesson, a fact). The words are saved as said before anything else, so the phone can use them as context at once ("Said lately"),
     * and the request waits in the tray for Gemini to file it properly. Nothing is marked or acted on here.
     */
    private suspend fun note(text: String, source: Source, model: ModelRef, why: String): Answer {
        val id = keepAsNote(text, source, why)
        val line = if (id != null) "Saved, and queued for Gemini to file." else "Saved on the phone and queued for Gemini to file; it reaches your memory when the connection is back."
        return replied(line, source, model, wrote = id != null)
    }

    /** What a set of changes came to: a line for each (what was done, or why not), whether anything was written, and whether a write waits in the outbox. */
    private class EditsMade(val lines: List<String>, val wrote: Boolean, val queued: Boolean)

    /** Makes the changes of an edit and answers in the phone's own words (no second request): what it did, or why it could not. */
    private suspend fun act(calls: List<ToolCall>, candidates: List<Candidate>, text: String, source: Source, model: ModelRef, ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): Answer {
        val made = applyCalls(calls, candidates, text, source, ws)
        return replied(made.lines.joinToString(" "), source, model, made.wrote)
    }

    /**
     * Makes each call in order: the typed edits through [EditWrites], the quiet, the journal and the screen the phone does itself. The one place changes are made, for a model's tool calls
     * ([act]) and for a tap that needs no model ([editNow]) alike (09/2.6). The cache shows each change at once; the next read of memory confirms it.
     */
    private suspend fun applyCalls(calls: List<ToolCall>, candidates: List<Candidate>, text: String, source: Source, ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): EditsMade {
        val byId = candidates.associateBy { it.id }
        val tz = ws?.tz ?: jarvis.agent.clock.zoneName()
        // 21/3.3 and 21/3.4: behind the wall the changes are recorded in the phone's change log (never written to real records); otherwise they are written as before.
        val shift = { t: Long -> WakePlanner.firstAwake(t, wakeRules(), jarvis.agent.clock) }
        val writes: EditSink = if (wall) PhoneEdits(changes, jarvis.agent.clock, { now }, if (source == Source.TEXT && text.isEmpty()) "today" else "chat", settings.workingGapMinutes * 60_000L, shift, { Contract.supports(currentWorkingSet()?.handshake, Contract.F_RESULT_FOR_DATE) })
        else EditWrites(graph, queue, jarvis.agent.clock, { now }, tz, settings.workingGapMinutes * 60_000L, shift)
        var captured: String? = null
        val lines = ArrayList<String>()
        var wrote = false
        var queued = false
        for (call in calls) {
            when (call.name) {
                PhoneTools.QUIET_UNTIL -> {
                    val until = quietUntilLocal(PhoneTools.arg(call, "until"))
                    lines += if (until != null) "Quiet until ${jarvis.agent.clock.describe(until)}: I will not speak up on my own before then." else "I could not read that time for the quiet, so nothing changed."
                    continue
                }
                EditTools.SHOW_SCREEN -> {
                    val name = PhoneTools.arg(call, "screen")
                    val opened = showScreen(name)
                    val label = Screens.parse(name)?.let(Screens::label) ?: "that item"
                    lines += if (opened) "Opened $label." else "I do not have a screen called “$name”."
                    continue
                }
                EditTools.REORGANISE -> {
                    lines += reorganiseByVoice(PhoneTools.arg(call, "op"), PhoneTools.arg(call, "id"), PhoneTools.arg(call, "to"), byId)
                    continue
                }
                EditTools.JOURNAL -> {
                    // 10/6.1: never guess that it is a journal entry, and never choose who may read it: ask first. Nothing is written until the answer.
                    val words = PhoneTools.arg(call, "text").trim()
                    if (words.isEmpty()) { lines += "There was nothing to write in the journal."; continue }
                    setJournalAsk(JournalAsk(words, moodWords(PhoneTools.arg(call, "mood")), if (source == Source.VOICE) "voice" else "chat", now))
                    lines += if (source == Source.VOICE) "Should I keep that in your journal as private, or as normal? Or is it not a journal entry?"
                    else "Is that a journal entry? Choose below: Private, Normal, or Not a journal."
                    continue
                }
            }
            val effectiveCall = if (call.name == EditTools.REMIND && PhoneTools.arg(call, "due_kind").isBlank() &&
                (ReminderFollowUp.isReadyByText(text) || ReminderFollowUp.isReadyByText(PhoneTools.arg(call, "text")))
            ) {
                call.copy(arguments = JsonObject(call.arguments + ("due_kind" to JsonPrimitive("hard"))))
            } else call
            val applied = writes.apply(effectiveCall, byId, currentWorkingSet()?.intentions.orEmpty()) {
                captured ?: capture(text, source, idWhenQueued = true).also { captured = it }
            }
            lines += applied.text
            if (applied.ok) {
                wrote = true
                (applied.planned?.aboutId ?: applied.cancelled ?: applied.reported?.first)?.let { settings.addTalkAbout(it, now) }
                if (applied.queued) queued = true
                // 21/2.2 behind the wall the log is the memory of these changes (the view is the overlay); the old patches are for the wall-off way only.
                applied.planned?.let { if (!wall) patchPlanned(it); armExact(it) }
                applied.cancelled?.let { if (!wall) dropPlanned(it); jarvis.agent.timedReminders.cancelForAbout(it) }
                applied.reported?.let { (id, outcome) -> if (!wall) patchReported(id, outcome) }
                jarvis.chats.note(Message.DECISION, (if (wall) "Noted on the phone: " else "Saved: ") + applied.text)
            }
        }
        if (wrote) {
            if (wall) { recomputeView(); schedulePhoneSend() }
            planNextWake()
            // What was patched is confirmed by reading memory again, unless a write is waiting in the queue (the read would not show it yet).
            if (!queued && !wall) refreshWorkingSet()
        }
        return EditsMade(lines, wrote, queued)
    }

    private fun moodWords(s: String): List<String> = s.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }

    /** What a change made without a model came to: [text] says what was done, or why not (09/2.6). */
    data class EditNowResult(val ok: Boolean, val text: String)

    /**
     * Makes typed changes (postpone, mark, cancel a step) for a tap on a screen: no model, no chat reply, the very same writes, queue and cache patching as the edit lane. One skill run at a
     * time, like every other: it waits for a request in progress.
     */
    suspend fun editNow(calls: List<ToolCall>, candidates: List<Candidate>): EditNowResult = runLock.withLock {
        val allowed = setOf(EditTools.POSTPONE, EditTools.MARK, EditTools.CANCEL_TALK)
        if (calls.isEmpty() || calls.any { it.name !in allowed }) return@withLock EditNowResult(false, "That change needs a model.")
        // 21/3.3 behind the wall a tap is recorded on the phone and needs no connection; otherwise the memory is written, so it must be connected.
        if (!wall && (!settings.neo4jConfigured || !settings.graphReady)) return@withLock EditNowResult(false, "Your memory is not connected, so nothing was changed.")
        val made = applyCalls(calls, candidates, "", Source.TEXT, currentWorkingSet())
        EditNowResult(made.wrote, made.lines.joinToString(" "))
    }

    private fun tool(name: String, vararg args: Pair<String, String>) = ToolCall("tap", name, JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) }))

    /** A tick on Today: [outcome] is done, skipped, partial or missed. The item's reminder ends with done or skipped. */
    suspend fun tick(item: Candidate, outcome: String = "done"): EditNowResult =
        editNow(listOf(tool(EditTools.MARK, "id" to item.id, "outcome" to outcome, "note" to "$outcome, from Today")), listOf(item)).also { if (it.ok) recordActed(item.id, item.title) }

    /** "Later" on Today: the item's step moves to [atMs] (a time from [LaterChoices]). */
    suspend fun later(item: Candidate, atMs: Long): EditNowResult =
        editNow(listOf(tool(EditTools.POSTPONE, "id" to item.id, "until_ms" to atMs.toString(), "reason" to "moved from Today")), listOf(item)).also { if (it.ok) recordActed(item.id, item.title) }

    /** "Cancel reminder" on Today: the item stays, its planned step ends. */
    suspend fun cancelReminder(item: Candidate): EditNowResult =
        editNow(listOf(tool(EditTools.CANCEL_TALK, "id" to item.id)), listOf(item))

    /** The cache shows how an item went at once: a routine is reported, a done deadline leaves the list. The next read confirms. */
    private fun patchReported(id: String, outcome: String) = patchWs { ws ->
        val routines = ws.list("routines").map { o -> if (o.str("id") == id) JsonObject(o + ("reported" to JsonPrimitive(outcome))) else o }
        val deadlines = ws.list("deadlines").filterNot { outcome == "done" && it.str("id") == id }
        ws.copy(sections = JsonObject(ws.sections + ("routines" to JsonArray(routines)) + ("deadlines" to JsonArray(deadlines))))
    }

    /** The cache shows a re-timed or new step at once; the next read of memory confirms it. */
    private fun patchPlanned(i: com.kbhatiya999.jarvis.core.memory.local.Intention) = patchWs { ws ->
        ws.copy(intentions = (ws.intentions.filterNot { it.aboutId == i.aboutId } + i).sortedBy { it.dueMs })
    }

    /** 12/4.1 A reminder the person asked for also gets an exact phone timer: it speaks at that time whatever the limits are, and the planner leaves the step alone. */
    private fun armExact(i: com.kbhatiya999.jarvis.core.memory.local.Intention) {
        if (i.action != "remind") return
        jarvis.agent.timedReminders.armForStep(i.reason.ifBlank { i.about }, i.dueMs, i.moveId, i.aboutId)
    }

    private fun dropPlanned(aboutId: String) = patchWs { ws -> ws.copy(intentions = ws.intentions.filterNot { it.aboutId == aboutId }) }

    /** An edit lane answer: into the chat for a typed request, with its caption (what ran, and that it was one quick request). */
    private fun replied(text: String, source: Source, model: ModelRef, wrote: Boolean): Answer {
        if ((source == Source.TEXT || source == Source.NOTIFICATION) && text.isNotBlank()) jarvis.chats.add(jarvis.chats.current(), Message.JARVIS, text)
        jarvis.chats.note(Message.ROUTE, "ran here on ${model.provider.label} ${model.id} · quick edit · 1 request" + if (wrote) " · saved" else "")
        return Answer.Replied(text, wrote)
    }

    /**
     * Offload first: the request waits in the tray with the others, and the person is given the way to send them: a card in the chat for a typed request (carrying the whole bundle, so one
     * tap offloads everything pending), a copied bundle and an "Open Gemini" notification for a spoken one. Jarvis stays on top: it reads memory afterwards and says what changed.
     */
    private fun offload(text: String, source: Source, why: String, saved: List<String> = emptyList(), captured: String? = null): Answer {
        if (handOffHost == null) return Answer.UseVoice("this device cannot open Gemini")
        // 16/6.3: behind the wall a talk's question goes to Gemini with the talk, when it ends.
        voiceAsk?.takeIf { wall && source == Source.VOICE }?.let { return withTalk(it.talk, it.words, why) }
        addToTray(text, source, why, saved, captured)
        val now = jarvis.agent.clock.nowForPrompt()
        jarvis.chats.note(Message.HANDOFF, HandOff.bundle(HandOff.bundled(settings.waiting(), now), now))
        if (source == Source.TEXT || source == Source.NOTIFICATION) return Answer.HandOffCard(HandOff.bundle(HandOff.bundled(settings.waiting(), now), now))
        // A spoken request: nobody can tap a card now, so copy the bundle and offer an "Open Gemini" notification.
        return Answer.HandedOff(copyWaiting(interactive = false))
    }

    private fun handOff(text: String, source: Source, why: String, saved: List<String> = emptyList(), captured: String? = null): Answer =
        offload(text, source, why, saved, captured)

    /** 16/6.3: [words] are kept on [talk] for Gemini ([TalkHandOff.Ask]); [captureTalk] hands them off with the talk. */
    internal fun withTalk(talk: com.kbhatiya999.jarvis.core.Talk, words: String, why: String): Answer {
        talk.forGemini = TalkHandOff.add(talk.forGemini, TalkHandOff.Ask(words.trim(), why))
        jarvis.chats.note(Message.ROUTE, "goes to Gemini with this talk when it ends · $why")
        JarvisLog.i("Memory", "a talk's question goes to Gemini with the talk ($why)")
        return Answer.WithTalk(why)
    }

    /**
     * 16/6.3: the talk was captured as [c] and asked for Gemini: one hand-off with the owner's words, the Capture's id and the mind's notes. The
     * app is not in front after a talk, so it is copied with an "Open Gemini" notification, and a card in the chat carries it too. Without a
     * way to open Gemini the talk is only listed as ready (16/6.2).
     */
    private fun handOffTalk(c: Inbox.Capture, talk: com.kbhatiya999.jarvis.core.Talk) {
        val host = handOffHost ?: return changesReady(ChangesReady.of(c, Questions.mark(talk.proposals), c.endedAt))
        // 36/3.1 The talk waits in the tray with the rest (the same request, why and context the hand-off would carry) and a notification opens the Gemini tab, the one place that hands it over.
        val (request, why, saved) = TalkHandOff.parts(talk.forGemini, c.id, talk.notes)
        handOffStarted() // 30/4.3 the person asked Gemini in the talk
        addToTray(request, Source.VOICE, why, saved, c.id)
        host.offerTab(settings.waiting().size)
        jarvis.chats.note(Message.ROUTE, "from your talk · waiting to be handed over")
        JarvisLog.i("Memory", "talk queued for the hand-off with ${talk.forGemini.size} question(s) and its notes")
    }

    private fun defer(text: String, source: Source, reason: String): Answer {
        settings.setDeferred(settings.deferred() + DeferredRequest(text, source, now))
        // Free quota is per key, and the other keys of a provider were tried before this (see FreeLlm's key rotation): what is left to say is that they are all used up.
        val hint = if ("quota" in reason) " Every saved key is out of limit for now; another account's key (up to $MAX_KEYS per provider) would add its own." else ""
        jarvis.chats.note(Message.DECISION, "Waiting: $reason. I will try again when the app opens; nothing was saved.$hint")
        return Answer.Deferred(reason)
    }

    /** 33/4.4 When a read last saw one of the phone's entries settled (0 before any): a hand-off counts as answered when this is after it. */
    internal var lastSettledAt = 0L

    /** 33/6.1 Whether the loop with Gemini closes, from what the phone already holds (no write). */
    fun loopHealth(): LoopHealth.Report {
        val ws = currentWorkingSet()
        return LoopHealth.of(ws?.ready == true, ws?.handshake, ws?.sync, changes.all(), lastSettledAt, now, LoopHealth::ago)
    }

    /** The app came to the front: run what was waiting, and see what the Gemini app did since a hand-off. */
    fun onAppOpened() {
        if (!enabled) return
        jarvis.scope.launch {
            try {
                captureTypedThreads() // 22/3.6: a typed chat the app was closed on
                flushQueue()
                // 33/4.4 + 46/1.3 back from a hand-off or with queued sync work: read now whatever the copy's age, so what Gemini applied shows at once
                if (settings.pendingHandOffs().isNotEmpty() || settings.handedOverReady().isNotEmpty() || backlog().any) refreshWorkingSet() else refreshIfStale(5 * 60_000L)
                planNextWake()
                retestResting()
                retryDeferred()
                checkHandOffs()
                remindTray()
                if (settings.geminiTestToken != null && now - settings.geminiTestAt < TEST_WAIT_MS) checkGeminiTest()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "on open failed", e)
            }
        }
    }

    /** Runs what could not run earlier, if it can run here now. Call when the app comes to the front. */
    suspend fun retryDeferred() {
        val items = settings.deferred().filter { now - it.at < DEFER_MAX_AGE_MS }
        if (items.isEmpty()) return
        settings.setDeferred(emptyList())
        for (d in items) {
            val route = Router.route(input(d.source, TaskClass.LIGHT))
            if (route is Route.Local) ask(d.request, d.source)
            else settings.setDeferred(settings.deferred() + d)
        }
    }

    /**
     * After a hand-off the phone gets no message back: it reads the graph. If the Gemini app wrote anything since, say so;
     * if nothing appeared after a while, ask whether the paste happened. Call when the app comes to the front.
     */
    suspend fun checkHandOffs() {
        val pending = settings.pendingHandOffs()
        if (pending.isEmpty() || !settings.neo4jConfigured) return
        val since = pending.minOf { it.at }
        val r = try {
            graph.run(
                // Only what Gemini wrote counts: the phone's own captures and outcomes (by 'phone…') are not an answer to the hand-off.
                // 33/4.4 the apply scripts write Moves (later, follow_up, raised, ack, cancel) and settle PhoneChanges, not only Events: each counts as an answer
                "CALL { MATCH (e:Event) WHERE e.at >= datetime({epochMillis: \$ms}) AND e.type <> 'observation' AND (e.by IS NULL OR NOT e.by STARTS WITH 'phone') " +
                    "RETURN e.at AS at, e.title AS title UNION ALL MATCH (m:Move)-[:ABOUT]->(n) WHERE m.at >= datetime({epochMillis: \$ms}) AND m.by STARTS WITH 'gemini' " +
                    "RETURN m.at AS at, m.action + ': ' + coalesce(n.title, n.name, n.id) AS title UNION ALL MATCH (p:PhoneChange) WHERE p.settled_at >= datetime({epochMillis: \$ms}) " +
                    "RETURN p.settled_at AS at, p.status + ': ' + coalesce(p.target_title, p.kind) AS title } RETURN title ORDER BY at LIMIT 6",
                buildJsonObject { put("ms", since) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        when {
            r.rows.isEmpty() && lastSettledAt >= since -> { // 33/4.4 the read already settled entries since the hand-off (an older skill writes no settled_at)
                jarvis.chats.note(Message.DECISION, "Gemini applied what this phone sent since the hand-off. My copy now matches your memory.")
                settings.clearPendingHandOffs()
            }
            r.rows.isNotEmpty() -> {
                val titles = r.strings("title").joinToString("; ") { it.take(140) }
                jarvis.chats.note(Message.DECISION, "Since the hand-off, memory has ${r.rows.size} new entr${if (r.rows.size == 1) "y" else "ies"}: $titles")
                settings.clearPendingHandOffs()
                refreshWorkingSet()
            }
            now - since > HANDOFF_WAIT_MS -> {
                jarvis.chats.note(Message.DECISION, "Nothing new in memory since the hand-off to Gemini (${jarvis.agent.clock.describe(since)}). Did you paste and send it?")
                settings.clearPendingHandOffs()
            }
        }
    }

    // ---- speaking up on its own (docs/v3/03-android-thin-client.md, "Jarvis wakes itself")

    /** Set by the platform: what the phone senses, and how a talk reaches the person when it cannot be spoken. Null on iOS (on hold). */
    var proactiveHost: ProactiveHost? = null

    /** The next look around, as armed now (the screens show it); null when speaking up is off or nothing is armed yet. */
    val nextWake = com.kbhatiya999.jarvis.core.Watchable<WakePlan?>(null)

    /** The rules for speaking up unasked: the person's settings and active mode's quiet hours. */
    private fun wakeRules() = WakeRules(
        enabled = settings.proactive && settings.neo4jConfigured,
        quietHours = jarvis.active.quietHours,
        quietRanges = jarvis.active.quietRanges,
        // 42/1.1 Morning check-in runs inside the morning band (06:00-12:00) via unlock signals and AlarmManager checkpoints.
        morning = jarvis.active.morningPlan,
        // 30/5.1 and 30/4.3 the evening wrap and the one daily notice about the Gemini backlog share the sort time (default 20:30); the wake runs for either
        eveningHour = if (jarvis.active.eveningLookBack || settings.changesReadyNotice) jarvis.active.eveningHour else null,
        eveningMinute = jarvis.active.eveningMinute,
        floorMs = settings.floorHours * 3_600_000L,
        minGapMs = jarvis.active.cooldownSeconds * 1000L,
        dailyCap = settings.dailyCap,
    )

    /** With powerful models on, a quiet night with a pile to sort: when (2:30 tonight), or null. */
    private fun nightSortAt(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): Long? {
        if (!settings.powerful || ws == null) return null
        val pile = ws.unsortedRaw + ws.unsortedInbox
        val old = ws.oldestUnsortedMs?.let { now - it > 2 * 86_400_000L } ?: false
        if (pile < NIGHT_SORT_PILE && !old) return null
        val clock = jarvis.agent.clock
        var t = now + 60_000
        repeat(2 * 24 * 4) { if (clock.hour(t) == 2) return t + 30 * 60_000L; t += 15 * 60_000L }
        return null
    }

    /** Small Win #9: Active Day Mode (`Office`, `WFH`, `Weekend`) for today's calendar date. */
    fun currentDayMode(): DayMode {
        val today = jarvis.agent.clock.localDate(now)
        val isoDow = RoutineSchedule.Day.parse(today)?.isoDow ?: 1
        return if (settings.dayModeConfirmedFor(today)) settings.dayModeFor(today, isoDow)
        else currentWorkingSet()?.activeDayMode(now) ?: DayMode.defaultForIsoDow(isoDow)
    }

    fun isDayModeConfirmedToday(): Boolean =
        settings.dayModeConfirmedFor(jarvis.agent.clock.localDate(now)) ||
            currentWorkingSet()?.activeDayMode(now) != null

    /** 65/1.2 True once morning wake time has arrived (or morning check-in already fired today). */
    fun afterMorningWake(): Boolean {
        val today = jarvis.agent.clock.localDate(now)
        if (settings.morningDay == today) return true
        val startOfDayMs = jarvis.agent.clock.parseLocal("${today}T00:00") ?: return false
        val nowMin = ((now - startOfDayMs) / 60_000L).toInt().coerceIn(0, 1439)
        val isoDow = RoutineSchedule.Day.parse(today)?.isoDow ?: 1
        val wakeMin = effectiveAnchors().filter { it.on(isoDow) && it.kind == "wake" }.minOfOrNull { it.atMin } ?: (Morning.START_HOUR * 60)
        return nowMin >= wakeMin
    }

    private suspend fun persistDirectDayMode(mode: DayMode, today: String, source: String, reason: String): Long? {
        if (!settings.neo4jConfigured || !settings.graphReady) return null
        val t0 = jarvis.platform.nowMillis()
        val expiresMs = (jarvis.agent.clock.parseLocal("${today}T23:59") ?: t0) + 60_000L
        val w = TieredWall.buildDirectDayModeWrite(
            changeId = "tier-a:day_mode:${today}:$t0",
            mode = mode,
            dateStr = today,
            source = source,
            reason = reason,
            nowMs = t0,
            expiresMs = expiresMs,
        )
        return try {
            val res = graph.run(w.statement, w.params, write = true)
            val dt = (jarvis.platform.nowMillis() - t0).coerceAtLeast(1L)
            if (res.rows.isNotEmpty()) {
                val syncVer = (res.rows.firstOrNull()?.getOrNull(1) as? kotlinx.serialization.json.JsonPrimitive)?.longOrNull
                JarvisLog.i("TieredWall", "Tier A DayMode=${mode.id} saved in ${dt}ms (sync=$syncVer) -> :State + :PhoneChange(applied)")
                dt
            } else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is GraphException && !e.unreachable && e.message == WalledGraph.REFUSAL) null
            else {
                queue.add(w)
                JarvisLog.w("TieredWall", "Tier A DayMode=${mode.id} offline; queued direct write", e)
                null
            }
        }
    }

    fun setDayMode(mode: DayMode): String {
        val today = jarvis.agent.clock.localDate(now)
        settings.setDayMode(mode, today)
        planNextWake()
        scope.launch {
            val dt = persistDirectDayMode(mode, today, "review", "Day Mode switched to ${mode.label} in Review")
            if (dt != null) jarvis.chats.note(Message.ROUTE, "tier A day mode · ${mode.label} (${dt}ms)")
        }
        return "Day mode set to ${mode.label} (syncing directly)."
    }

    fun voiceSetDayMode(raw: String, done: ((String) -> Unit)? = null): String {
        val parsed = DayMode.parse(raw) ?: run {
            val err = "Could not understand Day Mode \"$raw\". Choose Office, WFH, or Weekend."
            done?.invoke(err)
            return err
        }
        val today = jarvis.agent.clock.localDate(now)
        settings.setDayMode(parsed, today)
        planNextWake()
        val msg = "Done: today's Day Mode is now ${parsed.label}." +
            if (parsed != DayMode.OFFICE) " Office-commute routines are suppressed for today." else ""
        if (done != null) {
            scope.launch {
                val dt = persistDirectDayMode(parsed, today, "voice", raw)
                val suffix = if (dt != null) " (saved directly in ${dt}ms)" else " (queued for direct sync)"
                jarvis.chats.note(Message.ROUTE, "tier A day mode · ${parsed.label}$suffix")
                done("$msg$suffix Confirm briefly aloud to the user and continue.")
            }
        }
        return msg
    }

    /** 30/2.3 Today's routine slots for the working set [ws] (empty when it is null or was read on another day): derived on the phone from the routines' schedules, never written to the graph. */
    private fun todaySlots(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): List<RoutineSchedule.Slot> {
        ws ?: return emptyList()
        val clock = jarvis.agent.clock
        val today = clock.localDate(now)
        val start = clock.parseLocal("${today}T00:00") ?: return emptyList()
        return RoutineSchedule.slots(ws, today, start, clock::localDate, effectiveAnchors(), settings.freeFromHour, settings.sleepHours)
    }

    /** 42/2.1 Effective daily anchors: local phone edits merged over `Person.anchors` and `Basics.payload.anchors`. */
    fun effectiveAnchors(): List<Basics.Anchor> {
        val ws = currentWorkingSet()
        return Basics.mergeAnchors(settings.phoneAnchors(), ws?.anchors.orEmpty(), ws?.personAnchors.orEmpty())
    }

    /** 42/2.1 Today's resolved approximate time bands from [effectiveAnchors], `sleepHours`, and `freeFromHour`. */
    fun resolvedBands(): List<LivingDay.BandWindow> {
        val isoDow = RoutineSchedule.Day.parse(jarvis.agent.clock.localDate(now))?.isoDow ?: 1
        return LivingDay.bands(
            effectiveAnchors(),
            isoDow,
            settings.sleepHours.takeIf { it > 0 },
            settings.freeFromHour.takeIf { it > 0 },
        )
    }

    /**
     * 42/2.1 Persists phone-edited daily [anchors] locally, refreshes wake timers, and syncs to Neo4j respecting the inbox wall:
     * behind the wall it records a `NOTE` + `Capture` for Gemini to set `Person {id: 'me'}.anchors`; when the wall is off it writes `Person {id: 'me'}.anchors` directly.
     */
    fun savePhoneAnchors(anchors: List<Basics.Anchor>): String {
        settings.savePhoneAnchors(anchors)
        planNextWake()
        if (!enabled || !settings.neo4jConfigured || !settings.graphReady) {
            return "Saved ${anchors.size} daily anchor(s) on this phone."
        }
        val json = if (anchors.isEmpty()) "[]" else Basics.anchorsToJson(anchors)
        if (!wall) {
            val cypher = "MERGE (p:Person {id: 'me'}) SET p.anchors = \$anchors, p.updated_at = datetime({epochMillis: \$at}) RETURN p.id AS id"
            val params = kotlinx.serialization.json.buildJsonObject {
                put("anchors", JsonPrimitive(json))
                put("at", JsonPrimitive(now))
            }
            scope.launch {
                try {
                    graph.run(cypher, params, write = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    queue.add(com.kbhatiya999.jarvis.core.memory.local.QueuedWrite("person-anchors", "person-anchors", cypher, params, now))
                }
            }
            return "Saved ${anchors.size} daily anchor(s) and updated memory."
        }
        val msg = "Set daily anchors on Person {id: 'me'}.anchors to $json (preserve in Basics.payload.anchors)."
        val proposal = Proposals.Proposal(
            Proposals.Action.EDIT,
            "Update daily anchors",
            "Person: me",
            null,
            null,
            msg,
            sure = true,
            why = "daily anchors edited on phone",
            confirmed = msg,
        )
        val talk = com.kbhatiya999.jarvis.core.Talk(now).apply {
            where = "day plan"
            proposals = listOf(proposal)
            endTurn(now, msg, "")
        }
        recordCapture(talk, ChangeKind.NOTE, "day_plan", ChangeTarget("me", "Person", "Daily anchors"), msg, mapOf("anchors" to json))
        val endedAt = now
        scope.launch {
            val c = Inbox.of(talk, endedAt) ?: return@launch
            captures.add(c)
            changesReady(ChangesReady.of(c, Questions.mark(talk.proposals), endedAt))
        }
        return "Saved ${anchors.size} daily anchor(s) on this phone; queued to sync to Gemini."
    }

    // ---- 40/6.1 to 40/6.3 the living day: worked out backwards from the anchors, readiness checks, the deadline sentinel (all local, nothing is written to the graph)

    private fun dayStart(): Long? = jarvis.agent.clock.parseLocal("${jarvis.agent.clock.localDate(now)}T00:00")

    /** "20:00": the clock time of [ms] on its day (for the words of a readiness check and the day block). */
    fun hhmmOf(ms: Long): String = LivingDay.hhmm(((ms - (dayStart() ?: 0L)) / 60_000L).toInt())

    /** What an item or an anchor needs first and what is in its way, by id, else by its title (the catalogue copy, 40/2.2). */
    private fun needsLookup(): (String?, String) -> LivingDay.Needs {
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty().filter { !it.archived }
        val byId = cat.associateBy { it.id }
        return { id, label ->
            val l = label.trim()
            val e = id?.let { byId[it] } ?: cat.firstOrNull { it.title.equals(l, ignoreCase = true) }
                ?: cat.firstOrNull { l.length >= 3 && it.title.length >= 3 && (it.title.contains(l, ignoreCase = true) || l.contains(it.title, ignoreCase = true)) && it.kinds.any { k -> k == "Routine" || k == "Task" || k == "Appointment" } }
            LivingDay.Needs(e?.needs.orEmpty(), e?.blockedBy.orEmpty())
        }
    }

    /** 40/6.1 The day's facts: the anchors of the working set, today's appointments, routine slots with a time and planned steps, the clock and the person's sleep length and free-from hour. Null before anything was read. */
    fun dayInput(): LivingDay.Input? {
        val ws = currentWorkingSet() ?: return null
        val start = dayStart() ?: return null
        val clock = jarvis.agent.clock
        val day = RoutineSchedule.Day.parse(clock.localDate(now)) ?: return null
        fun min(ms: Long) = ((ms - start) / 60_000L).toInt()
        val dayMs = 86_400_000L
        val blocks = ArrayList<LivingDay.Block>()
        ws.appointments.forEach { a -> val at = a.atMs ?: return@forEach; if (at in start until start + dayMs) blocks += LivingDay.Block(a.id, a.title, min(at), min(at + Lookahead.APPOINTMENT_DEFAULT_MS), LivingDay.BlockKind.APPOINTMENT, prepLeadMin = a.prepLeadMin) }
        todaySlots(ws).filter { it.open && it.startMs != null && it.startMs >= start }.forEach { s ->
            val from = min(s.startMs!!); val to = s.endMs?.let { min(it) } ?: from
            blocks += LivingDay.Block(s.routineId, s.title, from, maxOf(to, from), LivingDay.BlockKind.SLOT, flexible = to - from > LivingDay.SLOT_BLOCK_MAX_MIN, prepLeadMin = s.prepLeadMin)
        }
        ws.intentions.filter { it.dueMs in start until start + dayMs && it.action != "remind" && it.moveId?.startsWith(RoutineSchedule.SLOT_PREFIX) != true && !ReadyChecks.isDerived(it.moveId) }.forEach { i ->
            blocks += LivingDay.Block(i.aboutId, i.about, min(i.dueMs), min(i.dueMs) + LivingDay.STEP_BLOCK_MIN, LivingDay.BlockKind.STEP)
        }
        return LivingDay.Input(
            effectiveAnchors(), day.isoDow, blocks, min(now), settings.sleepHours.takeIf { it > 0 }, settings.freeFromHour.takeIf { it > 0 }?.let { it * 60 }, needsLookup(),
        )
    }

    /** 40/6.1 Today's plan worked out backwards from the anchors ([LivingDay.build]), or null before anything was read. */
    fun dayPlan(): LivingDay.Plan? = dayInput()?.let { LivingDay.build(it) }

    /** 40/6.1 The answer to "what if X runs late / starts at HH:MM?": one plain sentence, today only. Reads nothing, writes nothing, picks no date. [toText] is a 24-hour "HH:MM" or empty; [lateBy] minutes or null. */
    fun dayRipple(what: String, lateBy: Int?, toText: String?): String {
        val input = dayInput() ?: return "I have not read your memory yet, so I do not know your day."
        val to = toText?.trim()?.split(':')?.takeIf { it.size == 2 }?.let { q -> val h = q[0].toIntOrNull(); val m = q[1].toIntOrNull(); if (h != null && m != null && h in 0..23 && m in 0..59) h * 60 + m else null }
        // a time after midnight ("00:30") belongs to the end of today when it is early and the day is late
        val at = to?.let { if (it < 6 * 60 && input.nowMin > 12 * 60) it + LivingDay.DAY_MIN else it }
        return LivingDay.answer(LivingDay.build(input), input, LivingDay.Change(what, lateBy?.takeIf { it > 0 }, at))
    }

    private fun slug(s: String) = s.lowercase().filter { it.isLetterOrDigit() }.take(40).ifEmpty { "anchor" }

    /** 40/6.2 What has a time today and open prerequisites or blockers: the anchors (ready-by, else their time) and the appointments and slots whose catalogue entry needs something. */
    private fun readySources(): List<ReadyChecks.Source> {
        val input = dayInput() ?: return emptyList()
        val start = dayStart() ?: return emptyList()
        val needsOf = input.needsOf
        val vis = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty().associate { it.id to it.visibility }
        fun ms(min: Int) = start + min * 60_000L
        val fromAnchors = input.anchors.filter { it.on(input.isoDay) && it.kind != "wake" && it.kind != "sleep" }.map { a ->
            val n = needsOf(null, a.label)
            ReadyChecks.Source("anchor-" + slug(a.label.ifBlank { a.kind }), a.label.ifBlank { a.kind }.replaceFirstChar { it.uppercase() }, ms(a.atMin), a.readyByMin?.let(::ms), n.needs, n.blockedBy)
        }
        val fromBlocks = input.blocks.filter { it.kind != LivingDay.BlockKind.STEP && it.id != null }.map { b ->
            val n = needsOf(b.id, b.title)
            ReadyChecks.Source(b.id!!, b.title, ms(b.startMin), null, n.needs, n.blockedBy, vis[b.id] ?: "normal", prepLeadMin = b.prepLeadMin)
        }
        return fromAnchors + fromBlocks
    }

    /** 40/6.2 The readiness checks Today shows: the check's time has come (the lead before the prerequisites are due), it has not started and was not answered "ready". */
    fun readyCards(): List<ReadyChecks.Source> =
        ReadyChecks.dueCards(readySources(), now, settings.readyLeadMin * 60_000L, settings.readyAcks(now))

    /** 40/6.2 "Ready": the person's own answer, kept on this phone for today. Changes nothing in the graph. */
    fun ackReady(s: ReadyChecks.Source) = settings.ackReady(ReadyChecks.ackKey(s.id, s.atMs), now)

    /** 40/6.3 The hard deadlines the sentinel looks at, with whether a step is planned for them and whether the lookahead says there is little room. */
    private fun sentinelDeadlines(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet): List<ReadyChecks.Deadline> {
        val kinds = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty().associate { it.id to (if ("Project" in it.kinds) "Project" else "Task") }
        val squeezed = lookaheadPlan(Lookahead.SQUEEZE_DAYS)?.flags.orEmpty().filter { it.second.kind == Lookahead.FlagKind.SQUEEZE }.flatMap { it.second.ids }.toSet()
        return ws.deadlines.filter { it.hard && it.dueMs != null }.map { d ->
            val planned = (d.plan.nextNudgeMs ?: 0L) > now || d.steps.any { it.action != "hold" } || ws.intentions.any { it.aboutId == d.id }
            ReadyChecks.Deadline(d.id, d.title, d.dueMs!!, true, kinds[d.id] ?: "Task", d.visibility, planned, d.id in squeezed)
        }
    }

    /** 40/6.2 and 40/6.3 Everything the phone raises on its own about the day: readiness checks, a warning ahead of a hard deadline with no step, a renegotiation after a miss. The planner and the wake both read it. */
    private fun derivedRaises(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): List<Intention> {
        ws ?: return emptyList()
        val ledger = settings.ledger()
        val ds = sentinelDeadlines(ws)
        return ReadyChecks.readiness(readySources(), now, settings.readyLeadMin * 60_000L, settings.readyAcks(now), ::hhmmOf) +
            ReadyChecks.before(ds, now, ledger, jarvis.agent.clock::describe) + ReadyChecks.after(ds, now, ledger, Stuck.ids(ws, ledger, now), settings.overdueAsked())
    }

    /**
     * 30/3.1 What the gate needs to know about the person and the day right now: the clock, the holds (the rules in [wakeRules], a requested quiet, the cap, the wait, the free-model pause) and what the
     * phone senses. Step 4 fills more of [SpeakPolicy.State] from [Senses] here.
     */
    private fun speakState(senses: Senses?, log: WakeLog): SpeakPolicy.State {
        val clock = jarvis.agent.clock
        val n = now
        val today = clock.localDate(n)
        val hour = clock.hour(n)
        val rules = wakeRules()
        val dayStart = clock.parseLocal("${today}T00:00") ?: (n - n.mod(86_400_000L))
        return SpeakPolicy.State(
            dayStartMs = dayStart, hour = hour,
            limits = SpeakPolicy.Limits(
                enabled = rules.enabled, quietUntilMs = settings.quietUntil, quietHoursNow = rules.isQuiet(hour), dailyCap = rules.dailyCap, spokenToday = if (log.day == today) log.spokenToday else 0,
                gapMs = WakePlanner.gap(rules, log), lastSpokeAt = log.lastSpokeAt, ignoredInARow = log.ignoredInARow, quotaUntilMs = settings.geminiQuotaUntil,
            ),
            canSpeak = senses?.canSpeak ?: true, whyNot = senses?.whyNot, headphones = senses?.headphones == true,
            // 30/4.1 the free signals about the person: not known (the defaults) when the platform does not say
            asleep = senses?.asleep == true, nextAlarmMs = senses?.nextAlarmMs, inUse = senses?.inUse, car = senses?.car == true, meeting = senses?.inMeeting == true, batteryLow = senses?.batteryLow == true,
            handOffUnderWay = handOffUnderWay(),
            // 30/6.3 what the person did lately, per kind and part of the day
            tuning = Tuning.from(settings.ledger(), clock::hour),
            // 40/4.1 the ask windows (the graph's win over the local fallback) and the day and minute they are judged at; 40/4.3 the heavy items that said not today
            asks = effectiveAsks(), dayOfWeek = clock.dayOfWeek(n), minute = ((n - dayStart) / 60_000L).toInt().coerceIn(0, 1439),
            notToday = settings.neglect().notTodayOn(today),
        )
    }

    /** 40/4.1 The ask windows in force: the graph's (read-only, written by Gemini from what the person said) when it has any, else the local fallback of the speak-up page, else none. */
    fun effectiveAsks(): AskWindows.Windows = AskWindows.effective(currentWorkingSet()?.askWindows ?: AskWindows.Windows.EMPTY, settings.askFallback())

    /** 65/1.2 Current AskWindow status (`Active` / `Quiet` / `None`) for the `Today` screen badge. */
    fun askWindowStatus(): AskWindows.Status {
        val clock = jarvis.agent.clock
        val day = clock.localDate(now)
        val dayStartMs = clock.parseLocal("${day}T00:00") ?: 0L
        val minute = ((now - dayStartMs) / 60_000L).toInt().coerceIn(0, 1439)
        val rules = wakeRules()
        val quietNow = !rules.enabled || rules.isQuiet(clock.hour(now)) || settings.quietUntil > now
        return AskWindows.status(effectiveAsks(), clock.dayOfWeek(now), minute, settings.ledger(), dayStartMs, quietNow)
    }

    /** 40/4.1 The batch rules with the ask windows' "how many in one go" applied: never more than the global window of today allows. */
    private fun gateRules(): Batch.Rules {
        val r = settings.batchRules()
        val go = effectiveAsks().perGo(jarvis.agent.clock.dayOfWeek(now)) ?: return r
        return r.copy(maxSpoken = minOf(r.maxSpoken, go))
    }

    /** 30/4.3 The person started a hand-off to Gemini lately: its "Open Gemini" and helper notices are what they asked for. */
    private fun handOffUnderWay(): Boolean = now - settings.handOffStartedAt < MemorySettings.HAND_OFF_UNDER_WAY_MS

    @kotlin.concurrent.Volatile
    var lastHandOffSyncVersion: Long? = null
        private set

    /** Small Win #3: Reads current `PhoneSync.version` directly from Neo4j without pulling the full WorkingSet. */
    suspend fun readPhoneSyncVersion(): Long? = if (!settings.neo4jConfigured || !settings.graphReady) null else try {
        val r = graph.run("OPTIONAL MATCH (s:PhoneSync {id: 'phone'}) RETURN s.version AS v", JsonObject(emptyMap()))
        val idx = r.fields.indexOf("v").takeIf { it >= 0 } ?: 0
        val cell = r.rows.firstOrNull()?.getOrNull(idx) as? JsonPrimitive
        cell?.contentOrNull?.toDoubleOrNull()?.toLong()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Small Win #3: Polls `PhoneSync.version` every [pollEveryMs] (up to [timeoutMs]); when bumped above baseline, refreshes memory & returns true. */
    suspend fun awaitSyncBumpAndRefresh(timeoutMs: Long = 120_000L, pollEveryMs: Long = 2_000L): Boolean {
        val baseline = lastHandOffSyncVersion ?: currentWorkingSet()?.sync?.version ?: base?.syncVersion ?: return false
        val deadline = now + timeoutMs
        while (now < deadline) {
            kotlinx.coroutines.delay(pollEveryMs)
            val latest = readPhoneSyncVersion() ?: continue
            if (latest > baseline) {
                JarvisLog.i("HandOff", "PhoneSync bumped $baseline -> $latest; refreshing memory for auto-return")
                refreshWorkingSet()
                refreshCatalogueIfStale(force = true)
                lastHandOffSyncVersion = latest
                return true
            }
        }
        JarvisLog.i("HandOff", "PhoneSync poll timed out after ${timeoutMs / 1_000}s (baseline=$baseline)")
        return false
    }

    /** 30/4.3 Marks that the person started a hand-off to Gemini now (their own tap or words): the notices it brings are posted, and what had joined the Gemini card is cleared by it. */
    private fun handOffStarted() {
        lastHandOffSyncVersion = currentWorkingSet()?.sync?.version ?: base?.syncVersion ?: lastHandOffSyncVersion
        settings.handOffStartedAt = now
        settings.clearGeminiCardNotes()
    }

    /**
     * 30/3.1 Every unprompted notification that is not a talk asks here before it is posted ("N changes ready", "Open Gemini", a helper notice, an answer that arrived late, a deeper answer): the gate decides,
     * the ledger records what was done, and the caller posts only when the decision [SpeakPolicy.Decision.interrupts]. A [SpeakPolicy.Decision.Digest] is kept in the ledger for the digest (Step 4.3 shows it).
     * [title] is the words for the ledger and the log. Notices of the person's own doing ([SpeakPolicy.Kind.REPLY]) are always admitted: the gate only counts them.
     */
    fun admit(origin: SpeakPolicy.Origin, id: String = origin.name.lowercase().replace('_', '-'), title: String = id): SpeakPolicy.Decision {
        val clock = jarvis.agent.clock
        val state = speakState(proactiveHost?.senses(), settings.wakeLog())
        val ledger = settings.ledger()
        val c = SpeakPolicy.Candidate(id, origin, title = title)
        val d = SpeakPolicy.decide(c, state, ledger, settings.budget(), now, clock::describe)
        if (d.channel != null) settings.saveLedger(ledger.with(listOf(Ledger.row(c, now, now, d.channel!!, Reaction.NONE, d.reason))))
        // 30/4.3 a helper notice that joins the Gemini card is kept there (the card shows the last few)
        if (d is SpeakPolicy.Decision.Digest && origin == SpeakPolicy.Origin.HELPER_NOTICE) settings.addGeminiCardNote(title)
        JarvisLog.i("Wake", "gate: $title -> ${d::class.simpleName?.lowercase()} (${d.reason})")
        return d
    }

    /** 30/3.2 The exact timer said its reminder: a ledger row, so the day's list of what was raised is complete and the same step is not raised again by the planner. A timer is the person's own: it is never refused or counted in the budget. */
    internal fun recordTimerSaid(aboutId: String?, text: String, atMs: Long, timerId: String) {
        val item = aboutId ?: "timer:$timerId"
        val c = SpeakPolicy.Candidate(item, SpeakPolicy.Origin.TIMER, dueMs = atMs, title = text.take(80))
        settings.saveLedger(settings.ledger().with(listOf(Ledger.row(c, now, now, SpeakPolicy.Channel.VOICE, Reaction.NONE, "the timer the person set"))))
    }

    // ---- 30/4 and 30/5: the cards, the Gemini backlog, the morning and the sort time

    /** 30/4.2 The items that need the person, for the cards at the top of Today: raised three times with no answer, or a hard deadline whose step lapsed; not the ones put off with "later". */
    fun todayCards(): List<Climb.Card> = currentWorkingSet().let { ws ->
        // 31/1.2 a stuck item is shown once, as a Stuck card, not here as well
        val stuck = Stuck.ids(ws, settings.ledger(), now)
        Climb.cards(settings.ledger(), ws, now, settings.climbLater(now), lapsedHard).filterNot { it.id in stuck }
    }

    // ---- 31: the Stuck card, the structure and reorganising by asking Gemini in exact words

    /** 31/1.2 The stuck deadlines to show on Today now: a deadline that passed for a week, or was raised three times with no real answer, and was not kept. */
    fun stuckCards(): List<Stuck.Card> = Stuck.cards(currentWorkingSet(), settings.ledger(), settings.stuckKept(now), now)

    /**
     * 31/1.2 An exit of the Stuck card. Done is the usual tick (a `done` change Gemini's script applies); Keep silences the card for [Stuck.KEEP_MS] and writes nothing. 40/2.1 Move, Only a reminder and Drop are
     * no longer buttons: the phone does not choose a date or an end, the person says it ([Suggest.stuckPhrases]) and the Gemini Jarvis skill decides at Hand over. Returns what to tell the person.
     */
    suspend fun stuckExit(card: Stuck.Card, exit: Stuck.Exit): String = when (exit) {
        Stuck.Exit.DONE -> tick(Candidate(card.id, "deadline", card.title, card.dueMs, "normal")).text
        Stuck.Exit.KEEP -> { settings.setStuckKept(card.id, now + Stuck.KEEP_MS, now); "Kept. I will not bring “${card.title}” up here for ${Stuck.KEEP_MS / 86_400_000L} days." }
    }

    // ---- 31/3 plan ahead: the lookahead, the what-if and the suggestions

    /** "Thu 5 Dec" for a local day: the screen's and the suggestions' day writer. */
    fun dayName(d: RoutineSchedule.Day): String {
        val clock = jarvis.agent.clock
        val at = clock.parseLocal("$d" + "T12:00") ?: return d.toString()
        return clock.describe(at).substringBefore(',')
    }

    /**
     * 31/3.1 What the lookahead engine projects, from the phone's copies: the horizon read, the catalogue's dated wants and the working set (today's closed slots). Null before the horizon was read. Items waiting
     * to be ended by Gemini leave the plan as they leave the lists; private items are left out when [privateAllowed] is false.
     */
    fun lookaheadInput(privateAllowed: Boolean = true): Lookahead.Input? {
        val hz = horizon.value.takeIf { it.connection == connectionKey() && it.readAt > 0 } ?: return null
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()
        val clock = jarvis.agent.clock
        val ws = currentWorkingSet()
        val hidden = ParaTree.waitingOps(changes.all()).filterValues { it in ParaTree.LEAVES }.keys
        val closed = (ws?.routines.orEmpty() + ws?.ruleRoutines.orEmpty()).filter { it.reported != null && it.reported in Contract.CLOSING_RESULTS }.map { it.id }.toSet()
        fun ok(vis: String) = privateAllowed || vis == "normal"
        val input = Lookahead.Input(
            routines = hz.routines.filter { ok(it.routine.visibility) && it.routine.id !in hidden }, dues = Lookahead.duesOf(cat, now, privateAllowed).filter { it.id !in hidden },
            steps = hz.steps.filter { ok(it.visibility) && it.aboutId !in hidden }, appointments = hz.appointments.filter { ok(it.visibility) }, nowMs = now,
            dayStartMs = { d -> clock.parseLocal("${d}T00:00") ?: (d.epochDay * 86_400_000L) }, dayOf = { ms -> RoutineSchedule.Day.parse(clock.localDate(ms)) },
            config = settings.loadConfig(), closedToday = closed,
        )
        // 31/5.1 what was sent and not yet applied already shows in the plan
        return ReorgDraft.pending(changes.all()).let { if (it.isEmpty()) input else Lookahead.apply(input, it) }
    }

    private fun today(): RoutineSchedule.Day? = RoutineSchedule.Day.parse(jarvis.agent.clock.localDate(now))

    /** 31/3.1 The plan of the next [days] days (null before the horizon was read). */
    fun lookaheadPlan(days: Int, privateAllowed: Boolean = true): Lookahead.Plan? {
        val input = lookaheadInput(privateAllowed) ?: return null
        return Lookahead.project(input, today() ?: return null, days)
    }

    /**
     * 40/2.2 The chip of an item ("Project · Work", "Task · Health", "Goal · No home yet"): its PARA kind and its home, from the phone's read-only catalogue copy ([ItemHome]). [fallbackKind] is said when the copy
     * does not hold the item (a copy older than the item). Read-only; the caller observes [catalogue] to redraw when the copy is read again.
     */
    fun itemChip(id: String, fallbackKind: String = "Item"): String = homeLookup().chip(id, fallbackKind)

    /** 40/2.2 The plain line under a row for what the item needs first and what is in its way, from the catalogue copy (null when none is known). */
    fun itemDepends(id: String): String? = homeLookup().dependLine(id)

    /** 40/2.1 The sentences to say about a deadline that keeps coming back: a small task (a Task) is also offered to lose its date. */
    fun stuckPhrases(id: String, title: String): List<String> = Suggest.stuckPhrases(title, small = homeLookup().isSmallTask(id))

    private var homeKey: Long = -1L
    private var homeCache: ItemHome.Lookup? = null
    private fun homeLookup(): ItemHome.Lookup {
        val cat = catalogue.value
        return homeCache?.takeIf { homeKey == cat.readAt } ?: ItemHome.lookup(cat.takeIf { it.connection == connectionKey() }?.items.orEmpty()).also { homeCache = it; homeKey = cat.readAt }
    }

    private fun suggestionAll(privateAllowed: Boolean): List<Suggest.Suggestion> {
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()
        val hz = horizon.value.takeIf { it.connection == connectionKey() } ?: com.kbhatiya999.jarvis.core.memory.local.Horizon()
        if (cat.isEmpty() && hz.readAt == 0L) return emptyList()
        return Suggest.all(Suggest.Input(cat, hz, lookaheadPlan(14, privateAllowed), stuckCards(), now, ::dayName, jarvis.agent.clock::describe, privateAllowed))
    }

    /** 31/3.4 Every suggestion the rules find that is not switched off or muted (the Plan ahead screen lists them). */
    fun suggestionsAll(privateAllowed: Boolean = true): List<Suggest.Suggestion> = Suggest.allowed(suggestionAll(privateAllowed), settings.suggestOff(), settings.suggestMuted(now), now)

    /** 31/3.4 The suggestions that are cards on Today now: at most [Suggest.MAX_CARDS]. A stuck deadline is not repeated here: it is the Stuck card above. */
    fun suggestions(privateAllowed: Boolean = true): List<Suggest.Suggestion> =
        Suggest.visible(suggestionAll(privateAllowed).filter { it.rule != Suggest.Rule.STUCK }, settings.suggestOff(), settings.suggestMuted(now), now)

    /** The ledger ids of the suggestions already on a card (the digest does not repeat them). */
    private fun suggestionCardKeys(): Set<String> = suggestions(false).map { it.key }.toSet() + suggestionAll(false).filter { it.rule == Suggest.Rule.STUCK }.map { it.key }

    /**
     * 31/3.4 Every suggestion asks the gate: a [SpeakPolicy.Candidate] of [SpeakPolicy.Origin.SUGGESTION] with urgency 0, which the gate always answers with the digest, and the ledger keeps one row a day for
     * it so the digest and the morning brief can say it. Nothing here speaks, posts or asks a model. Private items are left out (the digest is spoken in a brief).
     */
    fun admitSuggestions() {
        val clock = jarvis.agent.clock
        val state = speakState(proactiveHost?.senses(), settings.wakeLog())
        val ledger = settings.ledger()
        val rows = Suggest.allowed(suggestionAll(false), settings.suggestOff(), settings.suggestMuted(now), now)
            .filter { s -> ledger.rows.none { it.item == s.key && it.at >= state.dayStartMs } }.take(SUGGESTION_ROWS_PER_READ).mapNotNull { s ->
                val c = SpeakPolicy.Candidate(s.key, SpeakPolicy.Origin.SUGGESTION, urgency = 0, title = s.title)
                val d = SpeakPolicy.decide(c, state, ledger, settings.budget(), now, clock::describe)
                d.channel?.let { Ledger.row(c, now, now, it, Reaction.NONE, d.reason) }
            }
        if (rows.isNotEmpty()) { settings.saveLedger(ledger.with(rows)); JarvisLog.i("Memory", "suggestions kept for the digest: ${rows.size}") }
    }

    /** 31/3.4 "Not now" on a suggestion: it is muted for 30 days from the second time. Returns what to tell the person. */
    fun suggestionNotNow(s: Suggest.Suggestion): String =
        if (settings.noteSuggestNotNow(s.key, now)) "Muted for ${Suggest.MUTE_DAYS} days." else "Not now. I will ask once more."

    // ---- 31/6.4 and 6.5 reviews and the day's goal link

    private fun catalogueItems() = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()

    /** 47/3.2 Cached Catalogue with unsettled local [PhoneChange] mutations projected on top when [wall] is on. */
    private fun projectedCatalogue() =
        if (!wall) catalogueItems()
        else com.kbhatiya999.jarvis.core.memory.local.Overlay.projectCatalogue(catalogueItems(), changes.all(), now)

    /** The minute of the local day, from the clock (the review's slot is a minute of Sunday). */
    private fun minuteOfDay(): Int = jarvis.agent.clock.let { c -> c.parseLocal("${c.localDate(now)}T00:00")?.let { ((now - it) / 60_000L).toInt().coerceIn(0, 1439) } ?: (c.hour(now) * 60) }

    /** 31/6.4 The reviews open now and not yet handled or hidden today, heaviest first (pure [Reviews.open] and [Reviews.visible] over the copies). */
    fun reviewsVisible(): List<Reviews.Due> {
        val day = today() ?: return emptyList()
        return Reviews.visible(Reviews.open(now, day, minuteOfDay(), settings.reviewConfig()), settings.reviewHandled().keys, settings.reviewNotNow(), day)
    }

    private fun reviewStartedToday(): Boolean { val start = jarvis.agent.clock.let { c -> c.parseLocal("${c.localDate(now)}T00:00") } ?: return false; return settings.reviewHandled().values.any { it >= start } }

    /** 31/6.4 The one review card Today shows (at most one a day), or null. */
    fun reviewCard(): Reviews.Due? = Reviews.card(reviewsVisible(), reviewStartedToday())

    /** "skipped 3 times: move it or turn it off" for the card's kind, or null. */
    fun reviewSkipNote(d: Reviews.Due): String? = Reviews.skipNote(d.kind, settings.reviewNotNow())

    private fun reviewKeys(): Set<String> = reviewCard()?.let { setOf(it.key) }.orEmpty()

    /** 31/6.4 The evening wrap's one line about the waiting review (null when none). */
    fun reviewWrapLine(): String? = Reviews.wrapLine(reviewCard())

    /**
     * 31/6.4 Every open review asks the gate once a day: a [SpeakPolicy.Candidate] of [SpeakPolicy.Origin.REVIEW] with urgency 0, which the gate always answers with the digest (never a voice or a notification);
     * the ledger row is what the digest and the morning brief can say. Nothing here speaks, posts or asks a model.
     */
    fun admitReviews() {
        val clock = jarvis.agent.clock
        val state = speakState(proactiveHost?.senses(), settings.wakeLog())
        val ledger = settings.ledger()
        val rows = reviewsVisible().filter { d -> ledger.rows.none { it.item == d.key && it.at >= state.dayStartMs } }.mapNotNull { d ->
            val c = SpeakPolicy.Candidate(d.key, SpeakPolicy.Origin.REVIEW, urgency = 0, title = d.title)
            val dec = SpeakPolicy.decide(c, state, ledger, settings.budget(), now, clock::describe)
            dec.channel?.let { Ledger.row(c, now, now, it, Reaction.NONE, dec.reason) }
        }
        if (rows.isNotEmpty()) { settings.saveLedger(ledger.with(rows)); JarvisLog.i("Memory", "reviews kept for the digest: ${rows.size}") }
    }

    /** 31/6.4 What the review of [d] is made from: counts and titles of the phone's copies. */
    fun reviewPack(d: Reviews.Due): List<String> {
        val cat = catalogueItems()
        return Reviews.pack(d, Reviews.PackInput(now, jarvis.agent.clock::describe, cat, adherenceLines(), lookaheadPlan(Reviews.WEEK_DAYS), stuckCards().size))
    }

    /** 31/6.4 "Start" on a review card: the pack goes to Gemini as one request through the usual hand-off (nothing new is asked of a phone model), and the occurrence is marked handed. */
    fun startReview(d: Reviews.Due, done: (String) -> Unit = {}) {
        val recordable = Contract.supports(currentWorkingSet()?.handshake, Contract.F_REVIEWS)
        settings.markReviewHandled(d.key, now)
        askGeminiNowAsync(Reviews.request(d, reviewPack(d), recordable), null, open = false, done = done) // 36/1.3 queued only: the Gemini tab hands it over
    }

    /** 31/6.4 "Not now" on a review card. A weekly one rolls to the next Sunday at the second; the others stay and only hide for the day. */
    fun reviewNotNow(d: Reviews.Due): String {
        val n = settings.noteReviewNotNow(d.key, jarvis.agent.clock.localDate(now))
        return if (d.kind == Reviews.Kind.WEEK && n >= Reviews.NOT_NOW_ROLLS) "Skipped. The next one is next Sunday." else "Not now. It stays on Today tomorrow."
    }

    /** 31/2.1 The structure from the phone's copies (pure [ParaTree.build]); empty before the catalogue was read. Logs the row counts once per read of the catalogue. */
    fun paraTree(privateAllowed: Boolean = true): ParaTree.Tree {
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }
        val ws = currentWorkingSet()
        val clock = jarvis.agent.clock
        val today = clock.localDate(now)
        val slots = ws?.let { RoutineSchedule.slots(it, today, clock.parseLocal("${today}T00:00") ?: 0L, clock::localDate) }.orEmpty()
        val tree = ParaTree.build(projectedCatalogue(), ws, now, slots, changes.all(), Stuck.ids(ws, settings.ledger(), now), privateAllowed)
        if (cat != null && paraLoggedAt != cat.readAt) { paraLoggedAt = cat.readAt; JarvisLog.i("Para", tree.counts.line()) }
        return tree
    }
    private var paraLoggedAt = -1L

    /** 31/2.4 Where an item lives in the structure (Today links its rows there), or null when the catalogue copy does not know it. */
    fun paraPath(id: String): ParaTree.Path? = paraLookup().path(id)

    private var lookupKey: Pair<Long, Int> = -1L to 0
    private var lookupCache: ParaTree.Lookup? = null
    fun paraLookup(): ParaTree.Lookup {
        val cat = catalogue.value
        val items = projectedCatalogue()
        val key = cat.readAt to (if (wall) changes.all().hashCode() else items.size)
        return lookupCache?.takeIf { lookupKey == key } ?: ParaTree.lookup(items).also { lookupCache = it; lookupKey = key }
    }

    /** 31/2.3 The preview of a menu action on [target] from the phone's copy: what it would touch, and the exact words it sends. */
    fun reorgPreview(op: ReorgRequest.Op, target: ReorgRequest.Target, arg: ReorgRequest.Arg = ReorgRequest.Arg()): ReorgRequest.Preview =
        ReorgRequest.preview(op, target, catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty(), arg, jarvis.agent.clock::describe)

    /**
     * 31/2.3 Sends a previewed request: a Capture whose User line is the request and whose proposal carries the exact ids with `confirmed` set to those words ([ReorgRequest.Preview.proposal]), and a `note` entry
     * (op and ids) so the phone's view changes at once. It joins "N changes ready"; the person hands it to Gemini with the Waiting for Gemini card ([handOffBacklog]). Returns what to tell them.
     */
    fun askGeminiToReorganise(p: ReorgRequest.Preview): String {
        if (!wall || !enabled || !settings.neo4jConfigured || !settings.graphReady) return "Your memory is not connected yet, so nothing was sent."
        // 31/5.1 with a skill that has the script (the handshake lists the feature) the request is one `reorg` change; otherwise it is the exact words below
        if (p.op.scripted && Contract.supports(currentWorkingSet()?.handshake, p.feature)) return sendReorg(p)
        val talk = com.kbhatiya999.jarvis.core.Talk(now).apply {
            where = "structure screen"
            proposals = listOf(p.proposal)
            endTurn(now, p.request, "")
        }
        recordCapture(talk, ChangeKind.NOTE, "para", ChangeTarget(p.target.id, p.target.kind, p.target.title), p.request, p.values)
        // Not captureTalk: that runs the talk's mind (a model request); this request is already exact, so the Capture is written as it is.
        val endedAt = now
        scope.launch {
            val c = Inbox.of(talk, endedAt) ?: return@launch
            captures.add(c)
            JarvisLog.i("Memory", "structure request captured into the inbox: ${p.op.wire}")
            changesReady(ChangesReady.of(c, Questions.mark(talk.proposals), endedAt))
        }
        return "${p.title}: queued. This phone shows it done; it goes out with the next hand-off." // 36/1.3
    }

    /**
     * 31/5.1 Sends a previewed request as one `reorg` change: appended to the phone's change log (the existing wall statement writes it as a `PhoneChange`, nothing else is added to the wall), applied to the
     * phone's view at once by the overlay and to Gemini's records by the apply script of the skill. It joins "N changes ready" like any phone change. Returns what to tell the person.
     */
    fun sendReorg(p: ReorgRequest.Preview): String {
        val vis = catalogue.value.takeIf { it.connection == connectionKey() }?.items?.firstOrNull { it.id == p.target.id }?.visibility ?: "normal"
        changes.add(ReorgRequest.change(p, now, "reorg:${SaidWords.newId()}", vis))
        recomputeView()
        schedulePhoneSend()
        return "${p.title}: queued. This phone shows it done; it goes out with the next hand-off." // 36/1.3
    }

    /** 31/5.4 The reorganisations Gemini applied in the last 30 days that can still be undone, newest first. */
    fun undoable(): List<ReorgUndo.Offer> = ReorgUndo.offered(changes.all(), now)

    /** 31/5.4 The preview of undoing [offer] (what it puts back), from the phone's copy. */
    fun undoPreview(offer: ReorgUndo.Offer): ReorgRequest.Preview = ReorgUndo.preview(offer, catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty(), jarvis.agent.clock::describe)

    private fun cardIds(ledger: Ledger, ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): Set<String> = Climb.cards(ledger, ws, now, emptyMap(), lapsedHard).map { it.id }.toSet() + suggestionCardKeys() + reviewKeys()

    /** 30/4.3 What was kept aside by the gate, for the digest card on Today (the cards' items are not repeated there). */
    fun digestItems(): List<Digest.Item> = settings.ledger().let { Digest.items(it, now, cardIds(it, currentWorkingSet())) }

    /** 41/2.1 & 41/6.1 Unified Decide stack on Today (Needs you, Keeps coming back, BuJo migration, Review, Suggestions, Waiting for a good moment). */
    fun decideCards(privateAllowed: Boolean = true): List<Decide.Card> {
        val ws = currentWorkingSet()
        val th = settings.neglectThreshold
        val keptIds = settings.stuckKept(now).keys
        val byId = LinkedHashMap<String, Basics.Migrating>()
        ws?.migrateCheck.orEmpty().forEach { if (it.id !in keptIds) byId[it.id] = it }
        settings.neglect().neglected(th).forEach { e ->
            if (e.id !in keptIds && (privateAllowed || e.visibility == "normal")) {
                val n = maxOf(e.count, e.postponed)
                val existing = byId[e.id]
                if (existing == null || n > existing.count) byId[e.id] = Basics.Migrating(e.id, e.title, n, existing?.lastMigratedAt)
            }
        }
        return Decide.build(
            needsYou = todayCards(),
            stuck = stuckCards(),
            review = reviewCard(),
            suggestions = suggestions(privateAllowed),
            kept = digestItems(),
            stuckPhrases = ::stuckPhrases,
            reviewSkipNote = ::reviewSkipNote,
            describe = jarvis.agent.clock::describe,
            migrating = byId.values.toList(),
        )
    }

    /** 41/6.1 Act on a BuJo migration card on Today: keep (suppress local re-ask), queue Future log horizon, or queue drop. */
    fun decideMigration(m: Basics.Migrating, choice: Decide.MigrationChoice, done: (String) -> Unit = {}): String {
        settings.saveNeglect(settings.neglect().answered(listOf(m.id)))
        settings.setStuckKept(m.id, now + Stuck.KEEP_MS, now)
        return when (choice) {
            Decide.MigrationChoice.KEEP -> "Kept “${m.title}”."
            Decide.MigrationChoice.FUTURE -> {
                askGeminiNowAsync("BuJo migration: move \"${m.title}\" (id=${m.id}) to my Future log (horizon 'future', increment migration_count by ${m.count}).", null, open = false, done = done)
                "Queued to move “${m.title}” to Future log."
            }
            Decide.MigrationChoice.DROP -> {
                askGeminiNowAsync("BuJo migration: drop \"${m.title}\" (id=${m.id}) — end or archive it, I no longer want it.", null, open = false, done = done)
                "Queued to drop “${m.title}”."
            }
        }
    }

    /** 41/6.2 Non-dated active/waiting wants parked in BuJo Future Log / Someday-Maybe horizons (`future` or `month`). */
    fun futureLog(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = catalogueItems()
        .filter { !it.archived && it.status in listOf("active", "waiting") && "Goal" !in it.kinds && it.horizon in listOf("future", "month") && it.dueMs == null }
        .sortedBy { it.title.lowercase() }

    /** 41/2.2 BuJo Day Close summary for Today (routines done, tasks finished today, slipped hard deadlines, due follow-ups). */
    fun dayClose(): DayClose.Summary? {
        val ws = currentWorkingSet() ?: return null
        val clock = jarvis.agent.clock
        val day = clock.localDate(now)
        val start = clock.parseLocal("${day}T00:00") ?: (now - 86_400_000L)
        val todaySlotIds = RoutineSchedule.slots(ws, day, start, clock::localDate, effectiveAnchors(), settings.freeFromHour, settings.sleepHours).map { it.routineId }.toSet()
        val routinesToday = ws.routines + ws.ruleRoutines.filter { it.id in todaySlotIds && ws.routines.none { r -> r.id == it.id } }
        return DayClose.build(ws, routinesToday, now, start)
    }

    /** 41/2.2 Live counts for the 5-step Guided Weekly Review sheet. */
    fun weeklyReviewSteps(): List<WeeklyReviewPack.Step> {
        val ws = currentWorkingSet()
        val tree = paraTree()
        val plan = lookaheadPlan(14)
        val overloaded = plan?.days?.count { it.overloaded } ?: 0
        val h = tree.health
        return WeeklyReviewPack.steps(
            WeeklyReviewPack.Input(
                capturesWaiting = ws?.sync?.capturesWaiting ?: 0,
                unsortedRaw = ws?.unsortedRaw ?: 0,
                unsortedInbox = ws?.unsortedInbox ?: 0,
                decideOpen = decideCards().size,
                activeProjects = h.activeProjects,
                healthIssues = h.noHome.size + h.twoHomes.size + h.empty.size,
                waitingForCount = ws?.waitingFor?.size ?: 0,
                overloadedDays = overloaded,
                migratingCount = ws?.migrateCheck?.size ?: 0,
            ),
        )
    }

    /** 30/6.2 The last 7 days of talks, notifications, digests, answers, silent looks and model runs, and what the tuning did about them (the page When Jarvis speaks up shows it). */
    /** 31/4.3 How the routines went, one line each ("3 of 5 this week"), "not enough data yet" with few reports; from the phone's copy, no request. Empty when no routine has a schedule. */
    fun adherenceLines(): List<String> {
        val ws = currentWorkingSet() ?: return emptyList()
        val today = RoutineSchedule.Day.parse(jarvis.agent.clock.localDate(now)) ?: return emptyList()
        return Adherence.reviewLines((ws.routines + ws.ruleRoutines).distinctBy { it.id }, today)
    }

    /** 31/4.3 The line a routine's row on Today adds, or null (a routine nobody scheduled, or no clock day). */
    fun adherenceLine(r: com.kbhatiya999.jarvis.core.memory.local.WorkingSet.Routine): String? =
        RoutineSchedule.Day.parse(jarvis.agent.clock.localDate(now))?.let { Adherence.rowLine(r, it) }

    fun weeklyReport(): Weekly.Report = jarvis.agent.clock.let { c -> Weekly.of(settings.ledger(), settings.wakeTally(), now, c::localDate, c::hour) }

    /** 30/4.2 "Later" on a card: it hides for [Climb.LATER_MS] and comes back if the deadline still stands. The person answered, so the ledger notes it too. */
    fun cardLater(id: String) { settings.setClimbLater(id, now + Climb.LATER_MS, now) }

    /** 30/4.2 The person acted on an item (done, skipped, moved): its back-off and climb end, and nothing about it is raised again for the step they moved. */
    internal fun recordActed(item: String, title: String) {
        settings.saveLedger(settings.ledger().with(listOf(Ledger.acted(item, title, now))))
    }

    /** 30/4.3 What waits for Gemini: the captured talks, the changes they drafted and the phone made, and the requests in the tray (the talk and phone-change requests are counted as talks and changes, not twice). */
    fun backlog(): GeminiBacklog.Backlog {
        val phone = changes.all().filter { it.forGemini }.map { it.at } // 38/2.1
        val tray = settings.waiting().filterNot { it.text.startsWith(ChangesReady.REQUEST) || it.text.startsWith(PHONE_REQUEST) }.map { it.at }
        // 33/4.3 the talks come from the graph's own count of Captures waiting, so a copied hand-off that Gemini never filed still shows
        val sync = currentWorkingSet()?.sync
        return GeminiBacklog.of(settings.changesReady(), phone, tray, sync?.capturesWaiting ?: 0, sync?.capturesOldestMs)
    }

    /** 69/2 True when Jarvis Memory / Neo4j auth is signed out, expired, or disconnected. */
    fun isMemorySignedOut(): Boolean =
        (enabled || settings.hasSavedMemoryConfig) && (
            settings.memoryState == MemoryState.NO_LOGIN ||
                settings.memoryState == MemoryState.NOT_SET_UP ||
                !settings.neo4jConfigured ||
                !settings.graphConnected ||
                (graphDownAt > 0L && now - graphDownAt <= GRAPH_RETRY_MS)
            )

    /** 40/3.1 What waits for Gemini, line by line: the same sources as [backlog] (so its count matches the card and what Hand over sends). The queue strip draws it. */
    fun queueView(): QueueView.View {
        val ws = currentWorkingSet()
        val sync = ws?.sync
        val skillDisplay = SkillUpdate.describe(ws?.handshake, known = ws != null && ws.ready, skillAdded = settings.skillAdded, tested = settings.geminiTested)
        val canClearSynced = (sync?.capturesWaiting ?: 0) == 0 && (sync?.unsettledChanges ?: 0) == 0 && ws?.ready == true &&
            (settings.changesReady().isNotEmpty() || settings.waiting().isNotEmpty() || changes.all().any { it.forGemini })
        val needsAskingCount = changes.all().count { it.status == ChangeStatus.NEEDS_ASKING } +
            settings.changesReady().count { it.needYes > 0 } +
            (sync?.captures?.values?.count { it == "needs-asking" } ?: 0)
        val hardIds = ws?.deadlines.orEmpty().filter { it.hard }.mapTo(HashSet()) { it.id }
        val hasHardDeadline = hardIds.isNotEmpty() && changes.all().any { (it.forGemini || it.transport == Transport.CAPTURE) && it.waiting && it.target.id in hardIds }
        return QueueView.of(
            settings.changesReady(), changes.all(), settings.waiting(),
            sync?.capturesWaiting ?: 0, sync?.capturesOldestMs, jarvis.agent.clock::describe,
            handedOverReady = settings.handedOverReady(),
            splitNotice = settings.lastSplitNotice,
            failedWrites = queue.failed.value,
            skillWarning = skillDisplay.queueWarning,
            memoryWarning = null,
            canClearSynced = canClearSynced,
            nowMs = now,
            needsAskingCount = needsAskingCount,
            hasHardDeadline = hasHardDeadline,
        )
    }

    /** 67/2 One-tap queue hygiene action on `QueueStrip` when local count > 0 while remote unsettled count is 0. */
    fun clearSyncedQueue() {
        val ws = currentWorkingSet()
        val sync = ws?.sync
        if ((sync?.capturesWaiting ?: 0) > 0 || (sync?.unsettledChanges ?: 0) > 0) return
        settings.clearChangesReady()
        settings.clearHandedOverReady()
        settings.clearWaiting()
        settings.clearPendingHandOffs()
        settings.lastSplitNotice = null
        for (c in changes.all()) {
            if (!c.settled) changes.settle(c.id, ChangeStatus.APPLIED, c.note)
        }
        changes.prune(now)
        recomputeView()
    }

    /** Small Win #9 / Quick Win Patch: Syncs `AttentionPacer` deadline fingerprints, cancels stale pre-nudge alarms, and refreshes wake timers on `PhoneSync` shifts. */
    private fun reconcileDeadlineShifts(
        ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet,
        forcePlan: Boolean = false,
    ) {
        val curPacer = settings.attentionPacer()
        val syncedPacer = AttentionPacer.syncDeadlines(curPacer, ws.deadlines, now)
        if (syncedPacer !== curPacer) settings.saveAttentionPacer(syncedPacer)
        var cancelledAny = 0
        ws.deadlines.forEach { d ->
            val nudge = d.nextNudgeMs
            if (nudge != null && nudge > now && (d.dueMs == null || d.dueMs > now)) {
                JarvisLog.i("Attention", "deferred deadline ${d.code ?: d.id} (${d.title.take(40)}) until ${jarvis.agent.clock.describe(nudge)}")
                cancelledAny += jarvis.agent.timedReminders.cancelBefore(d.id, nudge)
            }
        }
        if (forcePlan || cancelledAny > 0) {
            planNextWake()
        }
    }

    /** Retries local writes set aside in [WriteQueue.FAILED] by moving them back to the outbox and flushing. */
    suspend fun retryFailedWrites(): Int = queue.retrySetAside().also { if (it > 0) flushQueue() }

    /** Discards local writes set aside in [WriteQueue.FAILED]. */
    suspend fun dismissFailedWrites(): Int = queue.dismissSetAside()

    /** Small Win #9: Legacy `:Basics` is only consulted when neither `Person {id:'me'}.anchors` nor local phone anchors exist. */
    private fun legacyBasicsNeeded(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet): Boolean =
        ws.personAnchors.isEmpty() && settings.phoneAnchors().isEmpty()

    /** 38/2.2 The Basics are older than [Basics.STALE_MS] (or missing) in the copy the phone holds, and a refresh was not asked for within [Basics.REPEAT_GUARD_MS]. Unknown (memory not read yet): not due. */
    private fun basicsDue(): Boolean {
        val ws = currentWorkingSet() ?: return false
        if (!legacyBasicsNeeded(ws)) return false
        return Basics.state(ws.basicsAtMs, now) != Basics.State.FRESH && settings.pendingHandOffs().none { it.request == Basics.REQUEST && now - it.at < Basics.REPEAT_GUARD_MS }
    }

    /** 38/2.2 Something would go out with Hand over: what the card counts, the unsorted, the unsorted journal, or Basics that are due (the tab's button says "Open Gemini" when this is false). */
    fun toHandOver(): Boolean {
        val ws = currentWorkingSet()
        return backlog().any || (ws != null && (ws.unsortedRaw + ws.unsortedInbox > 0 || ws.unsortedJournal > 0)) || basicsDue()
    }

    /** 38/2.1 How many of the phone's changes Gemini must apply ([PhoneChange.forGemini]): the one number the card, the hand-over and its request use. */
    fun phoneChangesWaiting(): Int = changes.all().count { it.forGemini }

    /**
     * 38/2.2 The one button of the Gemini tab: **everything that needs sorting goes in one hand-off, with no Queue first.** In this order: (1) the phone's changes are written to the graph (awaited: when that fails
     * they are not claimed as waiting, and the line says so); (2) the requests the Queue buttons make, made here when they are not queued yet: the talks (the named Capture ids the phone knows, then the
     * graph's own count of Captures waiting), the phone's changes, the unsorted, the journal, and the Basics when they are older than [Basics.STALE_MS] and not asked for lately; (3) the person's own requests in the
     * tray come after. They go out as one bundle ([copyWaiting]); what does not fit ([Offload.BUNDLE_MAX_ITEMS]) stays in the tray and the line names it. Not interactive: only queued and the tab is offered
     * (36/3.1). The person started it, so what it brings (Open Gemini, the helper's notices) is posted. Returns one line to tell them.
     */
    suspend fun handOffBacklog(target: GeminiTarget = GeminiTarget.DEFAULT, interactive: Boolean = true, copyOnly: Boolean = false, autoReturn: Boolean = false): String {
        val host = handOffHost ?: return "This device cannot open Gemini."
        // 1. the phone's changes reach the graph first: Gemini reads the graph the moment it starts
        var unsentNote: String? = null
        if (phoneChangesWaiting() > 0) {
            try { sendPhoneChanges(); flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) { JarvisLog.w("Memory", "changes not sent before the hand-off", e) }
            val notIn = changes.all().count { it.forGemini && it.status == ChangeStatus.UNSENT }
            if (notIn > 0) unsentNote = "$notIn change${if (notIn == 1) "" else "s"} from the phone could not be written to your memory yet (no connection), so they stay on the phone and are not part of this hand-over."
        }
        val inGraph = changes.all().count { it.forGemini && it.status == ChangeStatus.SENT }
        // 2. everything that waits, as the requests the skill listens for. They are rebuilt now (counts and ids move) and go first; the person's own requests follow.
        val derived = ArrayList<TrayItem>()
        fun derive(text: String, why: String) { derived += TrayItem("t$now-${derived.size}", text, now, Source.SYNC, why, emptyList(), null) }
        val ready = settings.changesReady()
        val ws = currentWorkingSet()
        val graphTalks = ws?.sync?.capturesWaiting ?: 0
        // a journal entry or a note is a Capture too: its id is known on the phone while it waits
        val extraIds = changes.all().filter { it.transport == Transport.CAPTURE && it.waiting }.sortedBy { it.at }.mapNotNull { it.capture }
        if (ready.isNotEmpty() || extraIds.isNotEmpty() || graphTalks > 0) {
            derive(if (ready.isEmpty() && extraIds.isEmpty()) ChangesReady.waitingRequest(graphTalks) else ChangesReady.request(ready, extraIds, graphTalks), "talks waiting: ${ChangesReady.WHY}")
        }
        if (inGraph > 0) derive("$PHONE_REQUEST: $inGraph change${if (inGraph == 1) "" else "s"} from the phone waiting", "phone changes: $PHONE_WHY")
        if (ws != null && ws.unsortedRaw + ws.unsortedInbox > 0) derive(SORT_REQUEST, "deep: sorting what was captured")
        if (ws != null && ws.unsortedJournal > 0) derive(JOURNAL_SORT_REQUEST, "deep: sorting the journal")
        if (basicsDue()) {
            derive(Basics.REQUEST, "basics refresh: older than ${Basics.STALE_MS / 3_600_000L} hours or missing")
            settings.basicsRequestedAt = now
        }
        // 40/4.2 what is neglected (asked or pushed back at the threshold) goes with the hand-over, once per change of the list (and at most every three days), only when the skill that is pasted can handle it
        if (Contract.supports(ws?.handshake, Contract.F_NEGLECT)) {
            val store = settings.neglect()
            val th = settings.neglectThreshold
            val sig = Neglect.signature(store, th)
            if (sig.isNotEmpty() && (sig != settings.neglectSent || now - settings.neglectSentAt >= NEGLECT_REPEAT_MS)) {
                Neglect.handOver(store, th, now, jarvis.agent.clock::localDate)?.let { derive(it, "neglect: items asked or pushed back $th or more times, ask the person") }
                settings.neglectSent = sig; settings.neglectSentAt = now
            }
        }
        val derivedTexts = derived.map { it.text }.toSet()
        val mine = settings.waiting().filter { t -> t.text !in derivedTexts && !t.text.startsWith(ChangesReady.REQUEST) && !t.text.startsWith(PHONE_REQUEST) && !t.text.startsWith(Neglect.REQUEST) }
        settings.clearWaiting()
        (derived + mine).forEach { settings.addWaiting(it) }
        if (ready.isNotEmpty()) settings.addHandedOverReady(ready)
        settings.clearChangesReady(); host.clearChangesReady()
        val note = copyWaiting(interactive, target, copyOnly = copyOnly, autoReturn = autoReturn)
        return listOfNotNull(note, unsentNote).joinToString(" ")
    }

    /**
     * 30/4.3 The one quiet notification a day about what waits for Gemini, at the sort time (the evening wake). Not posted when nothing waits, when it was posted today already (or refused: the gate may keep
     * it for the digest), or when the person turned "N changes ready" off. Its tap is [handOffBacklog]. True when it was posted.
     */
    internal fun dailyNotice(): Boolean {
        val day = jarvis.agent.clock.localDate(now)
        if (!settings.changesReadyNotice || settings.dailyNoticeDay == day) return false
        val b = backlog()
        if (!b.any) return false
        settings.dailyNoticeDay = day
        val title = b.title(now)
        jarvis.chats.note(Message.ROUTE, title)
        if (!admit(SpeakPolicy.Origin.DAILY_NOTICE, "daily-notice", title).interrupts) return false
        return handOffHost?.changesReady(title, GeminiBacklog.noticeText(b, digestItems().size)) == true
    }

    /**
     * 30/5.1 The phone was unlocked ([ACTION_USER_PRESENT] on Android). The first unlock after the quiet window, once a day, is the morning: it wakes Jarvis for the brief (the gate and the batch decide whether
     * and how it is said). A second unlock the same day, an unlock in the quiet window, or one with speaking up off does nothing. Returns true when it started the morning.
     */
    /**
     * 30/5.1 + 42/1.1 The phone was unlocked (`ACTION_USER_PRESENT` / interactive check on Android). Inside the morning band and outside quiet hours, once a day, it schedules the Morning Check-in in +3 s
     * using a short [MORNING_PENDING_MS] debounce without burning [MemorySettings.morningDay] before actual delivery.
     */
    fun onUnlocked(): Boolean {
        if (!enabled || !settings.proactive || !settings.neo4jConfigured) return false
        val clock = jarvis.agent.clock
        val today = clock.localDate(now)
        val hour = clock.hour(now)
        if (!Morning.due(hour, wakeRules().isQuiet(hour), today, settings.morningDay, jarvis.active.morningPlan)) return false
        if (now < settings.morningPendingUntil) return false
        settings.morningPendingUntil = now + MORNING_PENDING_MS
        JarvisLog.i("Wake", "the first unlock of the day: scheduling morning check-in")
        val plan = WakePlan(now + 3_000, WakeReason.MORNING)
        jarvis.agent.schedule(WakeFeature.TIMER, plan.at, plan.payload())
        nextWake.value = plan
        return true
    }

    /** 42/1.1 + 42/3.3 Marks today's Morning Check-in as delivered once speech starts or its fallback notification is posted. */
    fun markMorningDelivered() {
        val today = jarvis.agent.clock.localDate(now)
        if (settings.morningDay != today) settings.morningDay = today
        if (settings.morningPendingUntil != 0L) settings.morningPendingUntil = 0L
        planNextWake()
    }

    /** 42/3.3 Marks a Morning or Afternoon Band-End check-in as delivered for today. */
    private fun markBandEndDelivered(tag: String?) {
        val band = tag?.removePrefix(BAND_END_TAG_PREFIX)?.takeIf { it.isNotEmpty() } ?: return
        val key = "${jarvis.agent.clock.localDate(now)}:$band"
        if (settings.bandEndKey != key) settings.bandEndKey = key
    }

    private fun isMorningTalk(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak): Boolean =
        o.tag == MORNING_TAG || o.why == "woke: ${WakeReason.MORNING.name.lowercase()}"

    /** 57/1.2 Snapshot of state burned at the end of [wakeNow] / [onProactiveDelivered] so mid-speech audio-focus loss can revert it cleanly. */
    private data class WakeBurn(
        val spokeAt: Long,
        val prevLastSpokeAt: Long,
        val prevMorningDay: String,
        val prevBandEndKey: String,
        val talkAboutIds: Set<String>,
        val raisedNowIds: Set<String>,
        val morningBurned: Boolean = false,
        val bandEndBurned: Boolean = false,
        val prevAttentionStore: AttentionPacer.Store? = null,
    )

    @kotlin.concurrent.Volatile
    private var pendingWakeBurn: WakeBurn? = null

    @kotlin.concurrent.Volatile
    private var attentionRefreshedAtMs: Long = 0L

    @kotlin.concurrent.Volatile
    private var activeAttentionItem: AttentionItem? = null

    @kotlin.concurrent.Volatile
    private var attentionActionTaken: Boolean = false

    /** Quick Fix Patch: Marks that a real write/capture/dispatch tool ran during the active attention pitch. */
    fun markAttentionAction() {
        if (activeAttentionItem != null || settings.wakeLog().pendingAttentionKey != null) {
            attentionActionTaken = true
        }
    }

    private fun onProactiveDelivered(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak) {
        val morning = isMorningTalk(o)
        val bandEnd = o.tag?.startsWith(BAND_END_TAG_PREFIX) == true
        pendingWakeBurn = pendingWakeBurn?.let { it.copy(morningBurned = it.morningBurned || morning, bandEndBurned = it.bandEndBurned || bandEnd) }
        if (morning) markMorningDelivered()
        markBandEndDelivered(o.tag)
    }

    /** 42/3.3 Upcoming or active Band-End check-in (null when open essentials and band focus picks are closed or already checked in). */
    private fun bandEndCheckIn(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): BandEnd.CheckIn? {
        val ws0 = ws ?: return null
        val clock = jarvis.agent.clock
        val day = clock.localDate(now)
        val start = clock.parseLocal("${day}T00:00") ?: return null
        val nowMin = ((now - start) / 60_000L).toInt().coerceIn(0, 1439)
        return BandEnd.detect(resolvedBands(), todaySlots(ws0), ws0.deadlines, start, nowMin, settings.bandEndKey, day)
    }

    /** 42/3.3 Schedules the next Band-End checkpoint only when open essential routines or open band picks remain. */
    private fun nextBandEndPlan(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?, rules: WakeRules, log: WakeLog): WakePlan? {
        if (!rules.enabled || ws == null) return null
        val clock = jarvis.agent.clock
        val day = clock.localDate(now)
        val start = clock.parseLocal("${day}T00:00") ?: return null
        val nowMin = ((now - start) / 60_000L).toInt().coerceIn(0, 1439)
        val scheduled = BandEnd.scheduledAt(resolvedBands(), todaySlots(ws), ws.deadlines, start, nowMin, settings.bandEndKey, day) ?: return null
        val at = maxOf(scheduled.second, now + 30_000L, log.lastWakeAt + WakePlanner.WAKE_LOOP_GUARD_MS)
        if (clock.localDate(at) != day) return null
        return WakePlan(at, WakeReason.BAND_END, aboutId = scheduled.first.wire)
    }

    private fun morningCandidates(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> {
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()
        val deadlineIds = ws?.deadlines.orEmpty().map { it.id }.toSet()
        return MorningBrief.candidates(cat, excludingIds = deadlineIds)
    }

    /** What a "Hey Jarvis" from a Home routine opens with: the words for the voice session's instructions and its first cue. */
    class RoutineOpening(val instructions: String, val cue: String)

    /**
     * 30/5.2 A "Hey Jarvis" from a Home routine is the person starting a talk: an addressed turn. What Jarvis had just raised (the latest talk or notification nobody had answered) counts as answered, and the first
     * one of the day opens with the morning brief (at most [Batch.Rules.maxSpoken] things: the urgent steps, the passed deadline asked once, the day's routine slots, the digest, or an unplanned-morning prompt).
     * Every item the opening mentions is marked answered in the ledger, so none of them is raised again. Nothing here asks a model.
     */
    fun routineOpening(): RoutineOpening? {
        val clock = jarvis.agent.clock
        val day = clock.localDate(now)
        settleRaised(Reaction.ANSWERED)
        if (settings.morningDay == day || !jarvis.active.morningPlan) return null
        settings.morningDay = day
        settings.morningPendingUntil = 0L
        val ws = currentWorkingSet()
        val ledger = settings.ledger()
        val budget = settings.budget()
        val maxItems = settings.batchRules().maxSpoken
        val passed = Climb.passed(ws, ledger, now, settings.overdueAsked()).take(1)
        val dm = currentDayMode()
        val slots = todaySlots(ws)
        val steps = WakeCandidates.forDayMode(WakeCandidates.steps(ws, slots, now, settings.talkAbout(), jarvis.agent.timedReminders.exactMoveIds(), jarvis.agent.timedReminders.exactTimers(), ledger, dayMode = dm), dm)
        val urgent = Batch.order(
            WakeCandidates.entries(WakePlan(now, WakeReason.MORNING), ws, now, steps, slots.filterNot { DayMode.shouldSuppress(it.title, dm) }, ledger, settings.batchRules(), budget.voiceFromUrgency, null)
                .map { it.candidate }.filter { it.origin.kind == SpeakPolicy.Kind.ITEM && it.urgency >= budget.voiceFromUrgency },
        ).take((maxItems - passed.size).coerceAtLeast(1))
        val openNormalRoutines = todaySlots(ws).any { it.open && it.visibility == "normal" }
        val candidates = if (urgent.isEmpty() && !openNormalRoutines && passed.isEmpty()) morningCandidates(ws) else emptyList()
        val text = MorningBrief.describe(
            todaySlots(ws), passed.firstOrNull(), Digest.items(ledger, now, cardIds(ledger, ws)), clock::describe, maxItems,
            hurdles = ws?.hurdles.orEmpty(), candidates = candidates,
        )
        val items = urgent.joinToString(" ") { c -> "- \"${c.title}\" (id ${c.id})" + (c.dueMs?.let { ", due ${clock.describe(it)}" } ?: "") + " [urgency ${c.urgency} of ${Urgency.MAX}]." }
        // everything it mentions is answered by this very turn
        val said = urgent + passed.map { SpeakPolicy.Candidate(it.id, SpeakPolicy.Origin.DEADLINE, it.urgency(now), it.dueMs, it.title) }
        settings.saveLedger(ledger.with(said.map { Ledger.answeredRow(it, now, "opened the Home routine talk with it") }))
        settings.addOverdueAsked(passed.map { it.id })
        val instructions = "They woke you from a Home routine, and this is the first time today: open with the morning brief, in one short talk of at most $maxItems things, then listen. " +
            (if (urgent.isNotEmpty()) "Urgent, in this order: $items " else "") + text
        JarvisLog.i("Wake", "a Home routine opened the talk with the morning brief (${said.size} item(s))")
        return RoutineOpening(instructions, "(They woke you from a routine: give the morning brief now.)")
    }

    /** Arms the one wake timer for the next look around (or cancels it when speaking up is off). Cheap: no reads. */
    fun planNextWake() {
        housekeepNeglect()
        val existing = jarvis.agent.pending().firstOrNull { it.id == WakeFeature.TIMER }
        val pendingUntil = settings.morningPendingUntil
        if (pendingUntil > now && existing != null && existing.payload.startsWith(WakeReason.MORNING.name) && existing.at in (now - 10_000L)..pendingUntil) {
            nextWake.value = WakePlan.parse(existing.at, existing.payload)
            return
        }
        val ws = currentWorkingSet()
        val rules = wakeRules()
        val log = settings.wakeLog()
        val pacer = settings.attentionPacer()
        val slots = todaySlots(ws)
        val todayStr = jarvis.agent.clock.localDate(now)
        val startOfDayMs = jarvis.agent.clock.parseLocal("${todayStr}T00:00") ?: 0L
        val dm = currentDayMode()
        val attentionItems = if (rules.enabled) {
            AttentionDetector.scan(
                projectedCatalogue(), ws, now, jarvis.agent.clock::describe,
                slots = slots, day = todayStr, pacer = pacer, neglect = settings.neglect(), startOfDayMs = startOfDayMs, dayMode = dm,
            )
        } else emptyList()
        val attentionAt = if (rules.enabled) {
            listOfNotNull(
                AttentionPacer.nextEligibleAt(attentionItems, pacer, now),
                CoachingModes.nextWakeAt(slots, todayStr, now, pacer, dayMode = dm),
            ).minOrNull()
        } else null
        val attentionImminentHard = attentionItems.any { AttentionPacer.isFastLaneCutoff(it, now) }
        var plan = WakePlanner.next(
            now, ws, rules, log, settings.quietUntil, settings.geminiQuotaUntil, jarvis.agent.clock, jarvis.agent.timedReminders.exactMoveIds(),
            exactTimers = jarvis.agent.timedReminders.exactTimers(), slots = slots, talkedAbout = settings.talkAbout(), ledger = settings.ledger(), asks = effectiveAsks(), derived = derivedRaises(ws),
            morningDay = settings.morningDay, morningPendingUntil = pendingUntil,
            bandEnd = nextBandEndPlan(ws, rules, log),
            attentionAt = attentionAt,
            attentionImminentHard = attentionImminentHard,
        )
        nightSortAt(ws)?.let { night -> if (plan != null && night < plan.at) plan = WakePlan(night, WakeReason.NIGHT_SORT) }
        if (plan == null) {
            if (existing != null) jarvis.agent.cancel(WakeFeature.TIMER)
        } else if (existing == null || existing.at != plan.at || existing.payload != plan.payload()) {
            jarvis.agent.schedule(WakeFeature.TIMER, plan.at, plan.payload())
        }
        nextWake.value = plan
    }

    /** Plan 59 + Small Win #3/#4: Picks 1 eligible [AttentionItem] (filtered by optional [kindFilter]) while respecting sleep/meeting/[AskWindows]. */
    private fun selectAttentionPick(
        ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?,
        state: SpeakPolicy.State,
        slots: List<RoutineSchedule.Slot> = todaySlots(ws),
        kindFilter: String? = null,
    ): AttentionItem? {
        if (state.asleep || state.meeting || !state.canSpeak) return null
        val store = settings.attentionPacer()
        val todayStr = jarvis.agent.clock.localDate(now)
        val startOfDayMs = jarvis.agent.clock.parseLocal("${todayStr}T00:00") ?: 0L
        val items = AttentionDetector.scan(
            projectedCatalogue(), ws, now, jarvis.agent.clock::describe,
            slots = slots, day = todayStr, pacer = store, neglect = settings.neglect(), startOfDayMs = startOfDayMs, dayMode = currentDayMode(),
        )
        val queueCandidate = if (state.inUse == true && kindFilter == null) {
            AttentionDetector.queuePromptItem(queueView(), now, settings.lastQueueVoiceNudgeMs)
        } else null
        val allItems = if (queueCandidate != null) items + queueCandidate else items
        if (allItems.isEmpty()) return null
        val base = if (!kindFilter.isNullOrBlank()) allItems.filter { it.kind.name.equals(kindFilter, ignoreCase = true) } else allItems
        val eligible = AttentionPacer.eligible(base, store, now).filter { pick ->
            if (pick.itemId == AttentionDetector.QUEUE_ITEM_ID) {
                state.asks.isEmpty || AskWindows.closed(
                    SpeakPolicy.Candidate(pick.itemId, SpeakPolicy.Origin.LOOK, Urgency.MAX, null, pick.title),
                    state.asks, state.dayOfWeek, state.minute, settings.ledger(), state.dayStartMs,
                ) == null
            } else if (AttentionPacer.isImminentHard(pick, now) || pick.kind == AttentionKind.TRANSITION || pick.kind == AttentionKind.POST_EVENT || pick.kind == AttentionKind.ALIGNMENT_DRIFT || pick.kind == AttentionKind.NUANCE_FOLLOWUP || pick.rescue || state.asks.isEmpty) true
            else AskWindows.closed(
                SpeakPolicy.Candidate(
                    pick.itemId,
                    SpeakPolicy.Origin.LOOK,
                    Urgency.MAX,
                    pick.dueMs,
                    if (pick.visibility == "normal") pick.title else "",
                ),
                state.asks, state.dayOfWeek, state.minute, settings.ledger(), state.dayStartMs,
            ) == null
        }.ifEmpty { if (!kindFilter.isNullOrBlank()) base else emptyList() }
        return AttentionPacer.pick(eligible, store, now)
    }

    /** Plan 59: Triggers an immediate `FLOOR` wake through [Agent.fire] for ADB/manual verification of live attention pitches. */
    fun triggerAttentionNow(kindFilter: String? = null) {
        val at = now
        val filter = kindFilter?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
        scope.launch {
            val ws = refreshWorkingSet() ?: currentWorkingSet()
            refreshCatalogueIfStale(force = true)
            attentionRefreshedAtMs = now
            val todayStr = jarvis.agent.clock.localDate(at)
            val startOfDayMs = jarvis.agent.clock.parseLocal("${todayStr}T00:00") ?: 0L
            val items = AttentionDetector.scan(
                projectedCatalogue(), ws, at, jarvis.agent.clock::describe,
                slots = todaySlots(ws), day = todayStr, pacer = settings.attentionPacer(), neglect = settings.neglect(), startOfDayMs = startOfDayMs, dayMode = currentDayMode(),
            )
            val driftCount = items.count { it.kind == AttentionKind.ALIGNMENT_DRIFT }
            val filtered = if (filter != null) items.filter { it.kind.name == filter } else items
            val pick = AttentionPacer.pick(filtered, settings.attentionPacer(), at) ?: if (filter != null) filtered.maxByOrNull { it.weight } else null
            JarvisLog.i("Attention", "manual trigger: ${items.size} candidate(s) (alignment=$driftCount${filter?.let { ", filter=$it" }.orEmpty()}), top=${pick?.key ?: "none"} in ${attentionRefreshedAtMs - at} ms")
            val moveMarker = if (filter != null) "$ATTENTION_FORCE_MOVE:$filter" else ATTENTION_FORCE_MOVE
            jarvis.agent.fire(
                com.kbhatiya999.jarvis.core.agent.Trigger.Timer(
                    key = "attention:manual:$at",
                    id = WakeFeature.TIMER,
                    payload = WakePlan(at, WakeReason.FLOOR, moveId = moveMarker).payload(),
                    scheduledAt = at,
                ),
            )
        }
    }

    /** Small Win #5: Returns all non-converted [AttentionItem]s sorted by weight DESC, dueMs ASC, and title ASC for `ReviewScreen`. */
    fun readinessItems(): List<AttentionItem> {
        val ws = currentWorkingSet()
        val pacer = settings.attentionPacer()
        val todayStr = jarvis.agent.clock.localDate(now)
        val startOfDayMs = jarvis.agent.clock.parseLocal("${todayStr}T00:00") ?: 0L
        return AttentionDetector.scan(
            projectedCatalogue(), ws, now, jarvis.agent.clock::describe,
            slots = todaySlots(ws), day = todayStr, pacer = pacer, neglect = settings.neglect(), startOfDayMs = startOfDayMs, dayMode = currentDayMode(),
        )
            .filter { (pacer.get(it.key)?.convertedAtMs ?: 0L) == 0L }
            .sortedWith(
                compareByDescending<AttentionItem> { it.weight }
                    .thenBy { it.dueMs ?: Long.MAX_VALUE }
                    .thenBy { it.title.lowercase() },
            )
    }

    /** Quick Win: Returns >7d unlinked `audit_mark: 'review'|'ungrounded'` clarify items suppressed from voice wakes. */
    fun staleClarifyItems(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> =
        AttentionDetector.staleClarifyItems(projectedCatalogue(), currentWorkingSet(), now)

    /** Plan 66 (`66/1.2`): Official PARA + Horizon 2 Areas of Focus diagnostic (pure facts, zero synthetic status labels). */
    fun areaHealth(): AreaHealth.Report =
        AreaHealth.scan(projectedCatalogue(), currentWorkingSet(), now, jarvis.agent.clock::localDate)

    /** Plan 66 (`66/1.3`): 3-stage GTD Weekly Review summary (Get Clear -> Get Current -> Get Creative). */
    fun weeklyReviewStages(): WeeklyReviewStages.Report {
        val ws = currentWorkingSet()
        val cards = decideCards()
        val stalled = stalledProjects()
        val tree = paraTree()
        val areas = areaHealth()
        return WeeklyReviewStages.build(
            capturesWaiting = ws?.sync?.capturesWaiting ?: 0,
            unsortedRaw = ws?.unsortedRaw ?: 0,
            unsortedInbox = ws?.unsortedInbox ?: 0,
            unsortedJournal = ws?.unsortedJournal ?: 0,
            staleUngroundedCount = staleClarifyItems().size,
            overdueNudgesCount = staleUndatedNudges().size,
            stuckCount = cards.count { it.kind == Decide.Kind.STUCK },
            waitingForCount = ws?.waitingFor?.size ?: 0,
            activeProjects = tree.health.activeProjects,
            projectCap = ParaHealth.ACTIVE_PROJECT_CAP,
            stalledProjectsCount = stalled.size,
            migrateCount = cards.count { it.kind == Decide.Kind.MIGRATE },
            somedayMaybeCount = futureLog().size,
            areaHealth = areas,
        )
    }

    /** 65/1.1 Returns active undated (`due_kind = 'none'`) tasks whose `next_nudge_at` is >48h overdue, kept out of `Now`/`Today` and surfaced in `Review`. */
    fun staleUndatedNudges(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> {
        val ws = currentWorkingSet()
        val out = ArrayList<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry>()
        val seen = HashSet<String>()
        projectedCatalogue().forEach { c ->
            val active = c.status == null || c.status == "active"
            val isTask = "Task" in c.kinds
            if (!c.archived && c.visibility != "vault" && active && isTask && c.horizon != "future" && !Pause.paused(c.status, c.wakeAtMs, now)) {
                val parked = CheckInScore.isParkedMilestone(
                    status = c.status,
                    waitingOn = c.waitingOn,
                    parkedUntilMs = c.parkedUntilMs,
                    wakeAtMs = c.wakeAtMs,
                    dueMs = c.dueMs,
                    blockerCount = c.blockedBy.size,
                    actionableCount = c.nextActions ?: 1,
                    now = now,
                )
                if (!parked && NowPicker.isStaleUndatedNudge(c.dueMs, c.dueKind == "hard", c.dueKind, c.nudgeMs, now)) {
                    seen += c.id
                    out += c
                }
            }
        }
        ws?.deadlines.orEmpty().forEach { d ->
            if (d.id !in seen && d.visibility != "vault" && d.horizon != "future" && NowPicker.isStaleUndatedNudge(d, now)) {
                seen += d.id
                out += com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry(
                    id = d.id,
                    kinds = listOf("Task"),
                    title = d.title,
                    home = null,
                    status = "active",
                    visibility = d.visibility,
                    dueMs = d.dueMs,
                    dueKind = d.dueKind ?: if (d.hard) "hard" else "none",
                    leadDays = d.leadDays,
                    criticality = d.criticality,
                    essential = d.essential,
                    nudgeMs = d.nextNudgeMs,
                    fit = d.fit,
                    horizon = d.horizon,
                    timeAnchor = d.timeAnchor,
                    waitingOn = d.waitingOn,
                    code = d.code,
                    altCodes = d.altCodes,
                    nudgeAction = d.nudgeAction,
                    nudgeReason = d.nudgeReason,
                    parkedUntilMs = d.parkedUntilMs,
                )
            }
        }
        return out.sortedBy { it.nudgeMs ?: Long.MAX_VALUE }
    }

    /** Quick Win: Dispatches an atomic `@jarvis` archive pass for stale ungrounded items with `autoReturn = true`. */
    fun archiveStaleItems(items: List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry>): String {
        if (items.isEmpty()) return "No stale ungrounded items to archive."
        val host = handOffHost ?: return "This device cannot open Gemini."
        val targets = items.map { c ->
            buildString {
                if (!c.code.isNullOrBlank()) append("${c.code} ")
                append("id=${c.id}")
                if (c.visibility == "normal" && c.title.isNotBlank()) append(" (“${c.title}”)")
            }
        }
        val composed = GeminiPromptComposer.composeArchiveStale(targets, jarvis.agent.clock.nowForPrompt())
        handOffStarted()
        settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), now))
        jarvis.chats.note(Message.ROUTE, "archive stale dispatched · ${items.joinToString(", ") { it.code ?: it.id }}")
        scheduleFollowUp()
        scope.launch {
            val liveSync = kotlinx.coroutines.withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
            if (liveSync != null) lastHandOffSyncVersion = liveSync
        }
        host.prepareForLaunch()
        return if (settings.handOffInBrowser) host.dispatchOnWeb(composed, autoReturn = true) else host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
    }

    /** Small Win #5 + #7: Composes a `@jarvis` update for complex/nuanced [item], marks converted, and launches Chrome with `autoReturn = true`. */
    fun dispatchAttentionFix(item: AttentionItem, decision: String): String {
        val host = handOffHost ?: return "This device cannot open Gemini."
        val clean = decision.trim().ifEmpty { item.openingLine }
        val composed = GeminiPromptComposer.compose(
            GeminiPromptComposer.Intent(
                itemId = item.itemId,
                code = item.code,
                title = item.title,
                kind = item.kind.name,
                userDecision = clean,
                rescue = item.rescue,
            ),
            jarvis.agent.clock.nowForPrompt(),
        )
        settings.saveAttentionPacer(AttentionPacer.onConverted(settings.attentionPacer(), item.key, now))
        handOffStarted()
        settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), now))
        jarvis.chats.note(Message.ROUTE, "quick-fix dispatched · ${item.code ?: item.title.ifBlank { item.itemId }} · $clean")
        scheduleFollowUp()
        JarvisLog.i("Attention", "quick-fix dispatch ${item.key} (${composed.length} chars)")
        return if (settings.handOffInBrowser) host.dispatchOnWeb(composed, autoReturn = true) else host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
    }

    /** Small Win #7 + Quick Win Patch: Dispatches deterministic `essential` button taps in `ReviewScreen` safely through Gemini (`autoReturn = true`, respecting `inboxWall`). */
    suspend fun dispatchDirectEssential(item: AttentionItem, essential: Boolean): String {
        val spec = DirectKnob.Spec(essential = essential, summary = "essential=$essential")
        return applyDirectKnobUpdate(
            itemId = item.itemId,
            title = item.title,
            code = item.code,
            kind = item.kind.name,
            pacerKey = item.key,
            spec = spec,
            fromVoice = false,
        )
    }

    /** Large Win #1: Executes allowlisted single-node scalar updates via Tier A direct Cypher (`<1s`, zero Chrome), falling back to Tier B Chrome handover when needed. */
    fun voiceSetItemField(
        itemQuery: String,
        essentialStr: String,
        winStartStr: String,
        winEndStr: String,
        prepLeadStr: String,
        dueAtStr: String,
        horizonStr: String = "",
        statusStr: String = "",
        done: (String) -> Unit,
    ) {
        scope.launch {
            val active = resolveActiveAttention()
            val q = itemQuery.trim()
            val cat = projectedCatalogue()
            val match = if (q.isNotEmpty()) {
                val upper = q.uppercase()
                cat.firstOrNull { it.id == q || it.code?.equals(upper, ignoreCase = true) == true }
                    ?: cat.firstOrNull { it.title.equals(q, ignoreCase = true) }
                    ?: cat.firstOrNull { it.title.contains(q, ignoreCase = true) }
            } else null
            val targetId = match?.id ?: active?.itemId
            if (targetId.isNullOrBlank()) {
                done("Could not match item \"$itemQuery\"; ask which item they meant.")
                return@launch
            }
            val ess = when (essentialStr.trim().lowercase()) {
                "true", "yes", "essential" -> true
                "false", "no", "flexible" -> false
                "" -> null
                else -> { done("Invalid essential value \"$essentialStr\" (use true or false)."); return@launch }
            }
            val wsMin = if (winStartStr.isBlank()) null else DirectKnob.parseTimeMin(winStartStr) ?: run {
                done("Could not parse win_start \"$winStartStr\" (use HH:MM)."); return@launch
            }
            val weMin = if (winEndStr.isBlank()) null else DirectKnob.parseTimeMin(winEndStr) ?: run {
                done("Could not parse win_end \"$winEndStr\" (use HH:MM)."); return@launch
            }
            val prep = if (prepLeadStr.isBlank()) null else prepLeadStr.trim().toIntOrNull()?.coerceAtLeast(0) ?: run {
                done("Invalid prep_lead_min \"$prepLeadStr\"."); return@launch
            }
            val dueMs = if (dueAtStr.isBlank()) null else DirectKnob.parseDueMs(dueAtStr, jarvis.agent.clock, now) ?: run {
                done("Could not parse due_at \"$dueAtStr\" (use YYYY-MM-DDTHH:MM)."); return@launch
            }
            val hzNorm = horizonStr.trim().lowercase()
            val horizonVal = if (hzNorm.isEmpty()) null else hzNorm.takeIf { it in TieredWall.ALLOWED_HORIZONS } ?: run {
                done("Invalid horizon \"$horizonStr\" (use today, week, month, or future)."); return@launch
            }
            val stNorm = statusStr.trim().lowercase()
            val statusVal = if (stNorm.isEmpty()) null else stNorm.takeIf { it in TieredWall.ALLOWED_STATUSES } ?: run {
                done("Invalid status \"$statusStr\" (use done, active, or waiting)."); return@launch
            }
            val (autoNextNudge, clearWinEnd, autoHorizon) = if (dueMs != null) {
                DirectKnob.dueMoveCleanup(dueMs, jarvis.agent.clock, now)
            } else {
                Triple(null, false, null)
            }
            val effectiveHorizon = horizonVal ?: autoHorizon
            val summary = listOfNotNull(
                ess?.let { "essential=$it" },
                wsMin?.let { "win_start=${it / 60}:${(it % 60).toString().padStart(2, '0')}" },
                weMin?.let { "win_end=${it / 60}:${(it % 60).toString().padStart(2, '0')}" },
                prep?.let { "prep_lead_min=$it" },
                dueMs?.let { "due_at=${jarvis.agent.clock.describe(it)}" },
                autoNextNudge?.let { "next_nudge_at=${jarvis.agent.clock.describe(it)}" },
                if (clearWinEnd) "window_end=null" else null,
                effectiveHorizon?.let { "horizon=$it" },
                statusVal?.let { "status=$it" },
            ).joinToString(", ")
            val spec = DirectKnob.Spec(ess, wsMin, weMin, prep, dueMs, autoNextNudge, clearWinEnd, effectiveHorizon, statusVal, summary)
            if (!spec.hasAny) {
                done("No field change supplied; ask for the exact value.")
                return@launch
            }
            val pacerKey = if (active != null && active.itemId == targetId) active.key else null
            val targetCode = match?.code ?: active?.code
            val targetKind = active?.kind?.name.orEmpty()
            if (pacerKey != null) {
                attentionActionTaken = true
                activeAttentionItem = null
                val curLog = settings.wakeLog()
                if (curLog.pendingAttentionKey != null || curLog.pendingAttentionKind != null) {
                    settings.saveWakeLog(curLog.copy(pendingAttentionKey = null, pendingAttentionKind = null))
                }
            }
            val res = applyDirectKnobUpdate(
                itemId = targetId,
                title = match?.title ?: active?.title.orEmpty(),
                code = targetCode,
                kind = targetKind,
                pacerKey = pacerKey,
                spec = spec,
                fromVoice = true,
                onVoiceReady = done,
            )
            if (handOffHost == null) done(res)
        }
    }

    /**
     * Large Win #1 (Tiered inboxWall): Patches local phone caches immediately (`< 5 ms`), cancels stale alarms on deadline moves,
     * executes allowlisted scalar writes directly against Neo4j (`Tier A`: node + `:PhoneChange {status:'applied'}` + `PhoneSync` bump in ~300–500 ms),
     * and falls back to `Tier B` (`GeminiPromptComposer` + Chrome `autoReturn = true`) only when the target is ineligible or not yet in Neo4j.
     */
    private suspend fun applyDirectKnobUpdate(
        itemId: String,
        title: String,
        code: String? = null,
        kind: String = "",
        pacerKey: String?,
        spec: DirectKnob.Spec,
        fromVoice: Boolean = false,
        onVoiceReady: ((String) -> Unit)? = null,
    ): String {
        val catEntry = projectedCatalogue().firstOrNull { it.id == itemId }
        val started = now
        patchCatalogue { cur ->
            cur.map { c ->
                if (c.id != itemId) c
                else c.copy(
                    essential = spec.essential ?: c.essential,
                    essentialSet = if (spec.essential != null) true else c.essentialSet,
                    winStart = spec.winStartMin ?: c.winStart,
                    winEnd = if (spec.clearWindowEnd) null else (spec.winEndMin ?: c.winEnd),
                    prepLeadMin = spec.prepLeadMin ?: c.prepLeadMin,
                    dueMs = spec.dueAtMs ?: c.dueMs,
                    nudgeMs = spec.nextNudgeAtMs ?: c.nudgeMs,
                    horizon = spec.newHorizon ?: c.horizon,
                    fit = spec.fit ?: c.fit,
                    status = spec.status ?: c.status,
                    nudgeAction = null,
                    nudgeReason = null,
                    updatedMs = started,
                )
            }
        }
        patchWs { cur ->
            fun patchRow(o: JsonObject): JsonObject {
                if (o.str("id") != itemId) return o
                return JsonObject(o + buildMap {
                    spec.essential?.let { put("essential", JsonPrimitive(it)) }
                    spec.winStartMin?.let { put("win_start", JsonPrimitive(it)) }
                    spec.winEndMin?.let { put("win_end", JsonPrimitive(it)) }
                    spec.prepLeadMin?.let { put("prep_lead_min", JsonPrimitive(it)) }
                    spec.dueAtMs?.let { put("due_ms", JsonPrimitive(it)) }
                    spec.nextNudgeAtMs?.let { put("nudge_ms", JsonPrimitive(it)) }
                    if (spec.clearWindowEnd) {
                        put("win_ms", kotlinx.serialization.json.JsonNull)
                        put("win_end", kotlinx.serialization.json.JsonNull)
                    }
                    spec.newHorizon?.let { put("horizon", JsonPrimitive(it)) }
                    spec.fit?.let { put("fit", JsonPrimitive(it)) }
                    spec.status?.let { put("status", JsonPrimitive(it)) }
                    put("nudge_action", kotlinx.serialization.json.JsonNull)
                    put("nudge_reason", kotlinx.serialization.json.JsonNull)
                    put("upd_ms", JsonPrimitive(started))
                })
            }
            cur.copy(
                sections = JsonObject(
                    cur.sections + mapOf(
                        "routines" to JsonArray(cur.list("routines").map(::patchRow)),
                        "routine_rules" to JsonArray(cur.list("routine_rules").map(::patchRow)),
                        "deadlines" to JsonArray(cur.list("deadlines").map(::patchRow)),
                    ),
                ),
            )
        }
        if (spec.dueAtMs != null) {
            val cutoff = spec.nextNudgeAtMs ?: spec.dueAtMs
            if (cutoff > now) jarvis.agent.timedReminders.cancelBefore(itemId, cutoff)
            currentWorkingSet()?.let { curWs ->
                val curPacer = settings.attentionPacer()
                val synced = AttentionPacer.syncDeadlines(curPacer, curWs.deadlines, now)
                if (synced !== curPacer) settings.saveAttentionPacer(synced)
            }
        }
        val keyToConvert = pacerKey ?: readinessItems().firstOrNull {
            it.itemId == itemId && (
                (spec.essential != null && it.kind == AttentionKind.ESSENTIAL_UNSET) ||
                    ((spec.winStartMin != null || spec.winEndMin != null) && (it.kind == AttentionKind.WINDOW_BROKEN || it.kind == AttentionKind.WINDOW_MISSING)) ||
                    it.kind == AttentionKind.NUANCE_FOLLOWUP
                )
        }?.key
        if (keyToConvert != null) {
            settings.saveAttentionPacer(AttentionPacer.onConverted(settings.attentionPacer(), keyToConvert, now))
        }
        recomputeView()
        planNextWake()

        val label = title.ifBlank { itemId }
        val targetKind = catEntry?.let { ParaTree.kindOf(it) } ?: kind.ifBlank { "Routine" }
        val vis = catEntry?.visibility ?: "normal"
        if (TieredWall.canApplyDirectNode(itemId, spec, catEntry) && settings.neo4jConfigured && settings.graphReady) {
            val t0 = jarvis.platform.nowMillis()
            val w = TieredWall.buildDirectNodeWrite(
                changeId = "tier-a:${itemId}:$t0",
                itemId = itemId,
                title = label,
                targetKind = targetKind,
                visibility = vis,
                source = if (fromVoice) "voice" else "review",
                why = spec.summary,
                spec = spec,
                nowMs = t0,
            )
            var fallbackToTierB = false
            try {
                val res = graph.run(w.statement, w.params, write = true)
                val elapsedMs = (jarvis.platform.nowMillis() - t0).coerceAtLeast(1L)
                if (res.rows.isNotEmpty()) {
                    val syncVer = (res.rows.firstOrNull()?.getOrNull(1) as? JsonPrimitive)?.longOrNull
                    JarvisLog.i("TieredWall", "Tier A direct write $itemId (${spec.summary}) in ${elapsedMs}ms (sync=$syncVer) -> :PhoneChange(applied)")
                    jarvis.chats.note(Message.ROUTE, "tier A direct write · ${code ?: label} · ${spec.summary} (${elapsedMs}ms)")
                    val okMsg = "Saved ${spec.summary} directly in ${elapsedMs}ms."
                    if (fromVoice) {
                        onVoiceReady?.invoke("Updated ${spec.summary} directly in Neo4j (${elapsedMs}ms). Confirm briefly aloud to the user and continue.")
                    }
                    return okMsg
                }
                fallbackToTierB = true
                JarvisLog.w("TieredWall", "Tier A target $itemId not found in Neo4j; falling back to Tier B Chrome dispatch")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException && !e.unreachable && e.message == WalledGraph.REFUSAL) {
                    fallbackToTierB = true
                    JarvisLog.w("TieredWall", "Tier A blocked by wall for $itemId; falling back to Tier B")
                } else {
                    queue.add(w)
                    val dt = (jarvis.platform.nowMillis() - t0).coerceAtLeast(1L)
                    JarvisLog.w("TieredWall", "Tier A offline for $itemId after ${dt}ms; queued direct write", e)
                    jarvis.chats.note(Message.ROUTE, "tier A queued offline · ${code ?: label} · ${spec.summary}")
                    val offlineMsg = "Saved locally and queued ${spec.summary} for direct Neo4j sync."
                    if (fromVoice) {
                        onVoiceReady?.invoke("Updated ${spec.summary} locally and queued for direct sync (offline). Confirm briefly aloud.")
                    }
                    return offlineMsg
                }
            }
            if (!fallbackToTierB) return "Saved ${spec.summary}."
        } else if (TieredWall.canApplyDirectNode(itemId, spec, catEntry)) {
            val t0 = jarvis.platform.nowMillis()
            queue.add(
                TieredWall.buildDirectNodeWrite(
                    changeId = "tier-a:${itemId}:$t0",
                    itemId = itemId,
                    title = label,
                    targetKind = targetKind,
                    visibility = vis,
                    source = if (fromVoice) "voice" else "review",
                    why = spec.summary,
                    spec = spec,
                    nowMs = t0,
                ),
            )
            JarvisLog.i("TieredWall", "Tier A queued locally (Neo4j unready) for $itemId (${spec.summary})")
            val queuedLocalMsg = "Saved locally and queued ${spec.summary} for direct Neo4j sync."
            if (fromVoice) onVoiceReady?.invoke("Updated ${spec.summary} locally for direct sync. Confirm briefly aloud.")
            return queuedLocalMsg
        }

        // Tier B fallback: Gemini Web handover (`GeminiPromptComposer` + Chrome `autoReturn = true`)
        val composed = GeminiPromptComposer.compose(
            GeminiPromptComposer.Intent(
                itemId = itemId,
                code = code,
                title = title,
                kind = kind,
                userDecision = "Set ${spec.summary}",
                rescue = false,
            ),
            jarvis.agent.clock.nowForPrompt(),
        )
        val host = handOffHost
        if (host == null) {
            val msg = "This device cannot open Gemini (${spec.summary})."
            onVoiceReady?.invoke(msg)
            return msg
        }
        handOffStarted()
        settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), now))
        jarvis.chats.note(Message.ROUTE, "tier B knob dispatch · $label · ${spec.summary}")
        scheduleFollowUp()
        JarvisLog.i("Attention", "Tier B knob dispatch on $itemId (${spec.summary}) via GeminiPromptComposer (${composed.length} chars)")
        return if (!fromVoice || host.canAutoLaunch()) {
            if (fromVoice) {
                onVoiceReady?.invoke("Opening Gemini now (${spec.summary}). Say briefly: \"Got it, opening Gemini now to update that.\" and call end_conversation.")
                val t0 = now
                val liveSync = kotlinx.coroutines.withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
                if (liveSync != null) lastHandOffSyncVersion = liveSync
                val waitLeft = (t0 + 1_500L - now).coerceAtLeast(0L)
                if (waitLeft > 0L) kotlinx.coroutines.delay(waitLeft)
            } else {
                val liveSync = kotlinx.coroutines.withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
                if (liveSync != null) lastHandOffSyncVersion = liveSync
            }
            onPrepareGeminiLaunch?.invoke()
            host.prepareForLaunch()
            if (settings.handOffInBrowser) host.dispatchOnWeb(composed, autoReturn = true)
            else host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
        } else {
            addToTray(composed, Source.VOICE, "knob update queued", emptyList(), null)
            copyWaiting(interactive = false)
            val queuedMsg = "Phone is locked or busy, so I queued ${spec.summary} for Gemini in a notification."
            onVoiceReady?.invoke(queuedMsg)
            queuedMsg
        }
    }

    /** Small Win #5: Launches a live voice coaching turn directly on [item] when tapped from `ReviewScreen`. */
    fun pitchAttentionByVoice(item: AttentionItem): String {
        val output = jarvis.agent.output ?: return "Active voice mode is off; turn it on or tap Fix in Gemini."
        val clock = jarvis.agent.clock
        val day = clock.localDate(now)
        val curLog = settings.wakeLog().let { if (it.day != day) it.copy(day = day, spokenToday = 0) else it }
        activeAttentionItem = item
        attentionActionTaken = false
        settings.saveAttentionPacer(AttentionPacer.onShown(settings.attentionPacer(), item, now))
        settings.saveWakeLog(
            curLog.copy(
                spokenToday = curLog.spokenToday + 1,
                lastSpokeAt = now,
                pendingTalkAbout = item.itemId,
                raisedAbout = item.itemId,
                raisedAt = now,
                pendingTalk = item.openingLine,
                pendingTalkAt = now,
                pendingAttentionKey = item.key,
                pendingAttentionKind = item.kind.name,
            ),
        )
        val talk = com.kbhatiya999.jarvis.core.agent.Outcome.Speak(
            prompt = com.kbhatiya999.jarvis.core.Prompts.wakeTalk(item.openingLine, clock.nowForPrompt(), item.contextHint),
            cue = "(You are starting this conversation: say it now.)",
            fallbackTitle = "Jarvis",
            fallbackText = item.openingLine,
            source = WAKE_SOURCE,
            why = "attention: ${item.kind.name.lowercase()}",
            proactive = true,
            voiceOk = item.visibility == "normal" || proactiveHost?.senses()?.headphones == true || jarvis.active.privateAloud == com.kbhatiya999.jarvis.core.ActiveMode.PRIVATE_ALWAYS,
            aboutId = item.itemId,
        )
        return if (output.speak(talk)) {
            JarvisLog.i("Attention", "voice-coach launched from Review for ${item.key}")
            "Coaching by voice on “${item.title.ifBlank { item.itemId }}”…"
        } else {
            activeAttentionItem = null
            "Voice is busy or quiet right now; try Fix in Gemini instead."
        }
    }

    /**
     * Jarvis woke on its own: it reads what it knows again, checks it may speak, makes sure a planned talk still stands (Gemini may have moved it),
     * and lets the quick side decide what, if anything, is worth raising. Speaking up becomes a voice talk; silence is logged. Always re-arms.
     */
    suspend fun wake(plan: WakePlan): com.kbhatiya999.jarvis.core.agent.Outcome {
        val o = wakeNow(plan)
        // 30/6.2 the wake log's daily tally: a wake made, and whether it ended without a word
        settings.addWakeTally(jarvis.agent.clock.localDate(now), Weekly.Tally(woke = 1, silent = if (o is com.kbhatiya999.jarvis.core.agent.Outcome.Silent) 1 else 0))
        return o
    }

    private suspend fun wakeNow(plan: WakePlan): com.kbhatiya999.jarvis.core.agent.Outcome = runLock.withLock {
        val clock = jarvis.agent.clock
        val day = clock.localDate(now)
        var log = settings.wakeLog().let { if (it.day != day) it.copy(day = day, spokenToday = 0) else it }
        log = log.copy(
            eveningDay = if (plan.reason == WakeReason.EVENING) day else log.eveningDay,
            lastWakeAt = now,
            followUpAt = if (plan.reason == WakeReason.FOLLOW_UP) 0 else log.followUpAt,
            retryAt = if (plan.reason == WakeReason.RETRY) 0 else log.retryAt,
        )
        settings.saveWakeLog(log)
        if (plan.reason == WakeReason.MORNING && settings.morningPendingUntil > 0L) settings.morningPendingUntil = 0L
        JarvisLog.i("Wake", "woke: ${plan.reason.name.lowercase()}" + (plan.aboutId?.let { " about $it" } ?: ""))
        val forceAttention = plan.reason == WakeReason.FLOOR && (plan.moveId == ATTENTION_FORCE_MOVE || plan.moveId?.startsWith("$ATTENTION_FORCE_MOVE:") == true)
        val attentionKindFilter = plan.moveId?.takeIf { it.startsWith("$ATTENTION_FORCE_MOVE:") }?.removePrefix("$ATTENTION_FORCE_MOVE:")?.takeIf { it.isNotBlank() }
        try {
            proactiveHost?.snapshot()?.let { senseChanged(it) }
            flushQueue()
            val ws = if (forceAttention && attentionRefreshedAtMs > 0L && now - attentionRefreshedAtMs < ATTENTION_FRESH_MS) {
                attentionRefreshedAtMs = 0L
                currentWorkingSet() ?: refreshWorkingSet()
            } else {
                refreshWorkingSet() ?: currentWorkingSet()
            }
            val senses = proactiveHost?.senses()
            // 30/5.1 the first unlock of the day only requests legacy Basics when Person {id:'me'} anchors and local anchors are absent.
            if (plan.reason == WakeReason.MORNING && settings.geminiBasicsMorning && ws != null && legacyBasicsNeeded(ws) && !Basics.writtenToday(ws.basicsAtMs, now, clock)) askGeminiForBasics("the first unlock of the day")
            // 30/4.3 and 30/5.1 the sort time: the one quiet notification about what waits for Gemini (at most one a day); with the evening wrap off that is all this wake does
            if (plan.reason == WakeReason.EVENING) {
                val posted = dailyNotice()
                if (!jarvis.active.eveningLookBack) return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent(if (posted) "the sort time: told you what waits for Gemini" else "the sort time: nothing waits for Gemini")
            }
            if (plan.reason == WakeReason.NIGHT_SORT) {
                if (senses != null && !senses.notes.contains(CHARGING)) return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("night sorting waits for the charger")
                if (senses != null && !senses.notes.contains(UNMETERED)) return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("night sorting waits for Wi-Fi")
                runWake(WakeSituation.describe(plan, ws, now, clock, senses, settings.pendingHandOffs(), log), deep = true)?.let { if (it.wrote) refreshWorkingSet() }
                return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("sorted what was unsorted during the night")
            }
            // 30/3.1 the gate comes before any model: a refused wake costs nothing. The holds are the old "must stay quiet" (speaking up off, asked for quiet, quiet hours, the cap, the wait, the free-model pause).
            val ledger0 = settings.ledger()
            val state = speakState(senses, log)
            val budget = settings.budget()
            val wakeKind = when (plan.reason) {
                WakeReason.MORNING, WakeReason.BAND_END, WakeReason.EVENING, WakeReason.FOLLOW_UP -> SpeakPolicy.Kind.RHYTHM
                WakeReason.RETRY -> if (log.pendingTalkTag == MORNING_TAG) SpeakPolicy.Kind.RHYTHM else SpeakPolicy.Kind.RETRY
                WakeReason.FLOOR -> SpeakPolicy.Kind.LOOK
                WakeReason.PLANNED, WakeReason.NIGHT_SORT -> SpeakPolicy.Kind.ITEM
            }
            val hasFastLaneCutoff = (plan.reason == WakeReason.PLANNED || plan.reason == WakeReason.FLOOR) && (
                ws?.intentions.orEmpty().any { WakeCandidates.isFastLaneCutoff(it, ws, now) } ||
                    ws?.deadlines.orEmpty().any { it.hard && it.dueMs != null && it.dueMs >= now && it.dueMs - now <= AttentionPacer.FAST_LANE_MS }
                )
            val holdLimits = if (forceAttention || hasFastLaneCutoff) state.limits.copy(lastSpokeAt = 0L) else state.limits
            SpeakPolicy.hold(holdLimits, now, wakeKind, clock::describe)?.let {
                return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("woke (${plan.reason.name.lowercase()}) but stayed quiet: $it")
            }
            // 42/1.1 In the morning band before 10:30 fallback, wait quietly if the phone is locked without burning morningDay.
            if (plan.reason == WakeReason.MORNING) {
                if (settings.morningDay == day) return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("morning check-in already delivered today")
                if (senses?.inUse == false && !Morning.pastFallback(state.hour, state.minute % 60)) {
                    return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("waiting for unlock in morning band")
                }
            }
            // 42/3.3 Collapsed Band-End check-in fires only while open essentials or unclosed band picks remain.
            val bandCheck = if (plan.reason == WakeReason.BAND_END) {
                bandEndCheckIn(ws) ?: return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("band-end essentials and focus picks already closed")
            } else null
            // 30/3.4 a regular look never runs in the night window (the planner does not plan one there; a late timer or a restart can still deliver one).
            if (plan.reason == WakeReason.FLOOR && state.night) return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("woke (floor) but stayed quiet: night: no looks around")
            // 30/3.3 what is due within the window, or found by this one wake, is decided one by one and becomes one talk.
            val dm = currentDayMode()
            val dmConfirmed = isDayModeConfirmedToday()
            val allSlots = todaySlots(ws)
            val slots = if (dm == DayMode.OFFICE) allSlots else allSlots.filterNot { DayMode.shouldSuppress(it.title, dm) }
            val replay = log.pendingTalk?.takeIf { plan.reason == WakeReason.RETRY && now - log.pendingTalkAt < RETRY_TALK_MAX_AGE_MS }
            val steps = WakeCandidates.forDayMode(WakeCandidates.steps(ws, slots, now, settings.talkAbout(), jarvis.agent.timedReminders.exactMoveIds(), jarvis.agent.timedReminders.exactTimers(), ledger0, derivedRaises(ws)), dm)
            val rawEntries = WakeCandidates.entries(plan, ws, now, steps, slots, ledger0, gateRules(), budget.voiceFromUrgency, log.pendingTalkAbout, useFit = Contract.supports(ws?.handshake, Contract.F_PLAN_RECORD))
            val entries = if (plan.reason == WakeReason.RETRY && log.pendingTalkTag == MORNING_TAG) {
                rawEntries.map { it.copy(candidate = it.candidate.copy(origin = SpeakPolicy.Origin.RHYTHM)) }
            } else {
                rawEntries
            }
            val decided = entries.map { it to SpeakPolicy.decide(it.candidate, state, ledger0, budget, now, clock::describe) }
            val assembly = Batch.assemble(decided.map { it.first.candidate to it.second }, gateRules())
            val byId = entries.associateBy { it.candidate.key }
            fun entryOf(c: SpeakPolicy.Candidate) = byId.getValue(c.key)
            decided.forEach { (e, d) -> JarvisLog.i("Wake", "gate: ${e.candidate.title.ifBlank { e.candidate.id }} -> ${d::class.simpleName?.lowercase()} (${d.reason})") }
            // what the gate kept for the digest is written down (and is handled: it is not raised again)
            fun digestRows(why: String, extra: List<SpeakPolicy.Candidate> = emptyList()) {
                val rows = (assembly.digested + extra).distinctBy { it.key }.map { Ledger.row(it, now, now, SpeakPolicy.Channel.DIGEST, Reaction.NONE, why) }
                if (rows.isNotEmpty()) settings.saveLedger(settings.ledger().with(rows))
            }
            val morning = plan.reason == WakeReason.MORNING
            val isEvening = plan.reason == WakeReason.EVENING
            val hasRhythmOrReplay = replay != null || morning || bandCheck != null || isEvening
            val itemEntries = if (assembly.channel != null) {
                (assembly.spoken + assembly.offered).filter { it.origin.kind == SpeakPolicy.Kind.ITEM }
            } else emptyList()
            val attentionCandidate = if (!hasRhythmOrReplay) selectAttentionPick(ws, state, slots, kindFilter = attentionKindFilter) else null
            val attentionOutranksLowUrgency = attentionCandidate != null &&
                (attentionCandidate.rescue ||
                    attentionCandidate.kind == AttentionKind.TRANSITION ||
                    attentionCandidate.kind == AttentionKind.POST_EVENT ||
                    AttentionPacer.isImminentHard(attentionCandidate, now)) &&
                itemEntries.none { it.urgency > 2 }
            val attentionPick = when {
                forceAttention -> attentionCandidate
                hasRhythmOrReplay -> null
                itemEntries.isEmpty() -> attentionCandidate
                attentionOutranksLowUrgency -> attentionCandidate
                else -> null
            }
            if (assembly.channel == null && attentionPick == null) {
                digestRows("kept for the digest")
                val why = when {
                    entries.isEmpty() && plan.reason == WakeReason.PLANNED && plan.moveId?.startsWith(RoutineSchedule.SLOT_PREFIX) == true -> "the routine slot about ${plan.aboutId} was reported or is not today's any more"
                    entries.isEmpty() && plan.reason == WakeReason.PLANNED -> "the talk planned about ${plan.aboutId} was moved, done or cleared since"
                    else -> "woke (${plan.reason.name.lowercase()}) but stayed quiet: " + assembly.summary()
                }
                return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent(why)
            }
            // 30/3.4 a regular look at a state that is the same as the last silent look can find nothing new: no request.
            val fingerprint = if (plan.reason == WakeReason.FLOOR && attentionPick == null) IdleLook.fingerprint(ws, assembly.spoken + assembly.offered + listOfNotNull(assembly.rhythm), IdleLook.sensesClass(state.canSpeak, state.headphones, state.asleep, state.inUse, state.meeting, state.car), IdleLook.dayPart(state.hour), ledger0, state.dayStartMs) else null
            if (fingerprint != null) settings.idleLook()?.takeIf { IdleLook.unchanged(it, fingerprint) }?.let { seen ->
                digestRows("kept for the digest")
                JarvisLog.i("Wake", "nothing changed since ${clock.describe(seen.at)}: no model asked")
                return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("nothing changed since ${clock.describe(seen.at)}")
            }
            // 30/5.1 on the morning the one passed hard deadline nobody answered is asked in the brief (30/4.2), once: it is not also one of the urgent items
            val passed = if (morning) Climb.passed(ws, ledger0, now, settings.overdueAsked()).take(1) else emptyList()
            // 14/2.4 a planned talk is a nudge, not a record: the graph says whether the item is still open and still has a step. One that is gone is not spoken, and the next item takes its place.
            val facts = HashMap<String, PlanFacts?>()
            val goneWhy = ArrayList<String>()
            val spokenEntries = ArrayList<WakeCandidates.Entry>()
            val offeredEntries = ArrayList<WakeCandidates.Entry>()
            if (attentionPick == null) {
                for (c in assembly.spoken + assembly.offered) {
                    val e = entryOf(c)
                    if (c.id in passed.map { it.id }) continue
                    if (spokenEntries.size >= (gateRules().maxSpoken - passed.size).coerceAtLeast(1)) { offeredEntries += e; continue }
                    val f = if (e.intention != null && e.slot == null && !ReadyChecks.isDerived(e.intention.moveId)) planFacts(c.id) else null
                    if (f?.gone != null) { goneWhy += "the talk planned about ${c.id} is no longer true in your memory (${f.gone})"; continue }
                    facts[c.id] = f
                    spokenEntries += e
                }
            }
            // 40/4.3 a heavy item (marked only by the graph) is asked about first, alone: "Is today a good day to talk about X?" The words are fixed and no model is asked.
            val heavyIds = ws?.heavyIds.orEmpty()
            val heavyEntry = if (replay == null) spokenEntries.firstOrNull { HeavyAsk.isHeavy(it.candidate.id, heavyIds) } else null
            if (heavyEntry != null) { spokenEntries.retainAll { it === heavyEntry }; offeredEntries.clear() }
            // 40/6.2 and 40/6.3 a readiness check or a sentinel raise is also said alone, in its fixed words, with no model
            val readyEntry = if (replay == null && heavyEntry == null) spokenEntries.firstOrNull { ReadyChecks.isDerived(it.intention?.moveId) } else null
            if (readyEntry != null) { spokenEntries.retainAll { it === readyEntry }; offeredEntries.clear() }
            val rhythm = if (heavyEntry != null || readyEntry != null || attentionPick != null) null else assembly.rhythm?.let { entryOf(it) }
            if (spokenEntries.isEmpty() && rhythm == null && replay == null && attentionPick == null) {
                return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent(goneWhy.firstOrNull() ?: "nothing to raise")
            }
            // 30/5.1 + 42/1.2 the morning brief: routines + WOOP hurdles, passed deadline asked once, digest, or unplanned-morning picks. Never empty.
            val candidates = if (morning && spokenEntries.isEmpty()) morningCandidates(ws) else emptyList()
            val startOfDayMs = clock.parseLocal("${day}T00:00") ?: 0L
            val catalogueNow = projectedCatalogue()
            val morningBookend = if (morning) CoachingModes.morningBookend(ws, slots, now, clock::describe, catalogue = catalogueNow, startOfDayMs = startOfDayMs, dayMode = dm, dayModeConfirmed = dmConfirmed) else null
            val briefText = if (morning) listOfNotNull(
                MorningBrief.describe(
                    slots, passed.firstOrNull(), Digest.items(ledger0, now, cardIds(ledger0, ws)), clock::describe, gateRules().maxSpoken,
                    hurdles = ws?.hurdles.orEmpty(), candidates = candidates,
                ),
                morningBookend,
            ).joinToString("\n") else null
            val first = spokenEntries.firstOrNull()
            val started = now
            // A talk that could not be spoken is tried again with the words it already has: asking a model again costs a request every time (on a free plan, a share of the day's few)
            // and may say something else.
            val heavyText = heavyEntry?.let { HeavyAsk.question(it.candidate.title, it.visibility == "normal") }
            val fixedText = heavyText ?: readyEntry?.intention?.reason?.takeIf { it.isNotBlank() } ?: attentionPick?.openingLine
            // 40/4.2 an item at the neglect threshold is raised with its history in the phone's own words, and what they answer goes to Gemini through the queue: nothing is dropped or moved here
            val neglectStore = settings.neglect()
            val history = spokenEntries.mapNotNull { e -> Neglect.sentenceFor(neglectStore, e.candidate.id, settings.neglectThreshold, now, clock::localDate)?.let { e.candidate.id to it } }.toMap()
            val isMorning = morning || (replay != null && log.pendingTalkTag == MORNING_TAG)
            val eveningReview = if (isEvening) reviewWrapLine() else null
            val eveningClose = if (isEvening) dayClose() else null
            val eveningBookend = if (isEvening) CoachingModes.eveningBookend(ws, slots, now, clock::describe, catalogue = catalogueNow, startOfDayMs = startOfDayMs, dayMode = dm) else null
            val eveningPrompt = if (isEvening) listOfNotNull(DayClose.promptLine(eveningClose, eveningReview), eveningBookend).joinToString("\n").ifBlank { null } else null
            val bandPrompt = bandCheck?.let { BandEnd.promptLine(it, clock::describe) }
            val deterministicMorning = if (morning && replay == null && fixedText == null) {
                MorningBrief.fallbackText(
                    slots = slots,
                    passed = passed.firstOrNull(),
                    urgent = spokenEntries.filter { it.visibility == "normal" }.map { it.candidate },
                    digest = Digest.items(ledger0, now, cardIds(ledger0, ws)),
                    describe = clock::describe,
                    hurdles = ws?.hurdles.orEmpty(),
                    candidates = candidates,
                )
            } else null
            val deterministicBand = if (bandCheck != null && replay == null && fixedText == null) BandEnd.fallbackText(bandCheck, clock::describe) else null
            val deterministicEvening = if (isEvening && replay == null && fixedText == null) DayClose.fallbackText(eveningClose, eveningReview) else null
            val deterministicFallback = deterministicMorning ?: deterministicBand ?: deterministicEvening
            val quotaPaused = now < state.limits.quotaUntilMs
            val result = if (deterministicFallback != null && quotaPaused) null else if (replay != null || fixedText != null) null else runWake(
                WakeSituation.describe(
                    plan, ws, now, clock, senses, settings.pendingHandOffs(), log, first?.let { facts[it.candidate.id] }, first?.slot, spokenEntries, offeredEntries,
                    ledger0.raisedToday(state.dayStartMs, clock::describe), gateRules().maxSpoken, briefText,
                    // 31/6.4 the evening wrap says in one line that a review waits on Today
                    eveningReview,
                    history,
                    dayCloseLine = eveningPrompt,
                    bandEndLine = bandPrompt,
                ),
                deep = false,
            ) ?: if (deterministicFallback != null) null else return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("no model could think it through now")
            if (result?.wrote == true) refreshWorkingSet()
            // 14/6.2 something too big for a look around waits in the Gemini tray, silently.
            result?.offloaded?.forEach { (request, why) ->
                if (handOffHost != null && settings.waiting().none { it.text == request }) {
                    addToTray(request, Source.WAKE, "wake: $why", emptyList(), null)
                    jarvis.chats.note(Message.DECISION, "Put in the Gemini tray for later: “${request.take(80)}” ($why).")
                }
            }
            result?.quietUntil?.let { setQuietUntil(it) }
            val spoken = (replay ?: fixedText ?: result?.spoken ?: if (result?.quiet == null) deterministicFallback else null)?.trim()?.takeIf { it.isNotEmpty() }
            val heavyTalk = heavyText != null || (replay != null && log.pendingTalkAbout?.let { HeavyAsk.isHeavy(it, heavyIds) } == true)
            if (spoken == null) {
                JarvisLog.i("Wake", "stayed quiet: ${result?.quiet}")
                settings.saveWakeLog(settings.wakeLog().copy(pendingTalk = null, pendingTalkAt = 0, waitTries = 0, pendingTalkTag = null))
                // the model looked and chose silence. A planned step it was shown is dealt with (else the planner would wake for it again in five minutes); a deadline is not: a regular look
                // remembers the state it found quiet (30/3.4) and asks again only when that state changes (a new part of the day, a new step, a deadline closer).
                if (result != null) {
                    digestRows("the look stayed quiet", (spokenEntries + offeredEntries).map { it.candidate }.filter { it.origin == SpeakPolicy.Origin.STEP || it.origin == SpeakPolicy.Origin.SLOT })
                    if (fingerprint != null) settings.saveIdleLook(IdleLook.Seen(fingerprint, now))
                }
                return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent(result?.quiet ?: "nothing worth raising")
            }
            val about = if (replay != null) log.pendingTalkAbout else first?.candidate?.id ?: attentionPick?.itemId ?: plan.aboutId
            // what was raised is written in the ledger: the items spoken (as a voice talk until it is known that it could not be), what was only offered, what the gate kept for the digest
            val rows = if (attentionPick != null) emptyList() else (if (spokenEntries.isEmpty()) listOfNotNull(rhythm ?: entries.firstOrNull()).map { it.candidate } else spokenEntries.map { it.candidate }).map {
                Ledger.row(it, now, now, SpeakPolicy.Channel.VOICE, Reaction.PENDING, "talk of ${clock.describe(now)}")
            } + offeredEntries.map { Ledger.row(it.candidate, now, now, SpeakPolicy.Channel.DIGEST, Reaction.NONE, "offered in the talk") }
            val passedRows = passed.map { Ledger.row(SpeakPolicy.Candidate(it.id, SpeakPolicy.Origin.DEADLINE, it.urgency(now), it.dueMs, it.title), now, now, SpeakPolicy.Channel.VOICE, Reaction.PENDING, "the passed deadline, asked once in the morning brief") }
            if (rows.isNotEmpty() || passedRows.isNotEmpty()) settings.saveLedger(settings.ledger().with(rows + passedRows))
            settings.addOverdueAsked(passed.map { it.id })
            digestRows("kept for the digest")
            val prevLastSpokeAt = log.lastSpokeAt
            val prevMorningDay = settings.morningDay
            val prevBandEndKey = settings.bandEndKey
            val prevAttentionStore = if (attentionPick != null) settings.attentionPacer() else null
            if (attentionPick != null && prevAttentionStore != null) {
                settings.saveAttentionPacer(AttentionPacer.onShown(prevAttentionStore, attentionPick, now))
                JarvisLog.i("Attention", "pitching ${attentionPick.key} (weight=${attentionPick.weight}): ${attentionPick.openingLine}")
            }
            attentionActionTaken = false
            val addedTalkAbout = buildSet {
                spokenEntries.forEach { add(it.candidate.id) }
                if (replay != null) about?.let { add(it) }
            }
            spokenEntries.forEach { settings.addTalkAbout(it.candidate.id, now) }
            if (replay != null) about?.let { settings.addTalkAbout(it, now) }
            settings.saveWakeLog(settings.wakeLog().copy(
                day = day, spokenToday = log.spokenToday + 1, lastSpokeAt = now,
                pendingTalkMove = if (replay != null) null else lastTalkMove(started), pendingTalkAbout = about, raisedAbout = about ?: log.raisedAbout, raisedAt = if (about != null) now else log.raisedAt,
                // A retry is the same talk again: the count of tries goes on (and ends); a new talk starts it over.
                waitTries = if (plan.reason == WakeReason.RETRY) log.waitTries else 0,
                pendingTalk = spoken, pendingTalkAt = if (replay != null) log.pendingTalkAt else now,
                pendingTalkTag = if (isMorning) MORNING_TAG else null,
                pendingAttentionKey = attentionPick?.key,
                pendingAttentionKind = attentionPick?.kind?.name,
            ))
            activeAttentionItem = attentionPick
            if (attentionPick?.itemId == AttentionDetector.QUEUE_ITEM_ID) {
                settings.lastQueueVoiceNudgeMs = now
            }
            if (fingerprint != null) settings.saveIdleLook(null) // it spoke: the next regular look starts from what it finds then
            JarvisLog.i("Wake", "speaking up (${spoken.length} chars, ${spokenEntries.size} item(s), ${offeredEntries.size} offered)" + if (replay != null) ", the same talk again" else if (attentionPick != null) ", attention=${attentionPick.kind.name}" else "")
            // 21/3.5 behind the wall the step is raised once: it leaves the phone's view now (a local entry), so it is not raised again every few minutes, whether or not the talk's end is ever told.
            val raisedNowIds = buildSet {
                if (wall && replay == null) {
                    spokenEntries.forEach { e ->
                        if (e.intention != null && !ReadyChecks.isDerived(e.intention.moveId)) {
                            add(recordRaised(e.candidate.id, PhoneChange.RAISED_NOW, e.intention.action))
                        }
                    }
                }
            }
            // A talk about a private thing may be kept off the speaker, and what a notification shows is then not the thing itself.
            val isPrivate = if (replay != null) ws?.intentions?.firstOrNull { it.aboutId == about }?.let { it.visibility != "normal" } == true
            else if (attentionPick != null) attentionPick.visibility != "normal"
            else spokenEntries.any { it.visibility != "normal" }
            val voiceOk = !isPrivate || when (jarvis.active.privateAloud) {
                com.kbhatiya999.jarvis.core.ActiveMode.PRIVATE_NEVER -> false
                com.kbhatiya999.jarvis.core.ActiveMode.PRIVATE_HEADPHONES -> senses?.headphones == true
                else -> true
            }
            val talkTag = when {
                isMorning -> MORNING_TAG
                bandCheck != null -> BAND_END_TAG_PREFIX + bandCheck.band.wire
                else -> null
            }
            val localCtx = if (attentionPick == null && first != null) {
                LocalGraphContext.forItem(
                    itemId = first.candidate.id,
                    title = first.candidate.title,
                    catalogue = catalogueNow,
                    ws = ws,
                    describe = clock::describe,
                    includePrivate = voiceOk,
                )
            } else null
            val extraRule = listOfNotNull(
                when {
                    heavyTalk -> HeavyAsk.VOICE_RULE
                    readyEntry != null -> ReadyChecks.voiceRule(readyEntry.intention?.moveId, readyEntry.candidate.title)
                    attentionPick != null -> attentionPick.contextHint
                    isMorning -> "${com.kbhatiya999.jarvis.core.Prompts.MORNING_TALK_RULE} ${com.kbhatiya999.jarvis.core.Prompts.DAY_PLAN_COACHING}"
                    bandCheck != null || isEvening -> com.kbhatiya999.jarvis.core.Prompts.DAY_PLAN_COACHING
                    else -> null
                },
                localCtx,
            ).joinToString(" ")
            val talk = com.kbhatiya999.jarvis.core.agent.Outcome.Speak(
                prompt = com.kbhatiya999.jarvis.core.Prompts.wakeTalk(spoken, clock.nowForPrompt(), extraRule),
                cue = "(You are starting this conversation: say it now.)",
                fallbackTitle = "Jarvis", fallbackText = spoken, source = WAKE_SOURCE,
                why = if (attentionPick != null) "attention: ${attentionPick.kind.name.lowercase()}" else "woke: ${plan.reason.name.lowercase()}", proactive = true,
                voiceOk = voiceOk, notifyText = if (isPrivate && !voiceOk) "Something private for you. Tap Talk to hear it." else null,
                aboutId = about ?: talkTag,
                tag = talkTag,
            )
            // 30/3.1 the gate chose a quiet notification (the phone cannot speak now, or the thing is below a voice): it goes the way an undelivered talk goes (the person's own setting says whether it waits, drops or notifies).
            if (assembly.channel == SpeakPolicy.Channel.NOTIFY && attentionPick == null) {
                pendingWakeBurn = null
                undelivered(talk)
                return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("raised quietly: ${decided.firstOrNull { it.second is SpeakPolicy.Decision.Notify }?.second?.reason ?: "the phone cannot speak now"}")
            }
            pendingWakeBurn = WakeBurn(
                spokeAt = now,
                prevLastSpokeAt = prevLastSpokeAt,
                prevMorningDay = prevMorningDay,
                prevBandEndKey = prevBandEndKey,
                talkAboutIds = addedTalkAbout,
                raisedNowIds = raisedNowIds,
                prevAttentionStore = prevAttentionStore,
            )
            talk
        } finally {
            planNextWake()
        }
    }

    /** The wake turn on the quick side (or, for night sorting, the deep side), trying the next ticked model when one fails. Null if none could run. */
    private suspend fun runWake(situation: String, deep: Boolean): RunResult? {
        val taskClass = if (deep) TaskClass.HEAVY else TaskClass.LIGHT
        val usable = usableProviders()
        // Looking around is the phone's own idea, not the person's request: it leaves the free allowance's reserve alone.
        val order = fallbackOrder(taskClass, background = true).filter { it.provider in usable }
            .ifEmpty { listOfNotNull(ModelCatalog.first(if (deep) Role.HEAVY else Role.LIGHT, usable)?.ref?.takeIf { settings.freeBlockedUntil(it, now, true) == 0L }) }
        return try {
            tryEach(order, limit = 3, holdProvider = true, onFailed = { JarvisLog.w("Wake", "model failed: ${it.error.brief}") }) { model ->
                settings.addWakeTally(jarvis.agent.clock.localDate(now), Weekly.Tally(requests = 1)) // 30/6.2 one model run spent on looking around
                val r = runtime.run(
                    request = if (deep) "(It is night: sort what is unsorted.)" else "(You woke on your own. Look at the situation and decide.)",
                    model = model,
                    nowLocal = jarvis.agent.clock.nowForPrompt(),
                    maxCalls = if (deep) DEEP_CALLS else WAKE_CALLS,
                    readOnly = wall,
                    allowPrivate = settings.allowPrivate(model.provider),
                    onDecision = { jarvis.chats.note(Message.DECISION, it) },
                    modelTimeoutMs = if (deep) HEAVY_TIMEOUT_MS else LIGHT_TIMEOUT_MS,
                    kind = if (deep) RunKind.DEEP else RunKind.WAKE,
                    known = knownFor(model),
                    profileOverride = profileFromWorkingSet(),
                    wake = situation,
                )
                settings.setLastWorking(taskClass, model)
                r
            }
        } catch (e: GraphException) {
            noteGraphError(e)
            if (e.unreachable) graphDownAt = now
            null
        }
    }

    /** The talk the wake turn just logged (the Move it wrote), so what happened after speaking can be recorded on it. */
    private suspend fun lastTalkMove(since: Long): String? = if (wall) null else try { // 21/3.5 behind the wall the phone logs no Move
        graph.run(
            "MATCH (m:Move) WHERE m.by = 'phone-skill' AND m.action <> 'hold' AND m.at >= datetime({epochMillis: \$ms}) RETURN m.id AS id ORDER BY m.at DESC LIMIT 1",
            buildJsonObject { put("ms", since - 5_000) },
        ).strings("id").firstOrNull()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Records, on the talk's Move, what the phone saw after speaking (only while the skill has not recorded an outcome itself). */
    private fun recordTalkOutcome(move: String, outcome: String) {
        if (wall) return // 21/3.5 the outcome is a RAISED entry in the change log behind the wall
        queue.add(com.kbhatiya999.jarvis.core.memory.local.QueuedWrite(
            "outcome:$move:$outcome", "outcome",
            "MATCH (m:Move {id: \$id}) SET m.outcome = CASE WHEN m.outcome = 'pending' THEN \$outcome ELSE m.outcome END, m.seen_by = 'phone' RETURN m.id AS id",
            buildJsonObject { put("id", move); put("outcome", outcome) }, now,
        ))
    }

    /** The visibility of an item as the phone's copy has it (a private item's title stays out of what is said to Gemini), `normal` when unknown. */
    private fun visibilityOf(id: String): String {
        val ws = currentWorkingSet() ?: return "normal"
        return ws.intentions.firstOrNull { it.aboutId == id }?.visibility ?: ws.list("deadlines").firstOrNull { it.str("id") == id }?.str("vis") ?: "normal"
    }

    /**
     * 30/3.2 and 40/4.2 The latest raise got [reaction]: the ledger learns it, and each item in it is counted ([Neglect]): an answer ends the item's count; no answer or a "not now" is one more miss. A heavy item's
     * "not now" is the person's "not today" (40/4.3): it is settled as [Reaction.NOT_TODAY], counted apart (never a miss), and its step is tried again in the next ask window.
     */
    private fun settleRaised(reaction: Reaction) {
        val ledger = settings.ledger()
        val items = ledger.latestPendingItems()
        val heavy = currentWorkingSet()?.heavyIds.orEmpty()
        val notToday = reaction == Reaction.DECLINED && items.any { HeavyAsk.isHeavy(it.item, heavy) }
        settings.saveLedger(if (notToday) ledger.settleLatestNotToday() else ledger.settleLatest(reaction))
        if (items.isEmpty()) return
        val day = jarvis.agent.clock.localDate(now)
        var n = settings.neglect()
        for (r in items.distinctBy { it.item }) {
            val vis = visibilityOf(r.item)
            n = when {
                reaction == Reaction.ANSWERED -> n.answered(listOf(r.item))
                notToday && HeavyAsk.isHeavy(r.item, heavy) -> n.notToday(r.item, r.title, now, day, vis)
                reaction == Reaction.IGNORED || reaction == Reaction.DECLINED -> n.miss(r.item, r.title, now, vis)
                else -> n
            }
        }
        settings.saveNeglect(n.prune(now))
        if (notToday) items.filter { HeavyAsk.isHeavy(it.item, heavy) }.distinctBy { it.item }.forEach { retryHeavy(it.item, it.title) }
    }

    /** 40/4.3 "Not today": the item's planned step moves to the next ask window on a later day (a `later` change, the phone's local scheduling; Gemini applies it or overrules it at Hand over). */
    private fun retryHeavy(id: String, title: String) {
        if (!wall) return
        val clock = jarvis.agent.clock
        val today = clock.localDate(now)
        val tomorrow = (clock.parseLocal("${today}T00:00") ?: now) + 86_400_000L
        val rules = wakeRules()
        val at = HeavyAsk.nextTry(
            AskWindows.nextOpen(tomorrow, effectiveAsks(), clock, settings.ledger(), id, title) { !rules.isQuiet(clock.hour(it)) },
            WakePlanner.nextDayAwake(now, rules, clock),
        )
        changes.add(PhoneChange(
            "heavy-later:$id:$today", now, ChangeKind.LATER, ChangeTarget(id, "planned", title, visibilityOf(id)),
            mapOf(PhoneChange.UNTIL to at.toString(), PhoneChange.ACTION to "check-in"), "they said today is not a good day to talk about it: asked again in the next ask window", "wake",
        ))
        recomputeView()
        schedulePhoneSend()
    }

    /**
     * 40/4.2 What counts for the neglect store without a talk ending: a quiet notification nobody answered for a day is one miss; a `later` the person gave an item, and a planned step that lapsed unraised
     * (counted where it is noticed, [recomputeView]), are one push back each. A `later` is counted once (its id is remembered) and only from the day this started, so the old log is not counted at once.
     */
    private fun housekeepNeglect() {
        var n = settings.neglect()
        val (ledger, stale) = settings.ledger().settleStaleNotifications(now, STALE_NOTIFICATION_MS)
        if (stale.isNotEmpty()) {
            settings.saveLedger(ledger)
            stale.filter { it.origin.kind == SpeakPolicy.Kind.ITEM && it.origin.strikes }.distinctBy { it.item }.forEach { n = n.miss(it.item, it.title, it.at, visibilityOf(it.item)) }
        }
        val start = settings.neglectStart.takeIf { it > 0 } ?: now.also { settings.neglectStart = it }
        val seen = settings.postponedSeen()
        val fresh = changes.all().filter { it.kind == ChangeKind.LATER && it.id !in seen && it.at >= start && !it.id.startsWith("heavy-later:") && it.target.id != null && !it.target.isPhoneItem }
        if (fresh.isNotEmpty()) {
            settings.addPostponedSeen(fresh.map { it.id })
            fresh.forEach { n = n.postponed(it.target.id!!, it.target.title, it.at, it.target.visibility) }
        }
        if (stale.isNotEmpty() || fresh.isNotEmpty()) settings.saveNeglect(n.prune(now))
    }

    /**
     * A talk Jarvis started has ended. [userSpoke]: the person answered, which since 30/3.2 means an addressed turn (`LiveSession.lastTurnReplied`: a TV or a nearby voice does not count);
     * otherwise it was ignored, and the phone backs off. [declined]: they said "not now" (the voice ended the talk with that reason) and the item's cooldown grows.
     * The outcome goes on the talk's Move, what Jarvis knows is read again, and the next wake is re-planned from it.
     */
    fun talkEnded(userSpoke: Boolean, declined: Boolean = false) {
        pendingWakeBurn = null
        activeAttentionItem = null
        val actionTaken = attentionActionTaken
        attentionActionTaken = false
        val log = settings.wakeLog()
        val attKey = log.pendingAttentionKey
        val attKindName = log.pendingAttentionKind
        settings.saveWakeLog(log.copy(ignoredInARow = if (userSpoke) 0 else log.ignoredInARow + 1, pendingTalkMove = null, waitTries = 0, pendingTalk = null, pendingTalkAt = 0, pendingTalkTag = null, pendingAttentionKey = null, pendingAttentionKind = null))
        if (attKey != null) {
            val kind = AttentionKind.entries.firstOrNull { it.name == attKindName } ?: AttentionKind.WINDOW_MISSING
            val cur = settings.attentionPacer()
            val updated = when {
                declined -> AttentionPacer.onIgnored(cur, attKey, kind, now)
                actionTaken -> AttentionPacer.onConverted(cur, attKey, now)
                userSpoke -> AttentionPacer.onEngagedWithoutAction(cur, attKey, kind, now)
                else -> AttentionPacer.onIgnored(cur, attKey, kind, now)
            }
            settings.saveAttentionPacer(updated)
            JarvisLog.i("Attention", "talk ended for $attKey: converted=${!declined && actionTaken}, engagedNoWrite=${userSpoke && !declined && !actionTaken}")
        } else {
            // 30/3.2 the ledger learns how it went: an addressed answer ends the item's back-off; no answer lengthens it; "not now" ([declined]) lengthens it by two steps and the talk ended at their word.
            settleRaised(if (declined) Reaction.DECLINED else if (userSpoke) Reaction.ANSWERED else Reaction.IGNORED)
            log.pendingTalkMove?.let { recordTalkOutcome(it, if (userSpoke) "acted" else "ignored") }
            // 21/3.5 behind the wall the answer is recorded for Gemini (RAISED answered or ignored), and an answered step is never raised again.
            if (wall) log.pendingTalkAbout?.let { recordRaised(it, if (userSpoke) PhoneChange.ANSWERED else PhoneChange.IGNORED) }
        }
        JarvisLog.i("Wake", "talk ended: " + if (userSpoke) "answered" else "no answer")
        if (queueSpoke() > 0) schedulePhoneSend()
        if (!userSpoke && attKey == null) log.pendingTalkAbout?.let { about ->
            scope.launch {
                try {
                    followUpUnanswered(about)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    JarvisLog.w("Wake", "the follow-up of an unanswered reminder failed", e)
                }
            }
        }
        scope.launch {
            try {
                flushQueue()
                if (refreshWorkingSet() == null) planNextWake()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Wake", "after the talk", e)
            }
        }
    }

    /**
     * 57/1.2 Opening speech for a proactive wake ([WAKE_SOURCE]) or a timed reminder ([com.kbhatiya999.jarvis.core.agent.TimedReminders.SOURCE])
     * was interrupted mid-speech by Android audio focus (`AUDIOFOCUS_LOSS` / `AUDIOFOCUS_LOSS_TRANSIENT`) before the user addressed it.
     * Avoids recording `Reaction.IGNORED` / incrementing `ignoredInARow`, reverts prematurely burned delivery state, and routes through
     * [undelivered] / `offerTalk` fallback.
     */
    fun talkInterrupted(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak) {
        if (o.source == com.kbhatiya999.jarvis.core.agent.TimedReminders.SOURCE) {
            val timerId = o.tag?.removePrefix(com.kbhatiya999.jarvis.core.agent.TimedReminders.TAG_PREFIX)
            val reverted = timerId?.let { jarvis.agent.timedReminders.revertInterrupted(it) }
            if (reverted != null) {
                val item = reverted.aboutId ?: "timer:${reverted.id}"
                val key = ReminderIdentity.key(item, reverted.at).toString()
                val curLedger = settings.ledger()
                val kept = curLedger.rows.filterNot { it.origin == SpeakPolicy.Origin.TIMER && it.item == item && it.key == key }
                if (kept.size != curLedger.rows.size) settings.saveLedger(Ledger(kept))
            }
            when (jarvis.active.ifCannotSpeak) {
                com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_WAIT -> if (reverted != null) {
                    jarvis.agent.schedule(com.kbhatiya999.jarvis.core.agent.TimedReminders.timerId(reverted.id), now + RETRY_MS)
                }
                com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_DROP -> {}
                else -> {
                    jarvis.chats.note(Message.JARVIS, o.fallbackText)
                    proactiveHost?.offerTalk(o.fallbackText, o.notifyText ?: o.fallbackText)
                        ?: jarvis.platform.notify(o.fallbackTitle, o.notifyText ?: o.fallbackText)
                }
            }
            JarvisLog.i("Wake", "timed reminder interrupted by audio focus: reverted SAID and fell back (${jarvis.active.ifCannotSpeak})")
            return
        }
        val burn = pendingWakeBurn
        pendingWakeBurn = null
        activeAttentionItem = null
        attentionActionTaken = false
        if (burn != null) {
            if (burn.morningBurned) {
                settings.morningDay = burn.prevMorningDay
                settings.morningPendingUntil = 0L
            }
            if (burn.bandEndBurned) settings.bandEndKey = burn.prevBandEndKey
            if (burn.talkAboutIds.isNotEmpty()) settings.removeTalkAbout(burn.talkAboutIds, burn.spokeAt)
            if (burn.raisedNowIds.isNotEmpty()) {
                changes.remove { it.id in burn.raisedNowIds }
                recomputeView()
            }
            if (burn.prevAttentionStore != null) {
                settings.saveAttentionPacer(burn.prevAttentionStore)
            }
            val curLog = settings.wakeLog()
            val updatedLog = curLog.copy(
                lastSpokeAt = if (curLog.lastSpokeAt == burn.spokeAt) burn.prevLastSpokeAt else curLog.lastSpokeAt,
                pendingAttentionKey = null,
                pendingAttentionKind = null,
            )
            if (updatedLog != curLog) settings.saveWakeLog(updatedLog)
        }
        JarvisLog.i("Wake", "wake speech interrupted by audio focus: routing via undelivered (${jarvis.active.ifCannotSpeak})")
        undelivered(o)
    }

    /** Jarvis wanted to talk but could not (busy, locked, active mode off): offered as a notification it can be answered from, and tried once more later. */
    private fun undelivered(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak) {
        val log = settings.wakeLog()
        log.pendingTalkMove?.let { recordTalkOutcome(it, "unknown") }
        // 30/3.2 the ledger: a notification stays a raise (no answer yet), a talk that waits or is dropped was never raised (it counts for nothing).
        settings.saveLedger(settings.ledger().undelivered(notified = jarvis.active.ifCannotSpeak == com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_NOTIFY))
        when (jarvis.active.ifCannotSpeak) {
            // Wait for a good moment: nothing is shown, the talk is tried again every quarter hour, up to eight times (with the same words: no model is asked again).
            com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_WAIT -> settings.saveWakeLog(log.copy(
                spokenToday = (log.spokenToday - 1).coerceAtLeast(0), pendingTalkMove = null,
                retryAt = if (log.waitTries < MAX_WAIT_TRIES) now + RETRY_MS else 0L, waitTries = log.waitTries + 1,
            ))
            // Drop it: it is not shown and not tried again.
            com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_DROP -> {
                if (isMorningTalk(o)) { settings.morningDay = jarvis.agent.clock.localDate(now); settings.morningPendingUntil = 0L }
                markBandEndDelivered(o.tag)
                settings.saveWakeLog(log.copy(spokenToday = (log.spokenToday - 1).coerceAtLeast(0), pendingTalkMove = null, retryAt = 0, pendingTalkTag = null))
            }
            // A notification it can be answered from, and one more try later.
            else -> {
                jarvis.chats.note(Message.JARVIS, o.fallbackText)
                val openScreen = if (isMorningTalk(o)) com.kbhatiya999.jarvis.core.Screens.DAY_PLAN else null
                proactiveHost?.offerTalk(o.fallbackText, o.notifyText ?: o.fallbackText, openScreen) ?: jarvis.platform.notify(o.fallbackTitle, o.notifyText ?: o.fallbackText)
                if (isMorningTalk(o)) { settings.morningDay = jarvis.agent.clock.localDate(now); settings.morningPendingUntil = 0L }
                markBandEndDelivered(o.tag)
                // One more try later, with the same words; a retry that cannot speak either does not ask for another (the notification stays).
                settings.saveWakeLog(log.copy(
                    spokenToday = (log.spokenToday - 1).coerceAtLeast(0),
                    retryAt = if (log.waitTries == 0) now + RETRY_MS else 0L, waitTries = log.waitTries + 1,
                    pendingTalkMove = null,
                    pendingTalkTag = if (log.waitTries == 0) log.pendingTalkTag else null,
                ))
            }
        }
        planNextWake()
    }

    /** A reply typed into a notification: it runs like any request, and the answer comes back as a notification (or a hand-off to copy for Gemini). */
    suspend fun replyFromNotification(text: String) {
        val words = text.trim()
        if (words.isEmpty()) return
        val tid = jarvis.chats.typedThread() // 22/3.2: a reply typed into a notification is a line of the typed chat
        jarvis.chats.add(tid, Message.USER, words)
        val log = settings.wakeLog()
        if (log.pendingTalkMove != null || log.retryAt > 0) settings.saveWakeLog(log.copy(ignoredInARow = 0, retryAt = 0))
        // 30/3.2 a reply typed into the notification is an answer to what it raised
        settleRaised(Reaction.ANSWERED)
        when (val a = ask(words, Source.NOTIFICATION, threadId = tid)) {
            is Answer.Replied -> proactiveHost?.answer(a.text)
            is Answer.HandOffCard -> proactiveHost?.offerHandOff(a.prompt)
            is Answer.Failed -> proactiveHost?.answer(a.message)
            is Answer.Deferred -> proactiveHost?.answer("Saved for when I can: ${a.reason}.")
            else -> {}
        }
    }

    private var digestJob: kotlinx.coroutines.Job? = null

    /** A voice conversation ended: a minute later (unless another starts) the quick side keeps what memory should have from it. */
    fun conversationEnded() {
        digestJob?.cancel()
        digestJob = scope.launch {
            kotlinx.coroutines.delay(DIGEST_DELAY_MS)
            try {
                digest()
                recordTalks(force = true, hint = "voice")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "digest failed", e)
            }
        }
    }

    /**
     * What was said in Jarvis's chat that memory has not had yet (the voice model answered it alone): the quick side reads the transcript and
     * keeps what memory should hold. The lines are then marked as had, and old ones trimmed. Returns true when it ran.
     */
    suspend fun digest(): Boolean = runLock.withLock {
        val threads = jarvis.chats.undigestedThreads() // 22/4.4: per thread
        val talk = threads.flatMap { it.second }
        // 16/3.3: behind the wall a digest (a model writing memory from the chat) is off; the talk's Capture carries it to Gemini.
        if (wall || talk.none { it.fromUser } || !settings.neo4jConfigured || !settings.graphReady) return@withLock false
        val usable = usableProviders()
        val model = fallbackOrder(TaskClass.LIGHT, background = true).firstOrNull { it.provider in usable } ?: return@withLock false
        val transcript = threads.joinToString("\n\n") { (_, lines) -> lines.joinToString("\n") { (if (it.fromUser) "User: " else "Jarvis: ") + it.text.trim().take(600) } }.takeLast(DIGEST_MAX_CHARS)
        val r = try {
            runtime.run(
                request = SkillText.digest(transcript), model = model, nowLocal = jarvis.agent.clock.nowForPrompt(), maxCalls = QUICK_CALLS,
                allowPrivate = settings.allowPrivate(model.provider), onDecision = { jarvis.chats.note(Message.DECISION, it) },
                modelTimeoutMs = LIGHT_TIMEOUT_MS, kind = RunKind.QUICK, known = knownFor(model), profileOverride = profileFromWorkingSet(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            noteFailed(model, e)
            JarvisLog.w("Memory", "digest not run: ${(e as? LlmException)?.brief ?: e.message}")
            return@withLock false
        }
        // Done either way (a digest that wanted the deep side leaves the raw words for it): it is never run twice on the same lines.
        for ((t, lines) in threads) jarvis.chats.markDigested(t.id, lines.map { it.uid }.toSet())
        jarvis.chats.prune(now)
        if (r.wrote) refreshWorkingSet()
        JarvisLog.i("Memory", "digested ${talk.size} line(s): " + if (r.wrote) "kept something" else "nothing to keep")
        true
    }

    /**
     * The phone noticed something (the screen, a call, Do Not Disturb): the graph's State slots follow, coarse and rate-limited, through the
     * queue. Both Jarvises read them; the raw signal never leaves the phone.
     */
    fun senseChanged(s: com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot) {
        if (wall || !settings.neo4jConfigured || !settings.graphReady) return // 16/3.3
        val writes = com.kbhatiya999.jarvis.core.memory.local.SenseWriter.plan(s, settings.senseMarks(), now) { com.kbhatiya999.jarvis.core.memory.local.SaidWords.newId() }
        if (writes.isEmpty()) return
        writes.forEach { (slot, w) ->
            queue.add(w)
            settings.saveSenseMark(slot, com.kbhatiya999.jarvis.core.memory.local.SenseMark((w.params["value"] as? JsonPrimitive)?.contentOrNull, now))
        }
        JarvisLog.i("Memory", "sensed: ${writes.joinToString { it.first }}")
        scope.launch {
            try { flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) { JarvisLog.w("Memory", "sense not sent", e) }
        }
    }

    /** "Look around now" (to try it, or when the person wants Jarvis's take): the wake runs through the real alarm in a few seconds. */
    fun lookAroundNow() {
        jarvis.agent.schedule(WakeFeature.TIMER, now + 5_000, WakePlan(now + 5_000, WakeReason.FLOOR).payload())
        nextWake.value = WakePlan(now + 5_000, WakeReason.FLOOR)
    }

    /** How long a quick "Quiet for…" lasts. */
    enum class QuietFor { HOUR, EVENING, TOMORROW }

    /**
     * Pauses Jarvis's speaking up on its own: for an hour, until 6 pm (tomorrow's if it is past), or until 7 am tomorrow. The same "quiet until" the model can set when
     * you ask for quiet; "Speak up again" lifts it. Returns when it ends.
     */
    fun quietFor(q: QuietFor): Long {
        val clock = jarvis.agent.clock
        fun at(hour: Int, dayOffset: Int): Long? =
            clock.parseLocal("${clock.localDate(now + dayOffset * 86_400_000L)}T${hour.toString().padStart(2, '0')}:00")
        val until = when (q) {
            QuietFor.HOUR -> now + 3_600_000L
            QuietFor.EVENING -> at(18, 0)?.takeIf { it > now + 60_000L } ?: at(18, 1) ?: (now + 3_600_000L)
            QuietFor.TOMORROW -> at(7, 1) ?: (now + 12 * 3_600_000L)
        }
        settings.quietUntil = until
        planNextWake()
        return until
    }

    /** The person lifted a quiet they asked for. */
    fun clearQuiet() {
        settings.quietUntil = 0L
        planNextWake()
    }

    /** "Hand the unsorted to Gemini": copies a plain request for the deep side to sort what was captured, and opens Gemini. */
    fun sortInGemini(open: Boolean = true): String {
        val added = queueOnce(SORT_REQUEST, "deep: sorting what was captured") // 38/4.1 a second tap does not add it again
        return if (open) copyWaiting(interactive = true) else if (added) "Queued." else ALREADY_QUEUED // 36/1.3
    }

    /** After a spoken request went to the Gemini app: look again in a while, and tell the person what changed. */
    private fun scheduleFollowUp() {
        settings.saveWakeLog(settings.wakeLog().copy(followUpAt = now + FOLLOW_UP_MS))
        planNextWake()
    }

    // ---- the journal and the screens (09/2.2, 09/2.3)

    /** What a journal write came to: [text] says it honestly (saved, waiting to be sent, or not saved and why). */
    data class JournalResult(val ok: Boolean, val text: String, val queued: Boolean = false, val id: String? = null)

    /** 16/3.3: a journal entry behind the wall: one Capture whose transcript is the entry (with its mood and visibility), for Gemini to file. */
    private fun journalToInbox(words: String, mood: List<String>, visibility: String, source: String): JournalResult {
        val talk = com.kbhatiya999.jarvis.core.Talk(now).apply {
            where = "journal ($source)"
            val moods = mood.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            endTurn(now, "Journal entry" + (if (moods.isEmpty()) "" else " (mood: ${moods.joinToString(", ")})") + " [$visibility]: " + words.trim(), "")
        }
        recordCapture(talk, ChangeKind.JOURNAL, "journal", ChangeTarget(null, "journal", words.trim().take(60), visibility), words.trim())
        journalEntries.value = pendingJournalFromLog() + journalEntries.value.filterNot { e -> e.pending && e.id.startsWith("capture:") }
        captureTalk(talk)
        return JournalResult(true, "Kept in your inbox: Gemini files it in your journal.", queued = true)
    }

    private var lastJournal: Triple<String, Long, String>? = null

    /** Why a journal entry cannot be written now (the memory is not connected), or null. Checked at once, before anything asynchronous, so a caller can answer without waiting. */
    fun journalBlocker(): String? =
        if (!settings.neo4jConfigured || !settings.graphReady) "Your memory is not connected yet, so nothing was written to the journal." else null

    /**
     * Writes one journal entry, no model: the person's own words with the phone's clock, through the skill's own `shape.journal` ([Templates]). Secret-shaped words are not kept (as in
     * [com.kbhatiya999.jarvis.core.memory.local.SaidWords]). The same words twice within two minutes are one entry (a voice model may call the tool twice). An unreachable memory keeps the
     * entry in the outbox, and the screen shows it as waiting. [visibility] is `private`, or `vault` (typed in the Journal screen only). Sorting is Gemini's, never the phone's.
     */
    suspend fun journal(text: String, mood: List<String> = emptyList(), visibility: String = "private", source: String = "app"): JournalResult {
        val words = text.trim()
        if (words.isEmpty()) return JournalResult(false, "There was nothing to write in the journal.")
        journalBlocker()?.let { return JournalResult(false, it) }
        // 16/3.3: behind the wall a journal entry goes into the inbox as a Capture, and Gemini files it in the journal.
        if (wall) return journalToInbox(words, mood, visibility, source)
        val key = words.lowercase()
        lastJournal?.let { (k, at, id) -> if (k == key && now - at < JOURNAL_DUPLICATE_MS) return JournalResult(true, "That is already in your journal.", id = id) }
        val secret = MemoryConvert.secretShaped(words)
        val kept = if (secret) MemoryConvert.REDACTED else words.take(JOURNAL_MAX_CHARS)
        val vis = when (visibility) { "vault" -> "vault"; "normal" -> "normal"; else -> "private" } // 10/6.2: the person chooses private or normal; vault only from the Journal screen
        if (visibility == "vault" && source != "app") return JournalResult(false, "A vault entry can only be written from the Journal screen.")
        val moods = mood.map { it.trim().lowercase().take(24) }.filter { it.isNotEmpty() }.distinct().take(5)
        val from = if (source in setOf("app", "voice", "chat")) source else "app"
        val bound = Templates.bind(
            SkillParts.SHAPE_JOURNAL, currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName(), "phone",
            mapOf("text" to kept, "mood" to moods, "source" to from, "visibility" to vis), atMs = now,
        )
        val sent = try {
            TemplateSender(graph, queue, { now }).send(bound, JournalReader.KIND)
        } catch (e: TemplateSender.Refused) {
            return JournalResult(false, "Your memory refused the journal entry (${e.why.take(120)}), so it was not saved.")
        }
        if (sent == TemplateSender.Sent.NOTHING_MATCHED) return JournalResult(false, "Your memory did not confirm the journal entry, so it was not saved.")
        val queued = sent == TemplateSender.Sent.QUEUED
        val id = bound.ids.single()
        lastJournal = Triple(key, now, id)
        val entry = JournalEntry(id, kept, now, moods, vis, pending = queued)
        journalEntries.value = listOf(entry) + journalEntries.value.filterNot { it.id == id }
        if (!queued) journalStore.save(journalEntries.value, journalReadAt.takeIf { it > 0 } ?: now, connectionKey())
        // Today shows the count and the last entry's time at once; the next read of memory confirms them.
        workingSet.value?.let { ws -> workingSet.value = ws.copy(unsortedJournal = ws.unsortedJournal + if (vis == "vault") 0 else 1, lastJournalMs = now) }
        val said = when {
            secret -> "That looked like a secret, so I only wrote that something was withheld."
            vis == "vault" -> "Written to your journal, in the vault."
            vis == "normal" -> "Written to your journal, as normal."
            else -> "Written to your journal, as private."
        }
        return JournalResult(true, if (queued) "$said It is saved on the phone and reaches your memory when the connection is back." else said, queued, id)
    }

    /** Reads the journal again (one read, no model). Keeps what the screen shows when the read fails. True when it was read. */
    suspend fun refreshJournal(): Boolean {
        if (!settings.neo4jConfigured || !settings.graphReady) return false
        return try {
            val entries = JournalReader.read(graph)
            journalReadAt = now
            journalStore.save(entries, now, connectionKey())
            journalEntries.value = pendingJournalFromLog() + JournalReader.merge(entries, queue.items())
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: GraphException) {
            if (e.unreachable) graphDownAt = now
            false
        }
    }

    /** The Journal screen opened: read again when what it shows is more than five minutes old (or was never read). */
    fun journalOpened() {
        if (now - journalReadAt > JOURNAL_STALE_MS) scope.launch { refreshJournal() }
    }

    /**
     * Deletes an entry (the owner asked, and confirmed in the screen). An entry still waiting in the outbox never reached the graph: it is only taken out of the outbox. Otherwise the
     * entry and its mood readings go (what Gemini made from it stays, its link goes); an unreachable memory keeps the deletion waiting and the screen hides the entry meanwhile.
     */
    suspend fun deleteJournal(id: String): JournalResult {
        val gone = { journalEntries.value = journalEntries.value.filterNot { it.id == id }; journalStore.save(journalEntries.value, journalReadAt, connectionKey()) }
        if (queue.items().any { it.id == id && it.kind == JournalReader.KIND }) {
            queue.remove(id)
            gone()
            return JournalResult(true, "Deleted. It had not reached your memory yet.")
        }
        if (!settings.neo4jConfigured || !settings.graphReady) return JournalResult(false, "Your memory is not connected, so the entry was not deleted.")
        if (wall) return JournalResult(false, "Only Gemini changes your memory now (the inbox wall): ask Gemini to delete this entry.") // 16/3.3
        val bound = Templates.bind(SkillParts.SHAPE_DELETE_JOURNAL, currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName(), "phone", mapOf("id" to id))
        val sent = try {
            TemplateSender(graph, queue, { now }).send(bound, JournalReader.DELETE_KIND)
        } catch (e: TemplateSender.Refused) {
            return JournalResult(false, "Your memory refused to delete the entry (${e.why.take(120)}).")
        }
        gone()
        journalEntries.value = JournalReader.merge(journalEntries.value, queue.items())
        return JournalResult(true, if (sent == TemplateSender.Sent.QUEUED) "Deleted here; it is removed from your memory when the connection is back." else "Deleted.", sent == TemplateSender.Sent.QUEUED)
    }

    /** "Sort the journal in Gemini": the request waits in the tray with the rest and is copied for the Gemini app. Sorting the journal is the Gemini skill's job alone. */
    fun sortJournalInGemini(open: Boolean = true): String {
        val added = queueOnce(JOURNAL_SORT_REQUEST, "deep: sorting the journal") // 38/4.1
        return if (open) copyWaiting(interactive = true) else if (added) "Queued." else ALREADY_QUEUED // 36/1.3
    }

    private val VOICE_OPS = setOf(ReorgRequest.Op.TERMINATE, ReorgRequest.Op.RETIRE, ReorgRequest.Op.PAUSE, ReorgRequest.Op.RESUME, ReorgRequest.Op.CONVERT, ReorgRequest.Op.MOVE, ReorgRequest.Op.MERGE_AREA, ReorgRequest.Op.RENAME, ReorgRequest.Op.UNDO)

    /** The screen the app was last asked to show ("open the journal" by voice or typing); the app clears it with [screenRequestHandled] once it has gone there. */
    val screenRequest = com.kbhatiya999.jarvis.core.Watchable<ScreenRequest?>(null)
    private var screenRequestId = 0L

    /** Asks the app to show [name] (chat, today, journal, settings, an item code, or "item"). False when unknown. */
    fun showScreen(name: String, item: String? = null): Boolean {
        if (!item.isNullOrBlank()) return showItem(item)
        val trimmed = name.trim()
        if (WantCode.parse(trimmed) != null) return showItem(trimmed)
        val screen = Screens.parse(trimmed) ?: return false
        screenRequest.value = ScreenRequest(screen, ++screenRequestId)
        return true
    }

    /** 47/3.1 Resolves [queryOrId] via voice/planning code + title lookup and opens the nested Item detail screen. */
    fun showItem(queryOrId: String): Boolean {
        val q = queryOrId.trim()
        if (q.isEmpty()) return false
        val id = resolvePlanningCandidate(q)?.id
            ?: resolveVoiceCandidate(q)?.id
            ?: projectedCatalogue().firstOrNull {
                val parsed = WantCode.parse(q)
                it.id == q || (parsed != null && (it.code.equals(parsed, true) || it.altCodes.any { a -> a.equals(parsed, true) }))
            }?.id
            ?: return false
        screenRequest.value = ScreenRequest(Screens.ITEM, ++screenRequestId, itemId = id)
        return true
    }

    /**
     * 31/5.5 The `reorganise` tool (voice, and the edit lane that shares it). 40/1.1: the person already said it, so it is **queued at once** through [askGeminiToReorganise], like the old Queue button, with no
     * sheet and no second yes. It checks that the op fits the item (from the phone's own copy) and, when a word it needs is missing (a new name, an area, a date, a kind), asks for that in words instead of guessing.
     * Returns what to tell them.
     */
    internal fun reorganiseByVoice(opWord: String, id: String, to: String, candidates: Map<String, Candidate> = emptyMap()): String {
        val op = ReorgRequest.Op.parse(opWord.trim().lowercase())?.takeIf { it in VOICE_OPS } ?: return "I can end, retire, pause, resume, rename, move, merge or convert something, or take a change back: which one do you mean?"
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()
        val entry = cat.firstOrNull { it.id == id }
        val title = entry?.title ?: candidates[id]?.title ?: return "I could not find that item to ${op.title.lowercase()}. Which one do you mean?"
        val kind = entry?.let { ParaTree.kindOf(it) } ?: candidates[id]?.kind?.replaceFirstChar { it.uppercase() } ?: "Task"
        val clock = jarvis.agent.clock
        refusal(op, kind, entry)?.let { return it }
        fun area(word: String) = cat.firstOrNull { !it.archived && "Area" in it.kinds && it.id != id && (it.id == word.trim() || it.title.equals(word.trim(), ignoreCase = true)) }
        val arg = when (op) {
            ReorgRequest.Op.PAUSE -> ReorgRequest.Arg(atMs = clock.parseLocal("${to.trim().take(10)}T09:00")?.takeIf { it > now })
            ReorgRequest.Op.CONVERT -> ReorgRequest.Arg(toKind = to.trim().lowercase().replaceFirstChar { it.uppercase() }.takeIf { it in setOf("Task", "Routine", "Project") })
            ReorgRequest.Op.MOVE, ReorgRequest.Op.MERGE_AREA -> area(to)?.let { ReorgRequest.Arg(toId = it.id, toTitle = it.title) } ?: ReorgRequest.Arg()
            ReorgRequest.Op.RENAME -> ReorgRequest.Arg(title = to.trim().takeIf { it.isNotEmpty() })
            ReorgRequest.Op.UNDO -> undoable().firstOrNull { it.change.target.id == id }?.let { ReorgRequest.Arg(group = it.change.id) } ?: return "There is nothing to take back for “$title”: only changes Gemini applied in the last ${ReorgUndo.DAYS} days can be undone."
            else -> ReorgRequest.Arg()
        }
        val p = runCatching { reorgPreview(op, ReorgRequest.Target(id, title, kind), arg) }.getOrNull()
            ?: return when (op) {
                ReorgRequest.Op.RENAME -> "What should “${title.take(60)}” be called?"
                ReorgRequest.Op.MOVE, ReorgRequest.Op.MERGE_AREA -> "Which area should “${title.take(60)}” go to?"
                ReorgRequest.Op.PAUSE -> "Until when should “${title.take(60)}” be paused?"
                ReorgRequest.Op.CONVERT -> "What should “${title.take(60)}” become: a task, a routine or a project?"
                else -> "I could not queue that: tell me which item and what to do."
            }
        val said = askGeminiToReorganise(p)
        return if ("queued" in said) "Queued for Gemini: ${op.title} ${title.take(60)}. It is applied when you hand over on the Gemini tab." else said
    }

    /** Why [op] does not fit an item of [kind] (and [entry] as the copy knows it), or null when it does. */
    private fun refusal(op: ReorgRequest.Op, kind: String, entry: com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry?): String? = when {
        op == ReorgRequest.Op.RETIRE && kind != "Routine" -> "Only a routine is retired: a ${kind.lowercase()} is terminated."
        op == ReorgRequest.Op.TERMINATE && kind in setOf("Area", "Resource") -> "An area is merged into another one, not terminated: which area should its things go to?"
        op == ReorgRequest.Op.MERGE_AREA && kind != "Area" -> "Only an area is merged into another one."
        op == ReorgRequest.Op.RESUME && entry?.status != "waiting" -> "That is not paused."
        else -> null
    }

    fun screenRequestHandled(request: ScreenRequest) {
        if (screenRequest.value == request) screenRequest.value = null
    }

    // ---- the voice model's function

    /** 16/4.3: one notes update at a time across talks. */
    private val mindLock = Mutex()

    /** 16/4.3: a turn was added to a talk: behind the wall the mind's notes and list are brought up to date when due ([Mind.due]), in the background. */
    fun followTalk(talk: com.kbhatiya999.jarvis.core.Talk, force: Boolean = false) {
        if (!enabled || !wall) return
        if (!force) readAheadFrom(talk)
        if (!Mind.due(talk, now, force) || mindLock.isLocked) return
        scope.launch { followTalkNow(talk, force) }
    }

    /**
     * 16/4.7: the owner just named something memory holds ([FastReads.named] on the catalogue): its neighbours are read at once through the
     * [reader], in the background, and kept on the talk for the mind ([com.kbhatiya999.jarvis.core.Talk.readAhead]). At most
     * [FastReads.AHEAD_PER_TURN] a turn and [FastReads.AHEAD_PER_TALK] a talk. Returns the items it started reading.
     */
    internal fun readAheadFrom(talk: com.kbhatiya999.jarvis.core.Talk): List<String> {
        if (!settings.neo4jConfigured || !settings.graphReady) return emptyList()
        val said = talk.turns.lastOrNull()?.user?.takeIf { it.isNotBlank() } ?: return emptyList()
        val room = FastReads.AHEAD_PER_TALK - talk.readAhead.size
        if (room <= 0) return emptyList()
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items ?: return emptyList()
        val named = FastReads.named(said, cat, talk.readAhead.keys, minOf(FastReads.AHEAD_PER_TURN, room))
        for (e in named) {
            talk.readAhead[e.id] = FastReads.Ahead(e.id, e.title, listOf(e.title + " (reading…)"), e.visibility != "normal")
            scope.launch {
                try {
                    val s = FastReads.neighbours(e.id)
                    talk.readAhead[e.id] = FastReads.ahead(e.id, e.title, reader.read(s.text, s.json))
                } catch (x: CancellationException) {
                    throw x
                } catch (x: Exception) {
                    JarvisLog.w("Memory", "read-ahead of an item failed: ${x.message}")
                }
            }
        }
        if (named.isNotEmpty()) JarvisLog.i("Memory", "read ahead: ${named.size} item(s) named in the talk")
        return named.map { it.id }
    }

    /**
     * 16/5.1: the names the voice should listen for: from the catalogue (when it is this database's) and [people], unless switched off or
     * the live model [model] refused them before. Empty when memory is off.
     */
    fun vocabulary(people: List<String>, model: String): List<String> {
        if (!settings.voiceVocabulary || settings.vocabularyRefusedBy == model) return emptyList()
        val cat = if (enabled) catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty() else emptyList()
        return Vocabulary.of(cat, people)
    }

    /**
     * 16/5.3: the names a talk's mind may correct a misheard word to: the catalogue's (when it is this database's) and [people]. Unlike the
     * voice's vocabulary, a live model's refusal does not matter here; the same setting switches both off. Empty when memory is off.
     */
    fun knownNames(people: List<String>): List<NameFixes.Known> {
        if (!enabled || !settings.voiceVocabulary) return emptyList()
        return NameFixes.known(catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty(), people)
    }

    /**
     * 16/4.7: a talk began: while the voice gets ready, the working set and the catalogue are read again if they are old, so the mind and the
     * read-ahead start from what memory holds now.
     */
    fun talkStarted() {
        if (!enabled || !settings.neo4jConfigured || !settings.graphReady) return
        scope.launch {
            try {
                refreshIfStale(TALK_REFRESH_MS)
                refreshCatalogueIfStale()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "working set not refreshed at the talk's start: ${e.message}")
            }
        }
    }

    /**
     * 16/4.3: asks the pool's MIND models, in order, for updated notes and proposals on [talk] and keeps them on it ([Proposals.read] grounds
     * each quote). A model that fails hands over to the next; when none answers the notes stay as they were. False when nothing was updated.
     */
    suspend fun followTalkNow(talk: com.kbhatiya999.jarvis.core.Talk, force: Boolean = false): Boolean = mindLock.withLock {
        if (!Mind.due(talk, now, force)) return@withLock false
        val covered = Mind.ownerChars(talk)
        class Noted(val model: ModelRef, val draft: Proposals.Draft, val privateAllowed: Boolean)
        val noted = tryEach(LlmRequest(duty = dev.freellm.Duty.HEAVY, needsTools = false), noteWorked = false, onFailed = { JarvisLog.w("Memory", "mind notes: ${it.model.id} failed (${it.error.brief}); trying the next") }) { model ->
            val privateAllowed = !model.provider.thirdParty || settings.allowPrivate(model.provider)
            val messages = listOf(
                ChatMessage.System(Mind.SYSTEM),
                ChatMessage.User(Mind.request(talk, knownFor(model), jarvis.agent.clock.nowForPrompt(), !privateAllowed)),
            )
            asRefusal {
                val reply = chat.chat(model, messages, emptyList(), Mind.TIMEOUT_MS).text.orEmpty()
                val draft = Proposals.read(reply, talk) ?: throw LlmException("gave no JSON", unavailable = true, brief = "gave no JSON")
                Noted(model, draft, privateAllowed)
            }
        }
        if (noted != null) {
            val (model, draft, privateAllowed) = Triple(noted.model, noted.draft, noted.privateAllowed)
            talk.notes = draft.notes ?: talk.notes
            talk.proposals = draft.proposals
            // 16/5.3: only a name this model was shown, checked against what the owner said.
            val shown = NameFixes.shown(talk.names, privateAllowed)
            talk.nameFixes = NameFixes.merge(talk.nameFixes, draft.names.mapNotNull { (h, n) -> NameFixes.accept(h, n, talk, shown) })
            talk.notedChars = covered
            talk.notedAt = now
            JarvisLog.i("Memory", "mind notes updated by ${model.id}: ${draft.proposals.size} proposal(s), ${draft.proposals.count { !it.sure }} unsure")
            askBack(talk)
            return@withLock true
        }
        talk.notedAt = now // not again at once: the next turn tries after the gap
        false
    }

    /**
     * 16/4.5: the questions a rule asks for ([Questions.pick]), at most [Questions.MAX_PER_TALK] in a talk and none twice, given to the voice
     * for the next pause ([com.kbhatiya999.jarvis.core.Talk.whisper]). Nothing when the talk has closed. Returns how many were given.
     */
    internal fun askBack(talk: com.kbhatiya999.jarvis.core.Talk): Int {
        val give = talk.whisper ?: return 0
        val qs = Questions.pick(talk.proposals, talk.asked, Questions.MAX_PER_TALK - talk.asked.size)
        if (qs.isEmpty()) return 0
        talk.asked += qs.map { it.key }
        JarvisLog.i("Memory", "mind asks back: ${qs.joinToString { it.reason.name.lowercase() }}")
        give(Questions.whisper(qs))
        return qs.size
    }

    /**
     * 16/4.6: `read_back` from a Live session, when the owner is wrapping up. The notes catch up with the talk and the sweep runs (once), then
     * the voice is given the read-back as a [Whisper] (`WHEN_IDLE`): the counts and the new, changed and needs-a-yes items the first time
     * ([ReadBack.spoken]), only the differences after a correction ([ReadBack.since]). The full list goes to the chat screen ([ReadBack.screen]).
     */
    fun readBackFromVoice(talk: com.kbhatiya999.jarvis.core.Talk?, reply: (JsonObject) -> Unit) {
        if (talk == null) return reply(Whisper.error("There is no talk to read back.", Whisper.When.WHEN_IDLE))
        if (!wall) return reply(Whisper.error("Nothing to read back: with the inbox wall off, changes are saved as you go.", Whisper.When.WHEN_IDLE))
        scope.launch {
            try {
                followTalkNow(talk, force = true)
                sweepTalk(talk)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "read-back: the list could not be brought up to date (${e.message})")
            }
            val list = Questions.mark(talk.proposals)
            val before = talk.readBack
            talk.readBack = list
            jarvis.chats.add(talk.id, Message.JARVIS, ReadBack.screen(list)) // 22/3.3: into the talk's own thread
            JarvisLog.i("Memory", "read-back ${if (before == null) "first" else "again"}: ${ReadBack.counts(list)}")
            reply(Whisper.result(if (before == null) ReadBack.spoken(list) else ReadBack.since(before, list), Whisper.When.WHEN_IDLE))
        }
    }

    /**
     * 16/4.4: the end-of-talk sweep. The transcript is checked part by part ([Mind.parts], each call under [Mind.SWEEP_CALL_CHARS]) against the
     * list: what is missing is added, what a part contradicts is marked unsure ([Proposals.mergeSweep]); nothing is removed. Each part goes to
     * the pool's MIND models in order; a part no model answers is skipped (logged, and counted in [com.kbhatiya999.jarvis.core.Talk.sweptParts]).
     * A talk shorter than [Mind.SWEEP_MIN_CHARS] is not swept: the last notes update read all of it. Returns the parts checked.
     */
    suspend fun sweepTalk(talk: com.kbhatiya999.jarvis.core.Talk): Int = mindLock.withLock {
        if (talk.sweepParts > 0 || talk.transcript().length < Mind.SWEEP_MIN_CHARS) return@withLock 0
        val parts = Mind.parts(talk, Mind.partChars(talk.proposals))
        talk.sweepParts = parts.size
        parts.forEachIndexed { i, part ->
            val request = Mind.sweepRequest(talk.proposals, part, i, parts.size)
            val merged = tryEach(LlmRequest(duty = dev.freellm.Duty.HEAVY, needsTools = true), noteWorked = false, onFailed = { JarvisLog.w("Memory", "sweep part ${i + 1}: ${it.model.id} failed (${it.error.brief}); trying the next") }) { model ->
                asRefusal {
                    val reply = chat.chat(model, listOf(ChatMessage.System(Mind.SWEEP_SYSTEM), ChatMessage.User(request)), emptyList(), Mind.TIMEOUT_MS).text.orEmpty()
                    Proposals.mergeSweep(talk.proposals, reply, talk) ?: throw LlmException("gave nothing usable", unavailable = true, brief = "gave nothing usable")
                }
            }
            if (merged != null) {
                talk.proposals = merged
                talk.sweptParts++
            }
        }
        // Gemini is told when the check did not cover the whole talk (the Capture has no field for it; its statement stays the one the wall allows).
        if (talk.sweptParts < parts.size) talk.notes = listOfNotNull(talk.notes?.trim()?.takeIf { it.isNotEmpty() }, Mind.sweepShort(talk.sweptParts, parts.size)).joinToString("\n")
        JarvisLog.i("Memory", "sweep: ${talk.sweptParts} of ${parts.size} part(s) checked; ${talk.proposals.count { it.swept }} found, ${talk.proposals.count { !it.sure }} unsure")
        talk.sweptParts
    }

    /**
     * 16/4.2: `consult_mind` from a Live session. The voice keeps talking (the call is `NON_BLOCKING`); the mind answers from memory with the
     * end of the talk for context (behind the wall read-only, on the pool's MIND models), and the answer goes back as a [Whisper].
     */
    fun consultFromVoice(about: String, kind: String, talk: com.kbhatiya999.jarvis.core.Talk?, reply: (JsonObject) -> Unit) {
        if (about.isBlank()) return reply(Whisper.error("Nothing to check: carry on the talk.", Whisper.When.SILENT))
        scope.launch {
            val answer = try {
                val readFirst = if (Whisper.schedulingFor(kind) == Whisper.When.WHEN_IDLE) {
                    readFirstQuestionAnswer(about, talk)
                } else null
                readFirst ?: ask(Whisper.request(about, kind, talk, wall), Source.VOICE, talk?.let { VoiceAsk(it, about) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Answer.Failed(e.message ?: e::class.simpleName ?: "error")
            }
            if (Whisper.schedulingFor(kind) == Whisper.When.SILENT && talk != null) followTalk(talk, force = true) // 16/4.3: a note is news for the list
            JarvisLog.i("Memory", "whisper (${Whisper.schedulingFor(kind)}): ${answer::class.simpleName}")
            reply(Whisper.of(answer, kind, wall))
        }
    }

    /** Quick Win Patch: Read-first factual lookup (`Catalogue` + read-only Neo4j `write = false`) before falling back to rate-limited Gemini API. */
    private suspend fun readFirstQuestionAnswer(about: String, talk: com.kbhatiya999.jarvis.core.Talk?): Answer.Replied? {
        val started = now
        val curWs = currentWorkingSet()
        val cat = projectedCatalogue()
        val active = resolveActiveAttention()
        val log = settings.wakeLog()
        val targetId = active?.itemId ?: log.pendingTalkAbout ?: log.raisedAbout
        val extraTitle = active?.title ?: talk?.turns?.lastOrNull()?.jarvis
        val localFacts = LocalGraphContext.searchCatalogue(
            query = about,
            targetId = targetId,
            catalogue = cat,
            ws = curWs,
            describe = jarvis.agent.clock::describe,
            includePrivate = true,
        )
        val neo4jFacts = if (settings.neo4jConfigured && settings.graphReady) {
            kotlinx.coroutines.withTimeoutOrNull(2_000L) {
                LocalGraphContext.queryReadOnlyNeo4j(
                    graph = graph,
                    targetId = targetId,
                    queryText = about,
                    extraTitle = extraTitle,
                    includePrivate = true,
                    describe = jarvis.agent.clock::describe,
                )
            }
        } else null
        val combined = listOfNotNull(
            neo4jFacts?.let { "Graph: $it" },
            localFacts?.let { "Local index: $it" },
        ).joinToString(" | ").take(950)
        if (combined.isBlank()) return null
        JarvisLog.i("Memory", "consult_mind read-first answered in ${(now - started).coerceAtLeast(1L)} ms (neo4j=${neo4jFacts != null}, local=${localFacts != null})")
        return Answer.Replied(combined, wrote = false)
    }

    /**
     * 10/4.1: "take this to Gemini" said in a voice talk. The words are saved as said first, queued in the tray, and the bundle is copied with an "Open Gemini" notification (the app is not in front
     * during a talk, so Android may not open Gemini by itself). Returns the line for the person, or null when this device cannot open Gemini.
     */
    suspend fun handToGeminiNow(topic: String): String? {
        val host = handOffHost ?: return null
        val words = topic.trim()
        val id = capture(words, Source.VOICE, idWhenQueued = true)
        addToTray(words, Source.VOICE, "discussion: handed over by voice", listOf("kept on the phone as said; Gemini carries on the discussion"), id)
        return copyWaiting(interactive = false).also { if (id != null) refreshWorkingSet() }
    }

    private fun resolveActiveAttention(): AttentionItem? {
        activeAttentionItem?.let { return it }
        val log = settings.wakeLog()
        val key = log.pendingAttentionKey ?: return null
        val itemId = key.substringBefore(':')
        val kindName = key.substringAfter(':', log.pendingAttentionKind.orEmpty())
        val ws = currentWorkingSet()
        val todayStr = jarvis.agent.clock.localDate(now)
        val startOfDayMs = jarvis.agent.clock.parseLocal("${todayStr}T00:00") ?: 0L
        val items = AttentionDetector.scan(
            projectedCatalogue(), ws, now, jarvis.agent.clock::describe,
            slots = todaySlots(ws), day = todayStr, pacer = settings.attentionPacer(), neglect = settings.neglect(), startOfDayMs = startOfDayMs, dayMode = currentDayMode(),
        )
        return items.firstOrNull { it.key == key }
            ?: items.firstOrNull { it.itemId == itemId && it.kind.name == kindName }
            ?: log.pendingTalkAbout?.let { id -> items.firstOrNull { it.itemId == id } }
    }

    data class RantUiState(
        val active: Boolean = false,
        val segments: Int = 0,
        val chars: Int = 0,
        val startedAtMs: Long = 0L,
        val statusNote: String? = null,
    )

    /** Large Win #2 (`TASK-13`): Live Rant Mode progress & active flag observed by talk UI and service notification. */
    val rantState = com.kbhatiya999.jarvis.core.Watchable(RantUiState())

    fun updateRantUi(active: Boolean, talk: com.kbhatiya999.jarvis.core.Talk? = null, note: String? = null) {
        val segs = talk?.rantSegments?.size ?: if (active) rantState.value.segments else 0
        val ch = talk?.rantChars() ?: if (active) rantState.value.chars else 0
        val start = talk?.rantStartedAt?.takeIf { it > 0L } ?: if (active) (rantState.value.startedAtMs.takeIf { it > 0L } ?: now) else 0L
        rantState.value = RantUiState(
            active = active,
            segments = segs,
            chars = ch,
            startedAtMs = start,
            statusNote = note,
        )
    }

    /**
     * Large Win #2 (`TASK-13`): Persists the complete stitched verbatim transcript onto `:Capture` and
     * dispatches an autonomous `@jarvis` multi-node extraction handover (`autoReturn = true`).
     */
    fun finishRantAndHandOff(
        talk: com.kbhatiya999.jarvis.core.Talk,
        onStatus: ((String) -> Unit)? = null,
    ) {
        val verbatim = talk.fullVerbatimTranscript()
        if (verbatim.isBlank() && talk.heardSeconds < com.kbhatiya999.jarvis.core.SpeechHold.HEARD_KEEP_SECONDS) {
            updateRantUi(active = false, note = "No rant speech recorded yet.")
            onStatus?.invoke("No speech captured in Rant Mode.")
            return
        }
        talk.rantDispatched = true
        val endedAt = now
        val segCount = talk.rantSegments.size.coerceAtLeast(talk.turns.count { it.user.isNotBlank() })
        val durSec = (((endedAt - (talk.rantStartedAt.takeIf { it > 0L } ?: talk.startedAt)).coerceAtLeast(1_000L)) / 1000L).toInt()
        updateRantUi(active = false, talk = talk, note = "Saving verbatim capture (${verbatim.length} chars)…")
        val host = handOffHost
        scope.launch {
            try {
                try { sendPhoneChanges(); flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    JarvisLog.w("Memory", "changes not sent before rant hand-off", e)
                }
                val cap = Inbox.of(talk, endedAt)
                val capId = cap?.id ?: talk.captureId ?: talk.id
                if (cap != null) {
                    talk.captureId = cap.id
                    captures.add(cap)
                    try { flushQueue() } catch (e: CancellationException) { throw e } catch (_: Exception) {}
                }
                val composed = GeminiPromptComposer.composeRantExtraction(
                    captureId = capId,
                    verbatimTranscript = cap?.transcript ?: verbatim,
                    segmentCount = segCount,
                    durationSec = durSec,
                    nowLocal = jarvis.agent.clock.nowForPrompt(),
                )
                handOffStarted()
                settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), now))
                jarvis.chats.note(Message.ROUTE, "rant mode · ${cap?.transcript?.length ?: verbatim.length} chars ($segCount seg) · handing off to Gemini")
                scheduleFollowUp()
                JarvisLog.i("RantMode", "saved Capture $capId ($segCount segs, ${(cap?.transcript ?: verbatim).length} chars) -> Gemini")
                if (host != null && host.canAutoLaunch()) {
                    onStatus?.invoke("Opening Gemini to process your rant (${(cap?.transcript ?: verbatim).length} chars)…")
                    updateRantUi(active = false, note = "Processing rant in Gemini…")
                    val liveSync = kotlinx.coroutines.withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
                    if (liveSync != null) lastHandOffSyncVersion = liveSync
                    onPrepareGeminiLaunch?.invoke()
                    host.prepareForLaunch()
                    if (settings.handOffInBrowser) host.dispatchOnWeb(composed, autoReturn = true) else host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
                } else {
                    addToTray(composed, Source.VOICE, "rant mode: verbatim capture ready", listOf("kept verbatim ($segCount segments)"), capId)
                    copyWaiting(interactive = false)
                    onStatus?.invoke("Rant saved (${(cap?.transcript ?: verbatim).length} chars); tap notification to open Gemini.")
                    updateRantUi(active = false, note = "Rant saved (${(cap?.transcript ?: verbatim).length} chars); queued for Gemini.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("RantMode", "rant finish failed", e)
                onStatus?.invoke("Rant saved locally; Gemini dispatch failed: ${e.message}")
            }
        }
    }

    /** `hand_to_gemini` from a Live session: requires explicit confirmation, flushes pending phone changes, and auto-launches when unlocked/BAL-exempt (42/1.3). */
    fun handToGeminiFromVoice(topic: String, talk: com.kbhatiya999.jarvis.core.Talk? = null, confirmed: Boolean = true, reply: (JsonObject) -> Unit) {
        if (!confirmed) return reply(error("Do NOT hand over yet: ask the user aloud first and wait for them to say yes."))
        if (topic.isBlank()) return reply(error("There is nothing to hand over: ask what they want to talk about."))
        val host = handOffHost ?: return reply(error("This phone cannot open Gemini. Tell the user nothing was handed over."))
        scope.launch {
            try {
                // 42/1.3 Auto-flush PhoneChanges + Capture queue before building the bundle so Gemini reads fresh Neo4j state.
                try { sendPhoneChanges(); flushQueue() } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    JarvisLog.w("Memory", "changes not sent before voice hand-off", e)
                }
                val words = topic.trim()
                if (com.kbhatiya999.jarvis.core.QueueHandover.matches(words)) {
                    val canLaunch = host.canAutoLaunch()
                    if (canLaunch) {
                        onPrepareGeminiLaunch?.invoke()
                        host.prepareForLaunch()
                    }
                    val handOffMsg = handOffBacklog(GeminiTarget.DEFAULT, interactive = canLaunch, autoReturn = canLaunch)
                    val sayMsg = if (canLaunch) "Opening Gemini now to process your queued items ($handOffMsg). Say briefly you opened Gemini and call end_conversation."
                    else "Queued items are copied and a notification is ready to open Gemini ($handOffMsg). Tell the user briefly and call end_conversation."
                    reply(result(sayMsg))
                    return@launch
                }
                val id = capture(words, Source.VOICE, idWhenQueued = true)
                val attention = resolveActiveAttention()
                if (attention != null) {
                    attentionActionTaken = true
                    val catItem = projectedCatalogue().firstOrNull { it.id == attention.itemId }
                    val simpleKnob = DirectKnob.tryParseSimpleVoiceDecision(attention, words, catItem, jarvis.agent.clock, now)
                    if (simpleKnob != null) {
                        activeAttentionItem = null
                        val curLog = settings.wakeLog()
                        if (curLog.pendingAttentionKey != null || curLog.pendingAttentionKind != null) {
                            settings.saveWakeLog(curLog.copy(pendingAttentionKey = null, pendingAttentionKind = null))
                        }
                        talk?.forGemini = emptyList()
                        applyDirectKnobUpdate(
                            itemId = attention.itemId,
                            title = attention.title,
                            code = attention.code,
                            kind = attention.kind.name,
                            pacerKey = attention.key,
                            spec = simpleKnob,
                            fromVoice = true,
                            onVoiceReady = { msg -> reply(result(msg)) },
                        )
                        return@launch
                    }
                    val composed = GeminiPromptComposer.compose(
                        GeminiPromptComposer.Intent(
                            itemId = attention.itemId,
                            code = attention.code,
                            title = attention.title,
                            kind = attention.kind.name,
                            userDecision = words,
                            rescue = attention.rescue,
                        ),
                        jarvis.agent.clock.nowForPrompt(),
                        talkId = id,
                    )
                    settings.saveAttentionPacer(AttentionPacer.onConverted(settings.attentionPacer(), attention.key, now))
                    activeAttentionItem = null
                    val curLog = settings.wakeLog()
                    if (curLog.pendingAttentionKey != null || curLog.pendingAttentionKind != null) {
                        settings.saveWakeLog(curLog.copy(pendingAttentionKey = null, pendingAttentionKind = null))
                    }
                    talk?.forGemini = emptyList()
                    if (id != null) refreshWorkingSet()
                    handOffStarted()
                    settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(composed), now))
                    jarvis.chats.note(Message.ROUTE, "auto-dispatched to Gemini · ${attention.code ?: attention.title.ifBlank { attention.itemId }} · $words")
                    scheduleFollowUp()
                    JarvisLog.i("Attention", "auto-dispatching ${attention.key} rescue=${attention.rescue} via GeminiPromptComposer (${composed.length} chars)")
                    if (host.canAutoLaunch()) {
                        reply(result("Opening Gemini now. Say aloud briefly: \"Got it, opening Gemini now to update that.\" and call end_conversation."))
                        val t0 = now
                        val liveSync = kotlinx.coroutines.withTimeoutOrNull(1_500L) { readPhoneSyncVersion() }
                        if (liveSync != null) lastHandOffSyncVersion = liveSync
                        val waitLeft = (t0 + 1_500L - now).coerceAtLeast(0L)
                        if (waitLeft > 0L) kotlinx.coroutines.delay(waitLeft)
                        onPrepareGeminiLaunch?.invoke()
                        host.prepareForLaunch()
                        if (settings.handOffInBrowser) host.dispatchOnWeb(composed, autoReturn = true) else host.dispatchHandOff(composed, interactive = true, target = GeminiTarget.DEFAULT, autoReturn = true)
                    } else {
                        addToTray(composed, Source.VOICE, "attention: auto-dispatch queued", emptyList(), id)
                        copyWaiting(interactive = false)
                        reply(result("Phone is locked or busy, so I queued that update for Gemini in a notification. Tell them briefly they can tap the notification to open Gemini, then call end_conversation."))
                    }
                    return@launch
                }
                val talkNotes = talk?.let { t ->
                    t.notes?.takeIf { it.isNotBlank() } ?: t.turns.takeLast(4).mapNotNull { turn ->
                        val u = turn.user.trim(); val j = turn.jarvis.trim()
                        if (u.isEmpty() && j.isEmpty()) null else "User: $u / Jarvis: $j"
                    }.joinToString("\n")
                }?.takeIf { it.isNotBlank() }
                if (talk != null && (talkNotes != null || talk.forGemini.isNotEmpty())) {
                    val asks = TalkHandOff.add(talk.forGemini, TalkHandOff.Ask(words, "handed over by voice"))
                    val (request, why, saved) = TalkHandOff.parts(asks, id, talkNotes)
                    addToTray(request, Source.VOICE, why, saved, id)
                    // Clear so captureTalk at talk end does not duplicate this hand-off or post a redundant notification.
                    talk.forGemini = emptyList()
                } else {
                    addToTray(words, Source.VOICE, "discussion: handed over by voice", listOf("kept on the phone as said; Gemini carries on the discussion"), id)
                }
                if (id != null) refreshWorkingSet()
                val launched = if (host.canAutoLaunch()) {
                    onPrepareGeminiLaunch?.invoke()
                    host.prepareForLaunch()
                    !copyWaiting(interactive = true).startsWith("Queued.")
                } else {
                    copyWaiting(interactive = false)
                    false
                }
                val split = settings.lastSplitNotice?.takeIf { launched }
                reply(
                    when {
                        launched && split != null -> result("Opened Gemini and copied your request. Note: $split Tell the user briefly that remaining items stay queued, reply in 1-2 words (e.g. 'Bye.'), and call end_conversation.")
                        launched -> result("Opened Gemini and copied your request. Reply in 1-2 words (e.g. 'Opening Gemini.') and call end_conversation.")
                        else -> result("Phone is locked or busy, so I queued it in a notification. Tell them briefly they can tap the notification to open Gemini, then call end_conversation.")
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reply(error("Could not hand it over (${e.message ?: e::class.simpleName}). Tell the user nothing was handed over."))
            }
        }
    }

    // ---- Now screen & Unified Voice/Text action helpers (Step 8.2 & 8.3)

    /** Item ids blocked during the current session on `Now` so the card advances immediately to the next unblocked action. */
    val blockedNowIds = com.kbhatiya999.jarvis.core.Watchable<Set<String>>(emptySet())

    /** Builds the 3-block `Now` state purely from the phone's cached WorkingSet + LivingDay + Readiness. */
    fun nowState(gtdFilter: GtdContext = GtdContext.ALL): NowPicker.State {
        val ws = currentWorkingSet()
        val clock = jarvis.agent.clock
        val dayStr = clock.localDate(now)
        val startOfDayMs = clock.parseLocal("${dayStr}T00:00") ?: 0L
        val slots = ws?.let { RoutineSchedule.slots(it, dayStr, startOfDayMs, clock::localDate, effectiveAnchors(), settings.freeFromHour, settings.sleepHours) }.orEmpty()
        val slotById = slots.associateBy { it.routineId }
        val sameDay = ws != null && clock.localDate(ws.readAt) == dayStr
        val routines = ws?.let {
            (it.routines + it.ruleRoutines)
                .distinctBy { r -> r.id }
                .filter { r -> r.id in slotById.keys }
                .map { r -> if (sameDay) r else r.copy(reported = slotById[r.id]?.reported) }
        }.orEmpty()
        val input = dayInput()
        val plan = input?.let { LivingDay.build(it) }
        val nowMin = input?.nowMin ?: ((now - startOfDayMs) / 60_000L).toInt().coerceIn(0, 1439)
        val built = NowPicker.build(plan, nowMin, readyCards(), ws, routines, gtdFilter, blockedNowIds.value, ::itemDepends, now, clock::describe)
        val totalOverdue = maxOf(built.overdueNudgesCount, staleUndatedNudges().size)
        return if (totalOverdue != built.overdueNudgesCount) built.copy(overdueNudgesCount = totalOverdue) else built
    }

    /** Logs an Obstacle + BLOCKS edge for [id] and hides it on `Now` so the next unblocked action appears immediately. */
    fun blockItem(id: String, title: String, blocker: String, done: (String) -> Unit = {}) {
        val what = blocker.trim().ifEmpty { "blocked" }
        blockedNowIds.value = blockedNowIds.value + id
        scope.launch {
            val msg = "Blocked on “$title” (id $id): create Obstacle \"$what\" and link (Obstacle)-[:BLOCKS]->(w)."
            if (!wall && settings.neo4jConfigured && settings.graphReady) {
                try {
                    graph.run(
                        "MATCH (w:Want {id: \$id}) CREATE (o:Obstacle:Note {id: randomUUID(), title: \$what, status: 'active', created_at: datetime({timezone: \$tz}), updated_at: datetime({timezone: \$tz}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) CREATE (o)-[:BLOCKS]->(w) CREATE (ev:Event {id: randomUUID(), type: 'transition', title: 'blocked by: ' + \$what, at: datetime({timezone: \$tz}), created_at: datetime({timezone: \$tz}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) CREATE (ev)-[:ABOUT]->(w) RETURN o.id AS id",
                        kotlinx.serialization.json.buildJsonObject {
                            put("id", JsonPrimitive(id))
                            put("what", JsonPrimitive(what))
                            put("tz", JsonPrimitive(currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName()))
                        },
                    )
                    done("Noted blocker for “$title”: “$what”.")
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Fall back cleanly to queuing a Note if Neo4j is unreachable.
                }
            }
            val capId = capture(msg, Source.TEXT, idWhenQueued = true)
            changes.add(PhoneChange(SaidWords.newId(), now, ChangeKind.NOTE, ChangeTarget(id, "obstacle", title), mapOf(PhoneChange.TEXT to what, PhoneChange.OP to "block"), "blocker: $what", "now"))
            addToTray(msg, Source.TEXT, "blocker: $what", listOf("captured as Obstacle + BLOCKS for Gemini"), capId)
            recomputeView()
            schedulePhoneSend()
            done("Blocked “$title” (“$what”).")
        }
    }

    /** <1s Rapid Capture directly into Capture / PhoneChange without waiting for consult_mind. */
    fun quickCaptureAsync(text: String, source: Source = Source.VOICE, done: (String) -> Unit) {
        val clean = text.trim()
        if (clean.isEmpty()) return done("Nothing to capture.")
        scope.launch {
            val id = capture(clean, source, idWhenQueued = true)
            addToTray(clean, source, "captured", listOf("quick capture"), id)
            done("Captured: “${clean.take(80)}”.")
        }
    }

    private fun voiceCandidates(): List<Candidate> {
        val ws = currentWorkingSet()
        return EditCandidates.build(ws, emptyList(), privateAllowed = true, justRaised = settings.wakeLog().raisedAbout)
    }

    internal fun resolveVoiceCandidate(query: String): Candidate? {
        val q = query.trim()
        if (q.isEmpty()) return null
        val all = voiceCandidates()
        val parsedCode = WantCode.parse(q)
        val cat = projectedCatalogue().filter { !it.archived }
        if (parsedCode != null) {
            fun matchesCode(code: String?, alts: List<String>) =
                code.equals(parsedCode, ignoreCase = true) || alts.any { it.equals(parsedCode, ignoreCase = true) }
            all.firstOrNull { matchesCode(it.code, it.altCodes) }?.let { return it }
            val ws = currentWorkingSet()
            ws?.deadlines.orEmpty().firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
                return Candidate(it.id, "deadline", it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null, nudgeMs = it.nextNudgeMs, code = it.code, altCodes = it.altCodes)
            }
            ws?.routines.orEmpty().firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
                return Candidate(it.id, "routine", it.title, null, it.visibility, code = it.code, altCodes = it.altCodes)
            }
            ws?.appointments.orEmpty().firstOrNull { it.id != null && matchesCode(it.code, it.altCodes) }?.let {
                return Candidate(it.id!!, "appointment", it.title, it.atMs, it.visibility, dueMs = it.atMs, dueKind = "hard", code = it.code, altCodes = it.altCodes)
            }
            ws?.waitingFor.orEmpty().firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
                return Candidate(it.id, "waiting", it.title, it.wakeMs, it.visibility, code = it.code, altCodes = it.altCodes)
            }
            cat.firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
                return Candidate(it.id, ParaTree.kindOf(it).lowercase(), it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = it.dueKind, nudgeMs = it.nudgeMs, code = it.code, altCodes = it.altCodes)
            }
        }
        return all.firstOrNull { it.id == q }
            ?: all.firstOrNull { it.title.equals(q, ignoreCase = true) }
            ?: all.firstOrNull { it.title.contains(q, ignoreCase = true) }
            ?: run {
                val entry = cat.firstOrNull { it.id == q }
                    ?: cat.firstOrNull { it.title.equals(q, ignoreCase = true) }
                    ?: cat.firstOrNull { it.title.contains(q, ignoreCase = true) }
                    ?: return null
                Candidate(entry.id, ParaTree.kindOf(entry).lowercase(), entry.title, entry.dueMs, entry.visibility, dueMs = entry.dueMs, dueKind = entry.dueKind, nudgeMs = entry.nudgeMs, code = entry.code, altCodes = entry.altCodes)
            }
    }

    /** Unified voice execution of mark / working_on_it through the exact same EditWrites/PhoneEdits sink as text chat. */
    fun voiceMark(itemQuery: String, outcome: String, what: String = "", done: (String) -> Unit) {
        val norm = outcome.trim().lowercase()
        val c = resolveVoiceCandidate(itemQuery)
        if (c == null) return done("I could not find “$itemQuery” in memory. Say the item's full title or capture it first.")
        scope.launch {
            val res = if (norm == "working" || norm == "working_on_it") {
                val calls = listOf(tool(EditTools.WORKING, "id" to c.id, "note" to what.ifBlank { "working on it" }))
                val made = runLock.withLock { applyCalls(calls, listOf(c), "", Source.VOICE, currentWorkingSet()) }
                EditNowResult(made.wrote, made.lines.joinToString(" "))
            } else {
                val targetKind = if (what.trim().equals("reminder", ignoreCase = true)) "reminder" else "task"
                val calls = listOf(tool(EditTools.MARK, "id" to c.id, "outcome" to norm, "note" to "$norm by voice", "what" to targetKind))
                val made = runLock.withLock { applyCalls(calls, listOf(c), "", Source.VOICE, currentWorkingSet()) }
                EditNowResult(made.wrote, made.lines.joinToString(" "))
            }
            if (res.ok && norm == "done") recordActed(c.id, c.title)
            done(res.text)
        }
    }

    /** Unified voice reminder backed by :Want.next_nudge_at / PhoneChange + exact OS alarm delivery. */
    fun voiceRemind(text: String, atLocal: String, aboutQuery: String? = null, dueKind: String? = null, done: (String) -> Unit) {
        val clean = text.trim()
        if (clean.isEmpty()) return done("What should I remind you about?")
        val about = aboutQuery?.let(::resolveVoiceCandidate)
        val args = buildList {
            add("text" to clean)
            add("at" to atLocal.trim())
            if (about != null) add("about" to about.id)
            if (!dueKind.isNullOrBlank()) add("due_kind" to dueKind.trim().lowercase())
            else if (ReminderFollowUp.isReadyByText(clean)) add("due_kind" to "hard")
        }.toTypedArray()
        scope.launch {
            val made = runLock.withLock {
                applyCalls(listOf(tool(EditTools.REMIND, *args)), listOfNotNull(about), clean, Source.VOICE, currentWorkingSet())
            }
            done(made.lines.joinToString(" "))
        }
    }

    /** Unified voice deferral / postpone on :Want.next_nudge_at / PhoneChange. */
    fun voicePostpone(itemQuery: String, untilLocal: String, reason: String? = null, done: (String) -> Unit) {
        val c = resolveVoiceCandidate(itemQuery)
            ?: return done("I could not find “$itemQuery” to move. Which item did you mean?")
        scope.launch {
            val made = runLock.withLock {
                applyCalls(listOf(tool(EditTools.POSTPONE, "id" to c.id, "until" to untilLocal.trim(), "reason" to (reason?.trim().orEmpty().ifEmpty { "moved by voice" }))), listOf(c), "", Source.VOICE, currentWorkingSet())
            }
            done(made.lines.joinToString(" "))
        }
    }

    /** Unified voice cancel reminder on :Want / PhoneChange. */
    fun voiceCancelReminder(itemQuery: String, done: (String) -> Unit) {
        val c = resolveVoiceCandidate(itemQuery)
            ?: return done("I could not find “$itemQuery” to cancel its reminder.")
        scope.launch {
            val made = runLock.withLock {
                applyCalls(listOf(tool(EditTools.CANCEL_TALK, "id" to c.id)), listOf(c), "", Source.VOICE, currentWorkingSet())
            }
            done(made.lines.joinToString(" "))
        }
    }

    /** Context-filtered GTD Next Actions text for Live Voice. */
    fun nextActionsText(context: String?): String {
        val ctx = when (context?.trim()?.lowercase()?.removePrefix("@")) {
            "desk" -> GtdContext.DESK
            "home" -> GtdContext.HOME
            "calls", "call" -> GtdContext.CALLS
            "anywhere" -> GtdContext.ANYWHERE
            else -> GtdContext.ALL
        }
        val state = nowState(ctx)
        val picks = listOfNotNull(state.primary) + state.alternates
        if (picks.isEmpty()) return state.clearLine
        val header = if (ctx == GtdContext.ALL) "Top next actions:" else "Next actions for ${ctx.label}:"
        return header + " " + picks.joinToString("; ") { p -> p.title + (p.tip?.let { " ($it)" } ?: "") }
    }

    /** Reads or queues a GTD Waiting For item by voice. */
    fun voiceWaitingFor(addText: String?, person: String?, done: (String) -> Unit) {
        val text = addText?.trim().orEmpty()
        if (text.isEmpty()) {
            val wf = currentWorkingSet()?.waitingFor.orEmpty()
            return done(if (wf.isEmpty()) "Nothing is in Waiting For right now." else "Waiting for: " + wf.take(8).joinToString("; ") { w -> w.title + (w.person?.let { " (on $it)" } ?: "") })
        }
        val who = person?.trim()?.takeIf { it.isNotEmpty() }?.let { " (waiting on $it)" }.orEmpty()
        val msg = "Waiting for: $text$who"
        scope.launch {
            val id = capture(msg, Source.VOICE, idWhenQueued = true)
            changes.add(PhoneChange(SaidWords.newId(), now, ChangeKind.NOTE, ChangeTarget(null, "waiting_for", text.take(120)), mapOf(PhoneChange.TEXT to msg), msg, "voice"))
            addToTray(msg, Source.VOICE, "waiting for", listOf("queued for GTD waiting_for"), id)
            recomputeView()
            done("Added to Waiting For: $text$who.")
        }
    }

    /** Reads or queues a BuJo Future Log (Someday / Maybe) entry by voice. */
    fun voiceFutureLog(text: String?, done: (String) -> Unit) {
        val clean = text?.trim().orEmpty()
        if (clean.isEmpty()) {
            val items = futureLog()
            return done(if (items.isEmpty()) "Future log is empty." else "Future log: " + items.take(10).joinToString("; ") { it.title })
        }
        val msg = "Put in Future log (horizon 'future', no date): $clean"
        scope.launch {
            val id = capture(msg, Source.VOICE, idWhenQueued = true)
            addToTray(msg, Source.VOICE, "future log", listOf("parked without fake dates"), id)
            done("Parked in Future log: “${clean.take(80)}”.")
        }
    }

    /** Summarizes current anchor window and open prerequisites for Live Voice. */
    fun voiceReadiness(): String {
        val state = nowState()
        val p = state.anchors.prereq?.label?.let { " Open prerequisite: $it." }.orEmpty()
        val r = if (state.routines.openCount > 0) " ${state.routines.openCount} routine(s) left today." else ""
        return state.anchors.line + p + r
    }

    private fun resolvePlanningCandidate(query: String): Candidate? {
        val q = query.trim()
        if (q.isEmpty()) return null
        val vc = voiceCandidates()
        val ws = currentWorkingSet()
        val cat = projectedCatalogue().filter { !it.archived }
        val parsedCode = WantCode.parse(q)
        if (parsedCode != null) {
            fun matchesCode(code: String?, alts: List<String>) =
                code.equals(parsedCode, ignoreCase = true) || alts.any { it.equals(parsedCode, ignoreCase = true) }
            vc.firstOrNull { matchesCode(it.code, it.altCodes) }?.let { return it }
            ws?.deadlines.orEmpty().firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
                return Candidate(it.id, "deadline", it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null, nudgeMs = it.nextNudgeMs, code = it.code, altCodes = it.altCodes)
            }
            ws?.routines.orEmpty().firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
                return Candidate(it.id, "routine", it.title, null, it.visibility, code = it.code, altCodes = it.altCodes)
            }
            cat.firstOrNull { matchesCode(it.code, it.altCodes) }?.let {
                return Candidate(it.id, ParaTree.kindOf(it).lowercase(), it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = it.dueKind, nudgeMs = it.nudgeMs, code = it.code, altCodes = it.altCodes)
            }
        }
        vc.firstOrNull { it.id == q }?.let { return it }
        vc.firstOrNull { it.title.equals(q, ignoreCase = true) }?.let { return it }
        ws?.deadlines.orEmpty().firstOrNull { it.id == q }?.let { return Candidate(it.id, "deadline", it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null, nudgeMs = it.nextNudgeMs, code = it.code, altCodes = it.altCodes) }
        ws?.deadlines.orEmpty().firstOrNull { it.title.equals(q, ignoreCase = true) }?.let { return Candidate(it.id, "deadline", it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null, nudgeMs = it.nextNudgeMs, code = it.code, altCodes = it.altCodes) }
        cat.firstOrNull { it.id == q }?.let { return Candidate(it.id, ParaTree.kindOf(it).lowercase(), it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = it.dueKind, nudgeMs = it.nudgeMs, code = it.code, altCodes = it.altCodes) }
        cat.firstOrNull { it.title.equals(q, ignoreCase = true) }?.let { return Candidate(it.id, ParaTree.kindOf(it).lowercase(), it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = it.dueKind, nudgeMs = it.nudgeMs, code = it.code, altCodes = it.altCodes) }
        vc.firstOrNull { it.title.contains(q, ignoreCase = true) }?.let { return it }
        ws?.deadlines.orEmpty().firstOrNull { it.title.contains(q, ignoreCase = true) }?.let { return Candidate(it.id, "deadline", it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = if (it.hard) "hard" else if (it.dueMs != null) "soft" else null, nudgeMs = it.nextNudgeMs, code = it.code, altCodes = it.altCodes) }
        cat.firstOrNull { it.title.contains(q, ignoreCase = true) }?.let { return Candidate(it.id, ParaTree.kindOf(it).lowercase(), it.title, it.dueMs, it.visibility, dueMs = it.dueMs, dueKind = it.dueKind, nudgeMs = it.nudgeMs, code = it.code, altCodes = it.altCodes) }
        return null
    }

    /**
     * 42/2.2 Moves [itemQueryOrId] to [horizon] (`today | week | month | future`) and optional approximate time [band] (`morning | afternoon | evening | night`).
     * Uses `ChangeKind.REORG` (`op = "set_horizon"`) on Skill v19+ (`Contract.F_DAY_PLAN`), and downgrades gracefully on Skill v18 to `ChangeKind.NOTE` + `Capture` so `Overlay` still updates immediately.
     */
    suspend fun setHorizon(itemQueryOrId: String, horizon: String, band: String? = null, source: Source = Source.TEXT): EditNowResult = runLock.withLock {
        val toHorizon = horizon.trim().lowercase()
        if (toHorizon !in setOf("today", "week", "month", "future")) {
            return@withLock EditNowResult(false, "Horizon must be today, week, month, or future.")
        }
        val rawBand = band?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val parsedBand = if (rawBand != null) {
            LivingDay.TimeBand.parse(rawBand) ?: return@withLock EditNowResult(false, "Time band must be morning, afternoon, evening, or night.")
        } else null
        val effectiveBand = if (toHorizon == "future") null else parsedBand
        val candidate = resolvePlanningCandidate(itemQueryOrId)
            ?: return@withLock EditNowResult(false, "I could not find “$itemQueryOrId” in memory.")
        if (!wall && (!settings.neo4jConfigured || !settings.graphReady)) {
            return@withLock EditNowResult(false, "Your memory is not connected, so nothing was changed.")
        }
        val ws = currentWorkingSet()
        val catEntry = catalogueItems().firstOrNull { it.id == candidate.id }
        val dlEntry = ws?.deadlines.orEmpty().firstOrNull { it.id == candidate.id }
        val dayStartMs = dayStart()
        val isoDow = RoutineSchedule.Day.parse(jarvis.agent.clock.localDate(now))?.isoDow ?: 1
        val bandWindow = if (effectiveBand != null && dayStartMs != null) {
            LivingDay.band(
                effectiveBand,
                effectiveAnchors(),
                isoDow,
                settings.sleepHours.takeIf { it > 0 },
                settings.freeFromHour.takeIf { it > 0 },
            )
        } else null
        val bandStartMs = if (bandWindow != null && dayStartMs != null) dayStartMs + bandWindow.startMin * 60_000L else null
        val bandEndMs = if (bandWindow != null && dayStartMs != null) dayStartMs + bandWindow.endMin * 60_000L else null
        val atMs = when {
            bandStartMs == null || bandEndMs == null -> null
            bandEndMs <= now -> bandStartMs
            else -> maxOf(bandStartMs, now + 60_000L).coerceAtMost(bandEndMs)
        }
        val kindLabel = catEntry?.let { ParaTree.kindOf(it) } ?: candidate.kind.replaceFirstChar { it.uppercase() }
        val vis = catEntry?.visibility ?: dlEntry?.visibility ?: candidate.visibility
        val target = ChangeTarget(candidate.id, kindLabel, candidate.title, vis)
        val reorgTarget = ReorgRequest.Target(candidate.id, candidate.title, kindLabel)
        val preview = ReorgRequest.horizonPreview(
            reorgTarget,
            toHorizon,
            effectiveBand?.wire,
            atMs,
            bandEndMs,
            catalogueItems(),
            jarvis.agent.clock::describe,
        )
        val values = LinkedHashMap(preview.values).apply {
            put(PhoneChange.TEXT, candidate.title)
            (catEntry?.fit ?: dlEntry?.fit)?.takeIf { it.isNotBlank() }?.let { put("fit", it) }
            val crit = catEntry?.criticality ?: dlEntry?.criticality ?: 0
            if (crit > 0) put("crit", crit.toString())
            val hard = (catEntry?.dueKind == "hard") || (dlEntry?.hard == true)
            if (hard) put("hard", "true")
            (catEntry?.dueMs ?: dlEntry?.dueMs ?: candidate.whenMs)?.let { put("due_ms", it.toString()) }
        }
        val sourceLabel = when (source) {
            Source.VOICE -> "voice"
            Source.WAKE -> "wake"
            Source.NOTIFICATION -> "notification"
            Source.SYNC -> "sync"
            Source.TEXT -> "day_plan"
        }
        val changeId = "reorg:${SaidWords.newId()}"
        val why = "horizon -> $toHorizon" + (effectiveBand?.let { " (${it.wire})" } ?: "")

        if (!wall) {
            val sets = buildList {
                add("w.horizon = \$to")
                if (effectiveBand != null) add("w.time_anchor = \$band")
                if (atMs != null && atMs > now) {
                    add("w.next_nudge_at = datetime({epochMillis: \$atMs})")
                    if (bandEndMs != null) add("w.window_end = datetime({epochMillis: \$winEnd})")
                }
                add("w.updated_at = datetime({epochMillis: \$now})")
            }.joinToString(", ")
            val nudgeClause = if (atMs != null && atMs > now) {
                " CREATE (ne:Event {id: randomUUID(), type: 'nudge_planned', action: coalesce(w.nudge_action, 'check-in'), title: coalesce(\$band, \$to), due_at: datetime({epochMillis: \$atMs}), at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) CREATE (ne)-[:ABOUT]->(w)"
            } else ""
            val cypher = "MATCH (w:Want {id: \$id}) SET $sets CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) CREATE (ev)-[:ABOUT]->(w)$nudgeClause RETURN w.id AS id"
            val params = kotlinx.serialization.json.buildJsonObject {
                put("id", JsonPrimitive(candidate.id))
                put("to", JsonPrimitive(toHorizon))
                put("why", JsonPrimitive(why))
                effectiveBand?.let { put("band", JsonPrimitive(it.wire)) }
                if (atMs != null && atMs > now) {
                    put("atMs", JsonPrimitive(atMs))
                    bandEndMs?.let { put("winEnd", JsonPrimitive(it)) }
                }
                put("now", JsonPrimitive(now))
            }
            try {
                graph.run(cypher, params, write = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                queue.add(com.kbhatiya999.jarvis.core.memory.local.QueuedWrite("horizon:${candidate.id}", "horizon", cypher, params, now))
            }
            val synth = PhoneChange(changeId, now, ChangeKind.REORG, target, values, why, sourceLabel)
            patchWs { cur ->
                com.kbhatiya999.jarvis.core.memory.local.Overlay.apply(cur, listOf(synth), now, catalogueItems(), jarvis.agent.clock::localDate).view
            }
            patchCatalogue { cur ->
                com.kbhatiya999.jarvis.core.memory.local.Overlay.projectCatalogue(cur, listOf(synth), now)
            }
        } else if (Contract.supports(ws?.handshake, Contract.F_DAY_PLAN)) {
            changes.add(PhoneChange(changeId, now, ChangeKind.REORG, target, values, why, sourceLabel))
        } else {
            val captureSentence = preview.request
            val talk = com.kbhatiya999.jarvis.core.Talk(now).apply {
                where = sourceLabel
                proposals = listOf(preview.proposal)
                endTurn(now, captureSentence, "")
            }
            recordCapture(talk, ChangeKind.NOTE, sourceLabel, target, captureSentence, values)
            capture(captureSentence, source, idWhenQueued = true)
            val c = Inbox.of(talk, now)
            if (c != null) {
                if (settings.neo4jConfigured && settings.graphReady) captures.add(c)
                addToTray(captureSentence, source, why, listOf("horizon change for Gemini v18"), c.id)
            }
        }

        if (toHorizon == "future") {
            jarvis.agent.timedReminders.cancelForAbout(candidate.id)
        } else if (atMs != null && atMs > now) {
            jarvis.agent.timedReminders.armForStep("${candidate.title} (${effectiveBand?.wire ?: toHorizon})", atMs, "phone:$changeId", candidate.id)
        }
        recomputeView()
        planNextWake()
        schedulePhoneSend()
        val bandNote = effectiveBand?.let { " (${it.label})" } ?: ""
        return@withLock EditNowResult(true, "Moved “${candidate.title}” to $toHorizon$bandNote.")
    }

    /** 42/2.3 Voice wrapper for [setHorizon] called by `Tools.SET_HORIZON`. */
    fun voiceSetHorizon(itemQueryOrId: String, horizon: String, band: String? = null, done: (String) -> Unit) {
        scope.launch {
            val res = setHorizon(itemQueryOrId, horizon, band, Source.VOICE)
            done(res.text)
        }
    }

    /** 47/2.1 Runs the idempotent `<KIND>-<num>` backfill across all existing `:Want` nodes when Neo4j is ready; returns total items newly assigned. */
    suspend fun backfillWantCodes(): Int {
        if (!settings.neo4jConfigured || !settings.graphReady) return 0
        val tz = currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName()
        var total = 0
        val params = buildJsonObject { put("tz", JsonPrimitive(tz)) }
        for (q in WantCode.backfillQueries()) {
            val r = graph.run(q, params, write = true)
            val n = r.rows.firstOrNull()?.let { row -> r.fields.zip(row).toMap()["assigned"] as? JsonPrimitive }?.contentOrNull?.toIntOrNull() ?: 0
            total += n
        }
        return total
    }

    /**
     * 42/2.3 Reads `dayPlan()` free slots, resolved `LivingDay.bands(...)`, open today routines (plus matching hurdles/ways),
     * current `today` focus picks, `week` candidates, active Projects' `nextTask`, and stalled Projects (`openTasks == 0`).
     */
    fun planningCandidates(filter: String? = null): String {
        val f = filter?.trim()?.lowercase()?.ifEmpty { null } ?: "all"
        val ws = currentWorkingSet()
        val cat = catalogueItems().filter { !it.archived && (it.status == null || it.status == "active") }
        if (ws == null && cat.isEmpty()) return "Memory has not been read yet, so no planning candidates are cached."

        val plan = dayPlan()
        val bands = resolvedBands()
        val slots = todaySlots(ws)
        val openRoutines = slots.filter { it.open }
        val hurdles = ws?.hurdles.orEmpty()
        val todayPicks = ws?.deadlines.orEmpty().filter { it.horizon == "today" && !NowPicker.isStaleUndatedNudge(it, now) }
        val otherDeadlines = ws?.deadlines.orEmpty().filter { it.horizon != "today" && it.horizon != "future" && !NowPicker.isStaleUndatedNudge(it, now) }
        val todayIds = todayPicks.map { it.id }.toSet()

        val weekItems = cat.filter { it.horizon == "week" && "Goal" !in it.kinds && it.id !in todayIds }
            .sortedWith(
                compareByDescending<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> { it.criticality }
                    .thenByDescending { it.essential }
                    .thenBy { it.dueMs ?: Long.MAX_VALUE }
                    .thenBy { it.title.lowercase() },
            )
        val weekIds = weekItems.map { it.id }.toSet()
        val projectNextTasks = cat.filter { "Project" in it.kinds && it.status == "active" && !it.nextTask.isNullOrBlank() && it.id !in todayIds && it.id !in weekIds }
        val stalledProjects = cat.filter { "Project" in it.kinds && it.status == "active" && it.openTasks == 0 }

        val parts = ArrayList<String>()
        if (f == "all" || f == "today") {
            val bandsLine = "Bands: " + bands.joinToString(", ") { "${it.band.label} ${LivingDay.hhmm(it.startMin)}–${LivingDay.hhmm(it.endMin)}" }
            val freeLine = when {
                plan != null && plan.free.isNotEmpty() -> "Free slots: " + plan.free.joinToString(", ") { LivingDay.freeLine(it) }
                plan?.freeNote != null -> "Free slots: ${plan.freeNote}"
                else -> "Free slots: none open"
            }
            parts += "$bandsLine. $freeLine."
            if (openRoutines.isNotEmpty()) {
                val rText = openRoutines.take(6).joinToString("; ") { s ->
                    val ess = if (s.essential) " (essential)" else ""
                    val win = if (s.startMs != null && s.endMs != null) " ${hhmmOf(s.startMs)}–${hhmmOf(s.endMs)}" else ""
                    val h = hurdles.firstOrNull { it.matches(s.routineId, s.title) }?.let { hurdle ->
                        val way = hurdle.ways.firstOrNull()?.takeIf { it.isNotBlank() }?.let { "; way: $it" } ?: ""
                        " [hurdle: ${hurdle.title}$way]"
                    }.orEmpty()
                    "${s.title}$ess$win$h"
                }
                parts += "Open today routines: $rText."
            }
            if (todayPicks.isNotEmpty()) {
                val tText = todayPicks.take(6).joinToString("; ") { d ->
                    val meta = listOfNotNull(d.timeAnchor?.let { "band $it" }, d.fit?.let { "@$it" }).joinToString(", ")
                    val h = hurdles.firstOrNull { it.matches(d.id, d.title) }?.let { hurdle ->
                        val way = hurdle.ways.firstOrNull()?.takeIf { it.isNotBlank() }?.let { "; way: $it" } ?: ""
                        " [hurdle: ${hurdle.title}$way]"
                    }.orEmpty()
                    "${d.title} (id ${d.id}${if (meta.isNotEmpty()) ", $meta" else ""})$h"
                }
                parts += "Today focus picks: $tText."
            }
            if (otherDeadlines.isNotEmpty()) {
                val dText = otherDeadlines.take(4).joinToString("; ") { d ->
                    val due = d.dueMs?.let { ", due ${jarvis.agent.clock.describe(it)}" }.orEmpty()
                    "${d.title} (id ${d.id}$due)"
                }
                parts += "Due soon: $dText."
            }
        }
        if (f == "all" || f == "week") {
            if (weekItems.isNotEmpty()) {
                val wText = weekItems.take(8).joinToString("; ") { e ->
                    val meta = listOfNotNull(e.fit?.let { "@$it" }, e.nextTask?.let { "next: $it" }).joinToString(", ")
                    "${e.title} (id ${e.id}${if (meta.isNotEmpty()) ", $meta" else ""})"
                }
                parts += "Week candidates: $wText."
            }
            if (projectNextTasks.isNotEmpty()) {
                val pText = projectNextTasks.take(6).joinToString("; ") { p -> "${p.title} (id ${p.id}, next task: ${p.nextTask})" }
                parts += "Active projects' next tasks: $pText."
            }
        }
        if (f == "all" || f == "stalled") {
            if (stalledProjects.isNotEmpty()) {
                val sText = stalledProjects.take(8).joinToString("; ") { p -> "${p.title} (id ${p.id}, 0 open tasks)" }
                parts += "Stalled projects: $sText."
            } else if (f == "stalled") {
                parts += "No stalled projects."
            }
        }
        return parts.joinToString(" ").ifBlank { "No planning candidates found." }
    }

    /** 42/3.2 + 56/1.2 Active Projects with zero active/waiting Task or Routine next actions from cached Catalogue. */
    fun stalledProjects(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = projectedCatalogue()
        .filter { !it.archived && it.status == "active" && "Project" in it.kinds && (it.nextActions ?: it.openTasks) == 0 }
        .sortedWith(compareByDescending<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> { it.criticality }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })

    /** 56/1.2 Non-archived items flagged with `audit_mark` in Neo4j for calm visibility on Review & Item Detail. */
    fun auditMarkedItems(privateAllowed: Boolean = true): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = projectedCatalogue()
        .filter { !it.archived && !it.auditMark.isNullOrBlank() && (privateAllowed || it.visibility == "normal") }
        .sortedBy { it.title.lowercase() }

    /** 42/3.1 Active `week`-horizon Tasks/Projects not already scheduled as `today`. */
    fun weekPlanCandidates(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> {
        val todayIds = currentWorkingSet()?.deadlines.orEmpty().filter { it.horizon == "today" }.map { it.id }.toSet()
        return projectedCatalogue()
            .filter { !it.archived && (it.status == null || it.status == "active") && it.horizon == "week" && "Goal" !in it.kinds && it.id !in todayIds }
            .sortedWith(compareByDescending<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> { it.criticality }.thenByDescending { it.essential }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
    }

    /** 42/3.1 Active Projects whose `nextTask` is ready to pick for Today. */
    fun projectNextTaskCandidates(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> {
        val todayIds = currentWorkingSet()?.deadlines.orEmpty().filter { it.horizon == "today" }.map { it.id }.toSet()
        val weekIds = weekPlanCandidates().map { it.id }.toSet()
        return projectedCatalogue()
            .filter { !it.archived && "Project" in it.kinds && it.status == "active" && !it.nextTask.isNullOrBlank() && it.id !in todayIds && it.id !in weekIds }
            .sortedWith(compareByDescending<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> { it.criticality }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
    }

    /** 42/3.1 + 42/3.2 Plain Lookahead warning rows over [days] (overload, squeeze, conflict, idle — no point bars). */
    fun lookaheadWarnings(days: Int = 14): List<Pair<RoutineSchedule.Day, Lookahead.Flag>> =
        lookaheadPlan(days)?.flags.orEmpty()

    /** 42/3.2 Anytime Weekly Review queueing (outside Sunday evening too), bundling steps, warnings, and stalled projects for Gemini. */
    fun startPlanWeek(done: (String) -> Unit = {}) {
        val due = reviewsVisible().firstOrNull { it.kind == Reviews.Kind.WEEK }
        if (due != null) { startReview(due, done); return }
        val recordable = Contract.supports(currentWorkingSet()?.handshake, Contract.F_REVIEWS)
        val synthetic = Reviews.Due(
            key = "week:manual:${jarvis.agent.clock.localDate(now)}",
            kind = Reviews.Kind.WEEK,
            title = "Plan the week",
            why = "Weekly review & week planning",
        )
        askGeminiNowAsync(Reviews.request(synthetic, reviewPack(synthetic), recordable), null, open = false, done = done)
    }

    /**
     * 42/3.4 + 56/1.2 1-tap Gemini planning/audit bridge from `"day-plan"` (`mode = "day"`) or `"review"` (`mode = "week"` | `"audit"`):
     * flushes pending `PhoneChange`s / `Capture`s, appends a concise live prompt bundle, and launches Gemini directly in foreground.
     */
    suspend fun handOffPlan(mode: String, target: GeminiTarget = GeminiTarget.DEFAULT): String {
        val normalized = when (mode.trim().lowercase()) {
            "week" -> "week"
            "audit" -> "audit"
            else -> "day"
        }
        if (handOffHost == null) return "This device cannot open Gemini."
        val summary = buildString {
            when (normalized) {
                "day" -> {
                    append("Help me plan my day (${jarvis.agent.clock.localDate(now)}). ")
                    val bands = resolvedBands().joinToString(", ") { "${it.band.label} ${LivingDay.hhmm(it.startMin)}-${LivingDay.hhmm(it.endMin)}" }
                    append("Time bands: $bands. ")
                    append(planningCandidates("all"))
                }
                "audit" -> {
                    val marked = auditMarkedItems()
                    val stalled = stalledProjects()
                    val health = paraTree().health
                    val pacer = settings.attentionPacer()
                    val neglect = settings.neglect()
                    val slipped = buildList {
                        pacer.records.filter { it.consecutiveIgnores >= CoachingModes.RESCUE_IGNORE_THRESHOLD }.forEach { rec ->
                            val id = rec.key.substringBefore(':').substringBefore('|')
                            if (id.isNotBlank()) add(id)
                        }
                        neglect.entries.filter { maxOf(it.count, it.postponed) >= CoachingModes.RESCUE_IGNORE_THRESHOLD && it.visibility == "normal" }.forEach {
                            add(if (it.title.isNotBlank()) "${it.title} (${it.id})" else it.id)
                        }
                        stalled.take(4).forEach { add("${it.title} (${it.id})") }
                    }.distinct()
                    append(
                        GeminiPromptComposer.composeGraphAudit(
                            markedCount = marked.size,
                            activeProjects = health.activeProjects,
                            projectCap = ParaHealth.ACTIVE_PROJECT_CAP,
                            stalledCount = stalled.size,
                            unhomedCount = health.noHome.size,
                            twoHomesCount = health.twoHomes.size,
                            slippedItems = slipped,
                            nowLocal = jarvis.agent.clock.nowForPrompt(),
                        ),
                    )
                }
                else -> {
                    append("Help me plan my week (${jarvis.agent.clock.localDate(now)}): ")
                    val steps = weeklyReviewSteps().joinToString("; ") { "${it.title}: ${it.summary}" }
                    append("Review snapshot: $steps. ")
                    val warnings = lookaheadWarnings(14).take(6).joinToString("; ") { "${dayName(it.first)}: ${it.second.text}" }
                    if (warnings.isNotEmpty()) append("Warnings: $warnings. ")
                    val stalled = stalledProjects().take(6).joinToString(", ") { it.title }
                    if (stalled.isNotEmpty()) append("Stalled projects (0 open tasks): $stalled. ")
                    reviewsVisible().firstOrNull { it.kind == Reviews.Kind.WEEK }?.let { due ->
                        settings.markReviewHandled(due.key, now)
                    }
                }
            }
        }
        queueOnce(summary, if (normalized == "audit") "audit: full PARA + GTD graph audit & WOOP seeds" else "plan: $normalized planning session")
        return if (normalized == "audit") handOffBacklog(target, interactive = true, autoReturn = true) else handOffBacklog(target, interactive = true)
    }

    private fun result(text: String) = JsonObject(mapOf("result" to JsonPrimitive(text)))
    private fun error(text: String) = JsonObject(mapOf("error" to JsonPrimitive(text)))

    // ---- signing in to Aura (the screen opens the browser; the redirect comes back through finishSignIn)

    /** Probes [rawUrl] non-destructively (OAuth discovery, plus live graph check when already signed in on that exact URL). */
    suspend fun verifyMcpNow(rawUrl: String, oauthClient: McpOAuth = oauth): Pair<String?, String?> {
        val normalized = McpOAuth.normalize(rawUrl)
        if (normalized.isEmpty()) return null to "Enter an MCP address first."
        if (!normalized.startsWith("https://") && !normalized.startsWith("http://")) {
            return null to "Enter a full https:// MCP address (for example https://xxxx.mcp-instances.neo4j.io)."
        }
        val parsed = try { io.ktor.http.Url(normalized) } catch (_: Exception) { null }
        if (parsed == null || parsed.host.isBlank()) {
            return null to "Enter a full https:// MCP address (for example https://xxxx.mcp-instances.neo4j.io)."
        }
        val server = try {
            oauthClient.discover(normalized)
        } catch (e: CancellationException) {
            throw e
        } catch (e: OAuthException) {
            return null to (e.message ?: "MCP verification failed.")
        } catch (e: Exception) {
            return null to (e.message ?: e::class.simpleName)
        }
        val matchesSaved = normalized == McpOAuth.normalize(settings.mcpUrl)
        if (matchesSaved && settings.connectionMode == ConnectionMode.OAUTH && settings.oauthSignedIn) {
            return try {
                val state = MemorySchema.state(rawGraph)
                settings.graphConnected = true
                settings.graphReady = state.ready
                settings.graphLayout = state.layout.name
                val statusText = when {
                    state.ready -> "ready (${state.nodes} nodes)"
                    state.foreign -> "another layout (${state.nodes} nodes)"
                    else -> "empty — tap Set up memory"
                }
                "MCP & database verified: $statusText." to null
            } catch (e: CancellationException) {
                throw e
            } catch (e: GraphException) {
                if (e.signedOut) {
                    noteGraphError(e)
                    null to "MCP reachable & OAuth ready (${server.issuer}), but your sign-in expired — tap Sign in."
                } else {
                    null to "MCP reachable & OAuth ready, but database check failed: ${e.message ?: e::class.simpleName}"
                }
            } catch (e: Exception) {
                null to "MCP reachable & OAuth ready, but database check failed: ${e.message ?: e::class.simpleName}"
            }
        }
        return "MCP verified: reachable and Aura OAuth ready (${server.issuer})." to null
    }

    /** Non-destructive MCP endpoint check; [done] receives `(okMessage, errorMessage)` on the caller's scope. */
    fun verifyMcp(rawUrl: String, done: (ok: String?, error: String?) -> Unit) {
        jarvis.scope.launch {
            val (ok, err) = verifyMcpNow(rawUrl)
            done(ok, err)
        }
    }

    /** Finds out how to sign in at the MCP address and returns the page to open in a browser, or an error to show. */
    fun startSignIn(done: (url: String?, error: String?) -> Unit) {
        val address = settings.mcpUrl
        if (address.isBlank()) return done(null, "Enter the MCP address first.")
        jarvis.scope.launch {
            try {
                done(oauth.beginSignIn(address, loginHint = settings.webEmail()), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: OAuthException) {
                done(null, e.message)
            } catch (e: Exception) {
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** The browser came back to the app with [callbackUrl]. [done] gets an error to show, or null when signed in. */
    fun finishSignIn(callbackUrl: String, done: (String?) -> Unit) {
        jarvis.scope.launch {
            try {
                oauth.completeSignIn(callbackUrl)
                settings.oauthSignedIn = true
                // 11/4.1: a sign-in is only useful once the database answers, so look now: setup counts the step as done only when the database was reached.
                checkGraph { _, problem -> done(problem?.let { "Signed in, but the database did not answer: $it" }) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OAuthException) {
                done(e.message)
            } catch (e: Exception) {
                done(e.message ?: e::class.simpleName)
            }
        }
    }

    fun signOut() {
        oauth.signOut()
        settings.oauthSignedIn = false
    }

    /** A graph error that says the sign-in is gone: remember it, so the screens stop claiming to be connected. */
    private fun noteGraphError(e: GraphException) {
        if (e.signedOut) settings.oauthSignedIn = false
    }

    // ---- the Gemini test of setup

    /**
     * Sends Gemini a message that carries a word of its own, through the same copy-and-open the hand-off cards use. If the skill and the connector
     * work, Gemini files the message in this database, and [checkGeminiTest] finds it. Returns false when this device cannot open Gemini.
     */
    fun startGeminiTest(): Boolean {
        val host = handOffHost ?: return false
        val token = "setup-" + (1000..9999).random()
        settings.geminiTestToken = token
        settings.geminiTestAt = now
        val prompt = HandOff.prompt("This is a Jarvis setup test ($token). Please just record that it arrived.", jarvis.agent.clock.nowForPrompt(), Source.TEXT, "setup test")
        host.handOff(prompt, interactive = true)
        return true
    }

    /** True: Gemini wrote to this database (setup is proven). False: nothing yet. null (with a message): could not look. */
    suspend fun checkGeminiTest(): Pair<Boolean?, String?> {
        val token = settings.geminiTestToken ?: return null to "No test is waiting. Start it first."
        return try {
            val r = graph.run(
                "MATCH (e:Event) WHERE e.title CONTAINS \$t OR e.text CONTAINS \$t RETURN count(e) AS c",
                buildJsonObject { put("t", token) },
            )
            if (((r.first("c") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0) > 0) {
                settings.geminiTested = true
                settings.connectorAdded = true
                settings.skillAdded = true
                settings.geminiTestToken = null
                jarvis.chats.note(Message.ROUTE, "Gemini wrote to your memory: the connector and the skill work")
                true to null
            } else {
                false to null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is GraphException) noteGraphError(e)
            null to (e.message ?: e::class.simpleName)
        }
    }

    fun checkGeminiTestAsync(done: (Boolean?, String?) -> Unit) {
        jarvis.scope.launch { val (ok, error) = checkGeminiTest(); done(ok, error) }
    }

    // ---- export

    /** Reads the whole graph into a file's text (read-only). [done] gets the result, or an error to show. */
    fun exportAsync(includePrivate: Boolean, progress: (String) -> Unit, done: (ExportResult?, String?) -> Unit) {
        jarvis.scope.launch {
            try {
                done(MemoryExport.run(rawGraph, includePrivate, jarvis.agent.clock.nowForPrompt(), progress = progress), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    // ---- backup and erase: replacing a database that holds the earlier memory (docs/v3/03-android-thin-client.md)

    class BackupResult(val export: ExportResult, val outcome: BackupCheck.Outcome) {
        /** A complete copy of the database that was read back and matched: the only kind the erase accepts. */
        val trusted get() = outcome.ok && export.complete && export.includesPrivate && export.includesSystem
    }

    /** Reads the whole database (private items and the skill's own nodes included) into a file's text and checks it against the database. Reads only. */
    fun backupAsync(progress: (String) -> Unit, done: (BackupResult?, String?) -> Unit) {
        jarvis.scope.launch {
            try {
                val export = MemoryExport.run(rawGraph, includePrivate = true, exportedAt = jarvis.agent.clock.nowForPrompt(), progress = progress, includeSystem = true)
                progress("Checking the copy against the database")
                done(BackupResult(export, BackupCheck.verify(rawGraph, export.json)), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** The file was saved (and read back from disk): remember what it holds, so the erase can compare. */
    fun recordBackup(r: BackupResult, fileName: String) {
        if (r.trusted) settings.recordBackup(r.export.nodes.toLong(), r.export.relationships.toLong(), complete = true, file = fileName)
    }

    /** Empties this database after every gate of [MemoryErase] holds. The only deletion in the app. */
    fun eraseAsync(typed: String, progress: (String) -> Unit, done: (MemoryErase.Outcome) -> Unit) {
        jarvis.scope.launch {
            done(try {
                val gates = MemoryErase.Gates(settings.backupNodes, settings.backupRelationships, settings.backupComplete)
                val outcome = MemoryErase.run(rawGraph, gates, typed, progress)
                if (outcome.ok) {
                    settings.graphLayout = MemorySchema.Layout.EMPTY.name
                    settings.graphReady = false
                    settings.convertDone = false
                    jarvis.chats.note(Message.ROUTE, "The database was emptied after a verified backup. Next: set up memory, then convert the backup.")
                }
                outcome
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                MemoryErase.Outcome(false, e.message ?: e::class.simpleName ?: "error")
            })
        }
    }

    /** The checks that nothing was lost in the conversion (reads only). */
    fun conversionChecksAsync(done: (List<ConversionChecks.Result>?, String?) -> Unit) {
        jarvis.scope.launch {
            try {
                done(ConversionChecks.run(rawGraph), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** Puts back any old date or number that no longer appears on what its item became (mechanical; see [ConversionChecks.restoreCarried]). Returns how many. */
    fun restoreCarriedAsync(done: (Int?, String?) -> Unit) {
        jarvis.scope.launch {
            try {
                done(ConversionChecks.restoreCarried(rawGraph), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** Removes the staged copy of the earlier memory, when [MemoryConvert.retireStaging] finds nothing would be lost. */
    fun retireStagingAsync(done: (RetireOutcome) -> Unit) {
        jarvis.scope.launch {
            done(try {
                MemoryConvert.retireStaging(rawGraph)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                RetireOutcome(false, e.message ?: e::class.simpleName ?: "error")
            })
        }
    }

    // ---- convert: the earlier memory, copied whole and drafted in the new layout (docs/v3/03-android-thin-client.md, "Converting the earlier memory")

    /** "2026-11-29T09:00Z": when the conversion ran, for the datetimes it stamps (the Archive moves, the Areas, the conversion's own Event). */
    private fun convertStamp(): String {
        val now = jarvis.agent.clock.now()
        return UtcClock { now }.describe(now).removeSuffix(" UTC").replace(' ', 'T') + "Z"
    }

    /** Reads an export file's text and works out what a conversion would do. Nothing is sent to any database. Returns the plan, or why not. */
    fun planConvert(text: String): Pair<ConvertPlan?, String?> = try {
        MemoryConvert.plan(text, convertStamp()) to null
    } catch (e: ConvertException) {
        null to e.message
    }

    /** Can the connected database take the conversion now? */
    fun convertReadinessAsync(done: (ConvertReadiness?, String?) -> Unit) {
        jarvis.scope.launch {
            try {
                done(MemoryConvert.readiness(rawGraph), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** Where the conversion stands, from the database (right after a restart, an update or a cut-short run too). Remembered in the settings. */
    fun convertStatusAsync(done: (ConvertStatus?, String?) -> Unit) {
        jarvis.scope.launch {
            try {
                val status = MemoryConvert.status(rawGraph)
                settings.convertStage = status.stage.name
                // "Done" means the whole conversion: copied, formed by Gemini, checked and the copy removed. Not just the app's part.
                settings.convertDone = status.stage == ConvertStage.DONE
                done(status, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** How many drafted items still carry a question, by what is asked (the `convert_review` code). Reads only. */
    fun convertMarksAsync(done: (Map<String, Int>?, String?) -> Unit) {
        jarvis.scope.launch {
            try {
                val r = graph.run("MATCH (n) WHERE n.convert_review IS NOT NULL RETURN n.convert_review AS why, count(*) AS c ORDER BY c DESC")
                val why = r.strings("why"); val counts = r.strings("c")
                done(why.zip(counts).associate { (w, c) -> w to (c.toIntOrNull() ?: 0) }, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    /** Writes [plan] to the connected database. The setup step is marked done only when every write landed and every integrity check passed. */
    fun runConvertAsync(plan: ConvertPlan, progress: (String) -> Unit, done: (ConvertReport?, String?) -> Unit) {
        jarvis.scope.launch {
            try {
                val report = MemoryConvert.run(rawGraph, plan, convertStamp(), progress)
                if (report.ok) {
                    settings.convertStage = ConvertStage.FORMING.name
                    jarvis.chats.note(Message.ROUTE, 
                        "Your earlier memory was copied whole and drafted (${plan.totalNodes} items). ${plan.flagged.values.sum()} drafts are left for Gemini to form: open the convert page for the steps.",
                    )
                }
                done(report, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    // ---- what the settings screen calls (each answers on the main thread)

    fun checkGraph(done: (MemorySchema.State?, String?) -> Unit) {
        jarvis.scope.launch {
            try {
                val state = try {
                    MemorySchema.state(rawGraph)
                } catch (e: GraphException) {
                    val user = settings.neo4jUser.trim()
                    val canTryUserDb = settings.connectionMode == ConnectionMode.PASSWORD &&
                        settings.neo4jDatabase == "neo4j" &&
                        user.isNotBlank() &&
                        user != "neo4j" &&
                        (e.message?.contains("Database does not exist", ignoreCase = true) == true || e.message?.contains("HTTP 404") == true)
                    if (!canTryUserDb) throw e
                    settings.neo4jDatabase = user
                    try {
                        MemorySchema.state(rawGraph)
                    } catch (retryError: Exception) {
                        settings.neo4jDatabase = "neo4j"
                        throw retryError
                    }
                }
                settings.graphConnected = true
                settings.graphReady = state.ready
                settings.graphLayout = state.layout.name
                if (state.layout == MemorySchema.Layout.JARVIS) {
                    upgradeSchema()
                    if (state.ready) jarvis.scope.launch {
                        refreshWorkingSet()
                        refreshCatalogueIfStale()
                    }
                }
                done(state, null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException) noteGraphError(e)
                done(null, e.message ?: e::class.simpleName)
            }
        }
    }

    fun setUpGraph(done: (String) -> Unit) {
        jarvis.scope.launch { done(setUpGraphNow()) }
    }

    /** Sets the database up for the new layout, or says why not. Never in a database that already holds something else. */
    suspend fun setUpGraphNow(): String = try {
        // That would put the new layout next to the earlier memory.
        val before = MemorySchema.state(rawGraph)
        if (before.foreign) {
            settings.graphLayout = before.layout.name
            "Setup refused: this database already holds ${before.nodes} nodes in another layout. Nothing was changed."
        } else {
            val n = MemorySchema.apply(rawGraph)
            settings.graphConnected = true
            settings.graphReady = true
            settings.graphLayout = MemorySchema.Layout.JARVIS.name
            settings.schemaVersion = MemorySchema.VERSION
            jarvis.scope.launch {
                refreshWorkingSet()
                refreshCatalogueIfStale()
            }
            "Memory is set up ($n statements ran)."
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (e is GraphException) noteGraphError(e)
        "Setup stopped: ${e.message ?: e::class.simpleName}"
    }

    // ---- the key test

    /**
     * The models the key test calls: those ticked for light or heavy requests with this provider and the person's own names (the models in use), or, with [everyFree],
     * every free model in the lists as well. Paid ones only when ticked, so a test never spends money unasked. With nothing ticked for the provider, its suggested models.
     */
    fun modelsToTest(p: Provider, everyFree: Boolean = false): List<String> {
        val used = settings.inUse(p).ifEmpty { ModelCatalog.defaults.filter { it.provider == p && it.roles.any { r -> r == Role.LIGHT || r == Role.HEAVY } }.map { it.id } }
        val free = if (everyFree) ModelCatalog.defaults.filter { it.provider == p && it.tier == Tier.FREE }.map { it.id } else emptyList()
        // 20/5.1 every catalogue model of the provider is checked too, so the router knows what this account can really call
        val catalogue = FreeTiers.of(p).map { it.id }
        return (ModelCatalog.listed(settings.customModels).filter { it.provider == p && (it.id in used || it.id in free || it.id in catalogue) }.map { it.id } + catalogue).distinct()
    }

    /**
     * Tests key [keyId] of [p] against every model of [modelsToTest]: a real request with a tool call per model ([KeyPing]). The key's list of models is read first: a rejected
     * key fails every model the same way, so that is said once and no request is spent. Results are kept (per model) and the key's status is set from them. [progress] says
     * which model is being asked; [done] runs at the end. The key is the one under test, not the one in use.
     */
    fun testKeyAsync(p: Provider, keyId: String, everyFree: Boolean = false, progress: (String) -> Unit = {}, done: () -> Unit = {}) {
        jarvis.scope.launch {
            try {
                testKey(p, keyId, everyFree, progress = progress)
            } finally {
                done()
            }
        }
    }

    /**
     * The models of [p] a test may spend requests on. A free OpenRouter model costs two of the account's day (50 without credit): a test the person asked for checks the first
     * [FREE_TEST_MODELS] of them in the order they would be tried (all of them with [everyFree]), the rest are found out by use; a background test leaves them alone.
     */
    private fun testable(p: Provider, models: List<String>, everyFree: Boolean, background: Boolean): List<String> {
        val (limited, others) = models.partition { ModelCatalog.isFreeLimited(ModelRef(p, it)) }
        if (limited.isEmpty() || (everyFree && !background)) return if (background) others else models
        if (background) return others
        val order = TaskClass.entries.flatMap { settings.ranked(it, now) }.map { it.ref.id }.distinct()
        val keep = limited.sortedBy { order.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }.take(FREE_TEST_MODELS).toSet()
        return models.filter { it in others || it in keep }
    }

    /** The test itself, for [testKeyAsync] and for tests. [background]: not asked for by the person (it spends no free requests). Never throws except for cancellation. */
    suspend fun testKey(p: Provider, keyId: String, everyFree: Boolean = false, background: Boolean = false, progress: (String) -> Unit = {}) {
        try {
            val secret = settings.keyValue(p, keyId)
            if (secret == null) {
                settings.setPingResults(p, keyId, emptyList()); settings.noteKeyHealth(p, keyId, false, "no key saved")
                return
            }
            val models = testable(p, modelsToTest(p, everyFree), everyFree, background)
            // Nothing a background test may spend requests on: what was learned before stays.
            if (background && models.isEmpty()) return
            // 25/6.7 the key under test, not the one in use: the library makes the client (a fake stands in for it in tests)
            val client = freeTiers.llm.clientFor(p, secret)
            progress("Reading the models this key can see…")
            val listing = freeTiers.llm.listModels(p, secret)
            val listed = listing?.exceptionOrNull() as? LlmException
            val inList = listing?.getOrNull()?.toSet()
            val results = ArrayList<PingResult>()
            if (listed?.keyRejected == true) {
                models.forEach { results += PingResult(it, false, PingKind.KEY, listed.brief, 0, now) }
            } else {
                // 20/5.1 the models are tested by KeyPing.keyTest: a model the provider does not list is marked gone for this account
                results += KeyPing.keyTest(client, p, models, inList, { now }, progress) { settings.setPingResults(p, keyId, it) }
            }
            settings.setPingResults(p, keyId, results)
            // 20/3.3 + 20/3.4 what the test's refusals said: limits go to the ledger (tighter only), the organisation to the key's group
            results.forEach { r ->
                r.org?.let { settings.noteKeyOrg(p, keyId, it) }
                if (r.limits.isNotEmpty()) freeTiers.ledger.learn(Account(p, settings.keyGroup(p, keyId)), ModelRef(p, r.model), r.limits)
            }
            // The account's free allowance may have been found used up by the test itself.
            results.firstNotNullOfOrNull { r -> r.daily?.takeIf { ModelCatalog.isFreeLimited(ModelRef(p, r.model)) } }?.let { settings.noteFreeLimit(now, it) }
            // What each model did in the test joins what was seen of it in real requests.
            results.forEach { settings.noteModelOutcome(ModelRef(p, it.model), ModelOutcome(it.at, it.ok, it.kind, it.ms, test = true)) }
            KeyPing.summary(results)?.let { settings.noteKeyHealth(p, keyId, it.ok, it.note, it.partial) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "key test failed", e)
            settings.noteKeyHealth(p, keyId, false, "the test could not run: ${e.message ?: e::class.simpleName}")
        } finally {
            progress("")
        }
    }

    /**
     * A key was saved or replaced: what was seen of that provider's models under the old one no longer holds, so it is cleared, and the new key is tested at once (the
     * ranking then has something to go on). Returns at once; the test runs in the background.
     */
    fun keySaved(p: Provider) {
        val id = settings.activeKey(p)?.id ?: return
        forgetWhatWasSeen(p)
        testKeyAsync(p, id)
    }

    /** What was seen of [p]'s models, and (OpenRouter) its free allowance's hold, belonged to the old key: a new key may be another account, or one that has since added credit. */
    internal fun forgetWhatWasSeen(p: Provider) {
        ModelCatalog.listed(settings.customModels).filter { it.provider == p }.forEach { settings.clearModelStats(it.ref) }
        if (p == Provider.OPENROUTER) { settings.clearFreeLimit(); settings.clearFreeUse() }
    }

    /** Tests the key in use of every provider that has one: the nightly test, and "Test all keys". Never throws except for cancellation. */
    suspend fun testAllKeys(background: Boolean = false, progress: (String) -> Unit = {}) {
        for (p in Provider.entries) {
            val id = settings.activeKey(p)?.id ?: continue
            if (settings.key(p) == null) continue
            testKey(p, id, progress = progress, background = background)
        }
    }

    /**
     * Models that rested after a failure and whose rest is over get one test, so a model that recovered returns to the ranking by itself and one that did not rests
     * longer. Cheap when nothing rests (no call). Run at app open and every quarter hour.
     */
    suspend fun retestResting() {
        val due = TaskClass.entries.flatMap { settings.chosen(it) }.distinct().filter { m ->
            val st = settings.modelStats(m)
            // (A free OpenRouter model's rest ends by use: a test would spend two of the day's few requests.)
            st.restUntil in 1..now && settings.keyUsable(m.provider) && !ModelCatalog.isFreeLimited(m)
        }
        for (m in due) testModel(m)
    }

    /** One test of one model with its provider's key in use: a tool call and its answer. What it did joins the model's record. Never throws except for cancellation. */
    suspend fun testModel(m: ModelRef) {
        val secret = settings.key(m.provider) ?: return
        val client = freeTiers.llm.clientFor(m.provider, secret)
        val r = KeyPing.model(client, m, { now })
        settings.noteModelOutcome(m, ModelOutcome(r.at, r.ok, r.kind, r.ms, test = true))
    }

    /**
     * A database set up by an earlier version gets what later versions add (new indexes only, idempotent). A refusal (some connections may not take
     * index statements) is logged once and changes nothing else: nothing the skill does depends on the new indexes being there.
     */
    private suspend fun upgradeSchema() {
        if (settings.schemaVersion >= MemorySchema.VERSION) return
        try {
            val n = MemorySchema.upgrade(rawGraph, settings.schemaVersion)
            settings.schemaVersion = MemorySchema.VERSION
            if (n > 0) JarvisLog.i("Memory", "schema brought to version ${MemorySchema.VERSION} ($n statements)")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "schema upgrade refused: ${e.message}")
        }
    }

    // ---- 47/3.1 & 47/3.2 Item Detail Inspector, History Timeline & Everyday GTD Controls

    /** Builds a live view of one item (from projected Catalogue + WorkingSet overlay) for [ItemDetailScreen]. */
    fun itemDetail(id: String): ItemDetail? {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return null
        val ws = currentWorkingSet()
        val catList = projectedCatalogue()
        val cat = catList.firstOrNull { it.id == cleanId }
        val dl = ws?.deadlines.orEmpty().firstOrNull { it.id == cleanId }
        val rt = ws?.routines.orEmpty().firstOrNull { it.id == cleanId }
        val ap = ws?.appointments.orEmpty().firstOrNull { it.id == cleanId }
        val wf = ws?.waitingFor.orEmpty().firstOrNull { it.id == cleanId }
        val step = ws?.intentions.orEmpty().firstOrNull { it.aboutId == cleanId }
        val pendingRemind = changes.all().firstOrNull {
            !it.settled && it.kind == ChangeKind.REMIND && "${ChangeTarget.PHONE_PREFIX}${it.id}" == cleanId
        }
        if (cat == null && dl == null && rt == null && ap == null && wf == null && step == null && pendingRemind == null) {
            return null
        }
        val kind = cat?.let { ParaTree.kindOf(it) }
            ?: when {
                ap != null -> "Appointment"
                rt != null -> "Routine"
                else -> pendingRemind?.target?.kind?.takeIf { it.isNotBlank() } ?: "Task"
            }
        val title = cat?.title
            ?: dl?.title
            ?: rt?.title
            ?: ap?.title
            ?: wf?.title
            ?: step?.about
            ?: pendingRemind?.values?.get(PhoneChange.TEXT)?.takeIf { it.isNotBlank() }
            ?: pendingRemind?.target?.title
            ?: cleanId
        val code = cat?.code ?: dl?.code ?: rt?.code ?: ap?.code ?: wf?.code ?: step?.code
        val altCodes = (cat?.altCodes.orEmpty() + dl?.altCodes.orEmpty() + step?.altCodes.orEmpty()).distinct()
        val pendingSync = cleanId.startsWith(ChangeTarget.PHONE_PREFIX) ||
            changes.all().any {
                !it.settled && !it.bookkeeping && it.kind != ChangeKind.WITHDRAW &&
                    (it.target.id == cleanId || "${ChangeTarget.PHONE_PREFIX}${it.id}" == cleanId)
            }
        val status = cat?.status ?: if (wf != null) "waiting" else "active"
        val paused = cat?.waitingOn == "paused" && status == "waiting"
        val horizon = dl?.horizon ?: cat?.horizon
        val band = dl?.timeAnchor ?: rt?.timeAnchor ?: cat?.timeAnchor
        val fit = dl?.fit ?: step?.fit?.takeIf { it.isNotBlank() } ?: cat?.fit
        val dueMs = dl?.dueMs ?: cat?.dueMs
        val dueKind = cat?.dueKind ?: if (dl?.hard == true) "hard" else if (dl?.dueMs != null) "soft" else "none"
        val startsMs = ap?.atMs ?: cat?.startsMs
        val endsMs = ap?.endMs ?: cat?.endsMs
        val nudgeMs = step?.dueMs ?: dl?.nextNudgeMs ?: cat?.nudgeMs
        val heavy = (cat?.heavy == true) || (ws?.heavyIds?.contains(cleanId) == true)
        val homeId = cat?.homeId ?: cat?.servesId
        val homeTitle = cat?.home ?: homeId?.let { hid -> catList.firstOrNull { it.id == hid }?.title }
        val paraAnchor = runCatching { paraPath(cat?.servesId ?: cleanId)?.anchor }.getOrNull()
            ?: if (kind in setOf("Project", "Area", "Resource")) cleanId else cat?.homeId

        val matchingHurdles = ws?.hurdles.orEmpty().filter { it.matches(cleanId, title) }
        val hurdles = (matchingHurdles.map { it.title } + cat?.blockedBy.orEmpty()).distinct()
        val protocols = matchingHurdles.flatMap { it.ways }.filter { it.isNotBlank() }.distinct()
        val dependsOn = cat?.needs.orEmpty()

        val childTasks = if (kind == "Project") {
            catList.filter { it.homeId == cleanId && !it.archived && "Task" in it.kinds && it.status != "dropped" }
                .sortedWith(compareBy<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> { it.status == "done" }.thenBy { it.dueMs ?: Long.MAX_VALUE }.thenBy { it.title.lowercase() })
                .map { child ->
                    val childDl = ws?.deadlines.orEmpty().firstOrNull { it.id == child.id }
                    ItemChildTask(
                        id = child.id,
                        title = child.title,
                        code = child.code,
                        status = child.status,
                        horizon = childDl?.horizon ?: child.horizon,
                        fit = childDl?.fit ?: child.fit,
                        dueMs = childDl?.dueMs ?: child.dueMs,
                        dueKind = child.dueKind,
                        pendingSync = child.id.startsWith(ChangeTarget.PHONE_PREFIX) || ws?.changedOnPhone?.contains(child.id) == true,
                    )
                }
        } else emptyList()

        val openTasks = if (kind == "Project") {
            childTasks.count { it.status == null || it.status == "active" }.takeIf { childTasks.isNotEmpty() || cat?.openTasks == null }
                ?: cat?.openTasks
        } else null
        val doneTasks = if (kind == "Project") cat?.doneTasks else null

        return ItemDetail(
            id = cleanId,
            title = title,
            kind = kind,
            code = code,
            altCodes = altCodes,
            pendingSync = pendingSync,
            status = status,
            paused = paused,
            archived = cat?.archived == true,
            visibility = cat?.visibility ?: dl?.visibility ?: rt?.visibility ?: ap?.visibility ?: wf?.visibility ?: step?.visibility ?: "normal",
            homeId = homeId,
            homeTitle = homeTitle,
            servesId = cat?.servesId,
            paraAnchor = paraAnchor,
            horizon = horizon,
            band = band,
            fit = fit,
            dueMs = dueMs,
            dueKind = dueKind,
            startsMs = startsMs,
            endsMs = endsMs,
            nudgeMs = nudgeMs,
            winStart = rt?.winStart ?: cat?.winStart,
            winEnd = rt?.winEnd ?: cat?.winEnd,
            prepLeadMin = rt?.prepLeadMin ?: ap?.prepLeadMin ?: cat?.prepLeadMin,
            waitingOn = wf?.waitingOn?.takeIf { it.isNotBlank() } ?: cat?.waitingOn,
            wakeAtMs = wf?.wakeMs ?: cat?.wakeAtMs,
            heavy = heavy,
            outcome = cat?.outcome,
            openTasks = openTasks,
            doneTasks = doneTasks,
            childTasks = childTasks,
            hurdles = hurdles,
            protocols = protocols,
            dependsOn = dependsOn,
            auditMark = cat?.auditMark,
            auditReason = cat?.auditReason,
        )
    }

    /** 47/3.1 Loads merged Neo4j `:Event` history (without raw `was` blobs) + local unsettled [PhoneChange]/[QueuedWrite] timeline. */
    suspend fun loadItemHistory(id: String): List<ItemHistory.Entry> {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return emptyList()
        val local = ItemHistory.fromLocalChanges(cleanId, changes.all(), queue.items(), copyReport.value.conflicts, now)
        if (cleanId.startsWith(ChangeTarget.PHONE_PREFIX) || !settings.neo4jConfigured || !settings.graphReady) {
            return local
        }
        val graphEntries = try {
            val stmt = ItemHistory.timelineStatement(cleanId, privateAllowed = true)
            ItemHistory.fromGraphRows(reader.read(stmt.text, stmt.json))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        return ItemHistory.merge(graphEntries, local)
    }

    /** Convenience wrapper for `setHorizon` used by [ItemDetailScreen]. */
    suspend fun setItemHorizon(id: String, horizon: String, band: String? = null): EditNowResult =
        setHorizon(id, horizon, band, Source.TEXT)

    /** 47/3.2 Updates planned reminder/nudge (`atMs == null` clears it) for item [id]. */
    suspend fun setItemNudge(id: String, atMs: Long?): EditNowResult {
        val detail = itemDetail(id) ?: return EditNowResult(false, "Item not found in memory.")
        val cand = Candidate(detail.id, detail.kind.lowercase(), detail.title, detail.dueMs, detail.visibility, code = detail.code, altCodes = detail.altCodes)
        return if (atMs == null) cancelReminder(cand) else later(cand, atMs)
    }

    private fun patchLocalNodeFit(itemId: String, cleanFit: String, updatedAtMs: Long) {
        patchCatalogue { cur ->
            cur.map { c -> if (c.id == itemId) c.copy(fit = cleanFit, updatedMs = updatedAtMs) else c }
        }
        patchWs { cur ->
            fun patchRow(o: JsonObject): JsonObject =
                if (o.str("id") != itemId) o else JsonObject(o + mapOf("fit" to JsonPrimitive(cleanFit), "upd_ms" to JsonPrimitive(updatedAtMs)))
            cur.copy(
                sections = JsonObject(
                    cur.sections + mapOf(
                        "routines" to JsonArray(cur.list("routines").map(::patchRow)),
                        "routine_rules" to JsonArray(cur.list("routine_rules").map(::patchRow)),
                        "deadlines" to JsonArray(cur.list("deadlines").map(::patchRow)),
                    ),
                ),
            )
        }
    }

    /** 47/3.2 + 67/1.2 Sets GTD context (`desk | home | calls | anywhere`) on item [id], using Tier A direct Cypher when eligible behind `inboxWall`. */
    suspend fun setItemFit(id: String, fit: String): EditNowResult {
        val cleanFit = fit.trim().lowercase()
        if (cleanFit !in TieredWall.ALLOWED_FITS) {
            return EditNowResult(false, "Context must be desk, home, calls, or anywhere.")
        }
        val entry = projectedCatalogue().firstOrNull { it.id == id }
        val spec = DirectKnob.Spec(summary = "context @$cleanFit", fit = cleanFit)
        if (wall && TieredWall.canApplyDirectNode(id, spec, entry) && settings.neo4jConfigured && settings.graphReady && entry != null) {
            val t0 = jarvis.platform.nowMillis()
            val w = TieredWall.buildDirectNodeWrite(
                changeId = "tier-a:fit:$id:$t0",
                itemId = id,
                title = entry.title,
                targetKind = ParaTree.kindOf(entry),
                visibility = entry.visibility,
                source = "app",
                why = spec.summary,
                spec = spec,
                nowMs = t0,
            )
            var fallbackToTierB = false
            try {
                val res = graph.run(w.statement, w.params, write = true)
                val elapsedMs = (jarvis.platform.nowMillis() - t0).coerceAtLeast(1L)
                if (res.rows.isNotEmpty()) {
                    patchLocalNodeFit(id, cleanFit, t0)
                    recomputeView()
                    planNextWake()
                    val syncVer = (res.rows.firstOrNull()?.getOrNull(1) as? JsonPrimitive)?.longOrNull
                    JarvisLog.i("TieredWall", "Tier A set_fit $id -> @$cleanFit in ${elapsedMs}ms (sync=$syncVer) -> :PhoneChange(applied)")
                    jarvis.chats.note(Message.ROUTE, "tier A direct write · ${entry.code ?: entry.title} · @$cleanFit (${elapsedMs}ms)")
                    return EditNowResult(true, "Updated context of “${entry.title}” to @$cleanFit (${elapsedMs}ms).")
                }
                fallbackToTierB = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is GraphException && !e.unreachable && e.message == WalledGraph.REFUSAL) {
                    fallbackToTierB = true
                } else {
                    patchLocalNodeFit(id, cleanFit, t0)
                    recomputeView()
                    planNextWake()
                    queue.add(w)
                    JarvisLog.w("TieredWall", "Tier A set_fit offline for $id; queued direct write", e)
                    jarvis.chats.note(Message.ROUTE, "tier A queued offline · ${entry.code ?: entry.title} · @$cleanFit")
                    return EditNowResult(true, "Saved @$cleanFit locally and queued direct sync.")
                }
            }
            if (!fallbackToTierB) {
                return EditNowResult(true, "Updated context of “${entry.title}” to @$cleanFit.")
            }
        }
        return runItemMutation(
            id = id,
            op = ReorgRequest.Op.SET_FIT,
            arg = ReorgRequest.Arg(fit = cleanFit),
            why = "context @$cleanFit",
            fallbackFeature = Contract.F_ITEM_CODES,
            queueKind = "set_fit",
            directCypher = "MATCH (w:Want {id: \$id}) SET w.fit = \$to, w.updated_at = datetime({epochMillis: \$now}) " +
                "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
                "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id",
            directParams = kotlinx.serialization.json.buildJsonObject {
                put("id", JsonPrimitive(id))
                put("to", JsonPrimitive(cleanFit))
                put("why", JsonPrimitive("context @$cleanFit"))
                put("now", JsonPrimitive(now))
            },
            replyText = "Updated context of “%s” to @$cleanFit.",
        )
    }

    /** 67/1.2 Tier A atomic Area review stamp (`:Area.reviewed_at` + `:PhoneChange {status: 'applied'}` + `PhoneSync` bump). */
    suspend fun markAreaReviewed(areaId: String, source: String = "review"): EditNowResult {
        val entry = projectedCatalogue().firstOrNull { it.id == areaId && !it.archived && "Area" in it.kinds }
            ?: return EditNowResult(false, "Area not found in memory.")
        val t0 = jarvis.platform.nowMillis()
        patchCatalogue { cur ->
            cur.map { c -> if (c.id == areaId) c.copy(reviewedMs = t0, updatedMs = t0) else c }
        }
        recomputeView()
        if (!TieredWall.canApplyDirectAreaReviewed(areaId, entry)) {
            return EditNowResult(false, "Area cannot be stamped right now.")
        }
        val w = TieredWall.buildDirectAreaReviewedWrite(
            changeId = "tier-a:area-review:$areaId:$t0",
            areaId = areaId,
            title = entry.title,
            visibility = entry.visibility,
            source = source,
            why = "Area “${entry.title}” marked reviewed",
            nowMs = t0,
        )
        if (!settings.neo4jConfigured || !settings.graphReady) {
            queue.add(w)
            JarvisLog.i("TieredWall", "Tier A mark_area_reviewed queued locally (Neo4j unready) for $areaId")
            return EditNowResult(true, "Marked “${entry.title}” reviewed locally and queued direct sync.")
        }
        return try {
            val res = graph.run(w.statement, w.params, write = true)
            val elapsedMs = (jarvis.platform.nowMillis() - t0).coerceAtLeast(1L)
            if (res.rows.isNotEmpty()) {
                val syncVer = (res.rows.firstOrNull()?.getOrNull(1) as? JsonPrimitive)?.longOrNull
                JarvisLog.i("TieredWall", "Tier A mark_area_reviewed $areaId in ${elapsedMs}ms (sync=$syncVer) -> :PhoneChange(applied)")
                jarvis.chats.note(Message.ROUTE, "tier A area reviewed · ${entry.title} (${elapsedMs}ms)")
                EditNowResult(true, "Marked “${entry.title}” reviewed (${elapsedMs}ms).")
            } else {
                EditNowResult(false, "Area “${entry.title}” was not found in Neo4j.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is GraphException && !e.unreachable && e.message == WalledGraph.REFUSAL) {
                JarvisLog.w("TieredWall", "Tier A mark_area_reviewed blocked by wall for $areaId", e)
                EditNowResult(false, "Could not mark “${entry.title}” reviewed right now.")
            } else {
                queue.add(w)
                JarvisLog.w("TieredWall", "Tier A mark_area_reviewed offline for $areaId; queued direct write", e)
                jarvis.chats.note(Message.ROUTE, "tier A queued offline · ${entry.title} · mark_area_reviewed")
                EditNowResult(true, "Marked “${entry.title}” reviewed locally and queued direct sync.")
            }
        }
    }

    /** 47/3.2 Updates due date/firmness (`due_kind = hard|soft|none`) or Appointment `starts_at`/`ends_at`. */
    suspend fun setItemDue(id: String, dueMs: Long?, dueKind: String, endMs: Long? = null): EditNowResult {
        val cleanKind = dueKind.trim().lowercase()
        if (cleanKind !in setOf("hard", "soft", "none")) {
            return EditNowResult(false, "Due kind must be hard, soft, or none.")
        }
        val detail = itemDetail(id) ?: return EditNowResult(false, "Item not found in memory.")
        if (detail.kind != "Appointment" && cleanKind != "none" && dueMs == null) {
            return EditNowResult(false, "Pick a date/time for a $cleanKind deadline.")
        }
        val why = when {
            detail.kind == "Appointment" && dueMs != null -> "appointment -> ${jarvis.agent.clock.describe(dueMs)}"
            cleanKind == "none" && dueMs == null -> "cleared deadline"
            else -> "due ${dueMs?.let(jarvis.agent.clock::describe).orEmpty()} ($cleanKind)".trim()
        }
        val directCypher = if (detail.kind == "Appointment") {
            val sets = buildList {
                if (dueMs != null) add("w.starts_at = datetime({epochMillis: \$to})")
                if (endMs != null) add("w.ends_at = datetime({epochMillis: \$endMs})")
                add("w.updated_at = datetime({epochMillis: \$now})")
            }.joinToString(", ")
            "MATCH (w:Appointment {id: \$id}) SET $sets " +
                "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
                "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"
        } else {
            "MATCH (w:Want {id: \$id}) SET w.due_at = CASE WHEN \$dueKind = 'none' AND \$to IS NULL THEN null WHEN \$to IS NOT NULL THEN datetime({epochMillis: \$to}) ELSE w.due_at END, w.due_kind = \$dueKind, w.updated_at = datetime({epochMillis: \$now}) " +
                "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
                "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"
        }
        val directParams = kotlinx.serialization.json.buildJsonObject {
            put("id", JsonPrimitive(id))
            put("to", dueMs?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
            put("endMs", endMs?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
            put("dueKind", JsonPrimitive(cleanKind))
            put("why", JsonPrimitive(why))
            put("now", JsonPrimitive(now))
        }
        val reply = if (cleanKind == "none" && dueMs == null) "Cleared deadline on “%s”." else "Updated timing for “%s”."
        return runItemMutation(
            id = id,
            op = ReorgRequest.Op.MOVE_DATE,
            arg = ReorgRequest.Arg(atMs = dueMs, dueKind = cleanKind, endMs = endMs),
            why = why,
            fallbackFeature = Contract.F_REORG,
            queueKind = "move_date",
            directCypher = directCypher,
            directParams = directParams,
            replyText = reply,
        )
    }

    /** 47/3.2 Marks [id] as GTD Waiting For (`waiting_on` + optional `wake_at` follow-up). */
    suspend fun waitForItem(id: String, waitingOn: String, wakeMs: Long? = null): EditNowResult {
        val who = waitingOn.trim()
        if (who.isEmpty()) return EditNowResult(false, "Say who or what it is waiting on.")
        val directCypher = "MATCH (w:Want {id: \$id}) SET w.status = 'waiting', w.waiting_on = \$to, w.wake_at = CASE WHEN \$wake IS NOT NULL THEN datetime({epochMillis: \$wake}) ELSE null END, w.next_nudge_at = null, w.window_end = null, w.updated_at = datetime({epochMillis: \$now}) " +
            "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
            "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"
        val directParams = kotlinx.serialization.json.buildJsonObject {
            put("id", JsonPrimitive(id))
            put("to", JsonPrimitive(who))
            put("wake", wakeMs?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
            put("why", JsonPrimitive("waiting on $who"))
            put("now", JsonPrimitive(now))
        }
        return runItemMutation(
            id = id,
            op = ReorgRequest.Op.WAIT_FOR,
            arg = ReorgRequest.Arg(waitingOn = who, atMs = wakeMs),
            why = "waiting on $who",
            fallbackFeature = Contract.F_ITEM_CODES,
            queueKind = "wait_for",
            directCypher = directCypher,
            directParams = directParams,
            replyText = "Marked “%s” as waiting on $who.",
        )
    }

    /** 47/3.2 Pauses [id] until [wakeMs]. */
    suspend fun pauseItem(id: String, wakeMs: Long): EditNowResult {
        val directCypher = "MATCH (w:Want {id: \$id}) SET w.status = 'waiting', w.waiting_on = 'paused', w.wake_at = datetime({epochMillis: \$wake}), w.next_nudge_at = null, w.window_end = null, w.updated_at = datetime({epochMillis: \$now}) " +
            "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
            "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"
        val directParams = kotlinx.serialization.json.buildJsonObject {
            put("id", JsonPrimitive(id))
            put("wake", JsonPrimitive(wakeMs))
            put("why", JsonPrimitive("paused until ${jarvis.agent.clock.describe(wakeMs)}"))
            put("now", JsonPrimitive(now))
        }
        return runItemMutation(
            id = id,
            op = ReorgRequest.Op.PAUSE,
            arg = ReorgRequest.Arg(atMs = wakeMs),
            why = "paused until ${jarvis.agent.clock.describe(wakeMs)}",
            fallbackFeature = Contract.F_PAUSE,
            queueKind = "pause",
            directCypher = directCypher,
            directParams = directParams,
            replyText = "Paused “%s” until ${jarvis.agent.clock.describe(wakeMs)}.",
        )
    }

    /** 47/3.2 Resumes a paused/waiting item back to active. */
    suspend fun resumeItem(id: String): EditNowResult {
        val directCypher = "MATCH (w:Want {id: \$id}) SET w.status = 'active', w.waiting_on = null, w.wake_at = null, w.updated_at = datetime({epochMillis: \$now}) " +
            "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: 'resumed', at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
            "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"
        val directParams = kotlinx.serialization.json.buildJsonObject {
            put("id", JsonPrimitive(id))
            put("now", JsonPrimitive(now))
        }
        return runItemMutation(
            id = id,
            op = ReorgRequest.Op.RESUME,
            arg = ReorgRequest.Arg(),
            why = "resumed",
            fallbackFeature = Contract.F_PAUSE,
            queueKind = "resume",
            directCypher = directCypher,
            directParams = directParams,
            replyText = "Resumed “%s”.",
        )
    }

    /** 47/3.2 Adds a child next-action Task under [projectId] with immediate local projection and atomic `:Counter` allocation when `!wall`. */
    suspend fun addProjectNextAction(
        projectId: String,
        title: String,
        band: String? = null,
        fit: String? = null,
    ): EditNowResult {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return EditNowResult(false, "Enter a next action title.")
        val cleanBand = band?.trim()?.lowercase()?.takeIf { LivingDay.TimeBand.parse(it) != null }
        val cleanFit = fit?.trim()?.lowercase()?.takeIf { it in setOf("desk", "home", "calls", "anywhere") } ?: "anywhere"
        val taskId = SaidWords.newId()
        val directCypher = "MATCH (pr:Project {id: \$id}) MERGE (ctr:Counter {id: 'codes'}) ON CREATE SET ctr.project = 0, ctr.task = 0, ctr.routine = 0, ctr.appointment = 0 SET ctr.task = coalesce(ctr.task, 0) + 1 " +
            "WITH pr, ctr.task AS seq " +
            "CREATE (se:Event {id: \$saidId, type: 'said', title: \$title, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(pr.visibility, 'normal')}) " +
            "CREATE (t:Task:Want:Note {id: \$taskId, code: 'TASK-' + toString(seq), title: \$title, status: 'active', due_kind: 'none', horizon: 'today', time_anchor: \$band, fit: \$fit, created_at: datetime({epochMillis: \$now}), updated_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(pr.default_visibility, pr.visibility, 'normal')}) " +
            "CREATE (t)-[:IN]->(pr) CREATE (t)-[:FROM]->(se) " +
            "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(pr.visibility, 'normal')}) " +
            "CREATE (ev)-[:ABOUT]->(pr) RETURN t.id AS id"
        val directParams = kotlinx.serialization.json.buildJsonObject {
            put("id", JsonPrimitive(projectId))
            put("taskId", JsonPrimitive(taskId))
            put("saidId", JsonPrimitive("said:$taskId"))
            put("title", JsonPrimitive(cleanTitle))
            put("band", cleanBand?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull)
            put("fit", JsonPrimitive(cleanFit))
            put("why", JsonPrimitive("added next action: $cleanTitle"))
            put("now", JsonPrimitive(now))
        }
        return runItemMutation(
            id = projectId,
            op = ReorgRequest.Op.ADD_TASK,
            arg = ReorgRequest.Arg(title = cleanTitle, horizon = "today", band = cleanBand, fit = cleanFit),
            why = "added next action: $cleanTitle",
            fallbackFeature = Contract.F_ITEM_CODES,
            queueKind = "add_task",
            directCypher = directCypher,
            directParams = directParams,
            replyText = "Added “$cleanTitle” to “%s”.",
        )
    }

    /** Shared execution pipeline for everyday GTD item mutations (`!wall` Neo4j+Event vs `wall` REORG/Capture + Overlay). */
    private suspend fun runItemMutation(
        id: String,
        op: ReorgRequest.Op,
        arg: ReorgRequest.Arg,
        why: String,
        fallbackFeature: String,
        queueKind: String,
        directCypher: String,
        directParams: JsonObject,
        replyText: String,
    ): EditNowResult = runLock.withLock {
        val detail = itemDetail(id) ?: return@withLock EditNowResult(false, "I could not find that item in memory.")
        if (!wall && (!settings.neo4jConfigured || !settings.graphReady)) {
            return@withLock EditNowResult(false, "Your memory is not connected, so nothing was changed.")
        }
        val catSnapshot = catalogueItems()
        val target = ChangeTarget(detail.id, detail.kind, detail.title, detail.visibility)
        val preview = ReorgRequest.preview(
            op,
            ReorgRequest.Target(detail.id, detail.title, detail.kind),
            catSnapshot,
            arg,
            jarvis.agent.clock::describe,
        )
        val changeId = "reorg:${SaidWords.newId()}"
        val synth = PhoneChange(changeId, now, ChangeKind.REORG, target, preview.values, why, "item")

        if (!wall) {
            try {
                graph.run(directCypher, directParams, write = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                queue.add(com.kbhatiya999.jarvis.core.memory.local.QueuedWrite("$queueKind:${detail.id}:$now", queueKind, directCypher, directParams, now))
            }
            patchWs { cur ->
                com.kbhatiya999.jarvis.core.memory.local.Overlay.apply(cur, listOf(synth), now, catSnapshot, jarvis.agent.clock::localDate).view
            }
            patchCatalogue { cur ->
                com.kbhatiya999.jarvis.core.memory.local.Overlay.projectCatalogue(cur, listOf(synth), now)
            }
        } else if (Contract.supports(currentWorkingSet()?.handshake, fallbackFeature)) {
            changes.add(synth)
        } else {
            val captureSentence = preview.request
            val talk = com.kbhatiya999.jarvis.core.Talk(now).apply {
                where = "item"
                proposals = listOf(preview.proposal)
                endTurn(now, captureSentence, "")
            }
            recordCapture(talk, ChangeKind.NOTE, "item", target, captureSentence, preview.values)
            capture(captureSentence, Source.TEXT, idWhenQueued = true)
            val c = Inbox.of(talk, now)
            if (c != null) {
                if (settings.neo4jConfigured && settings.graphReady) captures.add(c)
                addToTray(captureSentence, Source.TEXT, why, listOf("item update for Gemini"), c.id)
            }
        }

        if (op == ReorgRequest.Op.PAUSE || op == ReorgRequest.Op.WAIT_FOR) {
            jarvis.agent.timedReminders.cancelForAbout(detail.id)
        }
        recomputeView()
        planNextWake()
        schedulePhoneSend()
        return@withLock EditNowResult(true, replyText.replace("%s", detail.title))
    }

    // ---- helpers

    /** The last few exchanges, so "done" after "check" makes sense. */
    private fun history(current: String, limit: Int = 8, threadId: String? = jarvis.chats.runThread, maxChars: Int = HISTORY_MAX_CHARS): List<ChatMessage> {
        // 22/4.1: only the request's own thread (the chat it was typed in, the talk it was said in), and no more than [maxChars] characters of it (19/5.3).
        val msgs = jarvis.chats.history(threadId, limit + 1, maxChars)
        val trimmed = if (msgs.lastOrNull()?.let { it.fromUser && it.text == current } == true) msgs.dropLast(1) else msgs
        return trimmed.takeLast(limit).map { if (it.fromUser) ChatMessage.User(it.text) else ChatMessage.Assistant(it.text) }
    }

    companion object {
        /** 31/3.4 At most this many suggestions are written to the ledger per read (the digest shows few). */
        private const val SUGGESTION_ROWS_PER_READ = 10

        /** 21/4.5 The words the skill's `ask.phone` listens for, and why the hand-off is made. */
        const val PHONE_REQUEST = "check what the phone did"
        const val PHONE_WHY = "the phone's change log waits for you"

        /** 38/4.1 What a Queue button says when its request is in the tray already. */
        const val ALREADY_QUEUED = "Already queued."
        private const val LIGHT_TIMEOUT_MS = 45_000L

        /** 16/4.7: at a talk's start the working set is read again when older than this. */
        const val TALK_REFRESH_MS = 10 * 60_000L
        /** Graph calls a run may make: the quick side, the deep side, a wake. */
        const val QUICK_CALLS = 8
        const val DEEP_CALLS = 12
        const val WAKE_CALLS = 6
        private const val HEAVY_TIMEOUT_MS = 90_000L
        /** 19/7.4 The longest the failover waits for a model to come back instead of failing. */
        const val MAX_WAIT_MS = FreeLlm.MAX_WAIT_MS
        /** The edit lane: how long its one request may take, and how many chat lines it sees (enough for "move that to later"). */
        private const val EDIT_TIMEOUT_MS = 30_000L
        /** 14/4.3 How many chat lines the edit lane reads: a "yes" or "done" needs the question before it. */
        private const val EDIT_HISTORY = 10

        /** 22/4.1: the most characters of chat a request is given as history. */
        private const val HISTORY_MAX_CHARS = 6_000

        /** 14/4.1 How long after Jarvis raised an item a bare "done" or "later" still means it. */
        private const val JUST_RAISED_MS = 30 * 60_000L
        private const val JOURNAL_DUPLICATE_MS = 120_000L
        private const val JOURNAL_MAX_CHARS = 8_000
        private const val JOURNAL_STALE_MS = 5 * 60_000L

        private const val GRAPH_RETRY_MS = 2 * 60_000L
        private const val DEFER_MAX_AGE_MS = 24 * 3_600_000L
        private const val HANDOFF_WAIT_MS = 20 * 60_000L
        private const val TEST_WAIT_MS = 60 * 60_000L
        private const val RETRY_MS = 15 * 60_000L
        /** 40/4.2 A quiet notification nobody answered for this long is one miss; the same neglect list is not handed over again inside this. */
        private const val STALE_NOTIFICATION_MS = 24 * 3_600_000L
        private const val NEGLECT_REPEAT_MS = 3 * 86_400_000L
        /** A talk that could not be spoken is only said again, with its old words, within this long. */
        private const val RETRY_TALK_MAX_AGE_MS = 2 * 3_600_000L
        /** How many free OpenRouter models a test the person asked for checks. */
        private const val FREE_TEST_MODELS = 2
        private const val MAX_WAIT_TRIES = 8
        private const val FOLLOW_UP_MS = 30 * 60_000L
        private const val NIGHT_SORT_PILE = 15
        private const val VOICE_CONTEXT_MAX = 2500
        private const val DIGEST_DELAY_MS = 60_000L
        const val JOURNAL_SORT_REQUEST = "Please sort my journal: read the entries that are not sorted yet, file what they teach, add a mood reading to each, and mark them sorted."
        const val SORT_REQUEST = "Please sort what I have told you lately: file each thing where it belongs, link it to what it came from, and mark it sorted."
        private const val DIGEST_MAX_CHARS = 6000
        /** What the phone's senses say when it charges (the night sort waits for it). */
        const val CHARGING = "charging"
        /** What they say on an unmetered network (Wi-Fi): the night sort waits for it too. */
        const val UNMETERED = "on Wi-Fi"
        /** The source name of a voice talk Jarvis started: the voice holder tells the memory when it ends. */
        const val WAKE_SOURCE = "wake"
        /** 42/1.1 Pending unlock debounce window so rapid unlocks don't double-schedule before the +3 s morning wake fires. */
        const val MORNING_PENDING_MS = 2 * 60_000L
        /** 42/1.2 Tag on Morning Check-in [Outcome.Speak] and [WakeLog] retries. */
        const val MORNING_TAG = "morning"
        /** 42/3.3 Tag prefix on Band-End Check-in [Outcome.Speak] delivery callbacks. */
        private const val BAND_END_TAG_PREFIX = "band_end:"
        /** Plan 59: Move marker on `test_attention` wakes so manual verification bypasses lower-priority items and redundant WS refresh. */
        private const val ATTENTION_FORCE_MOVE = "attention:force"
        private const val ATTENTION_FRESH_MS = 30_000L
    }
}

/** 10/6.1: words the model read as a journal entry, waiting for the person's answer. */
data class JournalAsk(val text: String, val mood: List<String>, val source: String, val at: Long)

/** 10/6.2: what the person answers to "journal entry?". */
enum class JournalChoice { PRIVATE, NORMAL, NOT_A_JOURNAL }

/** 47/3.2 Active child next action listed under a Project in [ItemDetail]. */
data class ItemChildTask(
    val id: String,
    val title: String,
    val code: String?,
    val status: String?,
    val horizon: String?,
    val fit: String?,
    val dueMs: Long?,
    val dueKind: String?,
    val pendingSync: Boolean,
)

/** 47/3.2 Consolidated read-model for [com.kbhatiya999.jarvis.ItemDetailScreen]. */
data class ItemDetail(
    val id: String,
    val title: String,
    val kind: String,
    val code: String?,
    val altCodes: List<String>,
    val pendingSync: Boolean,
    val status: String?,
    val paused: Boolean,
    val archived: Boolean,
    val visibility: String,
    val homeId: String?,
    val homeTitle: String?,
    val servesId: String?,
    val paraAnchor: String?,
    val horizon: String?,
    val band: String?,
    val fit: String?,
    val dueMs: Long?,
    val dueKind: String?,
    val startsMs: Long?,
    val endsMs: Long?,
    val nudgeMs: Long?,
    val winStart: Long?,
    val winEnd: Long?,
    val prepLeadMin: Int? = null,
    val waitingOn: String?,
    val wakeAtMs: Long?,
    val heavy: Boolean,
    val outcome: String?,
    val openTasks: Int?,
    val doneTasks: Int?,
    val childTasks: List<ItemChildTask>,
    val hurdles: List<String>,
    val protocols: List<String>,
    val dependsOn: List<String>,
    val auditMark: String? = null,
    val auditReason: String? = null,
)
