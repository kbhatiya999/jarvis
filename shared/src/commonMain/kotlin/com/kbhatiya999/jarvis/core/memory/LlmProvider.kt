package com.kbhatiya999.jarvis.core.memory

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The four places a text model can come from. All speak the OpenAI-style chat-completions API with tool calling. [optional]: Jarvis works without a key for it and does not ask
 * for one on first run (OpenRouter's free models are a small daily allowance and NVIDIA's free API is for testing, so they are spares, not needs). [perModelLimit]: each model has
 * its own free allowance (Gemini, Groq); false when one allowance is shared by every model (OpenRouter's free models, NVIDIA's free API).
 */
enum class Provider(val label: String, val baseUrl: String, val thirdParty: Boolean, val optional: Boolean = false, val perModelLimit: Boolean = true) {
    GEMINI("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", false),
    GROQ("Groq", "https://api.groq.com/openai/v1", true),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", true, optional = true, perModelLimit = false),
    /** NVIDIA's hosted NIM catalogue (build.nvidia.com): free for development, about 40 requests a minute and no published daily cap. */
    NVIDIA("NVIDIA", "https://integrate.api.nvidia.com/v1", true, optional = true, perModelLimit = false),
}

/** One model on one provider. The id is passed to the provider unchanged. */
data class ModelRef(val provider: Provider, val id: String) {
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
data class TokenUse(val prompt: Int, val completion: Int, val total: Int)

data class ChatReply(val text: String?, val toolCalls: List<ToolCall>, val usage: TokenUse? = null)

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
) : Exception(message) {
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

/**
 * One client for Gemini's OpenAI-compatible endpoint, Groq, OpenRouter and NVIDIA: they differ only in base URL, key and model id.
 * Endpoint paths were checked to exist on 2026-11-28 (they answer 400/401/403, not 404, without a key); a real key is what
 * the app's "Test" buttons check.
 */
class OpenAiCompatClient(private val http: HttpClient, private val keyFor: (Provider) -> String?) : ChatClient {
    override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply {
        val key = keyFor(model.provider)?.takeIf { it.isNotBlank() } ?: throw LlmException("No ${model.provider.label} key is set.")
        val body = buildBody(model, messages, tools)
        val status: Int
        val text: String
        try {
            val resp = http.post(model.provider.baseUrl + "/chat/completions") {
                header(HttpHeaders.Authorization, "Bearer $key")
                if (model.provider == Provider.OPENROUTER) {
                    header("X-Title", "Jarvis")
                }
                contentType(ContentType.Application.Json)
                timeout { requestTimeoutMillis = timeoutMs; socketTimeoutMillis = timeoutMs }
                setBody(body.toString())
            }
            status = resp.status.value
            text = resp.bodyAsText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: io.ktor.client.plugins.HttpRequestTimeoutException) {
            throw LlmException("${model.provider.label} ${model.id} did not answer within ${timeoutMs / 1000} s.", unavailable = true, brief = "did not answer within ${timeoutMs / 1000} s")
        } catch (e: Exception) {
            throw LlmException("Can't reach ${model.provider.label}: ${e.message ?: e::class.simpleName}", unavailable = true, brief = "can't reach ${model.provider.label} (offline?)")
        }
        return parseReply(model, status, text)
    }

    /** Model ids the provider says it serves, or an error text. Used by the "Test" buttons. */
    suspend fun listModels(provider: Provider): Result<List<String>> {
        val key = keyFor(provider)?.takeIf { it.isNotBlank() } ?: return Result.failure(LlmException("No ${provider.label} key is set."))
        return try {
            val resp = http.get(provider.baseUrl + "/models") { header(HttpHeaders.Authorization, "Bearer $key") }
            val text = resp.bodyAsText()
            if (resp.status.value !in 200..299) return Result.failure(failure(provider, null, resp.status.value, errorText(text, resp.status.value)))
            val data = (Json.parseToJsonElement(text).jsonObject["data"] as? JsonArray) ?: JsonArray(emptyList())
            Result.success(data.mapNotNull { (it as? JsonObject)?.get("id")?.let { id -> (id as? JsonPrimitive)?.contentOrNull }?.removePrefix("models/") })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(LlmException("Can't reach ${provider.label}: ${e.message ?: e::class.simpleName}"))
        }
    }

    companion object {
        internal fun buildBody(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>): JsonObject = buildJsonObject {
            put("model", model.id)
            put("temperature", 0.2)
            putJsonArray("messages") {
                for (m in messages) add(messageJson(model.provider, m))
            }
            if (tools.isNotEmpty()) {
                putJsonArray("tools") { for (t in tools) add(toolJson(t)) }
                put("tool_choice", "auto")
            }
        }

        internal fun toolJson(t: ToolDef): JsonObject = buildJsonObject {
            put("type", "function")
            putJsonObject("function") {
                put("name", t.name)
                put("description", t.description)
                if (t.parameters != null) put("parameters", t.parameters)
            }
        }

        /** One message exactly as it goes over the wire. */
        internal fun messageJson(provider: Provider, m: ChatMessage): JsonObject = when (m) {
            is ChatMessage.System -> buildJsonObject { put("role", "system"); put("content", m.text) }
            is ChatMessage.User -> buildJsonObject { put("role", "user"); put("content", m.text) }
            is ChatMessage.Assistant -> buildJsonObject {
                put("role", "assistant")
                if (m.text != null) put("content", m.text) else put("content", JsonNull)
                if (m.toolCalls.isNotEmpty()) putJsonArray("tool_calls") {
                    // A call that came from another model (the run moved on after a failure) has no signature; Gemini's own documented stand-in lets it through.
                    val needsStandIn = provider == Provider.GEMINI && m.toolCalls.none { it.extra != null }
                    for ((i, c) in m.toolCalls.withIndex()) add(buildJsonObject {
                        put("id", c.id)
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", c.name)
                            put("arguments", c.arguments.toString())
                        }
                        if (c.extra != null) put("extra_content", c.extra)
                        else if (needsStandIn && i == 0) put("extra_content", STAND_IN_SIGNATURE)
                    })
                }
            }
            is ChatMessage.ToolResult -> buildJsonObject {
                put("role", "tool")
                put("tool_call_id", m.callId)
                // Gemini's compatibility layer wants the function name; the others reject properties they don't know.
                if (provider == Provider.GEMINI) put("name", m.name)
                put("content", m.text)
            }
        }

        /** Gemini's documented value for a function call that has no signature of its own (it skips the check, at some cost to the answer's quality). */
        private val STAND_IN_SIGNATURE = buildJsonObject { putJsonObject("google") { put("thought_signature", "skip_thought_signature_validator") } }

        private val KEY_WORDS = Regex("api key|api_key|apikey|invalid.*(token|credential)|unauthori[sz]ed|authentication|expired|permission_denied|permission denied|forbidden|revoked", RegexOption.IGNORE_CASE)
        /** What providers say when the request is simply too big for the model or the plan (Groq: "Request too large for model … on tokens per minute"). */
        private val TOO_LARGE = Regex("request too large|too large for model|reduce your message size|maximum context length|input token count|exceeds the maximum number of tokens", RegexOption.IGNORE_CASE)
        /** What OpenRouter says when a free account has used the day's free-model requests. */
        private val FREE_DAILY = Regex("free-models-per-day", RegexOption.IGNORE_CASE)
        private val MODEL_GONE = Regex(
            "no longer available|not found|does not exist|doesn't exist|is not supported|not supported for|deprecated|decommission|unknown model|invalid model|model_not_found|unavailable to new",
            RegexOption.IGNORE_CASE,
        )

        /** Which kind of failure an HTTP status and the provider's own words add up to. The chat and the key test report it in the same words. [modelId] is null for a call that names no model. */
        internal fun failure(provider: Provider, modelId: String?, status: Int, msg: String, headers: DailyLimit? = null): LlmException {
            val quota = status == 429
            val daily = if (quota && FREE_DAILY.containsMatchIn(msg)) headers ?: DailyLimit(0, 0) else null
            val large = !quota && (status == 413 || TOO_LARGE.containsMatchIn(msg))
            // A model that is gone is told apart first: Google answers "no longer available to new users" with a status that is not always 404.
            val gone = !quota && (status == 404 || MODEL_GONE.containsMatchIn(msg))
            val key = !quota && !gone && (status == 401 || (status == 403 && KEY_WORDS.containsMatchIn(msg)) || (status in 400..403 && Regex("api key not valid|invalid api key|incorrect api key|api_key_invalid", RegexOption.IGNORE_CASE).containsMatchIn(msg)))
            val plain = quota || gone || key || large || status in 500..599
            return LlmException(
                "${provider.label}${modelId?.let { " $it" }.orEmpty()}: $msg",
                status = status, quota = quota, modelRejected = gone && !large, keyRejected = key, unavailable = status in 500..599, tooLarge = large, daily = daily,
                // The provider's own words when nothing more specific is known, without the name of the provider and model the chat line already carries.
                brief = if (plain) null else msg.replace(Regex("\\s+"), " ").take(140) + " (HTTP $status)",
            )
        }

        internal fun parseReply(model: ModelRef, status: Int, text: String): ChatReply {
            if (status !in 200..299) throw failure(model.provider, model.id, status, errorText(text, status), dailyLimitOf(text))
            val root = try { Json.parseToJsonElement(text).jsonObject } catch (e: Exception) { throw LlmException("${model.provider.label} sent an answer the app can't read.") }
            val message = ((root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
                ?: throw LlmException("${model.provider.label} ${model.id} returned no message: ${errorText(text, status)}")
            val content = (message["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            val calls = (message["tool_calls"] as? JsonArray)?.mapIndexedNotNull { i, c ->
                val fn = (c as? JsonObject)?.get("function") as? JsonObject ?: return@mapIndexedNotNull null
                val name = (fn["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapIndexedNotNull null
                val raw = (fn["arguments"] as? JsonPrimitive)?.contentOrNull
                val args = try { raw?.takeIf { it.isNotBlank() }?.let { Json.parseToJsonElement(it) as? JsonObject } } catch (e: Exception) { null }
                // Some providers send no id; the reply to the call must still name one.
                val id = (c["id"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: "call_$i"
                ToolCall(id, name, args ?: JsonObject(emptyMap()), c["extra_content"] as? JsonObject)
            } ?: emptyList()
            return ChatReply(content, calls, usageOf(root))
        }

        /** The reset time and daily cap OpenRouter puts in a refusal's `error.metadata.headers` (X-RateLimit-Reset in epoch milliseconds, X-RateLimit-Limit); null when it has none. */
        internal fun dailyLimitOf(text: String): DailyLimit? {
            val headers = try {
                ((Json.parseToJsonElement(text) as? JsonObject)?.get("error") as? JsonObject)?.let { (it["metadata"] as? JsonObject)?.get("headers") as? JsonObject }
            } catch (e: Exception) { null } ?: return null
            fun n(key: String) = (headers[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong()
            val reset = n("X-RateLimit-Reset") ?: 0L
            val cap = n("X-RateLimit-Limit")?.toInt() ?: 0
            return if (reset == 0L && cap == 0) null else DailyLimit(reset, cap)
        }

        /** The token counts every OpenAI-style answer carries (`usage.prompt_tokens`, `completion_tokens`, `total_tokens`); null when it has none. */
        internal fun usageOf(root: JsonObject): TokenUse? {
            val u = root["usage"] as? JsonObject ?: return null
            fun n(key: String) = (u[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()
            val prompt = n("prompt_tokens") ?: return null
            val completion = n("completion_tokens") ?: 0
            return TokenUse(prompt, completion, n("total_tokens") ?: (prompt + completion))
        }

        /**
         * The limit and the size a provider quotes when it refuses a request as too large, as (limit, requested) in tokens: Groq says "Limit 12000, Requested 18432",
         * OpenAI-style providers "maximum context length is 8192 tokens. However, you requested 9000 tokens". Null when the message has neither.
         */
        internal fun tokenLimits(message: String): Pair<Int, Int>? {
            Regex("Limit\\s+(\\d+),\\s*Requested\\s+(\\d+)", RegexOption.IGNORE_CASE).find(message)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
            Regex("maximum context length is\\s+(\\d+)\\s+tokens.*?(?:requested|resulted in)\\s+(\\d+)\\s+tokens", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(message)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
            return null
        }

        internal fun errorText(text: String, status: Int): String {
            val j = try { Json.parseToJsonElement(text) } catch (e: Exception) { null }
            // OpenAI-style {"error":{"message":..}}; Gemini sometimes wraps it in a list.
            val obj = when (j) { is JsonObject -> j; is JsonArray -> j.firstOrNull() as? JsonObject; else -> null }
            val err = obj?.get("error")
            val m = when (err) {
                is JsonObject -> (err["message"] as? JsonPrimitive)?.contentOrNull
                is JsonPrimitive -> err.contentOrNull
                else -> null
            }
            return (m ?: "HTTP $status").take(300)
        }
    }
}

/** An object schema whose properties are all strings: (name, description, required). */
internal fun toolSchema(vararg props: Triple<String, String, Boolean>): JsonObject = buildJsonObject {
    put("type", "object")
    putJsonObject("properties") {
        for ((name, description, _) in props) putJsonObject(name) {
            put("type", "string")
            put("description", description)
        }
    }
    putJsonArray("required") { for ((name, _, required) in props) if (required) add(JsonPrimitive(name)) }
}
