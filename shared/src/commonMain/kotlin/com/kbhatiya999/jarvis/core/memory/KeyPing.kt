package com.kbhatiya999.jarvis.core.memory

import kotlinx.coroutines.CancellationException
import kotlin.time.TimeSource

/** Why a ping failed, in the terms that decide what to do: a key problem hits every model, a model problem hits one. */
enum class PingKind { OK, KEY, QUOTA, MODEL, BUSY, OTHER, TOO_LARGE }

/** One model's answer to the ping: [ok], what [kind] of failure if not, a few plain words, how long it took, and when. */
data class PingResult(val model: String, val ok: Boolean, val kind: PingKind, val note: String, val ms: Long, val at: Long, val daily: DailyLimit? = null)

/** What the app last learned about a key, from a real request or from a test: whether it worked, in a few words, and when. [partial]: it works for some models and not others. */
data class KeyHealth(val ok: Boolean, val note: String, val at: Long, val partial: Boolean = false)

/**
 * The key test: for each model Jarvis uses, a tiny real request with a tool call and its result sent back, the shape of every run of the skill. Not just "does the
 * key authenticate" (a list of models does that): the second request is what Gemini refuses when a tool call comes back without its signature, so a model that
 * passes here passes the loop, and one that fails says how.
 */
object KeyPing {
    private val PING = ToolDef("ping", "A connectivity check. It takes no arguments; call it once.")
    private const val ASK = "Call the function ping once. After it answers, reply with the single word OK."
    private const val SYSTEM = "This is a connectivity check. Do exactly what the user asks, as briefly as you can."
    const val TIMEOUT_MS = 25_000L

    fun kindOf(e: LlmException) = when {
        e.tooLarge -> PingKind.TOO_LARGE
        e.keyRejected -> PingKind.KEY
        e.quota -> PingKind.QUOTA
        e.modelRejected -> PingKind.MODEL
        e.unavailable -> PingKind.BUSY
        else -> PingKind.OTHER
    }

    /** Pings [ref] through [chat], which must use the key under test. Never throws except for cancellation. */
    suspend fun model(chat: ChatClient, ref: ModelRef, nowMillis: () -> Long, timeoutMs: Long = TIMEOUT_MS): PingResult {
        val started = TimeSource.Monotonic.markNow()
        fun result(ok: Boolean, kind: PingKind, note: String, daily: DailyLimit? = null) = PingResult(ref.id, ok, kind, note, started.elapsedNow().inWholeMilliseconds, nowMillis(), daily)
        return try {
            val ask = listOf(ChatMessage.System(SYSTEM), ChatMessage.User(ASK))
            val first = chat.chat(ref, ask, listOf(PING), timeoutMs)
            if (first.toolCalls.isEmpty()) {
                if (first.text.isNullOrBlank()) result(false, PingKind.OTHER, "no answer")
                else result(true, PingKind.OK, "answers, but did not call the test function")
            } else {
                val back = ask + ChatMessage.Assistant(first.text, first.toolCalls) + first.toolCalls.map { ChatMessage.ToolResult(it.id, it.name, "pong") }
                val second = chat.chat(ref, back, listOf(PING), timeoutMs)
                if (second.text.isNullOrBlank() && second.toolCalls.isEmpty()) result(false, PingKind.OTHER, "no answer after the tool result")
                else result(true, PingKind.OK, "tool call and answer both work")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            result(false, kindOf(e), e.brief, e.daily)
        } catch (e: Exception) {
            result(false, PingKind.OTHER, (e.message ?: e::class.simpleName ?: "error").take(140))
        }
    }

    /** What a set of results says about the key as a whole, in a few words: it feeds the key card's status and the chat. */
    fun summary(results: List<PingResult>): KeyHealth? {
        if (results.isEmpty()) return null
        val at = results.maxOf { it.at }
        val good = results.filter { it.ok }
        val bad = results - good.toSet()
        return when {
            bad.isEmpty() -> KeyHealth(true, "all ${results.size} model${if (results.size == 1) "" else "s"} answered", at)
            good.isEmpty() && bad.all { it.kind == PingKind.KEY } -> KeyHealth(false, "the key was rejected", at)
            good.isEmpty() -> KeyHealth(false, "no model answered (${bad.first().note})", at)
            else -> KeyHealth(true, "${good.size} of ${results.size} models answer; failing: ${bad.joinToString(", ") { it.model }}", at, partial = true)
        }
    }
}
