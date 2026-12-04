package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * 14/3 The Basics: one record in the graph (`Basics {id:'basics'}`) that holds the whole-graph truth in short (what is essential, what is overdue and whether a next step is planned, hard deadlines,
 * the top priorities), written by Gemini from proper reads, every morning and whenever it is used with the record older than six hours, or by the phone's own brief. The phone reads it with the
 * working set and shows it with its age; it is a snapshot with a time, never the truth itself: a question about how things stand still goes to a proper call (14/2.2).
 * Pure: the words and the rules about when it is stale, so they are tested.
 */
object Basics {
    /** The request that goes to Gemini (the skill's `ask.basics` says what to do): the same text from the morning wake, the button and a chat request. */
    const val REQUEST = "Refresh my basics."

    /** Older than this and the phone says the basics may be out of date and offers a refresh. */
    const val STALE_MS = 12 * 3_600_000L

    /** Gemini refreshes the record as its last step when it is used and the record is older than this (said in the skill text). */
    const val GEMINI_REFRESH_HOURS = 6

    /** A hand-off asking for the same refresh that is still waiting or was sent this recently is not made again. */
    const val REPEAT_GUARD_MS = 6 * 3_600_000L

    enum class State { MISSING, FRESH, STALE }

    fun state(asOfMs: Long?, now: Long): State = when {
        asOfMs == null -> State.MISSING
        now - asOfMs > STALE_MS -> State.STALE
        else -> State.FRESH
    }

    /** Written on the person's calendar day of [now] (the morning wake does not ask again for it). */
    fun writtenToday(asOfMs: Long?, now: Long, clock: AgentClock): Boolean = asOfMs != null && clock.localDate(asOfMs) == clock.localDate(now)

    /** Who wrote it, for people: `gemini:8` is Gemini, `phone-skill` the phone. */
    fun writer(by: String?): String? = when {
        by.isNullOrBlank() -> null
        by.startsWith("gemini") -> "Gemini"
        by.startsWith("phone") -> "the phone"
        else -> by
    }

    /** The line Today and the plan header show: "Basics as of Mon 7:10 am (Gemini)", with how old it is when it may be out of date. */
    fun line(asOfMs: Long?, by: String?, now: Long, describe: (Long) -> String): String = when (state(asOfMs, now)) {
        State.MISSING -> "Basics not written yet."
        State.FRESH -> "Basics as of ${describe(asOfMs!!)}" + (writer(by)?.let { " ($it)" } ?: "")
        State.STALE -> "Basics as of ${describe(asOfMs!!)}" + (writer(by)?.let { " ($it)" } ?: "") + ", may be out of date."
    }

    /**
     * The payload as a short readable summary, or null when there is none or it is not JSON. The payload is `{essentials: [title], hard_deadlines: [{id, title, due, next_step}], overdue: [{id, title,
     * due, next_step}], top: [{id, title, why}], private: N, unsorted: N}`; private and vault items are only counted, never named.
     */
    fun summary(payload: String?, maxChars: Int = 700): String? {
        val o = try { Json.parseToJsonElement(payload ?: return null) as? JsonObject } catch (e: Exception) { null } ?: return null
        fun items(key: String): List<JsonObject> = (o[key] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        fun titles(key: String): List<String> = (o[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull ?: ((it as? JsonObject)?.get("title") as? JsonPrimitive)?.contentOrNull } ?: emptyList()
        fun withStep(x: JsonObject): String {
            val title = (x["title"] as? JsonPrimitive)?.contentOrNull ?: return ""
            val next = (x["next_step"] as? JsonPrimitive)?.let { runCatching { it.boolean }.getOrNull() }
            return title + when (next) { true -> " (next step planned)"; false -> " (no next step)"; null -> "" }
        }
        val parts = ArrayList<String>()
        titles("essentials").take(5).takeIf { it.isNotEmpty() }?.let { parts += "essential: " + it.joinToString(", ") }
        items("overdue").take(6).map(::withStep).filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { parts += "overdue: " + it.joinToString(", ") }
        items("hard_deadlines").take(5).map(::withStep).filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let { parts += "hard deadlines: " + it.joinToString(", ") }
        titles("top").take(5).takeIf { it.isNotEmpty() }?.let { parts += "top: " + it.joinToString(", ") }
        (o["private"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }?.let { parts += "$it private not named" }
        (o["unsorted"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }?.let { parts += "$it unsorted" }
        return parts.joinToString("; ").take(maxChars).ifEmpty { null }
    }
}
