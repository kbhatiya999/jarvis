package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.conversation
import dev.freellm.DailyLimit
import dev.freellm.LlmException
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.PingKind
import dev.freellm.Provider
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core API key migration, secret isolation, URL validation, rotation, and limit fallback (wall ON). */
class AccountsTest {
    private class Harness(val platform: FakePlatform = FakePlatform(), var appKey: String? = null) {
        fun settings() = MemorySettings(platform, { appKey }) { appKey = it }
        val store get() = platform.store("jarvis_memory")
    }

    @Test fun legacyAccountsMigrateToNamedKeysWithoutDataLoss() {
        val h = Harness(appKey = "AIza-work")
        h.store.set("accounts_GEMINI", """[{"id":"a1","label":"My Google account","number":2},{"id":"a2","label":"Work","number":1},{"id":"a5","label":"No key","number":3}]""")
        h.store.set("active_GEMINI", "a2")
        h.platform.secrets.set("acct_key_GEMINI_a1", "AIza-old"); h.platform.secrets.set("acct_key_GEMINI_a2", "AIza-work")
        h.store.set("accounts_GROQ", """[{"id":"a3","label":"Personal"},{"id":"a4","label":"Work"}]""")
        h.store.set("active_GROQ", "a4")
        h.platform.secrets.set("acct_key_GROQ_a3", "gsk-personal"); h.platform.secrets.set("acct_key_GROQ_a4", "gsk-work")
        h.platform.secrets.set("openrouter_key", "or-old")
        h.store.set("acct_seq", "5")
        val s = h.settings()

        assertEquals(listOf("Gemini key", "Work"), s.keyEntries(Provider.GEMINI).map { it.label })
        assertTrue(s.keyEntries(Provider.GEMINI).all { it.page.isDefault })
        assertEquals("AIza-work", s.key(Provider.GEMINI)); assertEquals("Work", s.activeKey(Provider.GEMINI)!!.label)
        assertEquals("AIza-old", s.keyValue(Provider.GEMINI, "a1"))
        assertEquals(listOf("Personal", "Work"), s.keyEntries(Provider.GROQ).map { it.label }); assertEquals("gsk-work", s.key(Provider.GROQ))
        assertEquals(listOf("Key 1"), s.keyEntries(Provider.OPENROUTER).map { it.label }); assertEquals("or-old", s.key(Provider.OPENROUTER))
        assertNull(h.platform.secrets.get("openrouter_key"))
        assertNull(h.store.get("accounts_GROQ"))
        assertEquals(setOf(Provider.GEMINI, Provider.GROQ, Provider.OPENROUTER), s.keys)
    }

    @Test fun keyPageRejectsNonHttpUrlsAndDropsInvalidEmails() {
        val s = Harness().settings()
        s.addGoogleEmail("me@x.io"); s.addGoogleEmail("work@x.io")
        val own = s.addKey(Provider.GEMINI, "Own", "AIza-2", PageTweak(email = "work@x.io"))
        s.setPageTweak(Provider.GEMINI, own.id, PageTweak(email = "not-an-email"))
        assertEquals("me@x.io", s.keyEmail(Provider.GEMINI, own.id))
        s.setPageTweak(Provider.GEMINI, own.id, PageTweak(email = "work@x.io", url = "javascript:alert(1)"))
        assertEquals(GeminiLinks.studioKeys("work@x.io"), s.keyPage(Provider.GEMINI, own.id))
        s.setPageTweak(Provider.GEMINI, own.id, PageTweak(url = "https://example.com/my-keys"))
        assertEquals("https://example.com/my-keys", s.keyPage(Provider.GEMINI, own.id))
    }

    @Test fun rotatingKeysSkipsRestingOnesAndLiftsOldAccountHolds() {
        val s = Harness().settings()
        val a = s.addKey(Provider.GROQ, "A", "gsk-a")
        val b = s.addKey(Provider.GROQ, "B", "gsk-b", activate = false)
        val c = s.addKey(Provider.GROQ, "C", "gsk-c", activate = false)
        s.useKey(Provider.GROQ, a.id)
        val now = 1_000_000L
        s.restKey(Provider.GROQ, a.id, now + 60_000)
        assertEquals(b.id, s.rotateKey(Provider.GROQ, now)!!.id)
        s.restKey(Provider.GROQ, b.id, now + 120_000)
        assertEquals(c.id, s.rotateKey(Provider.GROQ, now)!!.id)
        s.restKey(Provider.GROQ, c.id, now + 180_000)
        assertNull(s.rotateKey(Provider.GROQ, now))
        assertEquals(a.id, s.rotateKey(Provider.GROQ, now + 61_000)!!.id)

        val o = Harness().settings()
        val oa = o.addKey(Provider.OPENROUTER, "A", "sk-or-v1-a"); o.addKey(Provider.OPENROUTER, "B", "sk-or-v1-b", activate = false)
        val m = ModelRef(Provider.OPENROUTER, "nvidia/nemotron-3-ultra-550b-a55b:free")
        o.noteModelOutcome(m, ModelOutcome(1_000L, false, PingKind.QUOTA, 100))
        o.noteFreeLimit(1_000L, DailyLimit(86_400_000L, 50))
        o.useKey(Provider.OPENROUTER, oa.id)
        assertEquals("sk-or-v1-b", o.rotateKey(Provider.OPENROUTER, 2_000L)?.let { o.key(Provider.OPENROUTER) })
        assertEquals(0L, o.modelStats(m).restUntil)
        assertEquals(0L, o.freeHeldUntil(2_000L))
    }

    @Test fun noKeyIsEverInTheKeyObjectsOrThePlainStore() {
        val h = Harness()
        val s = h.settings()
        s.addKey(Provider.GROQ, "Personal", "gsk-secret-123")
        assertTrue(s.keyEntries(Provider.GROQ).none { it.toString().contains("gsk-secret-123") })
        val plain = listOf("keys_GROQ", "activekey_GROQ", "health_GROQ_a1").mapNotNull { h.store.get(it) }.joinToString()
        assertFalse("gsk-secret-123" in plain)
    }

    @Test fun aRequestThatHitsALimitIsAnsweredByTheNextAccountsKey() = runBlocking {
        val jarvis = Jarvis.fresh(FakePlatform())
        val chat = FakeChat(LlmException("Gemini: quota", status = 429, quota = true), say("Nothing today."))
        val memory = Memory(jarvis, FakeGraph(), chat).also { it.settings.inboxWall = true }
        memory.settings.offloadFirst = false; memory.settings.clearWaiting()
        val s = memory.settings
        s.connectionMode = ConnectionMode.PASSWORD; s.neo4jUrl = "neo4j+s://x.databases.neo4j.io"; s.neo4jPassword = "pw"; s.graphReady = true
        s.setKey(Provider.GEMINI, "AIza-1")
        s.addKey(Provider.GEMINI, "Other", "AIza-2", activate = false)
        val first = s.activeKey(Provider.GEMINI)!!
        val answer = memory.ask("jarvis today", Source.TEXT)
        assertTrue(answer is Answer.Replied, "answer=$answer models=${chat.models}")
        assertEquals("Other", s.activeKey(Provider.GEMINI)!!.label)
        assertEquals("AIza-2", s.key(Provider.GEMINI))
        assertTrue(s.keyRestUntil(Provider.GEMINI, first.id) > 0)
        assertEquals(2, chat.models.size); assertEquals(chat.models[0], chat.models[1])
        assertTrue(jarvis.conversation.messages.value.any { "out of limit for now; using \"Other\"" in it.text })
    }
}
