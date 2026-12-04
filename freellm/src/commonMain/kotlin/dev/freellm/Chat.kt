package dev.freellm

import kotlinx.serialization.json.JsonObject

sealed interface ChatMessage {
    data class System(val text: String) : ChatMessage
    data class User(val text: String) : ChatMessage
    data class Assistant(val text: String?, val toolCalls: List<ToolCall> = emptyList()) : ChatMessage
    data class ToolResult(val callId: String, val name: String, val text: String) : ChatMessage
}

/**
 * [extra] is whatever the provider attached to the call under `extra_content` and wants back unchanged on the next request. Gemini 3 and 4 put a
 * `thought_signature` there, and answer 400 ("Function call is missing a thought_signature") if a later request returns the call without it.
 */
data class ToolCall(val id: String, val name: String, val arguments: JsonObject, val extra: JsonObject? = null)

/** [parameters] null: the function takes no arguments (Gemini's compatibility layer rejects an empty object schema). */
data class ToolDef(val name: String, val description: String, val parameters: JsonObject? = null)

/** What the provider counted for one request, in its own tokens (the `usage` of its answer): the exact size of the prompt and of the reply. */
data class TokenUse(val prompt: Int, val completion: Int, val total: Int, /** Prompt tokens the provider served from its cache (`prompt_tokens_details.cached_tokens`); Groq leaves these out of its limits. */ val cached: Int = 0)

data class ChatReply(
    val text: String?, val toolCalls: List<ToolCall>, val usage: TokenUse? = null,
    /** The rate-limit headers of the answer (Groq's `x-ratelimit-*`), when it sent any. */
    val rate: RateHeaders? = null,
)

/**
 * OpenRouter's refusal when a free account has used its free-model requests for the day ("free-models-per-day"): the limit is for the whole account, not one model. [resetAt] is when it
 * lifts (epoch milliseconds, 0 when unknown) and [cap] the number of requests a day it allows (50 without credit, 1000 after $10; 0 when unknown).
 */
data class DailyLimit(val resetAt: Long, val cap: Int)

/**
 * The provider answered with an error. [quota]: the free tier or rate limit is used up (HTTP 429). [modelRejected]: this model id is unknown, gone, or
 * not offered to this key. [keyRejected]: the key itself was refused (wrong, revoked, expired): every model of that provider fails the same way.
 * [brief] is the same fact in a few plain words, for the chat and the key cards; [message] keeps the provider's own text.
 */
class LlmException(
    message: String,
    val status: Int = 0,
    val quota: Boolean = false,
    val modelRejected: Boolean = false,
    /** The model did not answer (a timeout, or a 5xx such as "high demand"): another model may. */
    val unavailable: Boolean = false,
    val keyRejected: Boolean = false,
    /** The request is bigger than this model takes on this plan (HTTP 413, or a context or per-minute token limit): another model, not a wait, is the answer. */
    val tooLarge: Boolean = false,
    /** Set with [quota] when the day's free requests are used up for the whole account: every free model of the provider fails until it lifts. */
    val daily: DailyLimit? = null,
    brief: String? = null,
    /** How long the provider said to wait ("try again in 31.5s", a Retry-After header); null when it did not say. */
    val retryAfterMs: Long? = null,
    /** The windows and limits the provider's words named (a 429 or 413 body), and the organisation they were about as a hash. */
    val limits: List<LearnedLimit> = emptyList(),
    val org: String? = null,
    /** The rate-limit headers of the refusal. */
    val rate: RateHeaders? = null,
) : Exception(message) {
    /** A limit per minute (the wait the provider named is short): only this model, on this account, waits that long. */
    val perMinute: Boolean get() = quota && daily == null && retryAfterMs != null && retryAfterMs <= PER_MINUTE_MAX_MS

    companion object {
        /** A named wait up to this long is a limit per minute (or per few minutes); a longer one is a day's limit. */
        const val PER_MINUTE_MAX_MS = 120_000L
    }

    val brief: String = brief ?: when {
        daily != null -> "the free requests for today are used up (HTTP 429)"
        tooLarge -> "the request is bigger than this model takes on this plan" + (if (status > 0) " (HTTP $status)" else "")
        keyRejected -> "the key was rejected" + (if (status > 0) " (HTTP $status)" else "")
        quota -> "out of quota or rate-limited (HTTP 429)"
        modelRejected -> "this model is not available to this key" + (if (status > 0) " (HTTP $status)" else "")
        unavailable -> if (status > 0) "the provider is overloaded or down (HTTP $status)" else message.take(140)
        else -> message.take(140)
    }
}

/** How long a model gets to answer a request before the app gives up on it. A short call (classifying a request) asks for less. */
const val DEFAULT_CHAT_TIMEOUT_MS = 120_000L

interface ChatClient {
    suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long = DEFAULT_CHAT_TIMEOUT_MS): ChatReply
}
