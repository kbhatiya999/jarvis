package dev.freellm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonObject

/** 25/5.1 (moved from the app: 19/5.2): earlier rounds' tool results are shortened for a small model; the newest round and the history stay whole. */
class ToolResultsTest {
    private fun result(id: String, chars: Int, rows: Int = 40) = ChatMessage.ToolResult(id, "read-cypher", "{\"fields\":[\"t\"],\"rows\":[" + "x".repeat(chars) + "],\"rowCount\":$rows}")
    private fun asked(id: String) = ChatMessage.Assistant(null, listOf(ToolCall(id, "read-cypher", JsonObject(emptyMap()))))

    @Test fun earlierResultsAreShortenedOldestFirstUntilTheyFitAndTheNewestRoundStaysWhole() {
        val longHistory = ChatMessage.User("y".repeat(9_000))
        val msgs = listOf(ChatMessage.System("s"), longHistory, ChatMessage.User("how is the gym"), asked("c1"), result("c1", 5_000), asked("c2"), result("c2", 3_000), asked("c3"), result("c3", 8_000))
        val sent = ToolResults.compact(msgs, start = 3)
        assertSame(longHistory, sent[1], "history before the run is never touched")
        val first = sent[4] as ChatMessage.ToolResult
        assertTrue(first.text.length < 500 && "from round 1 had 40 rows" in first.text && "call it again" in first.text, first.text)
        assertSame(msgs[6], sent[6], "the second result fits once the first is shortened")
        assertSame(msgs[8], sent[8], "the newest round stays whole")
        val earlier = listOf(4, 6).sumOf { (sent[it] as ChatMessage.ToolResult).text.length }
        assertTrue(earlier <= ToolResults.EARLIER_CHARS, "earlier results now $earlier chars")
        assertEquals("c1", first.callId, "the call it answers is kept")
    }

    @Test fun aRunThatFitsIsSentAsItIs() {
        val msgs = listOf(ChatMessage.System("s"), ChatMessage.User("q"), asked("c1"), result("c1", 1_000), asked("c2"), result("c2", 9_000))
        assertSame(msgs, ToolResults.compact(msgs, start = 2))
        val one = msgs.take(4)
        assertSame(one, ToolResults.compact(one, start = 2), "a single round has nothing earlier")
    }

}
