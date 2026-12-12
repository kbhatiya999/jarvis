package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 30/4.4 Plans nobody raised lapse on the phone. A pending step that is past its window ([Intention.windowEndMs]), or, when it has no window, past its time plus [GRACE_MS], can no longer be raised in a way
 * that helps: the planner would only say it late. The reducer marks it lapsed on the phone's copy and the phone shows it nowhere (not on Today, not in the planner, not in the prompt text).
 *
 * A step of an item with a hard deadline is not lapsed quietly: the deadline is still ahead, or just behind, and still needs the person. It is returned in [Result.forClimb] and stays in the plan; 30/4.2
 * ([Climb.cards]) puts it on Today and the morning brief asks about a passed one.
 *
 * Pure: facts in, a [Result] out. Nothing is written to the graph. Telling Gemini that a step lapsed (a `lapsed` change, 29/2.4F) waits for 30/7.3; [Sink] is the seam: whatever receives [Result.lapsed] there
 * sends it, and today the phone only keeps the ids ([Memory.lapsedMoves]).
 */
object PlanReducer {
    /** A step with no window lapses this long after its time. */
    const val GRACE_MS = 24 * 3_600_000L

    /** A step that lapsed: its Move (null for a step the phone made up, `phone:<id>`), the item and the time it was due. */
    data class Lapse(val moveId: String?, val aboutId: String, val dueMs: Long, val windowEndMs: Long?)

    /** [live] is the plan without the lapsed steps; [lapsed] what was removed; [forClimb] the item ids of hard deadlines whose step is past its window (kept in [live]). */
    data class Result(val live: List<Intention>, val lapsed: List<Lapse>, val forClimb: Set<String>)

    /** The seam for 30/7.3: told which steps lapsed, once each. The default does nothing. */
    fun interface Sink { fun lapsed(list: List<Lapse>) }

    /** True when [i] is past its window, past a hard deadline cutoff [hardDueMs], or past its time plus [GRACE_MS] with no window. */
    fun isLapsed(i: Intention, now: Long, hardDueMs: Long? = null): Boolean = when {
        i.windowEndMs != null -> now > i.windowEndMs!!
        hardDueMs != null -> now > hardDueMs
        else -> now > i.dueMs + GRACE_MS
    }

    fun reduce(plan: List<Intention>, deadlines: List<WorkingSet.Deadline>, now: Long): Result {
        val hard = deadlines.filter { it.hard }.map { it.id }.toSet()
        val hardDueById = deadlines.filter { it.hard && it.dueMs != null }.associate { it.id to it.dueMs!! }
        val live = ArrayList<Intention>(); val lapsed = ArrayList<Lapse>(); val climb = LinkedHashSet<String>()
        for (i in plan) {
            val past = isLapsed(i, now, hardDueById[i.aboutId])
            when {
                !past -> live += i
                i.aboutId in hard && i.action != "remind" -> { live += i; climb += i.aboutId }
                else -> lapsed += Lapse(i.moveId, i.aboutId, i.dueMs, i.windowEndMs ?: hardDueById[i.aboutId])
            }
        }
        return Result(live, lapsed, climb)
    }

    /** The working set with the lapsed steps taken out (the phone's copy; the graph is not touched). */
    fun apply(ws: WorkingSet, now: Long): Pair<WorkingSet, Result> {
        val r = reduce(ws.intentions, ws.deadlines, now)
        return (if (r.lapsed.isEmpty()) ws else ws.copy(intentions = r.live)) to r
    }
}
