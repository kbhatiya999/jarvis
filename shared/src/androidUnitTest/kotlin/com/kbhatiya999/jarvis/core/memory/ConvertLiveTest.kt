package com.kbhatiya999.jarvis.core.memory

import io.ktor.client.HttpClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The app's part of the conversion, and the Gemini skill's `convert` commands, on a **disposable** real Neo4j 5 (same switches as [LiveNeo4jTest];
 * it wipes the database). The invented export; with JARVIS_IMPORT_EXPORT_FILE=<a real export> also that file, printing counts and ids only.
 * The whole replace-in-place flow is in [ReplaceLiveTest].
 */
class ConvertLiveTest {
    private val url = System.getenv("JARVIS_NEO4J_TEST_URL")
    private val user = System.getenv("JARVIS_NEO4J_TEST_USER") ?: "neo4j"
    private val password = System.getenv("JARVIS_NEO4J_TEST_PASSWORD") ?: ""
    private val now = "2026-11-29T09:00:00+05:30"

    private suspend fun fresh(): GraphStore? {
        if (url.isNullOrBlank()) { println("ConvertLiveTest skipped: JARVIS_NEO4J_TEST_URL is not set"); return null }
        val local = Regex("^https?://(localhost|127\\.0\\.0\\.1|\\[::1])([:/]|$)").containsMatchIn(url)
        check(local || System.getenv("JARVIS_NEO4J_TEST_WIPE") == "yes") { "refusing to wipe a non-local database" }
        val graph = Neo4jClient(HttpClient()) { Neo4jConnection(url, user, password) }
        graph.run("MATCH (n) DETACH DELETE n", write = true)
        MemorySchema.apply(graph)
        return graph
    }

    private suspend fun GraphStore.count(cypher: String): Int = (run(cypher).first("c") as JsonPrimitive).content.toInt()

    private fun template(prefix: String, kind: String? = null): String {
        val line = SkillText.convertSection().lines().first { it.startsWith(prefix) }
        return line.substringAfter(": ").substringBefore("   (").let { if (kind != null) it.replace("<Kind>", kind) else it }
    }

    private fun params(vararg p: Pair<String, Any?>) = json(p.toMap() + ("tz" to "Asia/Kolkata")) as JsonObject

