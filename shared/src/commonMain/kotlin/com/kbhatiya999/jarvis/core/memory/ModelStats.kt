package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.ChatReply
import dev.freellm.DailyLimit
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.PingKind
import dev.freellm.ToolDef
import kotlinx.coroutines.CancellationException
import kotlin.time.TimeSource

/**
 * Wraps the chat client so every call to a model leaves a record: how long it took and whether it answered or why not. Real requests, every one, with no extra call.
 * [record] gets the model and the outcome; a cancelled call leaves none. [calls], when given, also keeps the whole call (prompt, sizes, tokens, answer) for reading afterwards.
 */
class RecordingChat(
    private val inner: ChatClient,
    private val nowMillis: () -> Long,
    private val calls: CallLog? = null,
    /** A model said the day's free requests of its account are used up: the limit is the account's, so every free model of the provider is held, not just this one. */
    private val onLimit: (ModelRef, DailyLimit) -> Unit = { _, _ -> },
    /** 20/6.1 Where the router sent a call to [ModelRef] and why (the line kept with the call in the log), or null. */
    private val route: (ModelRef) -> String? = { null },
    private val record: (ModelRef, ModelOutcome) -> Unit,
) : ChatClient {
    override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply {
        val started = TimeSource.Monotonic.markNow()
        return try {
            val reply = inner.chat(model, messages, tools, timeoutMs)
            val ms = started.elapsedNow().inWholeMilliseconds
            record(model, ModelOutcome(nowMillis(), true, PingKind.OK, ms))
            keep(model, messages, tools, true, PingKind.OK, ms, null, reply)
            reply
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            val ms = started.elapsedNow().inWholeMilliseconds
            val kind = KeyPing.kindOf(e)
            e.daily?.let { onLimit(model, it) }
            record(model, ModelOutcome(nowMillis(), false, kind, ms, restMs = e.retryAfterMs))
            // The provider's own words, without the organisation id it puts in them.
            keep(model, messages, tools, false, kind, ms, e.message.orEmpty().replace(Regex("org_\\w+"), "org").take(600), null)
            throw e
        }
    }

    /** Keeps the call in the log. Reading the prompts afterwards must never be able to break a request, so a failure here is only logged. */
    private suspend fun keep(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, ok: Boolean, kind: PingKind, ms: Long, error: String?, reply: ChatReply?) {
        val log = calls ?: return
        try {
            val at = nowMillis()
            log.add(CallLog.build(log.nextId(at), at, model, messages, tools, ok, kind, ms, error, reply, route(model)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "call not kept: ${e.message}")
        }
    }
}
