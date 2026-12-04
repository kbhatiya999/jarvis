package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 31/6.1 The goal ladder as a view of what exists: six rungs (Direction, Year, Season, Month, Week, Today), one line each, filled from the phone's own copies and nothing stored: today's items, the next
 * week's load and deadlines, dated Projects by how far away they are, and the `value` Principles. No new kind, no skill change, no write. [of] returns them top-down for [ParaTree.Tree.goals]; 6.2 will store
 * real Goals and 6.3 add progress and pace, replacing a rung's summary, not the shape (a [ParaTree.GoalRung] has a key, a title, a summary and where a tap goes).
 */
object Ladder {
    const val DIRECTION = "direction"
    const val YEAR = "year"
    const val SEASON = "season"
    const val MONTH = "month"
    const val WEEK = "week"
    const val TODAY = "today"

    /** The windows, in days from now: a Project due inside [MONTH_DAYS] is the Month rung (two months, as page 31 says), up to [SEASON_DAYS] the Season (about six months), beyond it the Year rung (up to three years). */
    const val MONTH_DAYS = 62
    const val SEASON_DAYS = 200
    const val YEAR_DAYS = 1100
    const val WEEK_DAYS = 7
    private const val DAY_MS = 86_400_000L

    /** Where a tap on a rung goes: `today`, `plan` (Plan ahead), or null (nothing to open). */
    object Opens { const val TODAY = "today"; const val PLAN = "plan" }

