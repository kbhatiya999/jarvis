package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.HandoverReply
import com.kbhatiya999.jarvis.domain.HandoverSession
import com.kbhatiya999.jarvis.domain.HandoverSessionRef
import com.kbhatiya999.jarvis.domain.HandoverState
import com.kbhatiya999.jarvis.domain.HandoverTopic
import com.kbhatiya999.jarvis.domain.HandoverTurn
import dev.freellm.ChatMessage
import dev.freellm.Duty
import dev.freellm.FreeLlm
import dev.freellm.LlmExhausted
import dev.freellm.LlmRequest
import dev.freellm.Provider
import dev.freellm.ToolDef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * 121/1.1 Temporary two-way [HandoverSession] held by Jarvis over the existing [FreeLlm] Gemini API path.
 *
 * Guarantees:
 * - Reuses the owner's existing free Gemini API key via [FreeLlm] (`providers = setOf(Provider.GEMINI)`).
 *   Uses stateless chat completions only — nothing is sent to any server-side stored-interaction feature.
 * - Turn history and replies are held strictly in local memory and dropped completely on [delete].
 * - Preserves the inbox wall: only offers read-only memory search (`privateAllowed = false`) and
 *   existing capture-to-inbox (`capture_to_inbox`). No path here writes or mutates memory nodes.
 * - Nothing is sent while Payment mode is on (`paymentMode()` returns true).
 * - Filters secret-shaped lines ([MemoryConvert.secretShaped]) and private/vault-marked lines
 *   before sending anything to Gemini.
 */
