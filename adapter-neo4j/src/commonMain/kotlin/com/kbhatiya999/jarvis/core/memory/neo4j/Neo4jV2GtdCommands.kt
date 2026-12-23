package com.kbhatiya999.jarvis.core.memory.neo4j

import com.kbhatiya999.jarvis.core.memory.GraphException
import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.core.memory.TieredWall
import com.kbhatiya999.jarvis.core.memory.V2Statements
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.domain.V2GtdCommandPort
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Neo4j adapter for [V2GtdCommandPort]. Reuses the exact [V2Statements] templates and parameter
 * encoding so [TieredWall.allowed], `:PhoneChange` audit nodes and outbox records stay identical.
 */
class Neo4jV2GtdCommands(
    private val graph: GraphStore,
    private val queue: WriteQueue,
) : V2GtdCommandPort {
    override suspend fun clarifyNode(
        changeId: String,
        itemId: String,
        title: String,
        why: String,
        task: Boolean,
        status: String,
        horizon: String,
        fit: String,
        who: String,
        dueMs: Long,
        file: String,
        tickler: String?,
        trash: Boolean,
        make: Boolean,
        newId: String,
        nowMs: Long,
        sendNow: Boolean,
        wakeMs: Long,
    ): CommandResult = execute(
        changeId = changeId,
        id = itemId,
        title = title,
        why = why,
        statement = V2Statements.CLARIFY_NODE,
        params = mapOf(
            "task" to task,
            "status" to status,
            "horizon" to horizon,
            "fit" to fit,
            "who" to who,
            "wake_ms" to wakeMs,
            "due_ms" to dueMs,
            "file" to file,
            "tickler" to tickler,
            "trash" to trash,
            "make" to make,
            "new_id" to newId,
        ),
        nowMs = nowMs,
        sendNow = sendNow,
    )

    override suspend fun clarifySaid(
        changeId: String,
        eventId: String,
        title: String,
        why: String,
        task: Boolean,
        status: String,
        horizon: String,
        fit: String,
        who: String,
        dueMs: Long,
        file: String,
        tickler: String?,
        trash: Boolean,
        make: Boolean,
        newId: String,
        nowMs: Long,
        sendNow: Boolean,
        wakeMs: Long,
    ): CommandResult = execute(
        changeId = changeId,
        id = eventId,
        title = title,
        why = why,
        statement = V2Statements.CLARIFY_SAID,
        params = mapOf(
            "task" to task,
            "status" to status,
            "horizon" to horizon,
            "fit" to fit,
            "who" to who,
            "wake_ms" to wakeMs,
            "due_ms" to dueMs,
            "file" to file,
            "tickler" to tickler,
            "trash" to trash,
            "make" to make,
            "new_id" to newId,
        ),
        nowMs = nowMs,
        sendNow = sendNow,
    )

    override suspend fun clarifyProject(
        changeId: String,
        sourceId: String,
        title: String,
        why: String,
        projectId: String,
        taskId: String,
        outcome: String,
        firstAction: String,
        nowMs: Long,
        sendNow: Boolean,
    ): CommandResult = execute(
        changeId = changeId,
        id = sourceId,
        title = title,
        why = why,
        statement = V2Statements.CLARIFY_PROJECT,
        params = mapOf(
            "project_id" to projectId,
            "task_id" to taskId,
            "outcome" to outcome,
            "first" to firstAction,
        ),
        nowMs = nowMs,
        sendNow = sendNow,
    )

    override suspend fun setItemProperties(
        changeId: String,
        itemId: String,
        title: String,
        why: String,
        setTickler: Boolean,
        tickler: String?,
        setFocus: Boolean,
        focus: Boolean,
        unschedule: Boolean,
        nowMs: Long,
        sendNow: Boolean,
    ): CommandResult = execute(
        changeId = changeId,
        id = itemId,
        title = title,
        why = why,
        statement = V2Statements.SET_PROPS,
        params = mapOf(
            "set_tickler" to setTickler,
            "tickler" to tickler,
            "set_focus" to setFocus,
            "focus" to focus,
            "unschedule" to unschedule,
        ),
        nowMs = nowMs,
        sendNow = sendNow,
    )

    override suspend fun addFolderNote(
        changeId: String,
        noteId: String,
        folderId: String,
        title: String,
        why: String,
        body: String?,
        url: String?,
        nowMs: Long,
        sendNow: Boolean,
    ): CommandResult = execute(
        changeId = changeId,
        id = noteId,
        title = title,
        why = why,
        statement = V2Statements.ADD_NOTE,
        params = mapOf(
            "folder" to folderId,
            "body" to body,
            "url" to url,
        ),
        nowMs = nowMs,
        sendNow = sendNow,
    )

    override suspend fun setHorizonLevel(
        changeId: String,
        noteId: String,
        level: Int,
        text: String,
        nowMs: Long,
        sendNow: Boolean,
    ): CommandResult = execute(
        changeId = changeId,
        id = noteId,
        title = "H$level",
        why = "Horizon $level written",
        statement = V2Statements.SET_HORIZON,
        params = mapOf(
            "level" to level,
            "body" to text,
        ),
        nowMs = nowMs,
        sendNow = sendNow,
    )

    private suspend fun execute(
        changeId: String,
        id: String,
        title: String,
        why: String,
        statement: String,
        params: Map<String, Any?>,
        nowMs: Long,
        sendNow: Boolean,
    ): CommandResult {
        val values = params.filterKeys { it !in setOf("id", "now_ms") }
            .entries
            .joinToString(", ") { "${it.key}=${it.value}" }
            .take(500)
        val p = JsonObject(
            (params + mapOf(
                "id" to id,
                "title" to title,
                "why" to why,
                "now_ms" to nowMs,
                "change_id" to changeId,
                "values" to values,
            )).mapValues { (_, v) ->
                when (v) {
                    null -> JsonNull
                    is Boolean -> JsonPrimitive(v)
                    is Number -> JsonPrimitive(v)
                    else -> JsonPrimitive(v.toString())
                }
            },
        )
        val w = QueuedWrite(changeId, TieredWall.KIND, statement, p, nowMs)
        if (!sendNow) {
            queue.add(w)
            return CommandResult.Queued()
        }
        return try {
            graph.run(statement, p, write = true)
            CommandResult.Applied()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            queue.add(w)
            CommandResult.Queued(
                unreachable = e is GraphException && e.unreachable,
                errorMessage = e.message,
            )
        }
    }
}
