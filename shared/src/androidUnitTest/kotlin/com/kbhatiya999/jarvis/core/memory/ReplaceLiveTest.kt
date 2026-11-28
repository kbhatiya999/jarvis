package com.kbhatiya999.jarvis.core.memory

import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Replacing a database in place, end to end, on a **disposable** real Neo4j 5 (same switches as [LiveNeo4jTest]; it wipes the database): the
 * earlier layout is loaded (the invented export, or with JARVIS_IMPORT_EXPORT_FILE the real one, plus a private Event and the skill's own nodes the
 * real export never had), then the complete backup, every refusal of the erase, the erase, set-up, the conversion, the loss checks (and that they
 * catch a loss), and the removal of the staged copy. Prints counts only, never text.
 */
class ReplaceLiveTest {
    private val url = System.getenv("JARVIS_NEO4J_TEST_URL")
    private val user = System.getenv("JARVIS_NEO4J_TEST_USER") ?: "neo4j"
    private val password = System.getenv("JARVIS_NEO4J_TEST_PASSWORD") ?: ""
    private val now = "2026-11-29T09:00:00+05:30"

    private fun obj(vararg p: Pair<String, Any?>) = json(p.toMap()) as JsonObject

    private suspend fun GraphStore.count(cypher: String): Int = (run(cypher).first("c") as JsonPrimitive).content.toInt()

    /** An empty database with the earlier layout's constraints and indexes, as the live Aura has them. */
    private suspend fun oldDatabase(): GraphStore? {
        if (url.isNullOrBlank()) { println("ReplaceLiveTest skipped: JARVIS_NEO4J_TEST_URL is not set"); return null }
        val local = Regex("^https?://(localhost|127\\.0\\.0\\.1|\\[::1])([:/]|$)").containsMatchIn(url)
        check(local || System.getenv("JARVIS_NEO4J_TEST_WIPE") == "yes") { "refusing to wipe a non-local database" }
        val g = Neo4jClient(HttpClient()) { Neo4jConnection(url, user, password) }
        g.run("MATCH (n) DETACH DELETE n", write = true)
        for (c in g.run("SHOW CONSTRAINTS YIELD name RETURN name").strings("name")) g.run("DROP CONSTRAINT `$c` IF EXISTS", write = true)
        for (i in g.run("SHOW INDEXES YIELD name, type WHERE type <> 'LOOKUP' RETURN name").strings("name")) g.run("DROP INDEX `$i` IF EXISTS", write = true)
        for ((name, label, prop) in listOf(
            Triple("contact_name", "Contact", "name"), Triple("event_id", "Event", "id"), Triple("event_key", "Event", "key"), Triple("fact_id", "Fact", "id"),
            Triple("intention_id", "Intention", "id"), Triple("item_id", "Item", "id"), Triple("jarvisconfig_version", "JarvisConfig", "version"),
            Triple("migration_id", "Migration", "id"), Triple("nudge_id", "Nudge", "id"), Triple("person_id", "Person", "id"),
            Triple("resolution_id", "Resolution", "id"), Triple("sphere_name", "Sphere", "name"), Triple("store_name", "Store", "name"), Triple("topic_name", "Topic", "name"),
        )) g.run("CREATE CONSTRAINT $name IF NOT EXISTS FOR (n:$label) REQUIRE n.$prop IS UNIQUE", write = true)
        g.run("CREATE INDEX event_type_at IF NOT EXISTS FOR (n:Event) ON (n.type, n.at)", write = true)
        g.run("CREATE FULLTEXT INDEX recall_text IF NOT EXISTS FOR (n:Event|Fact|Intention) ON EACH [n.text, n.statement]", write = true)
        return g
    }

    /** The export's nodes and links, created as they were: the label groups, the properties as they are, no `Legacy`, no new layout. */
    private suspend fun load(g: GraphStore, exportText: String) {
        val root = Json.parseToJsonElement(exportText).jsonObject
        for ((labelKey, list) in root["nodes"]!!.jsonObject) {
            val labels = labelKey.split('+').joinToString(":") { "`$it`" }
            // The earlier export wrote a Cypher DATE as {} (a bug in the exporter, fixed since): drop those and set the real value back below.
            val clean = list.jsonArray.map { n ->
                val o = n.jsonObject
                JsonObject(o + ("props" to JsonObject(o["props"]!!.jsonObject.filterValues { it !is JsonObject })))
            }
            for (page in clean.chunked(100)) {
                g.run("UNWIND \$rows AS r CREATE (n:$labels) SET n = r.props SET n._ref = r.ref", JsonObject(mapOf("rows" to JsonArray(page))), write = true)
            }
        }
        val byType = root["relationships"]!!.jsonArray.groupBy { it.jsonArray[0].jsonPrimitive().content }
        for ((type, rels) in byType) {
            val rows = rels.map { obj("a" to it.jsonArray[1].jsonPrimitive().content, "b" to it.jsonArray[2].jsonPrimitive().content, "p" to (it.jsonArray.getOrNull(3) ?: JsonObject(emptyMap()))) }
            for (page in rows.chunked(200)) {
                g.run("UNWIND \$rows AS r MATCH (a {_ref: r.a}), (b {_ref: r.b}) CREATE (a)-[x:`$type`]->(b) SET x = r.p", JsonObject(mapOf("rows" to JsonArray(page))), write = true)
            }
        }
        g.run("MATCH (n) REMOVE n._ref", write = true)
        // the real memory Event's two DATE values, as read from the live database (read-only) on 2026-11-28
        g.run("MATCH (e:Event {type: 'memory'}) WHERE e.when_text IS NOT NULL AND e.when_from IS NULL SET e.when_from = date('2026-11-24'), e.when_to = date('2026-11-24')", write = true)
    }

