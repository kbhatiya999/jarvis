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
import dev.freellm.Provider
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Core key-group isolation and shared org ledger (wall ON). */
class KeyGroupsTest {
    private val g120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")

    private fun memory(): Pair<Memory, FakePlatform> {
        val platform = FakePlatform()
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, FakeGraph(), FakeChat()).also { it.settings.inboxWall = true }
        jarvis.saveApiKey("gemini-test-key")
        for (k in m.settings.keyEntries(Provider.GROQ)) m.settings.removeKey(Provider.GROQ, k.id)
        return m to platform
    }

    private fun refusal(org: String) = OpenAiCompatClient.failure(
        Provider.GROQ, g120.id, 429, "Rate limit reached for model `${g120.id}` in organization `$org` on tokens per minute (TPM): Limit 8000, Used 7500, Requested 900. Please try again in 6s.",
    )

    private val hi = listOf(ChatMessage.User("hi"))

    private suspend fun on(m: Memory, clock: FakePlatform, id: String, chat: ChatClient): ChatReply? {
        for (k in m.settings.keyEntries(Provider.GROQ)) if (k.id == id) m.settings.wakeKey(Provider.GROQ, k.id) else m.settings.restKey(Provider.GROQ, k.id, clock.now + 600_000)
        return try { m.freeTiers.wrap(chat).chat(g120, hi, emptyList(), 1_000L) } catch (_: LlmException) { null }
    }

    @Test fun `20-3-4 keys alone are separate until a refusal hashes their organisation`() = runBlocking {
        val (m, clock) = memory()
        val one = m.settings.addKey(Provider.GROQ, "One", "gsk_one", activate = false)
        val two = m.settings.addKey(Provider.GROQ, "Two", "gsk_two", activate = false)
        assertNotEquals(m.settings.keyGroup(Provider.GROQ, one.id), m.settings.keyGroup(Provider.GROQ, two.id))
        on(m, clock, one.id, FakeChat(refusal("org_01same")))
        on(m, clock, two.id, FakeChat(refusal("org_01same")))
        val g1 = m.settings.keyGroup(Provider.GROQ, one.id)
        assertEquals(g1, m.settings.keyGroup(Provider.GROQ, two.id))
        assertTrue(g1.startsWith("org:") && !g1.contains("org_01same"))
    }

    @Test fun `20-3-4 keys of one organisation share a ledger and another does not`() = runBlocking {
        val (m, clock) = memory()
        val a = m.settings.addKey(Provider.GROQ, "A", "gsk_a", activate = false)
        val b = m.settings.addKey(Provider.GROQ, "B", "gsk_b", activate = false)
        val c = m.settings.addKey(Provider.GROQ, "C", "gsk_c", activate = false)
        on(m, clock, a.id, FakeChat(refusal("org_01x")))
        on(m, clock, b.id, FakeChat(refusal("org_01x")))
        on(m, clock, c.id, FakeChat(refusal("org_01y")))
        val ga = m.settings.keyGroup(Provider.GROQ, a.id)
        assertEquals(ga, m.settings.keyGroup(Provider.GROQ, b.id))
        assertNotEquals(ga, m.settings.keyGroup(Provider.GROQ, c.id))
        val before = m.freeTiers.ledger.usage(Account(Provider.GROQ, ga), g120).minuteRequests
        on(m, clock, b.id, FakeChat(say("ok")))
        assertEquals(before + 1, m.freeTiers.ledger.usage(Account(Provider.GROQ, ga), g120).minuteRequests)
        assertEquals(0, m.freeTiers.ledger.usage(Account(Provider.GROQ, m.settings.keyGroup(Provider.GROQ, c.id)), g120).minuteRequests)
    }

    @Test fun `20-3-4 rotating keys skips keys sharing the exhausted account`() {
        val (m, clock) = memory()
        val a = m.settings.addKey(Provider.GROQ, "A", "gsk_a", activate = false)
        val b = m.settings.addKey(Provider.GROQ, "B", "gsk_b", activate = false)
        val c = m.settings.addKey(Provider.GROQ, "C", "gsk_c", activate = false)
        m.settings.setKeySameAs(Provider.GROQ, b.id, a.id)
        m.settings.useKey(Provider.GROQ, a.id)
        assertEquals(c.id, m.settings.rotateKey(Provider.GROQ)!!.id)
        m.settings.useKey(Provider.GROQ, a.id)
        m.settings.restKey(Provider.GROQ, c.id, clock.now + 60_000)
        assertEquals(null, m.settings.rotateKey(Provider.GROQ))
        assertFalse(m.settings.activeKey(Provider.GROQ)!!.id == c.id)
    }
}