class GeminiHandoverSession(
    private val sendChat: suspend (LlmRequest) -> dev.freellm.LlmAnswer,
    private val now: () -> Long,
    private val paymentMode: () -> Boolean,
    private val searchMemory: (query: String) -> String,
    private val captureToInbox: suspend (text: String) -> String?,
) : HandoverSession {

    /** Secondary constructor wired directly to [FreeLlm] using the app's existing Gemini key store. */
    constructor(
        llm: FreeLlm,
        now: () -> Long,
        paymentMode: () -> Boolean,
        searchMemory: (query: String) -> String,
        captureToInbox: suspend (text: String) -> String?,
    ) : this(
        sendChat = { req -> llm.chat(req) },
        now = now,
        paymentMode = paymentMode,
        searchMemory = searchMemory,
        captureToInbox = captureToInbox,
    )

    data class FilteredText(
        val text: String,
        val secretsRedacted: Int = 0,
        val privateLinesDropped: Int = 0,
    ) {
        val anyFiltered: Boolean get() = secretsRedacted > 0 || privateLinesDropped > 0

        fun summary(): String? = buildList {
            if (secretsRedacted > 0) add("$secretsRedacted secret-shaped line${if (secretsRedacted == 1) "" else "s"} withheld")
            if (privateLinesDropped > 0) add("$privateLinesDropped private/vault line${if (privateLinesDropped == 1) "" else "s"} excluded")
        }.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    private data class SessionRecord(
        var ref: HandoverSessionRef,
        val messages: MutableList<ChatMessage>,
        val replies: MutableList<HandoverReply>,
        var secretsRedacted: Int = 0,
        var privateLinesDropped: Int = 0,
    )

    private val mutex = Mutex()
    private val sessions = LinkedHashMap<String, SessionRecord>()
    private var nextId = 1L

    /** Returns a plain summary of what was filtered before sending for [sessionId], or null. */
    suspend fun filterSummary(sessionId: String): String? = mutex.withLock {
        val rec = sessions[sessionId] ?: return@withLock null
        FilteredText("", rec.secretsRedacted, rec.privateLinesDropped).summary()
    }

    override suspend fun open(topic: HandoverTopic): HandoverSessionRef {
        val openedAt = now()
        if (paymentMode()) {
            return HandoverSessionRef(
                id = "blocked-$openedAt",
                topic = topic,
                openedAtMs = openedAt,
                state = HandoverState.FAILED,
                failureReason = PAYMENT_MODE_BLOCK,
            )
        }
        val titleFiltered = filterForHandover(topic.title)
        val contextFiltered = filterForHandover(topic.context)
        val safeTopic = topic.copy(title = titleFiltered.text, context = contextFiltered.text)

        val systemPrompt = buildSystemPrompt(safeTopic)
        return mutex.withLock {
            val id = "hs-$openedAt-${nextId++}"
            val ref = HandoverSessionRef(
                id = id,
                topic = safeTopic,
                openedAtMs = openedAt,
                state = HandoverState.QUEUED,
            )
            sessions[id] = SessionRecord(
                ref = ref,
                messages = mutableListOf(ChatMessage.System(systemPrompt)),
                replies = mutableListOf(),
                secretsRedacted = titleFiltered.secretsRedacted + contextFiltered.secretsRedacted,
                privateLinesDropped = titleFiltered.privateLinesDropped + contextFiltered.privateLinesDropped,
            )
            ref
        }
    }

    override suspend fun send(session: HandoverSessionRef, turn: HandoverTurn): HandoverTurn {
        // 145/40.116 Single hand-over gate: never send or store heavy-moment words in a Gemini handover chat.
        if (HeavyGate.isBlocked(turn.text)) {
            return turn.copy(state = HandoverState.FAILED, failureReason = "Stopped before sending.")
        }
        if (paymentMode()) {
            return turn.copy(state = HandoverState.FAILED, failureReason = PAYMENT_MODE_BLOCK)
        }
        val filtered = filterForHandover(turn.text)
        val outgoing = filtered.text.ifBlank { return turn.copy(state = HandoverState.FAILED, failureReason = "Nothing to send after filtering.") }

        val snapshot: List<ChatMessage> = mutex.withLock {
            val rec = sessions[session.id] ?: return turn.copy(state = HandoverState.FAILED, failureReason = "This session has already been deleted.")
            if (rec.ref.state == HandoverState.DELETED) {
                return turn.copy(state = HandoverState.FAILED, failureReason = "This session has already been deleted.")
            }
            rec.secretsRedacted += filtered.secretsRedacted
            rec.privateLinesDropped += filtered.privateLinesDropped
            rec.messages.add(ChatMessage.User(outgoing))
            rec.ref = rec.ref.copy(state = HandoverState.SENT, failureReason = null)
            rec.messages.toList()
        }

        val working = snapshot.toMutableList()
        var finalText: String? = null
        var failure: String? = null

        try {
            repeat(MAX_TOOL_ROUNDS) {
                if (paymentMode()) {
                    failure = PAYMENT_MODE_BLOCK
                    return@repeat
                }
                val answer = sendChat(
                    LlmRequest(
                        messages = working,
                        tools = TOOLS,
                        duty = Duty.HEAVY,
                        needsTools = true,
                        background = false,
                        providers = setOf(Provider.GEMINI),
                    ),
                )
                val reply = answer.reply
                if (reply.toolCalls.isEmpty()) {
                    finalText = reply.text?.trim()?.takeIf { it.isNotEmpty() } ?: "No reply text returned."
                    return@repeat
                }
                working.add(ChatMessage.Assistant(reply.text, reply.toolCalls))
                for (call in reply.toolCalls) {
                    val resultText = runAllowedTool(call.name, call.arguments)
                    working.add(ChatMessage.ToolResult(call.id, call.name, resultText))
                }
            }
            if (finalText == null && failure == null) {
                finalText = "Reached the tool call limit for this turn."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmExhausted) {
            failure = e.message ?: "No Gemini API key is available right now."
        } catch (e: Exception) {
            failure = e.message ?: "Could not reach Gemini."
        }

        val receivedAt = now()
        return mutex.withLock {
            val rec = sessions[session.id] ?: return turn.copy(state = HandoverState.FAILED, failureReason = "Session was deleted while waiting for a reply.")
            if (failure != null) {
                rec.ref = rec.ref.copy(state = HandoverState.FAILED, failureReason = failure)
                turn.copy(state = HandoverState.FAILED, failureReason = failure)
            } else {
                val text = finalText.orEmpty()
                rec.messages.add(ChatMessage.Assistant(text))
                rec.replies.add(HandoverReply(turnId = turn.id, text = text, receivedAtMs = receivedAt))
                rec.ref = rec.ref.copy(state = HandoverState.ANSWERED, failureReason = null)
                turn.copy(state = HandoverState.ANSWERED, failureReason = null)
            }
        }
    }

    override suspend fun replies(session: HandoverSessionRef): List<HandoverReply> = mutex.withLock {
        sessions[session.id]?.replies?.toList().orEmpty()
    }

    override suspend fun settle(session: HandoverSessionRef): HandoverSessionRef = mutex.withLock {
        val rec = sessions[session.id] ?: return@withLock session.copy(state = HandoverState.SETTLED)
        val updated = rec.ref.copy(state = HandoverState.SETTLED, failureReason = null)
        rec.ref = updated
        updated
    }

    override suspend fun delete(session: HandoverSessionRef): HandoverSessionRef = mutex.withLock {
        val rec = sessions.remove(session.id)
        rec?.messages?.clear()
        rec?.replies?.clear()
        (rec?.ref ?: session).copy(state = HandoverState.DELETED, failureReason = null)
    }

    /** Only read-only search (`privateAllowed = false`) and existing capture-to-inbox are exposed. */
    private suspend fun runAllowedTool(name: String, args: kotlinx.serialization.json.JsonObject): String = when (name) {
        TOOL_SEARCH -> {
            val q = (args["query"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (q.isEmpty()) return "Empty query."
            val filtered = filterForHandover(searchMemory(q))
            filtered.text.ifBlank { "No non-private matching items found." }
        }
        TOOL_CAPTURE -> {
            val raw = (args["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            if (raw.isEmpty()) return "Nothing to capture."
            val filtered = filterForHandover(raw)
            if (filtered.text.isBlank()) return "Not captured: empty after privacy filtering."
            val id = captureToInbox(filtered.text)
            if (id != null) "Captured to inbox ($id)." else "Queued capture to inbox."
        }
        else -> "Tool '$name' is not available in this temporary session. Memory cannot be changed directly."
    }

    companion object {
        const val PAYMENT_MODE_BLOCK = "Payment mode is on: nothing was sent."
        const val TOOL_SEARCH = "search_memory"
        const val TOOL_CAPTURE = "capture_to_inbox"
        const val MAX_TOOL_ROUNDS = 4

        private val PRIVATE_LINE_MARKER = Regex(
            pattern = """(\bvisibility\s*[:=]\s*(private|vault)\b|\[(private|vault)])""",
            option = RegexOption.IGNORE_CASE,
        )

        /**
         * Filters outgoing text before sending to Gemini on the free API key:
         * - Drops lines marked `visibility=private`, `visibility:vault`, `[private]`, or `[vault]`.
         * - Replaces lines matching [MemoryConvert.secretShaped] (`password` or 12+ consecutive digits)
         *   with [MemoryConvert.REDACTED] (`[secret withheld]`).
         */
        fun filterForHandover(text: String): FilteredText {
            if (text.isEmpty()) return FilteredText("")
            var secrets = 0
            var privateDropped = 0
            val kept = ArrayList<String>()
            for (line in text.lines()) {
                if (PRIVATE_LINE_MARKER.containsMatchIn(line)) {
                    privateDropped++
                    continue
                }
                if (MemoryConvert.secretShaped(line)) {
                    secrets++
                    kept.add(MemoryConvert.REDACTED)
                    continue
                }
                kept.add(line)
            }
            return FilteredText(
                text = kept.joinToString("\n").trim(),
                secretsRedacted = secrets,
                privateLinesDropped = privateDropped,
            )
        }

        private fun buildSystemPrompt(topic: HandoverTopic): String = buildString {
            appendLine("You are Gemini helping the user work through a temporary Jarvis hand-over queue.")
            appendLine("IMPORTANT RULES:")
            appendLine("- This conversation is temporary and deleted locally when settled.")
            appendLine("- You CANNOT change, edit, move, or delete items in Jarvis's memory graph.")
            appendLine("- Your only tools are read-only `search_memory` (non-private items only) and `capture_to_inbox` (adds a new raw note to the inbox without modifying anything).")
            appendLine("- Never ask for or repeat passwords, PINs, OTPs, card numbers, or private/vault items.")
            appendLine("- Be concise, practical, and conversational.")
            if (topic.title.isNotBlank()) {
                appendLine()
                appendLine("Topic: ${topic.title}")
            }
            if (topic.context.isNotBlank()) {
                appendLine()
                appendLine("Queued context:")
                appendLine(topic.context)
            }
        }

        val TOOLS: List<ToolDef> = listOf(
            ToolDef(
                name = TOOL_SEARCH,
                description = "Read-only search of non-private items in Jarvis memory on this phone.",
                parameters = buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("query") {
                            put("type", "string")
                            put("description", "Keywords to search for.")
                        }
                    }
                    put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("query"))))
                },
            ),
            ToolDef(
                name = TOOL_CAPTURE,
                description = "Save a new raw note into the Jarvis inbox. Cannot modify or delete existing memory items.",
                parameters = buildJsonObject {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("text") {
                            put("type", "string")
                            put("description", "Plain text note to save to the inbox.")
                        }
                    }
                    put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("text"))))
                },
            ),
        )
    }
}
