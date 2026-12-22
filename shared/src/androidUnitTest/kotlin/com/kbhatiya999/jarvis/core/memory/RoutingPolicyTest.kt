package com.kbhatiya999.jarvis.core.memory

import dev.freellm.ModelRef
import dev.freellm.Provider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 119/1.1 Pure filter-shaped provider and model routing policy tests (D1d / D1e). */
class RoutingPolicyTest {
    @Test fun providers_behindFixedWall_includesAllPoolProvidersWithKeysRegardlessOfPowerful() {
        val keys = setOf(Provider.GEMINI, Provider.GROQ, Provider.OPENROUTER, Provider.NVIDIA)
        val decision = RoutingPolicy.providers(RoutingSnapshot(keys = keys, geminiQuotaHit = false, powerful = false))
        assertEquals(ModelPool.PROVIDERS.intersect(keys), decision.allowed)
        assertTrue(decision.reasonFor(Provider.GROQ) == null)
        assertTrue(decision.reasonFor(Provider.OPENROUTER) == null)
        assertTrue(decision.reasonFor(Provider.NVIDIA) == null)
    }

    @Test fun providers_removesOutsidePoolBeforeKeyCheck() {
        val decision = RoutingPolicy.providers(
            RoutingSnapshot(keys = setOf(Provider.GEMINI, Provider.GROQ), geminiQuotaHit = false, powerful = true, poolProviders = setOf(Provider.GEMINI)),
            candidates = listOf(Provider.GEMINI, Provider.GROQ),
        )
        assertEquals(setOf(Provider.GEMINI), decision.allowed)
        assertEquals("not a free-tier provider of the pool", decision.reasonFor(Provider.GROQ))
    }

    @Test fun providers_removesGeminiWhenQuotaHit() {
        val decision = RoutingPolicy.providers(
            RoutingSnapshot(keys = setOf(Provider.GEMINI, Provider.GROQ), geminiQuotaHit = true, powerful = false),
            candidates = listOf(Provider.GEMINI, Provider.GROQ),
        )
        assertEquals(setOf(Provider.GROQ), decision.allowed)
        assertEquals("Gemini's free limit was hit", decision.reasonFor(Provider.GEMINI))
    }

}