    private fun kotlinx.serialization.json.JsonElement.jsonPrimitive() = this as JsonPrimitive

    @Test fun theBackupCheckCatchesAValueTheExporterCouldNotWrite() = runBlocking {
        val g = oldDatabase() ?: return@runBlocking
        g.run("CREATE (:Event {id: 'e1', type: 'memory', text: 'once', at: datetime('2026-11-20T10:00:00+05:30'), when_from: date('2026-11-24'), when_to: date('2026-11-25')})-[:ABOUT {role: 'x'}]->(:Intention {id: 'i1', text: 't', status: 'active'})", write = true)
        val export = MemoryExport.run(g, includePrivate = true, exportedAt = "now", includeSystem = true)
        assertTrue(export.json.contains("\"when_from\": \"2026-11-24\"") || export.json.contains("\"when_from\":\"2026-11-24\""), "a Cypher DATE is written as text")
        assertTrue(BackupCheck.verify(g, export.json).ok, BackupCheck.verify(g, export.json).problems.toString())
        val broken = export.json.replace("\"2026-11-24\"", "{}")
        val problems = BackupCheck.verify(g, broken).problems
        assertTrue(problems.any { it.contains("could not be written as text") }, "$problems")
        val dropped = export.json.replace(Regex("\"role\": ?\"x\""), "")
        assertFalse(BackupCheck.verify(g, dropped).ok, "a relationship property that is missing is found")
    }

