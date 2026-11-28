package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Proves a backup file is the whole database before anything is erased: the text is read back, its node and relationship counts (and the count for
 * every label) are compared with what the database holds right now, and the converter is run on it to see that it can read it. The file that
 * passes is the one the erase and the conversion rely on.
 */
object BackupCheck {
    class Verified(val nodes: Int, val relationships: Int, val byLabel: Map<String, Int>)

    class Outcome(val verified: Verified?, val problems: List<String>) {
        val ok get() = verified != null && problems.isEmpty()
    }

    suspend fun verify(graph: GraphStore, text: String, expectConvertible: Boolean = true): Outcome {
        val problems = ArrayList<String>()
        val root = try {
            Json.parseToJsonElement(text).jsonObject
        } catch (e: Exception) {
            return Outcome(null, listOf("The backup text could not be read back as JSON."))
        }
        val groups = (root["nodes"] as? JsonObject) ?: return Outcome(null, listOf("The backup has no nodes."))
        val inFile = groups.mapValues { (it.value as? JsonArray)?.size ?: 0 }
        val relsInFile = (root["relationships"] as? JsonArray)?.size ?: 0
        val nodesInFile = inFile.values.sum()

        val liveNodes = count(graph, "MATCH (n) RETURN count(n) AS c")
        val liveRels = count(graph, "MATCH ()-[r]->() RETURN count(r) AS c")
        if (liveNodes != nodesInFile) problems += "The file has $nodesInFile nodes; the database has $liveNodes."
        if (liveRels != relsInFile) problems += "The file has $relsInFile relationships; the database has $liveRels."

        val live = graph.run("MATCH (n) WITH labels(n) AS l, count(*) AS c RETURN l, c")
        val li = live.fields.indexOf("l"); val ci = live.fields.indexOf("c")
        val perLabel = live.rows.associate { row ->
            ((row[li] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.sorted()?.joinToString("+") ?: "") to
                ((row[ci] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0)
        }
        for ((label, c) in perLabel) if ((inFile[label] ?: 0) != c) problems += "$label: ${inFile[label] ?: 0} in the file, $c in the database."
        for ((label, c) in inFile) if (label !in perLabel && c > 0) problems += "$label: $c in the file, none in the database."

        // Every property: how many nodes of each label carry each key, in the file and in the database. A value the exporter could not turn into text
        // (it arrives as an object) is a loss too.
        val liveProps = graph.run("MATCH (n) UNWIND keys(n) AS k WITH labels(n) AS l, k, count(*) AS c RETURN l, k, c")
        val pl = liveProps.fields.indexOf("l"); val pk = liveProps.fields.indexOf("k"); val pc = liveProps.fields.indexOf("c")
        val liveKeys = HashMap<String, Int>()
        for (row in liveProps.rows) {
            val label = (row[pl] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.sorted()?.joinToString("+") ?: ""
            liveKeys["$label.${(row[pk] as? JsonPrimitive)?.contentOrNull}"] = (row[pc] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        }
        val fileKeys = HashMap<String, Int>()
        var unreadable = 0
        for ((label, list) in groups) for (node in (list as? JsonArray).orEmpty()) {
            val props = (node as? JsonObject)?.get("props") as? JsonObject ?: continue
            for ((k, v) in props) {
                if (v is JsonObject) { unreadable++; continue }
                if (v is kotlinx.serialization.json.JsonNull) continue
                fileKeys["$label.$k"] = (fileKeys["$label.$k"] ?: 0) + 1
            }
        }
        if (unreadable > 0) problems += "$unreadable property values could not be written as text (a type the exporter does not know)."
        for ((key, c) in liveKeys) if ((fileKeys[key] ?: 0) != c) problems += "$key: ${fileKeys[key] ?: 0} in the file, $c in the database."
        for ((key, c) in fileKeys) if (key !in liveKeys) problems += "$key: $c in the file, none in the database."

        // The same for relationships: how many of each type, and how many properties of each key.
        val liveRelTypes = graph.run("MATCH ()-[r]->() WITH type(r) AS t, count(*) AS c RETURN t, c")
        val fileRelTypes = (root["relationships"] as? JsonArray).orEmpty().groupingBy { (it.jsonArray.getOrNull(0) as? JsonPrimitive)?.contentOrNull ?: "" }.eachCount()
        val ti = liveRelTypes.fields.indexOf("t"); val tc = liveRelTypes.fields.indexOf("c")
        val liveTypes = liveRelTypes.rows.associate { ((it[ti] as? JsonPrimitive)?.contentOrNull ?: "") to ((it[tc] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0) }
        for ((t, c) in liveTypes) if ((fileRelTypes[t] ?: 0) != c) problems += "$t relationships: ${fileRelTypes[t] ?: 0} in the file, $c in the database."
        val liveRelProps = (graph.run("MATCH ()-[r]->() UNWIND keys(r) AS k RETURN count(k) AS c").first("c") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        val fileRelProps = (root["relationships"] as? JsonArray).orEmpty().sumOf { ((it.jsonArray.getOrNull(3) as? JsonObject)?.count { e -> e.value !is kotlinx.serialization.json.JsonNull }) ?: 0 }
        if (liveRelProps != fileRelProps) problems += "Relationship properties: $fileRelProps in the file, $liveRelProps in the database."

        // Every relationship must point at nodes that are in the file.
        val refs = groups.values.flatMap { (it as? JsonArray).orEmpty() }.mapNotNull { ((it as? JsonObject)?.get("ref") as? JsonPrimitive)?.contentOrNull }.toSet()
        val dangling = (root["relationships"] as? JsonArray).orEmpty().count { r ->
            val a = r.jsonArray; (a.getOrNull(1) as? JsonPrimitive)?.contentOrNull !in refs || (a.getOrNull(2) as? JsonPrimitive)?.contentOrNull !in refs
        }
        if (dangling > 0) problems += "$dangling relationships point at nodes that are not in the file."

        if (expectConvertible) {
            try {
                val plan = MemoryConvert.plan(text, "2000-01-01T00:00Z")
                if (plan.sourceNodes != nodesInFile) problems += "The converter reads ${plan.sourceNodes} of the file's $nodesInFile nodes."
            } catch (e: ConvertException) {
                problems += "The converter cannot read this file: ${e.message}"
            }
        }
        return Outcome(if (problems.isEmpty()) Verified(nodesInFile, relsInFile, inFile) else null, problems)
    }

    private suspend fun count(graph: GraphStore, cypher: String): Int = (graph.run(cypher).first("c") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: -1

    private fun JsonArray?.orEmpty() = this ?: JsonArray(emptyList())
}
