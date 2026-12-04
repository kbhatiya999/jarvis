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

    @Test fun theSectionsOfTheSystemPromptAddUpToThePromptAndAreNamed() {
        val known = "(read 10:00) today: gym"
        val text = system(known = known, eventId = "e1", third = true, voice = true)
        val parts = PromptParts.sections(text)
        assertEquals(text.length, parts.sumOf { it.chars }, "nothing is left out of the count")
        assertTrue(parts.none { it.chars <= 0 }, parts.toString())
        val labels = parts.map { it.label }
        assertEquals(PromptParts.OPENING, labels.first())
        for (want in listOf(
            "The graph: labels, edges, fields", "Filing and write shapes", "The charter", "What people ask you", "Quick and deep side rules", "The queries (Cypher)",
            "Privacy on a third-party model", "Spoken answer rule", "The user: profile and time", "The plan: a filtered window, not the truth", "Id of the saved words",
        )) assertTrue(want in labels, "$want is a section: $labels")
        assertEquals(labels.distinct(), labels, "each section once")
        // The queries and the graph rules are the bulk of the skill; the profile is a line.
        val size = parts.associate { it.label to it.chars }
        assertTrue(size.getValue("The queries (Cypher)") > 4000, "$size")
        assertTrue(size.getValue("The user: profile and time") < 300, "$size")
        assertEquals("PLANNED (a filtered window, not the truth) ".length + known.length + 2, size.getValue("The plan: a filtered window, not the truth"), "the app's own knowledge is counted as written (its heading, the text, the blank line)")
    }

    @Test fun aWakeHasItsOwnSectionsAndReadsNoFilingOrPlaybook() {
        val text = system(wake = "a step is due", known = "(read 10:00) today: gym", eventId = null, third = true)
        val labels = PromptParts.sections(text).map { it.label }
        assertEquals(text.length, PromptParts.sections(text).sumOf { it.chars }, "nothing is left out of the count")
        for (want in listOf("The graph: labels, edges, fields", "The charter", "Quick and deep side rules", "The queries (Cypher)", "Privacy on a third-party model", "Wake rules", "The situation of this wake", "The plan: a filtered window, not the truth"))
            assertTrue(want in labels, "$want is a section of a wake: $labels")
        for (gone in listOf("Filing and write shapes", "What people ask you")) assertTrue(gone !in labels, "a wake no longer reads: $gone")
        assertEquals(labels.distinct(), labels, "each section once")
    }

    @Test fun theDeepAndTheGeminiRulesAreOneSectionToo() {
        val deep = PromptParts.sections(system(deep = true))
        assertTrue("Quick and deep side rules" in deep.map { it.label })
        assertEquals(system(deep = true).length, deep.sumOf { it.chars })
        assertEquals(listOf(PromptParts.OPENING), PromptParts.sections("plain text with no headings").map { it.label })
    }

    @Test fun whatACallWasForIsWorkedOutFromThePrompt() {
        val user = ChatMessage.User("hi")
        assertEquals(CallPurpose.QUICK, CallPurpose.of(listOf(ChatMessage.System(system()), user), emptyList()))
        assertEquals(CallPurpose.DEEP, CallPurpose.of(listOf(ChatMessage.System(system(deep = true)), user), emptyList()))
        assertEquals(CallPurpose.WAKE, CallPurpose.of(listOf(ChatMessage.System(system(wake = "a step is due")), user), emptyList()))
        assertEquals(CallPurpose.DIGEST, CallPurpose.of(listOf(ChatMessage.System(system()), ChatMessage.User(SkillText.digest("kb: hello"))), emptyList()))
        assertEquals(CallPurpose.TEST, CallPurpose.of(listOf(ChatMessage.System("This is a connectivity check. Do exactly what the user asks."), user), emptyList()))
        assertEquals(CallPurpose.OTHER, CallPurpose.of(listOf(user), emptyList()))
    }

    @Test fun aCallIsKeptWithEverySizeAndTheTokensTheProviderCounted() = runBlocking {
        val log = log()
        val args = JsonObject(mapOf("query" to JsonPrimitive("MATCH (n) RETURN n LIMIT 5")))
        val messages = call(
            ChatMessage.Assistant(null, listOf(ToolCall("c1", "read-cypher", args))),
            ChatMessage.ToolResult("c1", "read-cypher", "x".repeat(9000)),
        )
        val tools = listOf(ToolDef("read-cypher", "Run a read."), ToolDef("escalate", "Hand on."))
        chat(ChatReply("Nothing today.", emptyList(), TokenUse(6412, 12, 6424)), log).chat(flash, messages, tools, 1000)

        val r = log.calls.value.single()
        assertEquals(CallPurpose.QUICK, r.purpose); assertEquals(2, r.round, "one tool round came before this call"); assertTrue(r.ok); assertEquals(flash, r.model)
        assertEquals(messages.size, r.messages.size); assertEquals(2, r.tools.size)
        assertEquals(messages.sumOf { m -> when (m) { is ChatMessage.System -> m.text.length; is ChatMessage.User -> m.text.length; is ChatMessage.ToolResult -> m.text.length; is ChatMessage.Assistant -> ("read-cypher" + args).length } } + r.toolChars, r.promptChars)
        assertEquals(6412, r.exactTokens); assertEquals(TokenUse(6412, 12, 6424), r.usage)
        assertEquals("Nothing today.", r.answer)
        assertTrue(r.bodyBytes >= r.promptChars, "the body holds all of it and the JSON around it: ${r.bodyBytes} vs ${r.promptChars}")
        assertEquals("Result of read-cypher", r.messages.last().label); assertEquals("The request", r.messages[1].label)
        assertEquals(SliceGroup.MODEL_CALL, r.messages[2].group); assertEquals(SliceGroup.TOOL_RESULT, r.messages[3].group)

        val slices = r.slices()
        assertEquals(r.promptChars, slices.sumOf { it.chars }, "the breakdown adds up to the prompt")
        assertEquals(slices.map { it.chars }.sortedDescending(), slices.map { it.chars }, "the biggest part is first")
        assertEquals("Result of read-cypher", slices.first { it.group == SliceGroup.TOOL_RESULT }.label)
        assertTrue(slices.any { it.label == "Tool: escalate" && it.group == SliceGroup.TOOLS })
        // The shares of the exact total add up (within one token of rounding each).
        assertTrue(kotlin.math.abs(slices.sumOf { r.tokensFor(it.chars)!! } - 6412) <= slices.size)
        assertTrue("MATCH (n) RETURN n LIMIT 5" in r.promptText() && "=== tool: Result of read-cypher" in r.promptText())
    }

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

    @Test fun otherFailuresAreKeptToo() = runBlocking {
        val log = log()
        runCatching { chat(LlmException("Gemini: quota", status = 429, quota = true), log).chat(flash, call(), emptyList(), 1000) }
        val r = log.calls.value.single()
        assertEquals(PingKind.QUOTA, r.kind); assertNull(r.exactTokens); assertNull(r.limitTokens)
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

    @Test fun theProviderTokenCountsAreReadFromTheAnswer() {
        val withUsage = OpenAiCompatClient.parseReply(flash, 200, """{"choices":[{"message":{"content":"hi"}}],"usage":{"prompt_tokens":6412,"completion_tokens":12,"total_tokens":6424}}""")
        assertEquals(TokenUse(6412, 12, 6424), withUsage.usage); assertEquals("hi", withUsage.text)
        assertNull(OpenAiCompatClient.parseReply(flash, 200, """{"choices":[{"message":{"content":"hi"}}]}""").usage)
        assertEquals(TokenUse(50, 0, 50), OpenAiCompatClient.parseReply(flash, 200, """{"choices":[{"message":{"content":"hi"}}],"usage":{"prompt_tokens":50}}""").usage)
    }

    @Test fun theLimitAndTheSizeAreReadFromWhatProvidersSay() {
        assertEquals(12000 to 18432, OpenAiCompatClient.tokenLimits("Request too large ... on tokens per minute (TPM): Limit 12000, Requested 18432, please reduce"))
        assertEquals(8192 to 9000, OpenAiCompatClient.tokenLimits("This model's maximum context length is 8192 tokens. However, you requested 9000 tokens (7000 in the messages, 2000 in the completion)."))
        assertNull(OpenAiCompatClient.tokenLimits("Gemini: quota used up"))
    }
}
