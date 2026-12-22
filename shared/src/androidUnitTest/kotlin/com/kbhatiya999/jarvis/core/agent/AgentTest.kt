package com.kbhatiya999.jarvis.core.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Core timed reminder scheduling, deduplication, notification fallback, reboot rearm, and step linkage. */
class AgentTest {
    @Test fun timedReminderFiresWhenDueOnceAndFallsBackToNotification() {
        val phone = Phone()
        val agent = phone.agent()
        assertIs<TimedReminders.Result.Ok>(agent.timedReminders.add("call Mom", "2026-11-18T18:00"))
        val due = at(agent.clock, "2026-11-18T18:00")

        phone.advanceTo(agent, at(agent.clock, "2026-11-18T17:59"))
        assertTrue(phone.spoken.isEmpty())

        val id = agent.pending().single().id
        phone.advanceTo(agent, due)
        agent.fire(Trigger.Timer("reminder:x@$due", id, "", due)) // duplicate alarm
        assertEquals(1, phone.spoken.size)
        assertTrue("call Mom" in phone.spoken[0].prompt)
        assertEquals(TimedReminders.Status.SAID, agent.timedReminders.items.value.single().status)

        val quietPhone = Phone().apply { canSpeak = false }
        val quietAgent = quietPhone.agent()
        quietAgent.timedReminders.add("take the medicine", "2026-11-18T08:00")
        quietPhone.advanceTo(quietAgent, at(quietAgent.clock, "2026-11-18T08:00"))
        assertEquals(listOf("Reminder" to "take the medicine"), quietPhone.notifications)
    }

    @Test fun cancelledAndMovedRemindersFireOnlyAtNewTime() {
        val phone = Phone()
        val agent = phone.agent()
        agent.timedReminders.add("call Mom", "2026-11-18T18:00")
        agent.timedReminders.add("buy milk", "2026-11-18T12:00")
        assertIs<TimedReminders.Result.Ok>(agent.timedReminders.cancel("milk"))
        assertIs<TimedReminders.Result.Ok>(agent.timedReminders.move("mom", "2026-11-18T19:30"))
        phone.advanceTo(agent, at(agent.clock, "2026-11-18T18:30"))
        assertTrue(phone.spoken.isEmpty())
        phone.advanceTo(agent, at(agent.clock, "2026-11-18T19:30"))
        assertEquals(1, phone.spoken.size)
        assertTrue("call Mom" in phone.spoken[0].prompt)
    }

    @Test fun afterRebootFutureRearmedLateFiredAndOldMarkedMissed() {
        val phone = Phone()
        val first = phone.agent()
        first.timedReminders.add("soon after boot", "2026-11-18T10:00")
        first.timedReminders.add("long before boot", "2026-11-18T06:00")
        first.timedReminders.add("tomorrow", "2026-11-19T10:00")
        phone.alarms.clear()

        phone.now = at(first.clock, "2026-11-18T10:10")
        val restarted = phone.agent()
        restarted.rearm()
        assertEquals(1, phone.spoken.size)
        assertTrue("soon after boot" in phone.spoken[0].prompt)
        assertEquals(setOf("tomorrow"), restarted.timedReminders.pending().map { it.text }.toSet())
        assertEquals(1, phone.alarms.size)
        assertEquals(TimedReminders.Status.MISSED, restarted.timedReminders.items.value.single { it.text == "long before boot" }.status)
    }

    @Test fun badAndPastTimesRefusedAndUtcClockParses() {
        val phone = Phone()
        val agent = phone.agent()
        assertIs<TimedReminders.Result.Error>(agent.timedReminders.add("x", "six pm"))
        assertIs<TimedReminders.Result.Error>(agent.timedReminders.add("x", "2026-11-17T18:00"))
        assertIs<TimedReminders.Result.Error>(agent.timedReminders.add("  ", "2026-11-18T18:00"))
        assertTrue(phone.alarms.isEmpty())

        val clock = UtcClock { 0 }
        assertEquals(0L, clock.parseLocal("1970-01-01T00:00"))
        assertEquals(null, clock.parseLocal("2026-13-01T00:00"))
    }

    @Test fun stepReminderReplacedCancelledAndBypassesProactiveLimits() {
        val phone = Phone()
        val agent = phone.agent()
        val r = agent.timedReminders.armForStep("test", at(agent.clock, "2026-11-18T01:17"), "move-1", "want-1")!!
        val moved = agent.timedReminders.armForStep("test", at(agent.clock, "2026-11-18T02:00"), "move-2", "want-1")!!
        assertEquals(listOf(moved.id), agent.timedReminders.pending().map { it.id })
        assertTrue(r.id != moved.id)
        agent.timedReminders.cancelForAbout("want-1")
        assertTrue(agent.timedReminders.pending().isEmpty())

        agent.timedReminders.armForStep("call", at(agent.clock, "2026-11-18T03:00"), "move-3", "want-2")!!
        phone.advanceTo(agent, at(agent.clock, "2026-11-18T03:00"))
        assertEquals(1, phone.spoken.size)
        assertTrue(!phone.spoken[0].proactive)
        assertTrue("move-3" in agent.timedReminders.exactMoveIds())
    }
}
