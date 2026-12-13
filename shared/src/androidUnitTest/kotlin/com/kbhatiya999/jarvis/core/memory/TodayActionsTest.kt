package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import dev.freellm.ToolCall

/**
 * 09/2.6: a tap on Today (tick, later, cancel the reminder) makes the same writes as a typed request, through the same code, with no model: the skill's own shapes, the queue when the memory
 * cannot be reached, the cache patched at once, and nothing reported as done unless the memory said so or the write is waiting.
 */
class TodayActionsTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform
    private val t0 get() = platform.now

    private fun fine(s: String, p: JsonObject, w: Boolean) = if (w) qr(listOf("id"), listOf("row-1")) else qr(emptyList())

    private fun memory(graph: FakeGraph = FakeGraph(::fine), ready: Boolean = true): Pair<Memory, FakeGraph> {
        platform.files.remove("write_queue.json"); platform.files.remove("phone_changes.json"); platform.files.remove("phone_copy.json")
        val m = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = false }
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            graphReady = ready
        }
        return m to graph
    }

    private fun row(vararg p: Pair<String, Any?>) = JsonObject(p.associate { (k, v) -> k to json(v) })

    private fun seed(m: Memory, intentions: List<Intention> = emptyList(), routines: List<JsonObject> = emptyList(), deadlines: List<JsonObject> = emptyList()): WorkingSet {
        val ws = WorkingSet(
            readAt = 1L, connection = "api:${m.settings.neo4jUrl}/${m.settings.neo4jDatabase}", tz = "Asia/Kolkata", ready = true, profile = mapOf("name" to "kb"),
            intentions = intentions, sections = JsonObject(mapOf("routines" to JsonArray(routines), "deadlines" to JsonArray(deadlines))),
            unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null,
        )
        m.workingSet.value = ws
        return ws
    }

    private val gym = Candidate("r1", "routine", "Gym", null)
    private val form = Candidate("w1", "deadline", "Submit the form", null)
    private val device = Candidate("w2", "planned", "Device purchase", null)

    private fun routineRow() = row("id" to "r1", "title" to "Gym", "essential" to false, "reported" to null, "vis" to "normal")
    private fun deadlineRow() = row("id" to "w1", "title" to "Submit the form", "due_ms" to t0 + 3_600_000L, "hard" to true, "crit" to 2, "vis" to "normal")
    private fun reported(m: Memory, id: String) = m.workingSet.value!!.list("routines").first { (it["id"] as JsonPrimitive).content == id }["reported"].let { (it as? JsonPrimitive)?.takeIf { p -> p !is kotlinx.serialization.json.JsonNull }?.content }

    @Test fun aTickOnARoutineIsTheSkillsOwnResultWriteAndTheRowIsReportedAtOnce() = runBlocking<Unit> {
        val (m, graph) = memory()
        seed(m, routines = listOf(routineRow()))
        val r = m.tick(gym)
        assertTrue(r.ok, r.text)
        assertEquals("Marked “Gym” as done.", r.text)
        val write = graph.calls.single { it.third && "e.type = \$outcome" in it.first }
        assertEquals("r1", write.second["want"]!!.jsonPrimitive.content)
        assertEquals("done", write.second["outcome"]!!.jsonPrimitive.content)
        assertFalse("{{" in write.first || "§" in write.first, write.first)
        assertEquals("done", reported(m, "r1"), "the row shows it before the next read")
    }

    @Test fun doneOnADeadlineWithAReminderEndsTheReminderAndLeavesTheList() = runBlocking<Unit> {
        val (m, graph) = memory()
        seed(m, intentions = listOf(Intention("w1", "Submit the form", t0 + 60_000L, "remind")), deadlines = listOf(deadlineRow()))
        val r = m.tick(form)
        assertTrue(r.ok && "ended its reminder" in r.text, r.text)
        assertEquals(1, graph.calls.count { it.third && "w.next_nudge_at = null" in it.first && "w.window_end = null" in it.first && ":Event" !in it.first }, "the pending step is dismissed")
        assertTrue(m.workingSet.value!!.list("deadlines").isEmpty(), "a done deadline leaves the list")
        assertTrue(m.workingSet.value!!.intentions.isEmpty(), "and so does its planned step")
    }

    @Test fun skippedEndsTheReminderToo() = runBlocking<Unit> {
        val (m, graph) = memory()
        seed(m, intentions = listOf(Intention("r1", "Gym", t0 + 60_000L, "check-in")), routines = listOf(routineRow()))
        val r = m.tick(gym, "skipped")
        assertTrue(r.ok && r.text.startsWith("Marked “Gym” as skipped"), r.text)
        assertEquals(1, graph.calls.count { it.third && "w.next_nudge_at = null" in it.first && "w.window_end = null" in it.first && ":Event" !in it.first })
        assertEquals("skipped", reported(m, "r1"))
    }

    @Test fun laterMovesTheStepToTheGivenTimeAndTheCacheShowsIt() = runBlocking<Unit> {
        val (m, graph) = memory()
        seed(m, intentions = listOf(Intention("w2", "Device purchase", t0 + 60_000L, "remind", "buy it", "m1")))
        val at = t0 + 3 * 3_600_000L
        val r = m.later(device, at)
        assertTrue(r.ok && r.text.startsWith("Moved “Device purchase” to "), r.text)
        val write = graph.calls.single { it.third && "w.next_nudge_at = " in it.first && "w.window_end = " in it.first }
        assertFalse(":Event" in write.first || "nudge_snoozed" in write.first, write.first)
        assertEquals(at.toString(), write.second["atMs"]!!.jsonPrimitive.content)
        assertEquals("remind", write.second["action"]!!.jsonPrimitive.content, "the old step's action is kept")
        assertEquals(at, m.workingSet.value!!.intentions.single().dueMs)
    }

    @Test fun aTimeThatHasPassedIsRefusedAndNothingIsWritten() = runBlocking<Unit> {
        val (m, graph) = memory()
        seed(m, intentions = listOf(Intention("w2", "Device purchase", t0 + 60_000L)))
        val r = m.later(device, t0 - 1_000L)
        assertFalse(r.ok)
        assertTrue("already passed" in r.text, r.text)
        assertTrue(graph.calls.none { it.third })
    }

    @Test fun cancellingTheReminderEndsTheStepAndKeepsTheItem() = runBlocking<Unit> {
        val (m, graph) = memory()
        seed(m, intentions = listOf(Intention("w2", "Device purchase", t0 + 60_000L)))
        val r = m.cancelReminder(device)
        assertEquals("Cancelled the planned step for “Device purchase”.", r.text)
        assertTrue(graph.calls.any { it.third && "w.next_nudge_at = null" in it.first && "w.window_end = null" in it.first && ":Event" !in it.first })
        assertTrue(m.workingSet.value!!.intentions.isEmpty())
    }

    @Test fun anUnreachableMemoryKeepsTheTapInTheOutboxAndSaysSo() = runBlocking<Unit> {
        val (m, _) = memory(FakeGraph { _, _, w -> if (w) throw GraphException("offline", unreachable = true) else qr(emptyList()) })
        seed(m, routines = listOf(routineRow()))
        val r = m.tick(gym)
        assertTrue(r.ok && "saved on the phone" in r.text, r.text)
        assertEquals(1, m.queue.items().size, "it waits to be sent")
        assertEquals("done", reported(m, "r1"), "the row still shows it")
    }

    @Test fun aWriteTheMemoryRefusesIsNeverReportedAsDone() = runBlocking<Unit> {
        val (m, _) = memory(FakeGraph { _, _, w -> if (w) throw GraphException("constraint violated") else qr(emptyList()) })
        seed(m, routines = listOf(routineRow()))
        val r = m.tick(gym)
        assertFalse(r.ok)
        assertTrue("refused" in r.text, r.text)
        assertEquals(null, reported(m, "r1"), "the row is unchanged")
        assertTrue(m.queue.items().isEmpty())
    }

    @Test fun withNoMemoryConnectionNothingIsChangedAndTheReplySaysSo() = runBlocking<Unit> {
        val (m, graph) = memory(ready = false)
        seed(m, routines = listOf(routineRow()))
        val r = m.tick(gym)
        assertFalse(r.ok)
        assertTrue("not connected" in r.text, r.text)
        assertTrue(graph.calls.isEmpty())
    }

    @Test fun onlyTheTypedEditsRunWithoutAModel() = runBlocking<Unit> {
        val (m, graph) = memory()
        val r = m.editNow(listOf(ToolCall("x", "remind", JsonObject(mapOf("text" to JsonPrimitive("call"), "at" to JsonPrimitive("2099-01-01T10:00"))))), emptyList())
        assertFalse(r.ok)
        assertTrue("needs a model" in r.text)
        assertTrue(graph.calls.isEmpty())
    }
}
