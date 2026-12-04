package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import dev.freellm.Account
import dev.freellm.Grade
import dev.freellm.ModelOutcome
import dev.freellm.ModelRef
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.TokenUse

/** 20/6.2: what the "Free tiers" screen shows is built here, from the ledger, the settings and the call log. */
class FreeTierReportTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val clock get() = jarvis.platform as FakePlatform
    private val g120 = ModelRef(Provider.GROQ, "openai/gpt-oss-120b")

    @Test fun `20-6-2 one row per account and model with what is left now and today the rest the grade and the last refusal`() {
        val m = Memory(jarvis, FakeGraph(), FakeChat())
        for (k in m.settings.keyEntries(Provider.GROQ)) m.settings.removeKey(Provider.GROQ, k.id)
        val a = m.settings.addKey(Provider.GROQ, "Work", "gsk_a")
        val b = m.settings.addKey(Provider.GROQ, "Home", "gsk_b", activate = false)
        FreeTiers.of(Provider.GROQ).forEach { m.settings.clearModelStats(it.ref) }
        m.settings.noteKeyOrg(Provider.GROQ, a.id, "same"); m.settings.noteKeyOrg(Provider.GROQ, b.id, "same")
        val account = Account(Provider.GROQ, m.settings.keyGroup(Provider.GROQ, a.id))
        m.freeTiers.ledger.record(account, g120, TokenUse(1_900, 100, 2_000))
        m.settings.noteModelOutcome(ModelRef(Provider.GROQ, "qwen/qwen3.8-27b"), ModelOutcome(clock.now, false, PingKind.QUOTA, 10, restMs = 20_000))
        val failed = CallRecord(
            1, clock.now, ModelRef(Provider.GROQ, "qwen/qwen3.8-27b"), CallPurpose.OTHER, 1, false, PingKind.QUOTA, 10, "Rate limit reached ... Limit 7000", 0, emptyList(), emptyList(), null, null, null, null, emptyList(),
        )
        val report = FreeTierReports.build(m.freeTiers, m.settings, listOf(failed), clock.now) { "20:14" }
        val rows = report.rows.filter { it.provider == Provider.GROQ }
        assertEquals(3, rows.size, "one per Groq model on the one account the two keys make")
        val row = rows.first { it.model.ref == g120 }
        assertEquals(listOf("Work", "Home"), row.keys)
        assertTrue("6,000 of 8,000 tokens per minute left" in row.minute, row.minute)
        assertTrue("999 of 1,000 requests per day left" in row.day!!, row.day)
        assertEquals(75, row.roomPercent)
        assertEquals(Grade.UNTESTED, row.grade)
        assertNull(row.restingUntil)
        val qwen = rows.first { it.model.ref.id.startsWith("qwen") }
        assertEquals("20:14", qwen.restingUntil)
        assertEquals("Rate limit reached ... Limit 7000", qwen.lastRefusal)
        assertTrue(report.sharedLines.single().contains("one account") && "\"Work\"" in report.sharedLines.single(), report.sharedLines.toString())
        // a model with no limit known says so
        val gem = report.rows.firstOrNull { it.model.id == "gemini-3.8-flash" }
        assertTrue(gem == null || "no limit known" in gem.minute)
        assertNull(report.helpLine)
        // a model that ran out twice this week: where another account's key would help
        repeat(2) { m.settings.noteModelOutcome(g120, ModelOutcome(clock.now, false, PingKind.QUOTA, 10, restMs = 5_000)) }
        assertNotNull(FreeTierReports.build(m.freeTiers, m.settings, emptyList(), clock.now) { "x" }.helpLine!!.takeIf { "openai/gpt-oss-120b" in it && "another Groq account" in it })
        m.settings.removeKey(Provider.GROQ, a.id); m.settings.removeKey(Provider.GROQ, b.id)
    }
}