    @Test fun theInventedExportConvertsAndPassesEveryCheck() = runBlocking {
        val graph = fresh() ?: return@runBlocking
        val plan = MemoryConvert.plan(SyntheticExport.build().first.text(), now)
        assertEquals(ConvertReadiness.Ready, MemoryConvert.readiness(graph))
        val report = MemoryConvert.run(graph, plan, now) { }
        assertTrue(report.ok, "problems=${report.problems} violations=${report.violations.map { it.name + " " + it.violations }} losses=${report.losses.map { it.name + " " + it.violations }}")
        assertEquals(IntegrityChecks.all.size, report.checks.size); assertEquals(ConversionChecks.all.size, report.conversionChecks.size)

        assertEquals(plan.sourceNodes, graph.count("MATCH (l:Legacy) RETURN count(l) AS c"))
        assertEquals(plan.sourceRelationships, graph.count("MATCH (:Legacy)-[k:LEGACY_LINK]->(:Legacy) RETURN count(k) AS c"))
        assertEquals(plan.totalNodes, graph.count("MATCH (n) WHERE n.converted_from IS NOT NULL RETURN count(n) AS c"))
        assertEquals(plan.flagged.values.sum(), graph.count("MATCH (n) WHERE n.convert_review IS NOT NULL RETURN count(n) AS c"))
        assertEquals(plan.archived, graph.count("MATCH (n)-[:IN]->(:Archive) RETURN count(n) AS c"))

        // what only a real database can say: datetimes are datetimes, homes and archive moves are where they should be
        assertEquals(1, graph.count("MATCH (n:Task:Want:Note {id: 'int-bank'}) WHERE n.done_at.epochMillis = datetime('2026-11-20T10:00:00.123+05:30').epochMillis AND n.status = 'done' RETURN count(n) AS c"))
        assertEquals(1, graph.count("MATCH (n:Obstacle:Note {id: 'fact-phone'})-[:IN]->(:Area {id: 'work'}) RETURN count(n) AS c"))
        assertEquals(1, graph.count("MATCH (n:Obstacle {id: 'fact-old'})-[r:IN]->(:Archive) WHERE r.from = 'home' AND r.at IS NOT NULL RETURN count(n) AS c"))
        assertEquals(1, graph.count("MATCH (n:Task {id: 'int-bike'}) WHERE NOT (n)-[:IN]->() RETURN count(n) AS c"), "the multi-sphere one waits in the inbox")
        assertEquals(1, graph.count("MATCH (q:Quote {id: 'ev-purchase'})-[:USES {role: 'item'}]->(:Thing {title: 'Memory card'}) WHERE q.unit_price = 25.4375 RETURN count(q) AS c"))
        assertEquals(1, graph.count("MATCH (p:Person {id: 'me'}) WHERE p.name = 'Asha Test' AND p.created_at IS NOT NULL RETURN count(p) AS c"), "the profile landed on the seeded Person and kept its created_at")
        assertEquals(1, graph.count("MATCH (n:Principle {id: 'fact-value'}) WHERE n.visibility = 'private' RETURN count(n) AS c"))
        assertEquals(1, graph.count("MATCH (e:Event {id: 'ev-said'}) WHERE e.visibility = 'private' RETURN count(e) AS c"), "its source Event is raised to match")
        assertEquals(1, graph.count("MATCH (:Legacy {old_id: 'item-card'})-[:BECAME]->(t:Thing) WHERE t.old_site = 'mart.example/cards' AND t.old_do_not_surface = true RETURN count(t) AS c"))

        // a second run is refused; a run that was cut short carries on without duplicating anything
        assertEquals(ConvertReadiness.AlreadyConverted, MemoryConvert.readiness(graph))
        assertFalse(MemoryConvert.run(graph, plan, now).completed)
        val nodes = graph.count("MATCH (n) RETURN count(n) AS c"); val rels = graph.count("MATCH ()-[r]->() RETURN count(r) AS c")
        graph.run("MATCH (e:Event {id: '${MemoryConvert.CONVERT_EVENT}'}) REMOVE e.done_at", write = true)
        assertTrue(MemoryConvert.readiness(graph) is ConvertReadiness.Resume)
        assertTrue(MemoryConvert.run(graph, plan, now).ok)
        assertEquals(nodes, graph.count("MATCH (n) RETURN count(n) AS c"), "no node was duplicated")
        assertEquals(rels, graph.count("MATCH ()-[r]->() RETURN count(r) AS c"), "no link was duplicated")
    }

