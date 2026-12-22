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
