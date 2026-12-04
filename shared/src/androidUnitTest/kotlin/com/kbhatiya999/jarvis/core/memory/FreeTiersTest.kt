package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.Counting
import dev.freellm.DailyLimit
import dev.freellm.DayBoundary
import dev.freellm.FreeRouter
import dev.freellm.FreeLlmConfig
import dev.freellm.Grade
import dev.freellm.KeyOption
import dev.freellm.LearnedLimit
import dev.freellm.LimitText
import dev.freellm.Limits
import dev.freellm.ModelRef
import dev.freellm.OpenAiCompatClient
import dev.freellm.Provider
import dev.freellm.ProviderSpecs
import dev.freellm.RateHeaders
import dev.freellm.TokenUse
import dev.freellm.ToolResults
import dev.freellm.UsageLedger
import dev.freellm.Window

/** 20/2.1 the catalogue, 20/2.2 providers as data and what a refusal's words say, 20/2.3 grades. */
class FreeTiersTest {
    @Test fun `20-2-1 every free model has tools a source and a checked date and the pool's models are all in it`() {
        assertTrue(FreeTiers.models.isNotEmpty())
        assertEquals(FreeTiers.models.size, FreeTiers.models.map { it.ref }.toSet().size, "one entry per model")
        for (m in FreeTiers.models.filter { it.duties.isNotEmpty() }) {
            assertTrue(m.tools, "${m.id} serves a role, so it calls tools")
            assertTrue(m.source.isNotBlank(), "${m.id} has a source")
            assertTrue(Regex("\\d{4}-\\d{2}-\\d{2}").matches(m.checked), "${m.id} has a checked date")
            assertTrue(m.context > 0)
        }
        for (role in listOf(ModelPool.Role.MIND, ModelPool.Role.LIGHT)) {
            val inTiers = FreeTiers.forRole(role).map { it.ref }
            assertTrue(ModelPool.models(role).all { it in inTiers }, "every model of the pool's $role is in the catalogue with that role")
        }
        assertTrue(ModelPool.models(ModelPool.Role.MIND).all { FreeTiers.of(it)?.provider in setOf(Provider.GEMINI, Provider.GROQ) })
        // the free models page 20 lists for the four providers
        assertEquals(setOf(Provider.GEMINI, Provider.GROQ, Provider.NVIDIA, Provider.OPENROUTER), FreeTiers.models.map { it.provider }.toSet())
    }

    @Test fun `20-2-1 the limits are the ones the snapshot and the phone gave`() {
        val qwen = FreeTiers.of(ModelRef(Provider.GROQ, "qwen/qwen3.8-27b"))!!
        assertEquals(7_000, qwen.limits.itpm, "the phone saw 7,000 input tokens a minute, not the snapshot's 70K")
        assertNull(qwen.limits.tpm)
        val g120 = FreeTiers.of(ModelRef(Provider.GROQ, "openai/gpt-oss-120b"))!!
        assertEquals(Limits(rpm = 30, rpd = 1_000, tpm = 8_000, tpd = 200_000), g120.limits)
        assertEquals(20, FreeTiers.of(ModelRef(Provider.GEMINI, "gemini-3.6-flash"))!!.limits.rpd)
        assertEquals(DayBoundary.PACIFIC, FreeTiers.of(ModelRef(Provider.GEMINI, "gemini-3.6-flash"))!!.day)
        assertTrue(FreeTiers.of(ModelRef(Provider.GEMINI, "gemini-3.8-flash"))!!.limits.isEmpty, "3.8 Flash's limits are not listed: only learned")
        assertEquals(40, FreeTiers.of(ModelRef(Provider.NVIDIA, "nvidia/nemotron-3-ultra-550b-a55b"))!!.pool!!.rpm, "NVIDIA's 40 a minute are the account's")
        assertEquals(50, FreeTiers.of(ModelRef(Provider.OPENROUTER, "nvidia/nemotron-3.5-lightning:free"))!!.pool!!.rpd)
        // the day boundaries
        val noon = 12 * 3_600_000L
        assertEquals(DayBoundary.DAY_MS, DayBoundary.UTC.nextStart(noon))
        assertEquals(DayBoundary.DAY_MS + 8 * 3_600_000L, DayBoundary.PACIFIC.nextStart(noon), "midnight Pacific is 08:00 UTC, the next one after noon UTC the day after")
    }

