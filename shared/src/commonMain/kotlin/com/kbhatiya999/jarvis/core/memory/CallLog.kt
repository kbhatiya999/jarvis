package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.Watchable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import dev.freellm.ChatMessage
import dev.freellm.ChatReply
import dev.freellm.ModelRef
import dev.freellm.OpenAiCompatClient
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.TokenUse
import dev.freellm.ToolDef

/** What a call to a model was for. Worked out from the prompt itself, so every call is labelled without the callers saying anything. */
enum class CallPurpose(val label: String) {
    EDIT("Quick edit"), QUICK("Quick answer"), DEEP("Deep answer"), WAKE("Look around"), DIGEST("Conversation digest"), TEST("Test"), OTHER("Other");

    companion object {
        fun of(messages: List<ChatMessage>, tools: List<ToolDef>): CallPurpose {
            val system = (messages.firstOrNull() as? ChatMessage.System)?.text.orEmpty()
            val request = (messages.lastOrNull { it is ChatMessage.User } as? ChatMessage.User)?.text.orEmpty()
            return when {
                system.startsWith("This is a connectivity check") -> TEST
                request.startsWith("A conversation you just had with the user by voice follows") -> DIGEST
                !system.startsWith("You are the user's Jarvis") -> OTHER
                "\nYOU WOKE ON YOUR OWN" in system -> WAKE
                "ON THE PHONE (you read one request and act on it)" in system -> EDIT
                "ON THE PHONE (you are the deep side" in system -> DEEP
                else -> QUICK
            }
        }
    }
}

/** One message as it was sent: its role, what it is, its true size in characters, its text (kept up to [CallLog.MAX_TEXT]) and, for the system prompt, its sections. */
data class SentMessage(val role: String, val label: String, val chars: Int, val text: String, val parts: List<PromptPart> = emptyList()) {
    val group: SliceGroup
        get() = when (role) {
            "system" -> SliceGroup.SYSTEM
            "tool" -> SliceGroup.TOOL_RESULT
            "user" -> if (label == CallLog.REQUEST) SliceGroup.REQUEST else SliceGroup.HISTORY
            else -> if (label.startsWith(CallLog.OWN_CALL)) SliceGroup.MODEL_CALL else SliceGroup.HISTORY
        }
}

/** Where a slice of a prompt comes from: the skill, the earlier conversation, what the person just asked, what the model itself asked for, what the tools returned, or the tool definitions. */
enum class SliceGroup(val label: String) {
    SYSTEM("System prompt"), HISTORY("Earlier conversation"), REQUEST("The request"), MODEL_CALL("The model's own calls"), TOOL_RESULT("Tool results"), TOOLS("Tool definitions")
}

/** One line of the size breakdown of a call. */
data class Slice(val label: String, val group: SliceGroup, val chars: Int)

/** One tool definition as it was offered, as the JSON the provider got. */
data class SentTool(val name: String, val chars: Int, val text: String)

/**
 * Everything about one call to a model: what was sent (every message and tool with its size, and the size of the whole request body), what came back
 * (tokens counted by the provider, the answer or the error) and how long it took. [limitTokens] / [requestedTokens] are what a provider quoted when it
 * refused the request as too large.
 */
data class CallRecord(
    val id: Long,
    val at: Long,
    val model: ModelRef,
    val purpose: CallPurpose,
    val round: Int,
    val ok: Boolean,
    val kind: PingKind,
    val ms: Long,
    val error: String?,
    val bodyBytes: Int,
    val messages: List<SentMessage>,
    val tools: List<SentTool>,
    val usage: TokenUse?,
    val limitTokens: Int?,
    val requestedTokens: Int?,
    val answer: String?,
    val answerCalls: List<String>,
    /** 20/6.1 Where the call went and why (the allowance, its room, the score's parts, sticky or moved), as the router wrote it; null for a call made outside the router. */
    val route: String? = null,
) {
    val messageChars get() = messages.sumOf { it.chars }
    val toolChars get() = tools.sumOf { it.chars }

    /** Characters of everything sent that counts as prompt: the messages and the tool definitions. */
    val promptChars get() = messageChars + toolChars

    /** The size of the prompt in the provider's own tokens, exact: counted in its answer, or quoted in its refusal. Null when it said nothing (offline, timed out). */
    val exactTokens: Int? get() = usage?.prompt ?: requestedTokens

    /** A part of [chars] characters as tokens: its share of [exactTokens] by size, so an estimate that adds up to the exact total. Null when there is no exact total. */
    fun tokensFor(chars: Int): Int? = exactTokens?.let { if (promptChars == 0) 0 else (chars.toLong() * it / promptChars).toInt() }

    /** The prompt cut into its parts, biggest first: the sections of the system prompt, each other message, each tool definition. They add up to [promptChars]. */
    fun slices(): List<Slice> = buildList {
        for (m in messages) if (m.parts.isNotEmpty()) m.parts.forEach { add(Slice(it.label, SliceGroup.SYSTEM, it.chars)) } else add(Slice(m.label, m.group, m.chars))
        for (t in tools) add(Slice("Tool: ${t.name}", SliceGroup.TOOLS, t.chars))
    }.sortedByDescending { it.chars }

    /** The whole prompt as one text, with a header line for each message and tool, for copying or sharing. */
    fun promptText(): String = buildString {
        append("Model call: ").append(model).append(" · ").append(purpose.label).append(" · round ").append(round).append('\n')
        append("Sent: ").append(promptChars).append(" characters in ").append(messages.size).append(" messages and ").append(tools.size).append(" tools; request body ").append(bodyBytes).append(" bytes\n")
        exactTokens?.let { append("Tokens: ").append(it).append(" (counted by the provider)\n") }
        for (m in messages) append("\n=== ").append(m.role).append(": ").append(m.label).append(" (").append(m.chars).append(" characters) ===\n").append(m.text).append('\n')
        if (tools.isNotEmpty()) {
            append("\n=== tool definitions (").append(toolChars).append(" characters) ===\n")
            for (t in tools) append(t.text).append('\n')
        }
    }

    /** Characters kept in the text fields, for the cap on what the phone stores. */
    internal val storedChars get() = messages.sumOf { it.text.length } + tools.sumOf { it.text.length } + (answer?.length ?: 0)
}

