package dev.freellm

import kotlinx.coroutines.CancellationException

/** How [FreeLlm] reaches the providers (25/6.3): the app's HTTP client (the library brings no engine), the title it sends (null: none) and the key to use for a provider (null: none). */
class Connection(val http: io.ktor.client.HttpClient, val appTitle: String?, val secret: (Provider) -> String?)

/**
 * **One interface over every free model** (25/6.1 to 6.5; the idea of [FreeLLMAPI](https://github.com/tashfeenahmed/freellmapi), as a library). A caller states what a request *needs*
 * ([LlmRequest]) and [chat]s or [run]s it; the library picks the provider, model and key, falls back across models and keys when one is refused, rests what failed, counts usage against every
 * free-tier cap, and says which model answered. When every option is exhausted it throws one error, [LlmExhausted]. [status] reads usage, limits, rests and recent choices.
 *
 * Under it: the [catalogue], a [UsageLedger] (a sliding minute and a day per account and model, calls in flight holding their room, limits learned from refusals), a [FreeRouter] (the best graded
 * model and key with room, staying put, falling back with a reason) and [wrap], which puts them around any [ChatClient] so that every call is leased, counted and learned from. The app supplies
 * what it knows through [config] (keys, rests, grades, the owner's lists) and keeps no state in the library beyond the ledger's [store]. **The library holds no secrets**: the client reads a key
 * through a function the app gives it.
 *
 * ```
 * val llm = FreeLlm(ModelCatalogue.bundled(), FreeLlmConfig(now = ::clock, keys = { p -> myKeys(p) }), ::clock, store, client = OpenAiCompatClient(http, "MyApp") { p -> secretFor(p) })
 * val a = llm.chat(LlmRequest(messages, tools, duty = Duty.HEAVY))      // a.text, a.model: who answered
 * val r = llm.run(LlmRequest(duty = Duty.LIGHT)) { c -> doWorkWith(c.model) }   // the whole job, retried on the next model when a call in it is refused
 * ```
 */
