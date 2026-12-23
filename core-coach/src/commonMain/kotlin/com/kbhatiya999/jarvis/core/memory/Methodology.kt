package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 41/2.2 Pure methodology helpers for GTD (contexts & waiting for), Eisenhower (Importance × Urgency quadrants), BuJo (Day Close), and GTD/CCAR Guided Weekly Review.
 * Shared `commonMain`, zero Android imports, zero model calls.
 */
object Eisenhower {
    enum class Quadrant(val code: String, val title: String, val rule: String) {
        Q1("Q1", "Do now", "Important & urgent"),
        Q2("Q2", "Schedule", "Important, not urgent"),
        Q3("Q3", "Quick / delegate", "Urgent, low importance"),
        Q4("Q4", "Someday / drop", "Low importance & urgency"),
    }

    fun of(criticality: Int, urgency: Int): Quadrant {
        val important = criticality >= 2
        val urgent = urgency >= 2
        return when {
            important && urgent -> Quadrant.Q1
            important -> Quadrant.Q2
            urgent -> Quadrant.Q3
            else -> Quadrant.Q4
        }
    }

    /** Short badge for Today rows: Q1 and Q2 stand out; low-criticality items stay uncluttered. */
    fun badge(criticality: Int, urgency: Int): String? = when (of(criticality, urgency)) {
        Quadrant.Q1 -> "Q1 · Do now"
        Quadrant.Q2 -> "Q2 · Important"
        else -> null
    }
}

enum class GtdContext(val wire: String?, val label: String) {
    ALL(null, "All"),
    DESK("desk", "@desk"),
    HOME("home", "@home"),
    CALLS("calls", "@calls"),
    ERRANDS("errands", "@errands"),
    ANYWHERE("anywhere", "@anywhere");

    fun matches(fit: String?): Boolean = wire == null || fit.isNullOrBlank() || fit.equals(wire, ignoreCase = true) || fit.equals("anywhere", ignoreCase = true)
}

object DayClose {
    data class Summary(
        val routinesDone: Int,
        val routinesTotal: Int,
        val doneToday: List<String>,
        val slipped: List<WorkingSet.Deadline>,
        val dueFollowUps: List<WorkingSet.WaitingFor>,
        val openTodayPicks: List<WorkingSet.Deadline> = emptyList(),
    ) {
        val hasContent get() = routinesTotal > 0 || doneToday.isNotEmpty() || slipped.isNotEmpty() || openTodayPicks.isNotEmpty() || dueFollowUps.isNotEmpty()
        fun headline(): String = buildString {
            if (routinesTotal > 0) append("Routines: $routinesDone of $routinesTotal done")
            if (doneToday.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append("${doneToday.size} completed today")
            }
            if (openTodayPicks.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append("${openTodayPicks.size} open today")
            }
            if (slipped.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append("${slipped.size} slipped")
            }
            if (isEmpty()) append("Nothing scheduled today")
        }
    }

    fun build(ws: WorkingSet, routinesToday: List<WorkingSet.Routine>, now: Long, startOfDayMs: Long): Summary {
        val routinesDone = routinesToday.count { it.reported == "done" }
        val doneToday = ws.list("outcomes")
            .filter { it.longOrNull("at_ms")?.let { at -> at >= startOfDayMs } == true && it.strOrNull("type") == "done" }
            .mapNotNull { it.strOrNull("about") }
            .distinct()
        val slipped = ws.deadlines.filter { it.hard && it.dueMs != null && it.dueMs < now }
        val slippedIds = slipped.mapTo(HashSet()) { it.id }
        val openTodayPicks = ws.deadlines.filter { it.horizon == "today" && it.title !in doneToday && it.id !in slippedIds && !NowPicker.isStaleUndatedNudge(it, now) }
        val dueFollowUps = ws.waitingFor.filter { it.wakeMs != null && it.wakeMs <= now }
        return Summary(routinesDone, routinesToday.size, doneToday, slipped, dueFollowUps, openTodayPicks)
    }

