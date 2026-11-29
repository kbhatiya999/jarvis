package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.memory.GraphStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** A talk Jarvis planned: a pending Move with a time (or a want's next_nudge_at). [dueMs] is when it should be raised. */
data class Intention(
    val aboutId: String, val about: String, val dueMs: Long, val action: String = "check-in", val reason: String = "",
    val moveId: String? = null, val visibility: String = "normal", val by: String? = null,
)

/**
 * What Jarvis already knows, kept on the phone so a request does not start by reading the graph: the profile, the next talks it planned, today and
 * tomorrow, deadlines and hurdles, what happened lately, what was said lately and how much is unsorted, the sensed state, and which skill version
 * Gemini runs. Rebuilt from the graph in one read; a copy, never the truth. [connection] is the database it was read from (a different login
 * makes it stale).
 */
data class WorkingSet(
    val readAt: Long,
    val connection: String,
    val tz: String,
    val ready: Boolean,
    val profile: Map<String, String>,
    val intentions: List<Intention>,
    val sections: JsonObject,
    val unsortedRaw: Int,
    val unsortedInbox: Int,
    val oldestUnsortedMs: Long?,
    val geminiBy: String?,
    /** Journal entries Gemini has not sorted yet (vault ones are never counted) and when the last entry was written. Counts only: the words of an entry are never in the working set. */
    val unsortedJournal: Int = 0,
    val lastJournalMs: Long? = null,
) {
    /** The version of the skill Gemini last wrote with ("4"), or null if Gemini has not written yet. */
    val geminiSkillVersion: String? get() = geminiBy?.removePrefix("gemini:")?.takeIf { it.isNotBlank() }

    fun list(name: String): List<JsonObject> = (sections[name] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

    /** What is in the way of an active want, for a screen to list (the app has no JSON of its own). */
    data class Hurdle(val title: String, val want: String, val dueMs: Long?)

    val hurdles: List<Hurdle> get() = list("hurdles").mapNotNull { o -> Hurdle(o.str("hurdle") ?: return@mapNotNull null, o.str("want").orEmpty(), o.long("due_ms")) }

    /** A routine due today, for Today to list. [reported] is how today's went (done, skipped, partial, missed, unsure), or null while nothing was said. [winStart] and [winEnd] are minutes after local midnight. */
    data class Routine(val id: String, val title: String, val essential: Boolean, val winStart: Long?, val winEnd: Long?, val reported: String?, val visibility: String)
    val routines: List<Routine> get() = list("routines").mapNotNull { o ->
        Routine(o.str("id") ?: return@mapNotNull null, o.str("title").orEmpty(), o.bool("essential") == true, o.long("win_start"), o.long("win_end"), o.str("reported"), o.str("vis") ?: "normal")
    }

    /** A project or task due soon, for Today to list. */
    data class Deadline(val id: String, val title: String, val dueMs: Long?, val hard: Boolean, val visibility: String)
    val deadlines: List<Deadline> get() = list("deadlines").mapNotNull { o ->
        Deadline(o.str("id") ?: return@mapNotNull null, o.str("title").orEmpty(), o.long("due_ms"), o.bool("hard") == true, o.str("vis") ?: "normal")
    }

    /** A fixed block of time, for Today to show. It has no id here: appointments are read-only on Today (moving one means changing its start, which no template does yet). */
    data class Appointment(val title: String, val atMs: Long?, val visibility: String)
    val appointments: List<Appointment> get() = list("appointments").mapNotNull { o -> Appointment(o.str("title") ?: return@mapNotNull null, o.long("at_ms"), o.str("vis") ?: "normal") }
}

/** The one read that builds a [WorkingSet]. Read-only; datetimes come back as epoch milliseconds (the memory cannot return them directly). */
object WorkingSetReader {
    /** `x.epochMillis` only when x really is a datetime (an old string value must not break the whole read). */
    private fun ms(x: String) = "CASE WHEN $x IS :: ZONED DATETIME THEN $x.epochMillis END"

    val QUERY = """
OPTIONAL MATCH (a:Archive {id: 'archive'}) WITH count(a) AS ready
OPTIONAL MATCH (p:Person {id: 'me'}) WITH ready, p
CALL { MATCH (m:Move)-[:ABOUT]->(n) WHERE m.outcome = 'pending' AND m.action <> 'hold' AND m.due_at >= datetime() - duration('P1D') AND m.due_at <= datetime() + duration('P2D') AND coalesce(m.visibility, 'normal') <> 'vault'
  RETURN collect({move: m.id, action: m.action, reason: m.reason, due_ms: ${ms("m.due_at")}, about_id: n.id, about: coalesce(n.title, n.name, n.id), vis: coalesce(m.visibility, 'normal'), by: m.by})[..30] AS moves }
CALL { MATCH (w:Want) WHERE w.status = 'active' AND w.next_nudge_at >= datetime() - duration('P1D') AND w.next_nudge_at <= datetime() + duration('P2D') AND NOT (w)-[:IN]->(:Archive) AND coalesce(w.visibility, 'normal') <> 'vault'
  RETURN collect({about_id: w.id, about: w.title, due_ms: ${ms("w.next_nudge_at")}, vis: coalesce(w.visibility, 'normal')})[..30] AS nudges }
CALL { MATCH (n:Appointment) WHERE n.status = 'active' AND n.starts_at >= datetime() - duration('PT12H') AND n.starts_at <= datetime() + duration('P2D') AND NOT (n)-[:IN]->(:Archive) AND coalesce(n.visibility, 'normal') <> 'vault'
  RETURN collect({title: n.title, at_ms: ${ms("n.starts_at")}, vis: coalesce(n.visibility, 'normal')})[..20] AS appointments }
CALL { MATCH (n:Routine) WHERE n.status = 'active' AND NOT (n)-[:IN]->(:Archive) AND coalesce(n.visibility, 'normal') <> 'vault' AND (date({timezone: ${'$'}tz}).dayOfWeek IN coalesce(n.days, []) OR date(n.next_due_at) = date({timezone: ${'$'}tz}))
  OPTIONAL MATCH (e:Event {key: n.id + '|' + toString(date({timezone: ${'$'}tz}))})
  RETURN collect({id: n.id, title: n.title, essential: coalesce(n.essential, false), win_start: n.win_start, win_end: n.win_end, reported: e.type, vis: coalesce(n.visibility, 'normal')})[..20] AS routines }
CALL { MATCH (n:Want) WHERE (n:Project OR n:Task) AND n.status = 'active' AND n.due_at <= datetime() + duration('P3D') AND NOT (n)-[:IN]->(:Archive) AND coalesce(n.visibility, 'normal') <> 'vault'
  RETURN collect({id: n.id, title: n.title, due_ms: ${ms("n.due_at")}, hard: coalesce(n.due_kind = 'hard', false), crit: coalesce(n.criticality, 0), vis: coalesce(n.visibility, 'normal')})[..20] AS deadlines }
CALL { MATCH (o:Obstacle)-[:BLOCKS]->(w:Want) WHERE w.status = 'active' AND NOT (o)-[:IN]->(:Archive) AND coalesce(o.visibility, 'normal') <> 'vault'
  RETURN collect({hurdle: o.title, want: w.title, due_ms: ${ms("w.due_at")}, ways: [(r:Protocol)-[:RESOLVES]->(o) | r.title][..2], vis: coalesce(o.visibility, 'normal')})[..10] AS hurdles }
CALL { MATCH (e:Event)-[:ABOUT]->(w) WHERE e.type IN ['done', 'partial', 'missed', 'skipped', 'unsure'] AND e.at >= datetime() - duration('P2D')
  RETURN collect({type: e.type, about: w.title, at_ms: ${ms("e.at")}, vis: coalesce(e.visibility, 'normal')})[..15] AS outcomes }
CALL { MATCH (m:Move)-[:ABOUT]->(n) WHERE m.at >= datetime() - duration('P2D') AND m.action <> 'hold'
  RETURN collect({action: m.action, outcome: m.outcome, about: coalesce(n.title, n.name, n.id), at_ms: ${ms("m.at")}, by: m.by, vis: coalesce(m.visibility, 'normal')})[..10] AS talks }
CALL { MATCH (e:Event {type: 'said'}) WHERE e.at >= datetime() - duration('P3D') AND e.converted_from IS NULL AND coalesce(e.visibility, 'normal') <> 'vault'
  RETURN collect({id: e.id, words: left(e.title, 160), at_ms: ${ms("e.at")}, sorted: e.sorted_at IS NOT NULL OR EXISTS { MATCH (x)-[:FROM]->(e) }, vis: coalesce(e.visibility, 'normal')})[..12] AS fresh }
CALL { MATCH (e:Event {type: 'said'}) WHERE e.sorted_at IS NULL AND e.converted_from IS NULL AND NOT EXISTS { MATCH (x)-[:FROM]->(e) }
  RETURN count(e) AS unsorted_raw, min(${ms("e.at")}) AS oldest_ms }
CALL { OPTIONAL MATCH (n:Note) WHERE NOT (n)-[:IN]->() AND n.convert_review IS NULL AND NOT EXISTS { MATCH (:Legacy)-[:BECAME]->(n) }
  RETURN count(n) AS unsorted_inbox }
CALL { MATCH (e:Event {type: 'journal'}) WHERE e.sorted_at IS NULL AND NOT EXISTS { MATCH (x)-[:FROM]->(e) } AND coalesce(e.visibility, 'private') <> 'vault'
  RETURN count(e) AS unsorted_journal }
CALL { OPTIONAL MATCH (e:Event {type: 'journal'}) WITH e ORDER BY e.at DESC LIMIT 1 RETURN ${ms("e.at")} AS last_journal_ms }
CALL { MATCH (s:State) WHERE s.value IS NOT NULL AND (s.expires_at IS NULL OR s.expires_at > datetime())
  RETURN collect({slot: s.slot, value: s.value, until_ms: ${ms("s.expires_at")}}) AS state }
CALL { OPTIONAL MATCH (e:Event) WHERE e.by STARTS WITH 'gemini:' WITH e ORDER BY e.at DESC LIMIT 1 RETURN e.by AS gemini_by }
RETURN ready, p.name AS name, p.pronoun_subject AS pronoun_subject, p.pronoun_object AS pronoun_object, p.pronoun_possessive AS pronoun_possessive, p.timezone AS timezone, p.language AS language, moves, nudges, appointments, routines, deadlines, hurdles, outcomes, talks, fresh, unsorted_raw, oldest_ms, unsorted_inbox, unsorted_journal, last_journal_ms, state, gemini_by
""".trim()

    private val SECTIONS = listOf("appointments", "routines", "deadlines", "hurdles", "outcomes", "talks", "fresh", "state")
    private val PROFILE = listOf("name", "pronoun_subject", "pronoun_object", "pronoun_possessive", "timezone", "language")

    /**
     * Reads the working set's one row. [tz] is the user's timezone as last known (the day's routines are counted in it). Null when the graph
     * returned no row (it always returns one when the read works). Throws GraphException.
     */
    suspend fun readRow(graph: GraphStore, tz: String): Map<String, JsonElement>? {
        val r = graph.run(QUERY, JsonObject(mapOf("tz" to JsonPrimitive(tz))))
        val first = r.rows.firstOrNull() ?: return null
        return r.fields.zip(first).toMap()
    }

    internal fun fromRow(row: Map<String, JsonElement>, now: Long, connection: String, tz: String): WorkingSet {
        fun text(k: String) = (row[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
        fun objs(k: String) = (row[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
        val profile = PROFILE.mapNotNull { k -> text(k)?.let { k to it } }.toMap()
        val moves = objs("moves").mapNotNull { o ->
            val due = o.long("due_ms") ?: return@mapNotNull null
            Intention(o.str("about_id") ?: return@mapNotNull null, o.str("about").orEmpty(), due, o.str("action") ?: "check-in", o.str("reason").orEmpty(), o.str("move"), o.str("vis") ?: "normal", o.str("by"))
        }
        // A want's next_nudge_at with no pending Move for it (written by hand, or by an older skill) still counts as a planned talk.
        val nudges = objs("nudges").mapNotNull { o ->
            val due = o.long("due_ms") ?: return@mapNotNull null
            val id = o.str("about_id") ?: return@mapNotNull null
            if (moves.any { it.aboutId == id && kotlin.math.abs(it.dueMs - due) < 60_000 }) null else Intention(id, o.str("about").orEmpty(), due, visibility = o.str("vis") ?: "normal")
        }
        return WorkingSet(
            readAt = now, connection = connection, tz = profile["timezone"] ?: tz,
            ready = (row["ready"] as? JsonPrimitive)?.contentOrNull?.let { it != "0" } ?: true,
            profile = profile,
            intentions = (moves + nudges).sortedBy { it.dueMs },
            sections = JsonObject(SECTIONS.associateWith { k -> JsonArray(objs(k)) }),
            unsortedRaw = (row["unsorted_raw"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0,
            unsortedInbox = (row["unsorted_inbox"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0,
            oldestUnsortedMs = (row["oldest_ms"] as? JsonPrimitive)?.longOrNull,
            geminiBy = text("gemini_by"),
            unsortedJournal = (row["unsorted_journal"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 0,
            lastJournalMs = (row["last_journal_ms"] as? JsonPrimitive)?.longOrNull,
        )
    }

    /**
     * The working set as the model reads it, in plain lines with the time it was read. [describe] writes a time for the user ("Sat 2:30 pm").
     * Private items are left out when [privateAllowed] is false (a third-party provider), as the graph tools do.
     */
    fun render(ws: WorkingSet, describe: (Long) -> String, privateAllowed: Boolean): String {
        fun ok(o: JsonObject) = privateAllowed || (o.str("vis") ?: "normal") == "normal"
        fun okI(i: Intention) = privateAllowed || i.visibility == "normal"
        fun quote(s: String?) = "\"${s.orEmpty()}\""
        fun mins(m: Long?) = m?.let { "${(it / 60).toString().padStart(2, '0')}:${(it % 60).toString().padStart(2, '0')}" }
        val lines = ArrayList<String>()
        ws.intentions.filter(::okI).take(8).takeIf { it.isNotEmpty() }?.let { l ->
            lines += "Talks you planned: " + l.joinToString("; ") { "${describe(it.dueMs)} ${it.action} about ${quote(it.about)} (id ${it.aboutId})" + if (it.reason.isNotBlank()) ": ${it.reason}" else "" }
        }
        ws.list("appointments").filter(::ok).takeIf { it.isNotEmpty() }?.let { l -> lines += "Appointments: " + l.joinToString("; ") { "${it.long("at_ms")?.let(describe) ?: "?"} ${quote(it.str("title"))}" } }
        ws.list("routines").filter(::ok).takeIf { it.isNotEmpty() }?.let { l ->
            lines += "Routines due today: " + l.joinToString("; ") { o ->
                val window = listOfNotNull(mins(o.long("win_start")), mins(o.long("win_end"))).joinToString("–")
                quote(o.str("title")) + (if (o.bool("essential") == true) " (essential)" else "") + (if (window.isNotEmpty()) " $window" else "") + (o.str("reported")?.let { " reported $it" } ?: " not reported yet")
            }
        }
        ws.list("deadlines").filter(::ok).takeIf { it.isNotEmpty() }?.let { l ->
            lines += "Deadlines close: " + l.joinToString("; ") { "${quote(it.str("title"))} due ${it.long("due_ms")?.let(describe) ?: "?"}" + (if (it.bool("hard") == true) " (hard)" else "") + " (id ${it.str("id")})" }
        }
        ws.list("hurdles").filter(::ok).takeIf { it.isNotEmpty() }?.let { l ->
            lines += "Hurdles: " + l.joinToString("; ") { o ->
                "${quote(o.str("hurdle"))} blocks ${quote(o.str("want"))}" + (o.long("due_ms")?.let { " (due ${describe(it)})" } ?: "") +
                    ((o["ways"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.takeIf { it.isNotEmpty() }?.let { w -> ", ways through: ${w.joinToString(", ") { quote(it) }}" } ?: "")
            }
        }
        ws.list("outcomes").filter(::ok).takeIf { it.isNotEmpty() }?.let { l -> lines += "Lately: " + l.joinToString("; ") { "${it.str("type")} ${quote(it.str("about"))} (${it.long("at_ms")?.let(describe) ?: "?"})" } }
        ws.list("talks").filter(::ok).takeIf { it.isNotEmpty() }?.let { l -> lines += "What you raised lately: " + l.joinToString("; ") { "${it.str("action")} about ${quote(it.str("about"))} → ${it.str("outcome")}" + if (it.str("by")?.startsWith("gemini") == true) " (in Gemini)" else "" } }
        ws.list("fresh").filter(::ok).takeIf { it.isNotEmpty() }?.let { l -> lines += "Said lately: " + l.joinToString("; ") { "${quote(it.str("words"))} (${it.long("at_ms")?.let(describe) ?: "?"}${if (it.bool("sorted") == true) "" else ", not filed yet"})" } }
        if (ws.unsortedRaw + ws.unsortedInbox > 0) lines += "Unsorted: ${ws.unsortedRaw} raw, ${ws.unsortedInbox} in the inbox" + (ws.oldestUnsortedMs?.let { ", oldest ${describe(it)}" } ?: "")
        ws.list("state").takeIf { it.isNotEmpty() }?.let { l -> lines += "Now: " + l.joinToString("; ") { "${it.str("slot")} ${it.str("value")}" + (it.long("until_ms")?.let { u -> " until ${describe(u)}" } ?: "") } }
        return "(read ${describe(ws.readAt)})\n" + if (lines.isEmpty()) "Nothing planned, due or recent." else lines.joinToString("\n")
    }
}

/** Keeps the working set in a file, so a cold start already knows something. */
class WorkingSetStore(private val platform: Platform) {
    fun load(): WorkingSet? = try {
        val o = Json.parseToJsonElement(platform.readFile(FILE) ?: return null) as? JsonObject ?: return null
        val row = (o["row"] as? JsonObject) ?: return null
        WorkingSetReader.fromRow(row, o.long("readAt") ?: 0L, o.str("connection").orEmpty(), o.str("tz") ?: "UTC").let { it.copy(readAt = o.long("readAt") ?: 0L) }
    } catch (e: Exception) {
        null
    }

    /** Saves what the graph returned (so a later version of the app can read more of it) with when and from where it was read. */
    fun save(row: Map<String, JsonElement>, readAt: Long, connection: String, tz: String) {
        platform.writeFile(FILE, JsonObject(mapOf(
            "readAt" to JsonPrimitive(readAt), "connection" to JsonPrimitive(connection), "tz" to JsonPrimitive(tz), "row" to JsonObject(row),
        )).toString())
    }

    fun clear() = platform.deleteFile(FILE)

    companion object {
        const val FILE = "working_set.json"
    }
}

internal fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
internal fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }
internal fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull
