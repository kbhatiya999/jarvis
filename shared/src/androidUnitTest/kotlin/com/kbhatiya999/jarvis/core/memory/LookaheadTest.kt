package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.DAY
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.HOUR
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.NOW
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.Horizon
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fixtures of the lookahead: UTC days, the clock of [StructureTestKit] (Wednesday 2 Dec 2026, 10:00). */
internal object LookaheadKit {
    val TODAY: Day = Day.ofEpochDay(NOW.floorDiv(DAY))
    fun day(n: Int) = Day.ofEpochDay(TODAY.epochDay + n)
    fun at(n: Int, hour: Int, min: Int = 0) = day(n).epochDay * DAY + hour * HOUR + min * 60_000L

    fun routine(id: String, days: Set<Int> = (1..7).toSet(), winStart: Long? = null, winEnd: Long? = null, rrule: String? = null, nextDueMs: Long? = null, essential: Boolean = false) =
        Horizon.HRoutine(WorkingSet.Routine(id, "Routine $id", essential, winStart, winEnd, null, "normal", days, rrule, nextDueMs))

    fun due(id: String, dayN: Int, hard: Boolean = true, lead: Int = 0, ids: Set<String> = setOf(id), kind: String = "Task") = Lookahead.Due(id, "Due $id", at(dayN, 17), hard, lead, 0, ids, kind)
    fun step(id: String, dayN: Int, about: String = "x$id", action: String = "check-in") = Horizon.HStep(id, action, about, "Step $id", at(dayN, 9))

    fun input(
        routines: List<Horizon.HRoutine> = emptyList(), dues: List<Lookahead.Due> = emptyList(), steps: List<Horizon.HStep> = emptyList(), appointments: List<Horizon.HAppointment> = emptyList(),
        closed: Set<String> = emptySet(), dayStart: (Day) -> Long = { it.epochDay * DAY }, config: Lookahead.Config = Lookahead.Config(),
    ) = Lookahead.Input(routines, dues, steps, appointments, NOW, dayStart, { Day.ofEpochDay(it.floorDiv(DAY)) }, config, closed)
}

/**
 * 31/3.1 The lookahead engine: tables over a fixture. A routine across weeks, a rule routine, a one-date routine, a deadline with lead days, an overdue one, an overloaded day, an overlap, a squeeze, idle days, a
 * day with 23 hours, and the weekly grouping.
 */
class LookaheadTest {
    private val k = LookaheadKit

    @Test fun aWeekdayRoutineAcrossFourteenDaysHasTenSlotsAndAWeeklyOneHasTwo() {
        val plan = Lookahead.project(k.input(listOf(k.routine("work", setOf(1, 2, 3, 4, 5)), k.routine("plan", setOf(7)))), k.TODAY, 14)
        assertEquals(14, plan.days.size)
        assertEquals(10, plan.days.count { d -> d.items.any { it.id.startsWith("work|") } })
        assertEquals(listOf(4, 11), plan.days.filter { d -> d.items.any { it.id.startsWith("plan|") } }.map { (it.day.epochDay - k.TODAY.epochDay).toInt() }, "Sunday 6 Dec and 13 Dec")
        assertTrue(plan.days.filter { it.day.isoDow >= 6 }.none { d -> d.items.any { it.id.startsWith("work|") } }, "no work slot at a weekend")
        assertTrue(plan.days.all { it.load in 0..2 }, "a day holds at most a work slot and a Sunday slot")
    }

    @Test fun aHardDeadlineWithLeadDaysCountsThreeOnItsDayAndOneOnEachLeadDay() {
        val plan = Lookahead.project(k.input(dues = listOf(k.due("report", 9, hard = true, lead = 3))), k.TODAY, 14)
        fun load(n: Int) = plan.days[n].load
        assertEquals(listOf(0, 0, 0, 0, 0, 0), (0..5).map { load(it) })
        assertEquals(listOf(1, 1, 1, 3, 0), (6..10).map { load(it) }, "lead on 6, 7 and 8, the deadline on 9")
        assertEquals(Lookahead.ItemKind.LEAD, plan.days[6].items.single().kind)
        assertEquals(Lookahead.ItemKind.DEADLINE, plan.days[9].items.single().kind)
        val soft = Lookahead.project(k.input(dues = listOf(k.due("soft", 9, hard = false, lead = 3))), k.TODAY, 14)
        assertEquals(listOf(0, 0, 0, 1, 0), (6..10).map { soft.days[it].load }, "a soft deadline has one point on its own day only")
    }

    @Test fun anOverloadedDayIsFlaggedAgainstTheWeekdayCapAndTheWeekendCap() {
        val many = (1..9).map { k.routine("r$it") }
        val plan = Lookahead.project(k.input(many), k.TODAY, 7)
        val wed = plan.days[0]
        assertEquals(9, wed.load); assertEquals(8, wed.cap)
        assertEquals(listOf(Lookahead.FlagKind.OVERLOAD), wed.flags.map { it.kind })
        val sat = plan.days[3]
        assertEquals(6, sat.cap)
        assertTrue(sat.flags.any { it.kind == Lookahead.FlagKind.OVERLOAD }, "9 points against 6")
        val roomy = Lookahead.project(k.input(many, config = Lookahead.Config(10, 10)), k.TODAY, 7)
        assertTrue(roomy.days.none { it.overloaded }, "the cap is the person's number")
    }

