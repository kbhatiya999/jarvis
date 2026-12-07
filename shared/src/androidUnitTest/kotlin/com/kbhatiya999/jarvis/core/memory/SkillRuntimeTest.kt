package com.kbhatiya999.jarvis.core.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.ChatMessage
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.Provider

class SkillRuntimeTest {
    private val gemini = ModelRef(Provider.GEMINI, "gemini-3.8-flash")
    private val groq = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private val now = "Saturday 2026-11-28 09:30 (Asia/Kolkata)"

    private fun run(chat: FakeChat, graph: FakeGraph = FakeGraph(), model: ModelRef = gemini, maxCalls: Int = 8,
                    decisions: MutableList<String> = mutableListOf(), request: String = "jarvis today") = runBlocking {
        SkillRuntime(chat, graph).run(request, model, now, maxCalls = maxCalls, onDecision = { decisions += it })
    }

    @Test fun aDatabaseThatIsNotSetUpForTheNewLayoutIsNeitherReadNorWritten() {
        val chat = FakeChat()
        val graph = FakeGraph { _, _, _ -> qr(listOf("ready", "name", "timezone"), listOf(0, "kb", "Asia/Kolkata")) }
        val r = run(chat, graph, request = "I have to pay rent by Friday")
        assertEquals(SkillRuntime.NOT_SET_UP, r.stopped); assertFalse(r.wrote); assertEquals(0, r.toolCalls)
        assertTrue(chat.seen.isEmpty(), "the model is never called")
        assertEquals(1, graph.calls.size, "only the profile read ran")
        assertTrue(graph.calls.none { it.third }, "nothing was written")
        assertTrue("untouched" in r.text)
    }

    @Test fun anAnswerWithNoToolCalls() {
        val chat = FakeChat(say("Nothing today, kb."))
        val r = run(chat)
        assertEquals("Nothing today, kb.", r.text); assertEquals(0, r.toolCalls); assertFalse(r.wrote)
        val system = (chat.seen.single().first() as ChatMessage.System).text
        assertTrue("name kb" in system && "pronouns he/him/his" in system, "the profile is read first and given to the model")
        assertTrue("datetime({timezone: 'Asia/Kolkata'})" in system, "the user's timezone is filled into the queries")
        assertTrue("{{" !in system && "§" !in system, "no placeholder is left")
        assertTrue(now in system)
        assertEquals(ChatMessage.User("jarvis today"), chat.seen.single().last())
        assertEquals("Asia/Kolkata", r.timezone)
    }

    @Test fun theToolLoopRunsToolsAndFeedsResultsBack() {
        val chat = FakeChat(call("read-cypher", "query" to "MATCH (n:Task) WHERE n.visibility = 'normal' RETURN n.title"), say("One task: pay rent."))
        val graph = FakeGraph { s, _, _ -> if (s.contains("Person {id:'me'}")) profileRow() else qr(listOf("n.title"), listOf("pay rent")) }
        val r = run(chat, graph)
        assertEquals("One task: pay rent.", r.text); assertEquals(1, r.toolCalls)
        assertEquals(2, graph.calls.size, "the profile read, then the model's read")
        val second = chat.seen[1]
        assertIs<ChatMessage.Assistant>(second[second.size - 2])
        val result = second.last() as ChatMessage.ToolResult
        assertEquals("c1", result.callId); assertTrue("pay rent" in result.text)
    }

    @Test fun aWriteIsReportedWithItsReason() {
        val chat = FakeChat(
            call("write-cypher", "query" to "CREATE (e:Event {id: randomUUID(), type: 'said'})", "reason" to "Record what kb said"),
            say("Noted."),
        )
        val graph = FakeGraph { s, _, w -> if (s.contains("Person {id:'me'}")) profileRow() else qr(emptyList(), counters = updates()) }
        val decisions = mutableListOf<String>()
        val r = run(chat, graph, decisions = decisions)
        assertTrue(r.wrote); assertEquals(listOf("Saved: Record what kb said"), decisions)
    }

    @Test fun aFailedWriteIsNotReportedAsSaved() {
        val chat = FakeChat(call("write-cypher", "query" to "CREATE (e:Event)", "reason" to "x"), say("I could not save that."))
        val graph = FakeGraph { s, _, _ -> if (s.contains("Person {id:'me'}")) profileRow() else throw GraphException("Invalid input") }
        val decisions = mutableListOf<String>()
        val r = run(chat, graph, decisions = decisions)
        assertFalse(r.wrote); assertTrue(decisions.isEmpty())
    }

    @Test fun theCallBudgetEndsTheLoop() {
        val chat = FakeChat(call("get-schema", id = "a"), call("get-schema", id = "b"), say("Here is what I have."))
        val r = run(chat, maxCalls = 2)
        assertEquals(2, r.toolCalls)
        // Three graph tools plus the phone's own two (escalate, quiet_until); the graph's three are withdrawn once the budget is used.
        assertEquals(listOf(5, 5, 2), chat.toolsOffered, "the graph tools are withdrawn once the budget is used; the phone's own stay")
        assertEquals("Here is what I have.", r.text)
    }

