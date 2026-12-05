package dev.freellm

/**
 * The places a text model can come from, as data. All speak the OpenAI-style chat-completions API with tool calling, so one client serves them ([OpenAiCompatClient]); **a new
 * OpenAI-compatible provider is one entry here** (25/6.6): its [label], [baseUrl], its [snapshotId] in FreeLLMAPI's catalogue (`platform` in the snapshot; Google AI Studio is `google`) and
 * how it counts and reports its free limits. Nothing else in the library or in an app names a provider; the app adds a key for it.
 * - [optional]: an app can work without a key for it (a spare, not a need).
 * - [perModelLimit]: each model has its own free allowance (Gemini, Groq); false when one allowance is shared by every model (OpenRouter's free models, NVIDIA's free API).
 * - [rateHeaders]: its answers carry `x-ratelimit-*` headers worth reading; [bodyNamesLimit]: a 429 or 413 says which window and what limit; [cachedFree]: tokens served from its prompt
 *   cache do not count against the token limits; [orgInErrors]: a refusal names the organisation, which groups keys; [day]: where its day starts.
 * - [requestBudget]: what one request may come to, in tokens, until the ledger has learned better (null: no limit worth keeping to).
 * - [sharedFreeAllowance]: the model ids that draw on one small daily allowance of the whole account (see [ModelRef.isFreeLimited]).
 * - [holdsOnDailyQuota]: a refusal for the day's quota with no per-minute wait holds the whole provider (Gemini's free tier) until the wait it named, or [FreeLlm.QUOTA_PAUSE_MS].
 */
enum class Provider(
    val label: String,
    val baseUrl: String,
    val snapshotId: String,
    val optional: Boolean = false,
    val perModelLimit: Boolean = true,
    val authHeader: String = "Authorization: Bearer",
    val rateHeaders: Boolean = false,
    val bodyNamesLimit: Boolean = true,
    val cachedFree: Boolean = false,
    val orgInErrors: Boolean = false,
    val day: DayBoundary = DayBoundary.UTC,
    val requestBudget: Int? = null,
    val holdsOnDailyQuota: Boolean = false,
    /** Which of its model ids draw on one small daily allowance of the whole account (OpenRouter's `:free` models): a refusal for the day holds all of them, not one. */
    val sharedFreeAllowance: ((String) -> Boolean)? = null,
) {
    GEMINI("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "google", day = DayBoundary.PACIFIC, holdsOnDailyQuota = true),
    GROQ("Groq", "https://api.groq.com/openai/v1", "groq", optional = true, rateHeaders = true, cachedFree = true, orgInErrors = true, requestBudget = TokenBudget.GROQ_LIMIT),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "openrouter", optional = true, perModelLimit = false, requestBudget = TokenBudget.OPEN_LIMIT,
        sharedFreeAllowance = { it.endsWith(":free") || it == "openrouter/free" }),
    /** NVIDIA's hosted NIM catalogue (build.nvidia.com): free for development, about 40 requests a minute and no published daily cap. */
    NVIDIA("NVIDIA", "https://integrate.api.nvidia.com/v1", "nvidia", optional = true, perModelLimit = false, bodyNamesLimit = false, requestBudget = TokenBudget.OPEN_LIMIT);

    /** Its free models share one small daily allowance of the account (see [sharedFreeAllowance]). */
    val sharesFreeAllowance: Boolean get() = sharedFreeAllowance != null
}

/** One model on one provider. The id is passed to the provider unchanged. */
data class ModelRef(val provider: Provider, val id: String) {
    /** The model draws on a small daily allowance of its whole account (OpenRouter's free models: 50 a day without credit, 1000 with $10): see [Provider.sharedFreeAllowance]. */
    val isFreeLimited: Boolean get() = provider.sharedFreeAllowance?.invoke(id) == true

    /** For storing in preferences. */
    fun encode() = "${provider.name}|$id"

    override fun toString() = "${provider.label} $id"

    companion object {
        fun decode(s: String?): ModelRef? {
            val p = s?.substringBefore('|')?.let { name -> Provider.entries.firstOrNull { it.name == name } } ?: return null
            val id = s.substringAfter('|', "").takeIf { it.isNotBlank() } ?: return null
            return ModelRef(p, id)
        }
    }
}

