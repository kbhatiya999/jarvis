package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 31/4.1 The five rhythms, the pause and the end date, as tables: N times a week or month on any days, every N days that advances (floating from the real last time, or a fixed grid), a pause that
 * ends on its day, an end date, and what is raised. 31/4.2 What a report does to them: a day reported twice, done early or late, skipped, and "yesterday" landing on yesterday.
 */
class RoutineRhythmTest {
    private val clock = UtcClock { 0 }
    // 2026-12-02 is a Wednesday; its week runs Monday 30 Nov to Sunday 6 Dec.
    private val wed = Day.parse("2026-12-02")!!
    private fun day(offset: Long) = Day.ofEpochDay(wed.epochDay + offset)
    private fun start(d: Day) = clock.parseLocal("${d}T00:00")!!

    private fun rep(offset: Long, type: String = "done", count: Int = 1) = DayReport(day(offset).toString(), type, count)

    private fun r(
        rhythm: RoutineRhythm = RoutineRhythm(), days: Set<Int> = emptySet(), reports: List<DayReport> = emptyList(), reported: String? = null, essential: Boolean = false, ws: Long? = null, we: Long? = null, anchor: String? = null,
    ) = WorkingSet.Routine("r1", "Garbage", essential, ws, we, reported, "normal", days, null, null, anchor, false, rhythm, reports)

    private fun on(routine: WorkingSet.Routine, offset: Long, today: Day? = wed) = RoutineSchedule.appliesOn(routine, day(offset), null, today)

    // ---- N times in a period

    @Test fun nTimesAWeekFloatsOnAnyDayUntilTheTargetIsMet() {
        val three = RoutineRhythm(perPeriod = 3, period = "week")
        // nothing done yet: the remaining three go on the first three days from today (Wed, Thu, Fri), none on Sat or Sun, and none in the next week's days before they are asked
        val rows = listOf(
            Triple("Wednesday, none done", r(three), listOf(true, true, true, false, false)),
            Triple("Wednesday done: two left, Thu and Fri", r(three, reports = listOf(rep(0))), listOf(true, true, true, false, false)),
            Triple("Mon and Tue done, today open: one left, today", r(three, reports = listOf(rep(-2), rep(-1))), listOf(true, false, false, false, false)),
            Triple("three done already: no slot at all", r(three, reports = listOf(rep(-2), rep(-1), rep(-3 + 1))), listOf(false, false, false, false, false)),
        )
        for ((name, routine, want) in rows) assertEquals(want, (0L..4L).map { on(routine, it) }, name)
    }

    @Test fun aSlotKnowsWhatIsLeftAndWhenItMustBeRaised() {
        val three = RoutineRhythm(perPeriod = 3, period = "week")
        val st = RoutineSchedule.periodState(r(three, reports = listOf(rep(-1))), wed, wed)!!
        assertEquals(3, st.target); assertEquals(1, st.done); assertEquals(2, st.remaining); assertEquals(5, st.daysLeft, "Wed to Sun")
        val early = RoutineSchedule.slots(listOf(r(three, essential = true, reports = listOf(rep(-1)))), wed, start(wed), wed).single()
        assertEquals(2, early.remaining); assertEquals(5, early.daysLeft); assertFalse(early.mustRaise, "2 left and 5 days: not yet"); assertNull(early.raiseAtMs)
        // Saturday with two left and two days: it can no longer be made unless it is done now
        val sat = day(3)
        val tight = RoutineSchedule.slots(listOf(r(three, essential = true, reports = listOf(rep(-2)))), sat, start(sat), sat).single()
        assertEquals(2, tight.remaining); assertEquals(2, tight.daysLeft); assertTrue(tight.mustRaise)
        assertEquals(start(sat) + RoutineSchedule.EVENING_MINUTE * 60_000L, tight.raiseAtMs, "windowless: the evening")
        assertNull(RoutineSchedule.slots(listOf(r(three, essential = false, reports = listOf(rep(-2)))), sat, start(sat), sat).single().raiseAtMs, "not essential: never raised")
    }

