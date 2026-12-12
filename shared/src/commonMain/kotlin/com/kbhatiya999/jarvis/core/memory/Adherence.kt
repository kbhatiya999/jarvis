package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 31/4.3 How a routine is going, counted from the reports it has: done of expected in the last 7 days (a routine with days or a rule), done of the target in the period (N times a week or a month), done of
 * the expected number in the last 28 days (every N days). Pure: the reports are the routine's own ([WorkingSet.Routine.reports], the last 35 days, each for the day it is FOR) and the clock.
 *
 * A day nobody reported is **unreported**, never missed (H2: Jarvis never claims what was not said); it is counted apart so a review can say "3 days with no report" without calling them misses. With fewer
 * than [MIN_REPORTS] reports in the window the answer is "not enough data yet" and no number (the graph held 4 reports for 14 routines when this was written, so a number would be mostly empty days).
 */
object Adherence {
    /** Fewer reports than this in the window and no number is shown. */
    const val MIN_REPORTS = 3

    /** The window of a routine counted by days, and of an every-N routine. */
    const val WEEK_DAYS = 7
    const val EVERY_N_DAYS = 28

    /** A streak shorter than this is not worth saying. */
    const val MIN_STREAK = 3

    enum class Span(val phrase: String) { WEEK("this week"), MONTH("this month"), LAST_7("in the last 7 days"), LAST_28("in the last 4 weeks") }

    /**
     * [done] and [expected] are counts in the window ([unit]); [skipped] days were skipped on purpose, [unreported] expected days nobody reported (never called missed); [reports] is every closing report
     * in the window; [enough] says whether there is data for a number; [streak] is how many expected days in a row, ending now, were done (0 for a floating rhythm).
     */
    data class Result(val done: Int, val expected: Int, val skipped: Int, val unreported: Int, val reports: Int, val enough: Boolean, val streak: Int, val span: Span) {
        /** "4 of 7 in the last 7 days", with the streak when it is 3 or more; "not enough data yet" when there are too few reports. */
        fun line(): String = if (!enough) NOT_ENOUGH else "$done of $expected ${span.phrase}" + if (streak >= MIN_STREAK) ", $streak in a row" else ""
    }

    const val NOT_ENOUGH = "not enough data yet"

    private fun parse(s: String) = Day.parse(s)

    /** True when [r] has anything to count against (a rhythm, days, a rule or a date): a routine with no schedule has nothing "expected". */
    fun countable(r: WorkingSet.Routine): Boolean = r.rhythm.isPerPeriod || r.rhythm.isEveryN || r.days.isNotEmpty() || r.rrule != null

    /** The routine's adherence on [today], or null when it has no schedule. */
    fun of(r: WorkingSet.Routine, today: Day): Result? {
        if (!countable(r)) return null
        val rh = r.rhythm
        val withToday = if (r.reported != null && r.reports.none { it.day == today.toString() }) r.reports + DayReport(today.toString(), r.reported!!) else r.reports
        fun between(from: Long, to: Long) = withToday.filter { (parse(it.day)?.epochDay ?: Long.MIN_VALUE) in from..to }
        return when {
            rh.isPerPeriod -> {
                val (start, _) = RoutineSchedule.periodBounds(rh, today)
                val inPeriod = between(start, today.epochDay)
                Result(inPeriod.filter { it.type == "done" }.sumOf { it.count }, rh.perPeriod!!, inPeriod.count { it.type == "skipped" }, 0, inPeriod.size, enough = true, streak = 0, span = if (rh.isMonthly) Span.MONTH else Span.WEEK)
            }
            rh.isEveryN -> {
                val window = between(today.epochDay - EVERY_N_DAYS + 1, today.epochDay)
                val n = rh.everyDays!!
                Result(window.filter { it.type == "done" }.sumOf { it.count }, (EVERY_N_DAYS / n).coerceAtLeast(1), window.count { it.type == "skipped" }, 0, window.size, window.size >= MIN_REPORTS, 0, Span.LAST_28)
            }
            else -> {
                val from = today.epochDay - WEEK_DAYS + 1
                val inWindow = between(from, today.epochDay)
                // today counts only once it is reported: an open day is not yet a missed one
                val expectedDays = (from..today.epochDay).filter { d -> RoutineSchedule.appliesOn(r, Day.ofEpochDay(d)) && (d < today.epochDay || withToday.any { it.day == today.toString() }) }
                val byDay = withToday.groupBy { it.day }
                val done = expectedDays.count { d -> byDay[Day.ofEpochDay(d).toString()]?.any { it.type == "done" } == true }
                val skipped = expectedDays.count { d -> byDay[Day.ofEpochDay(d).toString()]?.any { it.type == "skipped" } == true }
                val unreported = expectedDays.count { d -> byDay[Day.ofEpochDay(d).toString()].isNullOrEmpty() }
                Result(done, expectedDays.size, skipped, unreported, inWindow.size, inWindow.size >= MIN_REPORTS && expectedDays.isNotEmpty(), streak(r, today, byDay), Span.LAST_7)
            }
        }
    }

    /** How many expected days in a row, ending with the latest, were done (the data reaches back 35 days). An expected day nobody reported ends it; today only counts when done. */
    private fun streak(r: WorkingSet.Routine, today: Day, byDay: Map<String, List<DayReport>>): Int {
        var n = 0
        var d = today.epochDay
        while (d > today.epochDay - 35) {
            val day = Day.ofEpochDay(d)
            if (RoutineSchedule.appliesOn(r, day)) {
                val done = byDay[day.toString()]?.any { it.type == "done" } == true
                if (done) n++ else if (d != today.epochDay) break
            }
            d--
        }
        return n
    }

    /** What a Today row says under a routine: the result's line, or null when there is no schedule to count against. */
    fun rowLine(r: WorkingSet.Routine, today: Day): String? = of(r, today)?.line()

    /**
     * A review's one block: each routine with a number, then how many had too little data and how many days nobody reported. Null when no routine has a schedule. Used by the weekly numbers of Settings and
     * by the review packs that come with the goals (31/6.4).
     */
    fun reviewLines(routines: List<WorkingSet.Routine>, today: Day): List<String> {
        val results = routines.mapNotNull { r -> of(r, today)?.let { r to it } }
        if (results.isEmpty()) return emptyList()
        val withData = results.filter { it.second.enough }
        val lines = withData.sortedBy { it.first.title }.map { (r, a) -> "${r.title}: ${a.line()}" }
        val few = results.size - withData.size
        val silent = withData.sumOf { it.second.unreported }
        return lines + listOfNotNull(
            if (few > 0) "$few routine${if (few == 1) " has" else "s have"} $NOT_ENOUGH: tick them when you do them" else null,
            if (silent > 0) "$silent expected day${if (silent == 1) "" else "s"} with no report (not counted as missed)" else null,
        )
    }
}
