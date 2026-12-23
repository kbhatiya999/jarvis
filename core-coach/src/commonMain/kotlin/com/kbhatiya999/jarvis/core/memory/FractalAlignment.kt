package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.domain.HardRules
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Small Win #4: Scans `WorkingSet` + `projectedCatalogue()` across horizons (today/week/month/year
 * Wants, Projects, Areas, Tasks, Routines) to surface vertical alignment drift. Pure KMP.
 */
object FractalAlignment {
    private const val DAY_MS = 86_400_000L
    private const val WEEK_STALE_MS = HardRules.STALE_INBOX_DAYS * DAY_MS
    private const val LONG_STALE_MS = HardRules.STALE_WAITING_DAYS * DAY_MS
    private val CLOSED_STATUSES = setOf("done", "dropped", "declined", "lapsed", "archived")
    private val HORIZON_GOALS = setOf("week", "month", "year")

    enum class DriftKind { ORPHAN_EXECUTION, STALLED_HORIZON_GOAL, DAILY_DRIFT }

    data class DriftItem(
        val key: String,
        val driftKind: DriftKind,
        val itemId: String,
        val code: String?,
        val title: String,
        val weight: Int,
        val openingLine: String,
        val contextHint: String,
        val visibility: String = "normal",
        val horizon: String? = null,
    )

    data class Report(
        val items: List<DriftItem>,
        val todayNeedleMovers: Int,
        val todayMaintenanceOnly: Int,
        val topNeedleMover: String?,
    )

    private fun spokenName(title: String, visibility: String): String =
        if (visibility == "normal" && title.isNotBlank()) "“$title”" else "a private item"

    private fun isLive(c: CatalogueEntry, now: Long): Boolean {
        if (c.archived || c.visibility == "vault" || c.status in CLOSED_STATUSES) return false
        if (c.status == "paused" || Pause.paused(c.status, c.wakeAtMs, now)) return false
        return c.status == null || c.status == "active" || (c.status == "waiting" && c.wakeAtMs != null && c.wakeAtMs <= now)
    }

    private fun isNeedleGoalOrProject(c: CatalogueEntry): Boolean =
        "Project" in c.kinds || "Goal" in c.kinds || c.horizon in HORIZON_GOALS

