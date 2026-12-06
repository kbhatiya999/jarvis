package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The write templates of the skill, as the phone runs them. A template is a line of the skill text (a `shape.*` part of [SkillParts]); this takes the statement off that very line, fills in the
 * timezone, who wrote it, the time and the ids, and checks that every parameter the statement names is given. So the statement Gemini reads in its instructions and the one the phone
 * sends are the same words: adding or changing a template changes both, and a template cannot be run with a parameter missing or left over.
 *
 * Ids: every `randomUUID()` in a template becomes a parameter the phone chooses (`$id0`, `$id1`, ...), so a write that is sent again after a failure carries the same ids, and the ids'
 * uniqueness constraints refuse the second copy instead of making a duplicate. [Bound.ids] says which were used.
 */
object Templates {
    /** A statement ready for the graph, its parameters (the ids and time included), and the ids it carries. */
    data class Bound(val statement: String, val params: JsonObject, val ids: List<String>)

    private val STARTS = listOf("MATCH ", "CALL db", "CREATE (", "MERGE (", "UNWIND ")
    private val PARAM = Regex("""\$([A-Za-z_][A-Za-z0-9_]*)""")
    private val GENERATED = Regex("""id\d+|atMs""")

    /** The Cypher on a template's line: from its first MATCH / CREATE to the note in brackets, with the markers still in it (`{{TZ}}`, `{{BY}}`, `<the time>`, `randomUUID()`). */
    fun cypher(part: SkillPart): String {
        val text = part.text
        val start = STARTS.map { text.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: error("${part.id} has no statement")
        return text.substring(start).substringBefore("   (").trim()
    }

    /** The parameters a template's own words name (not the ids and the time, which [bind] supplies). */
    fun parameters(part: SkillPart): Set<String> = PARAM.findAll(cypher(part)).map { it.groupValues[1] }.filterNot { GENERATED.matches(it) }.toSet()

    /**
     * [part] ready to run. [tz] is the user's IANA zone, [by] what the Move or Event says wrote it (`phone-skill` for a request a model read), [params] the values of the template's own
     * parameters, [atMs] the moment `<the time>` stands for (epoch milliseconds, so no zone can shift it), [ids] the ids to use for `randomUUID()` in order (made when not given).
     * @throws IllegalArgumentException when a parameter is missing, or one is given that the template does not use, or the template wants a time and none was given.
     */
    fun bind(part: SkillPart, tz: String, by: String, params: Map<String, Any?> = emptyMap(), atMs: Long? = null, ids: List<String> = emptyList()): Bound {
        var statement = cypher(part)
            .replace("{{TZ}}", "'" + tz.replace("'", "") + "'")
            .replace("{{BY}}", "'" + by.replace("'", "") + "'")
        if ("<the time>" in statement) {
            requireNotNull(atMs) { "${part.id} needs a time" }
            statement = statement.replace("<the time>", "datetime({epochMillis: \$atMs})")
        } else require(atMs == null) { "${part.id} takes no time" }
        val used = ArrayList<String>()
        while ("randomUUID()" in statement) {
            val id = ids.getOrNull(used.size) ?: SaidWords.newId()
            statement = statement.replaceFirst("randomUUID()", "\$id${used.size}")
            used += id
        }
        require(ids.size <= used.size) { "${part.id} takes ${used.size} id(s), ${ids.size} given" }
        val needed = PARAM.findAll(statement).map { it.groupValues[1] }.filterNot { GENERATED.matches(it) }.toSet()
        val missing = needed - params.keys
        val extra = params.keys - needed
        require(missing.isEmpty()) { "${part.id} is missing ${missing.sorted()}" }
        require(extra.isEmpty()) { "${part.id} does not use ${extra.sorted()}" }
        val all = LinkedHashMap<String, JsonElement>()
        params.forEach { (k, v) -> all[k] = json(v) }
        used.forEachIndexed { i, id -> all["id$i"] = JsonPrimitive(id) }
        if (atMs != null) all["atMs"] = JsonPrimitive(atMs)
        return Bound(statement, JsonObject(all), used)
    }

    private fun json(v: Any?): JsonElement = when (v) {
        null -> JsonNull
        is JsonElement -> v
        is Boolean -> JsonPrimitive(v)
        is Number -> JsonPrimitive(v)
        is Iterable<*> -> JsonArray(v.map { json(it) })
        else -> JsonPrimitive(v.toString())
    }
}

/**
 * Sends a bound template now, and keeps it in the [queue] when the memory cannot be reached, so it is sent when it can be (the ids are fixed, so a copy that already landed is refused by the
 * unique ids and counts as sent). The one way the phone writes a template: the edit lane's changes and the journal both use it, so "sent", "waiting" and "refused" mean the same everywhere.
 */
internal class TemplateSender(private val graph: GraphStore, private val queue: WriteQueue, private val now: () -> Long) {
    enum class Sent { OK, QUEUED, NOTHING_MATCHED }

    /** The memory understood the statement and said no (a constraint, a syntax error): nothing was written and nothing is queued. */
    class Refused(val why: String) : Exception(why)

    suspend fun send(b: Templates.Bound, kind: String): Sent = try {
        if (graph.run(b.statement, b.params, write = true).rows.isNotEmpty()) Sent.OK else Sent.NOTHING_MATCHED
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: GraphException) {
        if (!e.unreachable) throw Refused(e.message ?: "refused")
        queue.add(QueuedWrite(b.ids.firstOrNull() ?: SaidWords.newId(), kind, b.statement, b.params, now()))
        Sent.QUEUED
    }
}
