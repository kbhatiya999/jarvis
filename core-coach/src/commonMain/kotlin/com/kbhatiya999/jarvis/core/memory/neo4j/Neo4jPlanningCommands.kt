package com.kbhatiya999.jarvis.core.memory.neo4j

import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.core.memory.WantCode
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.domain.PlanningCommandPort
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Neo4j adapter for [PlanningCommandPort]. Preserves the exact Cypher statements, parameters and
 * queueing rules moved out of `NowActionOps.kt` and `WakePlanOps.kt`.
 */
class Neo4jPlanningCommands(
    private val graph: GraphStore,
    private val queue: WriteQueue,
) : PlanningCommandPort {
    override suspend fun recordBlocker(itemId: String, blocker: String, timeZone: String): Boolean = try {
        graph.run(
            BLOCKER_STATEMENT,
            buildJsonObject {
                put("id", JsonPrimitive(itemId))
                put("what", JsonPrimitive(blocker))
                put("tz", JsonPrimitive(timeZone))
            },
        )
        true
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Exception) {
        false
    }

    override suspend fun moveHorizonWithBand(
        itemId: String,
        toHorizon: String,
        band: String?,
        atMs: Long?,
        bandEndMs: Long?,
        why: String,
        nowMs: Long,
    ): CommandResult {
        val sets = buildList {
            add("w.horizon = \$to")
            if (band != null) add("w.time_anchor = \$band")
            if (atMs != null && atMs > nowMs) {
                add("w.next_nudge_at = datetime({epochMillis: \$atMs})")
                if (bandEndMs != null) add("w.window_end = datetime({epochMillis: \$winEnd})")
            }
            add("w.updated_at = datetime({epochMillis: \$now})")
        }.joinToString(", ")
        val nudgeClause = if (atMs != null && atMs > nowMs) {
            " CREATE (ne:Event {id: randomUUID(), type: 'nudge_planned', action: coalesce(w.nudge_action, 'check-in'), title: coalesce(\$band, \$to), due_at: datetime({epochMillis: \$atMs}), at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) CREATE (ne)-[:ABOUT]->(w)"
        } else {
            ""
        }
        val statement = "MATCH (w:Want {id: \$id}) SET $sets CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) CREATE (ev)-[:ABOUT]->(w)$nudgeClause RETURN w.id AS id"
        val params = buildJsonObject {
            put("id", JsonPrimitive(itemId))
            put("to", JsonPrimitive(toHorizon))
            put("why", JsonPrimitive(why))
            band?.let { put("band", JsonPrimitive(it)) }
            if (atMs != null && atMs > nowMs) {
                put("atMs", JsonPrimitive(atMs))
                bandEndMs?.let { put("winEnd", JsonPrimitive(it)) }
            }
            put("now", JsonPrimitive(nowMs))
        }
        return try {
            graph.run(statement, params, write = true)
            CommandResult.Applied()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            queue.add(QueuedWrite("horizon:$itemId", "horizon", statement, params, nowMs))
            CommandResult.Queued(errorMessage = e.message)
        }
    }

    override suspend fun saveAnchors(anchorsJson: String, nowMs: Long): CommandResult {
        val params = buildJsonObject {
            put("anchors", JsonPrimitive(anchorsJson))
            put("at", JsonPrimitive(nowMs))
        }
        return try {
            graph.run(SAVE_ANCHORS_STATEMENT, params, write = true)
            CommandResult.Applied()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            queue.add(QueuedWrite("person-anchors", "person-anchors", SAVE_ANCHORS_STATEMENT, params, nowMs))
            CommandResult.Queued(errorMessage = e.message)
        }
    }

    override suspend fun backfillItemCodes(timeZone: String): Int {
        var total = 0
        val params = buildJsonObject { put("tz", JsonPrimitive(timeZone)) }
        for (q in WantCode.backfillQueries()) {
            val r = graph.run(q, params, write = true)
            val n = r.rows.firstOrNull()?.let { row -> r.fields.zip(row).toMap()["assigned"] as? JsonPrimitive }?.contentOrNull?.toIntOrNull() ?: 0
            total += n
        }
        return total
    }

    companion object {
        const val BLOCKER_STATEMENT =
            "MATCH (w:Want {id: \$id}) CREATE (o:Obstacle:Note {id: randomUUID(), title: \$what, status: 'active', created_at: datetime({timezone: \$tz}), updated_at: datetime({timezone: \$tz}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) CREATE (o)-[:BLOCKS]->(w) CREATE (ev:Event {id: randomUUID(), type: 'transition', title: 'blocked by: ' + \$what, at: datetime({timezone: \$tz}), created_at: datetime({timezone: \$tz}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) CREATE (ev)-[:ABOUT]->(w) RETURN o.id AS id"

        const val SAVE_ANCHORS_STATEMENT =
            "MERGE (p:Person {id: 'me'}) SET p.anchors = \$anchors, p.updated_at = datetime({epochMillis: \$at}) RETURN p.id AS id"
    }
}