    @Test fun theWholeReplaceFlowOnARealNeo4j() = runBlocking {
        val g = oldDatabase() ?: return@runBlocking
        val real = System.getenv("JARVIS_IMPORT_EXPORT_FILE")?.takeIf { it.isNotBlank() && File(it).exists() }
        val fileText = real?.let { File(it).readText() } ?: SyntheticExport.build().first.text()
        load(g, fileText)
        // what the export never had: the skill's own nodes and a private item
        g.run(
            "CREATE (:JarvisConfig {version: 9, instructions: 'the old skill'}), (:Migration {id: 'm-1'}), " +
                "(:Event {id: 'pv-1', type: 'said', text: 'a private thing', at: '2026-11-20T10:00:00+05:30', visibility: 'private', private: true})",
            write = true,
        )
        val systemNodes = g.count("MATCH (n) WHERE n:JarvisConfig OR n:Migration RETURN count(n) AS c")
        val liveNodes = g.count("MATCH (n) RETURN count(n) AS c"); val liveRels = g.count("MATCH ()-[r]->() RETURN count(r) AS c")
        assertEquals(MemorySchema.Layout.OLD, MemorySchema.state(g).layout)

        // 1. the backup: a copy without private items is not complete; the complete one is read back and matches
        val partial = MemoryExport.run(g, includePrivate = false, exportedAt = "now")
        assertFalse(partial.complete, "left out ${partial.leftOut}")
        val export = MemoryExport.run(g, includePrivate = true, exportedAt = "now", includeSystem = true)
        assertTrue(export.complete && export.nodes == liveNodes && export.relationships == liveRels, "${export.nodes} of $liveNodes, ${export.relationships} of $liveRels")
        val verified = BackupCheck.verify(g, export.json)
        assertTrue(verified.ok, verified.problems.toString())
        assertFalse(BackupCheck.verify(g, partial.json).ok, "a partial copy fails the read-back")

        // 2. every refusal of the erase (a snapshot is not one of them: it is optional), and nothing is touched by any of them
        val good = MemoryErase.Gates(export.nodes.toLong(), export.relationships.toLong(), true)
        val typed = liveNodes.toString()
        for ((why, outcome) in listOf(
            "no complete backup" to MemoryErase.run(g, MemoryErase.Gates(0, 0, false), typed),
            "wrong number typed" to MemoryErase.run(g, good, "12"),
            "a stale backup" to MemoryErase.run(g, MemoryErase.Gates(export.nodes.toLong() - 1, export.relationships.toLong(), true), typed),
        )) assertFalse(outcome.ok, "$why: ${outcome.message}")
        g.run("CREATE (:Event {id: 'late-1', type: 'said', text: 'written after the backup'})", write = true)
        assertFalse(MemoryErase.run(g, good, (liveNodes + 1).toString()).ok, "something was written after the backup")
        g.run("MATCH (n:Event {id: 'late-1'}) DELETE n", write = true)
        assertEquals(liveNodes, g.count("MATCH (n) RETURN count(n) AS c"), "the refusals changed nothing")

        // 3. the erase
        val erased = MemoryErase.run(g, good, typed)
        assertTrue(erased.ok, erased.message)
        assertEquals(0, g.count("MATCH (n) RETURN count(n) AS c"))
        val names = g.run("SHOW CONSTRAINTS YIELD name RETURN name").strings("name") + g.run("SHOW INDEXES YIELD name RETURN name").strings("name")
        assertTrue(names.none { it in setOf("intention_id", "fact_id", "sphere_name", "topic_name", "recall_text", "migration_id") }, "the earlier layout's schema is gone: $names")
        assertTrue("event_id" in names && "person_id" in names, "what the new layout shares is kept: $names")
        assertEquals(MemorySchema.Layout.EMPTY, MemorySchema.state(g).layout)

        // 4. set up and convert the backup
        MemorySchema.apply(g)
        assertEquals(ConvertReadiness.Ready, MemoryConvert.readiness(g))
        val plan = MemoryConvert.plan(export.json, now)
        val report = MemoryConvert.run(g, plan, now) { }
        println("REPLACE: ${plan.sourceNodes} nodes / ${plan.sourceRelationships} links staged ${report.staged}/${report.stagedLinks}; drafted ${plan.totalNodes}; accounted ${report.accounted}; marked ${plan.flagged}")
        println("REPLACE problems: ${report.problems}")
        println("REPLACE integrity violations: ${report.violations.map { it.name + " " + it.violations.take(5) }}")
        println("REPLACE losses: ${report.losses.map { it.name + " " + it.violations.take(5) }}  advisories: ${report.advisories.map { it.name + " " + it.violations.size }}")
        assertTrue(report.ok, "problems=${report.problems} integrity=${report.violations.map { it.name + it.violations.take(3) }} losses=${report.losses.map { it.name + it.violations.take(5) }}")
        assertEquals(plan.sourceNodes, report.staged); assertEquals(plan.sourceNodes, report.accounted)
        assertEquals(1, g.count("MATCH (e:Event {id: 'pv-1'}) WHERE e.visibility = 'private' RETURN count(e) AS c"), "a private item stays private")
        assertEquals(systemNodes, g.count("MATCH (l:Legacy) WHERE l.kind IN ['JarvisConfig', 'Migration'] AND l.handled_as = 'staging only' RETURN count(l) AS c"), "the skill's own nodes are kept in staging")

        // 5. the loss checks catch a loss, and the staged copy is not removed while there is one
        g.run("MATCH (l:Legacy)-[b:BECAME]->(n:Task) WITH l, b LIMIT 1 SET l.tmp_ref = l.ref DELETE b", write = true)
        assertTrue(ConversionChecks.run(g).first { it.name == "every old item is accounted for" }.violations.size == 1)
        assertFalse(MemoryConvert.retireStaging(g).ok, "an item with no draft stops the removal")
        g.run("MATCH (l:Legacy) WHERE l.tmp_ref IS NOT NULL MATCH (n:Task {id: l.old_id}) MERGE (l)-[:BECAME {how: 'restored'}]->(n) REMOVE l.tmp_ref", write = true)
        val victim = g.run("MATCH (n:Principle) WHERE n.title IS NOT NULL AND n.convert_review <> 'secret' RETURN n.id AS id, n.title AS title, n.body AS body LIMIT 1")
        val vid = victim.strings("id").first(); val vtitle = victim.strings("title").first(); val vbody = victim.strings("body").firstOrNull()
        g.run("MATCH (n:Principle {id: \$id}) SET n.title = 'x', n.body = null", obj("id" to vid), write = true)
        assertTrue(ConversionChecks.run(g).first { it.name == "every old text, name and key is carried" }.violations.any { it.contains("old_statement") }, "a dropped text is found")
        assertFalse(MemoryConvert.retireStaging(g).ok)
        g.run("MATCH (n:Principle {id: \$id}) SET n.title = \$t, n.body = \$b", obj("id" to vid, "t" to vtitle, "b" to vbody), write = true)
        assertTrue(ConversionChecks.run(g).none { !it.ok && it.blocking }, "put back, the checks pass again")

        // 6. the staged copy is retired, and the new graph stands on its own
        val retired = MemoryConvert.retireStaging(g)
        assertTrue(retired.ok, retired.message)
        assertEquals(0, g.count("MATCH (l:Legacy) RETURN count(l) AS c"))
        assertTrue(IntegrityChecks.run(g).all { it.ok }, IntegrityChecks.run(g).filter { !it.ok }.joinToString { it.name })
    }
}
