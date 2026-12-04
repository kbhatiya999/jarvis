package dev.freellm

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** Why a call or a test failed, in the terms that decide what to do: a key problem hits every model, a model problem hits one. */
enum class PingKind {
    OK, KEY, QUOTA, MODEL, BUSY, OTHER, TOO_LARGE;

    companion object {
        /** The kind of failure [e] is. */
        fun of(e: LlmException) = when {
            e.tooLarge -> TOO_LARGE
            e.keyRejected -> KEY
            e.quota -> QUOTA
            e.modelRejected -> MODEL
            e.unavailable -> BUSY
            else -> OTHER
        }
    }
}

/** One call to a model, from a real request or from a test: when, whether it answered, how it failed if not, and how long it took. */
data class ModelOutcome(
    val at: Long, val ok: Boolean, val kind: PingKind, val ms: Long, val test: Boolean = false,
    /** The wait the provider named with a limit ("try again in 31.5s", or hours for a day's): the model rests exactly that long (not kept in the record). */
    val restMs: Long? = null,
)

/**
 * What an app remembers about one model, so the ranking can follow it: the last outcomes (kept 40, read 20), and when it rests after failing.
 * A model that failed rests 5 minutes, then 15, then an hour, then 6 hours (the step grows with each failure in a row); one answer ends the rest. : a limit rests the wait
 * the provider named (no step), or 1, 5, 15, 60 minutes when it named none; busy ("high demand", a timeout) rests 30 s, 1, 2, 5 minutes.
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
            // a limit with a named wait: rest that long and no longer, and it is no step towards the long rests
            o.kind == PingKind.QUOTA && o.restMs != null -> copy(outcomes = list, restUntil = o.at + o.restMs + RETRY_MARGIN_MS)
            else -> {
                val ladder = when (o.kind) {
                    PingKind.QUOTA -> QUOTA_REST_MS // a limit with no named wait: the minute first, then longer
                    PingKind.BUSY -> BUSY_REST_MS // "high demand" or a timeout: seconds first
                    else -> REST_MINUTES.map { it * 60_000L }
                }
                val step = (restStep + 1).coerceAtMost(ladder.size)
                copy(outcomes = list, restStep = step, restUntil = o.at + ladder[step - 1])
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
        /** A limit with no named wait: a minute, then 5, 15, 60 minutes if it keeps refusing. */
        val QUOTA_REST_MS = listOf(60_000L, 5 * 60_000L, 15 * 60_000L, 60 * 60_000L)
        /** Busy ("high demand", a timeout): 30 seconds, then 1, 2, 5 minutes if it stays busy. */
        val BUSY_REST_MS = listOf(30_000L, 60_000L, 120_000L, 300_000L)
        /** Added to a named wait, so the next try is not a moment early. */
        const val RETRY_MARGIN_MS = 1_000L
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

