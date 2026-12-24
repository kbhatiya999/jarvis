package com.kbhatiya999.jarvis.core.memory

import kotlinx.coroutines.CancellationException
import kotlin.time.TimeSource
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.DailyLimit
import dev.freellm.LearnedLimit
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.ToolDef

/** One model's answer to the ping: [ok], what [kind] of failure if not, a few plain words, how long it took, and when. */
data class PingResult(
    val model: String, val ok: Boolean, val kind: PingKind, val note: String, val ms: Long, val at: Long, val daily: DailyLimit? = null,
    /** 20/3.3 The windows and limits a refusal named, and the organisation it named as a hash (20/3.4): the key test hands them to the ledger and the key's group. */
    val limits: List<LearnedLimit> = emptyList(), val org: String? = null,
)

/** What the app last learned about a key, from a real request or from a test: whether it worked, in a few words, and when. [partial]: it works for some models and not others. [kind]: typed failure decided where the error arose (null when ok, partial, or legacy). */
data class KeyHealth(val ok: Boolean, val note: String, val at: Long, val partial: Boolean = false, val kind: PingKind? = null)

/** Maps a typed [PingKind] to the domain [com.kbhatiya999.jarvis.domain.KeyErrorKind] (never classifies display text). */
fun PingKind.toKeyErrorKind(): com.kbhatiya999.jarvis.domain.KeyErrorKind = when (this) {
    PingKind.KEY -> com.kbhatiya999.jarvis.domain.KeyErrorKind.KEY
    PingKind.QUOTA -> com.kbhatiya999.jarvis.domain.KeyErrorKind.LIMIT
    PingKind.MODEL -> com.kbhatiya999.jarvis.domain.KeyErrorKind.MODEL
    PingKind.BUSY -> com.kbhatiya999.jarvis.domain.KeyErrorKind.BUSY
    PingKind.TOO_LARGE -> com.kbhatiya999.jarvis.domain.KeyErrorKind.MODEL
    PingKind.OK, PingKind.OTHER -> com.kbhatiya999.jarvis.domain.KeyErrorKind.OTHER
}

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

    fun kindOf(e: LlmException) = PingKind.of(e)

    /** Pings [ref] through [chat], which must use the key under test. Never throws except for cancellation. */
    suspend fun model(chat: ChatClient, ref: ModelRef, nowMillis: () -> Long, timeoutMs: Long = TIMEOUT_MS): PingResult {
        val started = TimeSource.Monotonic.markNow()
        fun result(ok: Boolean, kind: PingKind, note: String, daily: DailyLimit? = null, e: LlmException? = null) =
            PingResult(ref.id, ok, kind, note, started.elapsedNow().inWholeMilliseconds, nowMillis(), daily, e?.limits.orEmpty(), e?.org)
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
            result(false, kindOf(e), e.brief, e.daily, e)
        } catch (e: Exception) {
            result(false, PingKind.OTHER, (e.message ?: e::class.simpleName ?: "error").take(140))
        }
    }

    /** What the key test adds to a model's note when the provider's own list of models does not have it. */
    const val NOT_LISTED = "not in this provider's model list"

    /**
     * 20/5.1: the key test of one key: every model in [models] (the ticked ones and every catalogue model of the provider, [FreeTiers]) gets the ping above through [chat], which must use the key under
     * test. A model the provider's list ([inList], null when it was not read) does not have is marked [NOT_LISTED], and one that failed for no other reason is then a model this account cannot
     * call ([PingKind.MODEL]): the router's gate (20/4.1) reads that, and Settings shows it as gone. A refused key stops the test (the rest would fail the same way). [save] gets the results so
     * far after each model; [progress] says which model is being asked.
     */
    suspend fun keyTest(
        chat: ChatClient, p: Provider, models: List<String>, inList: Set<String>?, nowMillis: () -> Long,
        progress: (String) -> Unit = {}, save: (List<PingResult>) -> Unit = {},
    ): List<PingResult> {
        val results = ArrayList<PingResult>()
        for ((i, m) in models.withIndex()) {
            progress("Testing $m (${i + 1} of ${models.size})…")
            val pinged = model(chat, ModelRef(p, m), nowMillis)
            val r = if (!pinged.ok && inList != null && m !in inList) {
                val note = pinged.note + " · " + NOT_LISTED
                // a catalogue model the provider no longer lists, failing for no reason of its own, is gone for this account
                if (FreeTiers.of(ModelRef(p, m)) != null && pinged.kind == PingKind.OTHER) pinged.copy(kind = PingKind.MODEL, note = note) else pinged.copy(note = note)
            } else pinged
            results += r
            save(results.toList())
            if (r.kind == PingKind.KEY) {
                // The key is refused: the rest would fail the same way.
                models.drop(i + 1).forEach { results += PingResult(it, false, PingKind.KEY, r.note, 0, nowMillis()) }
                break
            }
        }
        return results
    }

    /** One model's failure reason in plain everyday words (typed by [PingResult.kind] — never reclassifies display text). */
    fun plainReason(r: PingResult): String = when (r.kind) {
        PingKind.OK -> "answered"
        PingKind.KEY -> "key was not accepted"
        PingKind.QUOTA -> "free limit or rate limit reached"
        PingKind.MODEL -> if (NOT_LISTED in r.note) "not listed for this key" else "not available on this key"
        PingKind.BUSY -> if ("did not answer within" in r.note.lowercase()) "timed out" else "busy or unreachable right now"
        PingKind.TOO_LARGE -> "request too big for this model's limit"
        PingKind.OTHER -> com.kbhatiya999.jarvis.domain.KeyError.stripTech(r.note).ifBlank { "no clear error returned" }
    }

    /** What a set of results says about the key as a whole, in a few plain words: it feeds the key card's status and the chat. */
    fun summary(results: List<PingResult>): KeyHealth? {
        if (results.isEmpty()) return null
        val at = results.maxOf { it.at }
        val good = results.filter { it.ok }
        val bad = results - good.toSet()
        return when {
            bad.isEmpty() -> KeyHealth(true, "all ${results.size} model${if (results.size == 1) "" else "s"} answered", at, kind = PingKind.OK)
            good.isEmpty() && bad.all { it.kind == PingKind.KEY } -> KeyHealth(false, "the key was rejected", at, kind = PingKind.KEY)
            good.isEmpty() -> KeyHealth(false, "no model answered (${plainReason(bad.first())})", at, kind = bad.first().kind)
            else -> KeyHealth(
                true,
                "${good.size} of ${results.size} models answer; failing: ${bad.joinToString("; ") { "${it.model} (${plainReason(it)})" }}",
                at,
                partial = true,
                kind = null,
            )
        }
    }
}
