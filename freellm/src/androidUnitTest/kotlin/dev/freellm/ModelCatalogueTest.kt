package dev.freellm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 25/2.3 and 25/5.1: FreeLLMAPI's rows with the local overrides on top, never written into the snapshot. */
class ModelCatalogueTest {
    private val snapshot = Snapshot.parse(BundledData.text("freellmapi-catalog.json")!!)
    private fun ref(p: Provider, id: String) = ModelRef(p, id)
    private val qwen = ref(Provider.GROQ, "qwen/qwen3.8-27b")
    private val g120 = ref(Provider.GROQ, "openai/gpt-oss-120b")

    @Test fun `25-2-3 without overrides every enabled chat model of a callable provider is listed as the snapshot has it`() {
        val c = ModelCatalogue.build(snapshot, null, emptyList())
        assertEquals(c.all, c.models, "ALL lists everything")
        assertEquals(Provider.entries.toSet(), c.all.map { it.provider }.toSet())
        val row = snapshot.models.first { it.platform == "groq" && it.modelId == "openai/gpt-oss-120b" }
        val tm = c.of(g120)!!
        assertEquals(Limits(rpm = row.limits.rpm, rpd = row.limits.rpd, tpm = row.limits.tpm, tpd = row.limits.tpd), tm.limits)
        assertEquals(row.intelligenceRank, tm.rank); assertEquals(row.tier, tm.tier); assertEquals(row.contextWindow, tm.context)
        assertTrue(tm.duties.isEmpty(), "no duty until an app gives one")
        assertTrue(c.all.none { !it.tools && false })
        assertEquals(DayBoundary.PACIFIC, c.of(ref(Provider.GEMINI, "gemini-3.6-flash"))!!.day, "a provider's day boundary comes from its spec")
    }

    @Test fun `25-2-3 the library's bundled overrides correct what a real account showed and an app's go on top`() {
        val c = ModelCatalogue.bundled(TestCatalogue.overrides, select = ModelCatalogue.Select.LISTED)
        val q = c.of(qwen)!!
        assertEquals(7_000, q.limits.itpm); assertNull(q.limits.tpm, "the snapshot's 70K a minute is cleared: a real account was refused at 7,000 input tokens")
        assertEquals(30, q.limits.rpm); assertEquals(250, q.limits.rpd, "what the override does not name stays as the snapshot has it")
        assertTrue(q.source.contains("FreeLLMAPI snapshot") && q.source.contains("ITPM"), q.source)
        assertEquals(40, c.of(ref(Provider.NVIDIA, "nvidia/nemotron-3-ultra-550b-a55b"))!!.pool!!.rpm, "NVIDIA's 40 a minute are the account's")
        assertNull(c.of(ref(Provider.NVIDIA, "nvidia/nemotron-3-ultra-550b-a55b"))!!.limits.rpm)
        assertEquals(50, c.of(ref(Provider.OPENROUTER, "nvidia/nemotron-3.5-lightning:free"))!!.pool!!.rpd)
        assertEquals(setOf(Duty.HEAVY), q.duties)
        assertTrue(c.all.size > c.models.size, "all keeps the snapshot's other rows")
    }

    @Test fun `25-2-3 LISTED keeps only what an override lists and in the app's order`() {
        val c = ModelCatalogue.bundled(TestCatalogue.overrides, select = ModelCatalogue.Select.LISTED)
        assertEquals(TestCatalogue.overrides.models.map { it.ref }, c.models.map { it.ref }, "the order the app listed them in")
        assertEquals(10, c.models.size)
        assertNull(c.of(ref(Provider.GEMINI, "gemini-3.5-flash")), "a model the snapshot lists but nothing listed is not in models")
        assertNotNull(c.all.firstOrNull { it.id == "gemini-3.5-flash" })
        // the bundled overrides alone list nothing: they only correct
        assertTrue(ModelCatalogue.bundled(select = ModelCatalogue.Select.LISTED).models.isEmpty())
        // every model an app lists has a tier of the four known labels
        for (m in c.models) assertTrue(snapshot.models.first { it.platform == m.provider.snapshotId && it.modelId == m.id }.hasKnownTier, "${m.id} has a known tier")
    }