    fun scan(
        catalogue: List<CatalogueEntry>,
        ws: WorkingSet?,
        slots: List<RoutineSchedule.Slot>,
        now: Long,
        startOfDayMs: Long,
    ): Report {
        if (catalogue.isEmpty() && ws == null) return Report(emptyList(), 0, 0, null)
        val live = catalogue.filter { isLive(it, now) }
        val byId = live.associateBy { it.id }
        val out = ArrayList<DriftItem>()

        // 1. ORPHAN_EXECUTION (weight = 50): today/week Tasks or essential Routines with no owning Project or Area.
        live.forEach { c ->
            val isTodayOrWeekTask = "Task" in c.kinds && (c.horizon == "today" || c.horizon == "week" || (c.dueMs != null && c.dueMs <= now + 7 * DAY_MS))
            val isEssentialRoutine = "Routine" in c.kinds && c.essential
            if (!isTodayOrWeekTask && !isEssentialRoutine) return@forEach
            val hasOwner = c.servesId != null || (c.homeId != null && c.homeKind in setOf("Project", "Area"))
            if (hasOwner) return@forEach
            val vis = c.visibility
            val name = spokenName(c.title, vis)
            val what = if (isEssentialRoutine) "essential routine" else "task"
            val line = "Alignment check: $what $name has no owning Project or Area. Which Project or Area does it serve?"
            out += DriftItem(
                key = "${c.id}:${DriftKind.ORPHAN_EXECUTION.name}:${AttentionKind.ALIGNMENT_DRIFT.name}",
                driftKind = DriftKind.ORPHAN_EXECUTION,
                itemId = c.id,
                code = c.code,
                title = c.title,
                weight = 50,
                openingLine = line,
                contextHint = alignmentHint(c.id, c.code, c.title, vis, DriftKind.ORPHAN_EXECUTION, "link its single `[:IN]` / `[:SERVES]` home to the named Project or Area"),
                visibility = vis,
                horizon = c.horizon,
            )
        }

        // 2. STALLED_HORIZON_GOAL: active Project or week/month/year Goal/Want with 0 next actions or stale activity.
        val activeGoals = live.filter { isNeedleGoalOrProject(it) }
        activeGoals.sortedWith(
            compareByDescending<CatalogueEntry> { it.horizon == "week" }
                .thenByDescending { it.criticality }
                .thenBy { it.updatedMs },
        ).forEach { g ->
            val lastMs = maxOf(g.updatedMs, g.stepMs ?: 0L, g.createdMs ?: 0L)
            val staleWindow = if (g.horizon == "week") WEEK_STALE_MS else LONG_STALE_MS
            val isWeekly = g.horizon == "week"
            val noNextAction = "Project" in g.kinds && StalledProjects.isStalled(g, catalogue, now) && (g.nextTask == null)
            val isStale = lastMs > 0L && now - lastMs > staleWindow
            if (!noNextAction && !isStale) return@forEach
            val weight = if (isWeekly) 65 else 50
            val vis = g.visibility
            val name = spokenName(g.title, vis)
            val hLabel = g.horizon ?: if ("Project" in g.kinds) "project" else "goal"
            val reason = when {
                noNextAction -> "has no open next action queued"
                isWeekly -> "has had no movement in over a week"
                else -> "has had no movement in over 2 weeks"
            }
            val line = "Goal drift ($hLabel): $name $reason. Want to schedule a 30-min next step tomorrow, or pause it?"
            out += DriftItem(
                key = "${g.id}:${DriftKind.STALLED_HORIZON_GOAL.name}:${AttentionKind.ALIGNMENT_DRIFT.name}",
                driftKind = DriftKind.STALLED_HORIZON_GOAL,
                itemId = g.id,
                code = g.code,
                title = g.title,
                weight = weight,
                openingLine = line,
                contextHint = alignmentHint(g.id, g.code, g.title, vis, DriftKind.STALLED_HORIZON_GOAL, "create/schedule its concrete next-action Task or pause/re-scope this goal"),
                visibility = vis,
                horizon = g.horizon,
            )
        }

        // 3. DAILY_DRIFT (weight = 65): today's scheduled/completed items advance 0 Projects or week/month goals.
        val todayEntries = live.filter { it.horizon == "today" }
        val doneTitlesToday = ws?.list("outcomes").orEmpty()
            .filter { o ->
                val at = (o["at_ms"] as? JsonPrimitive)?.longOrNull
                val kind = (o["type"] as? JsonPrimitive)?.contentOrNull
                at != null && at >= startOfDayMs && kind == "done"
            }
            .mapNotNull { o -> (o["about"] as? JsonPrimitive)?.contentOrNull }
            .toSet()
        val doneEntriesToday = live.filter { it.title in doneTitlesToday }
        val todayWork = (todayEntries + doneEntriesToday).distinctBy { it.id }

        fun advancesGoal(c: CatalogueEntry): Boolean {
            if (isNeedleGoalOrProject(c)) return true
            if (c.advancesIds.isNotEmpty()) return true
            if (c.homeKind == "Project") return true
            val parent = c.homeId?.let { byId[it] }
            return parent != null && isNeedleGoalOrProject(parent)
        }

        val needleTodayCount = todayWork.count(::advancesGoal) + slots.count { s ->
            s.tied || byId[s.routineId]?.let { it.advancesIds.isNotEmpty() || it.homeKind == "Project" } == true
        }
        val maintCount = (todayWork.size + slots.size - needleTodayCount).coerceAtLeast(0)
        val topMoverEntry = activeGoals.filter { it.visibility == "normal" }.sortedWith(
            compareByDescending<CatalogueEntry> { it.horizon == "week" }
                .thenByDescending { it.horizon == "month" }
                .thenByDescending { it.criticality }
                .thenBy { it.dueMs ?: Long.MAX_VALUE },
        ).firstOrNull()
        val topMoverText = topMoverEntry?.let { g ->
            val next = g.nextTask?.takeIf { it.isNotBlank() }?.let { " -> $it" }.orEmpty()
            "${g.title}$next"
        }

        if (needleTodayCount == 0 && maintCount > 0 && topMoverEntry != null) {
            val moverName = spokenName(topMoverEntry.title, topMoverEntry.visibility)
            val nextStep = topMoverEntry.nextTask?.takeIf { it.isNotBlank() && topMoverEntry.visibility == "normal" }
                ?.let { " (next step: “$it”)" }.orEmpty()
            val line = "Today is all maintenance so far with zero progress on your weekly or monthly goals. Want to block 30 minutes for $moverName$nextStep?"
            out += DriftItem(
                key = "${topMoverEntry.id}:${DriftKind.DAILY_DRIFT.name}:${AttentionKind.ALIGNMENT_DRIFT.name}",
                driftKind = DriftKind.DAILY_DRIFT,
                itemId = topMoverEntry.id,
                code = topMoverEntry.code,
                title = topMoverEntry.title,
                weight = 65,
                openingLine = line,
                contextHint = alignmentHint(topMoverEntry.id, topMoverEntry.code, topMoverEntry.title, topMoverEntry.visibility, DriftKind.DAILY_DRIFT, "schedule a focused today/tomorrow Task advancing this goal or pick which goal moves next"),
                visibility = topMoverEntry.visibility,
                horizon = topMoverEntry.horizon,
            )
        }

        return Report(
            items = out,
            todayNeedleMovers = needleTodayCount,
            todayMaintenanceOnly = if (needleTodayCount == 0) maintCount else 0,
            topNeedleMover = topMoverText,
        )
    }

