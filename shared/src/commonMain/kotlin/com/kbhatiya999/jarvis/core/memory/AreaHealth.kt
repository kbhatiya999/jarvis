package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * Plan 66 (`66/1.2`): Pure Horizon 2 (Areas of Focus & Accountability) diagnostic built strictly
 * from official PARA & GTD structural facts — no synthetic status labels.
 */
object AreaHealth {
    const val DAY_MS = 86_400_000L
    const val DEFAULT_REVIEW_DAYS = 30
    const val MISS_WINDOW_DAYS = 14L
    private val ENDED_STATUSES = setOf("done", "dropped", "declined", "lapsed", "archived", "cancelled", "achieved", "resolved", "revised")
    private val MISS_TYPES = setOf("missed", "skipped")

    data class Entry(
        val id: String,
        val title: String,
        val standard: String?,
        val activeProjects: Int,
        val stalledProjects: Int,
        val activeChecklists: Int,
        val activeNextActions: Int,
        val checklistMisses14d: Int,
        val overdueHardDeadlines: Int,
        val reviewedMs: Long?,
        val reviewDue: Boolean,
        val visibility: String = "normal",
    ) {
        val noActiveProjectsOrChecklists: Boolean get() = activeProjects == 0 && activeChecklists == 0
    }

    data class Report(
        val areas: List<Entry> = emptyList(),
        val areasWithoutProjectsOrChecklists: Int = 0,
        val totalStalledProjects: Int = 0,
        val reviewDueCount: Int = 0,
    )

    private fun isLive(c: CatalogueEntry, now: Long): Boolean {
        if (c.archived || c.visibility == "vault" || c.status in ENDED_STATUSES) return false
        if (Pause.paused(c.status, c.wakeAtMs, now)) return false
        return c.status == null || c.status == "active"
    }

    fun scan(
        catalogue: List<CatalogueEntry>,
        ws: WorkingSet?,
        now: Long,
        dayOf: (Long) -> String,
    ): Report {
        val live = catalogue.filter { !it.archived && it.visibility != "vault" && it.status !in ENDED_STATUSES }
        val areas = live.filter { "Area" in it.kinds }
        if (areas.isEmpty()) return Report()

        val activeItems = live.filter { isLive(it, now) }
        val projects = activeItems.filter { "Project" in it.kinds }
        val routines = activeItems.filter { "Routine" in it.kinds }
        val tasks = activeItems.filter { "Task" in it.kinds }

        val cutoffDay = dayOf(now - MISS_WINDOW_DAYS * DAY_MS)
        val missesByRoutineId = HashMap<String, Int>()
        (ws?.routines.orEmpty() + ws?.ruleRoutines.orEmpty()).distinctBy { it.id }.forEach { r ->
            val misses = r.reports.filter { it.type in MISS_TYPES && it.day >= cutoffDay }.sumOf { it.count.coerceAtLeast(1) }
            if (misses > 0) missesByRoutineId[r.id] = misses
        }

        val overdueHardIds = HashSet<String>()
        activeItems.filter { it.dueKind == "hard" && it.dueMs != null && it.dueMs!! < now }.forEach { overdueHardIds += it.id }
        ws?.deadlines.orEmpty().filter { it.hard && it.dueMs != null && it.dueMs!! < now }.forEach { overdueHardIds += it.id }

        val entries = areas.map { area ->
            val areaProjects = projects.filter { it.servesId == area.id || it.homeId == area.id }
            val projectIds = areaProjects.mapTo(HashSet()) { it.id }
            val areaRoutines = routines.filter { it.homeId == area.id || it.homeId in projectIds }
            val areaTasks = tasks.filter { it.homeId == area.id || it.homeId in projectIds }

            val stalled = areaProjects.count { (it.nextActions ?: it.openTasks ?: 0) == 0 }
            val misses14d = areaRoutines.sumOf { missesByRoutineId[it.id] ?: 0 }
            val overdueHard = (areaProjects + areaRoutines + areaTasks).count { it.id in overdueHardIds }

            val reviewEveryDays = (area.reviewEveryDays ?: DEFAULT_REVIEW_DAYS).coerceAtLeast(1)
            val reviewDue = area.reviewedMs == null || (now - area.reviewedMs!!) > reviewEveryDays * DAY_MS

            Entry(
                id = area.id,
                title = area.title,
                standard = area.standard?.trim()?.takeIf { it.isNotEmpty() },
                activeProjects = areaProjects.size,
                stalledProjects = stalled,
                activeChecklists = areaRoutines.size,
                activeNextActions = areaTasks.size,
                checklistMisses14d = misses14d,
                overdueHardDeadlines = overdueHard,
                reviewedMs = area.reviewedMs,
                reviewDue = reviewDue,
                visibility = area.visibility,
            )
        }.sortedWith(
            compareByDescending<Entry> { it.noActiveProjectsOrChecklists }
                .thenByDescending { it.stalledProjects }
                .thenByDescending { it.checklistMisses14d + it.overdueHardDeadlines }
                .thenBy { it.title.lowercase() },
        )

        return Report(
            areas = entries,
            areasWithoutProjectsOrChecklists = entries.count { it.noActiveProjectsOrChecklists },
            totalStalledProjects = entries.sumOf { it.stalledProjects },
            reviewDueCount = entries.count { it.reviewDue },
        )
    }
}