    @Test fun twoToolErrorsInARowStopTheRun() {
        val chat = FakeChat(
            call("read-cypher", "query" to "CREATE (n)", id = "a"),
            call("read-cypher", "query" to "CREATE (n)", id = "b"),
            say("never reached"),
        )
        val r = run(chat)
        assertEquals("tool errors", r.stopped); assertTrue("stopped" in r.text); assertEquals(2, r.toolCalls)
        assertEquals(2, chat.seen.size, "the model is not asked a third time")
    }

    @Test fun oneErrorIsReturnedToTheModelOnce() {
        val chat = FakeChat(call("read-cypher", "query" to "CREATE (n)", id = "a"), call("get-schema", id = "b"), say("Fixed."))
        val r = run(chat)
        assertNull(r.stopped); assertEquals("Fixed.", r.text)
    }

    @Test fun aThirdPartyModelGetsThePrivacyRule() {
        val chat = FakeChat(say("ok"))
        run(chat, model = ModelRef(Provider.OPENROUTER, "some/free-model")) // Groq's free limit cannot take the whole quick lane (19/4.1)
        val system = (chat.seen.single().first() as ChatMessage.System).text
        assertTrue("third-party" in system)
        val chat2 = FakeChat(say("ok"))
        run(chat2, model = gemini)
        assertFalse("third-party" in (chat2.seen.single().first() as ChatMessage.System).text)
    }

    @Test fun anUnreachableGraphSurfacesToTheCaller() {
        val graph = FakeGraph { _, _, _ -> throw GraphException("Can't reach Neo4j", unreachable = true) }
        assertTrue(assertFailsWith<GraphException> { run(FakeChat(say("x")), graph) }.unreachable)
    }

    @Test fun anUnreachableGraphMidRunSurfacesToo() {
        val graph = FakeGraph { s, _, _ -> if (s.contains("Person {id:'me'}")) profileRow() else throw GraphException("down", unreachable = true) }
        assertTrue(assertFailsWith<GraphException> { run(FakeChat(call("read-cypher", "query" to "RETURN 1")), graph) }.unreachable)
    }

    @Test fun aProviderErrorSurfaces() {
        val e = assertFailsWith<LlmException> { run(FakeChat(LlmException("quota", status = 429, quota = true))) }
        assertTrue(e.quota)
    }

    @Test fun noProfileMeansTheModelIsToldToAsk() {
        val chat = FakeChat(say("What should I call you?"))
        val graph = FakeGraph { _, _, _ -> qr(listOf("name", "timezone"), listOf(null, null)) }
        val r = run(chat, graph)
        assertEquals("UTC", r.timezone)
        assertTrue("no profile is stored yet" in (chat.seen.single().first() as ChatMessage.System).text)
    }

    @Test fun historyIsPassedBetweenTheSystemPromptAndTheRequest() = runBlocking {
        val chat = FakeChat(say("ok"))
        SkillRuntime(chat, FakeGraph()).run("done", gemini, now, history = listOf(ChatMessage.User("check"), ChatMessage.Assistant("Did you drink water?")))
        val m = chat.seen.single()
        assertEquals(4, m.size); assertIs<ChatMessage.System>(m[0]); assertEquals(ChatMessage.User("done"), m[3])
        assertEquals(ChatMessage.Assistant("Did you drink water?"), m[2])
    }
}

class SkillTextTest {
    @Test fun buildFillsEveryPlaceholder() {
        val text = SkillText.build("Asia/Kolkata", "name kb", "now", 8, thirdParty = false)
        assertTrue("{{" !in text && "§" !in text)
        assertTrue("MATCH (n:Appointment)" in text && "\$q" in text, "parameters keep their dollar sign")
        assertTrue("at most 8 tool calls" in text)
    }

    @Test fun theSkillNamesOnlyLabelsAndEdgesOfTheSchema() {
        val text = SkillText.build("UTC", "", "now", 8, false)
        val labels = Regex("\\(\\w*:([A-Z][A-Za-z]+)").findAll(text).map { it.groupValues[1] }.toSet()
        val allowed = setOf("Area", "Project", "Resource", "Archive", "Note", "Task", "Routine", "Appointment", "Obstacle", "Protocol", "Principle",
            "Dynamic", "Lesson", "Transaction", "Event", "State", "Move", "Person", "Thing", "Quote", "Want",
            "Talk", "Step", "Basics", "Legacy", "Counter") // 14: talks, their steps and the basics record; the conversion's staging copy: read only to leave it out of the inbox; 47/2: monotonic code Counter

        assertTrue(allowed.containsAll(labels), "unknown labels in the skill text: ${labels - allowed}")
        val edges = Regex("\\[\\w*:([A-Z_]+)").findAll(text).map { it.groupValues[1] }.toSet()
        val allowedEdges = setOf("IN", "SERVES", "PART_OF", "BLOCKS", "RESOLVES", "GUIDES", "DEPENDS_ON", "GOVERNS", "USES", "INVOLVES", "ABOUT", "FROM", "SUPERSEDES",
            "HAS_STEP", "BECAME") // 14: a Gemini session's steps; the conversion's link from a staged original, read only to leave converted drafts out of the inbox
        assertTrue(allowedEdges.containsAll(edges), "unknown edges in the skill text: ${edges - allowedEdges}")
    }
}
