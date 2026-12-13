package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Memory.VoiceAsk
import com.kbhatiya999.jarvis.core.memory.Memory.Attempt
import com.kbhatiya999.jarvis.core.memory.Memory.CopyReport
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.GRAPH_RETRY_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_REQUEST
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.PHONE_WHY
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.VOICE_CONTEXT_MAX
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.QUICK_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.DEEP_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.WAKE_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.LIGHT_TIMEOUT_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.HEAVY_TIMEOUT_MS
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.time.TimeSource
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
import com.kbhatiya999.jarvis.core.memory.Memory.EditNowResult

/**
 * 76/5.6 Search, the write queue, retry, escalation and the model fallback order (flush, network-back, attempt, escalate, tryEach, runLocal) moved out of [Memory] as extensions; [Memory] keeps each public member as a one-line forwarder.
 */

/**
 * The phone's word search over memory's titles, the working set, the chats and raw words still waiting to be sent. Forgives typos and half
 * words. Private items are left out unless [privateAllowed]. The index is rebuilt only when one of its sources changed. The search mode
 * ([MemorySettings.searchMode]) is read at query time, so it is no part of the index's key.
 */
internal fun Memory.searchHereImpl(words: String, privateAllowed: Boolean = true, limit: Int = 8): List<com.kbhatiya999.jarvis.core.memory.local.Hit> {
    val started = TimeSource.Monotonic.markNow()
    val source = searchSource()
    val idx = source.cached ?: com.kbhatiya999.jarvis.core.memory.local.WordIndex(source.docs).also { index = it; indexKey = source.key }
    return idx.search(words, limit, now, settings.searchMode) { privateAllowed || it.visibility == "normal" }
        .also { SearchTimes.add(started.elapsedNow().inWholeMilliseconds) }
}

/** What a search reads, taken on the caller's thread: the cached index if still good, else the documents to build one from. */
private class SearchSource(val key: List<Any?>, val cached: com.kbhatiya999.jarvis.core.memory.local.WordIndex?, val docs: List<com.kbhatiya999.jarvis.core.memory.local.Doc>)

private fun Memory.searchSource(): SearchSource {
    val cat = catalogue.value.takeIf { it.connection == connectionKey() }
    val ws = currentWorkingSet()
    val key = listOf(cat?.readAt, ws?.readAt, jarvis.chats.revision, queue.pending.value)
    index?.takeIf { key == indexKey }?.let { return SearchSource(key, it, emptyList()) }
    return SearchSource(key, null, com.kbhatiya999.jarvis.core.memory.local.LocalSearch.docs(cat?.items.orEmpty(), ws, jarvis.chats.allLines(), queue.items()) { jarvis.chats.hitId(it) })
}

/**
 * 83/1.1 The same search for a screen that searches while the person types: the sources are read on the caller's thread, the index is built and
 * searched off it. A build is finished and kept even when the next letter cancels this search.
 */
suspend fun Memory.searchHereAsync(words: String, privateAllowed: Boolean = true, limit: Int = 8): List<com.kbhatiya999.jarvis.core.memory.local.Hit> {
    val started = TimeSource.Monotonic.markNow()
    val source = searchSource()
    val mode = settings.searchMode
    val at = now
    val idx = source.cached ?: withContext(NonCancellable) {
        withContext(Dispatchers.Default) { com.kbhatiya999.jarvis.core.memory.local.WordIndex(source.docs) }.also { index = it; indexKey = source.key }
    }
    val hits = withContext(Dispatchers.Default) { idx.search(words, limit, at, mode) { privateAllowed || it.visibility == "normal" } }
    SearchTimes.add(started.elapsedNow().inWholeMilliseconds)
    return hits
}

/** 83/1.1 True when searches on this phone usually (the median of the last 20) take more than 150 ms. */
fun Memory.searchIsSlow(): Boolean = SearchTimes.slow()

/** How long the last searches took, in this run of the app. */
private object SearchTimes {
    private var recent: List<Long> = emptyList()

    fun add(ms: Long) { recent = (recent + ms).takeLast(20) }

    fun slow(): Boolean = recent.size >= 5 && recent.sorted()[recent.size / 2] > 150
}

/** [searchHere] as plain lines, as the model and the chat's search box read it. */
internal fun Memory.searchTextImpl(words: String, privateAllowed: Boolean = true): String =
    com.kbhatiya999.jarvis.core.memory.local.LocalSearch.format(searchHere(words, privateAllowed), jarvis.agent.clock::describe)

/** Reads the working set when the copy is older than [maxAgeMs] (or missing). */
internal suspend fun Memory.refreshIfStaleImpl(maxAgeMs: Long = 30 * 60_000L) {
    val ws = currentWorkingSet()
    if (ws == null || now - ws.readAt > maxAgeMs) refreshWorkingSet()
}

/** The working set as the model reads it, for a run on [model] (private items withheld from a third party unless allowed). */
internal fun Memory.knownFor(model: ModelRef): String = currentWorkingSet()?.let {
    val priv = !model.provider.thirdParty || settings.allowPrivate(model.provider)
    com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.render(it, jarvis.agent.clock::describe, priv) +
        (com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText.line(changes.all(), jarvis.agent.clock::describe, priv)?.let { l -> "\n$l" }.orEmpty())
}.orEmpty()