    @Test fun daysAllowedLimitTheSlotAndAMonthIsAPeriod() {
        val weekends = RoutineRhythm(perPeriod = 2, period = "week", daysAllowed = setOf(6, 7))
        assertEquals(listOf(false, false, true, true, false), listOf(0L, 1L, 3L, 4L, 5L).map { on(r(weekends), it) }.let { listOf(it[0], it[1], it[2], it[3], it[4]) }, "Sat and Sun only; Mon next week is a new period with no earlier days")
        val monthly = RoutineRhythm(perPeriod = 2, period = "month")
        val (start, end) = RoutineSchedule.periodBounds(monthly, wed)
        assertEquals(Day(2026, 12, 1).epochDay, start); assertEquals(Day(2026, 12, 31).epochDay, end)
        assertTrue(on(r(monthly), 0)); assertTrue(on(r(monthly), 1)); assertFalse(on(r(monthly), 2), "two slots, then none until they are done")
        val december = RoutineSchedule.periodBounds(RoutineRhythm(perPeriod = 1, period = "month"), Day(2026, 12, 20)); assertEquals(Day(2026, 12, 31).epochDay, december.second)
        assertEquals(Day(2026, 11, 30).epochDay, RoutineSchedule.periodBounds(RoutineRhythm(perPeriod = 1, period = "month"), Day(2026, 11, 3)).second)
    }

    @Test fun aSkippedDayClosesItsSlotButDoesNotCountTowardTheTarget() {
        val two = RoutineRhythm(perPeriod = 2, period = "week")
        val routine = r(two, reports = listOf(rep(0, "skipped")))
        assertTrue(on(routine, 0), "today stays as a closed slot")
        assertEquals(2, RoutineSchedule.periodState(routine, day(1), wed)!!.remaining, "a skip is not a done")
        assertTrue(on(routine, 1) && on(routine, 2) && !on(routine, 3))
    }

    // ---- every N days

    @Test fun everyNDaysAdvancesFromTheRealLastTime() {
        val every3 = RoutineRhythm(everyDays = 3)
        val routine = r(every3, reports = listOf(rep(-1)))
        assertEquals(day(2).epochDay, RoutineSchedule.nextEveryDue(routine, wed, null), "done yesterday: due Friday")
        assertEquals(listOf(false, false, true, false, false), (0L..4L).map { on(routine, it) })
        // a late one: last done 7 days ago, due 4 days ago: open today, and not again tomorrow in the projection
        val late = r(every3, reports = listOf(rep(-7)))
        assertTrue(on(late, 0)); assertFalse(on(late, 1), "an overdue one is open today; it is not projected on every day")
        // doing it today moves the next one to today + 3 (the clock, not the calendar)
        val doneToday = r(every3, reports = listOf(rep(-7), rep(0)))
        assertTrue(on(doneToday, 0), "today stays as a closed slot"); assertEquals(day(3).epochDay, RoutineSchedule.nextEveryDue(doneToday, wed, null)); assertTrue(on(doneToday, 3)); assertFalse(on(doneToday, 2))
        // never done: due now
        assertTrue(on(r(every3), 0)); assertEquals(wed.epochDay, RoutineSchedule.nextEveryDue(r(every3), wed, null))
        // a skip is not a done: the clock keeps counting from the last done
        assertEquals(day(-4).epochDay + 0, RoutineSchedule.nextEveryDue(r(every3, reports = listOf(rep(-7), rep(-1, "skipped"))), wed, null))
    }

    @Test fun everyNOnAFixedGridAndTheMissPolicy() {
        val grid = RoutineRhythm(everyDays = 7, everyFrom = "2026-11-25")
        assertTrue(on(r(grid), 0), "Wed 2 Dec is 7 days after 25 Nov"); assertFalse(on(r(grid), 1)); assertTrue(on(r(grid), 7)); assertFalse(on(r(grid), -3), "before the grid")
        val skip = RoutineRhythm(everyDays = 3, onMiss = "skip")
        assertFalse(on(r(skip, reports = listOf(rep(-7))), 0), "skip: an overdue one dies; only its own due day is a slot")
        assertTrue(on(r(skip, reports = listOf(rep(-3))), 0), "the due day itself")
        val overdue = RoutineSchedule.slots(listOf(r(RoutineRhythm(everyDays = 4), essential = true, reports = listOf(rep(-7)))), wed, start(wed), wed).single()
        assertEquals(3, overdue.overdueDays); assertTrue(overdue.mustRaise, "overdue by 3 of 4 days: half the interval is 2")
        val fresh = RoutineSchedule.slots(listOf(r(RoutineRhythm(everyDays = 4), essential = true, reports = listOf(rep(-4)))), wed, start(wed), wed).single()
        assertEquals(0, fresh.overdueDays); assertFalse(fresh.mustRaise, "due today, not overdue")
    }

    // ---- the pause and the end date

