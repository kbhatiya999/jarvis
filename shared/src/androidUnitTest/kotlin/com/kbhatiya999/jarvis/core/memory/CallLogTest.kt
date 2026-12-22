package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.ChatMessage
import dev.freellm.ChatReply
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.OpenAiCompatClient
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.TokenUse
import dev.freellm.ToolCall
import dev.freellm.ToolDef

/** The call log: what was sent to a model, cut into named parts with sizes, and what the provider counted and said. */
class CallLogTest {
    private val flash = ModelRef(Provider.GEMINI, "gemini-3.8-flash")
    private val groq = ModelRef(Provider.GROQ, "qwen/qwen3.8-27b")

    private fun system(deep: Boolean = false, wake: String? = null, known: String = "", eventId: String? = null, third: Boolean = false, voice: Boolean = false) =
        SkillText.build("Asia/Kolkata", "name kb", "Sat 2026-11-28 10:00", 8, third, known = known, eventId = eventId, deep = deep, wake = wake, voice = voice)

    private fun call(vararg extra: ChatMessage, system: String = system()): List<ChatMessage> = listOf(ChatMessage.System(system), ChatMessage.User("what is on today")) + extra

    private fun log(platform: FakePlatform = FakePlatform()) = CallLog(platform)

    private fun chat(reply: Any, log: CallLog, clock: () -> Long = { 1_000L }) = RecordingChat(FakeChat(reply), clock, log) { _, _ -> }

    @Test fun aRefusalAsTooLargeKeepsTheLimitAndTheSizeTheProviderQuotedWithoutTheOrganisation() = runBlocking {
        val log = log()
        val refusal = LlmException(
            "Groq qwen/qwen3.8-27b: Request too large for model `qwen/qwen3.8-27b` in organization `org_01abcdef` service tier `on_demand` on tokens per minute (TPM): Limit 12000, Requested 18432, please reduce your message size and try again.",
            status = 413, tooLarge = true,
        )
        runCatching { chat(refusal, log).chat(groq, call(), listOf(ToolDef("read-cypher", "r")), 1000) }
        val r = log.calls.value.single()
        assertFalse(r.ok); assertEquals(PingKind.TOO_LARGE, r.kind)
        assertEquals(12000, r.limitTokens); assertEquals(18432, r.requestedTokens); assertEquals(18432, r.exactTokens, "the quoted size is the exact one")
        assertNull(r.usage); assertNull(r.answer)
        assertFalse("org_01abcdef" in r.error.orEmpty(), r.error)
        assertTrue("Limit 12000" in r.error.orEmpty())
    }

    @Test fun theLogIsKeptInAFileAndComesBackTheSame() = runBlocking {
        val platform = FakePlatform()
        val log = log(platform)
        var t = 5_000L
        chat(ChatReply("hi", listOf(ToolCall("c9", "escalate", JsonObject(mapOf("reason" to JsonPrimitive("needs a plan"))))), TokenUse(100, 5, 105)), log) { t++ }.chat(flash, call(), listOf(ToolDef("escalate", "Hand on.")), 1000)
        runCatching { chat(LlmException("Gemini: busy", status = 503, unavailable = true), log) { t++ }.chat(flash, call(), emptyList(), 1000) }
        assertNotNull(platform.files[CallLog.FILE])
        val again = CallLog(platform).calls.value
        assertEquals(log.calls.value, again)
        assertEquals(listOf(true, false), again.map { it.ok })
        assertTrue(again.first().answerCalls.single().startsWith("escalate"))
        assertEquals(emptyList(), CallLog.decode("not json"))
        assertEquals(emptyList(), CallLog.decode(null))
        log.clear()
        assertNull(platform.files[CallLog.FILE]); assertTrue(CallLog(platform).calls.value.isEmpty())
    }

    @Test fun onlyTheNewestCallsAreKeptAndAHugeTextIsClippedButItsSizeStaysTrue() = runBlocking {
        val platform = FakePlatform()
        val log = log(platform)
        var t = 1L
        val big = "y".repeat(100_000)
        repeat(25) { n -> chat(ChatReply("ok $n", emptyList()), log) { t++ }.chat(flash, listOf(ChatMessage.System("s"), ChatMessage.User(big)), emptyList(), 1000) }
        val kept = log.calls.value
        assertTrue(kept.size < 20, "the file stays within its cap: ${kept.size} kept")
        assertEquals("ok 24", kept.last().answer, "the newest is kept")
        assertTrue(kept.sumOf { it.storedChars } <= CallLog.MAX_TOTAL)
        val m = kept.last().messages[1]
        assertEquals(100_000, m.chars, "the size is the real one"); assertTrue(m.text.length < 100_000 && "more characters, not kept" in m.text)
        assertEquals(kept.map { it.id }.distinct(), kept.map { it.id }, "ids are unique even for calls in the same millisecond")
        assertEquals(kept, CallLog(platform).calls.value)
    }

}