    @Test fun theConvertCommandsFormTheDataAndLoseNothing() = runBlocking {
        val graph = fresh() ?: return@runBlocking
        val plan = MemoryConvert.plan(SyntheticExport.build().first.text(), now)
        assertTrue(MemoryConvert.run(graph, plan, now).ok)
        val total = plan.flagged.values.sum()

        val status = graph.run(template("CONVERT STATUS:"))
        assertEquals(total, status.rows.sumOf { (it[status.fields.indexOf("c")] as JsonPrimitive).content.toInt() })
        val batch = graph.run(template("CONVERT BATCH:"))
        assertEquals(15, batch.rows.size, "15 at a time")
        val why = batch.strings("why")
        assertEquals(why.sortedBy { ConvertPlanner.PRIORITY.indexOf(it) }, why, "the most urgent kinds come first: $why")
        val source = batch.rows.first()[batch.fields.indexOf("source")] as JsonArray
        assertTrue(source.single().jsonObject.keys.all { it.startsWith("old_") || it == "ref" || it == "kind" }, "the original comes with every property: $source")
        assertTrue(batch.rows.all { (it[batch.fields.indexOf("source_links")] as JsonArray).size == 1 }, "and its links")
        assertEquals(0, graph.run(template("CONVERT CHECK:")).rows.size, "the check starts clean")

        suspend fun write(cypher: String, vararg p: Pair<String, Any?>) = graph.run(cypher, params(*p), write = true).also { assertTrue(it.rows.isNotEmpty(), "no rows: $cypher") }
        suspend fun ref(oldId: String) = graph.run("MATCH (l:Legacy {old_id: \$id}) RETURN l.ref AS r", params("id" to oldId)).strings("r").single()

        // the secrets: both really are secrets, so they stay withheld, and the person has been told
        write(template("CONVERT EDIT:"), "items" to listOf(mapOf("id" to "fact-pwd", "props" to mapOf("secret_reviewed" to true)), mapOf("id" to "ev-leak", "props" to mapOf("secret_reviewed" to true))))
        // the Areas are formed: a real standard and charter, and a sub-area
        write(template("CONVERT EDIT:"), "items" to listOf(mapOf("id" to "work", "props" to mapOf("standard" to "Work is delivered calmly", "charter" to "the job and its people"))))
        write(template("CONVERT AREA:"), "slug" to "garage", "title" to "Garage", "standard" to "The garage is usable", "charter" to "tools, storage, repairs", "visibility" to "normal", "parent" to "home")
        write(template("CONVERT REHOME:"), "moves" to listOf(mapOf("id" to "int-bike", "home" to "health"), mapOf("id" to "int-tidy", "home" to "garage")))
        // kinds: a standing value, a routine, a goal with an end
        write(template("CONVERT RETYPE:", "Principle:Note"), "id" to "int-calm", "props" to mapOf("kind" to "value", "strength" to 0.7))
        write(template("CONVERT RETYPE:", "Routine:Want"), "id" to "int-prep", "props" to mapOf("status" to "active", "days" to listOf(1, 3, 5)))
        write(template("CONVERT PROJECT:"), "id" to "int-long", "outcome" to "Cook ten dishes by June")
        // a retype of something with a due date and a nudge time, and an edit of something with its own updated date: the originals must survive both
        write(template("CONVERT RETYPE:", "Principle:Note"), "id" to "int-form", "props" to mapOf("kind" to "value", "strength" to 0.5))
        write(template("CONVERT EDIT:"), "items" to listOf(mapOf("id" to "res-timer", "props" to mapOf("body" to "Use a timer for focus blocks. Reviewed with Gemini."))))
        // derive a Lesson from the feeling the old memory only noted, from the same original
        write(template("CONVERT CREATE:", "Lesson:Note"), "source" to ref("ev-obs"), "home" to "health", "title" to "Heavy lunches fog the afternoon", "body" to "Brain fog after lunch (feeling: foggy)", "visibility" to "normal", "props" to mapOf("feeling" to "foggy"), "event" to "ev-obs")
        // a duplicate folded into the better note
        write(template("CONVERT EDIT:"), "items" to listOf(mapOf("id" to "fact-value", "props" to mapOf("body" to "I value rest. Also: I like quiet mornings."))))
        write(template("CONVERT FOLD:"), "keep" to "fact-value", "old" to "fact-pref")
        // everything else is kept as drafted, a batch at a time
        var rounds = 0
        while (true) {
            val next = graph.run(template("CONVERT BATCH:"))
            if (next.rows.isEmpty()) break
            graph.run(template("CONVERT KEEP:"), params("ids" to next.strings("id")), write = true)
            assertTrue(++rounds < 10)
        }

        assertEquals(0, graph.count("MATCH (n) WHERE n.convert_review IS NOT NULL RETURN count(n) AS c"))
        assertEquals(1, graph.count("MATCH (n:Principle:Note {id: 'int-calm'}) WHERE NOT n:Want AND n.status IS NULL AND n.kind = 'value' AND (n)-[:FROM]->(:Event) RETURN count(n) AS c"))
        assertEquals(1, graph.count("MATCH (n:Routine:Want:Note {id: 'int-prep'}) WHERE NOT n:Task AND n.days = [1, 3, 5] RETURN count(n) AS c"))
        assertEquals(1, graph.count("MATCH (n:Project:Want {id: 'int-long'})-[:SERVES]->(:Area {id: 'home'}) WHERE NOT n:Note AND n.outcome IS NOT NULL AND NOT (n)-[:IN]->() RETURN count(n) AS c"))
        assertEquals(1, graph.count("MATCH (:Legacy {old_id: 'ev-obs'})-[:BECAME]->(l:Lesson)-[:FROM]->(:Event {id: 'ev-obs'}) WHERE (l)-[:IN]->(:Area {id: 'health'}) RETURN count(l) AS c"))
        assertEquals(1, graph.count("MATCH (:Principle {id: 'fact-value'})-[:SUPERSEDES]->(o:Principle {id: 'fact-pref'})-[:IN]->(:Archive) RETURN count(o) AS c"))
        assertEquals(1, graph.count("MATCH (:Legacy {old_id: 'fact-pref'})-[:BECAME]->(k:Principle {id: 'fact-value'}) RETURN count(k) AS c"), "what was folded is accounted to where it went")
        assertEquals(1, graph.count("MATCH (:Area {id: 'garage'})-[:PART_OF]->(:Area {id: 'home'}) RETURN count(*) AS c"))
        assertEquals(1, graph.count("MATCH (n:Task {id: 'int-tidy'})-[:IN]->(:Area {id: 'garage'}) RETURN count(n) AS c"))

        // nothing was lost, by the model's own check and the app's, and the integrity checks still hold
        assertEquals(0, graph.run(template("CONVERT CHECK:")).rows.size)
        val losses = ConversionChecks.run(graph).filter { !it.ok && it.blocking }
        assertTrue(losses.isEmpty(), losses.joinToString { it.name + " " + it.violations.take(5) })
        val broken = IntegrityChecks.run(graph).filter { !it.ok }
        assertTrue(broken.isEmpty(), broken.joinToString { it.name + " " + it.violations.take(5) })
        assertTrue(MemoryConvert.retireStaging(graph).ok)
        assertEquals(0, graph.count("MATCH (l:Legacy) RETURN count(l) AS c"))
    }

