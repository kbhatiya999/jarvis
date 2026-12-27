package com.kbhatiya999.jarvis.core.agent

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** 145/40.145 Regression tests for reminder ring guarantees and day-old typed reminder visibility. */
class ItemMomentReminderTest {
    @Test fun mealWordReminderSetAfterMealtimeStillRings() {
        val phone = Phone()
        val agent = phone.agent()
        phone.now = at(agent.clock, "2026-11-18T20:00")
        assertIs<TimedReminders.Result.Ok>(agent.timedReminders.add("Pack lunch for tomorrow", "2026-11-18T21:00"))
        phone.advanceTo(agent, at(agent.clock, "2026-11-18T21:00"))
        assertEquals(1, phone.spoken.size)
        assertTrue("Pack lunch for tomorrow" in phone.spoken[0].prompt)
    }

    @Test fun lateWokenFirstRingStillRings() = runBlocking<Unit> {
        val phone = Phone()
        val agent = phone.agent()
        phone.now = at(agent.clock, "2026-11-18T18:00")
        val added = assertIs<TimedReminders.Result.Ok>(agent.timedReminders.add("Make soup", "2026-11-18T19:00")).reminder
        // Simulate a late/woken-after-pause first ring past midnight.
        phone.now = at(agent.clock, "2026-11-19T00:45")
        val outcome = agent.timedReminders.handle(
            Trigger.Timer("reminder:late", TimedReminders.timerId(added.id), "", added.at),
        )
        val speak = assertIs<Outcome.Speak>(outcome)
        assertTrue("Make soup" in speak.fallbackText)
    }

    @Test fun dayOldTypedReminderStaysVisibleWhilePassedMomentLeavesStillToDo() {
        val phone = Phone()
        val agent = phone.agent()
        phone.now = at(agent.clock, "2026-11-18T18:00")
        val callAlex = assertIs<TimedReminders.Result.Ok>(agent.timedReminders.add("Call Alex", "2026-11-18T19:00")).reminder
        val soup = assertIs<TimedReminders.Result.Ok>(agent.timedReminders.add("Make soup today", "2026-11-18T19:00")).reminder
        phone.advanceTo(agent, at(agent.clock, "2026-11-18T19:00"))
        assertEquals(2, phone.spoken.size)

        val nextMorning = at(agent.clock, "2026-11-19T09:00")
        val unanswered = agent.timedReminders.unanswered(nextMorning)
        assertTrue(unanswered.recent.any { it.id == callAlex.id }, "day-old typed reminder must stay on Still-to-do")
        assertFalse(unanswered.recent.any { it.id == soup.id }, "passed meal moment must leave Still-to-do")
        // Nothing stored is deleted or rewritten.
        assertEquals(2, agent.timedReminders.items.value.size)
    }
}
