package com.kbhatiya999.jarvis.core.memory

import dev.freellm.ChatMessage
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.Provider
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkillRuntimeTest {
    private val gemini = ModelRef(Provider.GEMINI, "gemini-3.8-flash")
    private val now = "Saturday 2026-11-28 09:30 (Asia/Kolkata)"

    private fun run(
        chat: FakeChat,
        graph: FakeGraph = FakeGraph(),
        model: ModelRef = gemini,
        maxCalls: Int = 8,
        decisions: MutableList<String> = mutableListOf(),
        request: String = "jarvis today",
    ) = runBlocking {
        SkillRuntime(chat, graph).run(request, model, now, maxCalls = maxCalls, onDecision = { decisions += it })
    }

    @Test fun uninitializedDatabaseIsNeitherReadNorWrittenAndModelIsNotCalled() {
        val chat = FakeChat()
        val graph = FakeGraph { _, _, _ -> qr(listOf("ready", "name", "timezone"), listOf(0, "kb", "Asia/Kolkata")) }
        val r = run(chat, graph, request = "I have to pay rent by Friday")
        assertEquals(SkillRuntime.NOT_SET_UP, r.stopped)
        assertFalse(r.wrote)
        assertEquals(0, r.toolCalls)
        assertTrue(chat.seen.isEmpty())
        assertTrue(graph.calls.none { it.third })
    }

    @Test fun toolLoopReportsWritesOnlyWhenTheySucceed() {
        val okChat = FakeChat(call("write-cypher", "query" to "CREATE (e:Event {id: randomUUID(), type: 'said'})", "reason" to "Record"), say("Noted."))
        val okGraph = FakeGraph { s, _, _ -> if (s.contains("Person {id:'me'}")) profileRow() else qr(emptyList(), counters = updates()) }
        val okDecisions = mutableListOf<String>()
        val ok = run(okChat, okGraph, decisions = okDecisions)
        assertTrue(ok.wrote)
        assertEquals(listOf("Saved: Record"), okDecisions)

        val badChat = FakeChat(call("write-cypher", "query" to "CREATE (e:Event)", "reason" to "x"), say("Failed."))
        val badGraph = FakeGraph { s, _, _ -> if (s.contains("Person {id:'me'}")) profileRow() else throw GraphException("Invalid input") }
        val badDecisions = mutableListOf<String>()
        val bad = run(badChat, badGraph, decisions = badDecisions)
        assertFalse(bad.wrote)
        assertTrue(badDecisions.isEmpty())
    }

    @Test fun callBudgetAndTwoConsecutiveErrorsStopTheRun() {
        val budgeted = FakeChat(call("get-schema", id = "a"), call("get-schema", id = "b"), say("Done."))
        val r1 = run(budgeted, maxCalls = 2)
        assertEquals(2, r1.toolCalls)
        assertEquals(listOf(5, 5, 2), budgeted.toolsOffered)

        val oneErr = run(FakeChat(call("read-cypher", "query" to "CREATE (n)", id = "a"), call("get-schema", id = "b"), say("Fixed.")))
        assertNull(oneErr.stopped)

        val twoErr = FakeChat(call("read-cypher", "query" to "CREATE (n)", id = "a"), call("read-cypher", "query" to "CREATE (n)", id = "b"), say("never"))
        val r2 = run(twoErr)
        assertEquals("tool errors", r2.stopped)
        assertEquals(2, twoErr.seen.size)
    }

    @Test fun thirdPartyModelGetsPrivacyRuleAndGeminiDoesNot() {
        val third = FakeChat(say("ok"))
        run(third, model = ModelRef(Provider.OPENROUTER, "some/free-model"))
        assertTrue("third-party" in (third.seen.single().first() as ChatMessage.System).text)

        val own = FakeChat(say("ok"))
        run(own, model = gemini)
        assertFalse("third-party" in (own.seen.single().first() as ChatMessage.System).text)
    }

    @Test fun unreachableGraphAndProviderErrorsSurface() {
        val down = FakeGraph { _, _, _ -> throw GraphException("down", unreachable = true) }
        assertTrue(assertFailsWith<GraphException> { run(FakeChat(say("x")), down) }.unreachable)

        val downMid = FakeGraph { s, _, _ -> if (s.contains("Person {id:'me'}")) profileRow() else throw GraphException("down", unreachable = true) }
        assertTrue(assertFailsWith<GraphException> { run(FakeChat(call("read-cypher", "query" to "RETURN 1")), downMid) }.unreachable)

        assertTrue(assertFailsWith<LlmException> { run(FakeChat(LlmException("quota", status = 429, quota = true))) }.quota)
    }

    @Test fun skillNamesOnlySchemaLabelsAndEdgesWithNoLeftoverPlaceholders() {
        val text = SkillText.build("UTC", "", "now", 8, false)
        assertTrue("{{" !in text && "§" !in text)
        val labels = Regex("\\(\\w*:([A-Z][A-Za-z]+)").findAll(text).map { it.groupValues[1] }.toSet()
        val allowed = setOf(
            "Area", "Project", "Resource", "Archive", "Note", "Task", "Routine", "Appointment", "Obstacle", "Protocol", "Principle",
            "Dynamic", "Lesson", "Transaction", "Event", "State", "Move", "Person", "Thing", "Quote", "Want",
            "Talk", "Step", "Basics", "Legacy", "Counter",
        )
        assertTrue(allowed.containsAll(labels), "unknown labels in skill text: ${labels - allowed}")
        val edges = Regex("\\[\\w*:([A-Z_]+)").findAll(text).map { it.groupValues[1] }.toSet()
        val allowedEdges = setOf(
            "IN", "SERVES", "PART_OF", "BLOCKS", "RESOLVES", "GUIDES", "DEPENDS_ON", "GOVERNS", "USES", "INVOLVES", "ABOUT", "FROM", "SUPERSEDES",
            "HAS_STEP", "BECAME",
        )
        assertTrue(allowedEdges.containsAll(edges), "unknown edges in skill text: ${edges - allowedEdges}")
    }
}
