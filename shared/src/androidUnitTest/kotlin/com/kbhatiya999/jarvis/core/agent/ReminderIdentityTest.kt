package com.kbhatiya999.jarvis.core.agent

import com.kbhatiya999.jarvis.core.memory.ReminderIdentity
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import com.kbhatiya999.jarvis.core.memory.WakeLog
import com.kbhatiya999.jarvis.core.memory.WakePlanner
import com.kbhatiya999.jarvis.core.memory.WakeReason
import com.kbhatiya999.jarvis.core.memory.WakeRules
import com.kbhatiya999.jarvis.core.memory.json
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 30/2.4 One identity for a reminder: the same item and minute (or the same words and minute) is one reminder whatever Move id it has. The collision as a fixture: the entry, its timer, and the Move Gemini
 * writes when it applies the entry, with a new id (and, for a free-standing reminder, a new item).
 */
class ReminderIdentityTest {
    private val clock = UtcClock { 0 }
    private val rules = WakeRules(enabled = true, quietHours = false, floorMs = 48 * 3_600_000L)
    private fun at(hhmm: String) = clock.parseLocal("2026-12-02T$hhmm")!!

    @Test fun theKeyIsItemAndMinute() {
        assertEquals("w1@${at("18:00") / 60_000}", ReminderIdentity.key("w1", at("18:00")).toString())
        assertEquals(ReminderIdentity.key("w1", at("18:00")), ReminderIdentity.key("w1", at("18:00") + 59_999))
        assertTrue(ReminderIdentity.key("w1", at("18:00")) != ReminderIdentity.key("w1", at("18:01")))
        assertNull(ReminderIdentity.key(ReminderIdentity.Timer(null, "call Mom", at("18:00"))), "a free-standing timer has no item")
    }

    private fun timer(about: String?, text: String, hhmm: String) = ReminderIdentity.Timer(about, text, at(hhmm))
    private fun planned(about: String, title: String, reason: String, hhmm: String) = ReminderIdentity.Planned(about, title, reason, at(hhmm))

    @Test fun sameTable() {
        val rows = listOf(
            Triple("same item, same minute", timer("w1", "call Mom", "18:00") to planned("w1", "Mom", "other words", "18:00"), true),
            Triple("same item, another minute", timer("w1", "call Mom", "18:00") to planned("w1", "Mom", "call Mom", "18:05"), false),
            Triple("new item id, same words as the reason, same minute", timer("phone:c1", "Call Mom.", "18:00") to planned("task-9", "Mom", "call mom", "18:00"), true),
            Triple("new item id, same words as the title", timer("phone:c1", "call Mom", "18:00") to planned("task-9", "Call  Mom", "", "18:00"), true),
            Triple("new item id, other words", timer("phone:c1", "call Mom", "18:00") to planned("task-9", "Pay rent", "pay rent", "18:00"), false),
            Triple("a free-standing timer, same words", timer(null, "call Mom", "18:00") to planned("task-9", "Call Mom", "", "18:00"), true),
            Triple("empty words never match", timer(null, "  ", "18:00") to planned("task-9", "", "", "18:00"), false),
        )
        for ((name, pair, want) in rows) assertEquals(want, ReminderIdentity.same(pair.first, pair.second), name)
    }

    /** The collision: the timer was armed for the entry's step; Gemini applied the entry as a Move with a new id; the planner must not raise it again. */
    @Test fun theCollisionIsOneReminder() {
        val phone = Phone()
        val agent = phone.agent()
        val due = at("18:00")
        val timers = agent.timedReminders
        val armed = timers.armForStep("call Mom", due, "phone:c1", "phone:c1")
        assertNotNull(armed)
        assertTrue("phone:c1" in timers.exactMoveIds())

        // Before the sync the overlay's step (the entry) carries the timer's Move id: left to the timer by id.
        val entryStep = Intention("phone:c1", "call Mom", due, "remind", "call Mom", "phone:c1", "normal", "phone", at("09:00"))
        // After the sync Gemini's Move has a new id and (a free-standing reminder) a new item.
        val applied = Intention("task-9", "Call Mom", due, "remind", "Call Mom", "move-new", "normal", "gemini:11", at("09:05"))
        val ws = WorkingSetReader.fromRow(mapOf("ready" to json(1)), at("09:10"), "c", "UTC")
        val log = WakeLog(lastWakeAt = at("09:09"))
        fun plan(vararg i: Intention, timersToo: Boolean) = WakePlanner.next(
            at("09:10"), ws.copy(intentions = i.toList()), rules, log, 0, 0, clock, timers.exactMoveIds(), exactTimers = if (timersToo) timers.exactTimers() else emptyList(),
        )!!

        assertEquals(WakeReason.PLANNED, plan(applied, timersToo = false).reason, "by Move id alone the applied Move looks like a second reminder (the bug)")
        assertEquals(WakeReason.FLOOR, plan(applied, timersToo = true).reason, "30/2.4 by item and minute, or words and minute, it is the timer's")
        assertEquals(WakeReason.FLOOR, plan(entryStep, timersToo = true).reason)

        // The same item (a reminder on an existing want): the id changes, the item does not.
        val onWant = timers.armForStep("send the form", at("19:00"), "m-old", "w-form")
        assertNotNull(onWant)
        val appliedOnWant = Intention("w-form", "Submit the form", at("19:00"), "remind", "Send it", "m-new", "normal", "gemini:11", at("09:05"))
        assertEquals(WakeReason.FLOOR, plan(appliedOnWant, timersToo = true).reason)

        // A different minute is a different reminder: still raised.
        val later = Intention("w-form", "Submit the form", at("19:30"), "remind", "Send it", "m-new2", "normal", "gemini:11", at("09:05"))
        assertEquals(WakeReason.PLANNED, plan(later, timersToo = true).reason)

        // A cancelled timer covers nothing.
        timers.cancelForAbout("w-form")
        assertFalse(WakePlanner.isCoveredByTimer(timers.exactTimers(), appliedOnWant))
        assertTrue(WakePlanner.isCoveredByTimer(timers.exactTimers(), applied))
        assertTrue(RoutineSchedule.SLOT_PREFIX.isNotEmpty())
    }
}
