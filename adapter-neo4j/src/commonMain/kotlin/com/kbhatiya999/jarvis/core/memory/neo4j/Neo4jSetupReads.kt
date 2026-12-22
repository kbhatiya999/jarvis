package com.kbhatiya999.jarvis.core.memory.neo4j

import com.kbhatiya999.jarvis.core.memory.GraphStore
import com.kbhatiya999.jarvis.domain.SetupReadPort
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Neo4j adapter for [SetupReadPort]. Every statement runs through the walled [graph] and is
 * kept byte-identical to the queries previously sent directly from `SetupUseCase.kt`.
 */
class Neo4jSetupReads(
    private val graph: GraphStore,
) : SetupReadPort {
    override suspend fun countMatchingEvents(token: String): Int {
        val r = graph.run(
            MATCHING_EVENTS_QUERY,
            buildJsonObject { put("t", token) },
        )
        return (r.first("c") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
    }

    override suspend fun countConvertReviewMarks(): Map<String, Int> {
        val r = graph.run(CONVERT_REVIEW_MARKS_QUERY)
        val why = r.strings("why")
        val counts = r.strings("c")
        return why.zip(counts).associate { (w, c) -> w to (c.toIntOrNull() ?: 0) }
    }

    companion object {
        const val MATCHING_EVENTS_QUERY =
            "MATCH (e:Event) WHERE e.title CONTAINS \$t OR e.text CONTAINS \$t RETURN count(e) AS c"

        const val CONVERT_REVIEW_MARKS_QUERY =
            "MATCH (n) WHERE n.convert_review IS NOT NULL RETURN n.convert_review AS why, count(*) AS c ORDER BY c DESC"
    }
}
