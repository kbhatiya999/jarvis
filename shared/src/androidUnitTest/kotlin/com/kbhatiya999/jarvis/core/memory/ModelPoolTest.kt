package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import dev.freellm.ModelRef
import dev.freellm.Provider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core ModelPool blocking and failover ordering (wall ON). */
class ModelPoolTest {
    private val gemini = Provider.GEMINI
    private val groq = Provider.GROQ

    private fun order(keys: Set<Provider> = setOf(gemini, groq), quota: Set<Provider> = emptySet(), resting: Set<ModelRef> = emptySet(), keyResting: Set<Provider> = emptySet()) =
        ModelPool.order(ModelPool.Role.MIND) { ModelPool.blocked(it, 100, keys, quota, { m -> if (m in resting) 200 else 0 }, { p -> if (p in keyResting) 200 else 0 }) }

    @Test fun whatCannotBeUsedNowIsSkippedAndTheRestIsTheFailover() {
        assertEquals(ModelPool.MIND, order())
        assertEquals(ModelPool.MIND.filter { it.provider == gemini }, order(keys = setOf(gemini)))
        assertEquals(ModelPool.MIND.filter { it.provider == groq }, order(quota = setOf(gemini)))
        assertEquals(ModelPool.MIND.drop(1), order(resting = setOf(ModelPool.MIND.first())))
        assertEquals(ModelPool.MIND.filter { it.provider == gemini }, order(keyResting = setOf(groq)))
        assertTrue(order(keys = emptySet()).isEmpty())
        assertNull(ModelPool.blocked(ModelPool.MIND.first(), 100, setOf(gemini), emptySet(), { 0 }, { 0 }))
    }

    @Test fun behindTheWallMemoryUsesThePoolWithTheSettingsItKnows() {
        val jarvis = Jarvis.fresh(FakePlatform())
        val m = Memory(jarvis, FakeGraph(), FakeChat()).also { it.settings.inboxWall = true }
        jarvis.saveApiKey("gemini-test-key")
        m.settings.setKey(groq, "groq-test-key")
        m.settings.geminiQuotaUntil = 0L
        ModelPool.MIND.forEach { m.settings.clearModelStats(it) }
        for (p in ModelPool.PROVIDERS) m.settings.activeKey(p)?.let { m.settings.wakeKey(p, it.id) }
        val order = m.poolOrder(ModelPool.Role.MIND)
        assertEquals(ModelPool.MIND.toSet(), order.toSet())
        assertEquals(ModelPool.MIND.filter { it.provider == gemini }, order.take(2))
        m.settings.geminiQuotaUntil = Long.MAX_VALUE
        assertEquals(ModelPool.MIND.filter { it.provider == groq }.toSet(), m.poolOrder(ModelPool.Role.MIND).toSet())
    }
}
