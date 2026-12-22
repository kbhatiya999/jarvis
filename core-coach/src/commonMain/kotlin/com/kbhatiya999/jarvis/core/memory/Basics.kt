package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.domain.HardRules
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
    const val GEMINI_REFRESH_HOURS = HardRules.GEMINI_BASICS_REFRESH_HOURS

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

    // ---- 40/4.5 anchors and migrate_check: two more keys of the payload, written by the skill, read-only on the phone

    /**
     * One of the day's hard constraints, as the owner said it (the payload's `anchors`, a JSON array of
     * `{"label": text, "at": "HH:MM", "kind": "wake|start|meal|fixed|sleep" (optional, default fixed), "ready_by": "HH:MM" (optional), "days": [ISO weekdays 1 to 7] (optional, absent = every day)}`).
     * [atMin] and [readyByMin] are minutes after local midnight, 0 to 1439. `ready_by` is when what the anchor needs must be done ("cooking 20:00" with `ready_by` "19:30"); it is before `at` on the same day.
     * A `sleep` anchor is when the owner wants to be asleep by: "00:30" is 30, which belongs to the END of the day it is written for (the night after), so day math must treat a sleep anchor earlier than the
     * day's wake anchor as "after midnight". An anchor with an unreadable `at` is dropped, never guessed. The phone only reads them; a later step does the day math.
     */
    data class Anchor(val label: String, val atMin: Int, val kind: String = "fixed", val readyByMin: Int? = null, val days: Set<Int> = emptySet()) {
        /** True on [isoDay] (1 Monday to 7 Sunday); an empty day list is every day. */
        fun on(isoDay: Int) = days.isEmpty() || isoDay in days
    }

    /** One item the skill says was pushed back [count] times or more (the payload's `migrate_check`: `{"id", "title", "migration_count": N, "last_migrated_at": "YYYY-MM-DD"}`, items with a count of 3 or more). */
    data class Migrating(val id: String, val title: String, val count: Int, val lastMigratedAt: String?)

    private fun minutesOf(t: String?): Int? {
        val q = t?.trim()?.split(':') ?: return null
        if (q.size != 2) return null
        val h = q[0].toIntOrNull() ?: return null
        val m = q[1].toIntOrNull() ?: return null
        return if (h in 0..23 && m in 0..59) h * 60 + m else null
    }

    private fun formatMinutes(min: Int): String {
        val m = min.mod(1440)
        return "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
    }

    private fun payloadObject(payload: String?): JsonObject? = try { Json.parseToJsonElement(payload ?: return null) as? JsonObject } catch (e: Exception) { null }

    private fun parseAnchorArray(arr: JsonArray?): List<Anchor> = arr.orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        fun text(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        val at = minutesOf(text("at")) ?: return@mapNotNull null
        val kind = text("kind")?.lowercase()?.takeIf { it in ANCHOR_KINDS } ?: "fixed"
        Anchor(
            label = text("label").orEmpty(), atMin = at, kind = kind, readyByMin = minutesOf(text("ready_by")),
            days = (o["days"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }.filter { it in 1..7 }.toSet(),
        )
    }

    /** The anchors of [payload] (empty when there are none or the payload is not JSON). Kinds the phone does not know are kept as `fixed`. */
    fun anchors(payload: String?): List<Anchor> = parseAnchorArray(payloadObject(payload)?.get("anchors") as? JsonArray)

    /** 42/2.1 Serializes [anchors] to a JSON array string (`Person.anchors` / local `phone_anchors`). */
    fun anchorsToJson(anchors: List<Anchor>): String = JsonArray(anchors.map { a ->
        val kind = a.kind.lowercase().takeIf { it in ANCHOR_KINDS } ?: "fixed"
        val map = linkedMapOf<String, kotlinx.serialization.json.JsonElement>(
            "label" to JsonPrimitive(a.label.trim()),
            "at" to JsonPrimitive(formatMinutes(a.atMin)),
            "kind" to JsonPrimitive(kind),
        )
        a.readyByMin?.let { map["ready_by"] = JsonPrimitive(formatMinutes(it)) }
        val days = a.days.filter { it in 1..7 }.sorted()
        if (days.isNotEmpty()) map["days"] = JsonArray(days.map { JsonPrimitive(it) })
        JsonObject(map)
    }).toString()

    /** 42/2.1 Parses a JSON array (or object with `"anchors"`) of [Anchor] entries; returns empty on null or invalid JSON. */
    fun parseAnchorsJson(json: String?): List<Anchor> {
        val text = json?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        val el = try { Json.parseToJsonElement(text) } catch (e: Exception) { return emptyList() }
        return when (el) {
            is JsonArray -> parseAnchorArray(el)
            is JsonObject -> parseAnchorArray(el["anchors"] as? JsonArray)
            else -> emptyList()
        }
    }

    /**
     * 42/2.1 Merges phone-edited anchors ([phone]), synced `Person.anchors` ([remote]), and `Basics.payload.anchors` ([graphAnchors]) by `(kind, label.lowercase())`.
     * Precedence: [phone] > [remote] > [graphAnchors].
     */
    fun mergeAnchors(phone: List<Anchor>, remote: List<Anchor>, graphAnchors: List<Anchor> = emptyList()): List<Anchor> {
        val merged = LinkedHashMap<Pair<String, String>, Anchor>()
        fun key(a: Anchor) = (a.kind.lowercase().takeIf { it in ANCHOR_KINDS } ?: "fixed") to a.label.trim().lowercase()
        for (a in graphAnchors) merged[key(a)] = a
        for (a in remote) merged[key(a)] = a
        for (a in phone) merged[key(a)] = a
        return merged.values.toList()
    }

    val ANCHOR_KINDS = setOf("wake", "start", "meal", "fixed", "sleep")

    /** The items the skill says were migrated three times or more (empty when none or no payload). */
    fun migrateCheck(payload: String?): List<Migrating> = (payloadObject(payload)?.get("migrate_check") as? JsonArray).orEmpty().mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        fun text(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
        Migrating(text("id") ?: return@mapNotNull null, text("title").orEmpty(), (o["migration_count"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null, text("last_migrated_at"))
    }
}
