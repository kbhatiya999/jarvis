package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Plan 79: unprompted talk follows one set of limits. */
class WakeNudgesPlan79Test {
    private val conn = "api:neo4j+s://test.databases.neo4j.io/neo4j"

    private fun memory(): Memory {
        val jarvis = Jarvis.setUp(FakePlatform(1_000_000_000_000L + 29_600_000L))
        // mid-morning on the clock the app reads, whatever zone or time an earlier test left behind: a regular look never runs at night
        val platform = jarvis.platform as FakePlatform
        platform.now = 1_000_000_000_000L + 29_600_000L
        while (jarvis.agent.clock.hour(platform.now) != 10) platform.now += 3_600_000L
        val now = platform.now
        val m = Memory(jarvis, FakeGraph { _, _, _ -> qr(emptyList()) }, FakeChat())
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jDatabase = "neo4j"; neo4jPassword = "pw"; graphReady = true
            saveLedger(Ledger.EMPTY); saveAttentionPacer(AttentionPacer.Store()); speakBudget = 2
        }
        // an active Task with no window: AttentionDetector asks about it
        m.catalogue.value = Catalogue.Saved(
            listOf(CatalogueEntry(id = "r1", kinds = listOf("Routine", "Want"), title = "Evening walk", home = null, status = "active", visibility = "normal", createdMs = now - 86_400_000L)),
            now, conn,
        )
        return m
    }

    private fun state(m: Memory, inUse: Boolean? = true, headphones: Boolean = false, batteryLow: Boolean = false, notToday: Set<String> = emptySet()) =
        SpeakPolicy.State(dayStartMs = m.jarvis.platform.nowMillis() - 3_600_000L, hour = 10, inUse = inUse, headphones = headphones, batteryLow = batteryLow, notToday = notToday)

    private fun spend(m: Memory, times: Int) {
        val now = m.jarvis.platform.nowMillis()
        m.settings.saveLedger(Ledger.EMPTY.with((1..times).map { Ledger.row(SpeakPolicy.Candidate("x$it", SpeakPolicy.Origin.STEP), now - it, now - it, SpeakPolicy.Channel.VOICE, Reaction.IGNORED) }))
    }

    @Test fun aPitchIsHeldWhenTheDaysBudgetIsSpentAndAForcedOneIsNot() {
        val m = memory()
        assertNotNull(m.selectAttentionPick(null, state(m)), "there is something to pitch")
        spend(m, 2)
        assertNull(m.selectAttentionPick(null, state(m)))
        assertNotNull(m.selectAttentionPick(null, state(m), forced = true))
    }

    @Test fun aSpokenPitchCountsAsOneOfTheDaysInterruptions() = kotlinx.coroutines.runBlocking<Unit> {
        val m = memory()
        m.settings.apply { proactive = true; morningDay = ""; quietUntil = 0L; geminiQuotaUntil = 0L; saveWakeLog(WakeLog()) }
        m.jarvis.active.quietHours = false
        val start = state(m).dayStartMs
        val outcome = m.wake(WakePlan(m.jarvis.platform.nowMillis(), WakeReason.FLOOR, moveId = Memory.ATTENTION_FORCE_MOVE))
        kotlin.test.assertIs<com.kbhatiya999.jarvis.core.agent.Outcome.Speak>(outcome, outcome.toString())
        assertEquals(1, m.settings.ledger().spent(start))
        m.talkEnded(userSpoke = false)
        assertEquals(Reaction.IGNORED, m.settings.ledger().rows.single().reaction)
    }

    @Test fun aPitchRespectsNotTodayTheLockedPhoneAndALowBattery() {
        val m = memory()
        assertNull(m.selectAttentionPick(null, state(m, notToday = setOf("r1"))))
        assertNull(m.selectAttentionPick(null, state(m, inUse = false)))
        assertNull(m.selectAttentionPick(null, state(m, batteryLow = true)))
        assertNotNull(m.selectAttentionPick(null, state(m, inUse = false, headphones = true)))
        assertNotNull(m.selectAttentionPick(null, state(m, inUse = false), forced = true))
    }
}