    @Test fun aPauseEndsOnItsDayAndTheEndDateIsTheLastDay() {
        val daily = (1..7).toSet()
        val paused = r(RoutineRhythm(pauseUntil = "2026-12-05"), days = daily)
        assertEquals(listOf(false, false, false, true, true), (0L..4L).map { on(paused, it) }, "no slot before 5 Dec, then back")
        val ending = r(RoutineRhythm(endsOn = "2026-12-03"), days = daily)
        assertEquals(listOf(true, true, false, false), (0L..3L).map { on(ending, it) }, "3 Dec is the last day")
        val both = r(RoutineRhythm(pauseUntil = "2026-12-03", endsOn = "2026-12-04"), days = daily)
        assertEquals(listOf(false, true, true, false), (0L..3L).map { on(both, it) })
        assertTrue(RoutineSchedule.inForce(r(), wed), "no pause, no end: always in force")
        assertTrue(RoutineSchedule.inForce(r(RoutineRhythm(pauseUntil = "2026-12-02")), wed), "it comes back on the day")
        // a paused per-period or every-N routine has no slot either
        assertFalse(on(r(RoutineRhythm(perPeriod = 3, pauseUntil = "2026-12-05")), 0)); assertFalse(on(r(RoutineRhythm(everyDays = 2, pauseUntil = "2026-12-05")), 0))
    }

    @Test fun theWorkingSetSlotsHonourThePauseForTheRoutinesTheGraphChose() {
        val paused = r(RoutineRhythm(pauseUntil = "2026-12-05"), days = setOf(3))
        val ws = WorkingSet(readAt = start(wed) + 3_600_000L, connection = "c", tz = "UTC", ready = true, profile = emptyMap(), intentions = emptyList(),
            sections = kotlinx.serialization.json.JsonObject(mapOf("routines" to kotlinx.serialization.json.JsonArray(listOf(routineJson(paused))))), unsortedRaw = 0, unsortedInbox = 0, oldestUnsortedMs = null, geminiBy = null)
        assertTrue(RoutineSchedule.slots(ws, "2026-12-02", start(wed), clock::localDate).isEmpty(), "the graph's day test chose it; the pause still wins")
    }

    private fun routineJson(x: WorkingSet.Routine) = kotlinx.serialization.json.JsonObject(mapOf(
        "id" to kotlinx.serialization.json.JsonPrimitive(x.id), "title" to kotlinx.serialization.json.JsonPrimitive(x.title),
        "days" to kotlinx.serialization.json.JsonArray(x.days.map { kotlinx.serialization.json.JsonPrimitive(it) }), "pause_until" to kotlinx.serialization.json.JsonPrimitive(x.rhythm.pauseUntil),
    ))

    // ---- 31/4.2 recognised results

    @Test fun twiceInADayCountsTwiceAndAnotherDayLandsOnThatDay() {
        val three = RoutineRhythm(perPeriod = 3, period = "week")
        // done twice on Tuesday (count 2) and once yesterday's-for-Monday: the target is met before Wednesday
        val routine = r(three, reports = listOf(rep(-1, count = 2), rep(-2)))
        assertEquals(3, RoutineSchedule.periodState(routine, wed, wed)!!.done)
        assertFalse(on(routine, 0), "met: no slot today")
        // "I did it yesterday" is a report FOR yesterday (for_date), not for the day it is said
        val said = r(three, reports = listOf(rep(-1)))
        assertEquals(1, RoutineSchedule.periodState(said, wed, wed)!!.done); assertTrue(on(said, 0), "today is still open")
    }

    @Test fun doneEarlyOrLateStillCountsInItsPeriodAndAnyOrderIsFine() {
        val two = RoutineRhythm(perPeriod = 2, period = "week")
        // both done on Monday and Tuesday ("early"): nothing more this week, then the new week starts clean
        val early = r(two, reports = listOf(rep(-2), rep(-1)))
        assertFalse(on(early, 0)); assertFalse(on(early, 4))
        val nextMonday = day(5)
        assertTrue(RoutineSchedule.appliesOn(early, nextMonday, null, null), "a new period has its own target")
        // a Sunday report counts for the week it ends, not the next
        val sunday = day(4)
        val lateInWeek = r(two, reports = listOf(DayReport(sunday.toString(), "done")))
        assertEquals(2, RoutineSchedule.periodState(lateInWeek, day(5), null)!!.remaining, "next week's count ignores this Sunday")
    }

    @Test fun anAdhocReportTodayClosesTheSlotWithoutAReportsList() {
        val routine = r(RoutineRhythm(perPeriod = 2, period = "week"), reported = "done")
        assertTrue(on(routine, 0), "reported today: a closed slot"); val slot = RoutineSchedule.slots(listOf(routine), wed, start(wed), wed).single(); assertFalse(slot.open)
    }
}
