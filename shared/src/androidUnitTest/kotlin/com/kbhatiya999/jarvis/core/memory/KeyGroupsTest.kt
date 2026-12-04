package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import dev.freellm.Account
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.ChatReply
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.OpenAiCompatClient
import dev.freellm.Provider

/** 20/3.4: keys grouped by account. Keys of one group share one allowance; Groq's refusals name the organisation, as a hash. */
class KeyGroupsTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val clock get() = jarvis.platform as FakePlatform
    private val g120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")

    private fun memory(vararg script: Any): Memory {
        val m = Memory(jarvis, FakeGraph(), FakeChat(*script)).also { it.settings.inboxWall = false }
        jarvis.saveApiKey("gemini-test-key")
        for (k in m.settings.keyEntries(Provider.GROQ)) m.settings.removeKey(Provider.GROQ, k.id)
        return m
    }

    private fun refusal(org: String) = OpenAiCompatClient.failure(
        Provider.GROQ, g120.id, 429, "Rate limit reached for model `${g120.id}` in organization `$org` on tokens per minute (TPM): Limit 8000, Used 7500, Requested 900. Please try again in 6s.",
    )

    private val hi = listOf(ChatMessage.User("hi"))

    /** A refused call on exactly key [id]: the router chooses among keys that are not resting, so the others rest for the moment. */
    private suspend fun on(m: Memory, id: String, chat: ChatClient): ChatReply? {
        for (k in m.settings.keyEntries(Provider.GROQ)) if (k.id == id) m.settings.wakeKey(Provider.GROQ, k.id) else m.settings.restKey(Provider.GROQ, k.id, clock.now + 600_000)
        return ask(m, chat)
    }

    private suspend fun ask(m: Memory, chat: ChatClient) = try { m.freeTiers.wrap(chat).chat(g120, hi, emptyList(), 1_000L) } catch (e: LlmException) { null }

    @Test fun `20-3-4 keys alone are separate until a refusal names their organisation`() = runBlocking {
        val m = memory()
        val one = m.settings.addKey(Provider.GROQ, "One", "gsk_one", activate = false)
        val two = m.settings.addKey(Provider.GROQ, "Two", "gsk_two", activate = false)
        assertNotEquals(m.settings.keyGroup(Provider.GROQ, one.id), m.settings.keyGroup(Provider.GROQ, two.id), "unknown keys count as separate")
        // two refusals that name one organisation: one group
        on(m, one.id, FakeChat(refusal("org_01same")))
        on(m, two.id, FakeChat(refusal("org_01same")))
        val g1 = m.settings.keyGroup(Provider.GROQ, one.id)
        assertEquals(g1, m.settings.keyGroup(Provider.GROQ, two.id), "same organisation: one group")
        assertTrue(g1.startsWith("org:") && !g1.contains("org_01same"), "the id is stored as a hash only: $g1")
    }

    @Test fun `20-3-4 keys of one organisation share a ledger and another organisation does not`() = runBlocking {
        val m = memory()
        val a = m.settings.addKey(Provider.GROQ, "A", "gsk_a", activate = false)
        val b = m.settings.addKey(Provider.GROQ, "B", "gsk_b", activate = false)
        val c = m.settings.addKey(Provider.GROQ, "C", "gsk_c", activate = false)
        on(m, a.id, FakeChat(refusal("org_01x")))
        on(m, b.id, FakeChat(refusal("org_01x")))
        on(m, c.id, FakeChat(refusal("org_01y")))
        val ga = m.settings.keyGroup(Provider.GROQ, a.id)
        assertEquals(ga, m.settings.keyGroup(Provider.GROQ, b.id))
        assertNotEquals(ga, m.settings.keyGroup(Provider.GROQ, c.id), "two that name different organisations do not share")
        // a call on key B counts in the allowance A shares, not in C's
        val before = m.freeTiers.ledger.usage(Account(Provider.GROQ, ga), g120).minuteRequests
        on(m, b.id, FakeChat(say("ok")))
        assertEquals(before + 1, m.freeTiers.ledger.usage(Account(Provider.GROQ, ga), g120).minuteRequests, "the call is in the shared allowance")
        assertEquals(0, m.freeTiers.ledger.usage(Account(Provider.GROQ, m.settings.keyGroup(Provider.GROQ, c.id)), g120).minuteRequests, "and not in another organisation's")
    }

    @Test fun `20-3-4 the owner can say two keys are one account`() {
        val m = memory()
        val a = m.settings.addKey(Provider.GEMINI, "Project A", "gem_a", activate = false)
        val b = m.settings.addKey(Provider.GEMINI, "Project A again", "gem_b", activate = false)
        assertNotEquals(m.settings.keyGroup(Provider.GEMINI, a.id), m.settings.keyGroup(Provider.GEMINI, b.id))
        m.settings.setKeySameAs(Provider.GEMINI, b.id, a.id)
        assertEquals(m.settings.keyGroup(Provider.GEMINI, a.id), m.settings.keyGroup(Provider.GEMINI, b.id))
        assertEquals(a.id, m.settings.keySameAs(Provider.GEMINI, b.id))
        m.settings.setKeySameAs(Provider.GEMINI, b.id, null)
        assertNotEquals(m.settings.keyGroup(Provider.GEMINI, a.id), m.settings.keyGroup(Provider.GEMINI, b.id))
        m.settings.setKeySameAs(Provider.GEMINI, b.id, b.id)
        assertEquals(null, m.settings.keySameAs(Provider.GEMINI, b.id), "a key is not the same as itself")
        // removing the key it pointed to ends it; a new secret starts afresh
        m.settings.setKeySameAs(Provider.GEMINI, b.id, a.id)
        m.settings.removeKey(Provider.GEMINI, a.id)
        assertEquals("key:${b.id}", m.settings.keyGroup(Provider.GEMINI, b.id))
        m.settings.removeKey(Provider.GEMINI, b.id)
        m.settings.setKey(Provider.GEMINI, "gemini-test-key") // leave the shared settings with a Gemini key, as the other tests expect
    }

    @Test fun `20-3-4 rotating keys skips a key of the account that ran out and a limit rests the whole group`() {
        val m = memory()
        val a = m.settings.addKey(Provider.GROQ, "A", "gsk_a", activate = false)
        val b = m.settings.addKey(Provider.GROQ, "B", "gsk_b", activate = false)
        val c = m.settings.addKey(Provider.GROQ, "C", "gsk_c", activate = false)
        m.settings.setKeySameAs(Provider.GROQ, b.id, a.id)
        m.settings.useKey(Provider.GROQ, a.id)
        assertEquals(c.id, m.settings.rotateKey(Provider.GROQ)!!.id, "B shares A's allowance, so C is the way out")
        // only same-account keys left: nothing to rotate to
        m.settings.useKey(Provider.GROQ, a.id)
        m.settings.restKey(Provider.GROQ, c.id, clock.now + 60_000)
        assertEquals(null, m.settings.rotateKey(Provider.GROQ))
        assertFalse(m.settings.activeKey(Provider.GROQ)!!.id == c.id)
    }
}
