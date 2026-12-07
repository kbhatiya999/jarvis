package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 47/2.1–2.4 Integration tests for WantCode ASR voice resolution, Event writes on !wall mutations, WorkingSet code projection, and backfill. */
class Phase2IntegrationTest {
    private val conn = "api:neo4j+s://test.databases.neo4j.io/neo4j"

    private fun setupMemory(graph: FakeGraph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("row-1")) else qr(emptyList()) }): Pair<Memory, FakeGraph> {
        val jarvis = Jarvis.setUp(FakePlatform())
        val m = Memory(jarvis, graph, FakeChat()).also {
            it.scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        }
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"
            neo4jDatabase = "neo4j"
            neo4jUser = "neo4j"
            neo4jPassword = "pw"
            graphReady = true
            inboxWall = false
        }
        return m to graph
    }

    @Test fun voiceResolutionPrioritizesNormalizedCodeAndAltCodesOverTitleSubstring() {
        val (m, _) = setupMemory()
        m.catalogue.value = Catalogue.Saved(
            items = listOf(
                CatalogueEntry("t-decoy", listOf("Task"), "Finish task 12 notes", null, "active", code = "TASK-1"),
                CatalogueEntry("t-real", listOf("Task"), "Buy postage stamps", null, "active", code = "TASK-12"),
                CatalogueEntry("p-conv", listOf("Project"), "Launch Portal", null, "active", code = "PROJECT-3", altCodes = listOf("TASK-9")),
            ),
            readAt = System.currentTimeMillis(),
            connection = conn,
        )
        val bySpoken = m.resolveVoiceCandidate("task twelve")
        assertNotNull(bySpoken)
        assertEquals("t-real", bySpoken.id)
        assertEquals("TASK-12", bySpoken.code)

        val byConvertedAlt = m.resolveVoiceCandidate("task #9")
        assertNotNull(byConvertedAlt)
        assertEquals("p-conv", byConvertedAlt.id)
        assertEquals("PROJECT-3", byConvertedAlt.code)
    }

    @Test fun workingSetParsesCodesAcrossAllSections() {
        val row = mapOf(
            "ready" to JsonPrimitive(1),
            "moves" to JsonArray(listOf(buildJsonObject {
                put("about_id", JsonPrimitive("t1")); put("about", JsonPrimitive("Pay rent"))
                put("due_ms", JsonPrimitive(2_000L)); put("code", JsonPrimitive("TASK-4"))
                put("alt_codes", JsonArray(listOf(JsonPrimitive("ROUTINE-1"))))
            })),
            "appointments" to JsonArray(listOf(buildJsonObject {
                put("id", JsonPrimitive("a1")); put("title", JsonPrimitive("Dentist"))
                put("at_ms", JsonPrimitive(3_000L)); put("end_ms", JsonPrimitive(6_000L))
                put("code", JsonPrimitive("APPOINTMENT-2"))
            })),
            "routines" to JsonArray(listOf(buildJsonObject {
                put("id", JsonPrimitive("r1")); put("title", JsonPrimitive("Stretch"))
                put("today", JsonPrimitive(true)); put("code", JsonPrimitive("ROUTINE-7"))
            })),
            "deadlines" to JsonArray(listOf(buildJsonObject {
                put("id", JsonPrimitive("t1")); put("title", JsonPrimitive("Pay rent"))
                put("code", JsonPrimitive("TASK-4"))
            })),
            "waiting_for" to JsonArray(listOf(buildJsonObject {
                put("id", JsonPrimitive("w1")); put("title", JsonPrimitive("Visa"))
                put("code", JsonPrimitive("TASK-8"))
            })),
        )
        val ws = WorkingSetReader.fromRow(row, 1_000L, "c", "UTC")
        assertEquals("TASK-4", ws.intentions.single().code)
        assertEquals(listOf("ROUTINE-1"), ws.intentions.single().altCodes)
        assertEquals("APPOINTMENT-2", ws.appointments.single().code)
        assertEquals("ROUTINE-7", ws.routines.single().code)
        assertEquals("TASK-4", ws.deadlines.single().code)
        assertEquals("TASK-8", ws.waitingFor.single().code)
    }

    @Test fun directSetHorizonBlockItemAndBackfillEmitExpectedCypherAndEvents() = runBlocking {
        val graph = FakeGraph { s, _, _ ->
            when {
                "RETURN size(todo) AS assigned" in s -> qr(listOf("assigned", "counter"), listOf(3, 3))
                else -> qr(listOf("id"), listOf("row-1"))
            }
        }
        val (m, _) = setupMemory(graph)
        m.catalogue.value = Catalogue.Saved(
            items = listOf(CatalogueEntry("t1", listOf("Task"), "File taxes", null, "active", code = "TASK-5")),
            readAt = System.currentTimeMillis(),
            connection = conn,
        )

        m.setHorizon("task five", "today", "evening")
        val horizonWrite = graph.calls.last()
        assertTrue(horizonWrite.third, "setHorizon writes to graph when !wall")
        assertTrue("type: 'transition'" in horizonWrite.first && "type: 'nudge_planned'" in horizonWrite.first, "Direct setHorizon emits transition + nudge_planned Events")

        m.blockItem("t1", "File taxes", "Waiting on T4")
        val blockWrite = graph.calls.last()
        assertTrue("type: 'transition'" in blockWrite.first && "'blocked by: '" in blockWrite.first, "blockItem emits transition Event")

        val assigned = m.backfillWantCodes()
        assertEquals(12, assigned)
        assertTrue(graph.calls.any { "MERGE (c:Counter {id: 'codes'})" in it.first })
    }
}
