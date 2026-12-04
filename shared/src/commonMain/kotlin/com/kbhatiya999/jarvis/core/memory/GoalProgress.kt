package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 31/6.3 Progress, pace and benchmarks of the goal ladder: pure functions of the phone's copies, no write, no model. [GoalProgress.of] rolls a goal up (its own measure, else the average of what advances it: child
 * goals, Projects and Routines, the last through [Adherence]); [Pace.of] sets progress against the time that passed; [Benchmarks] are the rung benchmarks of the design as lines for the ladder rows.
 * With no measure and nothing counted the answer is "no measure yet", never a number.
 */
object GoalProgress {
    enum class Basis { MEASURE, PARTS, NONE }

    /** One thing counted under a goal: [fraction] 0 to 1, null when it has no number yet (it is left out of the average). */
    data class Part(val id: String, val kind: String, val title: String, val fraction: Double?)

    data class Result(val fraction: Double?, val basis: Basis, val parts: List<Part>, val measureText: String? = null) {
        val counted: Int get() = parts.count { it.fraction != null }
        val percent: Int? get() = fraction?.let { (it * 100).toInt() }

        /** "12 of 40 km (30%)", "40% from 2 of 3 parts" or [NO_MEASURE]. */
        fun line(): String = when {
            fraction == null -> NO_MEASURE
            basis == Basis.MEASURE -> measureText + " (${percent}%)"
            else -> "$percent% from $counted of ${parts.size} part${if (parts.size == 1) "" else "s"}"
        }
    }

    const val NO_MEASURE = "no measure yet"

    /** How deep goals under goals are followed (a goal ladder has three rungs; a longer chain or a loop is cut). */
    const val MAX_DEPTH = 4

    private fun num(d: Double) = if (d == d.toLong().toDouble()) d.toLong().toString() else (kotlin.math.round(d * 10) / 10).toString()

    /**
     * The goal's progress. When `current_value` and a positive `target_value` exist it is their ratio (a number that should fall is tracked as what has been done, the skill says so); otherwise the average of
     * the [parts] that have a number. [measureText] is "12 of 40 km" for a measure.
     */
    fun of(goal: Goals.Goal, parts: List<Part>): Result {
        val t = goal.targetValue
        val c = goal.currentValue
        if (t != null && c != null && t > 0.0) return Result((c / t).coerceIn(0.0, 1.0), Basis.MEASURE, parts, "${num(c)} of ${num(t)}" + (goal.unit?.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""))
        val known = parts.mapNotNull { it.fraction }
        return if (known.isEmpty()) Result(null, Basis.NONE, parts) else Result(known.average(), Basis.PARTS, parts)
    }

    /** A Project's fraction from the copy: its own `progress`, else done over done plus open, 1 when it is done, null with neither. */
    fun projectFraction(e: CatalogueEntry): Double? {
        if (e.status == "done") return 1.0
        e.progress?.let { return it.coerceIn(0.0, 1.0) }
        val open = e.openTasks
        val done = e.doneTasks
        return if (open != null && done != null && open + done > 0) done.toDouble() / (open + done) else null
    }

    /** A Routine's fraction from its adherence (done of expected), null with too little data. */
    fun routineFraction(r: WorkingSet.Routine?, today: Day): Double? {
        val a = r?.let { Adherence.of(it, today) } ?: return null
        return if (a.enough && a.expected > 0) (a.done.toDouble() / a.expected).coerceIn(0.0, 1.0) else null
    }

    private val ENDED = setOf("dropped", "declined", "lapsed", "cancelled", "revised")