class FreeLlm(
    val catalogue: ModelCatalogue,
    val config: FreeLlmConfig,
    private val now: () -> Long,
    store: LedgerStore? = null,
    /** The client the calls go through (before the ledger wraps it): a fake in tests. Null with no [connection]: only [plan], [status] and [wrap] are usable. */
    client: ChatClient? = null,
    /** How to reach the providers: the library builds its own [OpenAiCompatClient] from it (the app's HTTP client, its title, and a function that gives the key in use). */
    private val connection: Connection? = null,
    /** The app's own layer around the client (the call log, the outcomes it keeps): applied between the client and the ledger. */
    decorate: (ChatClient) -> ChatClient = { it },
    private val log: (String) -> Unit = {},
    private val warn: (String) -> Unit = {},
) {
    val ledger = UsageLedger(now, store, catalogue)
    val router = FreeRouter(config, ledger, catalogue.models)

    private val recent = ArrayList<ChoiceRecord>()
    private val refusals = HashMap<ModelRef, String>()
    private val fake = client

    /** The one client for calls the app makes itself at a model [run] chose (a skill run makes several rounds at one model): every call is leased, counted and learned from. */
    val chatClient: ChatClient? = (client ?: connection?.let { OpenAiCompatClient(it.http, it.appTitle, it.secret) })?.let { wrap(decorate(it), log, warn) }

    private val routes = HashMap<ModelRef, String>()

    /** The line written for the last call to [ref]: where it went and why (what a call log keeps beside the call). */
    fun routeLine(ref: ModelRef): String? = routes[ref]

    /** The account the key in use of [p] belongs to (the allowance a request would count against now). */
    fun activeAccount(p: Provider): Account = Account(p, config.activeKey(p)?.let { config.groupOf(p, it) } ?: "key:")

    /**
     * What one request to [ref] may come to now, in tokens: the room left in its allowance's token windows (calls in flight counted), or, for a model the catalogue has no limits
     * for, [TokenBudget.limit]'s default for its provider. Null for no limit worth keeping to (a room above twice [ModelCatalogue.SMALL_BELOW] is no limit).
     */
    fun tokenLimit(ref: ModelRef): Int? {
        val choice = router.chooseKey(ref, TokenBudget.ANSWER_TOKENS)
        val room = ledger.tokenRoom(choice?.second ?: activeAccount(ref.provider), ref) ?: return TokenBudget.limit(ref)
        return if (room >= ModelCatalogue.SMALL_BELOW * 2) null else room
    }

    /** What a refusal's words or headers named, for [ref] on [account]: learned (tighter only), and the organisation filed under the key. */
    internal fun learnFrom(account: Account, keyId: String, ref: ModelRef, e: LlmException) {
        ledger.learn(account, ref, e.limits)
        e.rate?.let { ledger.headers(account, ref, it) }
        if (e.org != null && keyId.isNotEmpty()) {
            config.noteOrg(ref.provider, keyId, e.org)
            // the refusal may have just told which organisation this key is: what it taught belongs to that group's allowance too
            val named = Account(ref.provider, config.groupOf(ref.provider, keyId))
            if (named != account) { ledger.learn(named, ref, e.limits); e.rate?.let { ledger.headers(named, ref, it) } }
        }
    }

    internal fun setRoute(ref: ModelRef, line: String) { routes[ref] = line }

    /**
     * Wraps [inner]. Before a call it chooses the key (the account with the most room, staying on the one that served the model lately), makes it the key in use ([FreeLlmConfig.useKey]),
     * takes a lease of the request's estimate and says where the call goes and why ([log]); after it, it counts the reply's usage (cached tokens apart) and Groq's headers, learns limits
     * from a refusal, and gives the lease back.
     */
    fun wrap(inner: ChatClient, log: (String) -> Unit = {}, logWarning: (String) -> Unit = {}): ChatClient = object : ChatClient {
        override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply {
            val estimate = TokenBudget.estimate(model, messages, tools)
            val choice = router.chooseKey(model, estimate)
            val key = choice?.first
            val account = choice?.second ?: activeAccount(model.provider)
            if (key != null && key.id.isNotEmpty() && config.activeKey(model.provider) != key.id) config.useKey(model.provider, key.id)
            val id = key?.id ?: config.activeKey(model.provider).orEmpty()
            describe(model, key, account, estimate, log, logWarning)
            val lease = ledger.lease(account, model, estimate)
            try {
                val reply = inner.chat(model, messages, tools, timeoutMs)
                config.keyAuth(model.provider, id, false)
                ledger.record(account, model, reply.usage ?: TokenUse((estimate - TokenBudget.ANSWER_TOKENS).coerceAtLeast(0), 0, 0))
                reply.rate?.let { ledger.headers(account, model, it) }
                router.served(model, key?.id.orEmpty())
                remember(ChoiceRecord(now(), model, key?.label, true, routes[model].orEmpty()))
                return reply
            } catch (e: CancellationException) {
                throw e
            } catch (e: LlmException) {
                if (e.keyRejected) config.keyAuth(model.provider, id, true)
                learnFrom(account, key?.id.orEmpty(), model, e)
                router.failed(model, e.brief)
                val words = e.message.orEmpty().replace(Regex("org_\\w+"), "org").take(600)
                refusals[model] = words
                remember(ChoiceRecord(now(), model, key?.label, false, words))
                throw e
            } finally {
                ledger.release(lease)
            }
        }
    }

    /** One line per call: the allowance, its room before the call, the score's parts and whether it stayed or moved. */
    private fun describe(model: ModelRef, key: KeyOption?, account: Account, estimate: Int, log: (String) -> Unit, warn: (String) -> Unit) {
        try {
            val room = ledger.room(account, model, estimate)
            val tm = catalogue.of(model)
            val move = router.movement(model, key?.id.orEmpty())
            val line = if (tm != null && key != null) {
                val duty = if (Duty.HEAVY in tm.duties) Duty.HEAVY else Duty.LIGHT
                val grade = config.grade(model, duty)
                val score = Score(grade, 0.0, room.headroom, if (room.headroom >= FreeRouter.DEMOTE_BELOW) 1.0 else maxOf(FreeRouter.FLOOR, room.headroom / FreeRouter.DEMOTE_BELOW), config.reliability(model))
                PickedModel(tm, key, account, room, score.copy(base = FreeRouter.baseOf(tm, grade))).line(move)
            } else "${model.provider.label} ${model.id} · ${key?.let { "key \"${it.label}\"" } ?: "no key"} · about $estimate tokens · not in the free-tier catalogue · $move"
            setRoute(model, line)
            log("call: $line")
        } catch (e: Exception) {
            warn("call line not written: ${e.message}")
        }
    }

    private fun remember(r: ChoiceRecord) { recent += r; while (recent.size > KEPT_CHOICES) recent.removeAt(0) }

    // ---- 25/6.1 picking: what could serve this request now

    /** The request's size: its own estimate, else counted from its messages and tools, else the router's default for a request not built yet. */
    private fun sizeOf(request: LlmRequest): Int = request.estimate
        ?: if (request.messages.isEmpty()) FreeRouter.DEFAULT_ESTIMATE else TokenBudget.estimate(ModelRef(Provider.entries.first(), ""), request.messages, request.tools)

    private fun usable(request: LlmRequest): Set<Provider> = request.providers?.let { it intersect config.providers } ?: config.providers

    /**
     * The models that could serve [request] now, best first, and why the others cannot. With [LlmRequest.order] they are the owner's list, in its order; otherwise the [FreeRouter]'s ranking for the
     * request's duty, size and tools, with [Preferences] and the owner's pins applied. The owner's allow and deny lists, the request's providers, the providers held for the day and, when [state]
     * is given, what the run has set aside are filtered out. Nothing is called.
     */
    fun plan(request: LlmRequest, state: RunState? = null, keepRejected: Boolean = false): Plan {
        val t = now()
        val excluded = ArrayList<Excluded>()
        val providers = usable(request)
        val deny = config.deny()
        val allow = config.allow()
        val avoid = request.prefer.avoid
        var models: List<ModelRef>
        if (request.order != null) {
            models = request.order.invoke().filter { it.provider in providers && config.providerHeldUntil(it.provider) <= t }
        } else {
            val ranking = router.rank(request.duty, sizeOf(request), request.needsTools, request.background, avoid.toSet())
            excluded += ranking.excluded
            models = ranking.candidates.map { it.ref }.filter { it.provider in providers }
            // the request's own preference goes before the owner's standing pins, both before the ranking
            val front = (request.prefer.first.filter { it in models } + config.pins().filter { it in models }).distinct()
            models = front + models.filter { it !in front }
            request.prefer.providerFirst?.let { p -> models = models.filter { it.provider == p } + models.filter { it.provider != p } }
        }
        fun dropIf(why: String, test: (ModelRef) -> Boolean) {
            val gone = models.filter(test)
            if (gone.isEmpty()) return
            for (ref in gone) catalogue.of(ref)?.let { excluded += Excluded(it, why) }
            models = models.filter { !test(it) }
        }
        dropIf("denied by the owner") { it in deny }
        if (allow != null) dropIf("not on the owner's list") { it !in allow }
        if (request.order != null) models = models.filter { it !in avoid }
        if (state != null && !keepRejected) {
            models = models.filter { it !in state.rejected && it.provider !in state.rejectedProviders }
        }
        return Plan(models, excluded)
    }

    /** Where the models of [request] that rest or are full only for a moment come back first: the model and how long to wait; within [MAX_WAIT_MS] only, and null when none does. */
    private fun soonBack(request: LlmRequest, skip: Set<Provider>): Pair<ModelRef, Long>? {
        val t = now()
        val providers = usable(request)
        if (request.order == null) {
            return router.rank(request.duty, sizeOf(request), request.needsTools, request.background).excluded
                .filter { it.waitable && it.model.provider in providers && it.model.provider !in skip && it.until - t in 1..MAX_WAIT_MS }
                .minByOrNull { it.until }?.let { it.model.ref to it.until - t }
        }
        return request.order.invoke().filter { it.provider in providers && it.provider !in skip }
            .filter { m -> config.activeKey(m.provider)?.let { id -> config.keys(m.provider).firstOrNull { it.id == id }?.restUntil?.let { it <= t } } ?: true }
            .map { it to config.modelRestUntil(it) - t }
            .filter { (_, w) -> w in 1..MAX_WAIT_MS }
            .minByOrNull { it.second }
    }

    /** Why [ref] cannot serve now, in the user's words, or null when it can (see [FreeRouter.whyNot]). */
    fun whyNot(ref: ModelRef, estimate: Int = FreeRouter.DEFAULT_ESTIMATE): String? = router.whyNot(ref, estimate)

    // ---- 25/6.2 running: failover, key rotation, rests, the one wait

    private fun keyLabelOf(p: Provider): String? = config.activeKey(p)?.let { id -> config.keys(p).firstOrNull { it.id == id }?.label }

    /** `Groq key "Work"`: which key a line in a chat is about. */
    private fun keyName(p: Provider) = keyLabelOf(p)?.let { "${p.label} key \"$it\"" } ?: "${p.label} (no key)"

    /**
     * A refused key or a used-up quota is held against the key; a model that is gone or slow is not (the key test says which models fail). The key is put aside until its limit lifts (the day's reset,
     * a minute for a rate limit, a day for a refused key), and when the provider has another key of another account that one is made the key in use. True when another key took over: the same
     * model is worth trying again at once. A limit per minute on a provider whose limits are per model is that model's, not the key's: the key keeps serving its other models.
     */
    private fun noteKeyFailed(p: Provider, e: LlmException, onEvent: (LlmEvent) -> Unit): Boolean {
        if (!(e.keyRejected || e.quota)) return false
        val t = now()
        if (e.perMinute && p.perModelLimit) {
            val failed = config.activeKey(p)?.let { id -> config.keys(p).firstOrNull { it.id == id } } ?: return false
            val next = config.rotateKey(p) ?: return false
            onEvent(LlmEvent.KeySwitched("${p.label} key \"${failed.label}\" hit a limit per minute on one model; using \"${next.label}\"."))
            return true
        }
        val failed = config.activeKey(p)?.let { id -> config.keys(p).firstOrNull { it.id == id } } ?: return false
        val kind = PingKind.of(e)
        config.keyHealthTyped?.invoke(p, failed.id, false, e.brief, kind) ?: config.keyHealth(p, failed.id, false, e.brief)
        val dayResets = e.daily?.resetAt?.takeIf { it > t }
        val until = when {
            dayResets != null -> dayResets
            e.keyRejected -> t + KEY_REFUSED_REST_MS
            else -> t + KEY_LIMIT_REST_MS
        }
        config.restKey(p, failed.id, until)
        // keys of one account share its allowance: a used-up limit rests all of them, a refused key only itself
        if (e.quota) config.keys(p).filter { it.id != failed.id && it.group == failed.group }.forEach { config.restKey(p, it.id, until) }
        val next = config.rotateKey(p) ?: return false
        onEvent(LlmEvent.KeySwitched("${p.label} key \"${failed.label}\" is out of limit for now; using \"${next.label}\"."))
        return true
    }

    /** The provider's free limit is used up (a day's, not a minute's): every model of it is held until the wait it named, or [QUOTA_PAUSE_MS]. */
    private fun holdIfDaily(p: Provider, e: LlmException, onEvent: (LlmEvent) -> Unit): Boolean {
        if (!(e.quota && p.holdsOnDailyQuota && !e.perMinute)) return false
        val until = now() + (e.retryAfterMs ?: QUOTA_PAUSE_MS)
        config.holdProvider(p, until)
        onEvent(LlmEvent.ProviderHeld(p, until))
        return true
    }

    private fun exhausted(request: LlmRequest, state: RunState, held: Provider? = null): LlmExhausted {
        val plan = plan(request)
        val t = now()
        val soon = listOfNotNull((plan.excluded.map { it.until }.filter { it > t }.minOrNull())?.let { it - t }, state.retryAfterMs).minOrNull()
        return LlmExhausted(state.failures.toList(), plan.why(), soon, held)
    }

    /**
     * Runs [block] with the best model for [request] and, when a call in it fails, moves on as [policy] says: the same model on the provider's next key, else the next model, until every option is
     * exhausted and [LlmExhausted] is thrown. The block is the whole job (a skill run of several rounds at one model); anything it throws that is not an [LlmException] ends the run unchanged.
     * [state] carries what the run has set aside, so a caller that decides again in between (see [RunPolicy.reroute]) keeps it. [onEvent] hears each failure, key switch, hold, wait and move.
     */
    suspend fun <T> run(request: LlmRequest, state: RunState = RunState(), policy: RunPolicy = RunPolicy.FAILOVER, onEvent: (LlmEvent) -> Unit = {}, block: suspend (Choice) -> T): T {
        if (policy.plain) return walkModels(request, state, policy, onEvent, block)
        var model = request.start ?: plan(request, state).models.firstOrNull() ?: throw exhausted(request, state)
        while (true) {
            try {
                val r = block(Choice(model, keyLabelOf(model.provider)))
                if (policy.noteWorked) noteWorked(model.provider)
                return r
            } catch (e: CancellationException) {
                throw e
            } catch (e: LlmException) {
                val line = "${keyName(model.provider)} · ${model.id}: ${e.brief}"
                state.failures += line
                e.retryAfterMs?.let { w -> state.retryAfterMs = minOf(state.retryAfterMs ?: w, w) }
                val switched = noteKeyFailed(model.provider, e, onEvent)
                onEvent(LlmEvent.Failed(model, e, line))
                // another account of the same provider takes over: the same model, at once, with its own limits; each switch puts a key aside, so this ends after the last key
                // (bounded: two accounts that both refuse a limit per minute would otherwise hand the same model back and forth for ever)
                if (switched && policy.sameModelOnKeySwitch && ++state.keySwitches <= MAX_KEY_SWITCHES) continue
                if (++state.tries > policy.maxTries) throw exhausted(request, state)
                // a day's limit holds the whole provider: the caller decides again, or the next model is planned without it
                if (policy.holdProvider && holdIfDaily(model.provider, e, onEvent)) {
                    if (policy.reroute) throw exhausted(request, state, held = model.provider)
                    model = plan(request, state, keepRejected = true).models.firstOrNull() ?: throw exhausted(request, state, held = model.provider)
                    continue
                }
                // another model may answer: one that is gone, busy or that refused this request says nothing about the next; a rejected key condemns every model it opens
                state.rejected += model
                // a refused key, a request too big for the plan, or a used-up free limit hits every model of that provider the same way: skip the rest of it for this request; a limit per minute
                // on a provider whose limits are per model is that model's alone
                if (policy.skipCondemnedProviders && (e.keyRejected || e.tooLarge || (e.quota && e.daily == null && !model.provider.holdsOnDailyQuota && !(e.perMinute && model.provider.perModelLimit)))) state.rejectedProviders += model.provider
                var next = plan(request, state).models.firstOrNull()
                // nothing free now, but a model is back within seconds: wait once for it rather than fail
                if (next == null && policy.waitOnce && !state.waited) soonBack(request, state.rejectedProviders)?.let { (m, wait) ->
                    state.waited = true
                    onEvent(LlmEvent.Waiting(m, wait))
                    config.sleep(wait)
                    state.rejected -= m
                    next = m
                }
                val chosen = next ?: throw exhausted(request, state)
                onEvent(LlmEvent.Trying(chosen))
                model = chosen
            }
        }
    }

    /** The plain walk of [RunPolicy.walk]: the models in order, a refused key put aside, no second try, no wait; the first that works is the result. */
    private suspend fun <T> walkModels(request: LlmRequest, state: RunState, policy: RunPolicy, onEvent: (LlmEvent) -> Unit, block: suspend (Choice) -> T): T {
        val order = plan(request, state).models.let { l -> policy.limit?.let { l.take(it) } ?: l }
        for (model in order) {
            try {
                val r = block(Choice(model, keyLabelOf(model.provider)))
                if (policy.noteWorked) noteWorked(model.provider)
                return r
            } catch (e: CancellationException) {
                throw e
            } catch (e: LlmException) {
                val line = "${keyName(model.provider)} · ${model.id}: ${e.brief}"
                state.failures += line
                e.retryAfterMs?.let { w -> state.retryAfterMs = minOf(state.retryAfterMs ?: w, w) }
                onEvent(LlmEvent.Failed(model, e, line))
                noteKeyFailed(model.provider, e, onEvent)
                if (policy.holdProvider) holdIfDaily(model.provider, e, onEvent)
            }
        }
        throw exhausted(request, state)
    }

    /** [run] with the plain walk over the best [limit] models: for work that does one thing per model and moves on ([RunPolicy.walk]). */
    suspend fun <T> walk(request: LlmRequest, limit: Int? = null, holdProvider: Boolean = false, noteWorked: Boolean = true, onEvent: (LlmEvent) -> Unit = {}, block: suspend (Choice) -> T): T =
        run(request, RunState(), RunPolicy.walk(limit, holdProvider, noteWorked), onEvent, block)

    /**
     * For a caller that makes its own calls and goes through the models itself ([plan]): a call to [model] failed with [e]. A refused key or used-up quota puts the key aside and makes the
     * provider's next key (of another account) the one in use; true when one took over. [onEvent] hears the switch.
     */
    fun noteFailure(model: ModelRef, e: LlmException, onEvent: (LlmEvent) -> Unit = {}): Boolean = noteKeyFailed(model.provider, e, onEvent)

    /** A call to [model] answered: its key is healthy ([FreeLlmConfig.keyHealth]). */
    fun noteSuccess(model: ModelRef) = noteWorked(model.provider)

    private fun noteWorked(p: Provider) {
        config.activeKey(p)?.let { config.keyHealth(p, it, true, "answered a request") }
    }

    /**
     * 25/6.1: one request, one answer. The request's messages go to the best model (made to fit it, [FitRequest]: tool results of earlier rounds shortened when the room is small); when the call
     * fails the next model or key is tried ([run]'s failover); the answer says which model gave it. Throws [LlmExhausted] when nothing can serve, never a provider's own error.
     */
    suspend fun chat(request: LlmRequest, policy: RunPolicy = RunPolicy.FAILOVER, onEvent: (LlmEvent) -> Unit = {}): LlmAnswer {
        val client = chatClient ?: error("FreeLlm has no client: pass one to the constructor to use chat()")
        return run(request, RunState(), policy, onEvent) { choice ->
            val fitted = FitRequest.fit(choice.model, request.messages, request.tools, tokenLimit(choice.model))
            val messages = fitted.messages
            val reply = client.chat(choice.model, messages, request.tools, request.timeoutMs)
            LlmAnswer(reply, choice.model, choice.keyLabel, emptyList())
        }
    }

    // ---- 25/6.5 what the screens read

    /** The provider's free limit holds all its models until this time (0: it does not). */
    fun heldUntil(p: Provider): Long = config.providerHeldUntil(p).takeIf { it > now() } ?: 0L

    /**
     * Usage and limits per allowance (every catalogue model on every account that has a key), the keys with their rests, the providers held, the accounts that share a key, and the last calls
     * this process made. Reads only; nothing is called.
     */
    fun status(): LlmStatus {
        val t = now()
        val rows = ArrayList<AllowanceStatus>()
        val shared = ArrayList<String>()
        val keysOut = ArrayList<KeyStatus>()
        val held = LinkedHashMap<Provider, Long>()
        for (p in Provider.entries) {
            config.providerHeldUntil(p).takeIf { it > t }?.let { held[p] = it }
            val keys = config.keys(p)
            if (keys.isEmpty()) continue
            val active = config.activeKey(p)
            keys.forEach { keysOut += KeyStatus(p, it.id, it.label, it.group, it.restUntil, it.id == active) }
            for ((group, ks) in keys.groupBy { it.group }) {
                if (ks.size > 1) shared += "${p.label} keys ${ks.joinToString(", ") { "\"${it.label}\"" }} are one account: they share one allowance, so the second adds no room."
                val account = Account(p, group)
                for (tm in catalogue.of(p)) {
                    val room = ledger.room(account, tm.ref, 0)
                    val duty = if (Duty.HEAVY in tm.duties) Duty.HEAVY else Duty.LIGHT
                    rows += AllowanceStatus(tm, account, ks.map { it.label }, (room.headroom * 100).toInt(), ledger.left(account, tm.ref), config.modelRestUntil(tm.ref).takeIf { it > t }, config.grade(tm.ref, duty), refusals[tm.ref])
                }
            }
        }
        return LlmStatus(rows, keysOut, held, shared, recent.toList())
    }

    // ---- 25/6.7 clients for the key test (a key that is not the one in use)

    /** A client for [p] on [secret] only: what the key test uses to call a model with the key under test. In tests the client given to the constructor stands in. */
    fun clientFor(p: Provider, secret: String): ChatClient =
        fake ?: connection?.let { c -> OpenAiCompatClient(c.http, c.appTitle) { if (it == p) secret else null } } ?: error("FreeLlm has no connection")

    /** The model ids [p] says it serves to [secret], or null when a fake client stands in (nothing to list). */
    suspend fun listModels(p: Provider, secret: String): Result<List<String>>? =
        if (fake != null || connection == null) null else OpenAiCompatClient(connection.http, connection.appTitle) { if (it == p) secret else null }.listModels(p)

    companion object {
        /** How many calls [status] remembers. */
        const val KEPT_CHOICES = 50
        /** A free limit used up with no named wait holds the provider this long. */
        const val QUOTA_PAUSE_MS = 30 * 60_000L
        /** A key whose limit is used up rests this long when the provider named no day's reset; a refused key a day. */
        const val KEY_LIMIT_REST_MS = 60_000L
        const val KEY_REFUSED_REST_MS = 24 * 3_600_000L
        /** The most times one request hands a model to the provider's next key. */
        const val MAX_KEY_SWITCHES = 10
        /** The most failures one request puts up with before it gives up. */
        const val MAX_TRIES = 8
        /** How long the failover waits for a model that is back soon; longer is not worth a person's wait. */
        const val MAX_WAIT_MS = 10_000L
    }
}
