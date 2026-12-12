package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Empties a database that holds the earlier Jarvis memory so the new layout can be set up in it, and only then. The one place in the app that
 * deletes data, so every gate is checked here, against the database itself, not against what the screen believes:
 *
 * - a **complete** backup file was made and read back against the database ([BackupCheck]);
 * - the database is still exactly what that backup holds (the same node and relationship counts): if anything was written since, it must be backed up again;
 * - the database is the earlier layout (not empty, not already set up, not something else);
 * - the person typed the number of nodes that will be erased.
 *
 * An Aura snapshot is recommended, not required (the app cannot see one, and a Free instance may not offer one): without it the backup file is the only copy, and
 * the way back is to convert it again, not to restore the earlier layout. It deletes by Cypher, never by deleting the instance, so a snapshot that exists survives. The old layout's constraints
 * and indexes (on labels the new layout does not use) are dropped too, so the database is clean.
 */
object MemoryErase {
    class Gates(val backupNodes: Long, val backupRelationships: Long, val backupComplete: Boolean)

    class Outcome(val ok: Boolean, val message: String)

    private const val MAX_NODES = 20_000L
    private val SAFE_NAME = Regex("^[A-Za-z0-9_]+$")

    suspend fun run(graph: GraphStore, gates: Gates, typed: String, progress: (String) -> Unit = {}): Outcome {
        if (!gates.backupComplete || gates.backupNodes <= 0) return refuse("Make the complete backup first (with private items), and let the app check it.")
        val state = try { MemorySchema.state(graph) } catch (e: GraphException) { return refuse("Could not look at the database: ${e.message}") }
        if (state.layout != MemorySchema.Layout.OLD) {
            return refuse(
                when (state.layout) {
                    MemorySchema.Layout.EMPTY -> "The database is already empty."
                    MemorySchema.Layout.JARVIS -> "The database is already set up for the new layout. Nothing is erased from it."
                    else -> "This database holds something that is not your earlier Jarvis memory. The app does not erase it."
                },
            )
        }
        if (state.nodes > MAX_NODES) return refuse("The database has ${state.nodes} nodes, more than the app will erase in one go.")
        val rels = (graph.run("MATCH ()-[r]->() RETURN count(r) AS c").first("c") as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: -1L
        if (state.nodes != gates.backupNodes || rels != gates.backupRelationships) {
            return refuse("The database changed after the backup: it has ${state.nodes} nodes and $rels relationships, the backup has ${gates.backupNodes} and ${gates.backupRelationships}. Make the backup again.")
        }
        if (typed.trim() != state.nodes.toString()) return refuse("Type the number of nodes to be erased (${state.nodes}) to confirm.")

        return try {
            progress("Erasing ${state.nodes} nodes")
            graph.run("MATCH (n) DETACH DELETE n", write = true)
            val left = (graph.run("MATCH (n) RETURN count(n) AS c").first("c") as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: -1L
            if (left != 0L) return Outcome(false, "$left nodes are still in the database. Nothing else was changed; run it again.")
            progress("Dropping the earlier layout's constraints and indexes")
            val dropped = dropOldSchema(graph)
            Outcome(true, "The database is empty (${state.nodes} nodes erased" + if (dropped.isEmpty()) ")." else "; dropped ${dropped.size} old constraints and indexes).")
        } catch (e: GraphException) {
            Outcome(false, "Stopped: ${e.message}. Check the database before doing anything else.")
        }
    }

    private fun refuse(why: String) = Outcome(false, why)

    /** Drops constraints and indexes that are about any label the new layout does not use (the earlier layout's). Returns their names. */
    private suspend fun dropOldSchema(graph: GraphStore): List<String> {
        val keep = MemorySchema.labels.toSet() + setOf("Want", "Legacy")
        fun oldOnly(r: QueryResult): List<String> {
            val n = r.fields.indexOf("name"); val l = r.fields.indexOf("labelsOrTypes")
            return r.rows.mapNotNull { row ->
                val name = (row[n] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val labels = (row[l] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
                name.takeIf { SAFE_NAME.matches(it) && labels.isNotEmpty() && labels.any { x -> x !in keep } }
            }
        }
        val constraints = oldOnly(graph.run("SHOW CONSTRAINTS YIELD name, labelsOrTypes RETURN name, labelsOrTypes"))
        for (c in constraints) graph.run("DROP CONSTRAINT `$c` IF EXISTS", write = true)
        val indexes = oldOnly(graph.run("SHOW INDEXES YIELD name, type, labelsOrTypes WHERE type <> 'LOOKUP' RETURN name, labelsOrTypes"))
        for (i in indexes) graph.run("DROP INDEX `$i` IF EXISTS", write = true)
        return constraints + indexes
    }
}
