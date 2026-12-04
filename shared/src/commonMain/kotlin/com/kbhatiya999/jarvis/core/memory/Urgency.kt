package com.kbhatiya999.jarvis.core.memory

/**
 * 30/2.1 How urgent a deadline is, and whether it is slipping, as pure functions on facts the phone already reads. Before this the app dropped `lead_days` and `criticality` and had no way to
 * compare two deadlines; the speak policy gate (30/3.1) and Today both order and test by what is here.
 *
 * Urgency is a level from 0 to 3, computed (never chosen, 29/2.1F):
 * - 0 nothing is asked of the person yet (no time, or the time is beyond its lead);
 * - 1 a soft deadline in its lead time or past;
 * - 2 a hard deadline in its lead time (the skill's SLIPPING window);
 * - 3 a hard deadline past or due within a day (whatever its lead).
 * A criticality of 2 or more, or an essential item, raises a level 1 or above by one (never past 3).
 */
object Urgency {
    const val MAX = 3
    private const val DAY_MS = 86_400_000L

    /** What the level is computed from: the want's own fields (`due_at`, `due_kind = 'hard'`, `lead_days`, `criticality`, `essential`). A missing `lead_days` is 0, as in the skill. */
    data class Due(val dueMs: Long?, val hard: Boolean, val leadDays: Int? = null, val criticality: Int = 0, val essential: Boolean = false)

    /** The skill's own test: now is at or after `due_at - lead_days` days (a past deadline always is). False with no time. */
    fun inLead(d: Due, now: Long): Boolean = d.dueMs != null && now >= d.dueMs - (d.leadDays ?: 0).coerceAtLeast(0) * DAY_MS

    fun overdue(d: Due, now: Long): Boolean = d.dueMs != null && d.dueMs < now

    fun of(d: Due, now: Long): Int {
        val due = d.dueMs ?: return 0
        val base = when {
            d.hard && due <= now + DAY_MS -> 3 // a hard deadline within a day is urgent whatever its lead
            !inLead(d, now) -> return 0
            d.hard -> 2
            else -> 1
        }
        val raised = if (d.criticality >= 2 || d.essential) base + 1 else base
        return raised.coerceAtMost(MAX)
    }

    /** Most urgent first; among equals the nearest time, then the title, so the order never flickers. */
    fun <T> order(items: List<T>, now: Long, due: (T) -> Due, title: (T) -> String): List<T> =
        items.sortedWith(compareByDescending<T> { of(due(it), now) }.thenByDescending { due(it).criticality }.thenBy { due(it).dueMs ?: Long.MAX_VALUE }.thenBy { title(it) })
}

/**
 * 30/2.1 The skill's SLIPPING query as code: a hard deadline in its lead time with no step planned. The conditions are those of the skill's line ([SkillParts.Q_SLIPPING]; a test compares the two):
 * hard, `now >= due_at - lead_days`, `next_nudge_at` empty or past, and no Move about it that is not a `hold`, is due now or earlier (or has no time) and was made in the last day.
 */
object Slipping {
    /** A Move about the deadline, as far as the test needs it: its action, when it is due (null: no time) and when it was made. */
    data class Step(val action: String, val dueMs: Long?, val madeMs: Long)

    /** What is planned for the deadline: the want's `next_nudge_at` and the Moves about it made in the last day or so (older ones never count). */
    data class Plan(val nextNudgeMs: Long? = null, val steps: List<Step> = emptyList())

    private const val DAY_MS = 86_400_000L

    /** The plan's name for it, `Slipping.is`: a keyword in Kotlin, so it is written with backticks; [isSlipping] is the same function. */
    fun `is`(d: Urgency.Due, plan: Plan, now: Long): Boolean = isSlipping(d, plan, now)

    fun isSlipping(d: Urgency.Due, plan: Plan, now: Long): Boolean {
        if (!d.hard || !Urgency.inLead(d, now)) return false
        if (plan.nextNudgeMs != null && plan.nextNudgeMs > now) return false
        val stepped = plan.steps.any { it.action != "hold" && (it.dueMs == null || it.dueMs <= now) && it.madeMs >= now - DAY_MS }
        return !stepped
    }

    /** The conditions of the skill's SLIPPING line, from `MATCH` to before `RETURN`, with the zone filled in (an instant does not depend on it): what the live checks run (30/2.2). */
    fun cypherMatch(): String = SkillParts.Q_SLIPPING.text.substringAfter("SLIPPING: ").substringBefore(" RETURN ").replace("{{TZ}}", "'UTC'")
}