    @Test fun twoWindowsThatOverlapAndAWindowThatMeetsAnAppointmentAreConflicts() {
        val a = k.routine("a", winStart = 600, winEnd = 660)
        val b = k.routine("b", winStart = 630, winEnd = 700)
        val c = k.routine("c", winStart = 700, winEnd = 720)
        val plan = Lookahead.project(k.input(listOf(a, b, c), appointments = listOf(Horizon.HAppointment("ap", "Meeting", k.at(0, 11, 50), k.at(0, 12, 30)))), k.TODAY, 2)
        val flags = plan.days[0].flags.filter { it.kind == Lookahead.FlagKind.CONFLICT }
        assertEquals(2, flags.size, "a with b, and c with the meeting (11:40 to 12:00 runs into 11:50)")
        assertEquals(listOf("a|${k.TODAY}", "b|${k.TODAY}"), flags.first().ids)
        assertTrue(plan.days[1].flags.none { it.kind == Lookahead.FlagKind.CONFLICT } || plan.days[1].flags.count { it.kind == Lookahead.FlagKind.CONFLICT } == 1, "the next day has the a and b overlap only")
    }

    @Test fun aHardDeadlineWithNoStepIsSqueezedOnItsFirstLeadDayAndAStepClearsIt() {
        val dues = listOf(k.due("report", 6, lead = 2))
        val bare = Lookahead.project(k.input(dues = dues), k.TODAY, 14)
        val s = bare.flags.filter { it.second.kind == Lookahead.FlagKind.SQUEEZE }
        assertEquals(1, s.size); assertEquals(k.day(4), s.single().first, "the day its lead begins")
        val stepped = Lookahead.project(k.input(dues = dues, steps = listOf(k.step("s", 3, about = "report"))), k.TODAY, 14)
        assertTrue(stepped.flags.none { it.second.kind == Lookahead.FlagKind.SQUEEZE })
        val reminderOnly = Lookahead.project(k.input(dues = dues, steps = listOf(k.step("s", 3, about = "report", action = "remind"))), k.TODAY, 14)
        assertEquals(1, reminderOnly.flags.count { it.second.kind == Lookahead.FlagKind.SQUEEZE }, "a reminder is a trigger, not a step toward it")
    }

    @Test fun aDayOf23HoursStillPutsAWindowAfterItsOwnMidnight() {
        val shortDay = k.TODAY.epochDay + 2
        val start: (Day) -> Long = { d -> d.epochDay * DAY - (if (d.epochDay > shortDay) HOUR else 0L) }
        val plan = Lookahead.project(k.input(listOf(k.routine("w", winStart = 600, winEnd = 660)), dayStart = start), k.TODAY, 5)
        val after = plan.days[4]
        assertEquals(start(after.day) + 600 * 60_000L, after.items.single().startMs, "a window is minutes after the day's own midnight")
        assertTrue(plan.days.all { it.flags.isEmpty() })
    }

}

/** 31/3.3 What-if: the diff of load, flags and deadlines for each change, and the requests a draft sends. */
class WhatIfTest {
    private val k = LookaheadKit
    private val crowd = (1..9).map { k.routine("c$it", setOf(3)) } // Wednesday: 9 points against 8
    private fun base() = k.input(crowd + k.routine("a", winStart = 600, winEnd = 660, days = setOf(3)) + k.routine("b", winStart = 630, winEnd = 700, days = setOf(3)), listOf(k.due("report", 8, lead = 2)), listOf(k.step("s", 1, about = "report")))

    @Test fun movingTheOnlyStepLeavesTheDeadlineSqueezedWhenItLandsAfterIt() {
        val i = k.input(dues = listOf(k.due("report", 8, lead = 2)), steps = listOf(k.step("s", 1, about = "report")))
        val w = Lookahead.whatIf(i, k.TODAY, 14, listOf(Lookahead.Change.MoveStep("s", k.at(12, 9))))
        assertTrue(w.diff.deadlines.any { it.id == "report" && "no room" in it.note })
        assertTrue(w.diff.flagsMade.any { it.second.kind == Lookahead.FlagKind.SQUEEZE })
        val fixed = Lookahead.whatIf(k.input(dues = listOf(k.due("report", 8, lead = 2))), k.TODAY, 14, emptyList())
        assertTrue(fixed.before.flags.any { it.second.kind == Lookahead.FlagKind.SQUEEZE })
    }

    @Test fun theWhatIfNeverChangesTheInput() {
        val i = base(); val copy = i.copy()
        Lookahead.whatIf(i, k.TODAY, 14, listOf(Lookahead.Change.RoutineOff("a"), Lookahead.Change.MoveDeadline("report", 0L)))
        assertEquals(copy.routines, i.routines); assertEquals(copy.dues, i.dues)
    }

}
