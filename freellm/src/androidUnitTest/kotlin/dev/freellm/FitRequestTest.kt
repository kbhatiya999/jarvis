package dev.freellm

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Core request fitting, tool-result compaction, refusal/header parsing, and FreeLlm.wrap accounting. */
class FitRequestTest {
    private val groq = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private fun call(id: String) = ChatMessage.Assistant(null, listOf(ToolCall(id, "read", JsonObject(emptyMap()))))

    @Test fun fitOrderHistoryEarlierStepsAppStepsNewestAndUnfittable() {
        val small = listOf(ChatMessage.System("s"), ChatMessage.User("hi"))
        assertSame(small, FitRequest.fit(groq, small, emptyList()).messages)
        assertNull(FitRequest.fit(ModelRef(Provider.GEMINI, "x"), small, emptyList()).limit)

        val history = (1..6).map { ChatMessage.User("line $it " + "x".repeat(6_000)) }
        val withHist = listOf<ChatMessage>(ChatMessage.System("system")) + history + ChatMessage.User("the request")
        val fh = FitRequest.fit(groq, withHist, emptyList(), historyCount = 6)
        assertTrue(fh.fits && fh.messages.size < withHist.size)
        assertEquals("system", (fh.messages.first() as ChatMessage.System).text)
        assertEquals("the request", (fh.messages.last() as ChatMessage.User).text)

        val big = "y".repeat(30_000)
        val msgs = listOf(ChatMessage.System("s"), ChatMessage.User("q"), call("1"), ChatMessage.ToolResult("1", "read", big), call("2"), ChatMessage.ToolResult("2", "read", big))
        val ran = ArrayList<String>()
        val fm = FitRequest.fit(groq, msgs, emptyList(), between = listOf(FitStep("custom") { ran += "ran"; null }))
        assertTrue(fm.fits && ran == listOf("ran"))
        assertTrue(fm.steps.indexOf("shortened every earlier tool result") < fm.steps.indexOf("shortened the newest tool results"))

        val lean = FitRequest.fit(groq, listOf(ChatMessage.System("lane " + big), ChatMessage.User("q")), emptyList(), between = listOf(FitStep("cut") { listOf(ChatMessage.System("lane")) + it.drop(1) }))
        assertEquals(listOf("cut"), lean.steps)
        assertFalse(FitRequest.fit(groq, listOf(ChatMessage.System("lane " + "z".repeat(60_000)), ChatMessage.User("q")), emptyList()).fits)
    }

    @Test fun toolResultsCompactOldestFirstKeepingNewestAndHistory() {
        fun result(id: String, chars: Int) = ChatMessage.ToolResult(id, "read-cypher", "{\"fields\":[\"t\"],\"rows\":[" + "x".repeat(chars) + "],\"rowCount\":40}")
        val history = ChatMessage.User("y".repeat(9_000))
        val msgs = listOf(ChatMessage.System("s"), history, ChatMessage.User("q"), call("c1"), result("c1", 5_000), call("c2"), result("c2", 3_000), call("c3"), result("c3", 8_000))
        val sent = ToolResults.compact(msgs, start = 3)
        assertSame(history, sent[1])
        assertSame(msgs[6], sent[6])
        assertSame(msgs[8], sent[8])
        assertTrue((sent[4] as ChatMessage.ToolResult).text.length < 500)
        val one = listOf(ChatMessage.System("s"), ChatMessage.User("q"), call("c1"), result("c1", 9_000))
        assertSame(one, ToolResults.compact(one, start = 2))
    }

