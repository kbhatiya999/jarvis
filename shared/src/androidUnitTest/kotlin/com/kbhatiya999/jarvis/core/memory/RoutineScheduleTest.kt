package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 30/2.3 Routines as schedules: the days, the rrule, the window and the anchor, today's report, what may be raised, and the planner using the slots. */
class RoutineScheduleTest {
    private val clock = UtcClock { 0 }
    // 2026-12-02 is a Wednesday.
    private val wed = RoutineSchedule.Day.parse("2026-12-02")!!
    private val dayStart = clock.parseLocal("2026-12-02T00:00")!!
    private fun at(hhmm: String) = clock.parseLocal("2026-12-02T$hhmm")!!

    private fun r(id: String, days: Set<Int> = emptySet(), rrule: String? = null, ws: Long? = null, we: Long? = null, essential: Boolean = false, tied: Boolean = false, reported: String? = null, anchor: String? = null) =
        WorkingSet.Routine(id, "Routine $id", essential, ws, we, reported, "normal", days, rrule, null, anchor, tied)

    @Test fun dayArithmetic() {
        assertEquals(3, wed.isoDow); assertEquals(wed, RoutineSchedule.Day.ofEpochDay(wed.epochDay)); assertEquals("2026-12-02", wed.toString())
        assertEquals(7, RoutineSchedule.Day.parse("2026-12-06")!!.isoDow, "a Sunday")
        assertEquals(RoutineSchedule.Day(2027, 1, 1), RoutineSchedule.Day.ofEpochDay(wed.epochDay + 30))
        assertNull(RoutineSchedule.Day.parse("soon"))
    }

    @Test fun whichRoutinesFallOnTheDay() {
        val rows = listOf(
            Triple("days has Wednesday", r("a", days = setOf(1, 3)), true),
            Triple("days has not", r("b", days = setOf(1, 2)), false),
            Triple("nothing at all", r("c"), false),
            Triple("weekly on Wednesday", r("d", rrule = "FREQ=WEEKLY;BYDAY=WE,FR"), true),
            Triple("weekly on Monday", r("e", rrule = "FREQ=WEEKLY;BYDAY=MO"), false),
            Triple("daily", r("f", rrule = "FREQ=DAILY"), true),
            Triple("monthly on the 2nd", r("g", rrule = "RRULE:FREQ=MONTHLY;BYMONTHDAY=2"), true),
            Triple("monthly on the 15th", r("h", rrule = "FREQ=MONTHLY;BYMONTHDAY=15"), false),
            Triple("a numbered weekday is not guessed", r("i", rrule = "FREQ=MONTHLY;BYDAY=1WE"), false),
            Triple("yearly is not supported", r("j", rrule = "FREQ=YEARLY"), false),
        )
        for ((name, routine, want) in rows) assertEquals(want, RoutineSchedule.appliesOn(routine, wed), name)
        assertTrue(RoutineSchedule.appliesOn(r("k"), wed, nextDueDay = wed), "next_due_at is the day")
        assertFalse(RoutineSchedule.appliesOn(r("k"), wed, nextDueDay = RoutineSchedule.Day(2026, 12, 3)))
    }

    @Test fun aSlotIsRaisedOnlyAtTheEndOfItsWindowWhenEssentialOrTiedAndUnreported() {
        fun raise(s: RoutineSchedule.Slot) = s.raiseAtMs
        fun slot(essential: Boolean = false, tied: Boolean = false, reported: String? = null, end: Long? = at("20:00")) = RoutineSchedule.Slot("x", "X", "2026-12-02", at("18:00"), end, essential, tied, reported)
        assertEquals(at("20:00"), raise(slot(essential = true)))
        assertEquals(at("20:00"), raise(slot(tied = true)))
        assertNull(raise(slot()), "neither essential nor tied: a line in the brief")
        assertNull(raise(slot(essential = true, end = null)), "no window, no raise")
        for (closed in listOf("done", "skipped", "missed")) assertNull(raise(slot(essential = true, reported = closed)), "$closed closes the slot")
        for (open in listOf("partial", "unsure")) assertEquals(at("20:00"), raise(slot(essential = true, reported = open)), "$open leaves it open")
    }

    @Test fun theWakePlannerRaisesAnEssentialSlotAtTheEndOfItsWindowAndIgnoresTheSkillsMove() {
        val rules = WakeRules(enabled = true, quietHours = false, floorMs = 48 * 3_600_000L)
        val s = RoutineSchedule.Slot("gym", "Gym", "2026-12-02", at("18:00"), at("20:00"), true, false, null)
        val skillMove = Intention("gym", "Gym", at("09:00"), moveId = "m1", by = "phone-skill")
        val ws = WorkingSetReader.fromRow(mapOf("ready" to json(1)), at("09:00"), "c", "UTC").copy(intentions = listOf(skillMove))
        val plan = WakePlanner.next(at("09:00"), ws, rules, WakeLog(lastWakeAt = at("08:59")), 0, 0, clock, slots = listOf(s))!!
        assertEquals(WakeReason.PLANNED to at("20:00"), plan.reason to plan.at, "the slot's end, not the skill's 09:00 Move")
        assertEquals("slot:gym|2026-12-02", plan.moveId)
        val after = WakePlanner.next(at("20:30"), ws.copy(intentions = emptyList()), rules, WakeLog(lastWakeAt = at("20:29")), 0, 0, clock, slots = listOf(s), talkedAbout = listOf("gym" to at("20:30")))!!
        assertEquals(WakeReason.FLOOR, after.reason, "raised once")
    }

}