/**
 * For the voice model's instructions: the planned talks, short, so it can say what is planned next at once. It is a filtered window, not the truth (14/2.3).
 * Null when memory is off or nothing has been read yet. Anything that changes memory goes to the mind (consult_mind, 16/4.2).
 */
internal fun Memory.voiceContextImpl(): String? {
    if (!enabled) return null
    val ws = currentWorkingSet() ?: return null
    // 14/2.3 only the planned talks, labelled as a filtered window: how things stand goes to consult_mind, never from this.
    val changed = com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText.line(changes.all(), jarvis.agent.clock::describe, privateAllowed = true)?.let { "\n$it" }.orEmpty()
    val queueNote = LocalGraphContext.queueSummary(LocalGraphContext.queueSnapshotOf(queueView()))?.let { "\n$it" }.orEmpty()
    val extra = (changed + queueNote).take(VOICE_CONTEXT_MAX / 2)
    return com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.render(ws, jarvis.agent.clock::describe, privateAllowed = true, planOnly = true).take(VOICE_CONTEXT_MAX - extra.length) + extra
}

/** The profile and the `ready` guard from a recent working set, so a run does not read them again; null makes the run read them. */
internal fun Memory.profileFromWorkingSet(): Map<String, String>? = currentWorkingSet()
    ?.takeIf { it.profile.isNotEmpty() && now - it.readAt < 6 * 3_600_000L }
    ?.let { it.profile + ("ready" to if (it.ready) "1" else "0") }

/** What the person last said in the voice conversation (its transcript in the chat), if it was within the last few minutes. */
internal fun Memory.recentUserWords(): String? = (jarvis.chats.runThread ?: jarvis.chats.voiceThread() ?: jarvis.chats.peekTyped())?.let { jarvis.chats.linesOf(it) }?.lastOrNull { it.role == Message.USER }
    ?.takeIf { now - it.time < 3 * 60_000L && it.text.isNotBlank() }?.text

/** Sends the phone's queued writes when the memory is reachable and set up. Never throws. */
internal suspend fun Memory.flushQueueImpl() {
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
internal fun Memory.onNetworkBackImpl() {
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

/** Routes and runs [text] at one depth, moving to the next ticked model when one fails (quota, gone, busy, refused), as the library's failover allows ([FreeLlm.run]). */
internal suspend fun Memory.attempt(text: String, source: Source, taskClass: TaskClass, kind: RunKind, saved: List<String> = emptyList(), why: String? = null, eventId: String? = null): Attempt {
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
internal suspend fun Memory.escalate(text: String, source: Source, reason: String, saved: List<String>, eventId: String? = null): Answer {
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
internal fun Memory.followUp(text: String) {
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
internal fun Memory.setQuietUntil(localTime: String) {
    quietUntilLocal(localTime)
}

/**
 * Quiet until [localTime] (YYYY-MM-DDTHH:MM, the person's time), asked for in words (typed, or by voice). Returns when it ends, or null when the time cannot be read or is not
 * in the future, and then nothing changes. The next look around is planned again, so the alarm does not sit at a time that is now quiet.
 */
internal fun Memory.quietUntilLocalImpl(localTime: String): Long? {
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
internal fun Memory.fallbackOrder(taskClass: TaskClass, background: Boolean = false): List<ModelRef> =
    // 16/4.1: behind the wall the pool's fixed roles: the mind for what the person asks, light work in the background.
    if (wall) poolOrder(if (background) ModelPool.Role.LIGHT else ModelPool.Role.MIND, background = background)
    // A model held by the free allowance is certain to be refused (or is keeping the person's requests their share): it is not a fallback at all.
    else settings.ranked(taskClass, now, background).filter { it.state != ModelState.LIMIT }.map { it.ref }

/** 25/6.2 What the library's failover tells the run as it goes, in the words the chat and the log use. [quiet]: a look around the person did not ask for says nothing in the chat. */
internal fun Memory.runEvent(e: LlmEvent, quiet: Boolean) {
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

/** 25/6.2 A call this class made itself to [model] failed with [e] (the mind's notes, the sweep, the digest): the library puts the key aside and moves to the provider's next one. */
internal fun Memory.noteFailed(model: ModelRef, e: Exception) {
    if (e is LlmException) freeTiers.llm.noteFailure(model, e) { if (it is LlmEvent.KeySwitched) jarvis.chats.note(Message.DECISION, it.note) }
}

internal fun Memory.giveUp(failures: List<String>) =
    "No model answered, so nothing was saved. ${failures.joinToString("; ")}. Settings, Accounts and keys has a test that says which models each key can use."

internal suspend fun Memory.runLocal(text: String, source: Source, taskClass: TaskClass, model: ModelRef, kind: RunKind, saved: List<String>, eventId: String? = null): RunResult {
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
internal fun Memory.answered(result: RunResult, source: Source, taskClass: TaskClass, model: ModelRef): Answer {
    if ((source == Source.TEXT || source == Source.NOTIFICATION) && result.text.isNotBlank()) jarvis.chats.add(jarvis.chats.current(), Message.JARVIS, result.text)
    if (source != Source.WAKE) jarvis.chats.note(Message.ROUTE, routeCaption(model, taskClass, result))
    return Answer.Replied(result.text, result.wrote)
}

/** "ran here on Gemini gemini-3.8-flash · free · quick · 2 memory calls · saved": the caption under a reply (H1). */
internal fun Memory.routeCaption(model: ModelRef, taskClass: TaskClass, r: RunResult): String {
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
