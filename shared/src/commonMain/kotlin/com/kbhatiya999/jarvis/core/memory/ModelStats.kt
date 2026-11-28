package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.time.TimeSource

/** One call to a model, from a real request or from a test: when, whether it answered, how it failed if not, and how long it took. */
data class ModelOutcome(val at: Long, val ok: Boolean, val kind: PingKind, val ms: Long, val test: Boolean = false)

/**
 * What the phone remembers about one model, so the ranking can follow it: the last outcomes (kept 40, read 20), and when it rests after failing.
 * A model that failed rests 5 minutes, then 15, then an hour, then 6 hours (the step grows with each failure in a row); one answer ends the rest.
 * A refused key is the key's problem, not the model's: it neither rests nor counts against the model (the key's own health holds it back).
 */
data class ModelStats(val outcomes: List<ModelOutcome> = emptyList(), val restUntil: Long = 0, val restStep: Int = 0, val tooLargeUntil: Long = 0) {
    private val recent get() = outcomes.takeLast(RECENT)

    val answered get() = recent.count { it.ok }
    val outOf get() = recent.size
    val failures get() = recent.count { !it.ok && it.kind != PingKind.KEY }

    /** The typical time of a call: the middle of the last ten that answered, or null before any has. */
    val typicalMs: Long?
        get() = outcomes.filter { it.ok && it.ms > 0 }.takeLast(10).map { it.ms }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }

    val lastTest get() = outcomes.lastOrNull { it.test }
    val everAnswered get() = outcomes.any { it.ok }

    fun resting(now: Long) = restUntil > now

    /** The model refused a real request as too large for its limit on this plan, and has not taken one since: it is held back for a week, since the next request is as big. */
    fun tooLarge(now: Long) = tooLargeUntil > now

    /** The last test failed for a reason that is about the model (gone, refused, nonsense), and nothing answered since. */
    val failedTest: Boolean
        get() {
            val t = lastTest ?: return false
            if (t.ok || t.kind == PingKind.KEY || t.kind == PingKind.QUOTA || t.kind == PingKind.BUSY || t.kind == PingKind.TOO_LARGE) return false
            return outcomes.none { it.ok && it.at > t.at }
        }

    /** The model with [o] added, and its rest set or cleared. */
    fun with(o: ModelOutcome): ModelStats {
        val list = (outcomes + o).takeLast(KEPT)
        return when {
            // A passing test is tiny, so it says nothing about a request that was too big: only a real answer lifts that.
            o.ok -> copy(outcomes = list, restUntil = 0, restStep = 0, tooLargeUntil = if (o.test) tooLargeUntil else 0)
            o.kind == PingKind.KEY -> copy(outcomes = list)
            o.kind == PingKind.TOO_LARGE -> copy(outcomes = list, tooLargeUntil = o.at + TOO_LARGE_DAYS * 86_400_000L)
            else -> {
                val step = (restStep + 1).coerceAtMost(REST_MINUTES.size)
                copy(outcomes = list, restStep = step, restUntil = o.at + REST_MINUTES[step - 1] * 60_000L)
            }
        }
    }

    fun encode(): String = JsonObject(mapOf(
        "o" to JsonArray(outcomes.map { o ->
            JsonArray(listOf(o.at, if (o.ok) 1L else 0L, o.kind.ordinal.toLong(), o.ms, if (o.test) 1L else 0L).map { JsonPrimitive(it) })
        }),
        "r" to JsonPrimitive(restUntil), "s" to JsonPrimitive(restStep), "t" to JsonPrimitive(tooLargeUntil),
    )).toString()

    companion object {
        const val RECENT = 20
        const val KEPT = 40
        val REST_MINUTES = listOf(5L, 15L, 60L, 360L)
        const val TOO_LARGE_DAYS = 7L

        /** What [encode] wrote, or an empty record when there is none or it is damaged. */
        fun decode(text: String?): ModelStats = try {
            val o = Json.parseToJsonElement(text ?: return ModelStats()) as JsonObject
            ModelStats(
                (o["o"] as? JsonArray)?.mapNotNull { e ->
                    val a = (e as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null } ?: return@mapNotNull null
                    if (a.size < 5) return@mapNotNull null
                    ModelOutcome(a[0], a[1] == 1L, PingKind.entries.getOrNull(a[2].toInt()) ?: PingKind.OTHER, a[3], a[4] == 1L)
                } ?: emptyList(),
                (o["r"] as? JsonPrimitive)?.longOrNull ?: 0L,
                (o["s"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0,
                (o["t"] as? JsonPrimitive)?.longOrNull ?: 0L,
            )
        } catch (e: Exception) {
            ModelStats()
        }
    }
}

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
            record(model, ModelOutcome(nowMillis(), false, kind, ms))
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
            log.add(CallLog.build(log.nextId(at), at, model, messages, tools, ok, kind, ms, error, reply))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            JarvisLog.w("Memory", "call not kept: ${e.message}")
        }
    }
}
