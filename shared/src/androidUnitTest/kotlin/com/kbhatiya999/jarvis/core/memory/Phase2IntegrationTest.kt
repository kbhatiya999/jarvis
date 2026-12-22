package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Core WantCode ASR resolution and WorkingSet code parsing (wall ON). */
class Phase2IntegrationTest {
    private val conn = "api:neo4j+s://test.databases.neo4j.io/neo4j"

    @Test fun voiceResolutionPrioritizesNormalizedCodeAndAltCodesOverTitleSubstring() {
        val jarvis = Jarvis.fresh(FakePlatform())
        val m = Memory(jarvis, FakeGraph(), FakeChat())
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jDatabase = "neo4j"
            neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; inboxWall = true
        }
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
        val byConvertedAlt = m.resolveVoiceCandidate("task #9")
        assertNotNull(byConvertedAlt)
        assertEquals("p-conv", byConvertedAlt.id)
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
}
