package dev.freellm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 25/5.1: providers as data (moved from the app's FreeTiersTest, 20/2.2 and 20/3.1). */
class ProviderSpecsTest {
    @Test fun `25-3-2 each provider is data that agrees with the Provider enum`() {
        assertEquals(Provider.entries.toSet(), ProviderSpecs.all.map { it.provider }.toSet())
        for (spec in ProviderSpecs.all) {
            assertEquals(spec.provider.baseUrl, spec.baseUrl)
            assertEquals(if (spec.provider.perModelLimit) Counting.PER_MODEL else Counting.PER_ACCOUNT, spec.counting, "${spec.provider} counts as the enum says")
        }
        assertTrue(ProviderSpecs.of(Provider.GROQ).rateHeaders && ProviderSpecs.of(Provider.GROQ).cachedFree && ProviderSpecs.of(Provider.GROQ).orgInErrors)
        assertFalse(ProviderSpecs.of(Provider.GEMINI).rateHeaders)
        assertEquals(DayBoundary.PACIFIC, ProviderSpecs.of(Provider.GEMINI).day)
    }

}