    @Test fun limitTextAndRateHeadersParsing() {
        val cases = listOf(
            Triple(Provider.GROQ, "on tokens per minute (TPM): Limit 8000, Used 0, Requested 10657", listOf(LearnedLimit(Window.TPM, 8_000))),
            Triple(Provider.GROQ, "on input tokens per minute (ITPM): Limit 7000, Used 4605, Requested 6078", listOf(LearnedLimit(Window.ITPM, 7_000))),
            Triple(Provider.GROQ, "on tokens per day (TPD): Limit 200000, Used 199000, Requested 4000", listOf(LearnedLimit(Window.TPD, 200_000))),
            Triple(Provider.GROQ, "on requests per day (RPD): Limit 1000, Used 1000, Requested 1", listOf(LearnedLimit(Window.RPD, 1_000))),
            Triple(Provider.GEMINI, "Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, limit: 20, model: gemini-3.6-flash (GenerateRequestsPerDayPerProjectPerModel-FreeTier).", listOf(LearnedLimit(Window.RPD, 20))),
            Triple(Provider.GEMINI, "limit: 20", emptyList()),
            Triple(Provider.GEMINI, "on input tokens per minute (ITPM): Limit 7000", emptyList()),
            Triple(Provider.NVIDIA, "Too Many Requests", emptyList()),
        )
        for ((p, body, expected) in cases) assertEquals(expected, LimitText.parse(p, body), "$p/$body")
        assertEquals(listOf(LearnedLimit(Window.RPD, 50)), LimitText.parse(Provider.OPENROUTER, "free-models-per-day", DailyLimit(0, 50)))

        val e = OpenAiCompatClient.failure(Provider.GROQ, "qwen/qwen3.8-27b", 429, "in organization `org_01abc` on input tokens per minute (ITPM): Limit 7000, Used 4605, Requested 6078.")
        assertTrue(e.org != null && "org_" !in e.org!!)

        val h = mapOf(
            "x-ratelimit-limit-requests" to "1000", "x-ratelimit-limit-tokens" to "8000",
            "x-ratelimit-remaining-requests" to "991", "x-ratelimit-remaining-tokens" to "7440",
            "x-ratelimit-reset-requests" to "2m59.56s", "x-ratelimit-reset-tokens" to "7.66s",
        )
        assertEquals(RateHeaders(1000, 8000, 991, 7440, 179_560L, 7_660L), RateHeaders.read { h[it] })
        assertNull(RateHeaders.read { null })
        val reply = OpenAiCompatClient.parseReply(groq, 200, """{"choices":[{"message":{"content":"hi"}}],"usage":{"prompt_tokens":5000,"completion_tokens":40,"total_tokens":5040,"prompt_tokens_details":{"cached_tokens":4096}}}""")
        assertEquals(TokenUse(5000, 40, 5040, cached = 4096), reply.usage)
    }

    @Test fun wrapLeasesChoosesAccountLearnsLimitAndDefaultBudgets(): Unit = runBlocking {
        var t = 12 * 3_600_000L
        val keys = mapOf(Provider.GROQ to listOf(KeyOption("a", "Groq A", "org:1"), KeyOption("b", "Groq B", "org:2")))
        val active = HashMap<Provider, String>()
        val used = ArrayList<String>()
        val orgs = ArrayList<String>()
        val cfg = FreeLlmConfig(
            now = { t }, keys = { keys[it].orEmpty() }, activeKey = { active[it] }, useKey = { p, id -> active[p] = id; used += id },
            groupOf = { p, id -> keys[p].orEmpty().first { it.id == id }.group }, noteOrg = { _, _, org -> orgs += org },
            providers = setOf(Provider.GROQ, Provider.GEMINI),
        )
        val llm = FreeLlm(TestCatalogue.catalogue, cfg, { t })
        val ask = listOf(ChatMessage.System("s"), ChatMessage.User("hello"))
        val chat = llm.wrap(object : ChatClient {
            override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long) =
                ChatReply("ok", emptyList(), TokenUse(7_500, 100, 7_600))
        })
        chat.chat(groq, ask, emptyList())
        chat.chat(groq, ask, emptyList())
        assertEquals(listOf("a", "b"), used)

        val refusing = llm.wrap(object : ChatClient {
            override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply =
                throw OpenAiCompatClient.failure(Provider.GROQ, groq.id, 429, "in organization `org_01abc` on tokens per minute (TPM): Limit 5000, Used 0, Requested 9000.")
        })
        t += 120_000 // both accounts' minute windows are free again
        assertFailsWith<LlmException> { refusing.chat(groq, ask, emptyList()) }
        assertEquals(5_000, llm.ledger.learned(Account(Provider.GROQ, "org:2"), groq).tpm)
        assertTrue(orgs.isNotEmpty() && orgs.none { "org_" in it })
        assertEquals(0, llm.ledger.usage(Account(Provider.GROQ, "org:2"), groq).leased)

        assertEquals(8_000, TokenBudget.limit(ModelRef(Provider.GROQ, "x")))
        assertEquals(32_000, TokenBudget.limit(ModelRef(Provider.OPENROUTER, "x")))
        assertNull(TokenBudget.limit(ModelRef(Provider.GEMINI, "x")))
    }
}