    @Test fun `20-2-1 small models are the ones with a token limit under 100K and the old rule holds for every model the app used`() {
        assertTrue(FreeTiers.small(ModelRef(Provider.GROQ, "openai/gpt-oss-120b")))
        assertTrue(FreeTiers.small(ModelRef(Provider.GROQ, "qwen/qwen3.8-27b")))
        assertFalse(FreeTiers.small(ModelRef(Provider.GEMINI, "gemini-3.8-flash")))
        assertFalse(FreeTiers.small(ModelRef(Provider.GEMINI, "gemini-3.6-flash")), "250K a minute is not small")
        assertTrue(FreeTiers.small(ModelRef(Provider.NVIDIA, "nvidia/nemotron-3-ultra-550b-a55b")), "no token limit listed: the provider's default budget (32K)")
        assertTrue(FreeTiers.small(ModelRef(Provider.OPENROUTER, "some/other:free")))
        assertFalse(FreeTiers.small(ModelRef(Provider.GEMINI, "gemini-4-hydrogen")))
        for (p in Provider.entries) assertEquals(p != Provider.GEMINI, FreeTiers.small(ModelRef(p, "x")), "FreeTiers.small is the same as before for $p")
    }

    @Test fun `20-2-3 a grade is stale under other prompts and untested by default`() {
        val ref = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")
        val now = MindPrompts.hash()
        val rec = GradeRecord(ref, ModelPool.Role.MIND, Grade.PASS, now, "2026-12-02")
        assertEquals(Grade.PASS, Grades.effective(rec, now))
        assertEquals(Grade.UNTESTED, Grades.effective(rec, "0000000000000000"), "the prompts changed since: untested again")
        assertEquals(Grade.UNTESTED, Grades.effective(null, now))
        assertEquals(Grade.WEAK, Grades.effective(rec.copy(grade = Grade.WEAK), now))
        // the thresholds
        assertEquals(Grade.PASS, Grades.of(0.95, 0.9, 0, 0, 0))
        assertEquals(Grade.WEAK, Grades.of(0.95, 0.9, 1, 0, 0), "an invented change is never a pass")
        assertEquals(Grade.WEAK, Grades.of(0.95, 0.5, 0, 0, 0))
        // the hash notices a change in the text and is the same for the same text
        assertEquals(MindPrompts.hash(), MindPrompts.hash(MindPrompts.text()))
        assertNotEquals(MindPrompts.hash(), MindPrompts.hash(MindPrompts.text() + " "))
        assertEquals(16, now.length)
        // a shipped grade is for the current prompts or counts for nothing
        for (g in Grades.shipped) assertTrue(FreeTiers.of(g.model) != null, "${g.model} is in the catalogue")
    }

    @Test fun `20-2-3 grades are kept per model and role and a graded model serves the mind`() {
        val jarvis = Jarvis.setUp(FakePlatform())
        val s = Memory(jarvis, FakeGraph(), FakeChat()).settings
        val ref = ModelRef(Provider.NVIDIA, "nvidia/nemotron-3-ultra-550b-a55b")
        assertNull(s.grade(ref, ModelPool.Role.MIND))
        s.setGrade(GradeRecord(ref, ModelPool.Role.MIND, Grade.PASS, MindPrompts.hash(), "2026-12-02"))
        assertEquals(Grade.PASS, s.grade(ref, ModelPool.Role.MIND)!!.grade)
        assertNull(s.grade(ref, ModelPool.Role.LIGHT), "per role")
        val world = FreeLlmConfig(now = { 1L }, keys = { listOf(KeyOption("k", "Key", "key:k")) }, grade = { r, duty -> Grades.effective(s.grade(r, duty.role()), MindPrompts.hash()) })
        val router = FreeRouter(world, UsageLedger({ 1L }, null, JarvisCatalogue.catalogue), FreeTiers.models)
        assertTrue(router.rank(dev.freellm.Duty.HEAVY).candidates.any { it.ref == ref }, "PASS for the mind: it serves the mind though the catalogue gave it light work only")
        s.setGrade(GradeRecord(ref, ModelPool.Role.MIND, Grade.UNTESTED, "stale", "2026-11-01"))
        assertFalse(router.rank(dev.freellm.Duty.HEAVY).candidates.any { it.ref == ref }, "a stale grade is untested: light work only")
    }
}
