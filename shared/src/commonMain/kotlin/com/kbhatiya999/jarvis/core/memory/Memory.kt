package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.LocalSearch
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
import com.kbhatiya999.jarvis.core.stage.CoachStageEvent
import com.kbhatiya999.jarvis.core.stage.StageEvents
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

    data class Failed(
        val message: String,
        val kind: com.kbhatiya999.jarvis.domain.KeyErrorKind? = null,
        val provider: String? = null,
    ) : Answer

    /** 16/6.3: it needs Gemini and goes there with its talk when the talk ends ([TalkHandOff]); nothing was copied yet. */
    data class WithTalk(val why: String) : Answer
}

/** 86/3.2, T20: Up to three choices; `recommended = -1` means no guess. `optionValues` is sent when tapped (e.g. code or id so duplicate titles don't ask again). */
data class VoiceChoices(
    val question: String,
    val options: List<String>,
    val recommended: Int,
    val why: String,
    val allowNone: Boolean = false,
    val allowType: Boolean = false,
    val expiresAtMs: Long? = null,
    val keptWords: String? = null,
    val optionValues: List<String> = options,
    /** 145/37.1 When set, a tap runs this instead of sending the words to a model. */
    val onPick: (() -> Unit)? = null,
)

/**
 * The memory feature of v3 (docs/v3/03-android-thin-client.md): routes each request that might need memory (run the Jarvis skill
 * here on a model, hand it to the Gemini app, answer from voice only, or wait) and runs it. Main thread only, like the rest of
 * [Jarvis]. Every routing choice is written to the chat as a decision line with its reason (Charter H1).
 */
