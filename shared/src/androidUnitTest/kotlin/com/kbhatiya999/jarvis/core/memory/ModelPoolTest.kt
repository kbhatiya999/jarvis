package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.LiveSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.ModelRef
import dev.freellm.Provider

/** 16/4.1: fixed roles and a free model pool: Gemini first, then Groq, skipping what cannot be used now. */
class ModelPoolTest {
    private val gemini = Provider.GEMINI
    private val groq = Provider.GROQ

    @Test fun theRolesAreFixedFreeAndStrongestFirst() {
        assertEquals("models/" + ModelPool.VOICE.single().id, LiveSession.MODEL, "the voice is the live model the session uses")
        assertEquals(ModelRef(gemini, "gemini-3.8-flash"), ModelPool.MIND.first(), "the mind is Gemini Flash first")
        assertTrue(ModelPool.MIND.indexOfFirst { it.provider == groq } > ModelPool.MIND.indexOfLast { it.provider == gemini }, "then Groq")
        val listed = ModelCatalog.defaults.map { it.ref }.toSet()
        for (role in listOf(ModelPool.Role.MIND, ModelPool.Role.LIGHT)) {
            assertTrue(ModelPool.models(role).all { it in listed }, "every model of $role is in the catalogue")
            assertTrue(ModelPool.models(role).all { it.provider in ModelPool.PROVIDERS }, "free tiers only")
        }
    }

    private fun order(keys: Set<Provider> = setOf(gemini, groq), quota: Set<Provider> = emptySet(), resting: Set<ModelRef> = emptySet(), keyResting: Set<Provider> = emptySet()) =
        ModelPool.order(ModelPool.Role.MIND) { ModelPool.blocked(it, 100, keys, quota, { m -> if (m in resting) 200 else 0 }, { p -> if (p in keyResting) 200 else 0 }) }

    @Test fun whatCannotBeUsedNowIsSkippedAndTheRestIsTheFailover() {
        assertEquals(ModelPool.MIND, order())
        assertEquals(ModelPool.MIND.filter { it.provider == gemini }, order(keys = setOf(gemini)), "no Groq key: Gemini only, then the Gemini app")
        assertEquals(ModelPool.MIND.filter { it.provider == groq }, order(quota = setOf(gemini)), "Gemini's free limit hit: Groq takes over")
        assertEquals(ModelPool.MIND.drop(1), order(resting = setOf(ModelPool.MIND.first())))
        assertEquals(ModelPool.MIND.filter { it.provider == gemini }, order(keyResting = setOf(groq)))
        assertTrue(order(keys = emptySet()).isEmpty(), "nothing usable: the caller hands off")
        val why = ModelPool.slots(ModelPool.Role.MIND) { ModelPool.blocked(it, 100, setOf(gemini), setOf(gemini), { 0 }, { 0 }) }
        assertEquals("Gemini's free limit was hit", why.first().blocked)
        assertEquals("no Groq key", why.last().blocked)
        assertNull(ModelPool.blocked(ModelPool.MIND.first(), 100, setOf(gemini), emptySet(), { 0 }, { 0 }))
        // 20/2.2: OpenRouter and NVIDIA joined the pool's providers (their free models serve light work until graded)
        assertEquals(Provider.entries.toSet(), ModelPool.PROVIDERS)
        assertNull(ModelPool.blocked(ModelRef(Provider.OPENROUTER, "x"), 100, Provider.entries.toSet(), emptySet(), { 0 }, { 0 }))
    }

    @Test fun behindTheWallMemoryUsesThePoolWithTheSettingsItKnows() {
        val jarvis = Jarvis.setUp(FakePlatform())
        val m = Memory(jarvis, FakeGraph(), FakeChat()).also { it.settings.inboxWall = true }
        jarvis.saveApiKey("gemini-test-key")
        m.settings.setKey(groq, "groq-test-key")
        m.settings.geminiQuotaUntil = 0L
        ModelPool.MIND.forEach { m.settings.clearModelStats(it) }
        // Settings live in one store per test run: other tests may have left a key resting.
        for (p in ModelPool.PROVIDERS) m.settings.activeKey(p)?.let { m.settings.wakeKey(p, it.id) }
        // 20/4.1: the router orders by the catalogue's tier, not a fixed list: qwen (Frontier) now comes before gpt-oss-120b (Medium); Gemini's two stay first
        val order = m.poolOrder(ModelPool.Role.MIND)
        assertEquals(ModelPool.MIND.toSet(), order.toSet(), ModelPool.MIND.map { m.poolBlocked(it) }.toString())
        assertEquals(ModelPool.MIND.filter { it.provider == gemini }, order.take(2), "Gemini's Flash models first")
        m.settings.geminiQuotaUntil = Long.MAX_VALUE
        assertEquals(ModelPool.MIND.filter { it.provider == groq }.toSet(), m.poolOrder(ModelPool.Role.MIND).toSet())
        m.settings.geminiQuotaUntil = 0L
        m.settings.setKey(groq, "")
    }
}
