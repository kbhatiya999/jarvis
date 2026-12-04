package dev.freellm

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
 * One client for Gemini's OpenAI-compatible endpoint, Groq, OpenRouter and NVIDIA: they differ only in base URL, key and model id.
 * Endpoint paths were checked to exist on 2026-11-28 (they answer 400/401/403, not 404, without a key); a real key is what
 * a key test checks. [keyFor] gives the key to use for a provider (the library keeps no secrets). [appTitle], when given, is sent to
 * OpenRouter as `X-Title` (its way of naming the app a request came from).
 */
class OpenAiCompatClient(private val http: HttpClient, private val appTitle: String? = null, private val keyFor: (Provider) -> String?) : ChatClient {
    override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply {
        val key = keyFor(model.provider)?.takeIf { it.isNotBlank() } ?: throw LlmException("No ${model.provider.label} key is set.")
        val body = buildBody(model, messages, tools)
        val status: Int
        val text: String
        val retryAfter: String?
        val rate: RateHeaders?
        try {
            val resp = http.post(model.provider.baseUrl + "/chat/completions") {
                header(HttpHeaders.Authorization, "Bearer $key")
                if (model.provider == Provider.OPENROUTER && appTitle != null) {
                    header("X-Title", appTitle)
                }
                contentType(ContentType.Application.Json)
                timeout { requestTimeoutMillis = timeoutMs; socketTimeoutMillis = timeoutMs }
                setBody(body.toString())
            }
            status = resp.status.value
            text = resp.bodyAsText()
            retryAfter = resp.headers["retry-after"]
            rate = if (ProviderSpecs.of(model.provider).rateHeaders) RateHeaders.read { resp.headers[it] } else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: io.ktor.client.plugins.HttpRequestTimeoutException) {
            throw LlmException("${model.provider.label} ${model.id} did not answer within ${timeoutMs / 1000} s.", unavailable = true, brief = "did not answer within ${timeoutMs / 1000} s")
        } catch (e: Exception) {
            throw LlmException("Can't reach ${model.provider.label}: ${e.message ?: e::class.simpleName}", unavailable = true, brief = "can't reach ${model.provider.label} (offline?)")
        }
        return parseReply(model, status, text, retryAfter, rate)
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
        /** The whole request body as it goes over the wire (also what the size estimate and the call log measure). */
        fun buildBody(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>): JsonObject = buildJsonObject {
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

        fun toolJson(t: ToolDef): JsonObject = buildJsonObject {
            put("type", "function")
            putJsonObject("function") {
                put("name", t.name)
                put("description", t.description)
                if (t.parameters != null) put("parameters", t.parameters)
            }
        }

        /** One message exactly as it goes over the wire. */
        fun messageJson(provider: Provider, m: ChatMessage): JsonObject = when (m) {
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
        /** "try again in 31.568571428s", "Please retry in 1m2.5s", "in 450ms": the wait a provider names in its refusal, or null. */
        private val RETRY_IN = Regex("(?:try again|retry) in ([\\d.]+ms|(?:\\d+h)?(?:\\d+m(?!s))?(?:[\\d.]+s)?)", RegexOption.IGNORE_CASE)

        /** The wait in [msg] ("try again in 1m2.5s") or a Retry-After header in seconds, in milliseconds; null when neither says. */
        fun retryAfterOf(msg: String, header: String? = null): Long? {
            header?.trim()?.toDoubleOrNull()?.let { return (it * 1000).toLong() }
            val t = RETRY_IN.find(msg)?.groupValues?.get(1)?.takeIf { it.isNotEmpty() } ?: return null
            if (t.endsWith("ms")) return t.removeSuffix("ms").toDoubleOrNull()?.toLong()
            var ms = 0.0
            Regex("([\\d.]+)([hms])").findAll(t).forEach { m ->
                val n = m.groupValues[1].toDoubleOrNull() ?: 0.0
                ms += n * when (m.groupValues[2]) { "h" -> 3_600_000.0; "m" -> 60_000.0; else -> 1_000.0 }
            }
            return ms.toLong().takeIf { it > 0 }
        }

        /** The error a provider's refusal ([status] and [msg]) means, as the client throws it (also what a fake provider in a test throws). */
        fun failure(provider: Provider, modelId: String?, status: Int, msg: String, headers: DailyLimit? = null, retryAfterHeader: String? = null, rate: RateHeaders? = null): LlmException {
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
                retryAfterMs = if (quota) retryAfterOf(msg, retryAfterHeader) else null,
                limits = if (quota || large) LimitText.parse(provider, msg, daily ?: headers) else emptyList(),
                org = if (ProviderSpecs.of(provider).orgInErrors) LimitText.orgHash(msg) else null,
                rate = rate,
                // The provider's own words when nothing more specific is known, without the name of the provider and model the chat line already carries.
                brief = if (plain) null else msg.replace(Regex("\\s+"), " ").take(140) + " (HTTP $status)",
            )
        }

        /** The reply a provider's answer means, or the error it is. */
        fun parseReply(model: ModelRef, status: Int, text: String, retryAfterHeader: String? = null, rate: RateHeaders? = null): ChatReply {
            if (status !in 200..299) throw failure(model.provider, model.id, status, errorText(text, status), dailyLimitOf(text), retryAfterHeader, rate)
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
            return ChatReply(content, calls, usageOf(root), rate)
        }

        /** The reset time and daily cap OpenRouter puts in a refusal's `error.metadata.headers` (X-RateLimit-Reset in epoch milliseconds, X-RateLimit-Limit); null when it has none. */
        fun dailyLimitOf(text: String): DailyLimit? {
            val headers = try {
                ((Json.parseToJsonElement(text) as? JsonObject)?.get("error") as? JsonObject)?.let { (it["metadata"] as? JsonObject)?.get("headers") as? JsonObject }
            } catch (e: Exception) { null } ?: return null
            fun n(key: String) = (headers[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong()
            val reset = n("X-RateLimit-Reset") ?: 0L
            val cap = n("X-RateLimit-Limit")?.toInt() ?: 0
            return if (reset == 0L && cap == 0) null else DailyLimit(reset, cap)
        }

        /** The token counts every OpenAI-style answer carries (`usage.prompt_tokens`, `completion_tokens`, `total_tokens`); null when it has none. */
        fun usageOf(root: JsonObject): TokenUse? {
            val u = root["usage"] as? JsonObject ?: return null
            fun n(key: String) = (u[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt()
            val prompt = n("prompt_tokens") ?: return null
            val completion = n("completion_tokens") ?: 0
            val cached = ((u["prompt_tokens_details"] as? JsonObject)?.get("cached_tokens") as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toInt() ?: 0
            return TokenUse(prompt, completion, n("total_tokens") ?: (prompt + completion), cached.coerceIn(0, prompt))
        }

        /**
         * The limit and the size a provider quotes when it refuses a request as too large, as (limit, requested) in tokens: Groq says "Limit 12000, Requested 18432",
         * OpenAI-style providers "maximum context length is 8192 tokens. However, you requested 9000 tokens". Null when the message has neither.
         */
        fun tokenLimits(message: String): Pair<Int, Int>? {
            Regex("Limit\\s+(\\d+),\\s*Requested\\s+(\\d+)", RegexOption.IGNORE_CASE).find(message)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
            Regex("maximum context length is\\s+(\\d+)\\s+tokens.*?(?:requested|resulted in)\\s+(\\d+)\\s+tokens", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(message)?.let { return it.groupValues[1].toInt() to it.groupValues[2].toInt() }
            return null
        }

        fun errorText(text: String, status: Int): String {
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
