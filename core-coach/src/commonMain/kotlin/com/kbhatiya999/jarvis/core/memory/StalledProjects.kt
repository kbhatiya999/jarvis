package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.domain.HardRules

/**
 * T31: Single shared helper over [CatalogueEntry] delegating to [HardRules.isProjectStalled].
 * A Project is stalled only when it has no open next action (active/waiting Task or Routine),
 * no waiting-for (excluding paused), and no upcoming linked calendar entry (`Appointment` with `startsMs > nowMs`).
 */
object StalledProjects {
    internal val ENDED_STATUSES = setOf(
        "done", "dropped", "declined", "lapsed", "archived",
        "cancelled", "achieved", "resolved", "revised",
    )

    /** Project ids that have at least one live upcoming `Appointment` linked via `homeId` or `servesId`. */
    fun upcomingAppointmentProjectIds(catalogue: List<CatalogueEntry>, nowMs: Long): Set<String> = buildSet {
        for (e in catalogue) {
            if (e.archived || e.status in ENDED_STATUSES) continue
            if ("Appointment" !in e.kinds) continue
            val starts = e.startsMs ?: continue
            if (starts <= nowMs) continue
            e.homeId?.let { add(it) }
            e.servesId?.let { add(it) }
        }
    }

    /** Project ids that have at least one live open (active/waiting, excluding paused: waiting with `waitingOn == "paused"` and future `wakeAtMs`) child `Task` or `Routine`. */
    fun openChildProjectIds(catalogue: List<CatalogueEntry>, nowMs: Long): Set<String> = buildSet {
        for (e in catalogue) {
            if (e.archived || e.status in ENDED_STATUSES) continue
            if (e.kinds.none { it in HardRules.STALLED_PROJECT_TASK_KINDS }) continue
            if (e.status != null && e.status !in HardRules.STALLED_PROJECT_OPEN_STATUSES) continue
            if (e.waitingOn == "paused" && Pause.paused(e.status, e.wakeAtMs, nowMs)) continue
            e.homeId?.let { add(it) }
        }
    }

    /**
     * Evaluates whether [project] is stalled given precomputed [openChildIds] and [datedIds].
     * Counts live child rows when present alongside cached `nextActions ?: openTasks`.
     */
    fun isStalled(
        project: CatalogueEntry,
        openChildIds: Set<String>,
        datedIds: Set<String>,
    ): Boolean {
        val cachedOpen = project.nextActions ?: project.openTasks
        val hasOpenNext = project.id in openChildIds || (cachedOpen != null && cachedOpen > 0)
        val hasWaiting = !project.waitingOn.isNullOrBlank() && project.waitingOn != "paused"
        val hasUpcomingDate = project.id in datedIds
        return HardRules.isProjectStalled(
            hasOpenChildTaskOrRoutine = hasOpenNext,
            hasWaitingFor = hasWaiting,
            hasUpcomingCalendarEntry = hasUpcomingDate,
        )
    }

    /** Convenience single-project check over the full [catalogue]. */
    fun isStalled(project: CatalogueEntry, catalogue: List<CatalogueEntry>, nowMs: Long): Boolean =
        isStalled(
            project = project,
            openChildIds = openChildProjectIds(catalogue, nowMs),
            datedIds = upcomingAppointmentProjectIds(catalogue, nowMs),
        )
}
