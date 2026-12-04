package dev.freellm

/**
 * 25/6.1: what a caller needs from a model, never which one. [FreeLlm] picks the provider, model and key.
 *
 * - **What the work needs:** a [duty] ([Duty.HEAVY] a strong model, [Duty.LIGHT] a small job), [needsTools] (default: the request offers [tools]), a size ([estimate] in tokens, default: counted
 *   from [messages] and [tools]; a model whose context or room is smaller is not picked) and [background] (work the person did not ask for leaves part of each day's allowance for what they do).
 * - **What the caller prefers** ([prefer]): models to try first, a provider to put first, models to avoid; or **the owner's own list** ([order]): exactly these models in this order, read again
 *   after every failure, and not ranked. [providers] narrows the request to some providers (the owner's switches); [start] is the model to try first (a pick the caller already made).
 * - **What it sends:** [messages], [tools] and [timeoutMs]; used by [FreeLlm.chat]. [FreeLlm.run] takes the work as a function and ignores them.
 */
data class LlmRequest(
    val messages: List<ChatMessage> = emptyList(),
    val tools: List<ToolDef> = emptyList(),
    val duty: Duty = Duty.HEAVY,
    val needsTools: Boolean = tools.isNotEmpty(),
    val estimate: Int? = null,
    val background: Boolean = false,
    val timeoutMs: Long = DEFAULT_CHAT_TIMEOUT_MS,
    val prefer: Preferences = Preferences(),
    val order: (() -> List<ModelRef>)? = null,
    val providers: Set<Provider>? = null,
    val start: ModelRef? = null,
)

/**
 * 25/6.1: preferences, not commands. [first] are tried before the ranking, in this order, when they can serve ("this model if it can"); [providerFirst] moves that provider's models to the front
 * (stable: "Gemini first"); [avoid] are not used for this request. The owner's standing choices are in [FreeLlmConfig] (`allow`, `deny`, `pins`).
 */
data class Preferences(val first: List<ModelRef> = emptyList(), val providerFirst: Provider? = null, val avoid: Set<ModelRef> = emptySet())

/** What [FreeLlm.chat] returns: the [reply], which [model] answered on which key ([keyLabel]), and every [attempts] made before (the failures, in order). */
data class LlmAnswer(val reply: ChatReply, val model: ModelRef, val keyLabel: String?, val attempts: List<String>) {
    val text: String? get() = reply.text
    val toolCalls: List<ToolCall> get() = reply.toolCalls
}

/**
 * 25/6.4: the one error a caller of [FreeLlm.run], [FreeLlm.walk] or [FreeLlm.chat] gets, and only when every option is exhausted. [failures] is one line per attempt ("Groq key "A" · model: why"),
 * [why] one line per model that could not even be tried ("no Groq key", "resting until 20:14"), [retryAfterMs] how long until something may serve again (null: no telling) and [held] the provider whose
 * daily limit stopped the run when [RunPolicy.reroute] asked to decide again (see there). It never carries a secret.
 */
class LlmExhausted(val failures: List<String>, val why: List<String>, val retryAfterMs: Long?, val held: Provider? = null) : Exception(summarize(failures, why, retryAfterMs)) {
    companion object {
        internal fun summarize(failures: List<String>, why: List<String>, retryAfterMs: Long?): String {
            val wait = retryAfterMs?.takeIf { it > 0 }?.let { " Something may serve again in about ${(it + 999) / 1000} s." } ?: ""
            val parts = (failures + why.take(6)).joinToString("; ")
            return if (parts.isEmpty()) "No model can serve this request.$wait" else "No model answered (${failures.size} tried, ${why.size} not available): $parts.$wait"
        }
    }
}

/** What a run tells its caller as it goes (the app words it: a trace line, a note in the chat, a log line). */
sealed interface LlmEvent {
    /** A call to [model] failed; [line] is `Groq key "A" · model: why`. */
    data class Failed(val model: ModelRef, val error: LlmException, val line: String) : LlmEvent
    /** The provider's next key took over: [note] says which. The same model is tried again at once. */
    data class KeySwitched(val note: String) : LlmEvent
    /** The provider's free limit is used up until [until]: every model of it is held. */
    data class ProviderHeld(val provider: Provider, val until: Long) : LlmEvent
    /** Nothing is free now but [model] is back in [ms]: the run waits once. */
    data class Waiting(val model: ModelRef, val ms: Long) : LlmEvent
    /** The run moves on to [model]. */
    data class Trying(val model: ModelRef) : LlmEvent
}

