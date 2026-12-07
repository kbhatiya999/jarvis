package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.ChatReply
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.ToolCall
import dev.freellm.ToolDef

/** A result from plain values: `qr(listOf("a","b"), listOf(1, "x"))`. */
fun qr(fields: List<String>, vararg rows: List<Any?>, counters: JsonObject? = null) =
    QueryResult(fields, rows.map { r -> r.map { json(it) } }, counters)

fun json(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is Number -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is List<*> -> JsonArray(v.map { json(it) })
    is Map<*, *> -> JsonObject(v.entries.associate { it.key.toString() to json(it.value) })
    else -> JsonPrimitive(v.toString())
}

fun updates(created: Int = 1) = buildJsonObject { put("containsUpdates", true); put("nodesCreated", created) }

fun profileRow() = qr(
    listOf("name", "pronoun_subject", "pronoun_object", "pronoun_possessive", "timezone", "language"),
    listOf("kb", "he", "him", "his", "Asia/Kolkata", "en-IN"),
)

/** Records every statement; [script] decides the answer. */
class FakeGraph(private val script: (String, JsonObject, Boolean) -> QueryResult = { s, _, _ -> if (s.contains("Person {id:'me'}")) profileRow() else qr(emptyList()) }) : GraphStore {
    val calls = mutableListOf<Triple<String, JsonObject, Boolean>>()
    override suspend fun run(statement: String, params: JsonObject, write: Boolean): QueryResult {
        calls += Triple(statement, params, write)
        return script(statement, params, write)
    }
}

/** Replies in order; a Throwable in the script is thrown instead. Records what it was asked. */
class FakeChat(vararg script: Any) : ChatClient {
    private val queue = ArrayDeque(script.toList())
    val models = mutableListOf<ModelRef>()
    val seen = mutableListOf<List<ChatMessage>>()
    val toolsOffered = mutableListOf<Int>()
    val timeouts = mutableListOf<Long>()

    override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply {
        models += model; seen += messages.toList(); toolsOffered += tools.size; timeouts += timeoutMs
        return when (val next = queue.removeFirstOrNull() ?: throw LlmException("the script ran out")) {
            is Throwable -> throw next
            is ChatReply -> next
            is String -> ChatReply(next, emptyList())
            else -> error("bad script item $next")
        }
    }
}

fun say(text: String) = ChatReply(text, emptyList())

fun call(name: String, vararg args: Pair<String, String>, id: String = "c1") =
    ChatReply(null, listOf(ToolCall(id, name, JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) }))))

class FakeHost : HandOffHost {
    val prompts = mutableListOf<Pair<String, Boolean>>()
    val targets = mutableListOf<GeminiTarget>()
    val copiedOnly = mutableListOf<String>()
    override fun handOff(prompt: String, interactive: Boolean, target: GeminiTarget): String { prompts += prompt to interactive; targets += target; return "Copied (fake)." }
    override fun openGemini(interactive: Boolean, target: GeminiTarget): String { targets += target; return "Opened (fake)." }
    override fun copyOnly(prompt: String): String { copiedOnly += prompt; return "Copied only (fake)." }
    /** 16/6.2: the "N changes ready" notifications shown (title to text), and how many times it was taken away. */
    val ready = mutableListOf<Pair<String, String>>()
    var readyCleared = 0
    override fun changesReady(title: String, text: String): Boolean { ready += title to text; return true }
    override fun clearChangesReady() { readyCleared++ }
    /** 36/3.1: how many requests waited each time the Gemini tab was offered instead of opening Gemini. */
    val tabOffers = mutableListOf<Int>()
    override fun offerTab(waiting: Int): String { tabOffers += waiting; return "Queued (fake)." }
}