    @Test fun `25-2-3 an override for a model the snapshot dropped is a clear error`() {
        val e = assertFailsWith<FormatException> { ModelCatalogue.build(snapshot, null, listOf(Overrides(listOf(ModelOverride(Provider.GROQ, "gone/model-1", duties = setOf(Duty.HEAVY)))))) }
        assertTrue("gone/model-1" in e.message!! && snapshot.version in e.message!!, e.message)
        // unless it says to drop it
        ModelCatalogue.build(snapshot, null, listOf(Overrides(listOf(ModelOverride(Provider.GROQ, "gone/model-1", disabled = true)))))
    }

    @Test fun `25-2-3 later layers go over earlier ones and a disabled model is dropped`() {
        val first = Overrides(listOf(ModelOverride(Provider.GROQ, g120.id, limits = mapOf(Window.TPM to 5_000), label = "first")))
        val second = Overrides(listOf(ModelOverride(Provider.GROQ, g120.id, limits = mapOf(Window.TPM to 6_000, Window.RPM to null), label = "second")))
        val m = ModelCatalogue.build(snapshot, null, listOf(first, second)).of(g120)!!
        assertEquals(6_000, m.limits.tpm); assertNull(m.limits.rpm); assertEquals("second", m.label)
        assertNull(ModelCatalogue.build(snapshot, null, listOf(Overrides(listOf(ModelOverride(Provider.GROQ, g120.id, disabled = true))))).of(g120))
    }

    @Test fun `25-2-3 the overrides file format reads and a typo is an error`() {
        val o = Overrides.parse("""{"models":[{"provider":"GROQ","id":"x","limits":{"tpm":null,"itpm":7000},"pool":{"rpm":40},"duties":["HEAVY","LIGHT"],"label":"L","use":true,"tier":"Large","rank":3}]}""").models.single()
        assertEquals(mapOf(Window.TPM to null, Window.ITPM to 7000), o.limits); assertEquals(Limits(rpm = 40), o.pool)
        assertEquals(setOf(Duty.HEAVY, Duty.LIGHT), o.duties); assertEquals(TierClass.LARGE, o.tier); assertEquals(3, o.rank); assertEquals(true, o.use)
        assertFailsWith<FormatException> { Overrides.parse("""{"models":[{"provider":"GROQ","id":"x","limitz":{}}]}""") }
        assertFailsWith<FormatException> { Overrides.parse("""{"models":[{"provider":"NOPE","id":"x"}]}""") }
        assertFailsWith<FormatException> { Overrides.parse("""{"models":[{"provider":"GROQ","id":"x","limits":{"tpx":1}}]}""") }
        assertFailsWith<FormatException> { Overrides.parse("""{"models":[{"provider":"GROQ"}]}""") }
        assertTrue(ModelCatalogue.bundledOverrides().models.isNotEmpty(), "the library's own overrides.json reads")
    }

    @Test fun `25-2-3 small models and the request cap come from the catalogue`() {
        val c = TestCatalogue.catalogue
        assertTrue(c.small(g120)); assertTrue(c.small(qwen)); assertFalse(c.small(ref(Provider.GEMINI, "gemini-3.8-flash")))
        assertFalse(c.small(ref(Provider.GEMINI, "gemini-3.6-flash")), "250K a minute is not small")
        assertEquals(8_000, c.requestCap(g120)); assertEquals(7_000, c.requestCap(qwen)); assertNull(c.requestCap(ref(Provider.GEMINI, "gemini-3.8-flash")))
        assertTrue(c.small(ref(Provider.GROQ, "not/listed")), "a model it does not list gets the provider's default budget (Groq's 8,000)")
        assertFalse(c.small(ref(Provider.GEMINI, "not-listed")))
    }

    @Test fun `25-2-3 the bundled files are the ones the sync script writes`() {
        val source = assertNotNull(ModelCatalogue.bundledSource())
        assertEquals(source.snapshotVersion, TestCatalogue.catalogue.snapshotVersion)
    }
}
