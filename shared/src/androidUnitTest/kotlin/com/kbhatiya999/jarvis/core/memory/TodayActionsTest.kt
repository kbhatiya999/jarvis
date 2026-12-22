package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import dev.freellm.ToolCall
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core Today-screen action rules behind the inbox wall (record PhoneChange, update overlay, never write Cypher). */
class TodayActionsTest {
    private fun memory(): Triple<Memory, FakeGraph, Long> {
        val platform = FakePlatform()
        val jarvis = Jarvis.fresh(platform)
        val graph = FakeGraph()
        val m = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = true }
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            graphReady = true
        }
        return Triple(m, graph, platform.now)
    }

    private fun row(vararg p: Pair<String, Any?>) = JsonObject(p.associate { (k, v) -> k to json(v) })

    private fun seed(m: Memory, intentions: List<Intention> = emptyList(), routines: List<JsonObject> = emptyList(), deadlines: List<JsonObject> = emptyList()) {
        m.setBase(WorkingSet(
            readAt = 1L, connection = "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", tz = "Asia/Kolkata", ready = true, profile = mapOf("name" to "kb"),
            intentions = intentions, sections = JsonObject(mapOf("routines" to JsonArray(routines), "deadlines" to JsonArray(deadlines))),
            unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
        ))
    }

    private val gym = Candidate("r1", "routine", "Gym", null)
    private val form = Candidate("w1", "deadline", "Submit the form", null)
    private val device = Candidate("w2", "planned", "Device purchase", null)

    private fun routineRow() = row("id" to "r1", "title" to "Gym", "essential" to false, "reported" to null, "vis" to "normal")
    private fun deadlineRow(t0: Long) = row("id" to "w1", "title" to "Submit the form", "due_ms" to t0 + 3_600_000L, "hard" to true, "crit" to 2, "vis" to "normal")
    private fun reported(m: Memory, id: String) = m.workingSet.value!!.list("routines").first { (it["id"] as JsonPrimitive).content == id }["reported"].let { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.content }

    @Test fun tickRoutineAndDeadlineRecordDoneAndUpdateOverlayWithoutGraphWrites() = runBlocking<Unit> {
        val (m, graph, t0) = memory()
        seed(m, intentions = listOf(Intention("w1", "Submit the form", t0 + 60_000L, "remind")), routines = listOf(routineRow()), deadlines = listOf(deadlineRow(t0)))
        assertTrue(m.tick(gym).ok)
        assertEquals("done", reported(m, "r1"))
        assertTrue(m.tick(form).ok)
        assertTrue(m.workingSet.value!!.list("deadlines").isEmpty())
        assertTrue(m.workingSet.value!!.intentions.isEmpty())
        assertEquals(2, m.changes.all().count { it.kind == ChangeKind.DONE })
        assertTrue(graph.calls.none { it.third })
    }

    @Test fun laterMovesStepAndRefusesPastTime() = runBlocking<Unit> {
        val (m, graph, t0) = memory()
        seed(m, intentions = listOf(Intention("w2", "Device purchase", t0 + 60_000L, "remind", "buy it", "m1")))
        assertFalse(m.later(device, t0 - 1_000L).ok)
        assertTrue(m.changes.all().isEmpty())
        val at = t0 + 3 * 3_600_000L
        assertTrue(m.later(device, at).ok)
        assertEquals(at, m.workingSet.value!!.intentions.single().dueMs)
        assertEquals(ChangeKind.LATER, m.changes.all().single().kind)
        assertTrue(graph.calls.none { it.third })
    }

    @Test fun cancellingReminderRemovesStepFromView() = runBlocking<Unit> {
        val (m, graph, t0) = memory()
        seed(m, intentions = listOf(Intention("w2", "Device purchase", t0 + 60_000L)))
        assertTrue(m.cancelReminder(device).ok)
        assertTrue(m.workingSet.value!!.intentions.isEmpty())
        assertEquals(ChangeKind.CANCEL_STEP, m.changes.all().single().kind)
        assertTrue(graph.calls.none { it.third })
    }

    @Test fun onlyTheTypedEditsRunWithoutAModel() = runBlocking<Unit> {
        val (m, graph, _) = memory()
        val r = m.editNow(listOf(ToolCall("x", "remind", JsonObject(mapOf("text" to JsonPrimitive("call"), "at" to JsonPrimitive("2099-01-01T10:00"))))), emptyList())
        assertFalse(r.ok)
        assertTrue("needs a model" in r.text)
        assertTrue(graph.calls.isEmpty())
    }
}
