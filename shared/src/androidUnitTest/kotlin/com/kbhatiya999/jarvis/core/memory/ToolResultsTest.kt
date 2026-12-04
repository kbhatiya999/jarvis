package com.kbhatiya999.jarvis.core.memory

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import dev.freellm.ChatMessage
import dev.freellm.ModelRef
import dev.freellm.Provider
import dev.freellm.ToolCall
import dev.freellm.ToolResults

/** 19/5.2: earlier rounds' tool results are shortened for a small model; the newest round and the history stay whole. */
class ToolResultsTest {
    private fun result(id: String, chars: Int, rows: Int = 40) = ChatMessage.ToolResult(id, "read-cypher", "{\"fields\":[\"t\"],\"rows\":[" + "x".repeat(chars) + "],\"rowCount\":$rows}")
    private fun asked(id: String) = ChatMessage.Assistant(null, listOf(ToolCall(id, "read-cypher", kotlinx.serialization.json.JsonObject(emptyMap()))))

    @Test fun onGroqEarlierBigReadsAreShortenedAndResultsCappedWhileGeminiGetsThemWhole() = runBlocking {
        // results that fit Groq's limit once the earlier ones are shortened (bigger ones would make 19/5.5 shorten the newest too)
        val row = "a".repeat(60)
        val graph = FakeGraph { s, _, _ -> if ("Person {id:'me'}" in s) profileRow() else qr(listOf("t"), *Array(25) { listOf(row) }) }
        // fast reads: a third party's raw Cypher must carry visibility filters, these carry them already
        fun script() = FakeChat(call("find", "words" to "gym", id = "a"), call("find", "words" to "swim", id = "b"), call("find", "words" to "run", id = "c"), say("done"))
        val groq = script()
        SkillRuntime(groq, graph).also { it.fastReads = GraphReader(graph) }.run("what is there", ModelRef(Provider.GROQ, "openai/gpt-oss-120b"), "Monday", readOnly = true)
        val groqResults = groq.seen.last().filterIsInstance<ChatMessage.ToolResult>()
        assertTrue("shortened to save room" in groqResults.first().text, "the oldest read is shortened")
        assertTrue("shortened to save room" !in groqResults.last().text, "the newest is whole")
        val gemini = script()
        SkillRuntime(gemini, graph).also { it.fastReads = GraphReader(graph) }.run("what is there", ModelRef(Provider.GEMINI, "gemini-3.8-flash"), "Monday", readOnly = true)
        val geminiResults = gemini.seen.last().filterIsInstance<ChatMessage.ToolResult>()
        assertTrue(geminiResults.none { "shortened to save room" in it.text }, "Gemini has room: nothing is shortened")
        assertEquals(3, geminiResults.size)
        assertEquals(GraphPolicy.DEFAULT_RESULT_CHARS, FreeTiers.resultCap(ModelRef(Provider.GEMINI, "gemini-3.8-flash"), GraphPolicy.DEFAULT_RESULT_CHARS), "a Cypher result keeps 12,000 on Gemini")
        assertEquals(dev.freellm.ToolResults.SMALL_MODEL_RESULT_CHARS, FreeTiers.resultCap(ModelRef(Provider.OPENROUTER, "x"), GraphPolicy.DEFAULT_RESULT_CHARS), "and 6,000 elsewhere")
    }
}
