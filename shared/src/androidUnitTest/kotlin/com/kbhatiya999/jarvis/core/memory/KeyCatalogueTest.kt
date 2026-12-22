package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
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
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core key-test gating: unlisted models, refused-key early stop, and learned org/limit feeding router gates. */
class KeyCatalogueTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val g120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
    private val g20 = ModelRef(Provider.GROQ, "openai/gpt-oss-20b")
    private val qwen = ModelRef(Provider.GROQ, "qwen/qwen3.8-27b")

    private val provider = object : ChatClient {
        override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply = when (model) {
            g120 -> if (messages.any { it is ChatMessage.ToolResult }) say("OK") else call("ping")
            g20 -> throw OpenAiCompatClient.failure(Provider.GROQ, model.id, 404, "The model `openai/gpt-oss-20b` does not exist or you do not have access to it.")
            qwen -> throw OpenAiCompatClient.failure(Provider.GROQ, model.id, 429, "Rate limit reached for model `qwen/qwen3.8-27b` in organization `org_01test` on input tokens per minute (ITPM): Limit 5000, Used 4500, Requested 800. Please try again in 20s.")
            else -> say("OK")
        }
    }

    private fun memory(): Memory {
        val m = Memory(jarvis, FakeGraph(), provider).also { it.settings.inboxWall = true }
        jarvis.saveApiKey("gemini-test-key")
        for (k in m.settings.keyEntries(Provider.GROQ)) m.settings.removeKey(Provider.GROQ, k.id)
        FreeTiers.of(Provider.GROQ).forEach { m.settings.clearModelStats(it.ref) }
        return m
    }

    @Test fun `20-5-1 unlisted model is marked gone and refused key stops the test`() = runBlocking {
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

        val refused = object : ChatClient {
            var n = 0
            override suspend fun chat(model: ModelRef, messages: List<ChatMessage>, tools: List<ToolDef>, timeoutMs: Long): ChatReply { n++; throw LlmException("bad key", status = 401, keyRejected = true) }
        }
        val r = KeyPing.keyTest(refused, Provider.GROQ, FreeTiers.of(Provider.GROQ).map { it.id }, null, { 1L })
        assertEquals(1, refused.n); assertTrue(r.all { it.kind == PingKind.KEY })
    }

    @Test fun `20-5-1 per-model results reach router gates and store hashed org and limits`() = runBlocking {
        val m = memory()
        val key = m.settings.addKey(Provider.GROQ, "Test", "gsk_test")
        m.testKey(Provider.GROQ, key.id, everyFree = false)
        val results = m.settings.pingResults(Provider.GROQ, key.id).associateBy { it.model }
        assertTrue(FreeTiers.of(Provider.GROQ).all { it.id in results })
        assertTrue(results.getValue(g120.id).ok)
        assertEquals(PingKind.MODEL, results.getValue(g20.id).kind)
        m.settings.clearModelStats(g20)
        assertTrue(m.poolBlocked(g20)!!.contains("key test"))
        assertFalse(m.poolOrder(ModelPool.Role.LIGHT).contains(g20))
        assertTrue(m.poolOrder(ModelPool.Role.MIND).contains(g120))
        val account = Account(Provider.GROQ, m.settings.keyGroup(Provider.GROQ, key.id))
        assertTrue(account.group.startsWith("org:"))
        assertEquals(5_000, m.freeTiers.ledger.limits(account, qwen).itpm)
        m.settings.removeKey(Provider.GROQ, key.id)
    }
}