    /** What kb's first real run lost: an edit overwrote `updated_at`, and a retype removed a nudge time. The check found both; the app and a template put them back. */
    @Test fun aLostDateIsFoundAndPutBack() = runBlocking {
        val graph = fresh() ?: return@runBlocking
        assertTrue(MemoryConvert.run(graph, MemoryConvert.plan(SyntheticExport.build().first.text(), now), now).ok)
        graph.run("MATCH (n:Protocol {id: 'res-timer'}) SET n.updated_at = datetime('2026-11-28T09:00:00+05:30')", write = true)
        graph.run("MATCH (n:Task {id: 'int-form'}) SET n.next_nudge_at = null", write = true)
        val flagged = ConversionChecks.run(graph).first { it.name == "every old date is carried" }.violations
        assertEquals(2, flagged.size, flagged.toString())
        assertTrue(flagged.any { it.endsWith("old_updated_at") } && flagged.any { it.endsWith("old_next_action_at") })
        val models = graph.run(template("CONVERT CHECK:"))
        assertEquals(2, models.strings("problem").count { it == "date missing" }, "the model's own check lists them too: ${models.rows}")

        // the template puts one back
        val ref = graph.run("MATCH (l:Legacy {old_id: 'res-timer'}) RETURN l.ref AS r").strings("r").single()
        graph.run(template("CONVERT RESTORE:").replace("<name>", "updated_at"), params("ref" to ref, "id" to "res-timer"), write = true)
        assertEquals(1, ConversionChecks.run(graph).first { it.name == "every old date is carried" }.violations.size)
        // the app puts back the rest, and changes nothing else
        val before = graph.count("MATCH (n) RETURN count(n) AS c")
        assertEquals(1, ConversionChecks.restoreCarried(graph))
        assertEquals(before, graph.count("MATCH (n) RETURN count(n) AS c"))
        assertTrue(ConversionChecks.run(graph).none { !it.ok && it.blocking })
        assertEquals(0, graph.run(template("CONVERT CHECK:")).rows.size)
        assertEquals(0, ConversionChecks.restoreCarried(graph), "nothing left to restore, so it restores nothing")
        assertTrue(MemoryConvert.retireStaging(graph).ok)
    }

