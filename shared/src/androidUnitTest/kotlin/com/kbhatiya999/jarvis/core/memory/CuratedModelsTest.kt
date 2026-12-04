package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import dev.freellm.DailyLimit
import dev.freellm.Provider

/**
 * Free limits are small, so the models ticked by default are a short curated list of stable models whose provider gives each model its own limit, and a provider whose small limit is shared
 * by all its models is greyed out and has nothing ticked unless the person ticks it.
 */
class CuratedModelsTest {
    private val curated = ModelCatalog.defaults.filter { it.curated }

    @Test fun theDefaultTicksAreTheCuratedModelsOnly() {
        for (c in TaskClass.entries) {
            val suggested = ModelCatalog.suggested(c)
            assertTrue(suggested.isNotEmpty(), "$c has defaults")
            val options = suggested.map { ref -> ModelCatalog.defaults.first { it.ref == ref } }
            assertTrue(options.all { it.curated }, "$c: ${options.filterNot { it.curated }}")
            val role = if (c == TaskClass.LIGHT) Role.LIGHT else Role.HEAVY
            assertTrue(options.all { role in it.roles }, "each is suggested for $c")
        }
        assertEquals(curated.filter { Role.LIGHT in it.roles }.map { it.ref }, ModelCatalog.suggested(TaskClass.LIGHT))
    }

    @Test fun aCuratedModelIsFreeStableAndOnAProviderWithAPerModelLimit() {
        assertTrue(curated.size in 4..10, "short on purpose: ${curated.size}")
        assertTrue(curated.all { it.tier == Tier.FREE && !it.preview && it.provider.perModelLimit && it.roles.isNotEmpty() }, curated.toString())
        assertEquals(setOf(Provider.GEMINI, Provider.GROQ), curated.map { it.provider }.toSet(), "two providers with their own limit per model, so one used-up model leaves the others")
        assertTrue(curated.any { Role.HEAVY in it.roles }, "something capable for deep requests")
    }

    @Test fun nothingOfASharedLimitOrAPreviewIsTickedByDefault() {
        val ticked = (ModelCatalog.suggested(TaskClass.LIGHT) + ModelCatalog.suggested(TaskClass.HEAVY)).toSet()
        assertTrue(ticked.none { it.provider == Provider.OPENROUTER || it.provider == Provider.NVIDIA }, "OpenRouter's and NVIDIA's limits are shared by all their models")
        assertTrue(ticked.none { ref -> ModelCatalog.defaults.first { it.ref == ref }.preview }, "a preview model can change or go")
        assertTrue(ModelCatalog.defaults.any { it.provider == Provider.OPENROUTER && it.tier == Tier.FREE }, "they stay listed, for the person to tick")
    }

    @Test fun onlyAProviderWhoseSmallLimitIsSharedIsGreyedOut() {
        assertEquals(listOf(Provider.GEMINI, Provider.GROQ), Provider.entries.filter { it.perModelLimit })
        val s = Memory(com.kbhatiya999.jarvis.core.Jarvis.setUp(FakePlatform()), FakeGraph(), FakeChat()).settings
        assertTrue(s.providerGreyedOut(Provider.OPENROUTER), "50 requests a day for the whole account")
        assertFalse(s.providerGreyedOut(Provider.GEMINI)); assertFalse(s.providerGreyedOut(Provider.GROQ))
        assertFalse(s.providerGreyedOut(Provider.NVIDIA), "shared, but about 40 a minute: not small")
        s.noteFreeLimit(1_000L, DailyLimit(86_400_000L, 1000))
        assertFalse(s.providerGreyedOut(Provider.OPENROUTER), "with credit the allowance is 1000 a day: no longer small")
    }
}
