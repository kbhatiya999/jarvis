package com.kbhatiya999.jarvis.core.memory

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConvertTest {
    private val now = "2026-11-29T09:00:00+05:30"
    private val built = SyntheticExport.build()
    private val plan = MemoryConvert.plan(built.first.text(), now)

    private fun rows(name: String): List<JsonObject> = plan.batches.first { it.name == name }.rows
    private fun row(batch: String, id: String): JsonObject = rows(batch).first { it["id"]!!.jsonPrimitive.content == id }
    private fun JsonObject.p(key: String) = this["p"]!!.jsonObject[key]
    private fun JsonObject.pText(key: String) = p(key)?.jsonPrimitive?.content
    private fun JsonObject.d(key: String) = this["d"]!!.jsonObject[key]?.jsonPrimitive?.content

    @Test fun secretShapedTextIsWithheldAndFlagged() {
        val pwd = row("Principle", "fact-pwd")
        assertEquals(MemoryConvert.REDACTED, pwd.pText("title")); assertNull(pwd.p("body")); assertEquals("secret", pwd.pText("convert_review"))
        val leak = row("Event", "ev-leak")
        assertEquals(MemoryConvert.REDACTED, leak.pText("title"))
        assertEquals(2, plan.redacted)
        assertEquals(2, plan.flagged["secret"])
        assertTrue(plan.batches.filter { it.phase != Phase.STAGE }.none { b -> b.rows.any { it.toString().contains("4111111111111111") || it.toString().contains("hunter2") } }, "the secret is in no draft row")
        assertTrue(plan.batches.first { it.name == "stage nodes" }.rows.any { it.toString().contains("hunter2") }, "but the staged copy is verbatim: nothing is lost, the backup and the staging still hold it")
    }

    @Test fun everyNodeWriteIsAMergeSoARerunIsSafe() {
        for (b in plan.batches.filter { it.phase == Phase.DRAFT && !it.relationship }) assertTrue(b.cypher.contains("MERGE (n:"), b.name)
        for (b in plan.batches.filter { it.phase == Phase.DRAFT && it.relationship && !it.name.startsWith("archive") }) assertTrue(b.cypher.contains("MERGE (a)-["), b.name)
        for (b in plan.batches.filter { it.phase != Phase.DRAFT }) assertTrue(b.cypher.contains("MERGE (l") || b.cypher.contains("SET l.handled_as") || b.cypher.contains("MERGE (a)-[k:LEGACY_LINK"), b.name)
    }

    @Test fun theWholeFileIsCopiedVerbatimAndEveryItemIsAccountedFor() {
        val nodes = plan.batches.first { it.name == "stage nodes" }
        assertEquals(plan.sourceNodes, nodes.rows.size)
        val int = nodes.rows.first { it["ref"]!!.jsonPrimitive.content == "Intention:1" }
        assertEquals("Intention", int["kind"]!!.jsonPrimitive.content)
        assertEquals("Gym every day", int["p"]!!.jsonObject["old_text"]!!.jsonPrimitive.content)
        assertEquals("int-gym", int["p"]!!.jsonObject["old_id"]!!.jsonPrimitive.content, "the old id is kept as old_id, so it cannot collide with the new layout's id")
        assertTrue(int["p"]!!.jsonObject.keys.all { it.startsWith("old_") })
        assertEquals(plan.sourceRelationships, plan.batches.first { it.name == "stage links" }.rows.size, "every link, the ones the draft drops included")
        assertTrue(plan.batches.first { it.name == "stage links" }.rows.any { it["type"]!!.jsonPrimitive.content == "HAS_INTENTION" })
        assertEquals(plan.sourceNodes, plan.accounted)
        val kept = plan.batches.first { it.name == "kept as tags or in staging only" }
        assertEquals(2, kept.rows.size, "the two Topics")
        assertEquals(plan.sourceNodes - 2, plan.batches.filter { it.name.startsWith("BECAME") }.sumOf { it.rows.size })
        assertTrue(plan.batches.first { it.name == "BECAME Task" }.rows.any { it["ref"]!!.jsonPrimitive.content == "Intention:2" && it["id"]!!.jsonPrimitive.content == "int-form" })
    }

    @Test fun aPrivateItemStaysPrivateAndWhatItCameFromIsRaisedToMatch() {
        assertEquals("private", row("Principle", "fact-value").pText("visibility"))
        assertEquals("private", row("Event", "ev-said").pText("visibility"), "a source Event is at least as private as what was derived from it")
        assertEquals("normal", row("Principle", "fact-pref").pText("visibility"))
        assertEquals("normal", plan.markerVisibility)
    }

    // ---------------------------------------------------------------- the run, against a recording fake

    private fun fake(archives: Int = 1, other: Int = 0, markers: Int = 0, finished: Int = 0, importedCount: Int? = null, failOn: String? = null) = FakeGraph { s, p, _ ->
        when {
            s.startsWith("MATCH (n) WITH count(n) AS total") -> qr(listOf("total", "archives", "other", "markers", "finished"), listOf(9 + other, archives, other, markers, finished))
            failOn != null && s.contains(failOn) -> throw GraphException("boom")
            s.startsWith("MATCH (n) WHERE n.id IN") -> qr(listOf("c"), listOf(0))
            s.contains("RETURN count(n) AS c") && s.startsWith("MATCH (n) WHERE n.converted_from") -> qr(listOf("c"), listOf(importedCount ?: plan.totalNodes))
            s.startsWith("MATCH (l:Legacy) RETURN count(l)") -> qr(listOf("c"), listOf(plan.sourceNodes))
            s.startsWith("MATCH (:Legacy)-[k:LEGACY_LINK]") -> qr(listOf("c"), listOf(plan.sourceRelationships))
            s.startsWith("UNWIND") -> qr(listOf("c"), listOf((p["rows"] as JsonArray).size))
            else -> qr(listOf("id"))
        }
    }

    @Test fun aWholeRunWritesInOrderAndChecks() = runBlocking {
        val g = fake()
        val report = MemoryConvert.run(g, plan, now)
        assertTrue(report.ok, report.problems.toString() + report.violations.map { it.name })
        assertEquals(IntegrityChecks.all.size, report.checks.size); assertEquals(ConversionChecks.all.size, report.conversionChecks.size)
        assertEquals(plan.sourceNodes, report.staged); assertEquals(plan.sourceRelationships, report.stagedLinks); assertEquals(plan.sourceNodes, report.accounted)
        val statements = g.calls.map { it.first }
        assertTrue(statements.indexOfFirst { it.contains("MERGE (e:Event {id: '${MemoryConvert.CONVERT_EVENT}'})") } < statements.indexOfFirst { it.startsWith("UNWIND") }, "the import Event goes first")
        assertTrue(statements.indexOfFirst { it.contains("MERGE (l:Legacy") } < statements.indexOfFirst { it.contains("MERGE (n:Area") }, "the whole file is copied before anything is drafted")
        assertTrue(statements.indexOfFirst { it.contains("MERGE (n:Area") } < statements.indexOfFirst { it.contains("MERGE (n:Task") }, "Areas before what is filed in them")
        assertTrue(statements.indexOfFirst { it.contains("MERGE (n:Task") } < statements.indexOfFirst { it.contains("MERGE (l)-[b:BECAME]") }, "drafts before the links that account for them")
        assertTrue(statements.indexOfFirst { it.contains("MERGE (n:Task") } < statements.indexOfFirst { it.contains("MERGE (a)-[x:IN]") }, "nodes before links")
        assertTrue(statements.last().contains("SET e.done_at"), "the marker is finished last")
        assertTrue(g.calls.filter { it.first.startsWith("UNWIND") }.all { it.third }, "every import write is sent as a write")
        assertTrue(g.calls.filter { it.first.startsWith("UNWIND") }.all { (it.second["rows"] as JsonArray).size <= 200 })
    }

    @Test fun aRunRefusesWhenTheDatabaseIsNotReady() = runBlocking {
        for (g in listOf(fake(archives = 0), fake(other = 2), fake(markers = 1, finished = 1))) {
            val report = MemoryConvert.run(g, plan, now)
            assertFalse(report.completed); assertTrue(report.problems.single().isNotBlank())
            assertTrue(g.calls.none { it.third }, "nothing is written")
        }
    }

    @Test fun aFailedStatementStopsTheRunAndSaysHowToCarryOn() = runBlocking {
        val g = fake(failOn = "MERGE (n:Task")
        val report = MemoryConvert.run(g, plan, now)
        assertFalse(report.completed); assertFalse(report.ok)
        assertTrue(report.problems.single().contains("again"), report.problems.toString())
        assertTrue(g.calls.none { it.first.contains("SET e.done_at") }, "an unfinished import is not marked finished")
    }

    @Test fun theChecksTurnAViolationIntoAReportedProblem() = runBlocking {
        val g = FakeGraph { s, p, _ ->
            when {
                s.startsWith("MATCH (n) WITH count(n) AS total") -> qr(listOf("total", "archives", "other", "markers", "finished"), listOf(9, 1, 0, 0, 0))
                s.startsWith("MATCH (n) WHERE n.converted_from") -> qr(listOf("c"), listOf(plan.totalNodes))
                s.startsWith("UNWIND") -> qr(listOf("c"), listOf((p["rows"] as JsonArray).size))
                s.startsWith("MATCH (n)-[r:IN]->() WITH n, count(r)") -> qr(listOf("id"), listOf("int-x"))
                else -> qr(listOf("id"))
            }
        }
        val report = MemoryConvert.run(g, plan, now)
        assertFalse(report.ok); assertEquals(listOf("at most one home"), report.violations.map { it.name })
        assertEquals(listOf("int-x"), report.violations.single().violations)
    }

}