    /** The progress of every goal in [goals], keyed by id: what advances a goal is read from [catalogue] (`advancesIds`), routines from [routines]. Loops and chains over [MAX_DEPTH] are cut. */
    fun all(goals: List<Goals.Goal>, catalogue: List<CatalogueEntry>, routines: List<WorkingSet.Routine>, today: Day): Map<String, Result> {
        val byId = goals.associateBy { it.id }
        val advancing = catalogue.filter { it.advancesIds.isNotEmpty() && it.status !in ENDED && (!it.archived || it.status == "done") }
        val routineById = routines.associateBy { it.id }
        val memo = HashMap<String, Result>()
        fun go(g: Goals.Goal, depth: Int, path: Set<String>): Result {
            memo[g.id]?.let { return it }
            val parts = advancing.filter { g.id in it.advancesIds }.map { e ->
                when {
                    "Goal" in e.kinds -> {
                        val child = byId[e.id]
                        val f = if (child == null || depth >= MAX_DEPTH || e.id in path) null else go(child, depth + 1, path + g.id).fraction
                        Part(e.id, "Goal", e.title, f)
                    }
                    "Routine" in e.kinds -> Part(e.id, "Routine", e.title, routineFraction(routineById[e.id], today))
                    else -> Part(e.id, ParaTree.kindOf(e), e.title, if ("Project" in e.kinds) projectFraction(e) else if (e.status == "done") 1.0 else null)
                }
            }
            return of(g, parts).also { if (depth == 0 || path.isEmpty()) memo[g.id] = it }
        }
        return goals.associate { it.id to go(it, 0, emptySet()) }
    }
}

/** 31/6.3 Pace: progress against the share of the time that has passed between a goal's creation and its target date. Behind or ahead means more than [MARGIN] points away from it. */
object Pace {
    const val MARGIN = 0.15

    enum class Verdict(val word: String) { AHEAD("ahead"), ON_TRACK("on track"), BEHIND("behind"), NONE("") }

    /** [elapsed] is the share of time gone (0 to 1, 1 once the date has passed); [progress] the goal's fraction; [overdue] the date passed and it is not done. */
    data class Result(val verdict: Verdict, val elapsed: Double?, val progress: Double?, val overdue: Boolean = false) {
        /** "behind: 12% done, 40% of the time gone", "no date" or "no measure yet" (never a verdict with a number missing). */
        fun line(): String = when {
            elapsed == null -> "no date"
            progress == null -> GoalProgress.NO_MEASURE
            else -> verdict.word + ": ${(progress * 100).toInt()}% done, ${(elapsed * 100).toInt()}% of the time gone" + if (overdue) ", date passed" else ""
        }
    }

    fun of(progress: Double?, createdMs: Long?, targetMs: Long?, now: Long): Result {
        if (createdMs == null || targetMs == null || targetMs <= createdMs) return Result(Verdict.NONE, null, progress)
        val elapsed = ((now - createdMs).toDouble() / (targetMs - createdMs)).coerceIn(0.0, 1.0)
        if (progress == null) return Result(Verdict.NONE, elapsed, null, now > targetMs)
        val over = now > targetMs && progress < 1.0
        val v = when {
            over -> Verdict.BEHIND
            progress - elapsed > MARGIN -> Verdict.AHEAD
            progress - elapsed < -MARGIN -> Verdict.BEHIND
            else -> Verdict.ON_TRACK
        }
        return Result(v, elapsed, progress, over)
    }

    /** The worst verdict of several (behind beats on track beats ahead), NONE with no verdict at all. */
    fun worst(list: List<Result>): Verdict = list.map { it.verdict }.filter { it != Verdict.NONE }.let { vs -> when { Verdict.BEHIND in vs -> Verdict.BEHIND; Verdict.ON_TRACK in vs -> Verdict.ON_TRACK; Verdict.AHEAD in vs -> Verdict.AHEAD; else -> Verdict.NONE } }
}

/** 31/6.3 The benchmark of each rung as one line and an optional bar fraction ([Ladder] shows them; the numbers come from the copies, never from a model). */
object Benchmarks {
    data class Line(val text: String, val fraction: Double? = null, val pace: Pace.Verdict = Pace.Verdict.NONE)

    /** One goal with its progress and pace, for the Season and Year rows. */
    data class Scored(val goal: Goals.Goal, val progress: GoalProgress.Result, val pace: Pace.Result)

    fun score(goals: List<Goals.Goal>, catalogue: List<CatalogueEntry>, routines: List<WorkingSet.Routine>, today: Day, now: Long): List<Scored> {
        val prog = GoalProgress.all(goals, catalogue, routines, today)
        return goals.map { g -> val p = prog.getValue(g.id); Scored(g, p, Pace.of(p.fraction, g.createdMs, g.targetMs, now)) }
    }