    /**
     * The six rungs, Direction first. [plan] is the lookahead from today (null before the horizon was read: Today and Week then say so), [urgentToday] the count of urgent deadlines (the working set's, urgency 2
     * or more), [dayName] writes a day ("Thu 5 Dec"). Private items are left out when [privateAllowed] is false.
     */
    fun of(catalogue: List<CatalogueEntry>, plan: Lookahead.Plan?, now: Long, urgentToday: Int, dayName: (Day) -> String = { it.toString() }, privateAllowed: Boolean = true,
        /** 31/6.3 The routines (for progress and the Week benchmark) and the local day; without them the rungs read as before. */
        routines: List<WorkingSet.Routine> = emptyList(), todayDay: Day? = null,
    ): List<ParaTree.GoalRung> {
        val cat = catalogue.filter { privateAllowed || it.visibility == "normal" }
        val projects = cat.filter { !it.archived && "Project" in it.kinds && it.status == "active" }
        val dated = projects.filter { it.dueMs != null }
        fun inside(from: Int, to: Int) = dated.filter { val d = (it.dueMs!! - now) / DAY_MS; d >= from && d < to }
        val overdue = dated.filter { it.dueMs!! < now }
        val month = inside(0, MONTH_DAYS)
        val season = inside(MONTH_DAYS, SEASON_DAYS)
        val year = inside(SEASON_DAYS, YEAR_DAYS)
        val undated = projects.count { it.dueMs == null }
        val atRisk = month.count { p -> Urgency.of(Urgency.Due(p.dueMs, p.dueKind == "hard", p.leadDays, p.criticality, p.essential), now) >= 2 || p.openTasks == 0 }
        val values = cat.filter { !it.archived && "Principle" in it.kinds && it.principleKind == "value" && it.status !in setOf("dropped", "done") }

        fun plural(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"
        val today = plan?.days?.firstOrNull()
        val week = plan?.days?.take(WEEK_DAYS).orEmpty()
        // 31/6.2 and 6.3 the stored goals: a rung that has some says so with progress and pace; one that has none reads as before
        val goals = Goals.of(cat)
        val day0 = todayDay ?: Day.ofEpochDay(now.floorDiv(DAY_MS))
        val scored = Benchmarks.score(goals, cat, routines, day0, now)
        fun scoredOf(rung: String) = scored.filter { it.goal.rung == rung }
        fun goalRung(key: String, title: String, projectsText: String): ParaTree.GoalRung {
            val line = Benchmarks.goals(scoredOf(key)) ?: return ParaTree.GoalRung(key, title, projectsText)
            return ParaTree.GoalRung(key, title, line.text + (" · $projectsText".takeIf { year.isNotEmpty() && key == YEAR || season.isNotEmpty() && key == SEASON } ?: ""), null, line.fraction, line.pace.word.ifEmpty { null })
        }
        val directionGoals = goals.filter { it.rung == DIRECTION }
        val directionText = if (values.isEmpty()) "no values written down yet" else plural(values.size, "value") + " you wrote down" + (values.maxOfOrNull { it.updatedMs }?.takeIf { it > 0 }?.let { ", last changed ${dayNameOf(it, dayName)}" } ?: "")
        val weekLine = Benchmarks.week(routines, day0, plan).takeIf { routines.any { Adherence.countable(it) } }
        return listOf(
            ParaTree.GoalRung(DIRECTION, "Direction", if (directionGoals.isEmpty()) directionText else Benchmarks.direction(directionGoals, values.size, cat) { dayNameOf(it, dayName) }.text),
            goalRung(YEAR, "Year", if (year.isEmpty()) "no project is dated this far" else plural(year.size, "project") + " due, the first " + dayNameOf(year.minOf { it.dueMs!! }, dayName)),
            goalRung(SEASON, "Season", if (season.isEmpty()) "no project is dated this far" else plural(season.size, "project") + " due, the first " + dayNameOf(season.minOf { it.dueMs!! }, dayName)),
            ParaTree.GoalRung(
                MONTH, "Month",
                listOfNotNull(
                    if (month.isEmpty()) "no project due in two months" else plural(month.size, "project") + " due" + (", $atRisk at risk".takeIf { atRisk > 0 } ?: ""),
                    "${overdue.size} overdue".takeIf { overdue.isNotEmpty() }, "$undated with no date".takeIf { undated > 0 },
                ).joinToString(" · "), Opens.PLAN, Benchmarks.month(cat, now).fraction,
            ),
            ParaTree.GoalRung(
                WEEK, "Week",
                if (plan == null) "not read yet" else listOf(
                    plural(week.sumOf { it.count(Lookahead.ItemKind.DEADLINE) + it.count(Lookahead.ItemKind.OVERDUE) }, "deadline"), plural(week.sumOf { it.count(Lookahead.ItemKind.STEP) }, "step"),
                    "load ${week.sumOf { it.load }} of ${week.sumOf { it.cap }}", plural(week.count { it.overloaded }, "overloaded day").takeIf { week.any { it.overloaded } }, weekLine?.text,
                ).filterNotNull().joinToString(" · "), Opens.PLAN, weekLine?.fraction,
            ),
            ParaTree.GoalRung(
                TODAY, "Today",
                if (today == null) "the plan for today" else listOfNotNull("$urgentToday urgent".takeIf { urgentToday > 0 }, plural(today.count(Lookahead.ItemKind.SLOT), "slot"), "load ${today.load} of ${today.cap}").joinToString(" · "), Opens.TODAY,
            ),
        )
    }

    /** 31/6.2 and 6.3 The stored goals as Structure rows, Direction first: each with its progress, pace and the goal above it. */
    fun rows(catalogue: List<CatalogueEntry>, routines: List<WorkingSet.Routine>, todayDay: Day, now: Long, privateAllowed: Boolean = true): List<ParaTree.GoalRow> {
        val cat = catalogue.filter { privateAllowed || it.visibility == "normal" }
        val byId = Goals.of(cat).associateBy { it.id }
        return Benchmarks.score(byId.values.toList(), cat, routines, todayDay, now).map { s ->
            val g = s.goal
            ParaTree.GoalRow(
                g.id, g.title, g.rung, g.level?.phrase ?: "no horizon", g.status, s.progress.line(), s.pace.takeIf { s.progress.fraction != null && it.elapsed != null }?.line().orEmpty(), g.targetMs,
                g.parentIds.firstNotNullOfOrNull { byId[it]?.title }, g.reviewedMs, cat.count { g.id in it.advancesIds && !it.archived && it.status !in setOf("done", "dropped") }, s.progress.fraction, g.visibility, g.status == "paused",
            )
        }
    }

    /** A day's name from an instant, through the same day writer the screen uses (UTC day when the caller has no zone). */
    private fun dayNameOf(ms: Long, dayName: (Day) -> String) = dayName(Day.ofEpochDay(ms.floorDiv(DAY_MS)))
}
