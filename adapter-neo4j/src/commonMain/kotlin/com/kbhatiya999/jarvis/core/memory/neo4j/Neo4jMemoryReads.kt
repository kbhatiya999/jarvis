package com.kbhatiya999.jarvis.core.memory.neo4j

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.core.memory.PlanCheck
import com.kbhatiya999.jarvis.core.memory.SkillText
import com.kbhatiya999.jarvis.domain.HandOffReplyResult
import com.kbhatiya999.jarvis.domain.ItemHistoryRecord
import com.kbhatiya999.jarvis.domain.MemoryReadPort
import com.kbhatiya999.jarvis.domain.PlanCheckRecord
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Neo4j adapter for [MemoryReadPort]. Every statement runs through the walled [graph] and is
 * kept byte-identical to the queries previously sent directly from `shared/`.
 */
class Neo4jMemoryReads(
    private val graph: GraphStore,
) : MemoryReadPort {
    private val clock = UtcClock { 0L }

    override suspend fun readPhoneSyncVersion(): Long? {
        val r = graph.run(PHONE_SYNC_VERSION_QUERY, JsonObject(emptyMap()))
        val idx = r.fields.indexOf("v").takeIf { it >= 0 } ?: 0
        val cell = r.rows.firstOrNull()?.getOrNull(idx) as? JsonPrimitive
        return cell?.contentOrNull?.toDoubleOrNull()?.toLong()
    }

    override suspend fun readProfile(): Map<String, String> {
        val r = graph.run(SkillText.PROFILE_QUERY)
        return r.fields.mapIndexedNotNull { i, f ->
            (r.rows.firstOrNull()?.getOrNull(i) as? JsonPrimitive)?.content?.takeIf { it != "null" }?.let { f to it }
        }.toMap()
    }

    override suspend fun readPlanFacts(aboutId: String): PlanCheckRecord? {
        val r = graph.run(PlanCheck.QUERY, JsonObject(mapOf("id" to JsonPrimitive(aboutId))))
        val facts = PlanCheck.facts(r.fields, r.rows.firstOrNull() ?: return null) ?: return null
        return PlanCheckRecord(
            gone = facts.gone,
            title = facts.title,
            words = facts.words,
            repeatEveryMin = facts.repeatEveryMin,
            repeatLeft = facts.repeatLeft,
            talk = facts.talk,
        )
    }

    override suspend fun readHandOffReplies(sinceMs: Long): HandOffReplyResult {
        val r = graph.run(HANDOFF_REPLIES_QUERY, buildJsonObject { put("ms", sinceMs) })
        return HandOffReplyResult(
            rowCount = r.rows.size,
            titles = r.strings("title"),
        )
    }

    override suspend fun readLastTalkMoveId(sinceMs: Long): String? {
        return graph.run(
            LAST_TALK_MOVE_QUERY,
            buildJsonObject { put("ms", sinceMs - 5_000) },
        ).strings("id").firstOrNull()
    }

    override suspend fun readChecklistBodies(ids: List<String>): Map<String, String> {
        val cleanIds = ids.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanIds.isEmpty()) return emptyMap()
        val params = buildJsonObject {
            put("ids", JsonArray(cleanIds.map(::JsonPrimitive)))
        }
        val res = graph.run(CHECKLIST_BODIES_QUERY, params)
        val out = LinkedHashMap<String, String>()
        res.rows.forEach { row ->
            val m = res.fields.zip(row).toMap()
            val id = (m["id"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
            val body = (m["body"] as? JsonPrimitive)?.contentOrNull ?: ""
            out[id] = body
        }
        return out
    }

    override suspend fun readItemHistory(id: String, privateAllowed: Boolean): List<ItemHistoryRecord> {
        val r = graph.run(
            itemHistoryQuery(privateAllowed),
            buildJsonObject { put("id", id.trim()) },
        )
        fun str(row: Map<String, JsonElement>, k: String): String? =
            (row[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

        fun long(row: Map<String, JsonElement>, k: String): Long? =
            (row[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toLong() }

        return r.rows.mapNotNull { cells ->
            val row = r.fields.zip(cells).toMap()
            val rowId = str(row, "id") ?: return@mapNotNull null
            val type = str(row, "type") ?: "event"
            val title = str(row, "title") ?: humanizeKind(type)
            val reason = str(row, "reason")
            val action = str(row, "action")
            val origin = str(row, "origin")
            val fromId = str(row, "from_id")
            val toId = str(row, "to_id")
            val atMs = long(row, "at_ms") ?: 0L
            val dueMs = long(row, "due_ms")

            val detailParts = buildList {
                if (type == "refiled" && (fromId != null || toId != null)) {
                    add("${fromId ?: "?"} -> ${toId ?: "?"}")
                } else if (fromId != null || toId != null) {
                    add("${fromId ?: "?"} -> ${toId ?: "?"}")
                }
                if (type == "nudge_planned") {
                    action?.takeIf { !it.equals(title, ignoreCase = true) }?.let(::add)
                    reason?.takeIf { !it.equals(title, ignoreCase = true) && !it.equals(action, ignoreCase = true) }?.let(::add)
                    dueMs?.let { add("due ${clock.describe(it)}") }
                    origin?.takeIf { !it.equals(title, ignoreCase = true) }?.let(::add)
                } else {
                    action?.takeIf { !it.equals(title, ignoreCase = true) }?.let(::add)
                    reason?.takeIf { !it.equals(title, ignoreCase = true) && !it.equals(action, ignoreCase = true) }?.let(::add)
                    origin?.takeIf { !it.equals(title, ignoreCase = true) && !it.equals(action, ignoreCase = true) }?.let(::add)
                    dueMs?.let { add("due ${clock.describe(it)}") }
                }
            }.distinct()

            ItemHistoryRecord(
                id = rowId,
                atMs = atMs,
                kind = type,
                title = title,
                detail = detailParts.joinToString(" · ").ifBlank { null },
            )
        }
    }

    override suspend fun readReviewCaptureIds(olderThanMs: Long): List<String> {
        val r = graph.run(
            REVIEW_CAPTURE_IDS_QUERY,
            buildJsonObject { put("olderThanMs", olderThanMs) },
        )
        return r.strings("id")
    }

    private fun humanizeKind(kind: String): String =
        kind.replace('_', ' ').trim().replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

    private fun vis(alias: String, privateAllowed: Boolean): String =
        if (privateAllowed) "coalesce($alias.visibility, 'normal') <> 'vault'" else "coalesce($alias.visibility, 'normal') = 'normal'"

    private fun itemHistoryQuery(privateAllowed: Boolean): String =
        "MATCH (x:Event)-[:ABOUT]->(n {id: \$id}) WHERE ${vis("n", privateAllowed)} AND ${vis("x", privateAllowed)} AND x.was IS NULL " +
            "RETURN x.id AS id, x.type AS type, x.title AS title, x.reason AS reason, x.action AS action, x.origin AS origin, " +
            "x.from_id AS from_id, x.to_id AS to_id, " +
            "CASE WHEN x.at IS :: ZONED DATETIME THEN x.at.epochMillis END AS at_ms, " +
            "CASE WHEN x.due_at IS :: ZONED DATETIME THEN x.due_at.epochMillis END AS due_ms " +
            "ORDER BY x.at DESC LIMIT 50"

    companion object {
        const val PHONE_SYNC_VERSION_QUERY =
            "OPTIONAL MATCH (s:PhoneSync {id: 'phone'}) RETURN s.version AS v"

        // Only what Gemini wrote counts: the phone's own captures and outcomes (by 'phone…') are not an answer to the hand-off.
        // 33/4.4 the apply scripts write Moves (later, follow_up, raised, ack, cancel) and settle PhoneChanges, not only Events: each counts as an answer
        const val HANDOFF_REPLIES_QUERY =
            "CALL { MATCH (e:Event) WHERE e.at >= datetime({epochMillis: \$ms}) AND e.type <> 'observation' AND (e.by IS NULL OR NOT e.by STARTS WITH 'phone') " +
                "RETURN e.at AS at, e.title AS title UNION ALL MATCH (m:Move)-[:ABOUT]->(n) WHERE m.at >= datetime({epochMillis: \$ms}) AND m.by STARTS WITH 'gemini' " +
                "RETURN m.at AS at, m.action + ': ' + coalesce(n.title, n.name, n.id) AS title UNION ALL MATCH (p:PhoneChange) WHERE p.settled_at >= datetime({epochMillis: \$ms}) " +
                "RETURN p.settled_at AS at, p.status + ': ' + coalesce(p.target_title, p.kind) AS title } RETURN title ORDER BY at LIMIT 6"

        const val LAST_TALK_MOVE_QUERY =
            "MATCH (m:Move) WHERE m.by = 'phone-skill' AND m.action <> 'hold' AND m.at >= datetime({epochMillis: \$ms}) RETURN m.id AS id ORDER BY m.at DESC LIMIT 1"

        const val CHECKLIST_BODIES_QUERY =
            "MATCH (n:Note {kind: 'checklist'}) " +
                "WHERE n.id IN \$ids AND coalesce(n.visibility, 'normal') <> 'vault' AND NOT (n)-[:IN]->(:Archive) " +
                "RETURN n.id AS id, coalesce(n.body, '') AS body"

        const val REVIEW_CAPTURE_IDS_QUERY =
            "MATCH (c:Capture) WHERE c.status = 'review' AND c.by = 'phone' " +
                "AND coalesce(c.ended_at, c.started_at) <= datetime({epochMillis: \$olderThanMs}) " +
                "RETURN c.id AS id ORDER BY coalesce(c.ended_at, c.started_at) ASC LIMIT 100"
    }
}
