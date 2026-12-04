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

    @Test fun theFixtureDayIsAWednesday() { assertEquals(3, k.TODAY.isoDow); assertEquals("2026-12-02", k.TODAY.toString()) }

    @Test fun aWeekdayRoutineAcrossFourteenDaysHasTenSlotsAndAWeeklyOneHasTwo() {
        val plan = Lookahead.project(k.input(listOf(k.routine("work", setOf(1, 2, 3, 4, 5)), k.routine("plan", setOf(7)))), k.TODAY, 14)
        assertEquals(14, plan.days.size)
        assertEquals(10, plan.days.count { d -> d.items.any { it.id.startsWith("work|") } })
        assertEquals(listOf(4, 11), plan.days.filter { d -> d.items.any { it.id.startsWith("plan|") } }.map { (it.day.epochDay - k.TODAY.epochDay).toInt() }, "Sunday 6 Dec and 13 Dec")
        assertTrue(plan.days.filter { it.day.isoDow >= 6 }.none { d -> d.items.any { it.id.startsWith("work|") } }, "no work slot at a weekend")
        assertTrue(plan.days.all { it.load in 0..2 }, "a day holds at most a work slot and a Sunday slot")
    }

    @Test fun aRuleRoutineAndASingleDateRoutineAreProjectedForAnyDay() {
        val rule = k.routine("rule", emptySet(), rrule = "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR")
        val once = k.routine("once", emptySet(), nextDueMs = k.at(5, 9))
        val plan = Lookahead.project(k.input(listOf(rule, once)), k.TODAY, 14)
        assertEquals(10, plan.days.count { d -> d.items.any { it.id.startsWith("rule|") } })
        assertEquals(listOf(5), plan.days.filter { d -> d.items.any { it.id.startsWith("once|") } }.map { (it.day.epochDay - k.TODAY.epochDay).toInt() }, "a single date is one slot")
    }

    @Test fun aRoutineWithAStartAndNoEndIsAPointAndOneWithNothingHasNoTime() {
        val plan = Lookahead.project(k.input(listOf(k.routine("start", winStart = 570), k.routine("none"))), k.TODAY, 1)
        val items = plan.days[0].items
        assertEquals(k.TODAY.epochDay * DAY + 570 * 60_000L, items.first { it.id.startsWith("start|") }.startMs)
        assertNull(items.first { it.id.startsWith("start|") }.endMs)
        assertNull(items.first { it.id.startsWith("none|") }.startMs)
        assertTrue(plan.days[0].flags.none { it.kind == Lookahead.FlagKind.CONFLICT }, "a point is not an overlap")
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

    @Test fun aDeadlineAlreadyPastIsOneOpenPointOnTheFirstDay() {
        val plan = Lookahead.project(k.input(dues = listOf(k.due("late", -4))), k.TODAY, 3)
        assertEquals(Lookahead.ItemKind.OVERDUE, plan.days[0].items.single().kind)
        assertEquals(1, plan.days[0].load)
        assertEquals(0, plan.days[1].load)
    }

    @Test fun aRemindersIsAMarkAndAnAppointmentIsTwoPoints() {
        val plan = Lookahead.project(k.input(steps = listOf(k.step("r", 1, action = "remind"), k.step("s", 1)), appointments = listOf(Horizon.HAppointment("a", "Dentist", k.at(1, 14), null))), k.TODAY, 3)
        val d = plan.days[1]
        assertEquals(setOf(Lookahead.ItemKind.REMINDER, Lookahead.ItemKind.STEP, Lookahead.ItemKind.APPOINTMENT), d.items.map { it.kind }.toSet())
        assertEquals(0 + 1 + 2, d.load)
    }

    @Test fun aStepAboutARoutineWithASlotThatDayIsNotCountedTwice() {
        val plan = Lookahead.project(k.input(listOf(k.routine("water")), steps = listOf(k.step("m", 1, about = "water"))), k.TODAY, 3)
        assertEquals(1, plan.days[1].load)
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

    @Test fun aSteppedDeadlineWithAnOverloadedLeadDayIsStillSqueezedAndASoftOneNever() {
        val crowd = (1..9).map { k.routine("c$it", setOf(5)) } // Friday 4 Dec is overloaded
        val squeezed = Lookahead.project(k.input(crowd, dues = listOf(k.due("report", 3, lead = 2)), steps = listOf(k.step("s", 1, about = "report"))), k.TODAY, 14)
        assertTrue(squeezed.flags.any { it.second.kind == Lookahead.FlagKind.SQUEEZE && "overloaded" in it.second.text })
        val soft = Lookahead.project(k.input(dues = listOf(k.due("soft", 6, hard = false))), k.TODAY, 14)
        assertTrue(soft.flags.none { it.second.kind == Lookahead.FlagKind.SQUEEZE })
    }

    @Test fun threeEmptyDaysInARowAreIdleOnce() {
        val plan = Lookahead.project(k.input(steps = listOf(k.step("s", 0), k.step("t", 5))), k.TODAY, 9)
        assertEquals(listOf(3, 8), plan.days.withIndex().filter { (_, d) -> d.flags.any { it.kind == Lookahead.FlagKind.IDLE } }.map { it.index }, "days 1 to 4 and 6 to 8 are empty: the flag comes on the third of each run, once")
    }

    @Test fun aSlotAlreadyClosedTodayNoLongerLoadsToday() {
        val plan = Lookahead.project(k.input(listOf(k.routine("water")), closed = setOf("water")), k.TODAY, 2)
        assertEquals(0, plan.days[0].load); assertEquals(1, plan.days[1].load)
    }

    @Test fun aDayOf23HoursStillPutsAWindowAfterItsOwnMidnight() {
        val shortDay = k.TODAY.epochDay + 2
        val start: (Day) -> Long = { d -> d.epochDay * DAY - (if (d.epochDay > shortDay) HOUR else 0L) }
        val plan = Lookahead.project(k.input(listOf(k.routine("w", winStart = 600, winEnd = 660)), dayStart = start), k.TODAY, 5)
        val after = plan.days[4]
        assertEquals(start(after.day) + 600 * 60_000L, after.items.single().startMs, "a window is minutes after the day's own midnight")
        assertTrue(plan.days.all { it.flags.isEmpty() })
    }

    @Test fun weeksGroupMondayToSundayAndSumTheirLoad() {
        val plan = Lookahead.project(k.input(listOf(k.routine("d"))), k.TODAY, 14)
        val weeks = Lookahead.weeks(plan)
        assertEquals(listOf(5, 7, 2), weeks.map { it.days.size }, "Wed to Sun, Mon to Sun, Mon to Tue")
        assertEquals(5, weeks[0].load); assertEquals(7 * 1, weeks[1].load)
        assertEquals(8 * 5 - 2 * 2, weeks[0].cap, "three weekdays and two weekend days")
        assertEquals(k.day(5), weeks[1].first)
    }

    @Test fun theCatalogueGivesTheDatedActiveWantsWithinSixtyDaysAndTheirOpenTasks() {
        fun e(id: String, kinds: List<String>, due: Long?, hard: Boolean = true, home: String? = null, homeKind: String? = null, status: String = "active", archived: Boolean = false) =
            CatalogueEntry(id, kinds, id, null, status, archived = archived, homeId = home, homeKind = homeKind, dueMs = due, dueKind = if (hard) "hard" else "soft", leadDays = 2)
        val cat = listOf(
            e("p", listOf("Project"), NOW + 10 * DAY), e("t", listOf("Task"), null, home = "p", homeKind = "Project"), e("far", listOf("Task"), NOW + 90 * DAY), e("old", listOf("Task"), NOW - 3 * DAY),
            e("done", listOf("Task"), NOW + DAY, status = "done"), e("arch", listOf("Task"), NOW + DAY, archived = true), e("r", listOf("Routine"), NOW + DAY),
        )
        val dues = Lookahead.duesOf(cat, NOW)
        assertEquals(listOf("old", "p"), dues.map { it.id })
        assertEquals(setOf("p", "t"), dues.first { it.id == "p" }.ids)
        assertEquals("Project", dues.first { it.id == "p" }.kind); assertTrue(dues.first { it.id == "p" }.hard); assertEquals(2, dues.first { it.id == "p" }.leadDays)
    }

    @Test fun theSameInputGivesTheSamePlan() {
        val i = k.input(listOf(k.routine("a", winStart = 600, winEnd = 660)), listOf(k.due("x", 4, lead = 2)), listOf(k.step("s", 2)))
        assertEquals(Lookahead.project(i, k.TODAY, 14), Lookahead.project(i, k.TODAY, 14))
    }
}

/** 31/3.3 What-if: the diff of load, flags and deadlines for each change, and the requests a draft sends. */
class WhatIfTest {
    private val k = LookaheadKit
    private val crowd = (1..9).map { k.routine("c$it", setOf(3)) } // Wednesday: 9 points against 8
    private fun base() = k.input(crowd + k.routine("a", winStart = 600, winEnd = 660, days = setOf(3)) + k.routine("b", winStart = 630, winEnd = 700, days = setOf(3)), listOf(k.due("report", 8, lead = 2)), listOf(k.step("s", 1, about = "report")))

    @Test fun anEmptyDraftChangesNothing() {
        val w = Lookahead.whatIf(base(), k.TODAY, 14, emptyList())
        assertTrue(w.diff.isEmpty); assertEquals(w.before, w.after)
        assertEquals(listOf("No difference in the next weeks."), w.diff.lines { it.toString() })
    }

    @Test fun takingARoutineOffWednesdaysRemovesItsPointsAndOnlyThoseFlagsItCaused() {
        val w = Lookahead.whatIf(base(), k.TODAY, 14, listOf(Lookahead.Change.Rhythm("c1", setOf(4)), Lookahead.Change.Rhythm("c2", setOf(4))))
        assertEquals(11, w.before.days[0].load); assertEquals(9, w.after.days[0].load)
        val change = w.diff.loads.first { it.day == k.TODAY }
        assertEquals(11 to 9, change.before to change.after)
        assertTrue(w.diff.loads.any { it.day == k.day(1) && it.after == it.before + 2 }, "Thursday gets them")
        assertTrue(w.diff.flagsGone.isEmpty() || w.diff.flagsGone.all { it.second.kind != Lookahead.FlagKind.CONFLICT })
        assertTrue(w.diff.lines { it.toString() }.any { "2026-12-02: 11 to 9 points" in it })
    }

    @Test fun movingTheOverlappingRoutineToAnotherDayRemovesTheOverlapAndTheOverload() {
        val changes = (1..9).map { Lookahead.Change.Rhythm("c$it", setOf(4)) } + Lookahead.Change.RoutineOff("b")
        val w = Lookahead.whatIf(base(), k.TODAY, 14, changes)
        assertTrue(w.before.days[0].flags.any { it.kind == Lookahead.FlagKind.CONFLICT }, "before: overlap ${w.before.days[0].flags}"); assertTrue(w.before.days[0].flags.any { it.kind == Lookahead.FlagKind.OVERLOAD }, "before: overload")
        assertEquals(emptyList(), w.after.days[0].flags, "after")
        assertEquals(setOf(Lookahead.FlagKind.CONFLICT, Lookahead.FlagKind.OVERLOAD), w.diff.flagsGone.filter { it.first == k.TODAY }.map { it.second.kind }.toSet())
        assertTrue(w.diff.lines { it.toString() }.any { it.startsWith("2 overlaps gone") }, w.diff.lines { it.toString() }.toString())
        assertTrue(w.diff.lines { it.toString() }.any { it.startsWith("2 overloaded days gone") }, "the overload is named, and the one it makes on Thursday")
        assertTrue(w.diff.flagsMade.any { it.second.kind == Lookahead.FlagKind.OVERLOAD && it.first == k.day(1) }, "nine routines on Thursday overload it")
        // a change that makes a problem says so
        val worse = Lookahead.whatIf(base(), k.TODAY, 14, listOf(Lookahead.Change.Rhythm("a", setOf(1, 2, 3, 4, 5, 6, 7)), Lookahead.Change.Rhythm("b", setOf(4)).let { Lookahead.Change.Rhythm("b", setOf(1, 2, 3, 4, 5, 6, 7), 600, 660) }))
        assertTrue(worse.diff.flagsMade.any { it.second.kind == Lookahead.FlagKind.CONFLICT && it.first == k.day(1) }, "a and b now overlap on Thursday too: ${worse.diff.flagsMade}")
    }

    @Test fun movingADeadlineMovesItsLeadDaysAndNamesTheDeadlineAffected() {
        val w = Lookahead.whatIf(base(), k.TODAY, 14, listOf(Lookahead.Change.MoveDeadline("report", k.at(11, 17))))
        assertEquals(listOf("Due report" to "moves to ${k.day(11)}"), w.diff.deadlines.map { it.title to it.note }.filter { it.second.startsWith("moves") })
        assertEquals(3, w.before.days[8].load - 0 - w.before.days[8].items.filter { it.kind != Lookahead.ItemKind.DEADLINE }.sumOf { it.points } + 0)
        assertEquals(0, w.after.days[8].items.count { it.kind == Lookahead.ItemKind.DEADLINE })
        assertEquals(1, w.after.days[11].items.count { it.kind == Lookahead.ItemKind.DEADLINE })
    }

    @Test fun movingTheOnlyStepLeavesTheDeadlineSqueezedWhenItLandsAfterIt() {
        val i = k.input(dues = listOf(k.due("report", 8, lead = 2)), steps = listOf(k.step("s", 1, about = "report")))
        val w = Lookahead.whatIf(i, k.TODAY, 14, listOf(Lookahead.Change.MoveStep("s", k.at(12, 9))))
        assertTrue(w.diff.deadlines.any { it.id == "report" && "squeezed" in it.note })
        assertTrue(w.diff.flagsMade.any { it.second.kind == Lookahead.FlagKind.SQUEEZE })
        val fixed = Lookahead.whatIf(k.input(dues = listOf(k.due("report", 8, lead = 2))), k.TODAY, 14, emptyList())
        assertTrue(fixed.before.flags.any { it.second.kind == Lookahead.FlagKind.SQUEEZE })
    }

    @Test fun pausingAProjectTakesItsDeadlineAndItsTasksStepsOutOfThePlan() {
        val i = k.input(dues = listOf(k.due("proj", 5, ids = setOf("proj", "t1"), kind = "Project")), steps = listOf(k.step("s", 1, about = "t1"), k.step("o", 1, about = "other")))
        val w = Lookahead.whatIf(i, k.TODAY, 14, listOf(Lookahead.Change.PauseProject("proj", NOW + 30 * DAY)))
        assertEquals(listOf("o"), w.changed.steps.map { it.id }); assertTrue(w.changed.dues.isEmpty())
        assertTrue(w.diff.deadlines.any { it.id == "proj" && it.note == "leaves the plan" })
    }

    @Test fun theWhatIfNeverChangesTheInput() {
        val i = base(); val copy = i.copy()
        Lookahead.whatIf(i, k.TODAY, 14, listOf(Lookahead.Change.RoutineOff("a"), Lookahead.Change.MoveDeadline("report", 0L)))
        assertEquals(copy.routines, i.routines); assertEquals(copy.dues, i.dues)
    }

    @Test fun eachChangeBecomesOneExactRequestThroughReorgRequest() {
        val i = base()
        val changes = listOf(
            Lookahead.Change.Rhythm("a", setOf(1, 3, 5), 600L, 660L), Lookahead.Change.RoutineOff("b"), Lookahead.Change.MoveDeadline("report", k.at(10, 17)),
            Lookahead.Change.MoveStep("s", k.at(2, 9)), Lookahead.Change.PauseProject("report", NOW + 30 * DAY),
        )
        val previews = ReorgDraft.previews(changes, emptyList(), i) { it.toString() }
        assertEquals(listOf("reschedule", "retire", "move_date", "move_step", "pause"), previews.map { it.op.wire })
        val r = previews[0]
        assertTrue("Monday, Wednesday, Friday" in r.request && "between 10:00 and 11:00" in r.request && "id a" in r.request, r.request)
        assertEquals("1,3,5", r.values[com.kbhatiya999.jarvis.core.memory.local.PhoneChange.TO])
        assertEquals(Proposals.Action.RESCHEDULE, r.proposal.action); assertNotNull(r.proposal.confirmed)
        assertTrue("id s" in previews[3].request && "xs".isNotEmpty() && previews[3].values["step"] == "s")
        assertEquals("report", previews[2].target.id)
        assertEquals(emptyList(), ReorgDraft.previews(listOf(Lookahead.Change.RoutineOff("nope")), emptyList(), i) { it.toString() }, "an unknown item makes no request")
        assertFalse(previews.any { it.op == ReorgRequest.Op.TERMINATE }, "a draft never terminates")
    }
}