/** What a limit counts. Any of them may be unknown (null): an unknown limit never blocks, and is learned from the provider's refusals, only ever tighter. */
data class Limits(val rpm: Int? = null, val rpd: Int? = null, val tpm: Int? = null, val itpm: Int? = null, val tpd: Int? = null) {
    val isEmpty get() = rpm == null && rpd == null && tpm == null && itpm == null && tpd == null

    /** The tighter of each pair: a limit known on one side only is kept. Learning never raises a limit. */
    fun tightenedBy(o: Limits) = Limits(low(rpm, o.rpm), low(rpd, o.rpd), low(tpm, o.tpm), low(itpm, o.itpm), low(tpd, o.tpd))

    /** Each limit [o] states replaces this one (an override: the app knows better); the ones it leaves null stay. */
    fun overriddenBy(o: Limits) = Limits(o.rpm ?: rpm, o.rpd ?: rpd, o.tpm ?: tpm, o.itpm ?: itpm, o.tpd ?: tpd)

    fun with(w: Window, n: Int?) = when (w) {
        Window.RPM -> copy(rpm = n); Window.RPD -> copy(rpd = n); Window.TPM -> copy(tpm = n); Window.ITPM -> copy(itpm = n); Window.TPD -> copy(tpd = n)
    }

    fun of(w: Window): Int? = when (w) { Window.RPM -> rpm; Window.RPD -> rpd; Window.TPM -> tpm; Window.ITPM -> itpm; Window.TPD -> tpd }

    private fun low(a: Int?, b: Int?) = if (a == null) b else if (b == null) a else minOf(a, b)
}

/** The five things a free tier limits: requests, tokens and input tokens a minute; requests and tokens a day. */
enum class Window(val label: String, val daily: Boolean) {
    RPM("requests per minute", false), RPD("requests per day", true), TPM("tokens per minute", false), ITPM("input tokens per minute", false), TPD("tokens per day", true),
}

/** Where a provider's day starts, as an offset from UTC (a fixed one: the winter offset for Pacific; the error is an hour for part of the year). */
enum class DayBoundary(val offsetMs: Long, val label: String) {
    UTC(0L, "UTC midnight"), PACIFIC(-8 * 3_600_000L, "midnight Pacific");

    fun dayOf(now: Long) = (now + offsetMs).floorDiv(DAY_MS)
    fun nextStart(now: Long) = (dayOf(now) + 1) * DAY_MS - offsetMs

    companion object { const val DAY_MS = 86_400_000L }
}

/** The catalogue's tier of a model (FreeLLMAPI's `sizeLabel`: Frontier, Large, Medium, Small); the first thing that orders models of one grade. */
enum class TierClass(val bonus: Double) { FRONTIER(0.75), LARGE(0.5), MEDIUM(0.25), SMALL(0.0) }

/** What an app's own evaluation says of a model for a duty. UNTESTED is the default. The app decides when a grade is stale (and says UNTESTED then). */
enum class Grade { PASS, WEAK, UNTESTED }

/** The kinds of work a model may be picked for: [HEAVY] is the work that needs a strong model, [LIGHT] the small jobs a small model does. */
enum class Duty { HEAVY, LIGHT }

/** How a provider counts its free limits. */
enum class Counting { PER_MODEL, PER_ACCOUNT }

/**
 * A provider as data, beside the [Provider] enum. [rateHeaders]: its answers carry `x-ratelimit-*` headers worth reading; [bodyNamesLimit]: a 429 or 413 says which window and what
 * limit; [cachedFree]: tokens served from its prompt cache do not count against the token limits; [orgInErrors]: a refusal names the organisation, which groups keys.
 */
data class ProviderSpec(
    val provider: Provider,
    val baseUrl: String,
    val authHeader: String,
    val counting: Counting,
    val rateHeaders: Boolean,
    val bodyNamesLimit: Boolean,
    val cachedFree: Boolean,
    val orgInErrors: Boolean,
    val day: DayBoundary,
)

object ProviderSpecs {
    /** One spec per provider, read from the [Provider] entry itself (25/6.6): a new provider needs no second table. */
    val all: List<ProviderSpec> = Provider.entries.map {
        ProviderSpec(it, it.baseUrl, it.authHeader, if (it.perModelLimit) Counting.PER_MODEL else Counting.PER_ACCOUNT, it.rateHeaders, it.bodyNamesLimit, it.cachedFree, it.orgInErrors, it.day)
    }

    fun of(p: Provider): ProviderSpec = all.first { it.provider == p }
}