    @Test fun theModelsCheckFindsATextThatWasDropped() = runBlocking {
        val graph = fresh() ?: return@runBlocking
        assertTrue(MemoryConvert.run(graph, MemoryConvert.plan(SyntheticExport.build().first.text(), now), now).ok)
        graph.run("MATCH (n:Task {id: 'int-form'}) SET n.title = 'Form', n.body = null", write = true)
        val problems = graph.run(template("CONVERT CHECK:"))
        assertTrue(problems.strings("problem").contains("text missing") && problems.strings("item").any { it.endsWith("old_text") }, problems.rows.toString())
        assertFalse(MemoryConvert.retireStaging(graph).ok, "the staged copy stays while text is missing")
    }

    /** A check that cannot fire is worse than none (three-valued logic made two of them pass silently once): each is broken on purpose and must say so. */
    @Test fun everyLossCheckFiresWhenThatKindOfInformationIsLost() = runBlocking {
        val graph = fresh() ?: return@runBlocking
        suspend fun converted() {
            graph.run("MATCH (n) DETACH DELETE n", write = true); MemorySchema.apply(graph)
            assertTrue(MemoryConvert.run(graph, MemoryConvert.plan(SyntheticExport.build().first.text(), now), now).ok)
            assertTrue(ConversionChecks.run(graph).none { !it.ok && it.blocking }, "clean to start with")
        }
        suspend fun fires(check: String, tamper: String) {
            converted()
            graph.run(tamper, write = true)
            val r = ConversionChecks.run(graph).first { it.name == check }
            assertTrue(r.violations.isNotEmpty() && r.violations.none { it.startsWith("the check could not run") }, "$check did not fire for: $tamper -> ${r.violations}")
        }
        fires("every old item is accounted for", "MATCH (:Legacy {old_id: 'int-calm'})-[b:BECAME]->() DELETE b")
        fires("every old text, name and key is carried", "MATCH (n:Task {id: 'int-form'}) SET n.title = 'Form', n.body = null")
        fires("every old text, name and key is carried", "MATCH (e:Event {id: 'ev-happened'}) SET e.title = 'x'")
        fires("every old date is carried", "MATCH (n:Task {id: 'int-form'}) SET n.due_at = null")
        fires("every old number is carried", "MATCH (n:Principle {id: 'fact-bound'}) SET n.confidence = null, n.strength = null")
        fires("every other old property is carried as itself", "MATCH (t:Thing {id: 'item-card'}) SET t.old_site = null")
        fires("every old topic is a tag", "MATCH (n:Principle {id: 'fact-bound'}) SET n.tags = []")
        fires("every old sphere is a home or a spheres entry", "MATCH (n:Task {id: 'int-calm'}) OPTIONAL MATCH (n)-[r:IN]->() DELETE r SET n.spheres = null")
        fires("every old link between two things is a link between what they became", "MATCH (:Principle {id: 'fact-value'})-[f:FROM]->(:Event {id: 'ev-said'}) DELETE f")
        // and a clean conversion fires none of them
        converted()
        assertTrue(ConversionChecks.run(graph).none { it.violations.any { v -> v.startsWith("the check could not run") } })
    }

