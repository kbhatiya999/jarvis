package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    private fun raised(m: Memory) = m.changes.all().count { it.kind == com.kbhatiya999.jarvis.core.memory.local.ChangeKind.RAISED }

    /** A talk that waits with one "raised" mark, after [tries] tries, undelivered under [mode]. */
    private fun undeliveredAfter(tries: Int, mode: String): Int {
        val m = memory()
        m.changes.clear()
        m.jarvis.active.ifCannotSpeak = mode
        m.settings.waitingRaised = setOf(m.recordRaised("w-form", com.kbhatiya999.jarvis.core.memory.local.PhoneChange.RAISED_NOW))
        m.settings.saveWakeLog(WakeLog(waitTries = tries, spokenToday = 1))
        m.undelivered(com.kbhatiya999.jarvis.core.agent.Outcome.Speak("p", "c", "Jarvis", "x", "wake", "woke", proactive = true))
        m.jarvis.active.ifCannotSpeak = com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_NOTIFY
        // the change log outlives a Memory: a mark left here would hide the same item from other tests
        return raised(m).also { m.changes.clear() }
    }

    @Test fun aTalkNeverShownGivesItsStepBackWhenTheTriesEnd() {
        val active = com.kbhatiya999.jarvis.core.ActiveMode
        assertEquals(1, undeliveredAfter(0, active.CANNOT_WAIT), "still waiting: the mark stays")
        assertEquals(0, undeliveredAfter(8, active.CANNOT_WAIT), "the tries ended unseen")
        assertEquals(1, undeliveredAfter(8, active.CANNOT_NOTIFY), "shown as a notification")
        assertEquals(1, undeliveredAfter(8, active.CANNOT_DROP), "dropping is what they chose")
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

    @Test fun aBlockedTopItemDoesNotHideARescueOnLowBattery() { // 79/review
        val m = memory()
        val now = m.jarvis.platform.nowMillis()
        m.catalogue.value = Catalogue.Saved(emptyList(), now, conn)
        val ws = WorkingSetReader.fromRow(
            mapOf(
                "ready" to json(1),
                "deadlines" to json(
                    listOf(
                        mapOf("id" to "d-top", "title" to "Submit report", "due_ms" to now + 60_000L, "hard" to true, "lead_days" to 3, "crit" to 3, "vis" to "normal"),
                        mapOf("id" to "d-rescue", "title" to "Fix build", "due_ms" to now + 12 * 3_600_000L, "hard" to true, "lead_days" to 3, "crit" to 0, "vis" to "normal"),
                    ),
                ),
            ),
            now, conn, "UTC",
        )
        m.settings.saveAttentionPacer(
            AttentionPacer.Store(listOf(AttentionPacer.Record("d-rescue:${AttentionKind.HARD_DEADLINE_SLIPPING.name}", AttentionKind.HARD_DEADLINE_SLIPPING.name, consecutiveIgnores = 2))),
        )
        assertEquals("d-top", m.selectAttentionPick(ws, state(m, batteryLow = false))?.itemId)
        val rescue = m.selectAttentionPick(ws, state(m, batteryLow = true))
        assertEquals("d-rescue", rescue?.itemId)
        assertTrue(rescue?.rescue == true)
        assertEquals(0, m.changes.all().size)
    }

    @Test fun aSpokenForcedPitchUsesPitchPrefixAndDoesNotHideAPlannedStep() = runBlocking<Unit> { // 79/review
        val m = memory()
        val now = m.jarvis.platform.nowMillis()
        val due = now + 3_600_000L
        m.catalogue.value = Catalogue.Saved(
            listOf(CatalogueEntry(id = "r1", kinds = listOf("Routine", "Want"), title = "Evening walk", home = null, status = "active", visibility = "normal", dueMs = due, nudgeAction = "clarify", nudgeReason = "Which days?", createdMs = now - 86_400_000L)),
            now, conn,
        )
        m.settings.apply { proactive = true; morningDay = ""; quietUntil = 0L; geminiQuotaUntil = 0L; saveWakeLog(WakeLog()) }
        m.jarvis.active.quietHours = false
        val outcome = m.wake(WakePlan(now, WakeReason.FLOOR, moveId = Memory.ATTENTION_FORCE_MOVE))
        assertIs<Outcome.Speak>(outcome, outcome.toString())
        val row = m.settings.ledger().rows.single()
        assertTrue(row.key.startsWith("pitch:"), row.key)
        assertFalse(m.settings.ledger().handled(SpeakPolicy.Candidate("r1", SpeakPolicy.Origin.STEP, dueMs = due).key))
        m.talkEnded(userSpoke = false)
        assertEquals(0, m.changes.all().size)
    }
}
