package dev.freellm

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 25/3.4 and 25/5.1: the chat wrapper: every call is leased, counted and learned from, the key is chosen and made the one in use, and where it went is said. A fake provider; no network. */
class FreeLlmTest {
    private var t = 12 * 3_600_000L
    private val g120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private val keys = mapOf(Provider.GROQ to listOf(KeyOption("a", "Groq A", "org:1"), KeyOption("b", "Groq B", "org:2")), Provider.GEMINI to listOf(KeyOption("g", "Gemini", "key:g")))
    private var active = HashMap<Provider, String>()
    private val used = ArrayList<String>()
    private val orgs = ArrayList<Triple<Provider, String, String>>()
    private val world = FreeLlmConfig(
        now = { t }, keys = { keys[it].orEmpty() }, activeKey = { active[it] }, useKey = { p, id -> active[p] = id; used += id },
        groupOf = { p, id -> keys[p].orEmpty().first { it.id == id }.group }, noteOrg = { p, id, org -> orgs += Triple(p, id, org) },
        providers = setOf(Provider.GROQ, Provider.GEMINI),
    )
    private val llm = FreeLlm(TestCatalogue.catalogue, world, { t })
    private val ask = listOf(ChatMessage.System("s"), ChatMessage.User("hello"))

    private class Fake(val onCall: suspend (ModelRef) -> ChatReply) : ChatClient {
        override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long) = onCall(model)
    }

    private fun reply(prompt: Int = 1_000, completion: Int = 50) = ChatReply("ok", emptyList(), TokenUse(prompt, completion, prompt + completion))

    @Test fun `25-3-4 a call holds its room while it is out and is counted when it returns`() = runBlocking {
        var during: Room? = null
        val log = ArrayList<String>()
        val chat = llm.wrap(Fake { m ->
            during = llm.ledger.room(llm.activeAccount(m.provider), m, 0)
            reply(2_000, 100)
        }, log = { log += it })
        val before = llm.ledger.room(Account(Provider.GROQ, "org:1"), g120, 0)
        chat.chat(g120, ask, emptyList())
        assertTrue(during!!.headroom < before.headroom, "while it is out its estimate is held against the windows")
        val usage = llm.ledger.usage(Account(Provider.GROQ, "org:1"), g120)
        assertEquals(1, usage.minuteRequests); assertEquals(2_100, usage.minuteTokens); assertEquals(0, usage.leased, "the lease was given back")
        assertTrue(log.single().startsWith("call: Groq key \"Groq A\" · openai/gpt-oss-120b"), log.toString())
        assertEquals(log.single().removePrefix("call: "), llm.routeLine(g120), "the line is kept for the call log")
    }

    @Test fun `25-3-4 the account with the most room is chosen and made the key in use`() = runBlocking {
        val chat = llm.wrap(Fake { reply(7_500, 100) })
        chat.chat(g120, ask, emptyList()) // key a's minute is nearly full now
        assertEquals(listOf("a"), used)
        chat.chat(g120, ask, emptyList())
        assertEquals(listOf("a", "b"), used, "the second call goes to the other account, which has the room")
        assertEquals("b", active[Provider.GROQ])
    }

    @Test fun `25-3-4 a refusal teaches the limit and the organisation and moves the model on`() = runBlocking {
        val body = "Rate limit reached for model `openai/gpt-oss-120b` in organization `org_01abc` on tokens per minute (TPM): Limit 5000, Used 0, Requested 9000. Please try again in 12s."
        val chat = llm.wrap(Fake { throw OpenAiCompatClient.failure(Provider.GROQ, "openai/gpt-oss-120b", 429, body) })
        val e = assertFailsWith<LlmException> { chat.chat(g120, ask, emptyList()) }
        assertTrue(e.quota)
        assertEquals(5_000, llm.ledger.learned(Account(Provider.GROQ, "org:1"), g120).tpm, "a limit that is tighter than the catalogue's 8,000 is learned")
        assertEquals(1, orgs.size); assertNotNull(orgs.single().third); assertTrue("org_" !in orgs.single().third)
        assertEquals(0, llm.ledger.usage(Account(Provider.GROQ, "org:1"), g120).leased, "the lease is given back on a refusal too")
        assertNull(llm.router.rank(Duty.HEAVY).candidates.firstOrNull { it.ref == g120 && it.sticky }, "a failed model does not stay put")
    }

    @Test fun `25-3-4 the token limit is the room left in the allowance, or the provider's default, or none`() {
        assertEquals(8_000, llm.tokenLimit(g120) ?: 0, "an unused Groq minute: the whole 8,000 tokens (minus nothing yet used)")
        assertEquals(8_000, llm.tokenLimit(ModelRef(Provider.GROQ, "not/listed")), "a model the catalogue lacks gets the provider's default budget")
        assertNull(llm.tokenLimit(ModelRef(Provider.GEMINI, "gemini-3.8-flash")), "Gemini's limits are far above any request")
    }
}