    @Test fun aConversionRefusesADatabaseThatStillHoldsTheEarlierLayout() = runBlocking {
        val graph = fresh() ?: return@runBlocking
        graph.run("CREATE (:Fact {id: 'old-1', statement: 'an earlier fact'})", write = true)
        assertEquals(ConvertReadiness.HasOtherData(1), MemoryConvert.readiness(graph))
        val report = MemoryConvert.run(graph, MemoryConvert.plan(SyntheticExport.build().first.text(), now), now)
        assertFalse(report.completed)
        assertEquals(0, graph.count("MATCH (n:Task) RETURN count(n) AS c"))
        assertEquals(0, graph.count("MATCH (l:Legacy) RETURN count(l) AS c"), "not even the copy was written")
    }

    /** Writes up to [writesLeft] statements, then fails the way an app killed mid-run does. */
    private class CutShort(val inner: GraphStore, var writesLeft: Int) : GraphStore {
        override suspend fun run(statement: String, params: JsonObject, write: Boolean): QueryResult {
            if (write && writesLeft-- <= 0) throw GraphException("the app was closed")
            return inner.run(statement, params, write)
        }
    }

    /** What happened on kb's real database: the app was updated mid-run, then a chat message wrote new notes, and the screen refused to go on. */
    @Test fun aRunCutShortCarriesOnAroundNotesWrittenSince() = runBlocking {
        val graph = fresh() ?: return@runBlocking
        // an Area the person made themselves, with the id a converted sphere would take
        graph.run("CREATE (:Area {id: 'work', slug: 'work', title: 'Work', standard: 'mine', charter: 'mine', default_visibility: 'normal', visibility: 'normal'})", write = true)
        val plan = MemoryConvert.plan(SyntheticExport.build().first.text(), now)

        val cut = MemoryConvert.run(CutShort(graph, 14), plan, now)
        assertFalse(cut.completed); assertTrue(cut.problems.single().contains("again"))
        val half = MemoryConvert.status(graph)
        assertEquals(ConvertStage.INTERRUPTED, half.stage, "legacy=${half.legacy} started=${half.started} finished=${half.finished}")
        assertTrue(half.legacy > 0 && half.unaccounted > 0)

        // the person uses Jarvis meanwhile: new-layout notes appear
        graph.run("CREATE (:Event {id: 'mine-1', type: 'said', title: 'written after the cut', at: datetime(), created_at: datetime(), visibility: 'normal'}), (:Move {id: 'mine-2', action: 'remind', origin: 'prompted', reason: 'r', outcome: 'pending', at: datetime(), visibility: 'normal'})", write = true)
        assertTrue(MemoryConvert.readiness(graph) is ConvertReadiness.Resume, "new-layout notes do not stop it going on: ${MemoryConvert.readiness(graph)}")

        val again = MemoryConvert.run(graph, plan, now)
        assertTrue(again.ok, "problems=${again.problems} integrity=${again.violations.map { it.name + it.violations.take(3) }} losses=${again.losses.map { it.name + it.violations.take(5) }}")
        assertEquals(1, graph.count("MATCH (e:Event {id: 'mine-1'}) RETURN count(e) AS c"), "their note is still there")
        assertEquals(1, graph.count("MATCH (a:Area {id: 'work'}) WHERE a.standard = 'mine' AND a.converted_from IS NULL RETURN count(a) AS c"), "their Area was not overwritten")
        assertEquals(1, graph.count("MATCH (:Legacy {old_name: 'work'})-[:BECAME]->(a:Area {id: 'work'}) RETURN count(a) AS c"), "and the sphere is accounted to it")
        assertEquals(plan.sourceNodes, graph.count("MATCH (l:Legacy) RETURN count(l) AS c"))
        val done = MemoryConvert.status(graph)
        assertEquals(ConvertStage.FORMING, done.stage); assertEquals(0, done.unaccounted); assertTrue(done.finished)
        assertEquals(ConvertReadiness.AlreadyConverted, MemoryConvert.readiness(graph), "now it says so, rather than that it holds other items")
        assertTrue(IntegrityChecks.run(graph).all { it.ok })
    }

