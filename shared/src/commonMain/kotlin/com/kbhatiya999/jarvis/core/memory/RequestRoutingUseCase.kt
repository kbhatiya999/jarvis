package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Prompts
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.memory.Memory.Attempt
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.DEEP_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.HEAVY_TIMEOUT_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.LIGHT_TIMEOUT_MS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.QUICK_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.Companion.WAKE_CALLS
import com.kbhatiya999.jarvis.core.memory.Memory.VoiceAsk
import dev.freellm.ChatMessage
import dev.freellm.Duty
import dev.freellm.FreeLlm
import dev.freellm.LlmEvent
import dev.freellm.LlmException
import dev.freellm.LlmExhausted
import dev.freellm.LlmRequest
import dev.freellm.ModelRef
import dev.freellm.Provider
import dev.freellm.RunPolicy
import dev.freellm.RunState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 131/1.1 Request routing attempts, deep escalation, promised follow-ups, quiet-until, model fallback order, and local skill runs.
 * Extracted from `QueueOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class RequestRoutingUseCase(
    private val settings: MemorySettings,
    private val chats: Chats,
    private val runtime: () -> SkillRuntime,
    private val llm: () -> FreeLlm,
    private val working: Watchable<String?>,
    private val runLock: Mutex,
    private val scope: () -> CoroutineScope,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val wall: () -> Boolean,
    private val confirmer: () -> (suspend (String) -> Boolean)?,
    private val speak: (Outcome.Speak) -> Boolean,
    private val notify: (String, String) -> Unit,
    private val routeInput: (Source, TaskClass) -> RouteInput,
    private val routingSnapshot: () -> RoutingSnapshot,
    private val usableProviders: () -> Set<Provider>,
    private val poolOrder: (ModelPool.Role, Boolean) -> List<ModelRef>,
    private val defer: (String, Source, String) -> Answer,
    private val handOff: (String, Source, String, List<String>, String?) -> Answer,
    private val refreshWorkingSet: suspend () -> Any?,
    private val noteGraphError: (GraphException) -> Unit,
    private val setGraphDownAt: (Long) -> Unit,
    private val voiceAsk: () -> VoiceAsk?,
    private val setVoiceAsk: (VoiceAsk?) -> Unit,
    private val trace: (String) -> Unit,
    private val admit: (SpeakPolicy.Origin, String, String) -> SpeakPolicy.Decision,
    private val planNextWake: () -> Unit,
    private val history: (String) -> List<ChatMessage>,
    private val knownFor: (ModelRef) -> String,
    private val nowBrief: (Boolean) -> String?,
    private val profileFromWorkingSet: () -> Map<String, String>?,
) {
    /** Routes and runs [text] at one depth, moving to the next ticked model when one fails (quota, gone, busy, refused), as the library's failover allows ([FreeLlm.run]). */
    suspend fun attempt(text: String, source: Source, taskClass: TaskClass, kind: RunKind, saved: List<String> = emptyList(), why: String? = null, eventId: String? = null): Attempt {
        var route = Router.route(routeInput(source, taskClass))
        var tries = 0
        val state = RunState() // 25/6.2 what the failover has set aside and seen, kept across this method's own re-decisions
        val quiet = source == Source.WAKE
        var lastErrorKind: com.kbhatiya999.jarvis.domain.KeyErrorKind? = null
        var lastErrorProvider: String? = null
        var attemptedProviders: Set<Provider> = emptySet()
        while (true) {
            when (val r = route) {
                is Route.VoiceOnly -> return Attempt.Done(Answer.UseVoice(r.reason))
                is Route.Defer -> return Attempt.Done(defer(text, source, r.reason))
                Route.HandOff -> return Attempt.Done(handOff(text, source, why ?: if (taskClass == TaskClass.LIGHT) "no model is usable on this phone" else "needs the deep side", saved, eventId))
                is Route.Local -> try {
                    var used = r.model
                    // T60: third-party providers get no remarks or typed talk unless the person allowed private data for them.
                    val talkRequest = source == Source.TEXT || source == Source.VOICE
                    val allowedProviders = if (talkRequest) {
                        RoutingPolicy.providersForTalk(usableProviders(), settings::allowPrivate)
                    } else {
                        usableProviders()
                    }
                    attemptedProviders = allowedProviders
                    if (allowedProviders.isEmpty()) {
                        return Attempt.Done(handOff(text, source, why ?: "no allowed provider for private talk", saved, eventId))
                    }
                    val startModel = r.model.takeIf { it.provider in allowedProviders }
                    // 25/6.2 + 119/1.1: behind the fixed inbox wall the library ranks (a quick side for background looks, the mind otherwise).
                    val request = LlmRequest(duty = if (quiet) Duty.LIGHT else Duty.HEAVY, needsTools = true, background = quiet, providers = allowedProviders, start = startModel)
                    val result = llm().run(request, state, RunPolicy(reroute = true), { e ->
                        if (e is LlmEvent.Failed) {
                            lastErrorKind = dev.freellm.PingKind.of(e.error).toKeyErrorKind()
                            lastErrorProvider = e.model.provider.label
                        }
                        runEvent(e, quiet)
                    }) { c ->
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
                        chats.note(Message.DECISION, "${e.held!!.label}'s free limit is used up for now; choosing another way.")
                        route = Router.route(routeInput(source, taskClass))
                        continue
                    }
                    if (state.failures.isEmpty()) for (line in e.why) JarvisLog.i("Memory", "no model can serve: $line")
                    if (lastErrorKind == null) {
                        val (inferredKind, inferredProvider) = inferExhaustedKind(attemptedProviders, e)
                        lastErrorKind = inferredKind
                        lastErrorProvider = inferredProvider
                    }
                    return Attempt.Done(Answer.Failed(giveUp(state.failures), lastErrorKind, lastErrorProvider))
                } catch (e: GraphException) {
                    noteGraphError(e)
                    JarvisLog.w("Memory", "graph failed: ${e.message}")
                    if (!e.unreachable || ++tries > 2) return Attempt.Done(Answer.Failed("Memory: " + (e.message ?: "the graph returned an error.")))
                    setGraphDownAt(now())
                    route = Router.route(routeInput(source, taskClass))
                }
            }
        }
    }

    /**
     * The quick side said this needs the deep side. Typed: run it deep now (heavy model) or hand it to the Gemini app, carrying what was already
     * saved. Spoken: never make the voice wait; say it will come back, and deliver the answer later (or hand it to Gemini at once).
     */
    suspend fun escalate(text: String, source: Source, reason: String, saved: List<String>, eventId: String? = null): Answer {
        if (source != Source.WAKE) trace("needs the deep side: $reason")
        val route = Router.route(routeInput(source, TaskClass.HEAVY))
        if (source == Source.VOICE && route is Route.Local) {
            val voice = voiceAsk() // 16/6.3: the deep run comes later; a hand-off from it still goes with the talk
            scope().launch {
                runLock.withLock {
                    setVoiceAsk(voice)
                    chats.runThread = voice?.talk?.id // 22/3.3: the deep answer lands in the talk it was asked in
                    try {
                        when (val deep = attempt(text, source, TaskClass.HEAVY, RunKind.DEEP, saved, "deep: $reason", eventId)) {
                            is Attempt.Done -> when (val a = deep.answer) {
                                is Answer.Replied -> followUp(a.text)
                                is Answer.WithTalk -> followUp("That one goes to Gemini with this talk when it ends (${a.why}).")
                                else -> {}
                            }
                            is Attempt.Escalated -> {}
                        }
                    } finally { setVoiceAsk(null); chats.runThread = null }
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
    fun followUp(text: String) {
        if (text.isBlank()) return
        chats.note(Message.JARVIS, text)
        // 30/3.1 a deeper answer the person was promised is theirs: the gate only picks the channel (and writes the ledger).
        val way = admit(SpeakPolicy.Origin.ANSWER_READY, "answer-ready", text.take(60))
        val spoke = way is SpeakPolicy.Decision.Speak && speak(
            Outcome.Speak(
                prompt = Prompts.followUp(text, clock().nowForPrompt()),
                cue = "(Say it now.)", fallbackTitle = "Jarvis", fallbackText = text, source = "follow-up", why = "the deeper answer is ready",
            ),
        )
        if (!spoke && way.interrupts) notify("Jarvis", text.take(300))
    }

    /** The person asked for quiet until a local time: no wake speaks before it. */
    fun setQuietUntil(localTime: String) {
        quietUntilLocal(localTime)
    }

    /**
     * Quiet until [localTime] (YYYY-MM-DDTHH:MM, the person's time), asked for in words (typed, or by voice). Returns when it ends, or null when the time cannot be read or is not
     * in the future, and then nothing changes. The next look around is planned again, so the alarm does not sit at a time that is now quiet.
     */
    fun quietUntilLocal(localTime: String): Long? {
        val c = clock()
        val at = c.parseLocal(localTime)?.takeIf { it > now() } ?: return null
        settings.quietUntil = at
        JarvisLog.i("Memory", "quiet until ${c.describe(at)}")
        planNextWake()
        return at
    }

    /**
     * The models to try for a kind of request, in order: ranked from what was seen of each (automatic, the default), or the one that last worked and then the lists' order
     * (by hand). Only ticked models are ever used as a fallback, so the person's choice is the limit; with nothing ticked the suggested ones are.
     */
    fun fallbackOrder(taskClass: TaskClass, background: Boolean = false): List<ModelRef> =
        // 16/4.1 + 119/1.1: behind the fixed inbox wall the pool's fixed roles: the mind for what the person asks, light work in the background.
        poolOrder(if (background) ModelPool.Role.LIGHT else ModelPool.Role.MIND, background)

    /** 25/6.2 What the library's failover tells the run as it goes, in the words the chat and the log use. [quiet]: a look around the person did not ask for says nothing in the chat. */
    fun runEvent(e: LlmEvent, quiet: Boolean) {
        when (e) {
            is LlmEvent.Failed -> {
                JarvisLog.w("Memory", "model failed: ${e.error.brief} | ${e.error.message.orEmpty().replace(Regex("org_\\w+"), "org_…").take(320)}")
                if (!quiet) trace("✗ ${e.line}")
            }
            is LlmEvent.KeySwitched -> chats.note(Message.DECISION, e.note)
            is LlmEvent.Waiting -> {
                JarvisLog.i("Memory", "waiting ${e.ms / 1000} s for ${e.model} (its limit lifts then)")
                if (!quiet) trace("waiting ${(e.ms + 999) / 1000} s for ${e.model}")
            }
            is LlmEvent.Trying -> if (!quiet) trace("trying ${e.model} instead")
            is LlmEvent.ProviderHeld -> {} // the run's caller decides again after a held provider (RunPolicy.reroute)
        }
    }

    /** 25/6.2 A call this class made itself to [model] failed with [e] (the mind's notes, the sweep, the digest): the library puts the key aside and moves to the provider's next one. */
    fun noteFailed(model: ModelRef, e: Exception) {
        if (e is LlmException) llm().noteFailure(model, e) { if (it is LlmEvent.KeySwitched) chats.note(Message.DECISION, it.note) }
    }

    /**
     * When every model was already resting or held so no [LlmEvent.Failed] fired, derive the real typed
     * cause and provider from persisted settings / [LlmExhausted.held] / recent [ModelOutcome]s (never text).
     */
    private fun inferExhaustedKind(
        providers: Set<Provider>,
        e: LlmExhausted,
    ): Pair<com.kbhatiya999.jarvis.domain.KeyErrorKind?, String?> {
        val t = now()
        val pool = providers.ifEmpty { usableProviders() }
        e.held?.let { return com.kbhatiya999.jarvis.domain.KeyErrorKind.LIMIT to it.label }
        pool.firstOrNull { settings.heldUntil(it, t) > t }?.let {
            return com.kbhatiya999.jarvis.domain.KeyErrorKind.LIMIT to it.label
        }
        pool.firstOrNull { p ->
            val id = settings.activeKey(p)?.id ?: return@firstOrNull false
            settings.keyRefused(p, id) || settings.keyHealth(p, id)?.kind == dev.freellm.PingKind.KEY
        }?.let { return com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY to it.label }
        val restingModels = ModelCatalog.listed(settings.customModels)
            .filter { it.provider in pool }
            .mapNotNull { opt ->
                val last = settings.modelStats(opt.ref).outcomes.lastOrNull { !it.ok && it.kind != dev.freellm.PingKind.OK }
                if (last != null) opt.ref.provider to last.kind else null
            }
        restingModels.firstOrNull { it.second == dev.freellm.PingKind.QUOTA }?.let {
            return com.kbhatiya999.jarvis.domain.KeyErrorKind.LIMIT to it.first.label
        }
        restingModels.firstOrNull { it.second == dev.freellm.PingKind.KEY }?.let {
            return com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY to it.first.label
        }
        restingModels.firstOrNull { it.second == dev.freellm.PingKind.MODEL }?.let {
            return com.kbhatiya999.jarvis.domain.KeyErrorKind.MODEL to it.first.label
        }
        if (e.retryAfterMs != null) {
            return com.kbhatiya999.jarvis.domain.KeyErrorKind.LIMIT to pool.firstOrNull()?.label
        }
        val fallback = restingModels.firstOrNull()
        return if (fallback != null) fallback.second.toKeyErrorKind() to fallback.first.label else null to null
    }

    fun giveUp(failures: List<String>) =
        "No model answered, so nothing was saved. ${failures.joinToString("; ")}. Settings, Accounts and keys has a test that says which models each key can use."

    suspend fun runLocal(text: String, source: Source, taskClass: TaskClass, model: ModelRef, kind: RunKind, saved: List<String>, eventId: String? = null): RunResult {
        val confirm: suspend (String) -> Boolean = if (source == Source.TEXT) (confirmer() ?: { false }) else { _ -> false }
        val quiet = source == Source.WAKE
        val result = runtime().run(
            request = text,
            model = model,
            nowLocal = clock().nowForPrompt(),
            history = history(text),
            maxCalls = when (kind) { RunKind.QUICK -> QUICK_CALLS; RunKind.DEEP -> DEEP_CALLS; RunKind.WAKE -> WAKE_CALLS; RunKind.BRIEF -> Briefs.CALLS },
            allowPrivate = settings.allowPrivate(model.provider),
            confirm = confirm,
            onDecision = { chats.note(Message.DECISION, it) },
            onStep = { working.value = it },
            onTrace = { if (!quiet) trace(it) },
            // A quick request should not wait minutes on a model that is not answering (it is replaced by the next one); a deep one may think longer.
            modelTimeoutMs = if (taskClass == TaskClass.LIGHT) LIGHT_TIMEOUT_MS else HEAVY_TIMEOUT_MS,
            kind = kind,
            readOnly = wall(),
            alreadySaved = saved,
            voice = source == Source.VOICE,
            eventId = eventId,
            // 85/2.1 typed chat is told the same brief as the voice, after the window it was read from
            known = listOfNotNull(
                knownFor(model).takeIf { it.isNotBlank() },
                nowBrief(!model.provider.thirdParty || settings.allowPrivate(model.provider))?.let { "NOW BRIEF\n$it\n${Prompts.REPLY_CONTRACT}" },
            ).joinToString("\n\n"),
            profileOverride = profileFromWorkingSet(),
        )
        setGraphDownAt(0)
        settings.setLastWorking(taskClass, model)
        return result
    }

    /** A finished run becomes the answer: into the chat for typed requests, with its caption (H1). */
    fun answered(result: RunResult, source: Source, taskClass: TaskClass, model: ModelRef): Answer {
        if ((source == Source.TEXT || source == Source.NOTIFICATION) && result.text.isNotBlank()) chats.add(chats.current(), Message.JARVIS, result.text)
        if (source != Source.WAKE) chats.note(Message.ROUTE, routeCaption(model, taskClass, result))
        return Answer.Replied(result.text, result.wrote)
    }

    /** "ran here on Gemini gemini-3.8-flash · free · quick · 2 memory calls · saved": the caption under a reply (H1). */
    fun routeCaption(model: ModelRef, taskClass: TaskClass, r: RunResult): String {
        val price = when (ModelCatalog.defaults.firstOrNull { it.ref == model }?.tier) {
            Tier.FREE -> "free"
            Tier.PAID -> "paid"
            else -> "price not checked"
        }
        return buildString {
            append("ran here on ${model.provider.label} ${model.id} · $price · ${if (taskClass == TaskClass.LIGHT) "quick" else "deep"}")
            if (routingSnapshot().powerful) append(" · powerful models on")
            if (r.toolCalls > 0) append(" · ${r.toolCalls} memory call${if (r.toolCalls == 1) "" else "s"}")
            if (r.wrote) append(" · saved")
        }
    }
}
