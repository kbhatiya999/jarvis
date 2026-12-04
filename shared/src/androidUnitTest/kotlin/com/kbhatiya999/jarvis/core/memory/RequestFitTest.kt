package com.kbhatiya999.jarvis.core.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import dev.freellm.ChatMessage
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.Provider
import dev.freellm.TokenBudget
import dev.freellm.ToolCall

/** 19/4.1 and 19/5.5: a request is sized before it is sent and shrunk in a set order to fit its model; too big even then, it is not sent. */
class RequestFitTest {
    private val groq = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private val gemini = ModelRef(Provider.GEMINI, "gemini-3.8-flash")
    private fun asked(id: String) = ChatMessage.Assistant(null, listOf(ToolCall(id, "read-cypher", kotlinx.serialization.json.JsonObject(emptyMap()))))
    private fun result(id: String, chars: Int) = ChatMessage.ToolResult(id, "read-cypher", "{\"rows\":[\"" + "r".repeat(chars) + "\"],\"rowCount\":9}")

    /** A request: [system] chars of system text, [lines] history lines of [lineChars], a whisper with [context] chars of talk, two rounds of [results]. */
    private fun request(system: Int, lines: Int, lineChars: Int, context: Int, results: Int) =
        listOf(ChatMessage.System("s".repeat(system) + "\n\nPLANNED (a filtered window, not the truth) " + "p".repeat(2_000))) +
            List(lines) { ChatMessage.User("h$it " + "h".repeat(lineChars)) } +
            ChatMessage.User("how is the gym" + Whisper.CONTEXT_MARK + " answer the request above, not this:\n" + "t".repeat(context) + ")") +
            listOf(asked("a"), result("a", results), asked("b"), result("b", results))

    @Test fun theEstimateCountsTheWholeBodyAndKeepsRoomForTheAnswer() {
        val small = TokenBudget.estimate(groq, listOf(ChatMessage.User("hi")), emptyList())
        assertTrue(small in TokenBudget.ANSWER_TOKENS..TokenBudget.ANSWER_TOKENS + 50, "$small")
        val text = "x".repeat(32_000)
        val big = TokenBudget.estimate(groq, listOf(ChatMessage.User(text)), emptyList())
        assertTrue(big >= 10_000 + TokenBudget.ANSWER_TOKENS, "32,000 characters at 3.2 a token: $big")
        val withTools = TokenBudget.estimate(groq, listOf(ChatMessage.User(text)), FastReads.definitions)
        assertTrue(withTools > big + 300, "the tool definitions count too")
        assertEquals(null, TokenBudget.limit(gemini)); assertEquals(TokenBudget.GROQ_LIMIT, TokenBudget.limit(groq))
    }

    @Test fun aRequestThatFitsOrHasNoLimitIsSentAsItIs() {
        val r = request(system = 3_000, lines = 2, lineChars = 200, context = 500, results = 500)
        val fit = RequestFit.fit(groq, r, 2, { "lean" }, emptyList())
        assertTrue(fit.fits); assertSame(r, fit.messages); assertTrue(fit.steps.isEmpty())
        val huge = request(system = 60_000, lines = 8, lineChars = 3_000, context = 3_000, results = 6_000)
        assertSame(huge, RequestFit.fit(gemini, huge, 8, { "lean" }, emptyList()).messages, "Gemini: no limit, nothing shrunk")
    }

    @Test fun itShrinksInTheSetOrderAndStopsAsSoonAsItFits() {
        // a little over: only some history goes
        val over = request(system = 12_000, lines = 8, lineChars = 1_000, context = 1_000, results = 800)
        val a = RequestFit.fit(groq, over, 8, { "lean" }, emptyList())
        assertTrue(a.fits, a.toString()); assertEquals(1, a.steps.size); assertTrue(a.steps.single().startsWith("left out") && "history" in a.steps.single(), a.steps.toString())
        assertTrue(a.messages.size in 7..over.size - 1, "some history lines dropped, not all")
        assertEquals("h7 ", (a.messages[a.messages.indexOfFirst { it is ChatMessage.User && it.text.startsWith("how is") } - 1] as ChatMessage.User).text.take(3), "the newest history line is the last to go")
        // far over: every step in order
        val far = request(system = 16_000, lines = 8, lineChars = 1_000, context = 3_000, results = 4_000)
        val b = RequestFit.fit(groq, far, 8, { "s".repeat(16_000) }, emptyList())
        assertEquals(listOf("left out 8 history line(s)", "shortened every earlier tool result", "left out the talk's context", "left out the planned window", "shortened the newest tool results").take(b.steps.size), b.steps, "the order")
        assertTrue(b.fits && b.steps.size >= 4, b.steps.toString())
        val request = b.messages.first { it is ChatMessage.User } as ChatMessage.User
        assertEquals("how is the gym", request.text, "the owner's words stay, the talk's context goes")
        assertFalse("PLANNED" in (b.messages.first() as ChatMessage.System).text)
    }

    @Test fun tooBigEvenAfterShrinkingIsNotSentAndTheRunSaysSo() = runBlocking {
        val stuck = request(system = 40_000, lines = 1, lineChars = 100, context = 100, results = 100)
        val fit = RequestFit.fit(groq, stuck, 1, { null }, emptyList())
        assertFalse(fit.fits); assertTrue(fit.tokens > TokenBudget.GROQ_LIMIT)
        // the whole quick lane on free Groq: refused before any call, so the next model takes it without a wasted 413
        val chat = FakeChat(say("never"))
        val e = assertFailsWith<LlmException> { SkillRuntime(chat, FakeGraph()).run("how is the gym", groq, "Monday") }
        assertTrue(e.tooLarge && "even after shrinking" in e.brief, e.brief)
        assertTrue(chat.models.isEmpty(), "Groq is never called")
        // the read-only lane fits
        val read = FakeChat(say("Gym is fine."))
        val graph = FakeGraph()
        assertEquals("Gym is fine.", SkillRuntime(read, graph).also { it.fastReads = GraphReader(graph) }.run("how is the gym", groq, "Monday", readOnly = true).text)
    }
}