class Memory internal constructor(
    internal val jarvis: Jarvis,
    graphOverride: GraphStore? = null,
    private val chatOverride: ChatClient? = null,
) {
    val settings = MemorySettings(jarvis.platform, { jarvis.apiKey.value }) { jarvis.saveApiKey(it) }.also { it.lockPowerOnce() }

    /** The phone's own writes that could not reach the graph yet (raw words, outcomes, sensed State, digests). */
    val queue = com.kbhatiya999.jarvis.core.memory.local.WriteQueue(jarvis.platform)

    internal val copyStore = com.kbhatiya999.jarvis.core.memory.local.PhoneCopyStore(jarvis.platform)

    /** 21/3.1 What the phone changed and Gemini has not applied yet: the phone's own change log. Never written to real records; sent to Gemini as `PhoneChange` nodes (21/4.1). */
    val changes = com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog(jarvis.platform)

    /** 21/2.1 The base of the phone's copy: what the real records said at the last read, replaced whole by every read (graph-owned; the phone never edits it). Null until the first read. */
    internal var base: com.kbhatiya999.jarvis.core.memory.local.PhoneCopy? = copyStore.load()
    internal var baseSet: com.kbhatiya999.jarvis.core.memory.local.WorkingSet? = base?.toWorkingSet()

    /** 21/3.2 Which entries the real records changed after the entry was made (conflicts) and which items are gone (orphans), as of the last view. */
    class CopyReport(val conflicts: Set<String> = emptySet(), val orphans: Set<String> = emptySet())
    val copyReport = com.kbhatiya999.jarvis.core.Watchable(CopyReport())

    /**
     * 21/2.2 What Jarvis already knows, as the phone sees it: the base with the change log laid over it ([com.kbhatiya999.jarvis.core.memory.local.Overlay]). Today, the wake planner, the model's
     * prompts, the word index and the voice context all read this, so they see what the phone changed at once and a read of the real records cannot lose it. Null until first read. Screens watch it.
     */
    val workingSet = com.kbhatiya999.jarvis.core.Watchable(
        baseSet?.let {
            val all = changes.all()
            val t = jarvis.platform.nowMillis()
            // 86/0.4 Build talks and history from phone records on cold start too.
            val view = com.kbhatiya999.jarvis.core.memory.local.Overlay.view(it, all, t)
            com.kbhatiya999.jarvis.core.memory.local.PhoneLog.apply(view, all, settings.ledger(), emptyList(), t)
        },
    )

    internal val journalStore = JournalStore(jarvis.platform)

    /** The journal as the Journal screen shows it (09/2.1): what was last read from the graph, the entries still waiting in the outbox first. A copy for the screen; the graph holds the truth. */
    /** 10/6.1: a message the model read as a journal entry waits here, unwritten, until the person says Private, Normal or Not a journal. Survives a restart. */
    val journalAsk = com.kbhatiya999.jarvis.core.Watchable<JournalAsk?>(loadJournalAsk())
    val journalEntries = com.kbhatiya999.jarvis.core.Watchable(JournalReader.merge(journalStore.entries(connectionKey()), queue.items()))
    internal var journalReadAt = journalStore.readAt()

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
        jarvis.agent.timedReminders.gate = { aboutId, text, nowMs ->
            val catById = livingCatalogue().associateBy { it.id }
            com.kbhatiya999.jarvis.core.memory.local.ContainmentGate.checkById(aboutId, catById, nowMs, text)
        }
        jarvis.agent.timedReminders.momentMeta = { aboutId ->
            val entry = livingCatalogue().firstOrNull { it.id == aboutId }
            com.kbhatiya999.jarvis.core.memory.local.ItemMomentGate.metaOf(entry)
        }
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

    /** 133/1.1: the one door to the unwalled graph, for the owner's own Settings actions in `SetupUseCase.kt` only. */
    internal fun settingsActionGraph(): GraphStore = rawGraph

    /** 16/3.4: the graph every feature uses: behind the inbox wall it refuses any write but a Capture ([WalledGraph]). */
    internal val graph: GraphStore = WalledGraph(rawGraph) { settings.inboxWall }

    /** 16/3.4: reading memory, for the mind (16/4.7). */
    val reader: MemoryReader = GraphReader(graph)

    /** 16/3.4: the app's one write, a Capture into the inbox. */
    val captures: CaptureWriter = InboxWriter(graph, queue)

    /** T62: append-only phone file of the person's own lines (outside 30-day chat pruning) and its replaceable DB copy. */
    val remarkLog: com.kbhatiya999.jarvis.domain.RemarkLog = PhoneRemarkLog(jarvis.platform)
    val remarkDb: RemarkDbWriter = RemarkDbWriter(graph, queue)

    /** T4: phone-only, clearable one-line-per-turn log (never sent to any provider or the database). */
    val turnLog: com.kbhatiya999.jarvis.domain.TurnLog = PhoneTurnLog(jarvis.platform)

    /** T4: appends one turn line to [turnLog] and returns its id (for later correction linkage). */
    internal fun logTurn(
        words: String,
        stage: String,
        choice: String,
        result: String,
        startedAtMs: Long,
        correction: String? = null,
    ): String {
        val log = turnLog
        val finishedAtMs = now
        val id = (log as? PhoneTurnLog)?.nextId(finishedAtMs) ?: "turn-$finishedAtMs"
        val elapsed = (finishedAtMs - startedAtMs).takeIf { it >= 0L }
        log.append(
            com.kbhatiya999.jarvis.domain.TurnEntry(
                id = id,
                atMs = finishedAtMs,
                words = words,
                stage = stage,
                choice = choice,
                result = result,
                correction = correction,
                durationMs = elapsed,
            ),
        )
        return id
    }

    /** T62: restores missing lines into the phone file from the database `:Remark` copy (never deletes anything). */
    suspend fun restoreRemarksFromDb(): Int =
        (remarkLog as? PhoneRemarkLog)?.restoreFrom(remarkDb.readAll()) ?: 0

    // T66: in-memory map of `:Remark` IDs known to be in the DB (`id -> forgotten`), so no second file is created.
    private var remarkDbKnown: MutableMap<String, Boolean>? = null
    private val remarkDbQueuedAdd = HashSet<String>()
    private val remarkDbQueuedForget = HashSet<String>()

    /**
     * T66: ensures every non-forgotten line in [remarkLog] is queued for the database `:Remark` copy,
     * and any line later forgotten on the phone is marked forgotten in the DB copy (never deleted).
     * Forgotten lines that were never copied are left out of the DB copy entirely.
     */
    suspend fun syncRemarksToDb() {
        if (!settings.neo4jConfigured || !settings.graphReady) return
        val local = remarkLog.all()
        val queuedIds = queue.items().mapTo(HashSet()) { it.id }
        val known = remarkDbKnown ?: try {
            remarkDb.readIds().toMutableMap().also { remarkDbKnown = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "could not read existing remark ids for sync", e)
            return
        }
        // Promote writes queued on a prior tick once they have left the outbox.
        remarkDbQueuedAdd.removeAll { id ->
            if ("remark:$id" !in queuedIds) {
                if (id !in known) known[id] = false
                true
            } else false
        }
        remarkDbQueuedForget.removeAll { id ->
            if ("remark-forget:$id" !in queuedIds) {
                if (id in known) known[id] = true
                true
            } else false
        }
        for (r in local) {
            if (r.id.isBlank()) continue
            if (r.forgotten) {
                if (known[r.id] == false) {
                    if ("remark-forget:${r.id}" !in queuedIds) queue.add(RemarkDbCopy.forgetWrite(r.id))
                    remarkDbQueuedForget += r.id
                }
            } else if (r.id !in known) {
                if ("remark:${r.id}" !in queuedIds) queue.add(RemarkDbCopy.write(r))
                remarkDbQueuedAdd += r.id
            }
        }
    }

    /** 130/1.1 Write-command ports (D5 / A3), backed by the Neo4j adapters over the walled [graph] and [queue]. */
    internal val tierACommands: com.kbhatiya999.jarvis.domain.TierACommandPort =
        com.kbhatiya999.jarvis.core.memory.neo4j.Neo4jTierACommands(graph, queue)
    internal val v2Commands: com.kbhatiya999.jarvis.domain.V2GtdCommandPort =
        com.kbhatiya999.jarvis.core.memory.neo4j.Neo4jV2GtdCommands(graph, queue)
    internal val itemMutationCommands: com.kbhatiya999.jarvis.domain.ItemMutationCommandPort =
        com.kbhatiya999.jarvis.core.memory.neo4j.Neo4jItemMutationCommands(graph, queue)
    internal val planningCommands: com.kbhatiya999.jarvis.domain.PlanningCommandPort =
        com.kbhatiya999.jarvis.core.memory.neo4j.Neo4jPlanningCommands(graph, queue)
    internal val memoryWrites: com.kbhatiya999.jarvis.domain.MemoryWritePort =
        com.kbhatiya999.jarvis.core.memory.neo4j.Neo4jMemoryWrites(graph, queue)
    /** 135/1.1 Read ports (D5 / A3), backed by the Neo4j adapters over the walled [graph]. */
    internal val memoryReads: com.kbhatiya999.jarvis.domain.MemoryReadPort =
        com.kbhatiya999.jarvis.core.memory.neo4j.Neo4jMemoryReads(graph)
    internal val setupReads: com.kbhatiya999.jarvis.domain.SetupReadPort =
        com.kbhatiya999.jarvis.core.memory.neo4j.Neo4jSetupReads(graph)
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
        keyAuth = { p, id, refused -> setupSignalsUseCase.noteKeyAuth(p, id, refused) },
        decorate = { inner ->
            RecordingChat(
                inner, { jarvis.platform.nowMillis() }, callLog,
                onLimit = { ref, d -> if (ref.isFreeLimited) settings.noteFreeLimit(jarvis.platform.nowMillis(), d) },
                route = { freeTiers.routeLine(it) },
            ) { ref, o -> settings.noteModelOutcome(ref, o) }
        },
    )
    internal val chat: ChatClient = freeTiers.chat
    internal val runtime = SkillRuntime(chat, graph, memoryReads).also { r ->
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

    internal var graphDownAt = 0L
    internal val now get() = jarvis.platform.nowMillis()
    internal fun quotaHit() = now < settings.geminiQuotaUntil

    /** 119/1.1 Snapshot of routing inputs for [RoutingPolicy]. */
    fun routingSnapshot(): RoutingSnapshot = RoutingSnapshot(
        keys = settings.keys,
        geminiQuotaHit = quotaHit(),
        powerful = settings.powerful,
    )

    /** 119/1.1 The providers a Local run may use now, decided by [RoutingPolicy]. */
    internal fun usableProviders(): Set<Provider> = RoutingPolicy.providers(routingSnapshot()).allowed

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

    /** What the router would do now for a request from [source] (quick side first): for tests and the settings screen's "what would happen". */
    fun routeFor(source: Source, taskClass: TaskClass = TaskClass.LIGHT): Route = captureUseCase.routeFor(source, taskClass)

    internal fun input(source: Source, taskClass: TaskClass): RouteInput = captureUseCase.input(source, taskClass)

    internal fun trace(line: String) = captureUseCase.trace(line)

    internal suspend fun askNow(request: String, source: Source, bypassHeavy: Boolean = false): Answer = captureUseCase.askNow(request, source, bypassHeavy = bypassHeavy)

    internal fun scheduleTypedCapture() = captureUseCase.scheduleTypedCapture()

    internal suspend fun askOnPhone(text: String, source: Source): Answer = captureUseCase.askOnPhone(text, source)

    /**
     * Typed text from the chat. Runs it and, when memory handled it, returns the answer; for [Answer.UseVoice] the caller sends the text to the
     * voice session as before. Never throws.
     */
    fun askAsync(text: String, threadId: String? = null, bypassHeavy: Boolean = false, done: (Answer) -> Unit) = captureUseCase.askAsync(text, threadId, bypassHeavy = bypassHeavy, done = done)

    /** What the request in progress is doing right now (null when none): the chat header shows it. */
    val working = com.kbhatiya999.jarvis.core.Watchable<String?>(null)
    internal var askJob: kotlinx.coroutines.Job? = null

    /** Where work that outlives a request runs (a deep answer promised by voice, a wake). Tests replace it with one that runs at once. */
    internal var scope: kotlinx.coroutines.CoroutineScope = jarvis.scope

    /** One skill run at a time: a wake never runs alongside a typed or spoken request (they would plan over each other). */
    internal val runLock = Mutex()

    /** Stops the request in progress. Whatever a tool call already wrote stays (the chat shows each one as "saved"). */
    fun cancelAsk() = captureUseCase.cancelAsk()

    /**
     * A request in plain words. No classifier: the quick side (a ticked light model) runs it with the skill's contract and decides itself whether it
     * needs the deep side. If it does, the deep side runs it: a ticked heavy model on this phone when "Run everything on this phone" is on, else the
     * Gemini app. A spoken request never waits for the deep side: Jarvis says it will come back, and the answer arrives later.
     */
    suspend fun ask(request: String, source: Source, voice: VoiceAsk? = null, threadId: String? = voice?.talk?.id): Answer = captureUseCase.ask(request, source, voice, threadId)

    /** 16/6.3: a voice talk's question being asked: its talk and the owner's own words (the request itself carries more framing). */
    class VoiceAsk(val talk: com.kbhatiya999.jarvis.core.Talk, val words: String)

    /** The voice question [ask] is running now (under [runLock]), so a hand-off can go with its talk instead. */
    internal var voiceAsk: VoiceAsk? = null

    /** 22/3.6: the PhoneChange ids a typed thread's exchanges made, kept for the note of its Capture. */
    internal val typedMade = HashMap<String, MutableList<String>>()

    internal var typedJob: kotlinx.coroutines.Job? = null

    /**
     * 22/3.6: behind the wall every typed thread is ONE Capture (not one per request): its lines memory has not had (the thread's undigested lines), once the thread has been quiet for [Talks.IDLE_MS], or at
     * once with [force] (a hand-off). The Capture's id is the thread's id (`captureId`); lines added after it was written go in a later one, `<thread>-<time of its last line>`. The lines are marked had and
     * the thread is marked captured when it is queued, so a restart does not write it twice; a thread the phone was closed on is picked up when the app opens.
     */
    internal fun captureTypedThreads(force: Boolean = false) = captureUseCase.captureTypedThreads(force)

    /**
     * Writes the user's own words as a raw Event before any model runs (`by: 'phone'`), so what was said is never lost and the model files FROM
     * it. Returns its id when it landed now; when the graph cannot be reached the write waits in [queue] and the run gets no id. A spoken request
     * captures what the person said (the voice transcript), not the voice model's rewording.
     */
    internal suspend fun capture(text: String, source: Source, idWhenQueued: Boolean = false, verbatim: Boolean = false, bypassHeavy: Boolean = false): String? = captureUseCase.capture(text, source, idWhenQueued, verbatim, bypassHeavy)

    /**
     * 16/3.1: a talk ended: it goes into the inbox as one `:Capture` ([Inbox]), straight to the graph or into the queue when the graph cannot be
     * reached. A talk where the user said nothing is not captured. Not when the memory feature is off or the graph is not set up.
     */
    fun captureTalk(talk: com.kbhatiya999.jarvis.core.Talk, isTypedThread: Boolean = false): Boolean = captureUseCase.captureTalk(talk, isTypedThread)

    /**
     * 16/6.2: a talk was captured (written, or queued to be written): it joins the talks waiting for Gemini, and the phone says how many changes
     * wait, in a notification (a tap hands off: [handOffReady]) and as a line in the chat. Not when the setting is off.
     */
    internal fun changesReady(r: ChangesReady.Ready) = captureUseCase.changesReady(r)

    /**
     * 16/6.2: the "N changes ready" tap (the app is in front): the existing hand-off, to the Gemini app or the web as the Gemini switch says, with
     * Gemini asked to file the waiting talks ([ChangesReady.prompt]). The list is cleared once copied; Gemini finds any waiting Capture itself, so
     * nothing is lost if the prompt is not sent. Returns one line to tell the person.
     */
    fun handOffReady(interactive: Boolean = true, target: GeminiTarget = GeminiTarget.DEFAULT): String = captureUseCase.handOffReady(interactive, target)

    /**
     * 15/2.3: a voice talk was cut while the person was speaking (a timer, the network, the phone), so the words of that turn never reached a model or memory. They are written as
     * said, exactly, like any spoken request (the graph, or the queue when it cannot be reached). Not when the memory feature is off.
     */
    fun keepSaid(words: String) = captureUseCase.keepSaid(words)

    /** Which database the phone reads now: a working set read from another one is stale. Kept eager because [journalEntries] reads it during init. */
    internal fun connectionKey() = if (settings.connectionMode == ConnectionMode.OAUTH) "mcp:" + settings.mcpUrl else "api:" + settings.neo4jUrl + "/" + settings.neo4jDatabase

    /** The working set (the view: the base and the phone's changes), if it was read from the database the phone uses now. */
    fun currentWorkingSet(): com.kbhatiya999.jarvis.core.memory.local.WorkingSet? = graphSyncUseCase.currentWorkingSet()

    /** 21/2.2 The view again, after the base was replaced or the log changed. Nothing without a base (a test that set the view by hand keeps it). */
    internal fun recomputeView() = graphSyncUseCase.recomputeView()

    internal fun lapseKey(l: PlanReducer.Lapse): String = graphSyncUseCase.lapseKey(l)

    /** 30/4.4 The hard deadlines whose planned step is past its window, as of the last view: they are cards on Today and the morning brief asks about a passed one. */
    var lapsedHard: Set<String> = emptySet()
        internal set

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

    /** A test seam: the base the real records would give (the view follows). */
    internal fun setBase(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet, syncVersion: Long? = null) = graphSyncUseCase.setBase(ws, syncVersion)

    /** What the screens' old in-memory patches did, for the wall-off way: the view and the base change together (with no log they are the same). */
    internal fun patchWs(f: (com.kbhatiya999.jarvis.core.memory.local.WorkingSet) -> com.kbhatiya999.jarvis.core.memory.local.WorkingSet) = graphSyncUseCase.patchWs(f)

    /** 47/3.2 Patches cached Catalogue entries in place (used after direct !wall mutations). */
    internal fun patchCatalogue(f: (List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry>) -> List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry>) = graphSyncUseCase.patchCatalogue(f)

    // ---- 21: the phone's copy, its change log, and the way the log reaches Gemini and the copy is replaced

    internal val phoneWriter: PhoneChangeWriter by lazy { PhoneChangeSender(graph, queue) }

    internal var phoneSendJob: kotlinx.coroutines.Job? = null

    internal var lastPhoneSendOkAt: Long = 0L

    /** 21/4.1 The log changed: the entries go to Gemini about two minutes after the last change (a burst of taps is one write), or at the next [flushQueue]. */
    internal fun schedulePhoneSend() = graphSyncUseCase.schedulePhoneSend()

    /** 21/4.1 Sends the unsent entries as `PhoneChange` nodes (one write), or keeps them in the outbox when the graph cannot be reached. Returns how many were sent or queued. */
    suspend fun sendPhoneChanges(): Int = graphSyncUseCase.sendPhoneChanges()

    internal fun markQueuedSent() = graphSyncUseCase.markQueuedSent()

    internal fun recordRaised(about: String, answer: String, action: String? = null): String = graphSyncUseCase.recordRaised(about, answer, action)

    internal fun pendingJournalFromLog(): List<JournalEntry> = graphSyncUseCase.pendingJournalFromLog()

    /**
     * 21/4.5 The words that ask Gemini to apply the phone's log: [ask.phone] in the skill listens for them. The prompt is the usual hand-off prompt with the count of what waits.
     */
    fun phoneChangesPrompt(): String = graphSyncUseCase.phoneChangesPrompt()

    /** 21/4.5 "Check what the phone did": the changes are sent now, and the request goes to the Gemini tray with Gemini opened (the app or the web). Returns one line for the person. */
    suspend fun checkWhatThePhoneDid(target: GeminiTarget = GeminiTarget.DEFAULT): String = graphSyncUseCase.checkWhatThePhoneDid(target)

    /**
     * 21/3.6 Words that go to Gemini as a Capture (a journal entry, a note, shared text) also get an entry in the change log with the Capture's id and the transport CAPTURE: the Journal
     * screen and Today count them as waiting until the Capture's status says Gemini filed them (21/5.2). The Capture is named here, before it is written.
     */
    internal fun recordCapture(talk: com.kbhatiya999.jarvis.core.Talk, kind: ChangeKind, source: String, target: ChangeTarget, words: String, values: Map<String, String> = emptyMap()) = graphSyncUseCase.recordCapture(talk, kind, source, target, words, values)

    /** 21/3.7 A reminder set by voice on an exact phone timer: recorded for Gemini (it may offer to file it as a Task). Only behind the wall; otherwise the old paths stand. */
    fun noteTimedReminder(text: String, atMs: Long) = graphSyncUseCase.noteTimedReminder(text, atMs)

    /**
     * 21/6.1 "Clean my phone copy": entries Gemini has not been sent (and local ones) are dropped, entries sent and not settled are withdrawn (Gemini is told not to apply them), the exact
     * alarms the phone entries set are cancelled, and the copy is read again from the real records (the base, the catalogue and the journal). Returns what was done in one line.
     */
    suspend fun cleanPhoneCopy(): String = graphSyncUseCase.cleanPhoneCopy()

    /** 140/1.1 Approves one proposed change from on-phone review; returns null on success/already-decided or an error line. */
    suspend fun approveReviewChange(id: String): String? = outboxReviewUseCase.approve(id)

    /** 144/3.1 */
    fun holdReviewReject(id: String, held: Boolean): Unit = outboxReviewUseCase.holdReject(id, held)

    /** 144/3.1 Edits one proposed change before it is approved. */
    fun editReviewChange(id: String, text: String?, atMs: Long?): String? = outboxReviewUseCase.edit(id, text, atMs)

    /** 140/1.1 Rejects one proposed change from on-phone review and cancels any alarm it created. */
    suspend fun rejectReviewChange(id: String): Boolean = outboxReviewUseCase.reject(id)

    /** 140/1.1 Releases a held review talk back to Gemini as `'new'` before its first approval and removes its proposals. */
    suspend fun giveReviewTalkToGemini(captureId: String): Boolean = outboxReviewUseCase.giveToGemini(captureId)

    /** 21/5.3 Withdraws one change Gemini has not applied (a conflict or an orphan, or one the person no longer wants). */
    suspend fun withdrawChange(id: String) = graphSyncUseCase.withdrawChange(id)

    /** 21/3.1 Takes an unsent entry back (Undo on Today). True when it was still unsent. */
    fun undoChange(id: String): Boolean = graphSyncUseCase.undoChange(id)

    /** Reads the working set again (one read). Keeps the last one when the read fails. Returns the new one, or null. */
    suspend fun refreshWorkingSet(): com.kbhatiya999.jarvis.core.memory.local.WorkingSet? = graphSyncUseCase.refreshWorkingSet()

    /** Reads the catalogue again when the copy is older than [Catalogue.MAX_AGE_MS] or from another database. Never throws. */
    suspend fun refreshCatalogueIfStale(force: Boolean = false) = graphSyncUseCase.refreshCatalogueIfStale(force)

    /** 31/3.1 Reads the horizon again when it is older than [Horizon.MAX_AGE_MS] or from another database. Read-only, one statement. Never throws. */
    suspend fun refreshHorizonIfStale(force: Boolean = false) = graphSyncUseCase.refreshHorizonIfStale(force)

    /**
     * The phone's word search over memory's titles, the working set, the chats and raw words still waiting to be sent. Forgives typos and half
     * words. Private items are left out unless [privateAllowed]. The index is rebuilt only when one of its sources changed.
     */
    fun searchHere(words: String, privateAllowed: Boolean = true, limit: Int = 8): List<com.kbhatiya999.jarvis.core.memory.local.Hit> = localSearchUseCase.searchHere(words, privateAllowed, limit)

    /** [searchHere] as plain lines, as the model and the chat's search box read it. */
    fun searchText(words: String, privateAllowed: Boolean = true): String = localSearchUseCase.searchText(words, privateAllowed)

    /** T58: On-device single-fact recall over indexed talk-log remarks (forgotten never returned, vault excluded by default). */
    fun recallRemark(query: String, privateAllowed: Boolean = true, includeVault: Boolean = false): com.kbhatiya999.jarvis.core.memory.local.Hit? =
        localSearchUseCase.recallRemark(query, privateAllowed, includeVault)

    /** T61: hides a remark at once in the phone talk log and queues the DB copy flag (never deletes). */
    fun forgetRemark(id: String) {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return
        remarkLog.forget(cleanId)
        scope.launch {
            try {
                remarkDb.forget(cleanId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "could not queue remark forget for $cleanId: ${e.message}")
            }
        }
    }

    /**
     * T61: permanently erases a remark ONLY after the person's explicit tap.
     * The phone log appends an ID-only tombstone (words are never kept), and the DB copy is marked
     * forgotten so it never reappears in search, exports, or restores.
     */
    fun eraseRemark(id: String) {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return
        remarkLog.erase(cleanId)
        scope.launch {
            try {
                remarkDb.erase(cleanId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "could not mark erased remark hidden in DB for $cleanId: ${e.message}")
            }
        }
    }

    /**
     * T61: records [newerWords] as superseding [olderId], keeping the older remark marked and
     * searchable but never quoted as fact. Returns the new remark on success.
     */
    fun supersedeRemark(olderId: String, newerWords: String, sourceTalk: String = ""): com.kbhatiya999.jarvis.domain.Remark? {
        val cleanOld = olderId.trim()
        val cleanNew = newerWords.trim()
        if (cleanOld.isEmpty() || cleanNew.isEmpty()) return null
        val at = now
        val newId = "chg:$at:${cleanNew.hashCode().toUInt().toString(16)}"
        val older = remarkLog.all().firstOrNull { it.id == cleanOld }
        val newer = com.kbhatiya999.jarvis.domain.Remark(
            id = newId,
            saidAtMs = at,
            words = cleanNew,
            visibility = older?.visibility ?: com.kbhatiya999.jarvis.domain.HardRules.VISIBILITY_PRIVATE,
            sourceTalk = sourceTalk,
            isChatter = false,
            supersedes = cleanOld,
        )
        remarkLog.append(newer)
        remarkLog.supersede(cleanOld, newId)
        scope.launch {
            try {
                remarkDb.add(newer)
                remarkDb.supersede(cleanOld, newId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JarvisLog.w("Memory", "could not queue remark supersede $cleanOld -> $newId: ${e.message}")
            }
        }
        return newer
    }

    private data class PendingRetract(
        val changeId: String,
        val label: String,
        val approved: Boolean,
        val expiresAtMs: Long,
    )

    private data class RetractedDraft(
        val change: PhoneChange,
        val label: String,
        val expiresAtMs: Long,
    )

    private var pendingRetract: PendingRetract? = null
    private var lastRetractedDraft: RetractedDraft? = null

    /**
     * T70: handles "I was joking" / "mazak tha" (English/Hinglish, spoken or typed) on-device.
     * Names the exact reminder or draft just made, asks via the existing [VoiceChoices] card,
     * removes unapproved drafts on yes with Undo (keeping the person's words in `remarkLog`),
     * and routes already-approved items to Review instead of deleting them.
     */
    suspend fun handleRemarkRetract(text: String): String? {
        val currentMs = now
        val pending = pendingRetract?.takeIf { currentMs <= it.expiresAtMs }
        if (pendingRetract != null && pending == null) pendingRetract = null
        val retracted = lastRetractedDraft?.takeIf { currentMs <= it.expiresAtMs }
        if (lastRetractedDraft != null && retracted == null) lastRetractedDraft = null

        com.kbhatiya999.jarvis.domain.RemarkRetract.parseAction(text)?.let { action ->
            return when (action) {
                is com.kbhatiya999.jarvis.domain.RemarkRetract.Action.Remove -> applyRetractRemove(action.id)
                is com.kbhatiya999.jarvis.domain.RemarkRetract.Action.SendToReview -> applyRetractToReview(action.id)
                is com.kbhatiya999.jarvis.domain.RemarkRetract.Action.Keep -> applyRetractKeep(action.id)
                is com.kbhatiya999.jarvis.domain.RemarkRetract.Action.Undo -> applyRetractUndo(action.id)
                com.kbhatiya999.jarvis.domain.RemarkRetract.Action.Done -> {
                    lastRetractedDraft = null
                    null
                }
            }
        }

        if (pending != null) {
            when (com.kbhatiya999.jarvis.domain.RemarkRetract.parseAnswer(text)) {
                com.kbhatiya999.jarvis.domain.RemarkRetract.Answer.Yes -> {
                    return if (pending.approved) applyRetractToReview(pending.changeId)
                    else applyRetractRemove(pending.changeId)
                }
                com.kbhatiya999.jarvis.domain.RemarkRetract.Answer.No -> return applyRetractKeep(pending.changeId)
                null -> Unit
            }
        }

        if (retracted != null && com.kbhatiya999.jarvis.domain.RemarkRetract.isUndo(text)) {
            return applyRetractUndo(retracted.change.id)
        }

        if (!com.kbhatiya999.jarvis.domain.RemarkRetract.isRetract(text)) return null

        val candidate = latestRetractableChange()
            ?: return com.kbhatiya999.jarvis.domain.RemarkRetract.NONE_FOUND
        val label = describeRetractTarget(candidate)
        val approved = com.kbhatiya999.jarvis.domain.RemarkRetract.isAlreadyApproved(
            approvedAtPresent = candidate.values[PhoneChange.APPROVED_AT] != null,
            statusName = candidate.status.name,
            queued = candidate.queued,
        )
        if (approved && candidate.status == ChangeStatus.NEEDS_ASKING) {
            return com.kbhatiya999.jarvis.domain.RemarkRetract.alreadyInReviewReply(label)
        }
        val isReminder = candidate.kind in RETRACT_REMINDER_KINDS
        val expiresAt = currentMs + RETRACT_PROMPT_TTL_MS
        pendingRetract = PendingRetract(candidate.id, label, approved, expiresAt)
        val question = if (approved) {
            com.kbhatiya999.jarvis.domain.RemarkRetract.confirmReviewQuestion(label)
        } else {
            com.kbhatiya999.jarvis.domain.RemarkRetract.confirmRemoveQuestion(label, isReminder)
        }
        val confirmLabel = if (approved) "Send to Review" else "Yes, remove it"
        val confirmValue = if (approved) {
            "${com.kbhatiya999.jarvis.domain.RemarkRetract.ACTION_REVIEW_PREFIX}${candidate.id}"
        } else {
            "${com.kbhatiya999.jarvis.domain.RemarkRetract.ACTION_REMOVE_PREFIX}${candidate.id}"
        }
        val why = if (approved) {
            com.kbhatiya999.jarvis.domain.RemarkRetract.APPROVED_WHY
        } else {
            com.kbhatiya999.jarvis.domain.RemarkRetract.WORDS_STAY_WHY
        }
        choices.value = VoiceChoices(
            question = question,
            options = listOf(confirmLabel, "Keep it"),
            recommended = 0,
            why = why,
            allowNone = true,
            expiresAtMs = expiresAt,
            optionValues = listOf(
                confirmValue,
                "${com.kbhatiya999.jarvis.domain.RemarkRetract.ACTION_KEEP_PREFIX}${candidate.id}",
            ),
        )
        return question
    }

    private fun latestRetractableChange(): PhoneChange? =
        changes.all()
            .filter { c ->
                // 145/39.2 (row 71): only something made in the last ten minutes can be taken back as a joke
                now - c.at <= com.kbhatiya999.jarvis.domain.RemarkRetract.WINDOW_MS &&
                    c.status != ChangeStatus.REJECTED &&
                    !c.bookkeeping &&
                    c.kind != ChangeKind.WITHDRAW &&
                    c.kind != ChangeKind.RAISED &&
                    c.kind != ChangeKind.HIDE &&
                    (c.kind in RETRACT_REMINDER_KINDS || c.status == ChangeStatus.PROPOSED)
            }
            .maxByOrNull { it.at }

    private fun describeRetractTarget(c: PhoneChange): String =
        com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText
            .describe(c) { at -> jarvis.agent.clock.describe(at) }
            .ifBlank { c.values[PhoneChange.TEXT] ?: c.target.title }
            .trim()
            .take(80)

    private suspend fun applyRetractRemove(id: String): String {
        val c = changes.get(id) ?: run {
            pendingRetract = null
            return com.kbhatiya999.jarvis.domain.RemarkRetract.NONE_FOUND
        }
        val label = describeRetractTarget(c)
        val approved = com.kbhatiya999.jarvis.domain.RemarkRetract.isAlreadyApproved(
            approvedAtPresent = c.values[PhoneChange.APPROVED_AT] != null,
            statusName = c.status.name,
            queued = c.queued,
        )
        if (approved) return applyRetractToReview(id)
        if (!com.kbhatiya999.jarvis.domain.RemarkRetract.isUnapprovedDraft(
                approvedAtPresent = c.values[PhoneChange.APPROVED_AT] != null,
                statusName = c.status.name,
                queued = c.queued,
            )
        ) {
            return applyRetractToReview(id)
        }
        val removed = when (c.status) {
            ChangeStatus.PROPOSED -> outboxReviewUseCase.reject(c.id)
            ChangeStatus.UNSENT -> undoChange(c.id)
            else -> false
        }
        pendingRetract = null
        if (!removed) return applyRetractToReview(id)
        val undoExpiry = now + RETRACT_UNDO_TTL_MS
        lastRetractedDraft = RetractedDraft(c, label, undoExpiry)
        val reply = com.kbhatiya999.jarvis.domain.RemarkRetract.removedReply(label)
        choices.value = VoiceChoices(
            question = "Removed “$label”.",
            options = listOf("Undo", "Done"),
            recommended = 0,
            why = "Your words stay in the log.",
            allowNone = false,
            expiresAtMs = undoExpiry,
            optionValues = listOf(
                "${com.kbhatiya999.jarvis.domain.RemarkRetract.ACTION_UNDO_PREFIX}${c.id}",
                com.kbhatiya999.jarvis.domain.RemarkRetract.ACTION_DONE,
            ),
        )
        return reply
    }

    private fun applyRetractToReview(id: String): String {
        val c = changes.get(id) ?: run {
            pendingRetract = null
            return com.kbhatiya999.jarvis.domain.RemarkRetract.NONE_FOUND
        }
        val label = describeRetractTarget(c)
        pendingRetract = null
        if (c.status == ChangeStatus.NEEDS_ASKING) {
            return com.kbhatiya999.jarvis.domain.RemarkRetract.alreadyInReviewReply(label)
        }
        changes.settle(c.id, ChangeStatus.NEEDS_ASKING, "User retracted; already approved — sent to Review")
        recomputeView()
        return com.kbhatiya999.jarvis.domain.RemarkRetract.movedToReviewReply(label)
    }

    private fun applyRetractKeep(id: String): String {
        val label = pendingRetract?.takeIf { it.changeId == id }?.label
            ?: changes.get(id)?.let(::describeRetractTarget)
            ?: "that"
        pendingRetract = null
        return com.kbhatiya999.jarvis.domain.RemarkRetract.keptReply(label)
    }

    private fun applyRetractUndo(id: String): String {
        val saved = lastRetractedDraft?.takeIf { it.change.id == id }
            ?: return com.kbhatiya999.jarvis.domain.RemarkRetract.NONE_FOUND
        lastRetractedDraft = null
        outboxReviewUseCase.restore(saved.change)
        return com.kbhatiya999.jarvis.domain.RemarkRetract.restoredReply(saved.label)
    }

    /**
     * T61: handles English and Hinglish "don't keep this", "forget that", "that changed", and
     * erase requests on-device (no new model tool slot). Never erases without the person's tap.
     */
    fun handleRemarkControl(text: String, talk: com.kbhatiya999.jarvis.core.Talk? = null): String? {
        val intent = com.kbhatiya999.jarvis.domain.RemarkControl.detect(text) ?: return null
        val activeRemarks = remarkLog.all().filter { !it.forgotten && it.supersededBy.isNullOrBlank() }
        return when (intent) {
            is com.kbhatiya999.jarvis.domain.RemarkControl.Intent.EraseRequest ->
                com.kbhatiya999.jarvis.domain.RemarkControl.ERASE_NEEDS_TAP

            is com.kbhatiya999.jarvis.domain.RemarkControl.Intent.DontKeep -> {
                val hint = intent.hint
                val target = if (hint != null) {
                    localSearchUseCase.recallRemark(hint, privateAllowed = true, includeVault = true)?.doc?.id
                } else {
                    activeRemarks.lastOrNull()?.id
                }
                if (target != null) forgetRemark(target)
                if (hint != null && target == null) com.kbhatiya999.jarvis.domain.RemarkControl.FORGET_NONE
                else com.kbhatiya999.jarvis.domain.RemarkControl.DONT_KEEP_DONE
            }

            is com.kbhatiya999.jarvis.domain.RemarkControl.Intent.Forget -> {
                val q = intent.target
                val target = if (q != null) {
                    localSearchUseCase.recallRemark(q, privateAllowed = true, includeVault = true)?.doc?.id
                } else {
                    activeRemarks.lastOrNull()?.id
                }
                if (target != null) {
                    forgetRemark(target)
                    com.kbhatiya999.jarvis.domain.RemarkControl.FORGET_DONE
                } else {
                    com.kbhatiya999.jarvis.domain.RemarkControl.FORGET_NONE
                }
            }

            is com.kbhatiya999.jarvis.domain.RemarkControl.Intent.Changed -> {
                val payload = intent.newStatement?.takeIf { it.isNotBlank() }
                    ?: return com.kbhatiya999.jarvis.domain.RemarkControl.CHANGED_NONE
                val older = localSearchUseCase.recallRemark(payload, privateAllowed = true, includeVault = true)
                    ?.doc?.id?.let { id -> activeRemarks.firstOrNull { it.id == id } }
                    ?: return com.kbhatiya999.jarvis.domain.RemarkControl.CHANGED_NONE
                val newer = supersedeRemark(older.id, payload, sourceTalk = talk?.captureId ?: talk?.id.orEmpty())
                    ?: return com.kbhatiya999.jarvis.domain.RemarkControl.CHANGED_NONE
                com.kbhatiya999.jarvis.domain.RemarkControl.formatChangedConfirmation(
                    newerWords = newer.words,
                    newerTimeMs = newer.saidAtMs,
                    olderTimeMs = older.saidAtMs,
                    describe = jarvis.agent.clock::describe,
                )
            }
        }
    }

    /** Reads the working set when the copy is older than [maxAgeMs] (or missing). */
    suspend fun refreshIfStale(maxAgeMs: Long = 30 * 60_000L) = localSearchUseCase.refreshIfStale(maxAgeMs)

    /**
     * For the voice model's instructions: the planned talks, short, so it can say what is planned next at once. It is a filtered window, not the truth (14/2.3).
     * Null when memory is off or nothing has been read yet. Anything that changes memory goes to the mind (consult_mind, 16/4.2).
     */
    fun voiceContext(): String? = localSearchUseCase.voiceContext()

    internal fun knownFor(model: ModelRef): String = localSearchUseCase.knownFor(model)

    internal fun profileFromWorkingSet(): Map<String, String>? = localSearchUseCase.profileFromWorkingSet()

    internal fun nowBrief(privateAllowed: Boolean): String? = nowBriefUseCase.build(privateAllowed)

    internal val queueFlushUseCase: QueueFlushUseCase by lazy {
        QueueFlushUseCase(
            graph = graph,
            queue = queue,
            memoryWrites = memoryWrites,
            journalEntries = journalEntries,
            isGraphReady = { settings.neo4jConfigured && settings.graphReady },
            isWall = { wall },
            now = { now },
            scope = { scope },
            lastHeartbeatMs = { settings.lastHeartbeatMs },
            setLastHeartbeatMs = { settings.lastHeartbeatMs = it },
            sendPhoneChanges = { sendPhoneChanges() },
            markQueuedSent = { markQueuedSent() },
            onGraphUnreachable = { graphDownAt = it },
            retryDeferred = { retryDeferred() },
            readUnreadTalks = { readUnreadTalks() },
            syncRemarks = { syncRemarksToDb() },
        )
    }

    /** Sends the phone's queued writes when the memory is reachable and set up. Never throws. */
    suspend fun flushQueue() = queueFlushUseCase.flushQueue()

    /** 86/0.2 The daily write that keeps the free database awake; called from the background tick. */
    suspend fun heartbeat() = queueFlushUseCase.heartbeat()

    /** The network came back: send what waited, then run what was deferred. */
    fun onNetworkBack() = queueFlushUseCase.onNetworkBack()

    /** What one attempt at a request came to: an answer, or the quick side's hand-over to the deep side. */
    internal sealed interface Attempt {
        data class Done(val answer: Answer) : Attempt
        data class Escalated(val reason: String, val saved: List<String>) : Attempt
    }

    /**
     * Quiet until [localTime] (YYYY-MM-DDTHH:MM, the person's time), asked for in words (typed, or by voice). Returns when it ends, or null when the time cannot be read or is not
     * in the future, and then nothing changes. The next look around is planned again, so the alarm does not sit at a time that is now quiet.
     */
    fun quietUntilLocal(localTime: String): Long? = requestRoutingUseCase.quietUntilLocal(localTime)

    internal fun setQuietUntil(localTime: String) = requestRoutingUseCase.setQuietUntil(localTime)

    internal suspend fun attempt(text: String, source: Source, taskClass: TaskClass, kind: RunKind, saved: List<String> = emptyList(), why: String? = null, eventId: String? = null): Attempt =
        requestRoutingUseCase.attempt(text, source, taskClass, kind, saved, why, eventId)

    internal suspend fun escalate(text: String, source: Source, reason: String, saved: List<String>, eventId: String? = null): Answer =
        requestRoutingUseCase.escalate(text, source, reason, saved, eventId)

    internal fun fallbackOrder(taskClass: TaskClass, background: Boolean = false): List<ModelRef> =
        requestRoutingUseCase.fallbackOrder(taskClass, background)

    internal fun noteFailed(model: ModelRef, e: Exception) = requestRoutingUseCase.noteFailed(model, e)

    internal suspend fun runLocal(text: String, source: Source, taskClass: TaskClass, model: ModelRef, kind: RunKind, saved: List<String>, eventId: String? = null): RunResult =
        requestRoutingUseCase.runLocal(text, source, taskClass, model, kind, saved, eventId)

    internal fun answered(result: RunResult, source: Source, taskClass: TaskClass, model: ModelRef): Answer =
        requestRoutingUseCase.answered(result, source, taskClass, model)

    /** 19/7.4 How the failover waits for a model to come back; tests move the fake clock instead (the library calls it: [FreeTierKit.sleep]). */
    internal var sleep: suspend (Long) -> Unit
        get() = freeTiers.sleep
        set(v) { freeTiers.sleep = v }

    /**
     * 25/6.2 [order] one model at a time ([FreeLlm.walk]): [block] runs with each until one returns its result; a refusal puts the key aside and the next model is tried; [onFailed] words
     * each failure for the log. [limit]: at most that many models. Null when none could (every one refused, or the list is empty). Anything but a refusal ends the walk as it is thrown.
     */
    internal suspend fun <T : Any> tryEach(order: List<ModelRef>, limit: Int? = null, holdProvider: Boolean = false, onFailed: (LlmEvent.Failed) -> Unit, block: suspend (ModelRef) -> T): T? =
        tryEach(LlmRequest(order = { order }), limit, holdProvider, true, onFailed, block)

    /** [tryEach] over what the library ranks for [request] (a duty and what it needs) instead of a list the caller made. */
    internal suspend fun <T : Any> tryEach(request: LlmRequest, limit: Int? = null, holdProvider: Boolean = false, noteWorked: Boolean = true, onFailed: (LlmEvent.Failed) -> Unit, block: suspend (ModelRef) -> T): T? = try {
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
    internal suspend fun <T> asRefusal(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: LlmException) {
        throw e
    } catch (e: Exception) {
        throw LlmException(e.message ?: e::class.simpleName ?: "error", unavailable = true)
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
    fun reconnectJarvisMemory(): String = askOnWeb(SkillUpdate.RECONNECT_REQUEST, "reconnect")

    /** T75 Gemini is asked to put its waiting questions, so they can be answered there. */
    fun answerInGemini(): String = askOnWeb("Jarvis, ask me the questions you have waiting, one at a time.", "questions")

    private fun askOnWeb(request: String, why: String): String {
        val host = handOffHost ?: return "This device cannot open Gemini."
        handOffStarted()
        val note = host.sendOnWeb(request)
        settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(request), now))
        jarvis.chats.note(Message.ROUTE, "$why · asked Gemini on the web: $request · I will read memory again when you are back")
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

    private fun skillInstructions(spec: GeminiSkill.SkillSpec): String =
        if (spec.name == GeminiSkill.NAME && (settings.convertStage == "FORMING" || settings.convertStage == "CHECKING")) GeminiSkill.convertInstructions() else spec.instructions()

    /** 103/1.5 Reads Gemini's Skills page in Chrome and records which registered skills are installed there. */
    fun checkSkillsInGemini(): String {
        val host = handOffHost ?: return "This device cannot open Gemini."
        return host.checkSkillsOnWeb(GeminiSkill.registry().map { it.name })
    }

    /** 103/1.3 Recreates every registered skill in Chrome, one after another; the outcome of each is in [MemorySettings.skillRecreate]. */
    fun recreateAllSkills(): String {
        val host = handOffHost ?: return "This device cannot open Gemini."
        val specs = GeminiSkill.registry()
        specs.forEach { settings.setSkillRecreate(it.name, "queued") }
        return host.recreateSkillsOnWeb(specs.map { HandOffHost.SkillItem(it.name, it.description, skillInstructions(it)) })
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

    internal fun addToTray(text: String, source: Source, why: String, saved: List<String>, captured: String?) {
        settings.addWaiting(TrayItem("t$now-${kotlin.random.Random.nextInt(10_000)}", text, now, source, why, saved, captured))
    }

    /** T20 review #53: drops the kept "waiting for which one" tray item once the person answers. */
    internal fun clearChoiceTray(choice: VoiceChoices) {
        val kept = choice.keptWords?.takeIf { it.isNotBlank() } ?: return
        settings.waiting()
            .filter { it.text == kept && it.why == "waiting for which one" }
            .forEach { settings.dropWaiting(it.id) }
    }

    /** 38/4.1 True when a request with exactly this [text] waits in the tray (a Queue button shows as queued then). */
    fun isQueued(text: String): Boolean = settings.waiting().any { it.text == text }

    /** 38/4.1 Puts [text] in the tray unless it is there already: a Queue button tapped twice, or first, second, first, queues each request once. True when it was added now. */
    internal fun queueOnce(text: String, why: String): Boolean {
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
    internal suspend fun editFirst(text: String, source: Source): Answer {
        val turnStartedAt = now
        val turnStage = if (source == Source.VOICE) "voice_edit" else "typed_edit"
        working.value = "Reading your request…"
        val baseOrder = RoutingPolicy.filterModels(fallbackOrder(TaskClass.LIGHT), routingSnapshot()).allowed
        // T60: third-party providers get no remarks or typed talk unless the person allowed private data for them.
        val order = if (source == Source.TEXT || source == Source.VOICE) {
            RoutingPolicy.filterForTalk(baseOrder, settings::allowPrivate).allowed
        } else {
            baseOrder
        }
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
                is EditPlan.Reply -> {
                    logTurn(text, turnStage, "reply", "ok", turnStartedAt)
                    replied(plan.text, source, model, wrote = false)
                }
                is EditPlan.Offload -> {
                    logTurn(text, turnStage, "offload", plan.reason, turnStartedAt)
                    offload(text, source, "deep: ${plan.reason}", captured = capture(text, source))
                }
                is EditPlan.Act -> {
                    val choice = plan.calls.joinToString(",") { it.name }.ifBlank { "act" }
                    val answer = act(plan.calls, candidates, text, source, model, ws)
                    val res = when (answer) {
                        is Answer.Replied -> if (answer.wrote) "acted" else "replied"
                        is Answer.HandedOff -> "handed_off"
                        is Answer.HandOffCard -> "hand_off_card"
                        is Answer.UseVoice -> "use_voice"
                        is Answer.Deferred -> "deferred"
                        is Answer.Failed -> "failed"
                        is Answer.WithTalk -> "with_talk"
                    }
                    logTurn(text, turnStage, choice, res, turnStartedAt)
                    answer
                }
                // 14/2.2 how things stand is read from the graph, never answered from the planned list; what is planned is listed by the phone itself.
                is EditPlan.Brief -> {
                    JarvisLog.i("Memory", "routed: brief ${plan.kind.id}" + if (plan.force) " (forced)" else "")
                    logTurn(text, turnStage, "brief:${plan.kind.id}", "ok", turnStartedAt)
                    briefNow(plan.kind, source, plan.force, text)
                }
                is EditPlan.Truth -> {
                    JarvisLog.i("Memory", "routed: truth (read from the graph)")
                    logTurn(text, turnStage, "truth", "ok", turnStartedAt)
                    askOnPhone(text, source)
                }
                is EditPlan.Plan -> {
                    JarvisLog.i("Memory", "routed: plan (the planned list)")
                    logTurn(text, turnStage, "plan", "ok", turnStartedAt)
                    replied(PlanAnswer.render(ws, clock::describe), source, model, wrote = false)
                }
                is EditPlan.Note -> {
                    logTurn(text, turnStage, "note", plan.why, turnStartedAt)
                    note(text, source, model, plan.why)
                }
                // 40/6.1 a what-if about today's timing is worked out by the phone itself (pure, read only, nothing is written and no date is chosen)
                is EditPlan.Ripple -> {
                    JarvisLog.i("Memory", "routed: day ripple (worked out on the phone)")
                    logTurn(text, turnStage, "ripple:${plan.what}", "ok", turnStartedAt)
                    replied(dayRipple(plan.what, plan.lateBy, plan.to), source, model, wrote = false)
                }
            }
        }
        logTurn(text, turnStage, "offload", "no_model", turnStartedAt)
        return offload(text, source, "offloaded first: no model could read the request", captured = capture(text, source))
    }

    /**
     * 14/3.2 Asks Gemini to refresh the Basics: the request waits in the tray (once: not again while one waits or was sent within [Basics.REPEAT_GUARD_MS]). 30/4.3 It no longer copies the bundle and posts an
     * "Open Gemini" notification on its own: the request is one more thing waiting, shown on the Waiting for Gemini card, and the person's tap there (or the daily notification) carries it. True when a request was made now.
     */
    internal fun askGeminiForBasics(why: String): Boolean {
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
    internal fun scheduleTalkRecord() {
        talkJob?.cancel()
        talkJob = launchQuietly {
            kotlinx.coroutines.delay(Talks.IDLE_MS + 1_000L)
            recordTalks()
        }
    }

    /** A background step on the app's scope that logs a failure instead of throwing; without a main dispatcher (a unit test that did not set a scope) nothing is launched. */
    internal fun launchQuietly(block: suspend () -> Unit): kotlinx.coroutines.Job? = try {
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
            memoryWrites.recordTalkTranscript(
                id = id,
                timeZone = currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName(),
                startedMs = g.first().at,
                endedMs = g.last().at,
                source = source,
                summary = Talks.summary(g),
                lines = Talks.linesOf(g),
                aboutIds = about,
                nowMs = now,
            )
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
        val snapshot = routingSnapshot()
        val taskClass = RoutingPolicy.briefTaskClass(snapshot)
        val order = RoutingPolicy.filterModels(fallbackOrder(taskClass), snapshot).allowed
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
    internal fun confirmBasics(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet) {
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
    internal suspend fun planFacts(aboutId: String): PlanFacts? {
        if (!settings.neo4jConfigured || !settings.graphReady) return null
        return try {
            val facts = memoryReads.readPlanFacts(aboutId) ?: return null
            PlanFacts(
                gone = facts.gone,
                title = facts.title,
                words = facts.words,
                repeatEveryMin = facts.repeatEveryMin,
                repeatLeft = facts.repeatLeft,
                talk = facts.talk,
            )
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
    internal suspend fun followUpUnanswered(aboutId: String) {
        val clock = jarvis.agent.clock
        val ws = currentWorkingSet()
        val intention = ws?.intentions?.firstOrNull { it.aboutId == aboutId }
        // 21/3.5 the view first: behind the wall the raised step already left the view (it was recorded as raised), so what it was comes from that entry; and a change the phone made to the item ends it.
        val raisedAction = if (wall) changes.all().lastOrNull { it.kind == ChangeKind.RAISED && it.target.id == aboutId }?.values?.get(PhoneChange.ACTION) else null
        val action = intention?.action ?: raisedAction
        if (action != null && action != "remind") return
        if (wall && changes.active().any { it.status != ChangeStatus.PROPOSED && it.target.id == aboutId && it.kind in setOf(ChangeKind.DONE, ChangeKind.SKIPPED, ChangeKind.ACK_STEP, ChangeKind.CANCEL_STEP, ChangeKind.WORKING_ON_IT) && it.at > settings.wakeLog().lastSpokeAt - 60_000L }) return
        val facts = planFacts(aboutId) ?: return
        if (facts.gone != null) return
        val every = facts.repeatEveryMin ?: return
        val title = facts.title ?: intention?.about ?: return
        val cutoffMs = ws?.deadlines?.firstOrNull { it.id == aboutId }?.let { if (it.hard) it.dueMs else it.nudgeWindowMs ?: it.dueMs }
            ?: intention?.windowEndMs
            ?: changes.all().lastOrNull { it.status != ChangeStatus.PROPOSED && it.target.id == aboutId }?.let { it.long(PhoneChange.WINDOW_END) ?: it.long(PhoneChange.DUE) }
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
            // 74/2.1 "Kept in your inbox" only when a Capture is really queued; otherwise the text waits in the tray, where it shows with Drop.
            if (settings.neo4jConfigured && settings.graphReady) {
                recordCapture(talk, ChangeKind.NOTE, "chat", ChangeTarget(null, "note", words.take(60)), words)
                if (captureTalk(talk)) return "Kept in your inbox: Gemini files it."
                changes.remove { it.capture == talk.captureId }
                recomputeView()
            }
            addToTray(words, Source.TEXT, "kept: shared from another app", listOf("kept on the phone as said; Gemini files it"), null)
            return "Kept on this phone only: your memory is not connected. It waits in the queue, where you can drop it."
        }
        val id = keepAsNote(words, Source.TEXT, "shared from another app")
        return if (id != null) "Kept, and queued for Gemini to file." else "Kept on the phone and queued for Gemini to file; it reaches your memory when the connection is back."
    }

    fun keepSharedAsync(text: String, done: (String) -> Unit) { jarvis.scope.launch { done(keepShared(text)) } }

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
    internal class EditsMade(val lines: List<String>, val wrote: Boolean, val queued: Boolean)

    /** Makes the changes of an edit and answers in the phone's own words (no second request): what it did, or why it could not. */
    private suspend fun act(calls: List<ToolCall>, candidates: List<Candidate>, text: String, source: Source, model: ModelRef, ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): Answer {
        val made = applyCalls(calls, candidates, text, source, ws)
        return replied(made.lines.joinToString(" "), source, model, made.wrote)
    }

    /**
     * Makes each call in order: the typed edits through [EditWrites], the quiet, the journal and the screen the phone does itself. The one place changes are made, for a model's tool calls
     * ([act]) and for a tap that needs no model ([editNow]) alike (09/2.6). The cache shows each change at once; the next read of memory confirms it.
     */
    internal suspend fun applyCalls(calls: List<ToolCall>, candidates: List<Candidate>, text: String, source: Source, ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): EditsMade {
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
            // 145/38.1 (T45, decided by proxy, ADR-028): a spoken move of a reminder that already has a time waits for a tap; the old one keeps ringing.
            if (call.name == EditTools.POSTPONE && source == Source.VOICE) {
                val item = byId[PhoneTools.arg(call, "id")]
                if (item != null && currentWorkingSet()?.intentions.orEmpty().any { it.aboutId == item.id }) {
                    val to = PhoneTools.arg(call, "until")
                    choices.value = VoiceChoices(
                        question = "Move “${item.title.take(60)}”" + (if (to.isBlank()) "?" else " to ${to.replace('T', ' ')}?"),
                        options = listOf("Yes, move it"),
                        recommended = -1,
                        why = "The old reminder still rings until you tap.",
                        allowNone = true,
                        expiresAtMs = now + 120_000L,
                        onPick = { scope.launch { applyCalls(listOf(call), candidates, "", Source.TEXT, ws) } },
                    )
                    lines += "Not moved yet. Tap “Yes, move it” on the screen; until then the old reminder stays."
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

    internal fun tool(name: String, vararg args: Pair<String, String>) = ToolCall("tap", name, JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) }))

    /** A tick on Today: [outcome] is done, skipped, partial or missed. The item's reminder ends with done or skipped. */
    suspend fun tick(item: Candidate, outcome: String = "done"): EditNowResult =
        editNow(listOf(tool(EditTools.MARK, "id" to item.id, "outcome" to outcome, "note" to "$outcome, from Today")), listOf(item)).also {
            if (it.ok) {
                recordActed(item.id, item.title)
                if (outcome.equals("done", ignoreCase = true)) StageEvents.emit(CoachStageEvent.TaskDone)
            }
        }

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

    internal fun handOff(text: String, source: Source, why: String, saved: List<String> = emptyList(), captured: String? = null): Answer =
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
    internal fun handOffTalk(c: Inbox.Capture, talk: com.kbhatiya999.jarvis.core.Talk) {
        val host = handOffHost ?: return changesReady(ChangesReady.of(c, Questions.mark(talk.proposals), c.endedAt))
        // 36/3.1 The talk waits in the tray with the rest (the same request, why and context the hand-off would carry) and a notification opens the Gemini tab, the one place that hands it over.
        val (request, why, saved) = TalkHandOff.parts(talk.forGemini, c.id, talk.notes)
        handOffStarted() // 30/4.3 the person asked Gemini in the talk
        addToTray(request, Source.VOICE, why, saved, c.id)
        host.offerTab(settings.waiting().size)
        jarvis.chats.note(Message.ROUTE, "from your talk · waiting to be handed over")
        JarvisLog.i("Memory", "talk queued for the hand-off with ${talk.forGemini.size} question(s) and its notes")
    }

    internal fun defer(text: String, source: Source, reason: String): Answer {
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
            memoryReads.readHandOffReplies(since)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        when {
            !r.hasRows && lastSettledAt >= since -> { // 33/4.4 the read already settled entries since the hand-off (an older skill writes no settled_at)
                jarvis.chats.note(Message.DECISION, "Gemini applied what this phone sent since the hand-off. My copy now matches your memory.")
                settings.clearPendingHandOffs()
            }
            r.hasRows -> {
                val titles = r.titles.joinToString("; ") { it.take(140) }
                jarvis.chats.note(Message.DECISION, "Since the hand-off, memory has ${r.rowCount} new entr${if (r.rowCount == 1) "y" else "ies"}: $titles")
                settings.clearPendingHandOffs()
                refreshWorkingSet()
            }
            now - since > HANDOFF_WAIT_MS -> {
                jarvis.chats.note(Message.DECISION, "Nothing new in memory since the hand-off to Gemini (${jarvis.agent.clock.describe(since)}). Did you paste and send it?")
                settings.clearPendingHandOffs()
            }
        }
    }

    /** Small Win #9: Active Day Mode (`Office`, `WFH`, `Weekend`) for today's calendar date. */
    fun currentDayMode(): DayMode = wakePlanUseCase.currentDayMode()

    fun isDayModeConfirmedToday(): Boolean = wakePlanUseCase.isDayModeConfirmedToday()

    /** 65/1.2 True once morning wake time has arrived (or morning check-in already fired today). */
    fun afterMorningWake(): Boolean = wakePlanUseCase.afterMorningWake()

    fun setDayMode(mode: DayMode): String = wakePlanUseCase.setDayMode(mode)

    fun voiceSetDayMode(raw: String, done: ((String) -> Unit)? = null): String = wakePlanUseCase.voiceSetDayMode(raw, done)

    /** 42/2.1 Effective daily anchors: local phone edits merged over `Person.anchors` and `Basics.payload.anchors`. */
    fun effectiveAnchors(): List<Basics.Anchor> = wakePlanUseCase.effectiveAnchors()

    /** 42/2.1 Today's resolved approximate time bands from [effectiveAnchors], `sleepHours`, and `freeFromHour`. */
    fun resolvedBands(): List<LivingDay.BandWindow> = wakePlanUseCase.resolvedBands()

    /**
     * 42/2.1 Persists phone-edited daily [anchors] locally, refreshes wake timers, and syncs to Neo4j respecting the inbox wall:
     * behind the wall it records a `NOTE` + `Capture` for Gemini to set `Person {id: 'me'}.anchors`; when the wall is off it writes `Person {id: 'me'}.anchors` directly.
     */
    fun savePhoneAnchors(anchors: List<Basics.Anchor>): String = wakePlanUseCase.savePhoneAnchors(anchors)

    internal fun wakeRules(): WakeRules = wakePlanUseCase.wakeRules()

    internal fun todaySlots(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): List<RoutineSchedule.Slot> = wakePlanUseCase.todaySlots(ws)

    internal fun dayStart(): Long? = livingDayUseCase.dayStart()

    internal fun speakState(senses: Senses?, log: WakeLog): SpeakPolicy.State = livingDayUseCase.speakState(senses, log)

    internal fun derivedRaises(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): List<Intention> = livingDayUseCase.derivedRaises(ws)

    internal fun gateRules(): Batch.Rules = livingDayUseCase.gateRules()

    /** "20:00": the clock time of [ms] on its day (for the words of a readiness check and the day block). */
    fun hhmmOf(ms: Long): String = livingDayUseCase.hhmmOf(ms)

    /** 40/6.1 The day's facts: the anchors of the working set, today's appointments, routine slots with a time and planned steps, the clock and the person's sleep length and free-from hour. Null before anything was read. */
    fun dayInput(): LivingDay.Input? = livingDayUseCase.dayInput()

    /** 40/6.1 Today's plan worked out backwards from the anchors ([LivingDay.build]), or null before anything was read. */
    fun dayPlan(): LivingDay.Plan? = livingDayUseCase.dayPlan()

    /** 40/6.1 The answer to "what if X runs late / starts at HH:MM?": one plain sentence, today only. Reads nothing, writes nothing, picks no date. [toText] is a 24-hour "HH:MM" or empty; [lateBy] minutes or null. */
    fun dayRipple(what: String, lateBy: Int?, toText: String?): String = livingDayUseCase.dayRipple(what, lateBy, toText)

    /** 40/6.2 The readiness checks Today shows: the check's time has come (the lead before the prerequisites are due), it has not started and was not answered "ready". */
    fun readyCards(): List<ReadyChecks.Source> = livingDayUseCase.readyCards()

    /** 40/6.2 "Ready": the person's own answer, kept on this phone for today. Changes nothing in the graph. */
    fun ackReady(s: ReadyChecks.Source) = livingDayUseCase.ackReady(s)

    /** 40/4.1 The ask windows in force: the graph's (read-only, written by Gemini from what the person said) when it has any, else the local fallback of the speak-up page, else none. */
    fun effectiveAsks(): AskWindows.Windows = livingDayUseCase.effectiveAsks()

    /** 65/1.2 Current AskWindow status (`Active` / `Quiet` / `None`) for the `Today` screen badge. */
    fun askWindowStatus(): AskWindows.Status = livingDayUseCase.askWindowStatus()

    @kotlin.concurrent.Volatile
    var lastHandOffSyncVersion: Long? = null
        internal set

    /** Small Win #3: Reads current `PhoneSync.version` directly from Neo4j without pulling the full WorkingSet. */
    suspend fun readPhoneSyncVersion(): Long? = livingDayUseCase.readPhoneSyncVersion()

    /** Small Win #3: Polls `PhoneSync.version` every [pollEveryMs] (up to [timeoutMs]); when bumped above baseline, refreshes memory & returns true. */
    suspend fun awaitSyncBumpAndRefresh(
        timeoutMs: Long = 120_000L,
        pollEveryMs: Long = 2_000L,
        baselineOverride: Long? = null,
        shouldStop: (() -> Boolean)? = null,
    ): Boolean = livingDayUseCase.awaitSyncBumpAndRefresh(timeoutMs, pollEveryMs, baselineOverride, shouldStop)

    /** 30/4.3 Marks that the person started a hand-off to Gemini now (their own tap or words): the notices it brings are posted, and what had joined the Gemini card is cleared by it. */
    fun handOffStarted() = livingDayUseCase.handOffStarted()

    /**
     * 30/3.1 Every unprompted notification that is not a talk asks here before it is posted ("N changes ready", "Open Gemini", a helper notice, an answer that arrived late, a deeper answer): the gate decides,
     * the ledger records what was done, and the caller posts only when the decision [SpeakPolicy.Decision.interrupts]. A [SpeakPolicy.Decision.Digest] is kept in the ledger for the digest (Step 4.3 shows it).
     * [title] is the words for the ledger and the log. Notices of the person's own doing ([SpeakPolicy.Kind.REPLY]) are always admitted: the gate only counts them.
     */
    fun admit(origin: SpeakPolicy.Origin, id: String = origin.name.lowercase().replace('_', '-'), title: String = id): SpeakPolicy.Decision =
        // 107/1.1 Payment mode: nothing is posted
        if (settings.paymentMode) SpeakPolicy.Decision.Drop("stopped while paying") else livingDayUseCase.admit(origin, id, title)

    /** 30/3.2 The exact timer said its reminder: a ledger row, so the day's list of what was raised is complete and the same step is not raised again by the planner. A timer is the person's own: it is never refused or counted in the budget. */
    internal fun recordTimerSaid(aboutId: String?, text: String, atMs: Long, timerId: String) = livingDayUseCase.recordTimerSaid(aboutId, text, atMs, timerId)

    // ---- 30/4 and 30/5: the cards, the Gemini backlog, the morning and the sort time

    internal val todayCardsUseCase: TodayCardsUseCase by lazy {
        TodayCardsUseCase(
            workingSet = { currentWorkingSet() },
            ledger = { settings.ledger() },
            climbLater = { settings.climbLater(it) },
            stuckKept = { settings.stuckKept(it) },
            setStuckKept = { id, until, at -> settings.setStuckKept(id, until, at) },
            lapsedHard = { lapsedHard },
            now = { now },
            tickItem = { tick(it).text },
        )
    }

    /** 30/4.2 The items that need the person, for the cards at the top of Today: raised three times with no answer, or a hard deadline whose step lapsed; not the ones put off with "later". */
    fun todayCards(): List<Climb.Card> = todayCardsUseCase.todayCards()

    // ---- 31: the Stuck card, the structure and reorganising by asking Gemini in exact words

    /** 31/1.2 The stuck deadlines to show on Today now: a deadline that passed for a week, or was raised three times with no real answer, and was not kept. */
    fun stuckCards(): List<Stuck.Card> = todayCardsUseCase.stuckCards()

    /**
     * 31/1.2 An exit of the Stuck card. Done is the usual tick (a `done` change Gemini's script applies); Keep silences the card for [Stuck.KEEP_MS] and writes nothing. 40/2.1 Move, Only a reminder and Drop are
     * no longer buttons: the phone does not choose a date or an end, the person says it ([Suggest.stuckPhrases]) and the Gemini Jarvis skill decides at Hand over. Returns what to tell the person.
     */
    suspend fun stuckExit(card: Stuck.Card, exit: Stuck.Exit): String = todayCardsUseCase.stuckExit(card, exit)

    // ---- 31/3 plan ahead: the lookahead, the what-if and the suggestions

    /** "Thu 5 Dec" for a local day: the screen's and the suggestions' day writer. */
    fun dayName(d: RoutineSchedule.Day): String = cardsUseCase.dayName(d)

    /**
     * 31/3.1 What the lookahead engine projects, from the phone's copies: the horizon read, the catalogue's dated wants and the working set (today's closed slots). Null before the horizon was read. Items waiting
     * to be ended by Gemini leave the plan as they leave the lists; private items are left out when [privateAllowed] is false.
     */
    fun lookaheadInput(privateAllowed: Boolean = true): Lookahead.Input? = cardsUseCase.lookaheadInput(privateAllowed)

    /** 31/3.1 The plan of the next [days] days (null before the horizon was read). */
    fun lookaheadPlan(days: Int, privateAllowed: Boolean = true): Lookahead.Plan? = cardsUseCase.lookaheadPlan(days, privateAllowed)

    /**
     * 40/2.2 The chip of an item ("Project · Work", "Task · Health", "Goal · No home yet"): its PARA kind and its home, from the phone's read-only catalogue copy ([ItemHome]). [fallbackKind] is said when the copy
     * does not hold the item (a copy older than the item). Read-only; the caller observes [catalogue] to redraw when the copy is read again.
     */
    fun itemChip(id: String, fallbackKind: String = "Item"): String = cardsUseCase.itemChip(id, fallbackKind)

    /** 40/2.2 The plain line under a row for what the item needs first and what is in its way, from the catalogue copy (null when none is known). */
    fun itemDepends(id: String): String? = cardsUseCase.itemDepends(id)

    /** 40/2.1 The sentences to say about a deadline that keeps coming back: a small task (a Task) is also offered to lose its date. */
    fun stuckPhrases(id: String, title: String): List<String> = cardsUseCase.stuckPhrases(id, title)

    /** 31/3.4 Every suggestion the rules find that is not switched off or muted (the Plan ahead screen lists them). */
    fun suggestionsAll(privateAllowed: Boolean = true): List<Suggest.Suggestion> = cardsUseCase.suggestionsAll(privateAllowed)

    /** 31/3.4 The suggestions that are cards on Today now: at most [Suggest.MAX_CARDS]. A stuck deadline is not repeated here: it is the Stuck card above. */
    fun suggestions(privateAllowed: Boolean = true): List<Suggest.Suggestion> = cardsUseCase.suggestions(privateAllowed)

    /**
     * 31/3.4 Every suggestion asks the gate: a [SpeakPolicy.Candidate] of [SpeakPolicy.Origin.SUGGESTION] with urgency 0, which the gate always answers with the digest, and the ledger keeps one row a day for
     * it so the digest and the morning brief can say it. Nothing here speaks, posts or asks a model. Private items are left out (the digest is spoken in a brief).
     */
    fun admitSuggestions(): Unit = cardsUseCase.admitSuggestions()

    /** 31/3.4 "Not now" on a suggestion: it is muted for 30 days from the second time. Returns what to tell the person. */
    fun suggestionNotNow(s: Suggest.Suggestion): String = cardsUseCase.suggestionNotNow(s)

    // ---- 31/6.4 and 6.5 reviews and the day's goal link

    internal fun catalogueItems(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = cardsUseCase.catalogueItems()

    /** 47/3.2 Cached Catalogue with unsettled local [PhoneChange] mutations projected on top when [wall] is on. */
    internal fun projectedCatalogue(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = cardsUseCase.projectedCatalogue()

    /** 31/6.4 The reviews open now and not yet handled or hidden today, heaviest first (pure [Reviews.open] and [Reviews.visible] over the copies). */
    fun reviewsVisible(): List<Reviews.Due> = cardsUseCase.reviewsVisible()

    /** 31/6.4 The one review card Today shows (at most one a day), or null. */
    fun reviewCard(): Reviews.Due? = cardsUseCase.reviewCard()

    /** "skipped 3 times: move it or turn it off" for the card's kind, or null. */
    fun reviewSkipNote(d: Reviews.Due): String? = cardsUseCase.reviewSkipNote(d)

    /** 31/6.4 The evening wrap's one line about the waiting review (null when none). */
    fun reviewWrapLine(): String? = cardsUseCase.reviewWrapLine()

    /**
     * 31/6.4 Every open review asks the gate once a day: a [SpeakPolicy.Candidate] of [SpeakPolicy.Origin.REVIEW] with urgency 0, which the gate always answers with the digest (never a voice or a notification);
     * the ledger row is what the digest and the morning brief can say. Nothing here speaks, posts or asks a model.
     */
    fun admitReviews(): Unit = cardsUseCase.admitReviews()

    /** 31/6.4 What the review of [d] is made from: counts and titles of the phone's copies. */
    fun reviewPack(d: Reviews.Due): List<String> = cardsUseCase.reviewPack(d)

    /** 31/6.4 "Start" on a review card: the pack goes to Gemini as one request through the usual hand-off (nothing new is asked of a phone model), and the occurrence is marked handed. */
    fun startReview(d: Reviews.Due, done: (String) -> Unit = {}): Unit = cardsUseCase.startReview(d, done)

    /** 31/6.4 "Not now" on a review card. A weekly one rolls to the next Sunday at the second; the others stay and only hide for the day. */
    fun reviewNotNow(d: Reviews.Due): String = cardsUseCase.reviewNotNow(d)

    /** 31/2.1 The structure from the phone's copies (pure [ParaTree.build]); empty before the catalogue was read. Logs the row counts once per read of the catalogue. */
    fun paraTree(privateAllowed: Boolean = true): ParaTree.Tree = cardsUseCase.paraTree(privateAllowed)

    /** 31/2.4 Where an item lives in the structure (Today links its rows there), or null when the catalogue copy does not know it. */
    fun paraPath(id: String): ParaTree.Path? = cardsUseCase.paraPath(id)

    fun paraLookup(): ParaTree.Lookup = cardsUseCase.paraLookup()

    /** 31/2.3 The preview of a menu action on [target] from the phone's copy: what it would touch, and the exact words it sends. */
    fun reorgPreview(op: ReorgRequest.Op, target: ReorgRequest.Target, arg: ReorgRequest.Arg = ReorgRequest.Arg()): ReorgRequest.Preview = cardsUseCase.reorgPreview(op, target, arg)

    /**
     * 31/2.3 Sends a previewed request: a Capture whose User line is the request and whose proposal carries the exact ids with `confirmed` set to those words ([ReorgRequest.Preview.proposal]), and a `note` entry
     * (op and ids) so the phone's view changes at once. It joins "N changes ready"; the person hands it to Gemini with the Waiting for Gemini card ([handOffBacklog]). Returns what to tell them.
     */
    fun askGeminiToReorganise(p: ReorgRequest.Preview): String = cardsUseCase.askGeminiToReorganise(p)

    /**
     * 31/5.1 Sends a previewed request as one `reorg` change: appended to the phone's change log (the existing wall statement writes it as a `PhoneChange`, nothing else is added to the wall), applied to the
     * phone's view at once by the overlay and to Gemini's records by the apply script of the skill. It joins "N changes ready" like any phone change. Returns what to tell the person.
     */
    fun sendReorg(p: ReorgRequest.Preview): String = cardsUseCase.sendReorg(p)

    /** 31/5.4 The reorganisations Gemini applied in the last 30 days that can still be undone, newest first. */
    fun undoable(): List<ReorgUndo.Offer> = cardsUseCase.undoable()

    /** 31/5.4 The preview of undoing [offer] (what it puts back), from the phone's copy. */
    fun undoPreview(offer: ReorgUndo.Offer): ReorgRequest.Preview = cardsUseCase.undoPreview(offer)

    internal fun cardIds(ledger: Ledger, ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): Set<String> = cardsUseCase.cardIds(ledger, ws)

    /** 30/4.3 What was kept aside by the gate, for the digest card on Today (the cards' items are not repeated there). */
    fun digestItems(): List<Digest.Item> = cardsUseCase.digestItems()

    /** 41/2.1 & 41/6.1 Unified Decide stack on Today (Needs you, Keeps coming back, BuJo migration, Review, Suggestions, Waiting for a good moment). */
    fun decideCards(privateAllowed: Boolean = true): List<Decide.Card> = cardsUseCase.decideCards(privateAllowed)

    /** 41/6.1 Act on a BuJo migration card on Today: keep (suppress local re-ask), queue Future log horizon, or queue drop. */
    fun decideMigration(m: Basics.Migrating, choice: Decide.MigrationChoice, done: (String) -> Unit = {}): String = cardsUseCase.decideMigration(m, choice, done)

    /** 41/6.2 Non-dated active/waiting wants parked in BuJo Future Log / Someday-Maybe horizons (`future` or `month`). */
    fun futureLog(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = cardsUseCase.futureLog()

    /** 41/2.2 BuJo Day Close summary for Today (routines done, tasks finished today, slipped hard deadlines, due follow-ups). */
    fun dayClose(): DayClose.Summary? = cardsUseCase.dayClose()

    /** 41/2.2 Live counts for the 5-step Guided Weekly Review sheet. */
    fun weeklyReviewSteps(): List<WeeklyReviewPack.Step> = cardsUseCase.weeklyReviewSteps()

    /** 30/6.2 The last 7 days of talks, notifications, digests, answers, silent looks and model runs, and what the tuning did about them (the page When Jarvis speaks up shows it). */
    /** 31/4.3 How the routines went, one line each ("3 of 5 this week"), "not enough data yet" with few reports; from the phone's copy, no request. Empty when no routine has a schedule. */
    fun adherenceLines(): List<String> = cardsUseCase.adherenceLines()

    /** 31/4.3 The line a routine's row on Today adds, or null (a routine nobody scheduled, or no clock day). */
    fun adherenceLine(r: com.kbhatiya999.jarvis.core.memory.local.WorkingSet.Routine): String? = cardsUseCase.adherenceLine(r)

    fun weeklyReport(): Weekly.Report = cardsUseCase.weeklyReport()

    /** 30/4.2 "Later" on a card: it hides for [Climb.LATER_MS] and comes back if the deadline still stands. The person answered, so the ledger notes it too. */
    fun cardLater(id: String): Unit = cardsUseCase.cardLater(id)

    /** 30/4.2 The person acted on an item (done, skipped, moved): its back-off and climb end, and nothing about it is raised again for the step they moved. */
    internal fun recordActed(item: String, title: String): Unit = cardsUseCase.recordActed(item, title)

    /** 30/4.3 What waits for Gemini: the captured talks, the changes they drafted and the phone made, and the requests in the tray (the talk and phone-change requests are counted as talks and changes, not twice). */
    fun backlog(): GeminiBacklog.Backlog = cardsUseCase.backlog()

    /** 69/2 True when Jarvis Memory / Neo4j auth is signed out, expired, or disconnected. */
    fun isMemorySignedOut(): Boolean = cardsUseCase.isMemorySignedOut()

    /** 40/3.1 What waits for Gemini, line by line: the same sources as [backlog] (so its count matches the card and what Hand over sends). The queue strip draws it. */
    fun queueView(): QueueView.View = cardsUseCase.queueView()

    /** 78/1.3 Setup steps that were ready and now need doing again (a refused sign-in or key, another Gemini account). */
    fun setupExpired(): List<com.kbhatiya999.jarvis.core.setup.ExpiredStep> = setupSignalsUseCase.setupExpired()

    /** 78/1.3 Tells the setup registry that something refused a sign-in, a key or an account. */
    fun reportSetupEvent(event: com.kbhatiya999.jarvis.core.setup.ReAuthEvent) = setupSignalsUseCase.reportSetupEvent(event)

    /** 78/1.3 A setup step is ready again. */
    fun markSetupStepOk(stepId: String) = setupSignalsUseCase.markSetupStepOk(stepId)

    internal fun noteKeyAuth(p: Provider, keyId: String, refused: Boolean) = setupSignalsUseCase.noteKeyAuth(p, keyId, refused)

    /** 67/2 One-tap queue hygiene action on `QueueStrip` when local count > 0 while remote unsettled count is 0. */
    fun clearSyncedQueue() = handOverBacklogUseCase.clearSyncedQueue()

    /** Small Win #9 / Quick Win Patch: Syncs `AttentionPacer` deadline fingerprints, cancels stale pre-nudge alarms, and refreshes wake timers on `PhoneSync` shifts. */
    internal fun reconcileDeadlineShifts(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet,
        forcePlan: Boolean = false,) = handOverBacklogUseCase.reconcileDeadlineShifts(ws, forcePlan)

    /** Retries local writes set aside in [WriteQueue.FAILED] by moving them back to the outbox and flushing. */
    suspend fun retryFailedWrites(): Int = handOverBacklogUseCase.retryFailedWrites()

    /** Discards local writes set aside in [WriteQueue.FAILED]. */
    suspend fun dismissFailedWrites(): Int = handOverBacklogUseCase.dismissFailedWrites()

    internal fun legacyBasicsNeeded(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet): Boolean = handOverBacklogUseCase.legacyBasicsNeeded(ws)

    /** 38/2.2 Something would go out with Hand over: what the card counts, the unsorted, the unsorted journal, or Basics that are due (the tab's button says "Open Gemini" when this is false). */
    fun toHandOver(): Boolean = handOverBacklogUseCase.toHandOver()

    /** 38/2.1 How many of the phone's changes Gemini must apply ([PhoneChange.forGemini]): the one number the card, the hand-over and its request use. */
    fun phoneChangesWaiting(): Int = handOverBacklogUseCase.phoneChangesWaiting()

    /**
     * 38/2.2 The one button of the Gemini tab: **everything that needs sorting goes in one hand-off, with no Queue first.** In this order: (1) the phone's changes are written to the graph (awaited: when that fails
     * they are not claimed as waiting, and the line says so); (2) the requests the Queue buttons make, made here when they are not queued yet: the talks (the named Capture ids the phone knows, then the
     * graph's own count of Captures waiting), the phone's changes, the unsorted, the journal, and the Basics when they are older than [Basics.STALE_MS] and not asked for lately; (3) the person's own requests in the
     * tray come after. They go out as one bundle ([copyWaiting]); what does not fit ([Offload.BUNDLE_MAX_ITEMS]) stays in the tray and the line names it. Not interactive: only queued and the tab is offered
     * (36/3.1). The person started it, so what it brings (Open Gemini, the helper's notices) is posted. Returns one line to tell them.
     */
    suspend fun handOffBacklog(target: GeminiTarget = GeminiTarget.DEFAULT, interactive: Boolean = true, copyOnly: Boolean = false, autoReturn: Boolean = false): String = handOverBacklogUseCase.handOffBacklog(target, interactive, copyOnly, autoReturn)

    /**
     * 30/4.3 The one quiet notification a day about what waits for Gemini, at the sort time (the evening wake). Not posted when nothing waits, when it was posted today already (or refused: the gate may keep
     * it for the digest), or when the person turned "N changes ready" off. Its tap is [handOffBacklog]. True when it was posted.
     */
    internal fun dailyNotice(): Boolean = attentionUseCase.dailyNotice()

    /**
     * 30/5.1 + 42/1.1 The phone was unlocked (`ACTION_USER_PRESENT` / interactive check on Android). Inside the morning band and outside quiet hours, once a day, it schedules the Morning Check-in in +3 s
     * using a short [MORNING_PENDING_MS] debounce without burning [MemorySettings.morningDay] before actual delivery.
     */
    fun onUnlocked(): Boolean = attentionUseCase.onUnlocked()

    /** 42/1.1 + 42/3.3 Marks today's Morning Check-in as delivered once speech starts or its fallback notification is posted. */
    fun markMorningDelivered() = attentionUseCase.markMorningDelivered()

    internal fun markBandEndDelivered(tag: String?) = attentionUseCase.markBandEndDelivered(tag)

    internal fun isMorningTalk(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak): Boolean = attentionUseCase.isMorningTalk(o)

    internal fun onProactiveDelivered(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak) = attentionUseCase.onProactiveDelivered(o)

    internal fun bandEndCheckIn(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): BandEnd.CheckIn? = attentionUseCase.bandEndCheckIn(ws)

    internal fun morningCandidates(ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = attentionUseCase.morningCandidates(ws)

    internal fun selectAttentionPick(
        ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?,
        state: SpeakPolicy.State,
        slots: List<RoutineSchedule.Slot> = todaySlots(ws),
        kindFilter: String? = null,
        forced: Boolean = false,
    ): AttentionItem? = attentionUseCase.selectAttentionPick(ws, state, slots, kindFilter, forced)

    /** 57/1.2 Snapshot of state burned at the end of [wakeNow] / [onProactiveDelivered] so mid-speech audio-focus loss can revert it cleanly. */
    internal data class WakeBurn(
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
    internal var pendingWakeBurn: WakeBurn? = null

    @kotlin.concurrent.Volatile
    internal var attentionRefreshedAtMs: Long = 0L

    @kotlin.concurrent.Volatile
    internal var activeAttentionItem: AttentionItem? = null

    @kotlin.concurrent.Volatile
    internal var attentionActionTaken: Boolean = false

    /** Quick Fix Patch: Marks that a real write/capture/dispatch tool ran during the active attention pitch. */
    fun markAttentionAction() = attentionUseCase.markAttentionAction()

    /** What a "Hey Jarvis" from a Home routine opens with: the words for the voice session's instructions and its first cue. */
    class RoutineOpening(val instructions: String, val cue: String)

    /**
     * 30/5.2 A "Hey Jarvis" from a Home routine is the person starting a talk: an addressed turn. What Jarvis had just raised (the latest talk or notification nobody had answered) counts as answered, and the first
     * one of the day opens with the morning brief (at most [Batch.Rules.maxSpoken] things: the urgent steps, the passed deadline asked once, the day's routine slots, the digest, or an unplanned-morning prompt).
     * Every item the opening mentions is marked answered in the ledger, so none of them is raised again. Nothing here asks a model.
     */
    fun routineOpening(): RoutineOpening? = attentionUseCase.routineOpening()

    /** Arms the one wake timer for the next look around (or cancels it when speaking up is off). Cheap: no reads. */
    fun planNextWake() {
        attentionUseCase.planNextWake()
        jarvis.agent.timedReminders.wakeQuiet()
    }

    /** Plan 59: Triggers an immediate `FLOOR` wake through [Agent.fire] for ADB/manual verification of live attention pitches. */
    fun triggerAttentionNow(kindFilter: String? = null) = attentionUseCase.triggerAttentionNow(kindFilter)

    /** Small Win #5: Returns all non-converted [AttentionItem]s sorted by weight DESC, dueMs ASC, and title ASC for `ReviewScreen`. */
    fun readinessItems(): List<AttentionItem> = attentionUseCase.readinessItems()

    /** Quick Win: Returns >7d unlinked `audit_mark: 'review'|'ungrounded'` clarify items suppressed from voice wakes. */
    fun staleClarifyItems(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = attentionUseCase.staleClarifyItems()

    /** Plan 66 (`66/1.2`): Official PARA + Horizon 2 Areas of Focus diagnostic (pure facts, zero synthetic status labels). */
    fun areaHealth(): AreaHealth.Report = attentionUseCase.areaHealth()

    /** Plan 66 (`66/1.3`): 3-stage GTD Weekly Review summary (Get Clear -> Get Current -> Get Creative). */
    fun weeklyReviewStages(): WeeklyReviewStages.Report = attentionUseCase.weeklyReviewStages()

    /** 65/1.1 Returns active undated (`due_kind = 'none'`) tasks whose `next_nudge_at` is >48h overdue, kept out of `Now`/`Today` and surfaced in `Review`. */
    fun staleUndatedNudges(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = attentionUseCase.staleUndatedNudges()

    /** Quick Win: Dispatches an atomic `@jarvis` archive pass for stale ungrounded items with `autoReturn = true`. */
    fun archiveStaleItems(items: List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry>): String = attentionUseCase.archiveStaleItems(items)

    /** Small Win #5 + #7: Composes a `@jarvis` update for complex/nuanced [item], marks converted, and launches Chrome with `autoReturn = true`. */
    fun dispatchAttentionFix(item: AttentionItem, decision: String): String = attentionUseCase.dispatchAttentionFix(item, decision)

    /** Small Win #7 + Quick Win Patch: Dispatches deterministic `essential` button taps in `ReviewScreen` safely through Gemini (`autoReturn = true`, respecting `inboxWall`). */
    suspend fun dispatchDirectEssential(item: AttentionItem, essential: Boolean): String = attentionUseCase.dispatchDirectEssential(item, essential)

    /** Large Win #1: Executes allowlisted single-node scalar updates via Tier A direct Cypher (`<1s`, zero Chrome), falling back to Tier B Chrome handover when needed. */
    fun voiceSetItemField(itemQuery: String,
        essentialStr: String,
        winStartStr: String,
        winEndStr: String,
        prepLeadStr: String,
        dueAtStr: String,
        horizonStr: String = "",
        statusStr: String = "",
        failed: ((String) -> Unit)? = null, done: (String) -> Unit) = voiceEditUseCase.voiceSetItemField(itemQuery, essentialStr, winStartStr, winEndStr, prepLeadStr, dueAtStr, horizonStr, statusStr, failed, done)

    /**
     * Large Win #1 (Tiered inboxWall): Patches local phone caches immediately (`< 5 ms`), cancels stale alarms on deadline moves,
     * executes allowlisted scalar writes directly against Neo4j (`Tier A`: node + `:PhoneChange {status:'applied'}` + `PhoneSync` bump in ~300–500 ms),
     * and falls back to `Tier B` (`GeminiPromptComposer` + Chrome `autoReturn = true`) only when the target is ineligible or not yet in Neo4j.
     */
    internal suspend fun applyDirectKnobUpdate(itemId: String,
        title: String,
        code: String? = null,
        kind: String = "",
        pacerKey: String?,
        spec: DirectKnob.Spec,
        fromVoice: Boolean = false,
        onVoiceReady: ((String) -> Unit)? = null,): String = voiceEditUseCase.applyDirectKnobUpdate(itemId, title, code, kind, pacerKey, spec, fromVoice, onVoiceReady)

    /** Small Win #5: Launches a live voice coaching turn directly on [item] when tapped from `ReviewScreen`. */
    fun pitchAttentionByVoice(item: AttentionItem): String = voiceEditUseCase.pitchAttentionByVoice(item)

    /**
     * Jarvis woke on its own: it reads what it knows again, checks it may speak, makes sure a planned talk still stands (Gemini may have moved it),
     * and lets the quick side decide what, if anything, is worth raising. Speaking up becomes a voice talk; silence is logged. Always re-arms.
     */
    suspend fun wake(plan: WakePlan): com.kbhatiya999.jarvis.core.agent.Outcome = wakeLifecycleUseCase.wake(plan)

    /**
     * 30/3.2 and 40/4.2 The latest raise got [reaction]: the ledger learns it, and each item in it is counted ([Neglect]): an answer ends the item's count; no answer or a "not now" is one more miss. A heavy item's
     * "not now" is the person's "not today" (40/4.3): it is settled as [Reaction.NOT_TODAY], counted apart (never a miss), and its step is tried again in the next ask window.
     */
    internal fun settleRaised(reaction: Reaction): Unit = wakeLifecycleUseCase.settleRaised(reaction)

    /**
     * 40/4.2 What counts for the neglect store without a talk ending: a quiet notification nobody answered for a day is one miss; a `later` the person gave an item, and a planned step that lapsed unraised
     * (counted where it is noticed, [recomputeView]), are one push back each. A `later` is counted once (its id is remembered) and only from the day this started, so the old log is not counted at once.
     */
    internal fun housekeepNeglect(): Unit = wakeLifecycleUseCase.housekeepNeglect()

    /**
     * A talk Jarvis started has ended. [userSpoke]: the person answered, which since 30/3.2 means an addressed turn (`LiveSession.lastTurnReplied`: a TV or a nearby voice does not count);
     * otherwise it was ignored, and the phone backs off. [declined]: they said "not now" (the voice ended the talk with that reason) and the item's cooldown grows.
     * The outcome goes on the talk's Move, what Jarvis knows is read again, and the next wake is re-planned from it.
     */
    fun talkEnded(userSpoke: Boolean, declined: Boolean = false): Unit = wakeLifecycleUseCase.talkEnded(userSpoke, declined)

    /**
     * 57/1.2 Opening speech for a proactive wake ([WAKE_SOURCE]) or a timed reminder ([com.kbhatiya999.jarvis.core.agent.TimedReminders.SOURCE])
     * was interrupted mid-speech by Android audio focus (`AUDIOFOCUS_LOSS` / `AUDIOFOCUS_LOSS_TRANSIENT`) before the user addressed it.
     * Avoids recording `Reaction.IGNORED` / incrementing `ignoredInARow`, reverts prematurely burned delivery state, and routes through
     * [undelivered] / `offerTalk` fallback.
     */
    fun talkInterrupted(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak): Unit = wakeLifecycleUseCase.talkInterrupted(o)

    internal fun undelivered(o: com.kbhatiya999.jarvis.core.agent.Outcome.Speak): Unit = wakeLifecycleUseCase.undelivered(o)

    /** A reply typed into a notification: it runs like any request, and the answer comes back as a notification (or a hand-off to copy for Gemini). */
    suspend fun replyFromNotification(text: String): Unit = wakeLifecycleUseCase.replyFromNotification(text)

    /** A voice conversation ended: a minute later (unless another starts) the quick side keeps what memory should have from it. */
    fun conversationEnded(): Unit = wakeLifecycleUseCase.conversationEnded()

    /**
     * What was said in Jarvis's chat that memory has not had yet (the voice model answered it alone): the quick side reads the transcript and
     * keeps what memory should hold. The lines are then marked as had, and old ones trimmed. Returns true when it ran.
     */
    suspend fun digest(): Boolean = wakeLifecycleUseCase.digest()

    /**
     * The phone noticed something (the screen, a call, Do Not Disturb): the graph's State slots follow, coarse and rate-limited, through the
     * queue. Both Jarvises read them; the raw signal never leaves the phone.
     */
    fun senseChanged(s: com.kbhatiya999.jarvis.core.memory.local.SenseSnapshot): Unit = wakeLifecycleUseCase.senseChanged(s)

    /** "Look around now" (to try it, or when the person wants Jarvis's take): the wake runs through the real alarm in a few seconds. */
    fun lookAroundNow(): Unit = wakeLifecycleUseCase.lookAroundNow()

    /** How long a quick "Quiet for…" lasts. */
    enum class QuietFor { HOUR, EVENING, TOMORROW }

    /**
     * Pauses Jarvis's speaking up on its own: for an hour, until 6 pm (tomorrow's if it is past), or until 7 am tomorrow. The same "quiet until" the model can set when
     * you ask for quiet; "Speak up again" lifts it. Returns when it ends.
     */
    fun quietFor(q: QuietFor): Long = wakeLifecycleUseCase.quietFor(q)

    /** The person lifted a quiet they asked for. */
    fun clearQuiet(): Unit = wakeLifecycleUseCase.clearQuiet()

    /** "Hand the unsorted to Gemini": copies a plain request for the deep side to sort what was captured, and opens Gemini. */
    fun sortInGemini(open: Boolean = true): String = wakeLifecycleUseCase.sortInGemini(open)

    /** After a spoken request went to the Gemini app: look again in a while, and tell the person what changed. */
    internal fun scheduleFollowUp(): Unit = wakeLifecycleUseCase.scheduleFollowUp()

    // ---- the journal and the screens (09/2.2, 09/2.3)

    /** What a journal write came to: [text] says it honestly (saved, waiting to be sent, or not saved and why). */
    data class JournalResult(val ok: Boolean, val text: String, val queued: Boolean = false, val id: String? = null)

    internal var lastJournal: Triple<String, Long, String>? = null

    internal val journalUseCase: JournalUseCase by lazy {
        JournalUseCase(
            graph = graph,
            queue = queue,
            journalStore = journalStore,
            journalEntries = journalEntries,
            isGraphReady = { settings.neo4jConfigured && settings.graphReady },
            isWall = { wall },
            now = { now },
            connectionKey = { connectionKey() },
            timeZone = { currentWorkingSet()?.tz ?: jarvis.agent.clock.zoneName() },
            scope = { scope },
            readAt = { journalReadAt },
            setReadAt = { journalReadAt = it },
            lastJournal = { lastJournal },
            setLastJournal = { lastJournal = it },
            pendingJournalFromLog = { pendingJournalFromLog() },
            recordCapture = { talk, kind, source, target, words -> recordCapture(talk, kind, source, target, words) },
            captureTalk = { captureTalk(it) },
            onJournalWritten = { vis, at ->
                workingSet.value?.let { ws ->
                    workingSet.value = ws.copy(unsortedJournal = ws.unsortedJournal + if (vis == "vault") 0 else 1, lastJournalMs = at)
                }
            },
            onGraphUnreachable = { graphDownAt = it },
            queueOnce = { text, why -> queueOnce(text, why) },
            copyWaiting = { interactive -> copyWaiting(interactive = interactive) },
        )
    }

    /** Why a journal entry cannot be written now (the memory is not connected), or null. Checked at once, before anything asynchronous, so a caller can answer without waiting. */
    fun journalBlocker(): String? = journalUseCase.blocker()

    /**
     * Writes one journal entry, no model: the person's own words with the phone's clock, through the skill's own `shape.journal` ([Templates]). Secret-shaped words are not kept (as in
     * [com.kbhatiya999.jarvis.core.memory.local.SaidWords]). The same words twice within two minutes are one entry (a voice model may call the tool twice). An unreachable memory keeps the
     * entry in the outbox, and the screen shows it as waiting. [visibility] is `private`, or `vault` (typed in the Journal screen only). Sorting is Gemini's, never the phone's.
     */
    suspend fun journal(text: String, mood: List<String> = emptyList(), visibility: String = "private", source: String = "app"): JournalResult = journalUseCase.write(text, mood, visibility, source)

    /** Reads the journal again (one read, no model). Keeps what the screen shows when the read fails. True when it was read. */
    suspend fun refreshJournal(): Boolean = journalUseCase.refresh()

    /** The Journal screen opened: read again when what it shows is more than five minutes old (or was never read). */
    fun journalOpened() = journalUseCase.opened()

    /**
     * Deletes an entry (the owner asked, and confirmed in the screen). An entry still waiting in the outbox never reached the graph: it is only taken out of the outbox. Otherwise the
     * entry and its mood readings go (what Gemini made from it stays, its link goes); an unreachable memory keeps the deletion waiting and the screen hides the entry meanwhile.
     */
    suspend fun deleteJournal(id: String): JournalResult = journalUseCase.delete(id)

    /** "Sort the journal in Gemini": the request waits in the tray with the rest and is copied for the Gemini app. Sorting the journal is the Gemini skill's job alone. */
    fun sortJournalInGemini(open: Boolean = true): String = journalUseCase.sortInGemini(open)

    internal val VOICE_OPS = setOf(ReorgRequest.Op.TERMINATE, ReorgRequest.Op.RETIRE, ReorgRequest.Op.PAUSE, ReorgRequest.Op.RESUME, ReorgRequest.Op.CONVERT, ReorgRequest.Op.MOVE, ReorgRequest.Op.MERGE_AREA, ReorgRequest.Op.RENAME, ReorgRequest.Op.UNDO)

    /** 86/3.3 What the owner is looking at, as the voice model is told it: data, never a screenshot. */
    var screenNow: String = ""

    /** 86/3.1 The item the voice is pointing at; the screen scrolls to it, tints it and then clears this. */
    val pointAt = com.kbhatiya999.jarvis.core.Watchable<String?>(null)
    fun pointItem(queryOrId: String): Boolean = navigationUseCase.pointItem(queryOrId)

    /** 86/3.2 Choices the voice offered; a screen shows them and sends the tapped one back into the talk. */
    val choices = com.kbhatiya999.jarvis.core.Watchable<VoiceChoices?>(null)

    /** The screen the app was last asked to show ("open the journal" by voice or typing); the app clears it with [screenRequestHandled] once it has gone there. */
    val screenRequest = com.kbhatiya999.jarvis.core.Watchable<ScreenRequest?>(null)
    internal var screenRequestId = 0L

    /** Asks the app to show [name] (chat, today, journal, settings, an item code, or "item"). False when unknown. */
    fun showScreen(name: String, item: String? = null): Boolean = navigationUseCase.showScreen(name, item)

    /** 47/3.1 Resolves [queryOrId] via voice/planning code + title lookup and opens the nested Item detail screen. */
    fun showItem(queryOrId: String): Boolean = navigationUseCase.showItem(queryOrId)

    /**
     * 31/5.5 The `reorganise` tool (voice, and the edit lane that shares it). 40/1.1: the person already said it, so it is **queued at once** through [askGeminiToReorganise], like the old Queue button, with no
     * sheet and no second yes. It checks that the op fits the item (from the phone's own copy) and, when a word it needs is missing (a new name, an area, a date, a kind), asks for that in words instead of guessing.
     * Returns what to tell them.
     */
    internal fun reorganiseByVoice(opWord: String, id: String, to: String, candidates: Map<String, Candidate> = emptyMap()): String = navigationUseCase.reorganiseByVoice(opWord, id, to, candidates)

    fun screenRequestHandled(request: ScreenRequest) = navigationUseCase.screenRequestHandled(request)

    // ---- the voice model's function

    /** 16/4.3: a turn was added to a talk: behind the wall the mind's notes and list are brought up to date when due ([Mind.due]), in the background. */
    fun followTalk(talk: com.kbhatiya999.jarvis.core.Talk, force: Boolean = false): Unit = voiceToolsUseCase.followTalk(talk, force)

    /**
     * 16/4.7: the owner just named something memory holds ([FastReads.named] on the catalogue): its neighbours are read at once through the
     * [reader], in the background, and kept on the talk for the mind ([com.kbhatiya999.jarvis.core.Talk.readAhead]). At most
     * [FastReads.AHEAD_PER_TURN] a turn and [FastReads.AHEAD_PER_TALK] a talk. Returns the items it started reading.
     */
    internal fun readAheadFrom(talk: com.kbhatiya999.jarvis.core.Talk): List<String> = voiceToolsUseCase.readAheadFrom(talk)

    /**
     * 16/5.1: the names the voice should listen for: from the catalogue (when it is this database's) and [people], unless switched off or
     * the live model [model] refused them before. Empty when memory is off.
     */
    fun vocabulary(people: List<String>, model: String): List<String> = voiceToolsUseCase.vocabulary(people, model)

    /**
     * 16/5.3: the names a talk's mind may correct a misheard word to: the catalogue's (when it is this database's) and [people]. Unlike the
     * voice's vocabulary, a live model's refusal does not matter here; the same setting switches both off. Empty when memory is off.
     */
    fun knownNames(people: List<String>): List<NameFixes.Known> = voiceToolsUseCase.knownNames(people)

    /**
     * 16/4.7: a talk began: while the voice gets ready, the working set and the catalogue are read again if they are old, so the mind and the
     * read-ahead start from what memory holds now.
     */
    fun talkStarted(): Unit = voiceToolsUseCase.talkStarted()

    /**
     * 16/4.3: asks the pool's MIND models, in order, for updated notes and proposals on [talk] and keeps them on it ([Proposals.read] grounds
     * each quote). A model that fails hands over to the next; when none answers the notes stay as they were. False when nothing was updated.
     */
    suspend fun followTalkNow(talk: com.kbhatiya999.jarvis.core.Talk, force: Boolean = false): Boolean = voiceToolsUseCase.followTalkNow(talk, force)

    /**
     * 16/4.5: the questions a rule asks for ([Questions.pick]), at most [Questions.MAX_PER_TALK] in a talk and none twice, given to the voice
     * for the next pause ([com.kbhatiya999.jarvis.core.Talk.whisper]). Nothing when the talk has closed. Returns how many were given.
     */
    internal fun askBack(talk: com.kbhatiya999.jarvis.core.Talk): Int = voiceToolsUseCase.askBack(talk)

    /**
     * 16/4.6: `read_back` from a Live session, when the owner is wrapping up. The notes catch up with the talk and the sweep runs (once), then
     * the voice is given the read-back as a [Whisper] (`WHEN_IDLE`): the counts and the new, changed and needs-a-yes items the first time
     * ([ReadBack.spoken]), only the differences after a correction ([ReadBack.since]). The full list goes to the chat screen ([ReadBack.screen]).
     */
    fun readBackFromVoice(talk: com.kbhatiya999.jarvis.core.Talk?, reply: (JsonObject) -> Unit): Unit = voiceToolsUseCase.readBackFromVoice(talk, reply)

    /**
     * 16/4.4: the end-of-talk sweep. The transcript is checked part by part ([Mind.parts], each call under [Mind.SWEEP_CALL_CHARS]) against the
     * list: what is missing is added, what a part contradicts is marked unsure ([Proposals.mergeSweep]); nothing is removed. Each part goes to
     * the pool's MIND models in order; a part no model answers is skipped (logged, and counted in [com.kbhatiya999.jarvis.core.Talk.sweptParts]).
     * A talk shorter than [Mind.SWEEP_MIN_CHARS] is not swept: the last notes update read all of it. Returns the parts checked.
     */
    suspend fun sweepTalk(talk: com.kbhatiya999.jarvis.core.Talk): Int = voiceToolsUseCase.sweepTalk(talk)

    /**
     * 16/4.2: `consult_mind` from a Live session. The voice keeps talking (the call is `NON_BLOCKING`); the mind answers from memory with the
     * end of the talk for context (behind the wall read-only, on the pool's MIND models), and the answer goes back as a [Whisper].
     */
    fun consultFromVoice(about: String, kind: String, talk: com.kbhatiya999.jarvis.core.Talk?, reply: (JsonObject) -> Unit): Unit = voiceToolsUseCase.consultFromVoice(about, kind, talk, reply)

    /**
     * 10/4.1: "take this to Gemini" said in a voice talk. The words are saved as said first, queued in the tray, and the bundle is copied with an "Open Gemini" notification (the app is not in front
     * during a talk, so Android may not open Gemini by itself). Returns the line for the person, or null when this device cannot open Gemini.
     */
    suspend fun handToGeminiNow(topic: String): String? = voiceToolsUseCase.handToGeminiNow(topic)

    internal fun resolveActiveAttention(): AttentionItem? = voiceToolsUseCase.resolveActiveAttention()

    data class RantUiState(
        val active: Boolean = false,
        val segments: Int = 0,
        val chars: Int = 0,
        val startedAtMs: Long = 0L,
        val statusNote: String? = null,
    )

    /** Large Win #2 (`TASK-13`): Live Rant Mode progress & active flag observed by talk UI and service notification. */
    val rantState = com.kbhatiya999.jarvis.core.Watchable(RantUiState())

    fun updateRantUi(active: Boolean, talk: com.kbhatiya999.jarvis.core.Talk? = null, note: String? = null): Unit = voiceToolsUseCase.updateRantUi(active, talk, note)

    /**
     * Large Win #2 (`TASK-13`): Persists the complete stitched verbatim transcript onto `:Capture` and
     * dispatches an autonomous `@jarvis` multi-node extraction handover (`autoReturn = true`).
     */
    fun finishRantAndHandOff(
        talk: com.kbhatiya999.jarvis.core.Talk,
        onStatus: ((String) -> Unit)? = null,
    ): Unit = voiceToolsUseCase.finishRantAndHandOff(talk, onStatus)

    /** `hand_to_gemini` from a Live session: requires explicit confirmation, flushes pending phone changes, and auto-launches when unlocked/BAL-exempt (42/1.3). */
    fun handToGeminiFromVoice(topic: String, talk: com.kbhatiya999.jarvis.core.Talk? = null, confirmed: Boolean = true, reply: (JsonObject) -> Unit): Unit = voiceToolsUseCase.handToGeminiFromVoice(topic, talk, confirmed, reply)

    // ---- Now screen & Unified Voice/Text action helpers (Step 8.2 & 8.3)

    /** Item ids blocked during the current session on `Now` so the card advances immediately to the next unblocked action. */
    val blockedNowIds = com.kbhatiya999.jarvis.core.Watchable<Set<String>>(emptySet())

    /** Builds the 3-block `Now` state purely from the phone's cached WorkingSet + LivingDay + Readiness. */
    fun nowState(gtdFilter: GtdContext = GtdContext.ALL): NowPicker.State = nowActionUseCase.nowState(gtdFilter)

    /** Logs an Obstacle + BLOCKS edge for [id] and hides it on `Now` so the next unblocked action appears immediately. */
    fun blockItem(id: String, title: String, blocker: String, done: (String) -> Unit = {}): Unit = nowActionUseCase.blockItem(id, title, blocker, done)

    /** 144/2.1 */
    fun voiceBlock(itemQuery: String, blocker: String, failed: (String) -> Unit, done: (String) -> Unit): Unit = nowActionUseCase.voiceBlock(itemQuery, blocker, failed, done)

    /** <1s Rapid Capture directly into Capture / PhoneChange without waiting for consult_mind. */
    fun quickCaptureAsync(text: String, source: Source = Source.VOICE, failed: ((String) -> Unit)? = null, done: (String) -> Unit): Unit = nowActionUseCase.quickCaptureAsync(text, source, failed, done)

    internal fun resolveVoiceCandidate(query: String): Candidate? = nowActionUseCase.resolveVoiceCandidate(query)

    internal fun resolvePlanningCandidate(query: String): Candidate? = nowActionUseCase.resolvePlanningCandidate(query)

    /** Unified voice execution of mark / working_on_it through the exact same EditWrites/PhoneEdits sink as text chat. */
    fun voiceMark(itemQuery: String, outcome: String, what: String = "", failed: ((String) -> Unit)? = null, done: (String) -> Unit): Unit = nowActionUseCase.voiceMark(itemQuery, outcome, what, failed, done)

    /** Unified voice reminder backed by :Want.next_nudge_at / PhoneChange + exact OS alarm delivery. */
    fun voiceRemind(text: String, atLocal: String, aboutQuery: String? = null, dueKind: String? = null, failed: ((String) -> Unit)? = null, done: (String) -> Unit): Unit = nowActionUseCase.voiceRemind(text, atLocal, aboutQuery, dueKind, failed, done)

    /** Unified voice deferral / postpone on :Want.next_nudge_at / PhoneChange. */
    fun voicePostpone(itemQuery: String, untilLocal: String, reason: String? = null, failed: ((String) -> Unit)? = null, done: (String) -> Unit): Unit = nowActionUseCase.voicePostpone(itemQuery, untilLocal, reason, failed, done)

    /** Unified voice cancel reminder on :Want / PhoneChange. */
    fun voiceCancelReminder(itemQuery: String, failed: ((String) -> Unit)? = null, done: (String) -> Unit): Unit = nowActionUseCase.voiceCancelReminder(itemQuery, failed, done)

    /** Context-filtered GTD Next Actions text for Live Voice. */
    fun nextActionsText(context: String?): String = nowActionUseCase.nextActionsText(context)

    fun pendingResult(): com.kbhatiya999.jarvis.domain.PendingFinder.Result = nowActionUseCase.pendingResult()

    fun pendingAnswer(
        showRest: Boolean = false,
        forSpeech: Boolean = false,
    ): com.kbhatiya999.jarvis.domain.PendingFinder.FormattedAnswer =
        nowActionUseCase.pendingAnswer(showRest = showRest, forSpeech = forSpeech, headphones = proactiveHost?.senses()?.headphones == true)

    /** Reads or queues a GTD Waiting For item by voice. */
    fun voiceWaitingFor(addText: String?, person: String?, followUp: String? = null, done: (String) -> Unit): Unit = nowActionUseCase.voiceWaitingFor(addText, person, followUp, done)

    /** Reads or queues a BuJo Future Log (Someday / Maybe) entry by voice. */
    fun voiceFutureLog(text: String?, done: (String) -> Unit): Unit = nowActionUseCase.voiceFutureLog(text, done)

    /** Summarizes current anchor window and open prerequisites for Live Voice. */
    fun voiceReadiness(): String = nowActionUseCase.voiceReadiness()

    /**
     * 42/2.2 Moves [itemQueryOrId] to [horizon] (`today | week | month | future`) and optional approximate time [band] (`morning | afternoon | evening | night`).
     * Uses `ChangeKind.REORG` (`op = "set_horizon"`) on Skill v19+ (`Contract.F_DAY_PLAN`), and downgrades gracefully on Skill v18 to `ChangeKind.NOTE` + `Capture` so `Overlay` still updates immediately.
     */
    suspend fun setHorizon(itemQueryOrId: String, horizon: String, band: String? = null, source: Source = Source.TEXT): EditNowResult = nowActionUseCase.setHorizon(itemQueryOrId, horizon, band, source)

    /** 42/2.3 Voice wrapper for [setHorizon] called by `Tools.SET_HORIZON`. */
    fun voiceSetHorizon(itemQueryOrId: String, horizon: String, band: String? = null, failed: ((String) -> Unit)? = null, done: (String) -> Unit): Unit = nowActionUseCase.voiceSetHorizon(itemQueryOrId, horizon, band, failed, done)

    /** 47/2.1 Runs the idempotent `<KIND>-<num>` backfill across all existing `:Want` nodes when Neo4j is ready; returns total items newly assigned. */
    suspend fun backfillWantCodes(): Int = nowActionUseCase.backfillWantCodes()

    /**
     * 42/2.3 Reads `dayPlan()` free slots, resolved `LivingDay.bands(...)`, open today routines (plus matching hurdles/ways),
     * current `today` focus picks, `week` candidates, active Projects' `nextTask`, and stalled Projects (`openTasks == 0`).
     */
    fun planningCandidates(filter: String? = null): String = nowActionUseCase.planningCandidates(filter)

    /** 42/3.2 + 56/1.2 Active Projects with zero active/waiting Task or Routine next actions from cached Catalogue. */
    fun stalledProjects(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = nowActionUseCase.stalledProjects()

    /** 56/1.2 Non-archived items flagged with `audit_mark` in Neo4j for calm visibility on Review & Item Detail. */
    fun auditMarkedItems(privateAllowed: Boolean = true): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = nowActionUseCase.auditMarkedItems(privateAllowed)

    /** 42/3.1 Active `week`-horizon Tasks/Projects not already scheduled as `today`. */
    fun weekPlanCandidates(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = nowActionUseCase.weekPlanCandidates()

    /** 42/3.1 Active Projects whose `nextTask` is ready to pick for Today. */
    fun projectNextTaskCandidates(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = nowActionUseCase.projectNextTaskCandidates()

    /** 42/3.1 + 42/3.2 Plain Lookahead warning rows over [days] (overload, squeeze, conflict, idle — no point bars). */
    fun lookaheadWarnings(days: Int = 14): List<Pair<RoutineSchedule.Day, Lookahead.Flag>> = nowActionUseCase.lookaheadWarnings(days)

    /** 42/3.2 Anytime Weekly Review queueing (outside Sunday evening too), bundling steps, warnings, and stalled projects for Gemini. */
    fun startPlanWeek(done: (String) -> Unit = {}): Unit = nowActionUseCase.startPlanWeek(done)

    /**
     * 42/3.4 + 56/1.2 1-tap Gemini planning/audit bridge from `"day-plan"` (`mode = "day"`) or `"review"` (`mode = "week"` | `"audit"`):
     * flushes pending `PhoneChange`s / `Capture`s, appends a concise live prompt bundle, and launches Gemini directly in foreground.
     */
    suspend fun handOffPlan(mode: String, target: GeminiTarget = GeminiTarget.DEFAULT): String = nowActionUseCase.handOffPlan(mode, target)

    // ---- signing in to Aura (the screen opens the browser; the redirect comes back through finishSignIn)

    /** Probes [rawUrl] non-destructively (OAuth discovery, plus live graph check when already signed in on that exact URL). */
    suspend fun verifyMcpNow(rawUrl: String, oauthClient: McpOAuth = oauth): Pair<String?, String?> = setupUseCase.verifyMcpNow(rawUrl, oauthClient)

    /** Non-destructive MCP endpoint check; [done] receives `(okMessage, errorMessage)` on the caller's scope. */
    fun verifyMcp(rawUrl: String, done: (ok: String?, error: String?) -> Unit): Unit = setupUseCase.verifyMcp(rawUrl, done)

    /** Finds out how to sign in at the MCP address and returns the page to open in a browser, or an error to show. */
    fun startSignIn(done: (url: String?, error: String?) -> Unit): Unit = setupUseCase.startSignIn(done)

    /** The browser came back to the app with [callbackUrl]. [done] gets an error to show, or null when signed in. */
    fun finishSignIn(callbackUrl: String, done: (String?) -> Unit): Unit = setupUseCase.finishSignIn(callbackUrl, done)

    fun signOut(): Unit = setupUseCase.signOut()

    internal fun noteGraphError(e: GraphException): Unit = setupUseCase.noteGraphError(e)

    // ---- the Gemini test of setup

    /**
     * Sends Gemini a message that carries a word of its own, through the same copy-and-open the hand-off cards use. If the skill and the connector
     * work, Gemini files the message in this database, and [checkGeminiTest] finds it. Returns false when this device cannot open Gemini.
     */
    fun startGeminiTest(): Boolean = setupUseCase.startGeminiTest()

    /** True: Gemini wrote to this database (setup is proven). False: nothing yet. null (with a message): could not look. */
    suspend fun checkGeminiTest(): Pair<Boolean?, String?> = setupUseCase.checkGeminiTest()

    fun checkGeminiTestAsync(done: (Boolean?, String?) -> Unit): Unit = setupUseCase.checkGeminiTestAsync(done)

    // ---- export

    /** Reads the whole graph into a file's text (read-only). [done] gets the result, or an error to show. */
    fun exportAsync(includePrivate: Boolean, progress: (String) -> Unit, done: (ExportResult?, String?) -> Unit): Unit = setupUseCase.exportAsync(includePrivate, progress, done)

    // ---- backup and erase: replacing a database that holds the earlier memory (docs/v3/03-android-thin-client.md)

    class BackupResult(val export: ExportResult, val outcome: BackupCheck.Outcome) {
        /** A complete copy of the database that was read back and matched: the only kind the erase accepts. */
        val trusted get() = outcome.ok && export.complete && export.includesPrivate && export.includesSystem
    }

    /** Reads the whole database (private items and the skill's own nodes included) into a file's text and checks it against the database. Reads only. */
    fun backupAsync(progress: (String) -> Unit, done: (BackupResult?, String?) -> Unit): Unit = setupUseCase.backupAsync(progress, done)

    /** The file was saved (and read back from disk): remember what it holds, so the erase can compare. */
    fun recordBackup(r: BackupResult, fileName: String): Unit = setupUseCase.recordBackup(r, fileName)

    /** Empties this database after every gate of [MemoryErase] holds. The only deletion in the app. */
    fun eraseAsync(typed: String, progress: (String) -> Unit, done: (MemoryErase.Outcome) -> Unit): Unit = setupUseCase.eraseAsync(typed, progress, done)

    /** The checks that nothing was lost in the conversion (reads only). */
    fun conversionChecksAsync(done: (List<ConversionChecks.Result>?, String?) -> Unit): Unit = setupUseCase.conversionChecksAsync(done)

    /** Puts back any old date or number that no longer appears on what its item became (mechanical; see [ConversionChecks.restoreCarried]). Returns how many. */
    fun restoreCarriedAsync(done: (Int?, String?) -> Unit): Unit = setupUseCase.restoreCarriedAsync(done)

    /** Removes the staged copy of the earlier memory, when [MemoryConvert.retireStaging] finds nothing would be lost. */
    fun retireStagingAsync(done: (RetireOutcome) -> Unit): Unit = setupUseCase.retireStagingAsync(done)

    /** Reads an export file's text and works out what a conversion would do. Nothing is sent to any database. Returns the plan, or why not. */
    fun planConvert(text: String): Pair<ConvertPlan?, String?> = setupUseCase.planConvert(text)

    /** Can the connected database take the conversion now? */
    fun convertReadinessAsync(done: (ConvertReadiness?, String?) -> Unit): Unit = setupUseCase.convertReadinessAsync(done)

    /** Where the conversion stands, from the database (right after a restart, an update or a cut-short run too). Remembered in the settings. */
    fun convertStatusAsync(done: (ConvertStatus?, String?) -> Unit): Unit = setupUseCase.convertStatusAsync(done)

    /** How many drafted items still carry a question, by what is asked (the `convert_review` code). Reads only. */
    fun convertMarksAsync(done: (Map<String, Int>?, String?) -> Unit): Unit = setupUseCase.convertMarksAsync(done)

    /** Writes [plan] to the connected database. The setup step is marked done only when every write landed and every integrity check passed. */
    fun runConvertAsync(plan: ConvertPlan, progress: (String) -> Unit, done: (ConvertReport?, String?) -> Unit): Unit = setupUseCase.runConvertAsync(plan, progress, done)

    // ---- what the settings screen calls (each answers on the main thread)

    fun checkGraph(done: (MemorySchema.State?, String?) -> Unit): Unit = setupUseCase.checkGraph(done)
    fun testPasswordConnection(connection: Neo4jConnection, done: (MemorySchema.State?, String?, String?) -> Unit): Unit =
        setupUseCase.testPasswordConnection(connection, done)

    fun setUpGraph(done: (String) -> Unit): Unit = setupUseCase.setUpGraph(done)

    /** Sets the database up for the new layout, or says why not. Never in a database that already holds something else. */
    suspend fun setUpGraphNow(): String = setupUseCase.setUpGraphNow()

    // ---- the key test

    /**
     * The models the key test calls: those ticked for light or heavy requests with this provider and the person's own names (the models in use), or, with [everyFree],
     * every free model in the lists as well. Paid ones only when ticked, so a test never spends money unasked. With nothing ticked for the provider, its suggested models.
     */
    fun modelsToTest(p: Provider, everyFree: Boolean = false): List<String> = setupUseCase.modelsToTest(p, everyFree)

    /**
     * Tests key [keyId] of [p] against every model of [modelsToTest]: a real request with a tool call per model ([KeyPing]). The key's list of models is read first: a rejected
     * key fails every model the same way, so that is said once and no request is spent. Results are kept (per model) and the key's status is set from them. [progress] says
     * which model is being asked; [done] runs at the end. The key is the one under test, not the one in use.
     */
    fun testKeyAsync(p: Provider, keyId: String, everyFree: Boolean = false, progress: (String) -> Unit = {}, done: () -> Unit = {}): Unit = setupUseCase.testKeyAsync(p, keyId, everyFree, progress, done)

    /** The test itself, for [testKeyAsync] and for tests. [background]: not asked for by the person (it spends no free requests). Never throws except for cancellation. */
    suspend fun testKey(p: Provider, keyId: String, everyFree: Boolean = false, background: Boolean = false, progress: (String) -> Unit = {}): Unit = setupUseCase.testKey(p, keyId, everyFree, background, progress)

    /**
     * A key was saved or replaced: what was seen of that provider's models under the old one no longer holds, so it is cleared, and the new key is tested at once (the
     * ranking then has something to go on). Returns at once; the test runs in the background.
     */
    fun keySaved(p: Provider): Unit = setupUseCase.keySaved(p)

    /** What was seen of [p]'s models, and (OpenRouter) its free allowance's hold, belonged to the old key: a new key may be another account, or one that has since added credit. */
    internal fun forgetWhatWasSeen(p: Provider): Unit = setupUseCase.forgetWhatWasSeen(p)

    /** Tests the key in use of every provider that has one: the nightly test, and "Test all keys". Never throws except for cancellation. */
    suspend fun testAllKeys(background: Boolean = false, progress: (String) -> Unit = {}): Unit = setupUseCase.testAllKeys(background, progress)

    /**
     * Models that rested after a failure and whose rest is over get one test, so a model that recovered returns to the ranking by itself and one that did not rests
     * longer. Cheap when nothing rests (no call). Run at app open and every quarter hour.
     */
    suspend fun retestResting(): Unit = setupUseCase.retestResting()

    /** One test of one model with its provider's key in use: a tool call and its answer. What it did joins the model's record. Never throws except for cancellation. */
    suspend fun testModel(m: ModelRef): Unit = setupUseCase.testModel(m)

    // ---- 47/3.1 & 47/3.2 Item Detail Inspector, History Timeline & Everyday GTD Controls


    /** Builds a live view of one item (from projected Catalogue + WorkingSet overlay) for [ItemDetailScreen]. */
    fun itemDetail(id: String): ItemDetail? = itemMutationsUseCase.itemDetail(id)


    /** 47/3.1 Loads merged Neo4j `:Event` history (without raw `was` blobs) + local unsettled [PhoneChange]/[QueuedWrite] timeline. */
    suspend fun loadItemHistory(id: String): List<ItemHistory.Entry> = itemMutationsUseCase.loadItemHistory(id)


    /** Convenience wrapper for `setHorizon` used by [ItemDetailScreen]. */
    suspend fun setItemHorizon(id: String, horizon: String, band: String? = null): EditNowResult = itemMutationsUseCase.setItemHorizon(id, horizon, band)

    /** 47/3.2 Updates planned reminder/nudge (`atMs == null` clears it) for item [id]. */
    suspend fun setItemNudge(id: String, atMs: Long?): EditNowResult = itemMutationsUseCase.setItemNudge(id, atMs)


    /** 47/3.2 + 67/1.2 Sets GTD context (`desk | home | calls | anywhere`) on item [id], using Tier A direct Cypher when eligible behind `inboxWall`. */
    suspend fun setItemFit(id: String, fit: String): EditNowResult = itemMutationsUseCase.setItemFit(id, fit)


    /** 67/1.2 Tier A atomic Area review stamp (`:Area.reviewed_at` + `:PhoneChange {status: 'applied'}` + `PhoneSync` bump). */
    suspend fun markAreaReviewed(areaId: String, source: String = "review"): EditNowResult = itemMutationsUseCase.markAreaReviewed(areaId, source)


    /** 47/3.2 Updates due date/firmness (`due_kind = hard|soft|none`) or Appointment `starts_at`/`ends_at`. */
    suspend fun setItemDue(id: String, dueMs: Long?, dueKind: String, endMs: Long? = null): EditNowResult = itemMutationsUseCase.setItemDue(id, dueMs, dueKind, endMs)


    /** 47/3.2 Marks [id] as GTD Waiting For (`waiting_on` + optional `wake_at` follow-up). */
    suspend fun waitForItem(id: String, waitingOn: String, wakeMs: Long? = null): EditNowResult = itemMutationsUseCase.waitForItem(id, waitingOn, wakeMs)


    /** 47/3.2 Pauses [id] until [wakeMs]. */
    suspend fun pauseItem(id: String, wakeMs: Long): EditNowResult = itemMutationsUseCase.pauseItem(id, wakeMs)


    /** 47/3.2 Resumes a paused/waiting item back to active. */
    suspend fun resumeItem(id: String): EditNowResult = itemMutationsUseCase.resumeItem(id)


    /** 47/3.2 Adds a child next-action Task under [projectId] with immediate local projection and atomic `:Counter` allocation when `!wall`. */
    suspend fun addProjectNextAction(projectId: String,
        title: String,
        band: String? = null,
        fit: String? = null,): EditNowResult = itemMutationsUseCase.addProjectNextAction(projectId, title, band, fit)

    // ---- 84/6.1 Living world UI phone-data bridges ----

    fun livingCatalogue(): List<com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry> = livingWorldUseCase.livingCatalogue()

    fun livingCanWriteDirect(): Boolean = livingWorldUseCase.livingCanWriteDirect()

    fun livingApplyDirect(
        id: String,
        spec: DirectKnob.Spec,
        op: ReorgRequest.Op?,
        opTo: String? = null,
        untilMs: Long? = null,
        markDone: Boolean = false,
        cancelTimer: Boolean = false,
    ): Boolean = livingWorldUseCase.livingApplyDirect(id, spec, op, opTo, untilMs, markDone, cancelTimer)

    fun livingDoneFallback(id: String): Unit = livingWorldUseCase.livingDoneFallback(id)

    fun livingMoveFallback(id: String, horizon: String) { jarvis.scope.launch { setHorizon(id, horizon) } }

    fun livingWaitingFallback(id: String, waitingOn: String, wakeMs: Long?) { jarvis.scope.launch { waitForItem(id, waitingOn, wakeMs) } }

    fun livingDrop(id: String): Boolean = livingWorldUseCase.livingDrop(id)

    fun livingCapture(text: String, bypassHeavy: Boolean = false): Boolean = livingWorldUseCase.livingCapture(text, bypassHeavy)

    fun livingCreateAppointment(
        title: String,
        startsMs: Long,
        endsMs: Long? = null,
        repeat: String? = null,
        prepLeadMin: Int? = null,
        leadDays: Int? = null,
        countFromDone: Boolean = false,
        isBill: Boolean = false,
        amount: Double? = null,
        amountOverrides: String? = null,
    ): String? = livingWorldUseCase.livingCreateAppointment(title, startsMs, endsMs, repeat, prepLeadMin, leadDays, countFromDone, isBill, amount, amountOverrides)

    fun livingMoveAppointment(
        id: String,
        startsMs: Long,
        endsMs: Long? = null,
        repeat: String? = null,
        prepLeadMin: Int? = null,
        leadDays: Int? = null,
        countFromDone: Boolean = false,
        isBill: Boolean = false,
        amount: Double? = null,
        amountOverrides: String? = null,
    ): Boolean = livingWorldUseCase.livingMoveAppointment(id, startsMs, endsMs, repeat, prepLeadMin, leadDays, countFromDone, isBill, amount, amountOverrides)

    /** T26 One-step change of a single occurrence's bill amount without altering the recurring default. */
    fun livingSetBillAmountForDay(id: String, dayIso: String, amount: Double?): Boolean =
        livingWorldUseCase.livingSetBillAmountForDay(id, dayIso, amount)

    /** 86/1.2 Set by the app: alarms are planned again after the voice moves an appointment. */
    var onAppointmentsMoved: (() -> Unit)? = null

    /** 86/1.2 The voice moves an appointment by title and a said date. Returns what to tell the person. */
    fun voiceMoveAppointment(title: String, whenSaid: String): Pair<Boolean, String> = livingWorldUseCase.voiceMoveAppointment(title, whenSaid)

    // 87/0.2 and 87/0.3 the v2 writes (V2GtdUseCase.kt)
    fun v2Clarify(itemId: String, title: String, how: V2Clarify, said: Boolean): Boolean = v2GtdUseCase.clarify(itemId, title, how, said)
    fun v2SetTickler(id: String, title: String, dateIso: String?) = v2GtdUseCase.set(id, title, tickler = dateIso, setTickler = true)
    fun v2SetFocus(id: String, title: String, on: Boolean) = v2GtdUseCase.set(id, title, focus = on)
    fun v2Unschedule(id: String, title: String) = v2GtdUseCase.set(id, title, unschedule = true)
    fun v2AddNote(folderId: String, title: String, body: String?, url: String?) = v2GtdUseCase.addNote(folderId, title, body, url)
    fun v2SetHorizon(level: Int, text: String) = v2GtdUseCase.setHorizon(level, text)
    fun v2Para(id: String, title: String, kind: String, op: String, values: Map<String, String>, why: String) = v2GtdUseCase.para(id, title, kind, op, values, why)
    fun v2Pending(id: String): String? = v2GtdUseCase.pending(id)

    fun livingCancelAppointment(id: String): Boolean = livingWorldUseCase.livingCancelAppointment(id)

    suspend fun livingFetchChecklistBodies(ids: List<String>): Map<String, String> = livingWorldUseCase.livingFetchChecklistBodies(ids)

    fun livingUpdateChecklistBody(id: String, body: String, why: String): Boolean = livingWorldUseCase.livingUpdateChecklistBody(id, body, why)

    /** Set by the platform: what the phone senses, and how a talk reaches the person when it cannot be spoken. Null on iOS (on hold). */
    var proactiveHost: ProactiveHost? = null

    /** The next look around, as armed now (the screens show it); null when speaking up is off or nothing is armed yet. */
    val nextWake = com.kbhatiya999.jarvis.core.Watchable<WakePlan?>(null)

    // ---- helpers

    /** The last few exchanges, so "done" after "check" makes sense. */
    internal fun history(current: String, limit: Int = 8, threadId: String? = jarvis.chats.runThread, maxChars: Int = HISTORY_MAX_CHARS): List<ChatMessage> {
        // 22/4.1: only the request's own thread (the chat it was typed in, the talk it was said in), and no more than [maxChars] characters of it (19/5.3).
        val msgs = jarvis.chats.history(threadId, limit + 1, maxChars)
        val trimmed = if (msgs.lastOrNull()?.let { it.fromUser && it.text == current } == true) msgs.dropLast(1) else msgs
        return trimmed.takeLast(limit).map { if (it.fromUser) ChatMessage.User(it.text) else ChatMessage.Assistant(it.text) }
    }

    // ---- 131/1.1 Extracted use cases (explicit ports and callbacks; no reference back to Memory)

    internal val setupSignalsUseCase: SetupSignalsUseCase by lazy {
        SetupSignalsUseCase(
            settings = settings,
            now = { now },
        )
    }

    internal val navigationUseCase: NavigationUseCase by lazy {
        NavigationUseCase(
            showChoices = { choices.value = it },
            catalogue = catalogue,
            connectionKey = { connectionKey() },
            screenRequest = screenRequest,
            nextRequestId = { ++screenRequestId },
            pointAt = pointAt,
            resolvePlanningCandidate = { resolvePlanningCandidate(it) },
            resolveVoiceCandidate = { resolveVoiceCandidate(it) },
            projectedCatalogue = { projectedCatalogue() },
            voiceOps = VOICE_OPS,
            clock = { jarvis.agent.clock },
            now = { now },
            undoable = { undoable() },
            reorgPreview = { op, target, arg -> reorgPreview(op, target, arg) },
            askGeminiToReorganise = { askGeminiToReorganise(it) },
        )
    }

    internal val handoverSessionUseCase: HandoverSessionUseCase by lazy {
        HandoverSessionUseCase(
            llm = { freeTiers.llm },
            now = { now },
            clockNow = { jarvis.agent.clock.now() },
            paymentMode = { settings.paymentMode },
            searchMemory = { query -> searchText(query, privateAllowed = false) },
            captureToInbox = { text -> capture(text, Source.TEXT, idWhenQueued = true) },
            waiting = { settings.waiting() },
            backlog = { backlog() },
        )
    }

    internal val trayContextUseCase: TrayContextUseCase by lazy {
        TrayContextUseCase(
            livingCatalogue = { livingCatalogue() },
            localDateNow = { jarvis.agent.clock.localDate(now) },
            llm = { freeTiers.llm },
            usableProviders = { usableProviders() },
            allowPrivate = { settings.allowPrivate(it) },
        )
    }

    internal val nowBriefUseCase: NowBriefUseCase by lazy {
        NowBriefUseCase(
            enabled = { enabled },
            currentWorkingSet = { currentWorkingSet() },
            clock = { jarvis.agent.clock },
            now = { now },
            readFile = { jarvis.platform.readFile(it) },
            livingCatalogue = { livingCatalogue() },
            blockedNowIds = blockedNowIds,
            nowState = { nowState() },
            resolvedBands = { resolvedBands() },
            currentDayMode = { currentDayMode() },
            dayPlan = { dayPlan() },
            changes = changes,
            queueView = { queueView() },
            timedReminders = { jarvis.agent.timedReminders.pending() },
        )
    }

    internal val v2GtdUseCase: V2GtdUseCase by lazy {
        V2GtdUseCase(
            v2Commands = v2Commands,
            changes = changes,
            enabled = { enabled },
            isGraphReady = { settings.neo4jConfigured && settings.graphReady },
            now = { now },
            scope = { scope },
            clock = { jarvis.agent.clock },
            refreshWorkingSet = { refreshWorkingSet() },
            refreshCatalogueForce = { refreshCatalogueIfStale(force = true) },
            onGraphUnreachable = { graphDownAt = it },
            recomputeView = { recomputeView() },
            schedulePhoneSend = { schedulePhoneSend() },
        )
    }

    internal val handOverBacklogUseCase: HandOverBacklogUseCase by lazy {
        HandOverBacklogUseCase(
            settings = settings,
            changes = changes,
            defaultOutbox = queue,
            currentWorkingSet = { currentWorkingSet() },
            backlog = { backlog() },
            handOffHost = { handOffHost },
            now = { now },
            clock = { jarvis.agent.clock },
            cancelAlarmBefore = { itemId, cutoffMs -> jarvis.agent.timedReminders.cancelBefore(itemId, cutoffMs) },
            planNextWake = { planNextWake() },
            recomputeView = { recomputeView() },
            flushQueue = { flushQueue() },
            sendPhoneChanges = { sendPhoneChanges() },
            copyWaiting = { interactive, target, copyOnly, autoReturn -> copyWaiting(interactive, target, copyOnly, autoReturn) },
        )
    }

    internal val wakePlanUseCase: WakePlanUseCase by lazy {
        WakePlanUseCase(
            settings = settings,
            tierACommands = tierACommands,
            planningCommands = planningCommands,
            captures = captures,
            enabled = { enabled },
            wall = { wall },
            isGraphReady = { settings.neo4jConfigured && settings.graphReady },
            now = { now },
            clock = { jarvis.agent.clock },
            scope = { scope },
            quietHours = { jarvis.active.quietHours },
            quietRanges = { jarvis.active.quietRanges },
            morningPlan = { jarvis.active.morningPlan },
            eveningLookBack = { jarvis.active.eveningLookBack },
            eveningHour = { jarvis.active.eveningHour },
            eveningMinute = { jarvis.active.eveningMinute },
            cooldownSeconds = { jarvis.active.cooldownSeconds },
            routingSnapshot = { routingSnapshot() },
            currentWorkingSet = { currentWorkingSet() },
            planNextWake = { planNextWake() },
            noteRoute = { jarvis.chats.note(Message.ROUTE, it) },
            recordCapture = { talk, kind, source, target, words, values -> recordCapture(talk, kind, source, target, words, values) },
            changesReady = { changesReady(it) },
        )
    }

    internal val livingDayUseCase: LivingDayUseCase by lazy {
        LivingDayUseCase(
            settings = settings,
            memoryReads = memoryReads,
            catalogue = catalogue,
            connectionKey = { connectionKey() },
            currentWorkingSet = { currentWorkingSet() },
            baseSyncVersion = { base?.syncVersion },
            lastHandOffSyncVersion = { lastHandOffSyncVersion },
            setLastHandOffSyncVersion = { lastHandOffSyncVersion = it },
            isGraphReady = { settings.neo4jConfigured && settings.graphReady },
            now = { now },
            clock = { jarvis.agent.clock },
            todaySlots = { todaySlots(it) },
            effectiveAnchors = { effectiveAnchors() },
            lookaheadPlan = { lookaheadPlan(it) },
            wakeRules = { wakeRules() },
            senses = { proactiveHost?.senses() },
            refreshWorkingSet = { refreshWorkingSet() },
            refreshCatalogueForce = { refreshCatalogueIfStale(force = true) },
        )
    }

    internal val localSearchUseCase: LocalSearchUseCase by lazy {
        LocalSearchUseCase(
            settings = settings,
            catalogue = catalogue,
            chats = jarvis.chats,
            queue = queue,
            changes = changes,
            connectionKey = { connectionKey() },
            projectedCatalogue = { projectedCatalogue() },
            currentWorkingSet = { currentWorkingSet() },
            refreshWorkingSet = { refreshWorkingSet() },
            nowBrief = { nowBrief(it) },
            clock = { jarvis.agent.clock },
            now = { now },
            remarkLog = remarkLog,
        )
    }

    internal val requestRoutingUseCase: RequestRoutingUseCase by lazy {
        RequestRoutingUseCase(
            settings = settings,
            chats = jarvis.chats,
            runtime = { runtime },
            llm = { freeTiers.llm },
            working = working,
            runLock = runLock,
            scope = { scope },
            clock = { jarvis.agent.clock },
            now = { now },
            wall = { wall },
            confirmer = { confirmer },
            speak = { jarvis.agent.output?.speak(it) == true },
            notify = { title, text -> jarvis.platform.notify(title, text) },
            routeInput = { source, taskClass -> input(source, taskClass) },
            routingSnapshot = { routingSnapshot() },
            usableProviders = { usableProviders() },
            poolOrder = { role, bg -> poolOrder(role, background = bg) },
            defer = { text, source, reason -> defer(text, source, reason) },
            handOff = { text, source, why, saved, captured -> handOff(text, source, why, saved, captured) },
            refreshWorkingSet = { refreshWorkingSet() },
            noteGraphError = { noteGraphError(it) },
            setGraphDownAt = { graphDownAt = it },
            voiceAsk = { voiceAsk },
            setVoiceAsk = { voiceAsk = it },
            trace = { trace(it) },
            admit = { origin, id, title -> admit(origin, id, title) },
            planNextWake = { planNextWake() },
            history = { history(it) },
            knownFor = { knownFor(it) },
            nowBrief = { nowBrief(it) },
            profileFromWorkingSet = { profileFromWorkingSet() },
        )
    }

    internal val voiceEditUseCase: VoiceEditUseCase by lazy {
        VoiceEditUseCase(
            settings = settings,
            tierACommands = tierACommands,
            chats = jarvis.chats,
            scope = { scope },
            clock = { jarvis.agent.clock },
            now = { now },
            isGraphReady = { settings.neo4jConfigured && settings.graphReady },
            handOffHost = { handOffHost },
            onPrepareGeminiLaunch = { onPrepareGeminiLaunch },
            speak = { jarvis.agent.output?.let { out -> { o -> out.speak(o) } } },
            privateAloud = { jarvis.active.privateAloud },
            headphones = { proactiveHost?.senses()?.headphones == true },
            resolveActiveAttention = { resolveActiveAttention() },
            activeAttentionItem = { activeAttentionItem },
            setActiveAttentionItem = { activeAttentionItem = it },
            setAttentionActionTaken = { attentionActionTaken = it },
            projectedCatalogue = { projectedCatalogue() },
            currentWorkingSet = { currentWorkingSet() },
            patchCatalogue = { patchCatalogue(it) },
            patchWs = { patchWs(it) },
            cancelAlarmBefore = { itemId, cutoffMs -> jarvis.agent.timedReminders.cancelBefore(itemId, cutoffMs) },
            readinessItems = { readinessItems() },
            recomputeView = { recomputeView() },
            planNextWake = { planNextWake() },
            handOffStarted = { handOffStarted() },
            scheduleFollowUp = { scheduleFollowUp() },
            readPhoneSyncVersion = { readPhoneSyncVersion() },
            setLastHandOffSyncVersion = { lastHandOffSyncVersion = it },
            addToTray = { text, source, why, saved, captured -> addToTray(text, source, why, saved, captured) },
            copyWaiting = { interactive -> copyWaiting(interactive = interactive) },
            showChoices = { choices.value = it },
        )
    }

    internal val itemMutationsUseCase: ItemMutationsUseCase by lazy {
        ItemMutationsUseCase(
            settings = settings,
            changes = changes,
            queue = queue,
            memoryReads = memoryReads,
            captures = captures,
            tierACommands = tierACommands,
            itemMutationCommands = itemMutationCommands,
            chats = jarvis.chats,
            copyReport = copyReport,
            runLock = runLock,
            clock = { jarvis.agent.clock },
            now = { now },
            wall = { wall },
            isGraphReady = { settings.neo4jConfigured && settings.graphReady },
            currentWorkingSet = { currentWorkingSet() },
            catalogueItems = { catalogueItems() },
            projectedCatalogue = { projectedCatalogue() },
            paraPath = { paraPath(it) },
            patchWs = { patchWs(it) },
            patchCatalogue = { patchCatalogue(it) },
            setGraphDownAt = { graphDownAt = it },
            recomputeView = { recomputeView() },
            planNextWake = { planNextWake() },
            schedulePhoneSend = { schedulePhoneSend() },
            setHorizon = { id, horizon, band, source -> setHorizon(id, horizon, band, source) },
            cancelReminder = { cancelReminder(it) },
            later = { item, atMs -> later(item, atMs) },
            cancelForAbout = { jarvis.agent.timedReminders.cancelForAbout(it) },
            recordCapture = { talk, kind, source, target, words, values -> recordCapture(talk, kind, source, target, words, values) },
            capture = { text, source, idWhenQueued -> capture(text, source, idWhenQueued) },
            addToTray = { text, source, why, saved, captured -> addToTray(text, source, why, saved, captured) },
        )
    }

    /** 139/1.1 O2 shadow record store (bounded in age, count, and size; never applied to memory). */
    val outboxShadow: OutboxShadowStore by lazy { OutboxShadowStore(jarvis.platform) { now } }

    /** 140/1.1 O3 on-phone review coordinator for held talks (`Capture.status = 'review'`, `ChangeStatus.PROPOSED`). */
    internal val outboxReviewUseCase: OutboxReviewUseCase by lazy {
        OutboxReviewUseCase(
            changes = changes,
            graph = graph,
            queue = queue,
            catalogueItems = { catalogueItems() },
            baseSet = { baseSet },
            clock = { jarvis.agent.clock },
            now = { now },
            cancelForAbout = { jarvis.agent.timedReminders.cancelForAbout(it) },
            armReminder = { text, atMs, moveId, aboutId -> jarvis.agent.timedReminders.armForStep(text, atMs, moveId, aboutId) },
            recomputeView = { recomputeView() },
            schedulePhoneSend = { schedulePhoneSend() },
            planNextWake = { planNextWake() },
            notifyDoubtfulIfDue = { hasDoubtful -> notifyDoubtfulIfDue(hasDoubtful) },
        )
    }

    private fun recordOutboxShadow(talk: com.kbhatiya999.jarvis.core.Talk, endedAt: Long) {
        try {
            val catalogueIds = catalogue.value.items.map { it.id }.toSet()
            val today = RoutineSchedule.Day.parse(jarvis.agent.clock.localDate(endedAt))
            OutboxShadow.evaluate(talk, catalogueIds, today, endedAt)?.let { outboxShadow.record(it) }
        } catch (e: Exception) {
            JarvisLog.w("Memory", "outbox shadow record failed: ${e.message}")
        }
    }

    private suspend fun recordRemarks(talk: com.kbhatiya999.jarvis.core.Talk, endedAt: Long, captureId: String) {
        val remarks = RemarkDbCopy.of(talk, endedAt, captureId)
        if (remarks.isNotEmpty()) {
            remarkLog.appendAll(remarks)
            if (!settings.remarkNoticeShown) {
                settings.remarkNoticeShown = true
                jarvis.chats.note(Message.DECISION, com.kbhatiya999.jarvis.domain.RemarkLogPolicy.TWO_LINE_NOTICE)
            }
            remarkDb.addAll(remarks.filterNot { it.forgotten })
        }
    }

    internal val captureUseCase: CaptureUseCase by lazy {
        CaptureUseCase(
            settings = settings,
            chats = jarvis.chats,
            recallLine = { said ->
                LocalSearch.recallQuery(said)?.let { topic -> recallRemark(topic)?.let { LocalSearch.formatRemark(it, jarvis.agent.clock::describe) } ?: "Nothing found." }
            },
            changes = changes,
            captures = captures,
            memoryWrites = memoryWrites,
            working = working,
            runLock = runLock,
            scope = { scope },
            launchScope = { jarvis.scope },
            clock = { jarvis.agent.clock },
            now = { now },
            enabled = { enabled },
            wall = { wall },
            isGraphReady = { settings.neo4jConfigured && settings.graphReady },
            graphDownAt = { graphDownAt },
            setGraphDownAt = { graphDownAt = it },
            handOffHost = { handOffHost },
            routingSnapshot = { routingSnapshot() },
            poolOrder = { role, bg -> poolOrder(role, background = bg) },
            askJob = { askJob },
            setAskJob = { askJob = it },
            setVoiceAsk = { voiceAsk = it },
            typedMade = typedMade,
            typedJob = { typedJob },
            setTypedJob = { typedJob = it },
            launchQuietly = { launchQuietly(it) },
            onPersonaPluginChanged = { jarvis.onPersonaPluginChanged },
            editFirst = { text, source -> editFirst(text, source) },
            attempt = { text, source, taskClass, kind, saved, why, eventId -> attempt(text, source, taskClass, kind, saved, why, eventId) },
            escalate = { text, source, reason, saved, eventId -> escalate(text, source, reason, saved, eventId) },
            recentUserWords = { localSearchUseCase.recentUserWords() },
            scheduleTalkRecord = { scheduleTalkRecord() },
            followTalkNow = { talk, force -> followTalkNow(talk, force) },
            sweepTalk = { sweepTalk(it) },
            handOffTalk = { c, talk -> handOffTalk(c, talk) },
            handOffStarted = { handOffStarted() },
            scheduleFollowUp = { scheduleFollowUp() },
            shadowRecord = { talk, endedAt -> recordOutboxShadow(talk, endedAt) },
            planReviewHold = { captureId, talk, endedAt, isTypedThread -> outboxReviewUseCase.planHold(captureId, talk, endedAt, isTypedThread) },
            commitReviewHold = { entries -> outboxReviewUseCase.commitHeld(entries) },
            onUnreadTalk = { c, talk -> recordUnreadTalk(c, talk) },
            recordRemarks = { talk, endedAt, captureId -> recordRemarks(talk, endedAt, captureId) },
            addToShoppingChecklist = { hint, items, source -> livingWorldUseCase.addToShoppingChecklist(hint, items, source) },
            readShoppingChecklist = { hint -> livingWorldUseCase.readShoppingChecklist(hint) },
            addWaitingFor = { add, person, followUp, done -> nowActionUseCase.voiceWaitingFor(add, person, followUp, done) },
            pendingAnswer = { showRest, forSpeech -> pendingAnswer(showRest = showRest, forSpeech = forSpeech) },
            handleRemarkControl = { text -> handleRemarkControl(text) },
            handleRemarkRetract = { text -> handleRemarkRetract(text) },
        )
    }

    /** T11: records an untranscribed (offline) talk locally, shows it in In-Tray, and posts at most one private notification today. */
    private fun recordUnreadTalk(c: Inbox.Capture, talk: com.kbhatiya999.jarvis.core.Talk) {
        val u = UnreadTalk(
            id = c.id,
            atMs = talk.startedAt,
            audio = c.audio,
            audioSeconds = c.audioSeconds,
            heardSeconds = talk.heardSeconds,
            where = talk.where,
        )
        settings.addUnreadTalk(u)
        val detail = c.audio?.let { "audio kept (${c.audioSeconds} s)" } ?: "no audio kept"
        addToTray("${UnreadTalks.TRAY_LABEL} (${talk.heardSeconds} s)", Source.VOICE, "unread speech", listOf(detail), c.id)
        jarvis.chats.note(Message.ROUTE, "${UnreadTalks.TRAY_LABEL} · will read when online")
        recomputeView()
        notifyUnreadIfDue()
    }

    /** T11: posts at most one lock-screen-private notification per day while unread words wait; tapping opens In-Tray. */
    fun notifyUnreadIfDue() {
        if (settings.unreadTalks().isEmpty() || settings.paymentMode) return
        val today = jarvis.agent.clock.localDate(now)
        if (settings.unreadNotifiedDay == today) return
        settings.unreadNotifiedDay = today
        proactiveHost?.offerPrivateTalk(UnreadTalks.NOTICE_TEXT, UnreadTalks.NOTICE_TEXT, "intray")
            ?: jarvis.platform.notifyPrivate(UnreadTalks.NOTICE_TITLE, UnreadTalks.NOTICE_TEXT)
    }

    /** T69: posts at most one quiet, content-free "Did you mean this?" notice per day while doubtful lines wait in review (hidden in Stealth, can be off). */
    fun notifyDoubtfulIfDue(
        hasDoubtful: Boolean = changes.all().any {
            it.status == ChangeStatus.PROPOSED && it.values[PhoneChange.UNSURE] == "true"
        },
    ) {
        val today = jarvis.agent.clock.localDate(now)
        if (!com.kbhatiya999.jarvis.domain.RemarkPolicy.shouldNotifyDoubtful(
                hasDoubtful = hasDoubtful,
                enabled = settings.doubtfulReviewNotice,
                stealthOn = settings.paymentMode,
                alreadyNotifiedToday = settings.doubtfulNotifiedDay == today,
            )
        ) {
            return
        }
        settings.doubtfulNotifiedDay = today
        jarvis.platform.notifyPrivate(
            com.kbhatiya999.jarvis.domain.RemarkPolicy.DOUBTFUL_NOTICE_TITLE,
            com.kbhatiya999.jarvis.domain.RemarkPolicy.DOUBTFUL_NOTICE_TEXT,
        )
    }

    private var readingUnread = false

    /** T11: when the network returns, transcribes any kept unread audio files via Gemini and replaces their placeholder in In-Tray. */
    internal suspend fun readUnreadTalks() {
        if (readingUnread || !enabled || settings.paymentMode) return
        val pending = settings.unreadTalks()
        if (pending.isEmpty()) return
        val apiKey = jarvis.apiKey.value?.takeIf { it.isNotBlank() }
        val store = jarvis.talkAudio
        val models = ModelPool.MIND.filter { it.provider == dev.freellm.Provider.GEMINI }.map { it.id }
            .ifEmpty { listOf("gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite") }
        readingUnread = true
        try {
            var changed = false
            for (u in pending) {
                if (apiKey == null || store == null || u.audio == null) continue
                val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    store.readBytes(u.audio)
                } ?: continue
                val text = UnreadTalks.transcribeWav(apiKey, bytes, models, jarvis.languages.codes.value) ?: continue
                val talk = com.kbhatiya999.jarvis.core.Talk(u.atMs).apply {
                    where = u.where
                    captureId = "${u.id}-read"
                    audio = u.audio
                    audioSeconds = u.audioSeconds
                    endTurn(u.atMs, text, "")
                }
                val endedAt = now
                val c = Inbox.of(talk, endedAt)
                if (c != null) {
                    recordRemarks(talk, endedAt, c.id)
                    captures.add(c)
                }
                val oldTray = settings.waiting().filter { it.captured == u.id }
                if (oldTray.isNotEmpty()) settings.removeWaiting(oldTray)
                addToTray(text, Source.VOICE, "read later", listOf("transcribed from kept audio"), c?.id)
                settings.removeUnreadTalk(u.id)
                jarvis.chats.note(Message.ROUTE, "Read kept words: ${text.take(80)}")
                changed = true
            }
            if (changed) recomputeView()
            if (settings.unreadTalks().isNotEmpty()) notifyUnreadIfDue()
        } finally {
            readingUnread = false
        }
    }

    internal val graphSyncUseCase: GraphSyncUseCase by lazy {
        GraphSyncUseCase(
            settings = settings,
            graph = graph,
            copyStore = copyStore,
            changes = changes,
            queue = queue,
            phoneWriter = { phoneWriter },
            chats = jarvis.chats,
            workingSet = workingSet,
            copyReport = copyReport,
            catalogue = catalogue,
            horizon = horizon,
            connectionKey = { connectionKey() },
            base = { base },
            setBase = { base = it },
            baseSet = { baseSet },
            setBaseSet = { baseSet = it },
            setLapsedHard = { lapsedHard = it },
            lapseSink = { lapseSink },
            phoneSendJob = { phoneSendJob },
            setPhoneSendJob = { phoneSendJob = it },
            lastPhoneSendOkAt = { lastPhoneSendOkAt },
            setLastPhoneSendOkAt = { lastPhoneSendOkAt = it },
            setLastSettledAt = { lastSettledAt = it },
            setGraphDownAt = { graphDownAt = it },
            noteGraphError = { noteGraphError(it) },
            clock = { jarvis.agent.clock },
            now = { now },
            enabled = { enabled },
            wall = { wall },
            isGraphReady = { settings.neo4jConfigured && settings.graphReady },
            saveCatalogue = { items, at, key -> com.kbhatiya999.jarvis.core.memory.local.Catalogue.save(jarvis.platform, items, at, key) },
            saveHorizon = { com.kbhatiya999.jarvis.core.memory.local.Horizon.saveHorizon(jarvis.platform, it) },
            launchQuietly = { launchQuietly(it) },
            catalogueItems = { catalogueItems() },
            handOffHost = { handOffHost },
            phoneChangesWaiting = { phoneChangesWaiting() },
            addToTray = { text, source, why, saved, captured -> addToTray(text, source, why, saved, captured) },
            copyWaiting = { interactive, target -> copyWaiting(interactive = interactive, target = target) },
            flushQueue = { flushQueue() },
            refreshJournal = { refreshJournal() },
            cancelForAbout = { jarvis.agent.timedReminders.cancelForAbout(it) },
            planNextWake = { planNextWake() },
            reconcileDeadlineShifts = { ws, forcePlan -> reconcileDeadlineShifts(ws, forcePlan) },
            confirmBasics = { confirmBasics(it) },
            onWorkingSet = { onWorkingSet },
            admitSuggestions = { admitSuggestions() },
            admitReviews = { admitReviews() },
            wakeRules = { wakeRules() },
            offerOrNotifyPlanChange = { text -> proactiveHost?.offerTalk(text, text) ?: jarvis.platform.notify("Jarvis", text) },
            rejectReviewChange = { id -> outboxReviewUseCase.reject(id) },
            releaseReviewCapture = { capId -> outboxReviewUseCase.releaseCaptureAsNew(capId) },
            fileReviewCapture = { capId -> outboxReviewUseCase.markCaptureFiled(capId) },
            readReviewCaptureIds = { olderThanMs -> memoryReads.readReviewCaptureIds(olderThanMs) },
        )
    }

    /** 148/5.1 What the book holds back, including reminders of a repeating thing already answered today. */
    private fun bookHolds() = com.kbhatiya999.jarvis.domain.Rhythms.holds(
        com.kbhatiya999.jarvis.core.memory.local.TurnBookStore(jarvis.platform).all(),
        jarvis.agent.timedReminders.items.value.filterNot { it.billFollowUp }.map { r ->
            val about = r.aboutId?.takeUnless { it in com.kbhatiya999.jarvis.core.agent.TimedReminders.SHARED_SNOOZE_IDS }
            // the day is not needed for a hold
            com.kbhatiya999.jarvis.domain.Rhythms.Reminder(
                com.kbhatiya999.jarvis.domain.KeptWords.thingOfReminder(r.id, about), r.text, dueIso = "", open = false,
            )
        },
    )

    internal val attentionUseCase: AttentionUseCase by lazy {
        AttentionUseCase(
            settings = settings,
            holds = { bookHolds() },
            chats = jarvis.chats,
            agent = jarvis.agent,
            catalogue = catalogue,
            nextWake = nextWake,
            connectionKey = { connectionKey() },
            clock = { jarvis.agent.clock },
            now = { now },
            scope = { scope },
            morningPlanEnabled = { jarvis.active.morningPlan },
            handOffHost = { handOffHost },
            pendingWakeBurn = { pendingWakeBurn },
            setPendingWakeBurn = { pendingWakeBurn = it },
            activeAttentionItem = { activeAttentionItem },
            setAttentionActionTaken = { attentionActionTaken = it },
            setAttentionRefreshedAtMs = { attentionRefreshedAtMs = it },
            setLastHandOffSyncVersion = { lastHandOffSyncVersion = it },
            currentWorkingSet = { currentWorkingSet() },
            projectedCatalogue = { projectedCatalogue() },
            backlog = { backlog() },
            digestItems = { digestItems() },
            admit = { origin, id, title -> admit(origin, id, title) },
            resolvedBands = { resolvedBands() },
            todaySlots = { todaySlots(it) },
            settleRaised = { settleRaised(it) },
            currentDayMode = { currentDayMode() },
            cardIds = { ledger, ws -> cardIds(ledger, ws) },
            housekeepNeglect = { housekeepNeglect() },
            wakeRules = { wakeRules() },
            derivedRaises = { derivedRaises(it) },
            nightSortAt = { wakePlanUseCase.nightSortAt(it) },
            queueView = { queueView() },
            refreshWorkingSet = { refreshWorkingSet() },
            refreshCatalogueForce = { refreshCatalogueIfStale(force = true) },
            decideCards = { decideCards() },
            stalledProjects = { stalledProjects() },
            paraTree = { paraTree() },
            futureLog = { futureLog() },
            handOffStarted = { handOffStarted() },
            scheduleFollowUp = { scheduleFollowUp() },
            readPhoneSyncVersion = { readPhoneSyncVersion() },
            applyDirectKnobUpdate = { itemId, title, code, kind, pacerKey, spec, fromVoice ->
                applyDirectKnobUpdate(itemId, title, code, kind, pacerKey, spec, fromVoice)
            },
        )
    }

    // ---- 133/1.1 Remaining extracted use cases (explicit ports and callbacks; no reference back to Memory)

    internal val setupUseCase: SetupUseCase by lazy {
        SetupUseCase(
            settings = settings,
            setupReads = setupReads,
            settingsActionGraph = { settingsActionGraph() },
            graphForConnection = { conn -> graphOverride ?: Neo4jClient(http) { conn } },
            oauth = oauth,
            freeTiers = freeTiers,
            chats = jarvis.chats,
            launchScope = { jarvis.scope },
            clock = { jarvis.agent.clock },
            now = { now },
            handOffHost = { handOffHost },
            reportSetupEvent = { reportSetupEvent(it) },
            noteKeyAuth = { p, id, refused -> noteKeyAuth(p, id, refused) },
            refreshWorkingSet = { refreshWorkingSet() },
            refreshCatalogueIfStale = { refreshCatalogueIfStale() },
            localRemarks = { remarkLog.all() },
            unsentCaptures = { queue.items().filter { it.kind == Inbox.KIND }.map { it.params } },
        )
    }

    internal val cardsUseCase: CardsUseCase by lazy {
        CardsUseCase(
            settings = settings,
            catalogue = catalogue,
            horizon = horizon,
            changes = changes,
            queue = queue,
            captures = captures,
            chats = jarvis.chats,
            scope = { scope },
            clock = { jarvis.agent.clock },
            now = { now },
            enabled = { enabled },
            wall = { wall },
            connectionKey = { connectionKey() },
            graphDownAt = { graphDownAt },
            lapsedHard = { lapsedHard },
            senses = { proactiveHost?.senses() },
            currentWorkingSet = { currentWorkingSet() },
            speakState = { senses, log -> speakState(senses, log) },
            effectiveAnchors = { effectiveAnchors() },
            todayCards = { todayCards() },
            stuckCards = { stuckCards() },
            askGeminiNowAsync = { text, threadId, open, done -> askGeminiNowAsync(text, threadId, open, done) },
            setHorizon = { itemQueryOrId, horizon -> setHorizon(itemQueryOrId, horizon) },
            recordCapture = { talk, kind, source, target, words, values -> recordCapture(talk, kind, source, target, words, values) },
            changesReady = { changesReady(it) },
            recomputeView = { recomputeView() },
            schedulePhoneSend = { schedulePhoneSend() },
            setupExpired = { setupExpired() },
        )
    }

    internal val nowActionUseCase: NowActionUseCase by lazy {
        NowActionUseCase(
            settings = settings,
            agent = jarvis.agent,
            changes = changes,
            captures = captures,
            tierACommands = tierACommands,
            planningCommands = planningCommands,
            blockedNowIds = blockedNowIds,
            runLock = runLock,
            scope = { scope },
            clock = { jarvis.agent.clock },
            now = { now },
            wall = { wall },
            handOffHost = { handOffHost },
            currentWorkingSet = { currentWorkingSet() },
            catalogueItems = { catalogueItems() },
            projectedCatalogue = { projectedCatalogue() },
            effectiveAnchors = { effectiveAnchors() },
            dayStart = { dayStart() },
            dayInput = { dayInput() },
            dayPlan = { dayPlan() },
            resolvedBands = { resolvedBands() },
            todaySlots = { todaySlots(it) },
            hhmmOf = { hhmmOf(it) },
            readyCards = { readyCards() },
            itemDepends = { itemDepends(it) },
            staleUndatedNudges = { staleUndatedNudges() },
            futureLog = { futureLog() },
            lookaheadPlan = { lookaheadPlan(it) },
            reviewsVisible = { reviewsVisible() },
            reviewPack = { reviewPack(it) },
            startReview = { d, done -> startReview(d, done) },
            paraTree = { paraTree() },
            weeklyReviewSteps = { weeklyReviewSteps() },
            dayName = { dayName(it) },
            recordActed = { item, title -> recordActed(item, title) },
            capture = { text, source, idWhenQueued -> capture(text, source, idWhenQueued) },
            recordCapture = { talk, kind, source, target, words, values -> recordCapture(talk, kind, source, target, words, values) },
            addToTray = { text, source, why, saved, captured -> addToTray(text, source, why, saved, captured) },
            queueOnce = { text, why -> queueOnce(text, why) },
            askGeminiNowAsync = { text, threadId, open, done -> askGeminiNowAsync(text, threadId, open, done) },
            handOffBacklog = { target, interactive, copyOnly, autoReturn -> handOffBacklog(target, interactive, copyOnly, autoReturn) },
            applyCalls = { calls, candidates, text, source, ws -> applyCalls(calls, candidates, text, source, ws) },
            patchWs = { patchWs(it) },
            patchCatalogue = { patchCatalogue(it) },
            recomputeView = { recomputeView() },
            planNextWake = { planNextWake() },
            schedulePhoneSend = { schedulePhoneSend() },
            platformNowMillis = { jarvis.platform.nowMillis() },
            showChoices = { choices.value = it },
            addToShoppingChecklist = { hint, items, source -> livingWorldUseCase.addToShoppingChecklist(hint, items, source) },
            readShoppingChecklist = { hint -> livingWorldUseCase.readShoppingChecklist(hint) },
        )
    }

    internal val livingWorldUseCase: LivingWorldUseCase by lazy {
        LivingWorldUseCase(
            settings = settings,
            agent = jarvis.agent,
            memoryReads = memoryReads,
            captures = captures,
            changes = changes,
            horizon = horizon,
            tierACommands = tierACommands,
            scope = { scope },
            clock = { jarvis.agent.clock },
            now = { now },
            platformNowMillis = { jarvis.platform.nowMillis() },
            saveHorizon = { com.kbhatiya999.jarvis.core.memory.local.Horizon.saveHorizon(jarvis.platform, it) },
            enabled = { enabled },
            wall = { wall },
            isMemorySignedOut = { isMemorySignedOut() },
            graphDownAt = { graphDownAt },
            setGraphDownAt = { graphDownAt = it },
            currentWorkingSet = { currentWorkingSet() },
            catalogueItems = { catalogueItems() },
            projectedCatalogue = { projectedCatalogue() },
            resolveVoiceCandidate = { resolveVoiceCandidate(it) },
            tick = { item, outcome -> tick(item, outcome) },
            reorgPreview = { op, target -> reorgPreview(op, target) },
            sendReorg = { sendReorg(it) },
            askGeminiToReorganise = { askGeminiToReorganise(it) },
            capture = { text, source, idWhenQueued -> capture(text, source, idWhenQueued) },
            recordCapture = { talk, kind, source, target, words -> recordCapture(talk, kind, source, target, words) },
            changesReady = { changesReady(it) },
            addToTray = { text, source, why, saved, captured -> addToTray(text, source, why, saved, captured) },
            recordActed = { item, title -> recordActed(item, title) },
            patchWs = { patchWs(it) },
            patchCatalogue = { patchCatalogue(it) },
            recomputeView = { recomputeView() },
            planNextWake = { planNextWake() },
            schedulePhoneSend = { schedulePhoneSend() },
            onAppointmentsMoved = { onAppointmentsMoved?.invoke() },
            showChoices = { choices.value = it },
        )
    }

    internal val voiceToolsUseCase: VoiceToolsUseCase by lazy {
        VoiceToolsUseCase(
            settings = settings,
            graph = graph,
            reader = reader,
            captures = captures,
            chats = jarvis.chats,
            catalogue = catalogue,
            rantState = rantState,
            llm = { freeTiers.llm },
            chat = { chat },
            scope = { scope },
            clock = { jarvis.agent.clock },
            now = { now },
            enabled = { enabled },
            wall = { wall },
            connectionKey = { connectionKey() },
            handOffHost = { handOffHost },
            onPrepareGeminiLaunch = { onPrepareGeminiLaunch },
            activeAttentionItem = { activeAttentionItem },
            setActiveAttentionItem = { activeAttentionItem = it },
            setAttentionActionTaken = { attentionActionTaken = it },
            setLastHandOffSyncVersion = { lastHandOffSyncVersion = it },
            currentWorkingSet = { currentWorkingSet() },
            projectedCatalogue = { projectedCatalogue() },
            todaySlots = { todaySlots(it) },
            currentDayMode = { currentDayMode() },
            knownFor = { knownFor(it) },
            refreshIfStale = { refreshIfStale(it) },
            refreshWorkingSet = { refreshWorkingSet() },
            refreshCatalogueIfStale = { refreshCatalogueIfStale() },
            ask = { request, source, voice -> ask(request, source, voice) },
            capture = { text, source, idWhenQueued -> capture(text, source, idWhenQueued) },
            addToTray = { text, source, why, saved, captured -> addToTray(text, source, why, saved, captured) },
            copyWaiting = { interactive -> copyWaiting(interactive = interactive) },
            sendPhoneChanges = { sendPhoneChanges() },
            flushQueue = { flushQueue() },
            handOffStarted = { handOffStarted() },
            scheduleFollowUp = { scheduleFollowUp() },
            readPhoneSyncVersion = { readPhoneSyncVersion() },
            handOffBacklog = { target, interactive, copyOnly, autoReturn -> handOffBacklog(target, interactive, copyOnly, autoReturn) },
            headphones = { proactiveHost?.senses()?.headphones == true },
            recallRemark = { topic -> localSearchUseCase.recallRemark(topic, privateAllowed = true, includeVault = false) },
            pendingAnswer = { showRest, forSpeech -> pendingAnswer(showRest = showRest, forSpeech = forSpeech) },
            handleRemarkControl = { text, talk -> handleRemarkControl(text, talk) },
            handleRemarkRetract = { text -> handleRemarkRetract(text) },
            applyDirectKnobUpdate = { itemId, title, code, kind, pacerKey, spec, fromVoice, onVoiceReady ->
                applyDirectKnobUpdate(itemId, title, code, kind, pacerKey, spec, fromVoice, onVoiceReady)
            },
        )
    }

    internal val wakeLifecycleUseCase: WakeLifecycleUseCase by lazy {
        WakeLifecycleUseCase(
            settings = settings,
            holds = { bookHolds() },
            memoryReads = memoryReads,
            queue = queue,
            changes = changes,
            memoryWrites = memoryWrites,
            chats = jarvis.chats,
            agent = jarvis.agent,
            nextWake = nextWake,
            runLock = runLock,
            runtime = { runtime },
            llm = { freeTiers.llm },
            scope = { scope },
            clock = { jarvis.agent.clock },
            now = { now },
            wall = { wall },
            handOffHost = { handOffHost },
            proactiveHost = { proactiveHost },
            notify = { title, text -> jarvis.platform.notify(title, text) },
            notifyReminder = { title, text, sensitive, aboutId -> jarvis.platform.notifyReminder(title, text, sensitive, aboutId) },
            notifyTypedReminder = { id, text, sensitive -> jarvis.platform.notifyTypedReminder(id, text, sensitive) },
            eveningLookBack = { jarvis.active.eveningLookBack },
            privateAloud = { jarvis.active.privateAloud },
            ifCannotSpeak = { jarvis.active.ifCannotSpeak },
            attentionRefreshedAtMs = { attentionRefreshedAtMs },
            setAttentionRefreshedAtMs = { attentionRefreshedAtMs = it },
            pendingWakeBurn = { pendingWakeBurn },
            setPendingWakeBurn = { pendingWakeBurn = it },
            setActiveAttentionItem = { activeAttentionItem = it },
            attentionActionTaken = { attentionActionTaken },
            setAttentionActionTaken = { attentionActionTaken = it },
            setGraphDownAt = { graphDownAt = it },
            routingSnapshot = { routingSnapshot() },
            usableProviders = { usableProviders() },
            fallbackOrder = { taskClass, bg -> fallbackOrder(taskClass, bg) },
            noteFailed = { model, e -> noteFailed(model, e) },
            noteGraphError = { noteGraphError(it) },
            knownFor = { knownFor(it) },
            profileFromWorkingSet = { profileFromWorkingSet() },
            currentWorkingSet = { currentWorkingSet() },
            refreshWorkingSet = { refreshWorkingSet() },
            projectedCatalogue = { projectedCatalogue() },
            flushQueue = { flushQueue() },
            legacyBasicsNeeded = { legacyBasicsNeeded(it) },
            askGeminiForBasics = { askGeminiForBasics(it) },
            dailyNotice = { dailyNotice() },
            speakState = { senses, log -> speakState(senses, log) },
            bandEndCheckIn = { bandEndCheckIn(it) },
            currentDayMode = { currentDayMode() },
            isDayModeConfirmedToday = { isDayModeConfirmedToday() },
            todaySlots = { todaySlots(it) },
            derivedRaises = { derivedRaises(it) },
            gateRules = { gateRules() },
            wakeRules = { wakeRules() },
            effectiveAsks = { effectiveAsks() },
            selectAttentionPick = { ws, state, slots, kindFilter, forced -> selectAttentionPick(ws, state, slots, kindFilter, forced) },
            planFacts = { planFacts(it) },
            morningCandidates = { morningCandidates(it) },
            cardIds = { ledger, ws -> cardIds(ledger, ws) },
            reviewWrapLine = { reviewWrapLine() },
            dayClose = { dayClose() },
            addToTray = { text, source, why, saved, captured -> addToTray(text, source, why, saved, captured) },
            setQuietUntil = { setQuietUntil(it) },
            recordRaised = { about, answer, action -> recordRaised(about, answer, action) },
            recomputeView = { recomputeView() },
            schedulePhoneSend = { schedulePhoneSend() },
            planNextWake = { planNextWake() },
            followUpUnanswered = { followUpUnanswered(it) },
            isMorningTalk = { isMorningTalk(it) },
            markBandEndDelivered = { markBandEndDelivered(it) },
            ask = { request, source, threadId -> ask(request, source, null, threadId) },
            recordTalks = { force, hint -> recordTalks(force, hint) },
            queueOnce = { text, why -> queueOnce(text, why) },
            copyWaiting = { interactive -> copyWaiting(interactive = interactive) },
        )
    }

    companion object {
        /** T70: reminder kinds eligible for "I was joking" / "mazak tha" retraction. */
        private val RETRACT_REMINDER_KINDS = setOf(ChangeKind.REMIND, ChangeKind.TIMED_REMINDER, ChangeKind.FOLLOW_UP)
        private const val RETRACT_PROMPT_TTL_MS = 2 * 60_000L
        private const val RETRACT_UNDO_TTL_MS = 2 * 60_000L

        /** 31/3.4 At most this many suggestions are written to the ledger per read (the digest shows few). */
        internal const val SUGGESTION_ROWS_PER_READ = 10

        /** 21/4.5 The words the skill's `ask.phone` listens for, and why the hand-off is made. */
        const val PHONE_REQUEST = PhoneRequest.TEXT
        const val PHONE_WHY = "the phone's change log waits for you"

        /** 38/4.1 What a Queue button says when its request is in the tray already. */
        const val ALREADY_QUEUED = "Already queued."
        internal const val LIGHT_TIMEOUT_MS = 45_000L

        /** 16/4.7: at a talk's start the working set is read again when older than this. */
        const val TALK_REFRESH_MS = 10 * 60_000L
        /** Graph calls a run may make: the quick side, the deep side, a wake. */
        const val QUICK_CALLS = 8
        const val DEEP_CALLS = 12
        const val WAKE_CALLS = 6
        internal const val HEAVY_TIMEOUT_MS = 90_000L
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
        internal const val JOURNAL_DUPLICATE_MS = 120_000L
        internal const val JOURNAL_MAX_CHARS = 8_000
        internal const val JOURNAL_STALE_MS = 5 * 60_000L

        internal const val GRAPH_RETRY_MS = 2 * 60_000L
        private const val DEFER_MAX_AGE_MS = 24 * 3_600_000L
        private const val HANDOFF_WAIT_MS = 20 * 60_000L
        private const val TEST_WAIT_MS = 60 * 60_000L
        internal const val RETRY_MS = 15 * 60_000L
        /** 40/4.2 A quiet notification nobody answered for this long is one miss; the same neglect list is not handed over again inside this. */
        internal const val STALE_NOTIFICATION_MS = 24 * 3_600_000L
        internal const val NEGLECT_REPEAT_MS = 3 * 86_400_000L
        /** A talk that could not be spoken is only said again, with its old words, within this long. */
        internal const val RETRY_TALK_MAX_AGE_MS = 2 * 3_600_000L
        /** How many free OpenRouter models a test the person asked for checks. */
        internal const val FREE_TEST_MODELS = 2
        internal const val MAX_WAIT_TRIES = 8
        internal const val FOLLOW_UP_MS = 30 * 60_000L
        internal const val NIGHT_SORT_PILE = 15
        internal const val VOICE_CONTEXT_MAX = 2500
        internal const val DIGEST_DELAY_MS = 60_000L
        const val JOURNAL_SORT_REQUEST = "Please sort my journal: read the entries that are not sorted yet, file what they teach, add a mood reading to each, and mark them sorted."
        const val SORT_REQUEST = "Please sort what I have told you lately: file each thing where it belongs, link it to what it came from, and mark it sorted."
        internal const val DIGEST_MAX_CHARS = 6000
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
        internal const val BAND_END_TAG_PREFIX = "band_end:"
        /** Plan 59: Move marker on `test_attention` wakes so manual verification bypasses lower-priority items and redundant WS refresh. */
        internal const val ATTENTION_FORCE_MOVE = "attention:force"
        internal const val ATTENTION_FRESH_MS = 30_000L
    }
}
