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

    @Test fun countsByLabelInTheNewLayout() {
        assertEquals(
            mapOf("Area" to 3, "Person" to 1, "Thing" to 2, "Task" to 7, "Routine" to 1, "Principle" to 4, "Obstacle" to 4, "Note" to 2,
                "Protocol" to 2, "Event" to 7, "Move" to 1, "Quote" to 1),
            plan.nodes,
        )
        assertEquals(plan.sourceNodes - 1 - 2, plan.totalNodes, "every node comes across, except the profile (it goes onto the seeded Person) and the two Topics (they became tags)")
    }

    @Test fun spheresBecomeAreasWithTheirTrustAndAPlaceholderStandard() {
        val work = row("Area", "work")
        assertEquals("Work", work.pText("title"))
        assertEquals("0.6", work.p("trust")!!.jsonPrimitive.content)
        assertEquals("define", work.pText("convert_review"))
        assertNotNull(work.pText("standard")); assertNotNull(work.pText("charter"))
        assertEquals("0.35", row("Area", "home").p("trust")!!.jsonPrimitive.content, "no TRUSTS link means the default")
    }

    @Test fun theProfileGoesOntoTheSeededPerson() {
        val me = row("Profile", "me")
        assertEquals("Asha Test", me.pText("name")); assertEquals("she", me.pText("pronoun_subject"))
        assertNull(me.p("schema_version"))
        assertFalse(plan.batches.first { it.name == "Profile" }.cypher.contains("created_at"), "the seed's created_at is not overwritten")
    }

    @Test fun intentionsBecomeRoutinesAndTasksByTheirFields() {
        val gym = row("Routine", "int-gym")
        assertEquals("390", gym.p("win_start")!!.jsonPrimitive.content)
        assertEquals(7, gym.p("days")!!.jsonArray.size)
        assertEquals("form", gym.pText("convert_review"), "a routine with a cadence has no question, only a draft to form")

        val form = row("Task", "int-form")
        assertEquals("hard", form.pText("due_kind")); assertEquals("3", form.p("criticality")!!.jsonPrimitive.content)
        assertEquals("2026-12-05T10:00:00+05:30", form.d("due_at")); assertEquals("2026-12-04T18:00:00+05:30", form.d("next_nudge_at"))
        assertEquals("2026-12-05T09:00:00+05:30", form.d("time_anchor"), "an item with a deadline and an anchor keeps both (the real export has one)")
        assertTrue(form.pText("body")!!.contains("Stakes: CRITICAL"))

        val calm = row("Task", "int-calm")
        assertEquals("type", calm.pText("convert_review")); assertEquals("none", calm.pText("due_kind"))

        val prep = row("Task", "int-prep")
        assertEquals("soft", prep.pText("due_kind")); assertEquals("type", prep.pText("convert_review"))

        val bike = row("Task", "int-bike")
        assertEquals("type", bike.pText("convert_review"), "the type question comes before the home question")
        assertTrue(bike.pText("convert_hint")!!.contains("home"), bike.pText("convert_hint"))

        val tidy = row("Task", "int-tidy")
        assertEquals("home", tidy.pText("convert_review"))

        val bank = row("Task", "int-bank")
        assertEquals("done", bank.pText("status")); assertEquals("2026-11-20T10:00:00.123+05:30[Asia/Kolkata]", bank.d("done_at"), "done_at is when the done Event happened")
        assertNull(bank.p("convert_review"), "a finished one is not questioned")
    }

    @Test fun aLongTextGetsAShortTitleAndKeepsTheWholeBody() {
        val long = row("Task", "int-long")
        assertTrue(long.pText("title")!!.length <= 140, long.pText("title"))
        assertTrue(long.pText("body")!!.startsWith("Plan the whole year"))
        assertTrue(long.pText("body")!!.length > 140)
    }

    @Test fun factsFollowTheirKind() {
        assertEquals("value", row("Principle", "fact-value").pText("kind"))
        assertEquals("0.9", row("Principle", "fact-value").p("strength")!!.jsonPrimitive.content)
        assertEquals("preference", row("Principle", "fact-pref").pText("kind"))
        val bound = row("Principle", "fact-bound")
        assertEquals("boundary", bound.pText("kind")); assertEquals("crypto", bound.pText("scope_category"), "the first Topic is the scope")
        assertEquals("crypto", bound.p("tags")!!.jsonArray.single().jsonPrimitive.content)

        assertEquals("open", row("Obstacle", "fact-phone").pText("status"))
        assertEquals("form", row("Obstacle", "fact-phone").pText("convert_review"), "a hurdle that blocks something has no question, only a draft to form")
        assertEquals("link", row("Obstacle", "fact-sleepy").pText("convert_review"), "a hurdle that blocks nothing is asked about")
        assertEquals("type", row("Note", "fact-style").pText("convert_review"))
        assertEquals("type", row("Note", "fact-rship").pText("convert_review"))
        assertEquals("style", row("Note", "fact-style").pText("imported_kind"))
    }

    @Test fun anObstacleSharedBetweenSpheresTakesTheHomeOfWhatItBlocks() {
        val inHome = plan.batches.first { it.name == "IN Note to Area" }.rows
        val phone = inHome.first { it["a"]!!.jsonPrimitive.content == "fact-phone" }
        assertEquals("work", phone["b"]!!.jsonPrimitive.content, "it is in home and work; the want it blocks is in work")
        assertTrue(inHome.none { it["a"]!!.jsonPrimitive.content == "int-bike" }, "two spheres and nothing to narrow by: the inbox")
        assertTrue(inHome.any { it["a"]!!.jsonPrimitive.content == "int-calm" }, "one sphere: homed")
    }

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

    @Test fun eventsBecomeEventsMovesAndQuotes() {
        assertEquals("said", row("Event", "ev-said").pText("type"))
        assertEquals("2026-11-20T10:00:00.123+05:30[Asia/Kolkata]", row("Event", "ev-said").d("at"))
        assertEquals("done", row("Event", "ev-attempt").pText("type")); assertEquals("int-bank|2026-11-20", row("Event", "ev-attempt").pText("key"))
        val obs = row("Event", "ev-obs")
        assertEquals("happened", obs.pText("type")); assertEquals("lesson", obs.pText("convert_review")); assertEquals("foggy", obs.pText("feeling"))
        assertEquals("happened", row("Event", "ev-memory").pText("type")); assertEquals("approximate", row("Event", "ev-memory").pText("when_certainty"))
        assertEquals("happened", row("Event", "ev-bought").pText("type"), "a purchase with no price is not a quote")

        val move = row("Move", "ev-action")
        assertEquals("hold", move.pText("action")); assertEquals("noticed", move.pText("origin")); assertEquals("unknown", move.pText("outcome"))
        assertEquals("everything is on track", move.pText("reason"))

        val q = row("Quote", "ev-purchase")
        assertEquals("quote Memory card@Mart", q.pText("title")); assertEquals("128", q.p("qty")!!.jsonPrimitive.content); assertEquals("GB", q.pText("base_unit"))
        assertEquals(3256.0 / 128, q.p("unit_price")!!.jsonPrimitive.content.toDouble()); assertEquals("true", q.p("available")!!.jsonPrimitive.content)
    }

    @Test fun worldLayerNodes() {
        assertEquals("Asha", row("Person", "contact-asha").pText("title")); assertEquals("friend", row("Person", "contact-asha").pText("relation"))
        assertEquals("item", row("Thing", "item-card").pText("kind")); assertEquals("memory-card", row("Thing", "item-card").pText("category"))
        assertEquals("place", row("Thing", "store:mart").pText("kind"))
    }

    @Test fun linksFollowTheNewVocabulary() {
        fun count(name: String) = plan.batches.firstOrNull { it.name == name }?.rows?.size ?: 0
        assertEquals(1, count("BLOCKS Obstacle to Task"))
        assertEquals(2, count("RESOLVES Protocol to Obstacle"))
        assertEquals(1, count("SUPERSEDES Obstacle to Obstacle")); assertEquals(1, count("SUPERSEDES Protocol to Protocol"))
        assertEquals(1, count("DEPENDS_ON Task to Task"), "the second of two links that close a cycle is dropped")
        assertTrue(plan.notes.any { it.contains("cycle") })
        assertEquals(2, count("USES Quote to Thing"), "the item and the place")
        assertEquals(1, count("INVOLVES Event to Person"))
        assertTrue(count("ABOUT Move to Task") + count("ABOUT Move to Routine") >= 1)
        assertTrue(plan.batches.none { it.name.startsWith("TAGGED") || it.name.startsWith("IN_SPHERE") || it.name.startsWith("KNOWS") })
    }

    @Test fun everyDerivedNoteHasAProvenance() {
        val from = plan.batches.first { it.name == "FROM Note to Event" }.rows.map { it["a"]!!.jsonPrimitive.content to it["b"]!!.jsonPrimitive.content }
        val derived = listOf("Principle", "Obstacle", "Protocol", "Note").flatMap { rows(it) }.map { it["id"]!!.jsonPrimitive.content }
        for (id in derived) assertTrue(from.any { it.first == id }, "$id has a FROM")
        assertTrue(from.contains("fact-value" to "ev-said"), "a fact derived from an Event keeps that Event")
        assertTrue(from.contains("fact-sleepy" to MemoryConvert.CONVERT_EVENT), "one with no source names the import")
    }

    @Test fun olderVersionsGoToTheArchive() {
        assertEquals(2, plan.archived)
        val archived = plan.batches.filter { it.name.startsWith("archive") }.flatMap { it.rows }.map { it["id"]!!.jsonPrimitive.content }
        assertEquals(setOf("fact-old", "res-old"), archived.toSet())
        assertEquals("retired", row("Protocol", "res-old").pText("status")); assertEquals("trying", row("Protocol", "res-timer").pText("status"))
        assertNull(row("Obstacle", "fact-old").p("convert_review"), "an archived item is not questioned")
    }

    @Test fun everythingIsImportedUnderItsOldIdWithItsOldLabel() {
        for ((batch, old) in mapOf("Task" to "Intention", "Routine" to "Intention", "Principle" to "Fact", "Obstacle" to "Fact", "Note" to "Fact", "Protocol" to "Resolution", "Event" to "Event", "Move" to "Event", "Quote" to "Event")) {
            for (r in rows(batch)) assertEquals(old, r.pText("converted_from"), "$batch ${r["id"]}")
        }
    }

    @Test fun everyNodeWriteIsAMergeSoARerunIsSafe() {
        for (b in plan.batches.filter { it.phase == Phase.DRAFT && !it.relationship }) assertTrue(b.cypher.contains("MERGE (n:"), b.name)
        for (b in plan.batches.filter { it.phase == Phase.DRAFT && it.relationship && !it.name.startsWith("archive") }) assertTrue(b.cypher.contains("MERGE (a)-["), b.name)
        for (b in plan.batches.filter { it.phase != Phase.DRAFT }) assertTrue(b.cypher.contains("MERGE (l") || b.cypher.contains("SET l.handled_as") || b.cypher.contains("MERGE (a)-[k:LEGACY_LINK"), b.name)
    }

    @Test fun flagsAreCountedByWhatIsAsked() {
        assertEquals(mapOf("secret" to 2, "define" to 3, "type" to 6, "home" to 1, "lesson" to 1, "link" to 2, "form" to 7), plan.flagged)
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

    @Test fun everyDraftOfAnInterpretedKindIsLeftForTheModelToForm() {
        assertEquals("form", row("Routine", "int-gym").pText("convert_review"))
        assertEquals("form", row("Principle", "fact-value").pText("convert_review"))
        assertEquals("form", row("Protocol", "res-timer").pText("convert_review"))
        assertNull(row("Event", "ev-said").p("convert_review"), "the capture log is mechanical")
        assertNull(row("Task", "int-bank").p("convert_review"), "a finished one is left alone")
    }

    @Test fun aPrivateItemStaysPrivateAndWhatItCameFromIsRaisedToMatch() {
        assertEquals("private", row("Principle", "fact-value").pText("visibility"))
        assertEquals("private", row("Event", "ev-said").pText("visibility"), "a source Event is at least as private as what was derived from it")
        assertEquals("normal", row("Principle", "fact-pref").pText("visibility"))
        assertEquals("normal", plan.markerVisibility)
    }

    @Test fun anOldPropertyTheDraftDoesNotKnowIsCarriedAsItIs() {
        val card = row("Thing", "item-card")
        assertEquals("mart.example/cards", card.pText("old_site")); assertEquals("true", card.p("old_do_not_surface")!!.jsonPrimitive.content)
        assertEquals("2026-11-20T10:00:00.123+05:30[Asia/Kolkata]", card.d("created_at"), "its own creation date, not the day of the conversion")
        assertEquals("1", row("Area", "work").p("old_version")!!.jsonPrimitive.content)
        assertEquals("3", row("Profile", "me").p("old_schema_version")!!.jsonPrimitive.content)
        assertNull(row("Task", "int-form").p("old_text"), "what the draft does re-express is not copied twice")
    }

    @Test fun datetimeAndTitleHelpers() {
        assertEquals("2026-11-20T10:00:00.123+05:30[Asia/Kolkata]", MemoryConvert.datetime("2026-11-20T10:00:00.123+05:30[Asia/Kolkata]"))
        assertEquals("2026-11-20T10:00", MemoryConvert.datetime("2026-11-20 10:00"))
        assertNull(MemoryConvert.datetime("tomorrow")); assertNull(MemoryConvert.datetime(null))
        assertEquals("short" to null, MemoryConvert.splitTitle("short"))
        val (t, b) = MemoryConvert.splitTitle("First sentence is a decent length for a title. " + "More. ".repeat(40))
        assertEquals("First sentence is a decent length for a title.", t); assertNotNull(b)
        assertTrue(MemoryConvert.secretShaped("my Password is x") && MemoryConvert.secretShaped("n 123456789012 n") && !MemoryConvert.secretShaped("12345678901"))
    }

    @Test fun theFileIsChecked() {
        assertFailsWith<ConvertException> { ExportFile.parse("not json") }
        assertFailsWith<ConvertException> { ExportFile.parse("{\"format\": \"other\"}") }
        assertFailsWith<ConvertException> { ExportFile.parse("{\"format\":\"jarvis-memory-export\",\"version\":2,\"nodes\":{}}") }
        assertFailsWith<ConvertException> { ExportFile.parse("{\"format\":\"jarvis-memory-export\",\"version\":1,\"nodes\":{\"Archive\":[{\"ref\":\"Archive:1\",\"props\":{\"id\":\"archive\"}}]}}") }
        assertFailsWith<ConvertException> { ExportFile.parse("{\"format\":\"jarvis-memory-export\",\"version\":1,\"nodes\":{\"Banana\":[{\"ref\":\"Banana:1\",\"props\":{}}]}}") }
        val file = ExportFile.parse(built.first.text())
        assertEquals(3, file.leftOut); assertEquals("2026-11-28T10:00:00+05:30", file.exportedAt); assertEquals(0, file.unreadable)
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

    @Test fun readinessTellsWhyNot() = runBlocking {
        assertEquals(ConvertReadiness.NotSetUp, MemoryConvert.readiness(fake(archives = 0)))
        assertEquals(ConvertReadiness.HasOtherData(5), MemoryConvert.readiness(fake(other = 5)))
        assertEquals(ConvertReadiness.AlreadyConverted, MemoryConvert.readiness(fake(markers = 1, finished = 1)))
        assertTrue(MemoryConvert.readiness(fake(markers = 1)) is ConvertReadiness.Resume)
        assertEquals(ConvertReadiness.Ready, MemoryConvert.readiness(fake()))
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

    @Test fun aCountThatDoesNotMatchIsReported() = runBlocking {
        val report = MemoryConvert.run(fake(importedCount = 3), plan, now)
        assertTrue(report.completed); assertFalse(report.ok)
        assertTrue(report.problems.any { it.contains("holds 3 drafted nodes") }, report.problems.toString())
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

    @Test fun theStageIsReadFromWhatTheDatabaseHolds() {
        fun status(legacy: Int, started: Boolean, finished: Boolean, marks: Map<String, Int> = emptyMap()) = ConvertStatus(legacy, if (finished) 0 else legacy, 0, started, finished, marks).stage
        assertEquals(ConvertStage.NOT_STARTED, status(0, false, false))
        assertEquals(ConvertStage.INTERRUPTED, status(792, true, false), "started, never finished: the app was closed or updated mid-run")
        assertEquals(ConvertStage.INTERRUPTED, status(0, true, false), "cut short before the copy was written")
        assertEquals(ConvertStage.FORMING, status(792, true, true, mapOf("form" to 113, "type" to 68)))
        assertEquals(ConvertStage.CHECKING, status(792, true, true))
        assertEquals(ConvertStage.DONE, status(0, true, true), "the copy is removed")
    }

    @Test fun anAreaTheDraftWouldWriteIsLeftAsItIsWhenItIsAlreadyThere() {
        val cypher = plan.batches.first { it.name == "Area" }.cypher
        assertTrue("ON CREATE SET" in cypher && "SET n += r.p " !in cypher.substringBefore("ON CREATE SET"), cypher)
        assertTrue("SET n += r.p" in plan.batches.first { it.name == "Profile" }.cypher, "only the profile is written onto the existing Person")
    }

    @Test fun theNotesDoNotCallTheSkillsOwnNodesUnknownOrSayTheOriginalStaysInTheOldDatabase() {
        assertTrue(plan.notes.none { it.contains("unknown label") || it.contains("earlier database") }, plan.notes.toString())
    }
}