    /**
     * 42/3.3 Concise EVENING wrap prompt context listing today's wins, unclosed `today` focus picks, slipped deadlines, due follow-ups,
     * and guilt-free transition instructions (`Tomorrow`, `Week`, or `Future` via `set_horizon` / `postpone`).
     * Returns null when there is neither day-close content nor a [reviewLine].
     */
    fun promptLine(summary: Summary?, reviewLine: String? = null): String? {
        if (summary?.hasContent != true && reviewLine.isNullOrBlank()) return null
        val parts = ArrayList<String>()
        if (summary != null) {
            if (summary.routinesTotal > 0) parts += "Routines today: ${summary.routinesDone} of ${summary.routinesTotal} done."
            if (summary.doneToday.isNotEmpty()) {
                parts += "Completed today: ${summary.doneToday.take(5).joinToString("; ") { "\"$it\"" }}."
            }
            val openVisible = summary.openTodayPicks.filter { it.visibility == "normal" }
            if (openVisible.isNotEmpty()) {
                parts += "Still open from today's picks: ${openVisible.take(5).joinToString("; ") { "\"${it.title}\" (id ${it.id})" }}."
            } else if (summary.openTodayPicks.isNotEmpty()) {
                parts += "${summary.openTodayPicks.size} private focus item(s) still open today."
            }
            val slippedVisible = summary.slipped.filter { it.visibility == "normal" }
            if (slippedVisible.isNotEmpty()) {
                parts += "Slipped deadlines: ${slippedVisible.take(5).joinToString("; ") { "\"${it.title}\" (id ${it.id})" }}."
            } else if (summary.slipped.isNotEmpty()) {
                parts += "${summary.slipped.size} private deadline(s) slipped."
            }
            val followVisible = summary.dueFollowUps.filter { it.visibility == "normal" }
            if (followVisible.isNotEmpty()) {
                parts += "Follow-ups due: ${followVisible.take(4).joinToString("; ") { "\"${it.title}\"" }}."
            }
            if (summary.openTodayPicks.isNotEmpty() || summary.slipped.isNotEmpty()) {
                parts += "Offer guilt-free closure: celebrate wins first, then ask if they want to move unfinished items to Tomorrow, Week, or Future log (use set_horizon or postpone)."
            } else if (summary.hasContent) {
                parts += "Celebrate today's progress warmly and close the day without pressure."
            }
        }
        if (!reviewLine.isNullOrBlank()) parts += reviewLine.trim()
        return parts.joinToString(" ").ifBlank { null }
    }

    /**
     * 42/3.3 Deterministic offline/429 EVENING wrap copy (warm win summary, remaining/slipped items with guilt-free Tomorrow/Week/Future offer,
     * and optional [reviewLine]), or null when there is nothing to wrap up.
     */
    fun fallbackText(summary: Summary?, reviewLine: String? = null): String? {
        if (summary?.hasContent != true && reviewLine.isNullOrBlank()) return null
        val parts = ArrayList<String>()
        if (summary != null) {
            val wins = buildList {
                if (summary.routinesTotal > 0) add("${summary.routinesDone} of ${summary.routinesTotal} routines done")
                if (summary.doneToday.isNotEmpty()) {
                    val label = if (summary.doneToday.size == 1) "1 task completed" else "${summary.doneToday.size} tasks completed"
                    add("$label (${summary.doneToday.take(3).joinToString(", ")})")
                }
            }
            if (wins.isNotEmpty()) parts += "Nice work today: ${wins.joinToString(", ")}."
            val openVisible = summary.openTodayPicks.filter { it.visibility == "normal" }
            val slippedVisible = summary.slipped.filter { it.visibility == "normal" }
            val remaining = (openVisible + slippedVisible).distinctBy { it.id }
            if (remaining.isNotEmpty()) {
                val listed = remaining.take(3).joinToString(", ") { "\"${it.title}\"" } + if (remaining.size > 3) " (+${remaining.size - 3} more)" else ""
                parts += "Still open: $listed. No guilt — want to move any to Tomorrow, Week, or Future?"
            } else if (summary.openTodayPicks.isNotEmpty() || summary.slipped.isNotEmpty()) {
                parts += "A few private items are still open. No guilt — want to move any to Tomorrow, Week, or Future?"
            }
            val followVisible = summary.dueFollowUps.filter { it.visibility == "normal" }
            if (followVisible.isNotEmpty()) {
                parts += "Follow-ups due: ${followVisible.take(2).joinToString(", ") { "\"${it.title}\"" }}."
            }
        }
        if (!reviewLine.isNullOrBlank()) parts += reviewLine.trim()
        return parts.joinToString(" ").ifBlank { null }
    }

    private fun kotlinx.serialization.json.JsonObject.strOrNull(k: String): String? =
        (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
    private fun kotlinx.serialization.json.JsonObject.longOrNull(k: String): Long? =
        strOrNull(k)?.toLongOrNull()
}

object WeeklyReviewPack {
    data class Step(val key: String, val title: String, val summary: String, val detail: String)

    data class Input(
        val capturesWaiting: Int,
        val unsortedRaw: Int,
        val unsortedInbox: Int,
        val decideOpen: Int,
        val activeProjects: Int,
        val healthIssues: Int,
        val waitingForCount: Int,
        val overloadedDays: Int,
        val migratingCount: Int,
    )

    fun steps(i: Input): List<Step> = listOf(
        Step(
            "capture",
            "1. Capture",
            "${i.capturesWaiting} talks, ${i.unsortedRaw + i.unsortedInbox} unsorted",
            "Check your inbox is empty before sorting. Hand over on the Gemini tab so every note and talk is filed.",
        ),
        Step(
            "clarify",
            "2. Clarify",
            "${i.decideOpen} items in Decide",
            "Decide what each open item really is: next action (Task), Project with a finish line, Waiting For, or Someday/Maybe (future).",
        ),
        Step(
            "organise",
            "3. Organise",
            "${i.activeProjects} of ${ParaHealth.ACTIVE_PROJECT_CAP} projects · ${i.healthIssues} health flags · ${i.waitingForCount} waiting for",
            "Keep at most ${ParaHealth.ACTIVE_PROJECT_CAP} active Projects (move paused ones to Archive). Fix unhomed items and follow up on Waiting For.",
        ),
        Step(
            "reflect",
            "4. Reflect",
            "${i.overloadedDays} overloaded days · ${i.migratingCount} pushed back 3+ times",
            "Look two weeks ahead to rebalance overload. For items pushed back 3+ times: keep, schedule for later, or drop.",
        ),
        Step(
            "engage",
            "5. Engage",
            "Pick up to 3 focus outcomes",
            "Queue the review pack for Gemini to pick your top 3 focus outcomes for the coming week and record the review.",
        ),
    )
}
