package com.kbhatiya999.jarvis.core.memory.neo4j

import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.domain.ItemMutationCommandPort
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Neo4j adapter for [ItemMutationCommandPort] (direct item mutations used when the inbox wall is
 * off). Preserves the exact Cypher statements, parameter names, `:Event` transitions and outbox
 * queue ids/kinds moved out of `ItemMutations.kt`.
 */
class Neo4jItemMutationCommands(
    private val graph: GraphStore,
    private val queue: WriteQueue,
) : ItemMutationCommandPort {
    override suspend fun setFit(itemId: String, fit: String, why: String, nowMs: Long): CommandResult =
        execute(
            itemId = itemId,
            queueKind = "set_fit",
            statement = SET_FIT_STATEMENT,
            params = buildJsonObject {
                put("id", JsonPrimitive(itemId))
                put("to", JsonPrimitive(fit))
                put("why", JsonPrimitive(why))
                put("now", JsonPrimitive(nowMs))
            },
            nowMs = nowMs,
        )

    override suspend fun setAppointmentTiming(
        itemId: String,
        startsMs: Long?,
        endsMs: Long?,
        dueKind: String,
        why: String,
        nowMs: Long,
    ): CommandResult {
        val sets = buildList {
            if (startsMs != null) add("w.starts_at = datetime({epochMillis: \$to})")
            if (endsMs != null) add("w.ends_at = datetime({epochMillis: \$endMs})")
            add("w.updated_at = datetime({epochMillis: \$now})")
        }.joinToString(", ")
        val statement = "MATCH (w:Appointment {id: \$id}) SET $sets " +
            "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
            "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"
        return execute(
            itemId = itemId,
            queueKind = "move_date",
            statement = statement,
            params = dueParams(itemId, startsMs, endsMs, dueKind, why, nowMs),
            nowMs = nowMs,
        )
    }

    override suspend fun setDue(
        itemId: String,
        dueMs: Long?,
        dueKind: String,
        why: String,
        nowMs: Long,
    ): CommandResult = execute(
        itemId = itemId,
        queueKind = "move_date",
        statement = SET_DUE_STATEMENT,
        params = dueParams(itemId, dueMs, null, dueKind, why, nowMs),
        nowMs = nowMs,
    )

    override suspend fun waitFor(
        itemId: String,
        waitingOn: String,
        wakeMs: Long?,
        why: String,
        nowMs: Long,
    ): CommandResult = execute(
        itemId = itemId,
        queueKind = "wait_for",
        statement = WAIT_FOR_STATEMENT,
        params = buildJsonObject {
            put("id", JsonPrimitive(itemId))
            put("to", JsonPrimitive(waitingOn))
            put("wake", wakeMs?.let(::JsonPrimitive) ?: JsonNull)
            put("why", JsonPrimitive(why))
            put("now", JsonPrimitive(nowMs))
        },
        nowMs = nowMs,
    )

    override suspend fun pause(itemId: String, wakeMs: Long, why: String, nowMs: Long): CommandResult =
        execute(
            itemId = itemId,
            queueKind = "pause",
            statement = PAUSE_STATEMENT,
            params = buildJsonObject {
                put("id", JsonPrimitive(itemId))
                put("wake", JsonPrimitive(wakeMs))
                put("why", JsonPrimitive(why))
                put("now", JsonPrimitive(nowMs))
            },
            nowMs = nowMs,
        )

    override suspend fun resume(itemId: String, nowMs: Long): CommandResult =
        execute(
            itemId = itemId,
            queueKind = "resume",
            statement = RESUME_STATEMENT,
            params = buildJsonObject {
                put("id", JsonPrimitive(itemId))
                put("now", JsonPrimitive(nowMs))
            },
            nowMs = nowMs,
        )

    override suspend fun addProjectNextAction(
        projectId: String,
        taskId: String,
        saidId: String,
        title: String,
        band: String?,
        fit: String,
        why: String,
        nowMs: Long,
    ): CommandResult = execute(
        itemId = projectId,
        queueKind = "add_task",
        statement = ADD_PROJECT_TASK_STATEMENT,
        params = buildJsonObject {
            put("id", JsonPrimitive(projectId))
            put("taskId", JsonPrimitive(taskId))
            put("saidId", JsonPrimitive(saidId))
            put("title", JsonPrimitive(title))
            put("band", band?.let(::JsonPrimitive) ?: JsonNull)
            put("fit", JsonPrimitive(fit))
            put("why", JsonPrimitive(why))
            put("now", JsonPrimitive(nowMs))
        },
        nowMs = nowMs,
    )

    private fun dueParams(
        itemId: String,
        dueMs: Long?,
        endMs: Long?,
        dueKind: String,
        why: String,
        nowMs: Long,
    ): JsonObject = buildJsonObject {
        put("id", JsonPrimitive(itemId))
        put("to", dueMs?.let(::JsonPrimitive) ?: JsonNull)
        put("endMs", endMs?.let(::JsonPrimitive) ?: JsonNull)
        put("dueKind", JsonPrimitive(dueKind))
        put("why", JsonPrimitive(why))
        put("now", JsonPrimitive(nowMs))
    }

    private suspend fun execute(
        itemId: String,
        queueKind: String,
        statement: String,
        params: JsonObject,
        nowMs: Long,
    ): CommandResult = try {
        graph.run(statement, params, write = true)
        CommandResult.Applied()
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: Exception) {
        queue.add(QueuedWrite("$queueKind:$itemId:$nowMs", queueKind, statement, params, nowMs))
        CommandResult.Queued(errorMessage = e.message)
    }

    companion object {
        const val SET_FIT_STATEMENT =
            "MATCH (w:Want {id: \$id}) SET w.fit = \$to, w.updated_at = datetime({epochMillis: \$now}) " +
                "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
                "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"

        const val SET_DUE_STATEMENT =
            "MATCH (w:Want {id: \$id}) SET w.due_at = CASE WHEN \$dueKind = 'none' AND \$to IS NULL THEN null WHEN \$to IS NOT NULL THEN datetime({epochMillis: \$to}) ELSE w.due_at END, w.due_kind = \$dueKind, w.updated_at = datetime({epochMillis: \$now}) " +
                "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
                "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"

        const val WAIT_FOR_STATEMENT =
            "MATCH (w:Want {id: \$id}) SET w.status = 'waiting', w.waiting_on = \$to, w.waiting_since = coalesce(w.waiting_since, datetime({epochMillis: \$now})), w.wake_at = CASE WHEN \$wake IS NOT NULL THEN datetime({epochMillis: \$wake}) ELSE null END, w.next_nudge_at = null, w.window_end = null, w.updated_at = datetime({epochMillis: \$now}) " +
                "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
                "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"

        const val PAUSE_STATEMENT =
            "MATCH (w:Want {id: \$id}) SET w.status = 'waiting', w.waiting_on = 'paused', w.wake_at = datetime({epochMillis: \$wake}), w.next_nudge_at = null, w.window_end = null, w.updated_at = datetime({epochMillis: \$now}) " +
                "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
                "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"

        const val RESUME_STATEMENT =
            "MATCH (w:Want {id: \$id}) " +
                "WITH w, w.wake_at AS oldWake " +
                "OPTIONAL MATCH (c:Want)-[:IN]->(w) WHERE oldWake IS NOT NULL AND c.status = 'waiting' AND c.waiting_on = 'paused' AND c.wake_at = oldWake " +
                "WITH w, collect(c) AS legacy " +
                "SET w.status = 'active', w.waiting_on = null, w.wake_at = null, w.updated_at = datetime({epochMillis: \$now}) " +
                "FOREACH (c IN legacy | SET c.status = 'active', c.waiting_on = null, c.wake_at = null, c.updated_at = datetime({epochMillis: \$now})) " +
                "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: 'resumed', at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(w.visibility, 'normal')}) " +
                "CREATE (ev)-[:ABOUT]->(w) RETURN w.id AS id"

        const val ADD_PROJECT_TASK_STATEMENT =
            "MATCH (pr:Project {id: \$id}) MERGE (ctr:Counter {id: 'codes'}) ON CREATE SET ctr.project = 0, ctr.task = 0, ctr.routine = 0, ctr.appointment = 0 SET ctr.task = coalesce(ctr.task, 0) + 1 " +
                "WITH pr, ctr.task AS seq " +
                "CREATE (se:Event {id: \$saidId, type: 'said', title: \$title, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(pr.visibility, 'normal')}) " +
                "CREATE (t:Task:Want:Note {id: \$taskId, code: 'TASK-' + toString(seq), title: \$title, status: 'active', due_kind: 'none', horizon: 'today', time_anchor: \$band, fit: \$fit, created_at: datetime({epochMillis: \$now}), updated_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(pr.default_visibility, pr.visibility, 'normal')}) " +
                "CREATE (t)-[:IN]->(pr) CREATE (t)-[:FROM]->(se) " +
                "CREATE (ev:Event {id: randomUUID(), type: 'transition', title: \$why, at: datetime({epochMillis: \$now}), created_at: datetime({epochMillis: \$now}), by: 'phone-skill', visibility: coalesce(pr.visibility, 'normal')}) " +
                "CREATE (ev)-[:ABOUT]->(pr) RETURN t.id AS id"
    }
}