    @Test fun notesInTheNewLayoutNeverStopAConversion() = runBlocking {
        val graph = fresh() ?: return@runBlocking
        graph.run("CREATE (:Event {id: 'mine-1', type: 'said', title: 'a note', at: datetime(), visibility: 'normal'}), (:Task:Want:Note {id: 'mine-2', title: 't', status: 'active', visibility: 'normal'})", write = true)
        assertEquals(ConvertReadiness.Ready, MemoryConvert.readiness(graph))
        assertTrue(MemoryConvert.run(graph, MemoryConvert.plan(SyntheticExport.build().first.text(), now), now).ok)
    }

    @Test fun theChecksCatchAWrongDraft() = runBlocking {
        val graph = fresh() ?: return@runBlocking
        graph.run("CREATE (:Task:Note:Want {id: 'bad1', title: 'x', due_kind: 'hard'}), (:Project {id: 'bad2'})", write = true)
        val failed = IntegrityChecks.run(graph).filter { !it.ok }.map { it.name }.toSet()
        assertEquals(setOf("hard deadline has due_at", "Project has an outcome", "Want label on every actionable node"), failed)
    }

    @Test fun aRealExportRehearsal() = runBlocking {
        val path = System.getenv("JARVIS_IMPORT_EXPORT_FILE")
        if (path.isNullOrBlank()) { println("real-export rehearsal skipped: JARVIS_IMPORT_EXPORT_FILE is not set"); return@runBlocking }
        val graph = fresh() ?: return@runBlocking
        val plan = MemoryConvert.plan(File(path).readText(), now)
        val t0 = System.currentTimeMillis()
        val report = MemoryConvert.run(graph, plan, now) { }
        println("REAL CONVERT: ${plan.sourceNodes} nodes / ${plan.sourceRelationships} links staged ${report.staged}/${report.stagedLinks}; ${plan.totalNodes} drafted, ${plan.relationships} links, ${plan.archived} archived; accounted ${report.accounted}; took ${System.currentTimeMillis() - t0} ms")
        println("REAL CONVERT marked: ${plan.flagged}  redacted: ${plan.redacted}")
        println("REAL CONVERT problems: ${report.problems}  integrity: ${report.violations.map { it.name }}  losses: ${report.losses.map { it.name + " " + it.violations.take(5) }}  advisories: ${report.advisories.map { it.name + " " + it.violations.size }}")
        assertTrue(report.ok, "problems=${report.problems} losses=${report.losses.map { it.name + " " + it.violations.take(5) }}")
        var batches = 0; var seen = 0
        while (true) {
            val batch = graph.run(template("CONVERT BATCH:"))
            if (batch.rows.isEmpty()) break
            assertTrue(batch.rows.size <= 15)
            seen += batch.rows.size; batches++
            // the model reads the original of each secret and judges it (here: they stay withheld); everything else is kept as drafted
            val ids = batch.strings("id"); val whys = batch.strings("why")
            val secrets = ids.filterIndexed { i, _ -> whys[i] == "secret" }
            if (secrets.isNotEmpty()) graph.run(template("CONVERT EDIT:"), params("items" to secrets.map { mapOf("id" to it, "props" to mapOf("secret_reviewed" to true)) }), write = true)
            graph.run(template("CONVERT KEEP:"), params("ids" to ids - secrets.toSet()), write = true)
            assertTrue(batches < 40, "the queue does not shrink")
        }
        println("REAL CONVERT review: $seen items in $batches batches")
        assertEquals(plan.flagged.values.sum(), seen)
        assertTrue(graph.run(template("CONVERT CHECK:")).rows.isEmpty(), "the model's check is clean")
        assertTrue(IntegrityChecks.run(graph).all { it.ok })
        assertTrue(MemoryConvert.retireStaging(graph).ok)
    }
}
