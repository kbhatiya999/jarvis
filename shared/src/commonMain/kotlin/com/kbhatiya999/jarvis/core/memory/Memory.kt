package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Message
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
import kotlinx.serialization.json.put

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

    private val workingSetStore = com.kbhatiya999.jarvis.core.memory.local.WorkingSetStore(jarvis.platform)

    /** What Jarvis already knows (a copy of the graph's working set, with its read time); null until first read. Screens watch it. */
    val workingSet = com.kbhatiya999.jarvis.core.Watchable(workingSetStore.load())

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

    init {
        // Jarvis's own wake-ups are one feature of the agent: an exact alarm, re-armed after a reboot, handled once.
        jarvis.agent.register(WakeFeature(this))
        jarvis.agent.onProactiveUndelivered = { undelivered(it) }
        onWorkingSet = { planNextWake() }
    }

    /** 12/2.2: once per install every speaking limit goes to none (also on a fresh install, where it only marks it done). Called by [Jarvis] once active mode exists. */
    internal fun resetLimitsOnce() {
        val hadSettings = jarvis.active.hasSettings
        if (jarvis.active.resetLimitsOnce() && hadSettings) limitsWereReset.value = true
        settings.resetLimitsOnce()
    }


    /** Every item of memory by title, kept on the phone for the word search (never the vault). Screens watch it. */
    val catalogue = com.kbhatiya999.jarvis.core.Watchable(com.kbhatiya999.jarvis.core.memory.local.Catalogue.load(jarvis.platform))

    private val http = HttpClient {
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            // The socket timeout must be set too: left alone the engine's default (about 10 s) cuts a model's answer off.
            requestTimeoutMillis = 120_000
            socketTimeoutMillis = 120_000
        }
    }
    private val openAi = OpenAiCompatClient(http) { settings.key(it) }

    /** Signing in to Aura's MCP server (OAuth). */
    val oauth = McpOAuth(http, jarvis.platform)
    private val mcpGraph = McpGraph(http, { settings.mcpUrl }, oauth)
    private val apiGraph = Neo4jClient(http) { settings.connection() }

    /** Whichever way the user chose to reach the database, read each time so a change of mode applies at once. */
    private val graph: GraphStore = graphOverride ?: object : GraphStore {
        override suspend fun run(statement: String, params: JsonObject, write: Boolean) =
            (if (settings.connectionMode == ConnectionMode.OAUTH) mcpGraph else apiGraph).run(statement, params, write)
    }
    // Every call to a model leaves a record (time, answered or why not): the ranking follows what was seen.
    /** The last model calls with their whole prompts and sizes, to read what filled a request (Settings, Help, Model calls). */
    val callLog = CallLog(jarvis.platform)
    private val chat: ChatClient = RecordingChat(
        chatOverride ?: openAi, { jarvis.platform.nowMillis() }, callLog,
        onLimit = { ref, d -> if (ModelCatalog.isFreeLimited(ref)) settings.noteFreeLimit(jarvis.platform.nowMillis(), d) },
    ) { ref, o -> settings.noteModelOutcome(ref, o) }
    private val runtime = SkillRuntime(chat, graph).also { r ->
        r.searchHere = { words, privateAllowed -> searchText(words, privateAllowed) }
        r.defaultZone = { jarvis.agent.clock.zoneName() }
    }

    /** Set by the platform: the clipboard and the Gemini app. Null on iOS (on hold). */
    var handOffHost: HandOffHost? = null

    /** Set by the screen that is showing: asks the user before a destructive statement. Without it such statements are refused. */
    var confirmer: (suspend (String) -> Boolean)? = null

    /** The feature is on: the phone has a Neo4j login, or hand-off to Gemini is wanted. */
    val enabled get() = settings.enabled

    private var graphDownAt = 0L
    private val now get() = jarvis.platform.nowMillis()
    private fun quotaHit() = now < settings.geminiQuotaUntil
    private fun markGeminiQuota() { settings.geminiQuotaUntil = now + QUOTA_PAUSE_MS }

    /** The providers a Local run may use now: with the toggle off only Gemini, and not while its free limit is used up. */
    private fun usableProviders(): Set<Provider> =
        (if (settings.powerful) settings.keys else settings.keys.intersect(setOf(Provider.GEMINI)))
            .let { if (quotaHit()) it - Provider.GEMINI else it }.toSet()

    private fun input(source: Source, taskClass: TaskClass) = RouteInput(
        source = source,
        needsMemory = true,
        taskClass = taskClass,
        toggle = settings.powerful,
        keys = settings.keys,
        neo4jConfigured = settings.neo4jConfigured,
        neo4jReachable = now - graphDownAt > GRAPH_RETRY_MS,
        geminiQuotaHit = quotaHit(),
        // Ticked models in the order to try: ranked (automatic), or the lists' order (by hand, where the one that last worked leads only after a failure).
        chosen = TaskClass.entries.associateWith { c ->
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
    fun askAsync(text: String, done: (Answer) -> Unit) {
        askJob = jarvis.scope.launch {
            done(try {
                ask(text, Source.TEXT)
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
        jarvis.conversation.addRoute("stopped by you · anything a tool call above shows as saved stays saved")
    }

    /** A line in the chat about what is happening (a failure, a tool call), also in the log. */
    private fun trace(line: String) {
        JarvisLog.i("Memory", line.take(200))
        jarvis.conversation.addRoute(line)
    }

    /**
     * A request in plain words. No classifier: the quick side (a ticked light model) runs it with the skill's contract and decides itself whether it
     * needs the deep side. If it does, the deep side runs it: a ticked heavy model on this phone when "Run everything on this phone" is on, else the
     * Gemini app. A spoken request never waits for the deep side: Jarvis says it will come back, and the answer arrives later.
     */
    suspend fun ask(request: String, source: Source): Answer = runLock.withLock { askNow(request, source) }

    private suspend fun askNow(request: String, source: Source): Answer {
        val text = request.trim()
        if (text.isEmpty()) return Answer.UseVoice("empty request")
        working.value = "Reading your request…"
        // Offload first: the phone talks, reminds and keeps track; the work goes to Gemini unless the person said "you handle it yourself".
        if (Offload.applies(settings.offloadFirst, source, handOffHost != null)) return editFirst(text, source)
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
    private suspend fun capture(text: String, source: Source, idWhenQueued: Boolean = false): String? {
        if (source == Source.WAKE || !settings.neo4jConfigured || !settings.graphReady) return null
        val words = if (source == Source.VOICE) recentUserWords() ?: text else text
        // Memory has had these words now (or will, from the queue): a conversation digest does not need them again.
        jarvis.conversation.markSaidDigested(words)
        val w = com.kbhatiya999.jarvis.core.memory.local.Capture.said(
            com.kbhatiya999.jarvis.core.memory.local.Capture.newId(), words, now, source.name.lowercase(),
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

    /** Which database the phone reads now: a working set read from another one is stale. */
    private fun connectionKey() = if (settings.connectionMode == ConnectionMode.OAUTH) "mcp:" + settings.mcpUrl else "api:" + settings.neo4jUrl + "/" + settings.neo4jDatabase

    /** The working set, if it was read from the database the phone uses now. */
    fun currentWorkingSet(): com.kbhatiya999.jarvis.core.memory.local.WorkingSet? = workingSet.value?.takeIf { it.connection == connectionKey() }

    /** Reads the working set again (one read). Keeps the last one when the read fails. Returns the new one, or null. */
    suspend fun refreshWorkingSet(): com.kbhatiya999.jarvis.core.memory.local.WorkingSet? {
        if (!settings.neo4jConfigured || !settings.graphReady) return null
        val tz = currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName()
        return try {
            val row = com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.readRow(graph, tz) ?: return null
            val ws = com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.fromRow(row, now, connectionKey(), tz)
            workingSetStore.save(row, ws.readAt, ws.connection, ws.tz)
            workingSet.value = ws
            fillTimezone(ws)
            onWorkingSet?.invoke(ws)
            refreshCatalogueIfStale()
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
        if (!ws.ready || ws.profile.isEmpty() || ws.profile["timezone"] != null) return
        val zone = jarvis.agent.clock.zoneName()
        if (zone == "UTC" || queue.items().any { it.id == "profile:timezone" }) return // no real zone known, or already on its way
        queue.add(com.kbhatiya999.jarvis.core.memory.local.ProfileWrites.timezone(zone, now))
        jarvis.conversation.addDecision("Your profile had no timezone, so I set it to this phone's: $zone. Tell me if it is wrong.")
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

    private var index: com.kbhatiya999.jarvis.core.memory.local.WordIndex? = null
    private var indexKey: List<Any?> = emptyList()

    /**
     * The phone's word search over memory's titles, the working set, the chats and raw words still waiting to be sent. Forgives typos and half
     * words. Private items are left out unless [privateAllowed]. The index is rebuilt only when one of its sources changed.
     */
    fun searchHere(words: String, privateAllowed: Boolean = true, limit: Int = 8): List<com.kbhatiya999.jarvis.core.memory.local.Hit> {
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }
        val ws = currentWorkingSet()
        val msgs = jarvis.conversation.messages.value
        val key = listOf(cat?.readAt, ws?.readAt, msgs.size, msgs.lastOrNull()?.uid, queue.pending.value)
        val idx = index?.takeIf { key == indexKey } ?: com.kbhatiya999.jarvis.core.memory.local.WordIndex(
            com.kbhatiya999.jarvis.core.memory.local.LocalSearch.docs(cat?.items.orEmpty(), ws, msgs, queue.items()),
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
        com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.render(it, jarvis.agent.clock::describe, !model.provider.thirdParty || settings.allowPrivate(model.provider))
    }.orEmpty()

    /**
     * For the voice model's instructions: what Jarvis already knows, short, so it can answer known things at once (what is next, what is due).
     * Null when memory is off or nothing has been read yet. Anything that changes memory still goes through ask_jarvis.
     */
    fun voiceContext(): String? {
        if (!enabled) return null
        val ws = currentWorkingSet() ?: return null
        return com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.render(ws, jarvis.agent.clock::describe, privateAllowed = true).take(VOICE_CONTEXT_MAX)
    }

    /** The profile and the `ready` guard from a recent working set, so a run does not read them again; null makes the run read them. */
    private fun profileFromWorkingSet(): Map<String, String>? = currentWorkingSet()
        ?.takeIf { it.profile.isNotEmpty() && now - it.readAt < 6 * 3_600_000L }
        ?.let { it.profile + ("ready" to if (it.ready) "1" else "0") }

    /** What the person last said in the voice conversation (its transcript in the chat), if it was within the last few minutes. */
    private fun recentUserWords(): String? = jarvis.conversation.messages.value.lastOrNull { it.role == Message.USER }
        ?.takeIf { now - it.time < 3 * 60_000L && it.text.isNotBlank() }?.text

    /** Sends the phone's queued writes when the memory is reachable and set up. Never throws. */
    suspend fun flushQueue() {
        if (!settings.neo4jConfigured || !settings.graphReady || queue.pending.value == 0) return
        val r = queue.flush(graph)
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

    /** Routes and runs [text] at one depth, moving to the next ticked model when one fails (quota, gone, busy, refused), as the router allows. */
    private suspend fun attempt(text: String, source: Source, taskClass: TaskClass, kind: RunKind, saved: List<String> = emptyList(), why: String? = null, eventId: String? = null): Attempt {
        var route = Router.route(input(source, taskClass))
        var tries = 0
        val rejected = mutableSetOf<ModelRef>()
        val rejectedProviders = mutableSetOf<Provider>()
        val failures = mutableListOf<String>()
        val quiet = source == Source.WAKE
        while (true) {
            when (val r = route) {
                is Route.VoiceOnly -> return Attempt.Done(Answer.UseVoice(r.reason))
                is Route.Defer -> return Attempt.Done(defer(text, source, r.reason))
                Route.HandOff -> return Attempt.Done(handOff(text, source, why ?: if (taskClass == TaskClass.LIGHT) "no model is usable on this phone" else "needs the deep side", saved, eventId))
                is Route.Local -> try {
                    val result = runLocal(text, source, taskClass, r.model, kind, saved, eventId)
                    noteKeyWorked(r.model.provider)
                    // Memory changed: what Jarvis knows (and when it next speaks up) is read again.
                    if (result.wrote) refreshWorkingSet()
                    result.quietUntil?.let { setQuietUntil(it) }
                    // Out of calls without writing anything: the quick side could not finish, so the deep side may. After a write it answers what it has.
                    if (result.escalation != null) return Attempt.Escalated(result.escalation, result.saved)
                    if (kind == RunKind.QUICK && result.outOfCalls && !result.wrote) return Attempt.Escalated("the quick side ran out of steps", result.saved)
                    return Attempt.Done(answered(result, source, taskClass, r.model))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: LlmException) {
                    val line = "${keyName(r.model.provider)} · ${r.model.id}: ${e.brief}"
                    JarvisLog.w("Memory", "model failed: ${e.brief} | ${e.message.orEmpty().replace(Regex("org_\\w+"), "org_…").take(320)}")
                    failures += line
                    val keySwitched = noteKeyFailed(r.model.provider, e)
                    if (!quiet) trace("✗ $line")
                    // Another account of the same provider takes over: the same model, at once, with its own limits. Each switch puts a key aside, so this ends after the last key.
                    if (keySwitched) { route = Route.Local(r.model); continue }
                    if (++tries > MAX_TRIES) return Attempt.Done(Answer.Failed(giveUp(failures)))
                    if (e.quota && r.model.provider == Provider.GEMINI) {
                        markGeminiQuota()
                        jarvis.conversation.addDecision("Gemini's free limit is used up for now; choosing another way.")
                        route = Router.route(input(source, taskClass))
                        continue
                    }
                    // Another model may answer: one that is gone, busy or that refused this request says nothing about the next. A rejected key condemns every model it opens.
                    rejected += r.model
                    // A refused key, a request too big for the plan, or a used-up free limit hits every model of that provider the same way: skip the rest of it for this request.
                    // (A used-up daily allowance is held in the settings by now: it hides the free models only, and the provider's paid ones may still answer.)
                    if (e.keyRejected || e.tooLarge || (e.quota && e.daily == null && r.model.provider != Provider.GEMINI)) rejectedProviders += r.model.provider
                    val usable = usableProviders()
                    val next = fallbackOrder(taskClass, background = quiet).firstOrNull { it !in rejected && it.provider in usable && it.provider !in rejectedProviders }
                    if (next == null) return Attempt.Done(Answer.Failed(giveUp(failures)))
                    if (!quiet) trace("trying $next instead")
                    route = Route.Local(next)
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
            scope.launch {
                runLock.withLock {
                    when (val deep = attempt(text, source, TaskClass.HEAVY, RunKind.DEEP, saved, "deep: $reason", eventId)) {
                        is Attempt.Done -> (deep.answer as? Answer.Replied)?.let { followUp(it.text) }
                        is Attempt.Escalated -> {}
                    }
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
        jarvis.conversation.addJarvis(text)
        jarvis.conversation.save()
        val spoke = jarvis.agent.output?.speak(
            com.kbhatiya999.jarvis.core.agent.Outcome.Speak(
                prompt = com.kbhatiya999.jarvis.core.Prompts.followUp(text, jarvis.agent.clock.nowForPrompt()),
                cue = "(Say it now.)", fallbackTitle = "Jarvis", fallbackText = text, source = "follow-up", why = "the deeper answer is ready",
            ),
        ) ?: false
        if (!spoke) jarvis.platform.notify("Jarvis", text.take(300))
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
        // A model held by the free allowance is certain to be refused (or is keeping the person's requests their share): it is not a fallback at all.
        settings.ranked(taskClass, now, background).filter { it.state != ModelState.LIMIT }.map { it.ref }

    /** `Groq key "Work"`: which key a line in the chat is about. */
    private fun keyName(p: Provider) = settings.activeKey(p)?.let { "${p.label} key \"${it.label}\"" } ?: "${p.label} (no key)"

    private fun noteKeyWorked(p: Provider) {
        settings.activeKey(p)?.let { settings.noteKeyHealth(p, it.id, true, "answered a request") }
    }

    /**
     * A refused key or a used-up quota is held against the key; a model that is gone or slow is not (the key test says which models fail). The key is put aside until its limit lifts
     * (the day's reset, a minute for a rate limit, a day for a refused key), and when the provider has another key (up to five, one per account) that one is used from now on.
     * True when another key took over: the same model is worth trying again at once.
     */
    private fun noteKeyFailed(p: Provider, e: LlmException): Boolean {
        if (!(e.keyRejected || e.quota)) return false
        val failed = settings.activeKey(p) ?: return false
        settings.noteKeyHealth(p, failed.id, false, e.brief)
        val until = when {
            e.daily != null && e.daily.resetAt > now -> e.daily.resetAt
            e.keyRejected -> now + KEY_REFUSED_REST_MS
            else -> now + KEY_LIMIT_REST_MS
        }
        settings.restKey(p, failed.id, until)
        val next = settings.rotateKey(p, now) ?: return false
        jarvis.conversation.addDecision("${p.label} key \"${failed.label}\" is out of limit for now; using \"${next.label}\".")
        return true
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
            maxCalls = when (kind) { RunKind.QUICK -> QUICK_CALLS; RunKind.DEEP -> DEEP_CALLS; RunKind.WAKE -> WAKE_CALLS },
            allowPrivate = settings.allowPrivate(model.provider),
            confirm = confirm,
            onDecision = { jarvis.conversation.addDecision(it) },
            onStep = { working.value = it },
            onTrace = { if (!quiet) trace(it) },
            // A quick request should not wait minutes on a model that is not answering (it is replaced by the next one); a deep one may think longer.
            modelTimeoutMs = if (taskClass == TaskClass.LIGHT) LIGHT_TIMEOUT_MS else HEAVY_TIMEOUT_MS,
            kind = kind,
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
        if ((source == Source.TEXT || source == Source.NOTIFICATION) && result.text.isNotBlank()) jarvis.conversation.add(Message.JARVIS, result.text)
        if (source != Source.WAKE) jarvis.conversation.addRoute(routeCaption(model, taskClass, result))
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
        if (settings.waiting().isNotEmpty()) return copyWaiting(interactive = true)
        val note = host.handOff(prompt, interactive = true)
        settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(prompt), now))
        jarvis.conversation.addRoute("copied for Gemini · carry on there; I will look at memory when you are back")
        scheduleFollowUp()
        return note
    }

    /**
     * Copies everything waiting for Gemini as one bundle and opens Gemini ([interactive]: the app is in front; else a notification carries the tap). What was copied is now sent, not
     * waiting: it is remembered so memory is read afterwards ([checkHandOffs]). With nothing waiting, it just opens Gemini. Returns one line to tell the person.
     */
    fun copyWaiting(interactive: Boolean, target: GeminiTarget = GeminiTarget.DEFAULT): String {
        val host = handOffHost ?: return "This device cannot open Gemini."
        val items = HandOff.bundled(settings.waiting(), jarvis.agent.clock.nowForPrompt())
        if (items.isEmpty()) return host.openGemini(interactive, target)
        val note = host.handOff(HandOff.bundle(items, jarvis.agent.clock.nowForPrompt()), interactive, target)
        items.forEach { settings.addPendingHandOff(PendingHandOff(it.text, now)) }
        settings.removeWaiting(items)
        val left = settings.waiting().size
        jarvis.conversation.addRoute("copied for Gemini · ${items.size} request${if (items.size == 1) "" else "s"} · carry on there; I will look at memory when you are back" + if (left > 0) " · $left more waiting" else "")
        scheduleFollowUp()
        return note + if (left > 0) " $left more are still waiting." else ""
    }

    /** The "Gemini" button next to Send, and the pinned bar: the typed words go to Gemini at once, with everything else that waits. */
    fun askGeminiNowAsync(text: String, done: (String) -> Unit = {}) {
        val t = text.trim()
        if (t.isEmpty()) return
        jarvis.scope.launch {
            val note = try {
                runLock.withLock {
                    val id = capture(t, Source.TEXT)
                    addToTray(t, Source.TEXT, "the person chose Gemini for this", emptyList(), id)
                    copyWaiting(interactive = true)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Could not hand it to Gemini: ${e.message ?: e::class.simpleName}"
            }
            done(note)
        }
    }

    /** "Ask Gemini" with nothing pending: opens a new Gemini chat. */
    fun openGeminiEmpty(): String = copyWaiting(interactive = true)

    /** Drops one waiting request (the person does not want it offloaded), and says so in the chat. */
    fun dropWaiting(id: String) {
        settings.waiting().firstOrNull { it.id == id }?.let { jarvis.conversation.addRoute("dropped from the Gemini tray · ${it.text.take(60)}") }
        settings.dropWaiting(id)
    }

    /**
     * Keep trying to offload: what still waits for Gemini is put in front of the person again, as one card with the whole bundle, each time the app opens (not again while that same card is
     * the latest one). Nothing is dropped by age.
     */
    internal fun remindTray() {
        val items = settings.waiting()
        if (items.isEmpty() || !settings.offloadFirst || handOffHost == null) return
        val nowLocal = jarvis.agent.clock.nowForPrompt()
        val bundle = HandOff.bundle(HandOff.bundled(items, nowLocal), nowLocal)
        if (jarvis.conversation.messages.value.lastOrNull { it.isHandOff }?.text == bundle) return
        jarvis.conversation.addRoute("${items.size} still waiting for Gemini")
        jarvis.conversation.addHandOff(bundle)
    }

    private fun addToTray(text: String, source: Source, why: String, saved: List<String>, captured: String?) {
        settings.addWaiting(TrayItem("t$now-${kotlin.random.Random.nextInt(10_000)}", text, now, source, why, saved, captured))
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
        for (model in order.take(3)) {
            val allowPrivate = settings.allowPrivate(model.provider)
            val candidates = EditCandidates.build(ws, searchHere(text, allowPrivate, limit = 8), allowPrivate)
            val profile = profileFromWorkingSet() ?: emptyMap()
            val system = SkillKit.compose(
                Lane.EDIT, ws?.tz ?: clock.zoneName(), EditLane.profileText(profile), clock.nowForPrompt(), 1, thirdParty = model.provider.thirdParty,
                known = EditCandidates.render(candidates, clock::describe),
            )
            val plan = try {
                editLane.decide(model, system, history(text).takeLast(EDIT_HISTORY), text, EDIT_TIMEOUT_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: LlmException) {
                JarvisLog.w("Memory", "edit lane: ${model.provider.label} failed: ${e.brief}")
                noteKeyFailed(model.provider, e)
                continue
            }
            noteKeyWorked(model.provider)
            settings.setLastWorking(TaskClass.LIGHT, model)
            return when (plan) {
                is EditPlan.Reply -> replied(plan.text, source, model, wrote = false)
                is EditPlan.Offload -> offload(text, source, "deep: ${plan.reason}", captured = capture(text, source))
                is EditPlan.Act -> act(plan.calls, candidates, text, source, model, ws)
                is EditPlan.Note -> note(text, source, model, plan.why)
            }
        }
        return offload(text, source, "offloaded first: no model could read the request", captured = capture(text, source))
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
        jarvis.conversation.add(Message.JARVIS, GeminiDrive.replyLine(body))
        jarvis.conversation.addRoute("read from Gemini ${if (web) "on the web" else "in the app"} · not saved · ${body.length} characters")
        JarvisLog.i("GeminiReply", "shown in the chat (${body.length} characters)")
    }

    /** 13/6.1 What the Gemini helper did (its one-line summary, or why it stopped), as a caption in the chat; the notification says it too. No model request, nothing saved. */
    fun geminiHelperSaid(line: String) {
        if (line.isBlank()) return
        jarvis.conversation.addRoute("Gemini helper · " + line.trim())
    }

    /** 11/3.2: opens the Gemini app and starts Gemini Live. */
    fun talkInGemini(): String = handOffHost?.talkInGemini() ?: "This device cannot open Gemini."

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
        val writes = EditWrites(graph, queue, jarvis.agent.clock, { now }, tz)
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
                    lines += if (showScreen(name)) "Opened ${Screens.label(Screens.parse(name)!!)}." else "I do not have a screen called “$name”."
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
            val applied = writes.apply(call, byId, currentWorkingSet()?.intentions.orEmpty()) {
                captured ?: capture(text, source, idWhenQueued = true).also { captured = it }
            }
            lines += applied.text
            if (applied.ok) {
                wrote = true
                if (applied.queued) queued = true
                applied.planned?.let { patchPlanned(it); armExact(it) }
                applied.cancelled?.let { dropPlanned(it); jarvis.agent.timedReminders.cancelForAbout(it) }
                applied.reported?.let { (id, outcome) -> patchReported(id, outcome) }
                jarvis.conversation.addDecision("Saved: " + applied.text)
            }
        }
        if (wrote) {
            planNextWake()
            // What was patched is confirmed by reading memory again, unless a write is waiting in the queue (the read would not show it yet).
            if (!queued) refreshWorkingSet()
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
        if (!settings.neo4jConfigured || !settings.graphReady) return@withLock EditNowResult(false, "Your memory is not connected, so nothing was changed.")
        val made = applyCalls(calls, candidates, "", Source.TEXT, currentWorkingSet())
        EditNowResult(made.wrote, made.lines.joinToString(" "))
    }

    private fun tool(name: String, vararg args: Pair<String, String>) = ToolCall("tap", name, JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) }))

    /** A tick on Today: [outcome] is done, skipped, partial or missed. The item's reminder ends with done or skipped. */
    suspend fun tick(item: Candidate, outcome: String = "done"): EditNowResult =
        editNow(listOf(tool(EditTools.MARK, "id" to item.id, "outcome" to outcome, "note" to "$outcome, from Today")), listOf(item))

    /** "Later" on Today: the item's step moves to [atMs] (a time from [LaterChoices]). */
    suspend fun later(item: Candidate, atMs: Long): EditNowResult =
        editNow(listOf(tool(EditTools.POSTPONE, "id" to item.id, "until_ms" to atMs.toString(), "reason" to "moved from Today")), listOf(item))

    /** "Cancel reminder" on Today: the item stays, its planned step ends. */
    suspend fun cancelReminder(item: Candidate): EditNowResult =
        editNow(listOf(tool(EditTools.CANCEL_TALK, "id" to item.id)), listOf(item))

    /** The cache shows how an item went at once: a routine is reported, a done deadline leaves the list. The next read confirms. */
    private fun patchReported(id: String, outcome: String) {
        val ws = workingSet.value ?: return
        val routines = ws.list("routines").map { o -> if (o.str("id") == id) JsonObject(o + ("reported" to JsonPrimitive(outcome))) else o }
        val deadlines = ws.list("deadlines").filterNot { outcome == "done" && it.str("id") == id }
        workingSet.value = ws.copy(sections = JsonObject(ws.sections + ("routines" to JsonArray(routines)) + ("deadlines" to JsonArray(deadlines))))
    }

    /** The cache shows a re-timed or new step at once; the next read of memory confirms it. */
    private fun patchPlanned(i: com.kbhatiya999.jarvis.core.memory.local.Intention) {
        val ws = workingSet.value ?: return
        workingSet.value = ws.copy(intentions = (ws.intentions.filterNot { it.aboutId == i.aboutId } + i).sortedBy { it.dueMs })
    }

    /** 12/4.1 A reminder the person asked for also gets an exact phone timer: it speaks at that time whatever the limits are, and the planner leaves the step alone. */
    private fun armExact(i: com.kbhatiya999.jarvis.core.memory.local.Intention) {
        if (i.action != "remind") return
        jarvis.agent.timedReminders.armForStep(i.reason.ifBlank { i.about }, i.dueMs, i.moveId, i.aboutId)
    }

    private fun dropPlanned(aboutId: String) {
        val ws = workingSet.value ?: return
        workingSet.value = ws.copy(intentions = ws.intentions.filterNot { it.aboutId == aboutId })
    }

    /** An edit lane answer: into the chat for a typed request, with its caption (what ran, and that it was one quick request). */
    private fun replied(text: String, source: Source, model: ModelRef, wrote: Boolean): Answer {
        if ((source == Source.TEXT || source == Source.NOTIFICATION) && text.isNotBlank()) jarvis.conversation.add(Message.JARVIS, text)
        jarvis.conversation.addRoute("ran here on ${model.provider.label} ${model.id} · quick edit · 1 request" + if (wrote) " · saved" else "")
        return Answer.Replied(text, wrote)
    }

    /**
     * Offload first: the request waits in the tray with the others, and the person is given the way to send them: a card in the chat for a typed request (carrying the whole bundle, so one
     * tap offloads everything pending), a copied bundle and an "Open Gemini" notification for a spoken one. Jarvis stays on top: it reads memory afterwards and says what changed.
     */
    private fun offload(text: String, source: Source, why: String, saved: List<String> = emptyList(), captured: String? = null): Answer {
        if (handOffHost == null) return Answer.UseVoice("this device cannot open Gemini")
        addToTray(text, source, why, saved, captured)
        val now = jarvis.agent.clock.nowForPrompt()
        jarvis.conversation.addHandOff(HandOff.bundle(HandOff.bundled(settings.waiting(), now), now))
        if (source == Source.TEXT || source == Source.NOTIFICATION) return Answer.HandOffCard(HandOff.bundle(HandOff.bundled(settings.waiting(), now), now))
        // A spoken request: nobody can tap a card now, so copy the bundle and offer an "Open Gemini" notification.
        return Answer.HandedOff(copyWaiting(interactive = false))
    }

    private fun handOff(text: String, source: Source, why: String, saved: List<String> = emptyList(), captured: String? = null): Answer =
        offload(text, source, why, saved, captured)

    private fun defer(text: String, source: Source, reason: String): Answer {
        settings.setDeferred(settings.deferred() + DeferredRequest(text, source, now))
        // Free quota is per key, and the other keys of a provider were tried before this (see noteKeyFailed): what is left to say is that they are all used up.
        val hint = if ("quota" in reason) " Every saved key is out of limit for now; another account's key (up to $MAX_KEYS per provider) would add its own." else ""
        jarvis.conversation.addDecision("Waiting: $reason. I will try again when the app opens; nothing was saved.$hint")
        return Answer.Deferred(reason)
    }

    /** The app came to the front: run what was waiting, and see what the Gemini app did since a hand-off. */
    fun onAppOpened() {
        if (!enabled) return
        jarvis.scope.launch {
            try {
                flushQueue()
                refreshIfStale(5 * 60_000L)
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
                "MATCH (e:Event) WHERE e.at >= datetime({epochMillis: \$ms}) AND e.type <> 'observation' AND (e.by IS NULL OR NOT e.by STARTS WITH 'phone') " +
                    "RETURN e.type AS type, e.title AS title ORDER BY e.at LIMIT 6",
                buildJsonObject { put("ms", since) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        when {
            r.rows.isNotEmpty() -> {
                val titles = r.strings("title").joinToString("; ") { it.take(140) }
                jarvis.conversation.addDecision("Since the hand-off, memory has ${r.rows.size} new entr${if (r.rows.size == 1) "y" else "ies"}: $titles")
                settings.clearPendingHandOffs()
                refreshWorkingSet()
            }
            now - since > HANDOFF_WAIT_MS -> {
                jarvis.conversation.addDecision("Nothing new in memory since the hand-off to Gemini (${jarvis.agent.clock.describe(since)}). Did you paste and send it?")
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
        morning = jarvis.active.morningPlan,
        eveningHour = if (jarvis.active.eveningLookBack) jarvis.active.eveningHour else null,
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

    /** Arms the one wake timer for the next look around (or cancels it when speaking up is off). Cheap: no reads. */
    fun planNextWake() {
        val ws = currentWorkingSet()
        var plan = WakePlanner.next(now, ws, wakeRules(), settings.wakeLog(), settings.quietUntil, settings.geminiQuotaUntil, jarvis.agent.clock, jarvis.agent.timedReminders.exactMoveIds())
        nightSortAt(ws)?.let { night -> if (plan != null && night < plan.at) plan = WakePlan(night, WakeReason.NIGHT_SORT) }
        val existing = jarvis.agent.pending().firstOrNull { it.id == WakeFeature.TIMER }
        if (plan == null) {
            if (existing != null) jarvis.agent.cancel(WakeFeature.TIMER)
        } else if (existing == null || existing.at != plan!!.at || existing.payload != plan!!.payload()) {
            jarvis.agent.schedule(WakeFeature.TIMER, plan!!.at, plan!!.payload())
        }
        nextWake.value = plan
    }

    /**
     * Jarvis woke on its own: it reads what it knows again, checks it may speak, makes sure a planned talk still stands (Gemini may have moved it),
     * and lets the quick side decide what, if anything, is worth raising. Speaking up becomes a voice talk; silence is logged. Always re-arms.
     */
    suspend fun wake(plan: WakePlan): com.kbhatiya999.jarvis.core.agent.Outcome = runLock.withLock {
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
        JarvisLog.i("Wake", "woke: ${plan.reason.name.lowercase()}" + (plan.aboutId?.let { " about $it" } ?: ""))
        try {
            proactiveHost?.snapshot()?.let { senseChanged(it) }
            flushQueue()
            val ws = refreshWorkingSet() ?: currentWorkingSet()
            val senses = proactiveHost?.senses()
            if (plan.reason == WakeReason.NIGHT_SORT) {
                if (senses != null && !senses.notes.contains(CHARGING)) return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("night sorting waits for the charger")
                if (senses != null && !senses.notes.contains(UNMETERED)) return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("night sorting waits for Wi-Fi")
                runWake(WakeSituation.describe(plan, ws, now, clock, senses, settings.pendingHandOffs(), log), deep = true)?.let { if (it.wrote) refreshWorkingSet() }
                return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("sorted what was unsorted during the night")
            }
            WakePlanner.mustStayQuiet(now, wakeRules(), log, settings.quietUntil, settings.geminiQuotaUntil, clock)?.let {
                return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("woke (${plan.reason.name.lowercase()}) but stayed quiet: $it")
            }
            if (plan.reason == WakeReason.PLANNED && ws != null && ws.intentions.none { it.aboutId == plan.aboutId && it.dueMs <= now + 10 * 60_000L }) {
                return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("the talk planned about ${plan.aboutId} was moved, done or cleared since")
            }
            val started = now
            // A talk that could not be spoken is tried again with the words it already has: asking a model again costs a request every time (on a free plan, a share of the day's few)
            // and may say something else.
            val replay = log.pendingTalk?.takeIf { plan.reason == WakeReason.RETRY && now - log.pendingTalkAt < RETRY_TALK_MAX_AGE_MS }
            val result = if (replay != null) null else runWake(WakeSituation.describe(plan, ws, now, clock, senses, settings.pendingHandOffs(), log), deep = false)
                ?: return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent("no model could think it through now")
            if (result?.wrote == true) refreshWorkingSet()
            result?.quietUntil?.let { setQuietUntil(it) }
            val spoken = (replay ?: result?.spoken)?.trim()?.takeIf { it.isNotEmpty() }
            if (spoken == null) {
                JarvisLog.i("Wake", "stayed quiet: ${result?.quiet}")
                settings.saveWakeLog(settings.wakeLog().copy(pendingTalk = null, pendingTalkAt = 0, waitTries = 0))
                return@withLock com.kbhatiya999.jarvis.core.agent.Outcome.Silent(result?.quiet ?: "nothing worth raising")
            }
            val about = if (replay != null) log.pendingTalkAbout else plan.aboutId
            settings.saveWakeLog(settings.wakeLog().copy(
                day = day, spokenToday = log.spokenToday + 1, lastSpokeAt = now,
                pendingTalkMove = if (replay != null) null else lastTalkMove(started), pendingTalkAbout = about,
                // A retry is the same talk again: the count of tries goes on (and ends); a new talk starts it over.
                waitTries = if (plan.reason == WakeReason.RETRY) log.waitTries else 0,
                pendingTalk = spoken, pendingTalkAt = if (replay != null) log.pendingTalkAt else now,
            ))
            JarvisLog.i("Wake", "speaking up (${spoken.length} chars)" + if (replay != null) ", the same talk again" else "")
            // A talk about a private thing may be kept off the speaker, and what a notification shows is then not the thing itself.
            val isPrivate = ws?.intentions?.firstOrNull { it.aboutId == about }?.let { it.visibility != "normal" } == true
            val voiceOk = !isPrivate || when (jarvis.active.privateAloud) {
                com.kbhatiya999.jarvis.core.ActiveMode.PRIVATE_NEVER -> false
                com.kbhatiya999.jarvis.core.ActiveMode.PRIVATE_HEADPHONES -> senses?.headphones == true
                else -> true
            }
            com.kbhatiya999.jarvis.core.agent.Outcome.Speak(
                prompt = com.kbhatiya999.jarvis.core.Prompts.wakeTalk(spoken, clock.nowForPrompt()),
                cue = "(You are starting this conversation: say it now.)",
                fallbackTitle = "Jarvis", fallbackText = spoken, source = WAKE_SOURCE,
                why = "woke: ${plan.reason.name.lowercase()}", proactive = true,
                voiceOk = voiceOk, notifyText = if (isPrivate && !voiceOk) "Something private for you. Tap Talk to hear it." else null,
            )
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
        for (model in order.take(3)) {
            try {
                val r = runtime.run(
                    request = if (deep) "(It is night: sort what is unsorted.)" else "(You woke on your own. Look at the situation and decide.)",
                    model = model,
                    nowLocal = jarvis.agent.clock.nowForPrompt(),
                    maxCalls = if (deep) DEEP_CALLS else WAKE_CALLS,
                    allowPrivate = settings.allowPrivate(model.provider),
                    onDecision = { jarvis.conversation.addDecision(it) },
                    modelTimeoutMs = if (deep) HEAVY_TIMEOUT_MS else LIGHT_TIMEOUT_MS,
                    kind = if (deep) RunKind.DEEP else RunKind.WAKE,
                    known = knownFor(model),
                    profileOverride = profileFromWorkingSet(),
                    wake = situation,
                )
                noteKeyWorked(model.provider)
                settings.setLastWorking(taskClass, model)
                return r
            } catch (e: CancellationException) {
                throw e
            } catch (e: LlmException) {
                JarvisLog.w("Wake", "model failed: ${e.brief}")
                noteKeyFailed(model.provider, e)
                if (e.quota && model.provider == Provider.GEMINI) markGeminiQuota()
            } catch (e: GraphException) {
                noteGraphError(e)
                if (e.unreachable) graphDownAt = now
                return null
            }
        }
        return null
    }

    /** The talk the wake turn just logged (the Move it wrote), so what happened after speaking can be recorded on it. */
    private suspend fun lastTalkMove(since: Long): String? = try {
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
        queue.add(com.kbhatiya999.jarvis.core.memory.local.QueuedWrite(
            "outcome:$move:$outcome", "outcome",
            "MATCH (m:Move {id: \$id}) SET m.outcome = CASE WHEN m.outcome = 'pending' THEN \$outcome ELSE m.outcome END, m.seen_by = 'phone' RETURN m.id AS id",
            buildJsonObject { put("id", move); put("outcome", outcome) }, now,
        ))
    }

    /**
     * A talk Jarvis started has ended. [userSpoke]: the person answered (the talk got somewhere); otherwise it was ignored, and the phone backs off.
     * The outcome goes on the talk's Move, what Jarvis knows is read again, and the next wake is re-planned from it.
     */
    fun talkEnded(userSpoke: Boolean) {
        val log = settings.wakeLog()
        settings.saveWakeLog(log.copy(ignoredInARow = if (userSpoke) 0 else log.ignoredInARow + 1, pendingTalkMove = null, waitTries = 0, pendingTalk = null, pendingTalkAt = 0))
        log.pendingTalkMove?.let { recordTalkOutcome(it, if (userSpoke) "acted" else "ignored") }
        JarvisLog.i("Wake", "talk ended: " + if (userSpoke) "answered" else "no answer")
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

    /** Jarvis wanted to talk but could not (busy, locked, active mode off): offered as a notification it can be answered from, and tried once more later. */
    private fun undelivered(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak) {
        val log = settings.wakeLog()
        log.pendingTalkMove?.let { recordTalkOutcome(it, "unknown") }
        when (jarvis.active.ifCannotSpeak) {
            // Wait for a good moment: nothing is shown, the talk is tried again every quarter hour, up to eight times (with the same words: no model is asked again).
            com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_WAIT -> settings.saveWakeLog(log.copy(
                spokenToday = (log.spokenToday - 1).coerceAtLeast(0), pendingTalkMove = null,
                retryAt = if (log.waitTries < MAX_WAIT_TRIES) now + RETRY_MS else 0L, waitTries = log.waitTries + 1,
            ))
            // Drop it: it is not shown and not tried again.
            com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_DROP -> settings.saveWakeLog(log.copy(spokenToday = (log.spokenToday - 1).coerceAtLeast(0), pendingTalkMove = null, retryAt = 0))
            // A notification it can be answered from, and one more try later.
            else -> {
                jarvis.conversation.addJarvis(o.fallbackText)
                jarvis.conversation.save()
                proactiveHost?.offerTalk(o.fallbackText, o.notifyText ?: o.fallbackText) ?: jarvis.platform.notify(o.fallbackTitle, o.notifyText ?: o.fallbackText)
                // One more try later, with the same words; a retry that cannot speak either does not ask for another (the notification stays).
                settings.saveWakeLog(log.copy(
                    spokenToday = (log.spokenToday - 1).coerceAtLeast(0),
                    retryAt = if (log.waitTries == 0) now + RETRY_MS else 0L, waitTries = log.waitTries + 1,
                    pendingTalkMove = null,
                ))
            }
        }
        planNextWake()
    }

    /** A reply typed into a notification: it runs like any request, and the answer comes back as a notification (or a hand-off to copy for Gemini). */
    suspend fun replyFromNotification(text: String) {
        val words = text.trim()
        if (words.isEmpty()) return
        jarvis.conversation.createWriter().apply { addUser(words); closeTurn() }
        val log = settings.wakeLog()
        if (log.pendingTalkMove != null || log.retryAt > 0) settings.saveWakeLog(log.copy(ignoredInARow = 0, retryAt = 0))
        when (val a = ask(words, Source.NOTIFICATION)) {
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
        val talk = jarvis.conversation.undigested()
        if (talk.none { it.fromUser } || !settings.neo4jConfigured || !settings.graphReady) return@withLock false
        val usable = usableProviders()
        val model = fallbackOrder(TaskClass.LIGHT, background = true).firstOrNull { it.provider in usable } ?: return@withLock false
        val transcript = talk.joinToString("\n") { (if (it.fromUser) "User: " else "Jarvis: ") + it.text.trim().take(600) }.takeLast(DIGEST_MAX_CHARS)
        val r = try {
            runtime.run(
                request = SkillText.digest(transcript), model = model, nowLocal = jarvis.agent.clock.nowForPrompt(), maxCalls = QUICK_CALLS,
                allowPrivate = settings.allowPrivate(model.provider), onDecision = { jarvis.conversation.addDecision(it) },
                modelTimeoutMs = LIGHT_TIMEOUT_MS, kind = RunKind.QUICK, known = knownFor(model), profileOverride = profileFromWorkingSet(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is LlmException) noteKeyFailed(model.provider, e)
            JarvisLog.w("Memory", "digest not run: ${(e as? LlmException)?.brief ?: e.message}")
            return@withLock false
        }
        // Done either way (a digest that wanted the deep side leaves the raw words for it): it is never run twice on the same lines.
        jarvis.conversation.markDigested(talk.map { it.uid }.toSet())
        jarvis.conversation.trim(now - TRIM_AGE_MS)
        if (r.wrote) refreshWorkingSet()
        JarvisLog.i("Memory", "digested ${talk.size} line(s): " + if (r.wrote) "kept something" else "nothing to keep")
        true
    }

    /**
     * The phone noticed something (the screen, a call, Do Not Disturb): the graph's State slots follow, coarse and rate-limited, through the
     * queue. Both Jarvises read them; the raw signal never leaves the phone.
     */
    fun senseChanged(s: com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot) {
        if (!settings.neo4jConfigured || !settings.graphReady) return
        val writes = com.kbhatiya999.jarvis.core.memory.local.SenseWriter.plan(s, settings.senseMarks(), now) { com.kbhatiya999.jarvis.core.memory.local.Capture.newId() }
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
    fun sortInGemini(): String {
        addToTray(SORT_REQUEST, Source.TEXT, "deep: sorting what was captured", emptyList(), null)
        return copyWaiting(interactive = true)
    }

    /** After a spoken request went to the Gemini app: look again in a while, and tell the person what changed. */
    private fun scheduleFollowUp() {
        settings.saveWakeLog(settings.wakeLog().copy(followUpAt = now + FOLLOW_UP_MS))
        planNextWake()
    }

    // ---- the journal and the screens (09/2.2, 09/2.3)

    /** What a journal write came to: [text] says it honestly (saved, waiting to be sent, or not saved and why). */
    data class JournalResult(val ok: Boolean, val text: String, val queued: Boolean = false, val id: String? = null)

    private var lastJournal: Triple<String, Long, String>? = null

    /** Why a journal entry cannot be written now (the memory is not connected), or null. Checked at once, before anything asynchronous, so a caller can answer without waiting. */
    fun journalBlocker(): String? =
        if (!settings.neo4jConfigured || !settings.graphReady) "Your memory is not connected yet, so nothing was written to the journal." else null

    /**
     * Writes one journal entry, no model: the person's own words with the phone's clock, through the skill's own `shape.journal` ([Templates]). Secret-shaped words are not kept (as in
     * [com.kbhatiya999.jarvis.core.memory.local.Capture]). The same words twice within two minutes are one entry (a voice model may call the tool twice). An unreachable memory keeps the
     * entry in the outbox, and the screen shows it as waiting. [visibility] is `private`, or `vault` (typed in the Journal screen only). Sorting is Gemini's, never the phone's.
     */
    suspend fun journal(text: String, mood: List<String> = emptyList(), visibility: String = "private", source: String = "app"): JournalResult {
        val words = text.trim()
        if (words.isEmpty()) return JournalResult(false, "There was nothing to write in the journal.")
        journalBlocker()?.let { return JournalResult(false, it) }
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
            journalEntries.value = JournalReader.merge(entries, queue.items())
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
    fun sortJournalInGemini(): String {
        addToTray(JOURNAL_SORT_REQUEST, Source.TEXT, "deep: sorting the journal", emptyList(), null)
        return copyWaiting(interactive = true)
    }

    /** The screen the app was last asked to show ("open the journal" by voice or typing); the app clears it with [screenRequestHandled] once it has gone there. */
    val screenRequest = com.kbhatiya999.jarvis.core.Watchable<ScreenRequest?>(null)
    private var screenRequestId = 0L

    /** Asks the app to show [name] (chat, today, journal, settings, or a way of saying one). False when it is not a screen the app has. */
    fun showScreen(name: String): Boolean {
        val screen = Screens.parse(name) ?: return false
        screenRequest.value = ScreenRequest(screen, ++screenRequestId)
        return true
    }

    fun screenRequestHandled(request: ScreenRequest) {
        if (screenRequest.value == request) screenRequest.value = null
    }

    // ---- the voice model's function

    /** `ask_jarvis` from a Live session: the answer goes back to the voice model, which speaks it. */
    fun askFromVoice(request: String, reply: (JsonObject) -> Unit) {
        jarvis.scope.launch {
            val answer = try {
                ask(request, Source.VOICE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Answer.Failed(e.message ?: e::class.simpleName ?: "error")
            }
            reply(when (answer) {
                is Answer.Replied -> result(answer.text + if (answer.wrote) " (Saved to memory.)" else "")
                is Answer.HandedOff -> result("${answer.note} Tell the user in a few words: it is copied for Gemini, open Gemini, start a Task chat and paste. It is not done until they do.")
                is Answer.HandOffCard -> result("The request is on the chat screen with a button that copies it for the Gemini app. Tell the user in a few words to tap it. It is not done until they do.")
                is Answer.UseVoice -> error("Memory is not used for this (${answer.reason}). Answer from what you know, and do not say anything was saved.")
                is Answer.Deferred -> error("Memory can't be reached now (${answer.reason}); the request is queued. Tell the user it was not saved yet.")
                is Answer.Failed -> error("Memory failed: ${answer.message}. Tell the user nothing was saved.")
            })
        }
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

    /** `hand_to_gemini` from a Live session: never says it is done unless it was; the result tells the voice model exactly what to say. */
    fun handToGeminiFromVoice(topic: String, reply: (JsonObject) -> Unit) {
        if (topic.isBlank()) return reply(error("There is nothing to hand over: ask what they want to talk about."))
        jarvis.scope.launch {
            val note = try {
                handToGeminiNow(topic)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                reply(error("Could not hand it over (${e.message ?: e::class.simpleName}). Tell the user nothing was handed over."))
                return@launch
            }
            reply(
                if (note == null) error("This phone cannot open Gemini. Tell the user nothing was handed over.")
                else result("$note Gemini is NOT open yet: they tap the notification to open it, then start a Task chat and paste. Say that in a few words, then end the conversation. Never say Gemini is open."),
            )
        }
    }

    private fun result(text: String) = JsonObject(mapOf("result" to JsonPrimitive(text)))
    private fun error(text: String) = JsonObject(mapOf("error" to JsonPrimitive(text)))

    // ---- signing in to Aura (the screen opens the browser; the redirect comes back through finishSignIn)

    /** Finds out how to sign in at the MCP address and returns the page to open in a browser, or an error to show. */
    fun startSignIn(done: (url: String?, error: String?) -> Unit) {
        val address = settings.mcpUrl
        if (address.isBlank()) return done(null, "Enter the MCP address first.")
        jarvis.scope.launch {
            try {
                done(oauth.beginSignIn(address), null)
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
                jarvis.conversation.addRoute("Gemini wrote to your memory: the connector and the skill work")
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
                done(MemoryExport.run(graph, includePrivate, jarvis.agent.clock.nowForPrompt(), progress = progress), null)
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
                val export = MemoryExport.run(graph, includePrivate = true, exportedAt = jarvis.agent.clock.nowForPrompt(), progress = progress, includeSystem = true)
                progress("Checking the copy against the database")
                done(BackupResult(export, BackupCheck.verify(graph, export.json)), null)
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
                val outcome = MemoryErase.run(graph, gates, typed, progress)
                if (outcome.ok) {
                    settings.graphLayout = MemorySchema.Layout.EMPTY.name
                    settings.graphReady = false
                    settings.convertDone = false
                    jarvis.conversation.addRoute("The database was emptied after a verified backup. Next: set up memory, then convert the backup.")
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
                done(ConversionChecks.run(graph), null)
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
                done(ConversionChecks.restoreCarried(graph), null)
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
                MemoryConvert.retireStaging(graph)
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
                done(MemoryConvert.readiness(graph), null)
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
                val status = MemoryConvert.status(graph)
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
                val report = MemoryConvert.run(graph, plan, convertStamp(), progress)
                if (report.ok) {
                    settings.convertStage = ConvertStage.FORMING.name
                    jarvis.conversation.addRoute(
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
                val state = MemorySchema.state(graph)
                settings.graphConnected = true
                settings.graphReady = state.ready
                settings.graphLayout = state.layout.name
                if (state.layout == MemorySchema.Layout.JARVIS) upgradeSchema()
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
        val before = MemorySchema.state(graph)
        if (before.foreign) {
            settings.graphLayout = before.layout.name
            "Setup refused: this database already holds ${before.nodes} nodes in another layout. Nothing was changed."
        } else {
            val n = MemorySchema.apply(graph)
            settings.graphConnected = true
            settings.graphReady = true
            settings.graphLayout = MemorySchema.Layout.JARVIS.name
            settings.schemaVersion = MemorySchema.VERSION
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
        return (ModelCatalog.listed(settings.customModels).filter { it.provider == p && (it.id in used || it.id in free) }.map { it.id }).distinct()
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
            val client = chatOverride ?: OpenAiCompatClient(http) { if (it == p) secret else null }
            progress("Reading the models this key can see…")
            val listing = if (chatOverride == null) (client as OpenAiCompatClient).listModels(p) else null
            val listed = listing?.exceptionOrNull() as? LlmException
            val inList = listing?.getOrNull()?.toSet()
            val results = ArrayList<PingResult>()
            if (listed?.keyRejected == true) {
                models.forEach { results += PingResult(it, false, PingKind.KEY, listed.brief, 0, now) }
            } else {
                for ((i, m) in models.withIndex()) {
                    progress("Testing $m (${i + 1} of ${models.size})…")
                    val pinged = KeyPing.model(client, ModelRef(p, m), { now })
                    // A model the provider does not list at all is the likeliest reason it fails: say so.
                    val r = if (!pinged.ok && inList != null && m !in inList) pinged.copy(note = pinged.note + " · not in this provider's model list") else pinged
                    results += r
                    settings.setPingResults(p, keyId, results.toList())
                    if (r.kind == PingKind.KEY) {
                        // The key is refused: the rest would fail the same way.
                        models.drop(i + 1).forEach { results += PingResult(it, false, PingKind.KEY, r.note, 0, now) }
                        break
                    }
                }
            }
            settings.setPingResults(p, keyId, results)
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
        val client = chatOverride ?: OpenAiCompatClient(http) { if (it == m.provider) secret else null }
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
            val n = MemorySchema.upgrade(graph, settings.schemaVersion)
            settings.schemaVersion = MemorySchema.VERSION
            if (n > 0) JarvisLog.i("Memory", "schema brought to version ${MemorySchema.VERSION} ($n statements)")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "schema upgrade refused: ${e.message}")
        }
    }

    // ---- helpers

    /** The last few exchanges, so "done" after "check" makes sense. */
    private fun history(current: String): List<ChatMessage> {
        val msgs = jarvis.conversation.messages.value.filter { it.role == Message.USER || it.role == Message.JARVIS }
        val trimmed = if (msgs.lastOrNull()?.let { it.fromUser && it.text == current } == true) msgs.dropLast(1) else msgs
        return trimmed.takeLast(8).map { if (it.fromUser) ChatMessage.User(it.text) else ChatMessage.Assistant(it.text) }
    }

    companion object {
        private const val LIGHT_TIMEOUT_MS = 45_000L
        /** Graph calls a run may make: the quick side, the deep side, a wake. */
        const val QUICK_CALLS = 8
        const val DEEP_CALLS = 12
        const val WAKE_CALLS = 6
        private const val HEAVY_TIMEOUT_MS = 90_000L
        private const val QUOTA_PAUSE_MS = 30 * 60_000L
        /** The edit lane: how long its one request may take, and how many chat lines it sees (enough for "move that to later"). */
        private const val EDIT_TIMEOUT_MS = 30_000L
        private const val EDIT_HISTORY = 4
        private const val JOURNAL_DUPLICATE_MS = 120_000L
        private const val JOURNAL_MAX_CHARS = 8_000
        private const val JOURNAL_STALE_MS = 5 * 60_000L

        /** How long a key is put aside after a rate limit with no reset time (a per-minute limit), and after the provider refused it (until the person fixes it). */
        private const val KEY_LIMIT_REST_MS = 60_000L
        private const val KEY_REFUSED_REST_MS = 24 * 3_600_000L
        private const val GRAPH_RETRY_MS = 2 * 60_000L
        private const val DEFER_MAX_AGE_MS = 24 * 3_600_000L
        private const val HANDOFF_WAIT_MS = 20 * 60_000L
        private const val TEST_WAIT_MS = 60 * 60_000L
        private const val RETRY_MS = 15 * 60_000L
        /** A talk that could not be spoken is only said again, with its old words, within this long. */
        private const val RETRY_TALK_MAX_AGE_MS = 2 * 3_600_000L
        /** How many free OpenRouter models a test the person asked for checks. */
        private const val FREE_TEST_MODELS = 2
        /** Models tried for one request before giving up: enough to get past a provider whose free plan cannot take the request to the next. */
        private const val MAX_TRIES = 8
        private const val MAX_WAIT_TRIES = 8
        private const val FOLLOW_UP_MS = 30 * 60_000L
        private const val NIGHT_SORT_PILE = 15
        private const val VOICE_CONTEXT_MAX = 2500
        private const val DIGEST_DELAY_MS = 60_000L
        const val JOURNAL_SORT_REQUEST = "Please sort my journal: read the entries that are not sorted yet, file what they teach, add a mood reading to each, and mark them sorted."
        const val SORT_REQUEST = "Please sort what I have told you lately: file each thing where it belongs, link it to what it came from, and mark it sorted."
        private const val DIGEST_MAX_CHARS = 6000
        private const val TRIM_AGE_MS = 30L * 86_400_000L
        /** What the phone's senses say when it charges (the night sort waits for it). */
        const val CHARGING = "charging"
        /** What they say on an unmetered network (Wi-Fi): the night sort waits for it too. */
        const val UNMETERED = "on Wi-Fi"
        /** The source name of a voice talk Jarvis started: the voice holder tells the memory when it ends. */
        const val WAKE_SOURCE = "wake"
    }
}

/** 10/6.1: words the model read as a journal entry, waiting for the person's answer. */
data class JournalAsk(val text: String, val mood: List<String>, val source: String, val at: Long)

/** 10/6.2: what the person answers to "journal entry?". */
enum class JournalChoice { PRIVATE, NORMAL, NOT_A_JOURNAL }
