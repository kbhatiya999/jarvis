package dev.freellm

import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** 25/6.2 and 25/6.9: the generic steps of a request's fit (moved from the app's RequestFit, 19/5.5): history, earlier results, the app's own steps, the newest results, in that order and only as far as needed. */
class FitRequestTest {
    private val groq = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private fun call(id: String) = ChatMessage.Assistant(null, listOf(ToolCall(id, "read", JsonObject(emptyMap()))))

    @Test fun `25-6-2 a request that fits is returned as it is, and no limit is no fit work`() {
        val m = listOf(ChatMessage.System("s"), ChatMessage.User("hi"))
        val f = FitRequest.fit(groq, m, emptyList())
        assertSame(m, f.messages); assertTrue(f.fits && f.steps.isEmpty())
        val none = FitRequest.fit(ModelRef(Provider.GEMINI, "x"), m, emptyList())
        assertTrue(none.fits); assertEquals(null, none.limit)
    }

    @Test fun `25-6-2 the history goes first, oldest line first, and the request and the system text stay`() {
        val history = (1..6).map { ChatMessage.User("line $it " + "x".repeat(6_000)) }
        val m = listOf<ChatMessage>(ChatMessage.System("system")) + history + ChatMessage.User("the request")
        val f = FitRequest.fit(groq, m, emptyList(), historyCount = 6)
        assertTrue(f.fits, f.toString())
        assertEquals("system", (f.messages.first() as ChatMessage.System).text)
        assertEquals("the request", (f.messages.last() as ChatMessage.User).text)
        assertTrue(f.messages.size < m.size && f.steps.single().startsWith("left out"), f.steps.toString())
        assertTrue((f.messages[1] as ChatMessage.User).text.startsWith("line ") && !(f.messages[1] as ChatMessage.User).text.startsWith("line 1 "), "the oldest went first")
    }

    @Test fun `25-6-2 earlier tool results are shortened before the app's steps, and the app's steps before the newest results`() {
        val big = "y".repeat(30_000)
        val m = listOf(
            ChatMessage.System("s"), ChatMessage.User("q"),
            call("1"), ChatMessage.ToolResult("1", "read", big),
            call("2"), ChatMessage.ToolResult("2", "read", big),
        )
        val ran = ArrayList<String>()
        val step = FitStep("my own step") { ran += "ran"; null }
        val f = FitRequest.fit(groq, m, emptyList(), between = listOf(step))
        assertTrue(f.steps.first() == "shortened every earlier tool result", f.steps.toString())
        assertTrue("shortened the newest tool results" in f.steps && f.fits, f.steps.toString())
        assertEquals(listOf("ran"), ran, "the app's step was asked once (it had nothing to cut)")
        assertTrue(f.steps.indexOf("shortened every earlier tool result") < f.steps.indexOf("shortened the newest tool results"))
    }

    @Test fun `25-6-2 an app's step that cuts is named and may make the rest unnecessary`() {
        val big = "z".repeat(30_000)
        val m = listOf(ChatMessage.System("lane " + big), ChatMessage.User("q"))
        val lean = FitStep("left out the window") { listOf(ChatMessage.System("lane")) + it.drop(1) }
        val f = FitRequest.fit(groq, m, emptyList(), between = listOf(lean))
        assertEquals(listOf("left out the window"), f.steps); assertTrue(f.fits)
    }

    @Test fun `25-6-2 when nothing is left to cut it says it does not fit`() {
        val m = listOf(ChatMessage.System("lane " + "z".repeat(60_000)), ChatMessage.User("q"))
        assertFalse(FitRequest.fit(groq, m, emptyList()).fits)
    }
}
