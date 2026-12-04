package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry

/**
 * 31/6.5 The day and the brief draw from the ladder. [focus] picks the one item of today that advances a goal (a routine slot still open, else the Project due soonest) and [line] says it in one clause: Today shows
 * it and the morning brief takes it in place of its digest line, so a brief still holds three things at most. [milestones] adds a goal's target date and midpoint to the plan-ahead lookahead through
 * [Lookahead.Input.extraItems] (0 points: a milestone is not work). Pure; no model.
 */
object GoalDay {
    /** The one goal-linked item: what it is, which goal it advances and that goal's rung. */
    data class Focus(val id: String, val title: String, val kind: String, val goalId: String, val goalTitle: String, val rung: String, val atMs: Long?)

    /**
     * The one item for the day, or null. A routine slot open today that advances a live goal comes first (an essential one before the others), then the active Project that advances one with the nearest date (an
     * undated one last). Private items (and a private goal) are left out when [privateAllowed] is false: a brief is spoken.
     */
    fun focus(catalogue: List<CatalogueEntry>, goals: List<Goals.Goal>, slots: List<RoutineSchedule.Slot>, privateAllowed: Boolean = true): Focus? {
        val byId = goals.filter { privateAllowed || it.visibility == "normal" }.associateBy { it.id }
        if (byId.isEmpty()) return null
        val cat = catalogue.filter { privateAllowed || it.visibility == "normal" }.associateBy { it.id }
        fun goalOf(e: CatalogueEntry) = e.advancesIds.firstNotNullOfOrNull { byId[it] }
        slots.filter { it.open && (privateAllowed || it.visibility == "normal") }.sortedWith(compareBy({ !it.essential }, { it.endMs ?: Long.MAX_VALUE }, { it.title })).forEach { s ->
            val e = cat[s.routineId] ?: return@forEach
            goalOf(e)?.let { g -> return Focus(e.id, e.title, "Routine", g.id, g.title, Goals.rungWord(g.rung), s.endMs) }
        }
        return cat.values.filter { "Project" in it.kinds && !it.archived && it.status == "active" && goalOf(it) != null }
            .sortedWith(compareBy({ it.dueMs ?: Long.MAX_VALUE }, { it.title })).firstOrNull()?.let { p -> val g = goalOf(p)!!; Focus(p.id, p.title, "Project", g.id, g.title, Goals.rungWord(g.rung), p.dueMs) }
    }

    /** "for your Season goal “Run a half marathon”: “Long run”, due Sat 7 Dec" (the clause the brief and Today say). */
    fun line(f: Focus, describe: (Long) -> String): String =
        "for your ${f.rung} goal “${f.goalTitle}”: “${f.title}”" + (f.atMs?.let { (if (f.kind == "Project") ", due " else ", by ") + describe(it) } ?: "")

    /** The brief's instruction for the clause: said in one sentence, in place of the digest line (the wake's three-thing limit stays). */
    fun briefClause(f: Focus, describe: (Long) -> String): String = "Goal link, one sentence: today's ${line(f, describe)}."

    /** The goals' milestones as lookahead items: the target date, and the midpoint of a Season goal. Zero points. */
    fun milestones(goals: List<Goals.Goal>, dayOf: (Long) -> Day?): (Day) -> List<Lookahead.Item> {
        val byDay = HashMap<Long, MutableList<Lookahead.Item>>()
        fun add(ms: Long?, id: String, title: String, goalId: String) {
            val d = ms?.let(dayOf) ?: return
            byDay.getOrPut(d.epochDay) { ArrayList() } += Lookahead.Item(Lookahead.ItemKind.MILESTONE, id, title, 0, null, null, goalId)
        }
        goals.forEach { g ->
            add(g.targetMs, "goal:${g.id}:target", "“${g.title}”: its date", g.id)
            if (g.rung == Ladder.SEASON) add(g.midpointMs, "goal:${g.id}:mid", "“${g.title}”: halfway", g.id)
        }
        return { day -> byDay[day.epochDay].orEmpty() }
    }
}