    fun morningSummary(
        catalogue: List<CatalogueEntry>,
        ws: WorkingSet?,
        slots: List<RoutineSchedule.Slot>,
        now: Long,
        startOfDayMs: Long,
    ): String? {
        val report = scan(catalogue, ws, slots, now, startOfDayMs)
        val mover = report.topNeedleMover ?: return null
        return "FRACTAL ALIGNMENT (NEEDLE-MOVER): Top week/month needle-mover to advance today alongside your essentials: $mover."
    }

    fun eveningSummary(
        catalogue: List<CatalogueEntry>,
        ws: WorkingSet?,
        slots: List<RoutineSchedule.Slot>,
        now: Long,
        startOfDayMs: Long,
    ): String? {
        val report = scan(catalogue, ws, slots, now, startOfDayMs)
        if (report.todayNeedleMovers > 0) {
            val top = report.topNeedleMover?.let { " Top goal in play: $it." }.orEmpty()
            return "FRACTAL ALIGNMENT AUDIT: Today moved ${report.todayNeedleMovers} Project/goal needle-mover(s).$top Lock tomorrow's first needle-mover step."
        }
        if (report.topNeedleMover != null) {
            return "FRACTAL ALIGNMENT AUDIT: Today drifted into pure maintenance (${report.todayMaintenanceOnly} chore/routine item(s), 0 week/month goal progress). Call that out constructively and schedule tomorrow's first step for ${report.topNeedleMover}."
        }
        return null
    }

    private fun alignmentHint(
        itemId: String,
        code: String?,
        title: String,
        visibility: String,
        driftKind: DriftKind,
        actionDesc: String,
    ): String {
        val ref = buildString {
            if (!code.isNullOrBlank()) append("$code ")
            append("id=$itemId")
            if (visibility == "normal" && title.isNotBlank()) append(" (“$title”)")
        }
        return "ATTENTION COACH (ALIGNMENT_DRIFT:${driftKind.name}) for $ref: " +
            "Goal: $actionDesc. " +
            "As soon as the user states how to link, schedule, unblock, or pause it (or names a nuanced condition), " +
            "do NOT stall in consult_mind—immediately say briefly \"Got it, opening Gemini now to update that.\" " +
            "and call hand_to_gemini(topic=\"[${driftKind.name}] <their exact project/Area link, schedule time, next action, or pause/re-scope decision>\", confirmed=\"true\"), then call end_conversation."
    }
}