/** What one run remembers across its attempts (and across a caller's re-decisions): tries, the models and providers set aside, the failures, whether it has waited. */
class RunState {
    var tries = 0
    var keySwitches = 0
    val rejected = mutableSetOf<ModelRef>()
    val rejectedProviders = mutableSetOf<Provider>()
    val failures = mutableListOf<String>()
    var waited = false
    /** The shortest wait a provider named in a refusal during the run. */
    var retryAfterMs: Long? = null
}

/**
 * How [FreeLlm.run] fails over. [FAILOVER] (the default) is the app's whole ladder: a refused key puts itself aside and the provider's next key takes over (the same model, at once); then up to
 * [maxTries] failures, each moving to the next model; a provider that a refusal condemns (key refused, request too large, daily limit) is skipped for the rest of the request; one wait of up to
 * [FreeLlm.MAX_WAIT_MS] for a model that is back in seconds. [walk] is the plain version: try the models in order, putting a refused key aside, and nothing else. [reroute]: after a provider is
 * held for the day, stop with [LlmExhausted] (`held` set) so the caller decides again (its router may hand the work elsewhere) instead of the library choosing the next model.
 */
data class RunPolicy(
    val sameModelOnKeySwitch: Boolean = true,
    val holdProvider: Boolean = true,
    val skipCondemnedProviders: Boolean = true,
    val waitOnce: Boolean = true,
    val maxTries: Int = FreeLlm.MAX_TRIES,
    /** Try at most this many models (null: all). */
    val limit: Int? = null,
    /** Tell the key's health that it answered after a success. */
    val noteWorked: Boolean = true,
    val reroute: Boolean = false,
    /** The plain walk ([walk]): the models in order, nothing else. */
    val plain: Boolean = false,
) {
    companion object {
        val FAILOVER = RunPolicy()
        fun walk(limit: Int? = null, holdProvider: Boolean = false, noteWorked: Boolean = true) =
            RunPolicy(sameModelOnKeySwitch = false, holdProvider = holdProvider, skipCondemnedProviders = false, waitOnce = false, maxTries = Int.MAX_VALUE, limit = limit, noteWorked = noteWorked, plain = true)
    }
}

/** What [FreeLlm.run] hands to the work: the [model] to use and the key it will go on ([keyLabel], null when none is known). */
data class Choice(val model: ModelRef, val keyLabel: String?)

/** The models a request could use now, best first, and one entry for each that could not, with its reason (25/6.5). */
data class Plan(val models: List<ModelRef>, val excluded: List<Excluded>) {
    fun why(): List<String> = excluded.map { it.line }
}

// ---- observability (25/6.5)

/** One allowance (an account and a model) as the "Free tiers" screen shows it. [keys] are the labels of the keys of this account: more than one means they share the allowance. */
data class AllowanceStatus(
    val model: TierModel,
    val account: Account,
    val keys: List<String>,
    val roomPercent: Int,
    val left: List<UsageLedger.WindowLeft>,
    val restingUntil: Long?,
    val grade: Grade,
    /** The provider's own words of the last refusal this process saw for the model (without the organisation id), or null. */
    val lastRefusal: String?,
) {
    val provider get() = model.provider
}

/** One key as the accounts screen shows it. */
data class KeyStatus(val provider: Provider, val id: String, val label: String, val group: String, val restUntil: Long, val active: Boolean)

/** One call that went out: when, to which model on which key, whether it answered, and the router's line (or the refusal's words). */
data class ChoiceRecord(val at: Long, val model: ModelRef, val keyLabel: String?, val ok: Boolean, val note: String)

/** Everything [FreeLlm.status] knows: usage and limits per allowance, the keys with their rests, the providers held, the accounts that share a key, and the last calls. */
data class LlmStatus(
    val allowances: List<AllowanceStatus>,
    val keys: List<KeyStatus>,
    val held: Map<Provider, Long>,
    val sharedAccounts: List<String>,
    val recent: List<ChoiceRecord>,
)
