package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import dev.freellm.Account
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.ChatReply
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.OpenAiCompatClient
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.ToolDef

/** 20/5.1: the key test checks every catalogue model of the provider on the key under test, and what the account cannot call reaches the router's gates. No real call: fakes. */
class KeyCatalogueTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val g120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private val g20 = ModelRef(Provider.GROQ, "openai/gpt-oss-20b")
    private val qwen = ModelRef(Provider.GROQ, "qwen/qwen3.8-27b")

    /** What each Groq model does when pinged: 120b answers (a tool call, then the word), 20b is gone, qwen is refused for its input tokens. */
    private val provider = object : ChatClient {
        val asked = ArrayList<ModelRef>()
        override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply {
            asked += model
            return when (model) {
                g120 -> if (messages.any { it is ChatMessage.ToolResult }) say("OK") else call("ping")
                g20 -> throw OpenAiCompatClient.failure(Provider.GROQ, model.id, 404, "The model `openai/gpt-oss-20b` does not exist or you do not have access to it.")
                qwen -> throw OpenAiCompatClient.failure(Provider.GROQ, model.id, 429, "Rate limit reached for model `qwen/qwen3.8-27b` in organization `org_01test` on input tokens per minute (ITPM): Limit 5000, Used 4500, Requested 800. Please try again in 20s.")
                else -> say("OK")
            }
        }
    }

    private fun memory(): Memory {
        val m = Memory(jarvis, FakeGraph(), provider).also { it.settings.inboxWall = true }
        jarvis.saveApiKey("gemini-test-key")
        for (k in m.settings.keyEntries(Provider.GROQ)) m.settings.removeKey(Provider.GROQ, k.id)
        for (p in listOf(Provider.GROQ)) FreeTiers.of(p).forEach { m.settings.clearModelStats(it.ref) }
        return m
    }

    @Test fun `20-5-1 the test covers every catalogue model of the provider`() {
        val m = memory()
        for (p in Provider.entries) {
            val ids = m.modelsToTest(p)
            assertTrue(FreeTiers.of(p).all { it.id in ids }, "$p: ${FreeTiers.of(p).map { it.id }.filter { it !in ids }} are not tested")
        }
        assertEquals(m.modelsToTest(Provider.GROQ).size, m.modelsToTest(Provider.GROQ).toSet().size)
    }

    @Test fun `20-5-1 a model the provider does not list is gone for the account and says so`() = runBlocking {
        val list = setOf("openai/gpt-oss-120b")
        val chat = object : ChatClient {
            override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply =
                if (model == g120) (if (messages.any { it is ChatMessage.ToolResult }) say("OK") else call("ping")) else ChatReply(null, emptyList())
        }
        val results = KeyPing.keyTest(chat, Provider.GROQ, FreeTiers.of(Provider.GROQ).map { it.id }, list, { 1L })
        assertTrue(results.first { it.model == g120.id }.ok)
        val gone = results.first { it.model == g20.id }
        assertEquals(PingKind.MODEL, gone.kind); assertTrue(KeyPing.NOT_LISTED in gone.note)
        assertFalse(results.first { it.model == qwen.id }.ok)
        // a listed model that fails stays what it was
        val listed = KeyPing.keyTest(chat, Provider.GROQ, listOf(g20.id), setOf(g20.id), { 1L })
        assertEquals(PingKind.OTHER, listed.single().kind)
        // a refused key stops the test
        val refused = object : ChatClient {
            var n = 0
            override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply { n++; throw LlmException("bad key", status = 401, keyRejected = true) }
        }
        val r = KeyPing.keyTest(refused, Provider.GROQ, FreeTiers.of(Provider.GROQ).map { it.id }, null, { 1L })
        assertEquals(1, refused.n); assertTrue(r.all { it.kind == PingKind.KEY })
    }

    @Test fun `20-5-1 the result per model reaches the router's gates and the limits and organisation it saw are kept`() = runBlocking {
        val m = memory()
        val key = m.settings.addKey(Provider.GROQ, "Test", "gsk_test")
        m.testKey(Provider.GROQ, key.id, everyFree = false)
        val results = m.settings.pingResults(Provider.GROQ, key.id).associateBy { it.model }
        assertTrue(FreeTiers.of(Provider.GROQ).all { it.id in results }, "every catalogue model of Groq was tested on the key: ${results.keys}")
        assertTrue(results.getValue(g120.id).ok)
        assertEquals(PingKind.MODEL, results.getValue(g20.id).kind)
        // the router: gpt-oss-20b cannot be called by this account; the reason is the key test's
        assertTrue(m.poolBlocked(g20)!!.contains("resting"), "the test's failure also rested the model: ${m.poolBlocked(g20)}")
        m.settings.clearModelStats(g20) // the rest is over; what the key test said about the account stays
        assertTrue(m.poolBlocked(g20)!!.contains("key test"), m.poolBlocked(g20).toString())
        assertFalse(m.poolOrder(ModelPool.Role.LIGHT).contains(g20))
        assertTrue(m.poolOrder(ModelPool.Role.MIND).contains(g120), "what the account can call stays")
        // what qwen's refusal said: its limit (tighter only) and the organisation (a hash)
        val account = Account(Provider.GROQ, m.settings.keyGroup(Provider.GROQ, key.id))
        assertTrue(account.group.startsWith("org:"), account.group)
        assertEquals(5_000, m.freeTiers.ledger.limits(account, qwen).itpm)
        m.settings.removeKey(Provider.GROQ, key.id)
    }
}