    /** Week: routines done of expected (those with enough data), "not enough data yet" otherwise, and the overloaded days of the plan. */
    fun week(routines: List<WorkingSet.Routine>, today: Day, plan: Lookahead.Plan?): Line {
        val results = routines.mapNotNull { Adherence.of(it, today) }.filter { it.enough && it.expected > 0 }
        val done = results.sumOf { it.done }
        val expected = results.sumOf { it.expected }
        val text = if (expected == 0) "routines: ${Adherence.NOT_ENOUGH}" else "routines $done of $expected"
        val over = plan?.days?.take(Ladder.WEEK_DAYS)?.count { it.overloaded } ?: 0
        return Line(text + if (over > 0) " · $over overloaded day${if (over == 1) "" else "s"}" else "", if (expected == 0) null else (done.toDouble() / expected).coerceIn(0.0, 1.0))
    }

    /** Month: the Projects due within two months that are on track (not overdue, with an open task), at risk, stalled; and Areas never reviewed. */
    fun month(catalogue: List<CatalogueEntry>, now: Long): Line {
        val day = 86_400_000L
        val due = catalogue.filter { !it.archived && "Project" in it.kinds && it.status == "active" && it.dueMs != null && (it.dueMs - now) / day < Ladder.MONTH_DAYS }
        val stalled = due.count { it.openTasks == 0 }
        val overdue = due.count { it.dueMs!! < now }
        val areasNever = catalogue.count { !it.archived && "Area" in it.kinds && it.reviewedMs == null }
        val ok = due.count { it.openTasks != 0 && it.dueMs!! >= now }
        return Line(listOfNotNull("$ok of ${due.size} on track".takeIf { due.isNotEmpty() }, "$stalled stalled".takeIf { stalled > 0 }, "$overdue overdue".takeIf { overdue > 0 }, "$areasNever area${if (areasNever == 1) "" else "s"} never reviewed".takeIf { areasNever > 0 }).joinToString(" · ").ifBlank { "nothing due in two months" }, if (due.isEmpty()) null else ok.toDouble() / due.size)
    }

    /** Season and Year: the goals of the rung with their average progress and worst pace ("2 goals · 40% · behind"). Null when the rung has no goal. */
    fun goals(scored: List<Scored>): Line? {
        if (scored.isEmpty()) return null
        val known = scored.mapNotNull { it.progress.fraction }
        val frac = known.takeIf { it.isNotEmpty() }?.average()
        val pace = Pace.worst(scored.map { it.pace })
        val n = scored.size
        return Line(listOfNotNull("$n goal${if (n == 1) "" else "s"}", frac?.let { "${(it * 100).toInt()}%" } ?: GoalProgress.NO_MEASURE, pace.word.takeIf { it.isNotEmpty() }).joinToString(" · "), frac, pace)
    }

    /** Alignment: how many live Projects and Routines advance a Goal (a check, never a rule). */
    fun alignment(catalogue: List<CatalogueEntry>): Pair<Int, Int> {
        val live = catalogue.filter { !it.archived && it.status == "active" && ("Project" in it.kinds || "Routine" in it.kinds) }
        return live.count { it.advancesIds.isNotEmpty() } to live.size
    }

    /** Direction: the statements (Direction goals), the values, how long since a statement was reviewed, and the alignment. */
    fun direction(goals: List<Goals.Goal>, values: Int, catalogue: List<CatalogueEntry>, describe: (Long) -> String): Line {
        val (aligned, total) = alignment(catalogue)
        val reviewed = goals.mapNotNull { it.reviewedMs }.maxOrNull()
        return Line(listOfNotNull(
            "${goals.size} statement${if (goals.size == 1) "" else "s"}".takeIf { goals.isNotEmpty() }, "$values value${if (values == 1) "" else "s"}".takeIf { values > 0 },
            if (goals.isNotEmpty()) (reviewed?.let { "reviewed ${describe(it)}" } ?: "never reviewed") else null, "alignment $aligned of $total".takeIf { total > 0 && goals.isNotEmpty() },
        ).joinToString(" · "))
    }
}
