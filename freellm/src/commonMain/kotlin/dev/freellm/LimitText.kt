package dev.freellm

/** a limit a provider stated: [limit] of [window]. */
data class LearnedLimit(val window: Window, val limit: Int)

/**
 * what Groq's `x-ratelimit-*` headers say after a call: the limits (requests a day, tokens a minute), what is left of each and when each lifts. They are the truth for Groq and
 * override the local count ([UsageLedger.headers]). Absent values are null.
 */
data class RateHeaders(
    val limitRequests: Int? = null, val limitTokens: Int? = null,
    val remainingRequests: Int? = null, val remainingTokens: Int? = null,
    val resetRequestsMs: Long? = null, val resetTokensMs: Long? = null,
) {
    val any get() = limitRequests != null || limitTokens != null || remainingRequests != null || remainingTokens != null

    companion object {
        /** Reads [header] (a lookup by lower-case name) for the headers Groq sends; null when the answer carries none. */
        fun read(header: (String) -> String?): RateHeaders? {
            fun n(k: String) = header(k)?.trim()?.toDoubleOrNull()?.toInt()
            fun t(k: String) = header(k)?.trim()?.takeIf { it.isNotEmpty() }?.let { v -> v.toDoubleOrNull()?.let { (it * 1000).toLong() } ?: OpenAiCompatClient.retryAfterOf("try again in $v") }
            return RateHeaders(
                n("x-ratelimit-limit-requests"), n("x-ratelimit-limit-tokens"), n("x-ratelimit-remaining-requests"), n("x-ratelimit-remaining-tokens"),
                t("x-ratelimit-reset-requests"), t("x-ratelimit-reset-tokens"),
            ).takeIf { it.any }
        }
    }
}

/** + the window and limit a refusal's words name, for each provider's way of saying it. */
object LimitText {
    private val GROQ = Regex("(input tokens per minute|tokens per minute|tokens per day|requests per minute|requests per day)\\s*\\((\\w+)\\)\\s*:\\s*Limit\\s+(\\d+)", RegexOption.IGNORE_CASE)
    private val GEMINI = Regex("Quota exceeded for metric:\\s*\\S*?(generate_content[\\w_]*|[\\w_]*requests[\\w_]*|[\\w_]*token[\\w_]*)\\S*?,\\s*limit:\\s*(\\d+)", RegexOption.IGNORE_CASE)
    private val GEMINI_PER = Regex("PerDay|PerMinute|per day|per minute", RegexOption.IGNORE_CASE)

    /**
     * The limits [message] states (a 429 or 413 body's words), as windows. Groq: "on input tokens per minute (ITPM): Limit 7000". Gemini: "Quota exceeded for metric: …free_tier_requests,
     * limit: 20" with the period in the quota's id ("…PerDay…") when it names one; a limit whose period is not named is not learned (a guess would tighten the wrong window).
     * OpenRouter's day cap comes from [daily] (`X-RateLimit-Limit` of its refusal).
     */
    fun parse(provider: Provider, message: String, daily: DailyLimit? = null): List<LearnedLimit> {
        val out = ArrayList<LearnedLimit>()
        // each provider's own words: Groq's "(TPM): Limit N" is only read from Groq (another provider's body that borrows the words is not about Groq's limits)
        if (provider == Provider.GROQ) for (m in GROQ.findAll(message)) {
            val limit = m.groupValues[3].toIntOrNull() ?: continue
            val w = when (m.groupValues[1].lowercase()) {
                "input tokens per minute" -> Window.ITPM; "tokens per minute" -> Window.TPM; "tokens per day" -> Window.TPD; "requests per minute" -> Window.RPM; else -> Window.RPD
            }
            out += LearnedLimit(w, limit)
        }
        if (out.isEmpty() && provider == Provider.GEMINI) GEMINI.find(message)?.let { m ->
            val metric = m.groupValues[1].lowercase()
            val limit = m.groupValues[2].toIntOrNull() ?: return@let
            val per = GEMINI_PER.find(message)?.value?.lowercase()
            val tokens = "token" in metric
            val w = when {
                per == null -> null
                per.contains("day") -> if (tokens) Window.TPD else Window.RPD
                else -> if (tokens) (if ("input" in metric) Window.ITPM else Window.TPM) else Window.RPM
            }
            if (w != null) out += LearnedLimit(w, limit)
        }
        if (provider == Provider.OPENROUTER && daily != null && daily.cap > 0) out += LearnedLimit(Window.RPD, daily.cap)
        return out
    }

    /** The organisation a Groq refusal names ("in organization `org_01abc`"), hashed so the id itself is never kept or shown; null when it names none. */
    fun orgHash(message: String): String? =
        Regex("org_[A-Za-z0-9]+").find(message)?.value?.let { Fnv.hash(it) }
}