/**
 * The last model calls with their whole prompts, kept on the phone (a private file) so what filled the context of a request can be read afterwards: the system prompt by section,
 * the history, every tool result, the tool definitions, each with its size. The newest [KEPT] calls are kept, within [MAX_TOTAL] characters of text. Nothing here leaves the phone
 * unless the person shares it; it holds what the prompts held, so private memory included.
 */
class CallLog(private val platform: Platform) {
    val calls = Watchable(load())
    private val lock = Mutex()
    private var lastId = calls.value.maxOfOrNull { it.id } ?: 0L

    /** A number for a new record: the time, made unique. */
    fun nextId(now: Long): Long { lastId = maxOf(now, lastId + 1); return lastId }

    suspend fun add(r: CallRecord) = lock.withLock {
        var list = (calls.value + r).takeLast(KEPT)
        while (list.size > 1 && list.sumOf { it.storedChars } > MAX_TOTAL) list = list.drop(1)
        calls.value = list
        platform.writeFile(FILE, encode(list))
    }

    suspend fun clear() = lock.withLock {
        calls.value = emptyList()
        platform.deleteFile(FILE)
    }

    private fun load(): List<CallRecord> = decode(platform.readFile(FILE))

    companion object {
        const val FILE = "calls.json"
        const val REQUEST = "The request"
        const val OWN_CALL = "The model's own call"
        const val KEPT = 20
        const val MAX_TOTAL = 1_500_000

        /** A text is kept up to this many characters; its size stays the true one. */
        const val MAX_TEXT = 80_000

        private fun clip(s: String) = if (s.length <= MAX_TEXT) s else s.take(MAX_TEXT) + "\n[… ${s.length - MAX_TEXT} more characters, not kept]"

        /** How the messages of a request are labelled on the screen: the request is the last thing the person said, whatever is before it is history. */
        internal fun describe(messages: List<ChatMessage>): List<SentMessage> {
            val lastUser = messages.indexOfLast { it is ChatMessage.User }
            return messages.mapIndexed { i, m ->
                when (m) {
                    is ChatMessage.System -> SentMessage("system", "System prompt", m.text.length, clip(m.text), PromptParts.sections(m.text))
                    is ChatMessage.User -> SentMessage("user", if (i == lastUser) REQUEST else "Earlier: what the person said", m.text.length, clip(m.text))
                    is ChatMessage.Assistant -> {
                        val text = buildString {
                            m.text?.let { append(it).append('\n') }
                            for (c in m.toolCalls) append(c.name).append(c.arguments.toString()).append('\n')
                        }.trimEnd()
                        SentMessage("assistant", if (m.toolCalls.isEmpty()) "Earlier: what Jarvis said" else "$OWN_CALL: " + m.toolCalls.joinToString(", ") { it.name }, text.length, clip(text))
                    }
                    is ChatMessage.ToolResult -> SentMessage("tool", "Result of ${m.name}", m.text.length, clip(m.text))
                }
            }
        }

        internal fun describeTools(tools: List<ToolDef>): List<SentTool> = tools.map { t ->
            val json = OpenAiCompatClient.toolJson(t).toString()
            SentTool(t.name, json.length, clip(json))
        }

        /** The call as made, before it is known how it went. */
        internal fun build(
            id: Long, at: Long, model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>,
            ok: Boolean, kind: PingKind, ms: Long, error: String?, reply: ChatReply?, route: String? = null,
        ): CallRecord {
            val limits = error?.let { OpenAiCompatClient.tokenLimits(it) }
            return CallRecord(
                id = id, at = at, model = model, purpose = CallPurpose.of(messages, tools),
                round = messages.count { it is ChatMessage.Assistant && it.toolCalls.isNotEmpty() } + 1,
                ok = ok, kind = kind, ms = ms, error = error,
                bodyBytes = OpenAiCompatClient.buildBody(model, messages, tools).toString().encodeToByteArray().size,
                messages = describe(messages), tools = describeTools(tools),
                usage = reply?.usage, limitTokens = limits?.first, requestedTokens = limits?.second,
                answer = reply?.text?.let { clip(it) },
                answerCalls = reply?.toolCalls?.map { it.name + it.arguments.toString().take(600) }.orEmpty(),
                route = route,
            )
        }

        fun encode(list: List<CallRecord>): String = JsonObject(mapOf("v" to JsonPrimitive(1), "c" to JsonArray(list.map { r ->
            JsonObject(buildMap<String, JsonElement> {
                put("i", JsonPrimitive(r.id)); put("at", JsonPrimitive(r.at))
                put("p", JsonPrimitive(r.model.provider.name)); put("m", JsonPrimitive(r.model.id))
                put("u", JsonPrimitive(r.purpose.name)); put("r", JsonPrimitive(r.round))
                put("ok", JsonPrimitive(r.ok)); put("k", JsonPrimitive(r.kind.name)); put("ms", JsonPrimitive(r.ms))
                put("e", r.error?.let { JsonPrimitive(it) } ?: JsonNull)
                put("b", JsonPrimitive(r.bodyBytes))
                put("msg", JsonArray(r.messages.map { m ->
                    JsonObject(mapOf(
                        "r" to JsonPrimitive(m.role), "l" to JsonPrimitive(m.label), "c" to JsonPrimitive(m.chars), "t" to JsonPrimitive(m.text),
                        "p" to JsonArray(m.parts.map { JsonArray(listOf(JsonPrimitive(it.label), JsonPrimitive(it.chars))) }),
                    ))
                }))
                put("t", JsonArray(r.tools.map { JsonObject(mapOf("n" to JsonPrimitive(it.name), "c" to JsonPrimitive(it.chars), "t" to JsonPrimitive(it.text))) }))
                put("us", r.usage?.let { JsonArray(listOf(JsonPrimitive(it.prompt), JsonPrimitive(it.completion), JsonPrimitive(it.total))) } ?: JsonNull)
                put("lim", r.limitTokens?.let { JsonPrimitive(it) } ?: JsonNull)
                put("req", r.requestedTokens?.let { JsonPrimitive(it) } ?: JsonNull)
                put("a", r.answer?.let { JsonPrimitive(it) } ?: JsonNull)
                put("ac", JsonArray(r.answerCalls.map { JsonPrimitive(it) }))
                put("rt", r.route?.let { JsonPrimitive(it) } ?: JsonNull)
            })
        }))).toString()

        /** What [encode] wrote, or nothing when there is none or it is damaged. */
        fun decode(text: String?): List<CallRecord> = try {
            val root = Json.parseToJsonElement(text ?: return emptyList()) as JsonObject
            (root["c"] as? JsonArray).orEmpty().mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
                fun l(k: String) = s(k)?.toLongOrNull()
                fun i(k: String) = s(k)?.toIntOrNull()
                val provider = Provider.entries.firstOrNull { it.name == s("p") } ?: return@mapNotNull null
                CallRecord(
                    id = l("i") ?: return@mapNotNull null, at = l("at") ?: 0L, model = ModelRef(provider, s("m") ?: return@mapNotNull null),
                    purpose = CallPurpose.entries.firstOrNull { it.name == s("u") } ?: CallPurpose.OTHER, round = i("r") ?: 1,
                    ok = s("ok") == "true", kind = PingKind.entries.firstOrNull { it.name == s("k") } ?: PingKind.OTHER, ms = l("ms") ?: 0L,
                    error = s("e"), bodyBytes = i("b") ?: 0,
                    messages = (o["msg"] as? JsonArray).orEmpty().mapNotNull { mm ->
                        val m = mm as? JsonObject ?: return@mapNotNull null
                        fun ms(k: String) = (m[k] as? JsonPrimitive)?.contentOrNull
                        SentMessage(
                            ms("r").orEmpty(), ms("l").orEmpty(), ms("c")?.toIntOrNull() ?: 0, ms("t").orEmpty(),
                            (m["p"] as? JsonArray).orEmpty().mapNotNull { pp ->
                                val a = pp as? JsonArray ?: return@mapNotNull null
                                PromptPart((a.getOrNull(0) as? JsonPrimitive)?.contentOrNull.orEmpty(), (a.getOrNull(1) as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0)
                            },
                        )
                    },
                    tools = (o["t"] as? JsonArray).orEmpty().mapNotNull { tt ->
                        val t = tt as? JsonObject ?: return@mapNotNull null
                        fun ts(k: String) = (t[k] as? JsonPrimitive)?.contentOrNull
                        SentTool(ts("n").orEmpty(), ts("c")?.toIntOrNull() ?: 0, ts("t").orEmpty())
                    },
                    usage = (o["us"] as? JsonArray)?.let { a ->
                        val n = a.map { (it as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0 }
                        if (n.size >= 3) TokenUse(n[0], n[1], n[2]) else null
                    },
                    limitTokens = i("lim"), requestedTokens = i("req"), answer = s("a"),
                    answerCalls = (o["ac"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                    route = s("rt"),
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }
}
