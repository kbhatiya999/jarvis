package com.kbhatiya999.jarvis.core.memory.neo4j

import com.kbhatiya999.jarvis.core.memory.GraphException
import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.core.memory.PhoneSync
import com.kbhatiya999.jarvis.core.memory.SkillParts
import com.kbhatiya999.jarvis.core.memory.Templates
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.domain.CommandResult
import com.kbhatiya999.jarvis.domain.MemoryWritePort
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Neo4j adapter for [MemoryWritePort]. Reuses [PhoneSync.HEARTBEAT], [SaidWords.said] and
 * [SkillParts.SHAPE_TALK] and holds the talk-outcome Cypher moved out of `WakeLifecycleOps.kt`.
 */
class Neo4jMemoryWrites(
    private val graph: GraphStore,
    private val queue: WriteQueue,
) : MemoryWritePort {
    override suspend fun sendHeartbeat(): Boolean =
        graph.run(PhoneSync.HEARTBEAT, write = true).rows.isNotEmpty()

    override fun recordTalkOutcome(moveId: String, outcome: String, nowMs: Long) {
        queue.add(
            QueuedWrite(
                id = "outcome:$moveId:$outcome",
                kind = "outcome",
                statement = TALK_OUTCOME_STATEMENT,
                params = buildJsonObject {
                    put("id", moveId)
                    put("outcome", outcome)
                },
                at = nowMs,
            ),
        )
    }

    override suspend fun recordSaidWords(
        id: String,
        text: String,
        atMs: Long,
        channel: String,
    ): CommandResult {
        val w = SaidWords.said(id, text, atMs, channel)
        return try {
            if (graph.run(w.statement, w.params, write = true).rows.isNotEmpty()) {
                CommandResult.Applied()
            } else {
                queue.add(w)
                CommandResult.Queued()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: GraphException) {
            queue.add(w)
            CommandResult.Queued(unreachable = e.unreachable, errorMessage = e.message)
        }
    }

    override fun recordTalkTranscript(
        id: String,
        timeZone: String,
        startedMs: Long,
        endedMs: Long,
        source: String,
        summary: String,
        lines: List<String>,
        aboutIds: List<String>,
        nowMs: Long,
    ) {
        val b = Templates.bind(
            SkillParts.SHAPE_TALK,
            timeZone,
            "phone",
            mapOf(
                "started" to startedMs,
                "ended" to endedMs,
                "source" to source,
                "summary" to summary,
                "lines" to lines,
                "about" to aboutIds,
            ),
            ids = listOf(id),
        )
        queue.add(QueuedWrite(id, "talk", b.statement, b.params, nowMs))
    }

    companion object {
        const val TALK_OUTCOME_STATEMENT =
            "MATCH (m:Move {id: \$id}) SET m.outcome = CASE WHEN m.outcome = 'pending' THEN \$outcome ELSE m.outcome END, m.seen_by = 'phone' RETURN m.id AS id"
    }
}
