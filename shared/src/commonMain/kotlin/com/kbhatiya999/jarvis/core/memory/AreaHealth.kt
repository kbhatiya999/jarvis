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
    const val QUIET_DAYS = 14L
    private val ENDED_STATUSES = setOf("done", "dropped", "declined", "lapsed", "archived", "cancelled", "achieved", "resolved", "revised")
    private val MISS_TYPES = setOf("missed", "skipped")

    enum class AreaTone { RED, AMBER, GREEN }

    /** 86/1.5 Pure phone-computed health colour and short reason for one Area. */
    data class AreaStatus(
        val id: String,
        val title: String,
        val tone: AreaTone,
        val reason: String,
        val projectCount: Int,
        val nextActionCount: Int,
        val missedHardDeadlines: Int,
        val stalledProjects: Int,
        val quietOk: Boolean,
        val lastActivityMs: Long,
        val reviewedMs: Long?,
        val standard: String?,
        val visibility: String = "normal",
    )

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

    /**
     * 86/1.5 Pure `commonMain` status dot evaluation for Areas:
     * - RED: an active/waiting hard deadline in the area is missed (`dueMs < startOfTodayMs`) and not renegotiated.
     * - AMBER: an active project in the area has no next action, OR nothing was added/changed/done in the area
     *   for 14 days unless `Area.quiet_ok` is true.
     * - GREEN: otherwise.
     */
    fun evaluateStatuses(
        catalogue: List<CatalogueEntry>,
        ws: WorkingSet?,
        nowMs: Long,
        startOfTodayMs: Long,
        localActivityMsById: Map<String, Long> = emptyMap(),
    ): List<AreaStatus> {
        val nonVault = catalogue.filter { it.visibility != "vault" }
        val live = nonVault.filter { !it.archived }
        val areas = live.filter { "Area" in it.kinds && it.status !in ENDED_STATUSES }
        if (areas.isEmpty()) return emptyList()

        val wsDeadlinesById = ws?.deadlines.orEmpty().associateBy { it.id }
        val quietCutoffMs = nowMs - QUIET_DAYS * DAY_MS

        return areas.map { area ->
            val allAreaProjects = nonVault.filter { "Project" in it.kinds && (it.servesId == area.id || it.homeId == area.id) }
            val allProjectIds = allAreaProjects.mapTo(HashSet()) { it.id }
            val openProjects = allAreaProjects.filter {
                !it.archived && it.status in listOf(null, "active", "waiting") && !Pause.paused(it.status, it.wakeAtMs, nowMs)
            }
            val activeProjects = openProjects.filter { it.status == null || it.status == "active" }

            val liveAreaItems = live.filter {
                it.id in allProjectIds || it.homeId == area.id || it.homeId in allProjectIds
            }

            // Red: hard deadline missed (< startOfTodayMs) and not renegotiated (not done/dropped/paused/parked/future).
            val missedHardCount = liveAreaItems.count { item ->
                if ("Task" !in item.kinds && "Project" !in item.kinds) return@count false
                if (item.status !in listOf(null, "active", "waiting")) return@count false
                if (Pause.paused(item.status, item.wakeAtMs, nowMs)) return@count false
                if (item.parkedUntilMs != null && item.parkedUntilMs!! > nowMs) return@count false
                val wsDl = wsDeadlinesById[item.id]
                val hard = wsDl?.hard ?: (item.dueKind == "hard")
                val dueMs = wsDl?.dueMs ?: item.dueMs
                val horizon = wsDl?.horizon ?: item.horizon
                hard && dueMs != null && dueMs < startOfTodayMs && horizon != "future"
            }

            // Amber 1: active project with no next action.
            val stalledCount = activeProjects.count { p ->
                val hasChildNext = live.any { child ->
                    child.homeId == p.id &&
                        ("Task" in child.kinds || "Routine" in child.kinds) &&
                        child.status in listOf(null, "active", "waiting") &&
                        !Pause.paused(child.status, child.wakeAtMs, nowMs)
                }
                val count = p.nextActions ?: p.openTasks
                if (count != null) count <= 0 && !hasChildNext else !hasChildNext
            }

            val nextActionCount = liveAreaItems.count { item ->
                "Task" in item.kinds &&
                    item.status in listOf(null, "active") &&
                    item.horizon != "future" &&
                    !Pause.paused(item.status, item.wakeAtMs, nowMs)
            }

            // Amber 2: nothing added, changed, or done for 14 days unless Area.quiet_ok.
            val areaActivityItems = nonVault.filter {
                it.id == area.id || it.id in allProjectIds || it.homeId == area.id || it.homeId in allProjectIds
            }
            val latestMs = areaActivityItems.maxOfOrNull { item ->
                maxOf(
                    item.updatedMs,
                    item.createdMs ?: 0L,
                    item.reviewedMs ?: 0L,
                    localActivityMsById[item.id] ?: 0L,
                )
            } ?: 0L
            val quiet14d = !area.quietOk && latestMs < quietCutoffMs

            val (tone, reason) = when {
                missedHardCount > 0 -> AreaTone.RED to (
                    if (missedHardCount == 1) "1 missed hard deadline"
                    else "$missedHardCount missed hard deadlines"
                    )
                stalledCount > 0 && quiet14d -> AreaTone.AMBER to (
                    if (stalledCount == 1) "1 project needs a next action · quiet 14d+"
                    else "$stalledCount projects need next actions · quiet 14d+"
                    )
                stalledCount > 0 -> AreaTone.AMBER to (
                    if (stalledCount == 1) "1 project with no next action"
                    else "$stalledCount projects with no next action"
                    )
                quiet14d -> AreaTone.AMBER to "Nothing changed for 14 days"
                else -> AreaTone.GREEN to when {
                    area.quietOk && latestMs < quietCutoffMs -> "Quiet is fine"
                    openProjects.isNotEmpty() -> "${openProjects.size} active ${if (openProjects.size == 1) "project" else "projects"}"
                    else -> "On track"
                }
            }

            AreaStatus(
                id = area.id,
                title = area.title,
                tone = tone,
                reason = reason,
                projectCount = openProjects.size,
                nextActionCount = nextActionCount,
                missedHardDeadlines = missedHardCount,
                stalledProjects = stalledCount,
                quietOk = area.quietOk,
                lastActivityMs = latestMs,
                reviewedMs = area.reviewedMs,
                standard = area.standard?.trim()?.takeIf { it.isNotEmpty() },
                visibility = area.visibility,
            )
        }.sortedWith(
            compareBy<AreaStatus> {
                when (it.tone) {
                    AreaTone.RED -> 0
                    AreaTone.AMBER -> 1
                    AreaTone.GREEN -> 2
                }
            }.thenBy { it.title.lowercase() },
        )
    }
}
