package com.kbhatiya999.jarvis.core.memory

/**
 * Plan 66 (`66/1.3`): Pure 3-stage GTD Weekly Review snapshot (Get Clear -> Get Current -> Get Creative).
 */
object WeeklyReviewStages {
    data class Stage(
        val number: Int,
        val title: String,
        val summary: String,
        val details: List<String>,
    )

    data class Report(
        val stages: List<Stage>,
    )

    fun build(
        capturesWaiting: Int,
        unsortedRaw: Int,
        unsortedInbox: Int,
        unsortedJournal: Int,
        staleUngroundedCount: Int,
        overdueNudgesCount: Int,
        stuckCount: Int,
        waitingForCount: Int,
        activeProjects: Int,
        projectCap: Int,
        stalledProjectsCount: Int,
        migrateCount: Int,
        somedayMaybeCount: Int,
        areaHealth: AreaHealth.Report,
    ): Report {
        val totalUnsorted = capturesWaiting + unsortedRaw + unsortedInbox + unsortedJournal
        val clearDetails = buildList {
            add("In-Tray (Captures & unsorted): $totalUnsorted")
            if (staleUngroundedCount > 0) add("Stale ungrounded items (>7d): $staleUngroundedCount")
            if (overdueNudgesCount > 0) add("Overdue undated nudges (>48h): $overdueNudgesCount")
        }
        val clearSummary = if (totalUnsorted == 0 && staleUngroundedCount == 0 && overdueNudgesCount == 0) {
            "In-Tray clear"
        } else {
            "$totalUnsorted in In-Tray · $overdueNudgesCount overdue nudges · $staleUngroundedCount stale"
        }

        val currentDetails = buildList {
            add("Projects List: $activeProjects / $projectCap active ($stalledProjectsCount Stalled)")
            add("Waiting For: $waitingForCount")
            if (stuckCount > 0) add("Slipped Hard Landscape deadlines: $stuckCount")
            if (migrateCount > 0) add("Repeatedly deferred (>=3x): $migrateCount")
            add("Someday / Maybe: $somedayMaybeCount")
        }
        val currentSummary = "$activeProjects/$projectCap Projects ($stalledProjectsCount Stalled) · $waitingForCount Waiting For · $somedayMaybeCount Someday/Maybe"

        val creativeDetails = if (areaHealth.areas.isEmpty()) {
            listOf("No active Horizon 2 Areas loaded yet.")
        } else {
            areaHealth.areas.map { a ->
                val counts = "${a.activeProjects} Active Projects · ${a.activeChecklists} Checklists · ${a.activeNextActions} Next Actions"
                val extra = listOfNotNull(
                    "${a.stalledProjects} Stalled".takeIf { a.stalledProjects > 0 },
                    "${a.checklistMisses14d} Checklist misses (14d)".takeIf { a.checklistMisses14d > 0 },
                    "${a.overdueHardDeadlines} overdue hard".takeIf { a.overdueHardDeadlines > 0 },
                    "Review due".takeIf { a.reviewDue },
                ).joinToString(" · ")
                val name = if (a.visibility == "normal") a.title else "Private Area"
                if (extra.isEmpty()) "$name: $counts" else "$name: $counts · $extra"
            }
        }
        val creativeSummary = "${areaHealth.areas.size} Areas · ${areaHealth.areasWithoutProjectsOrChecklists} with 0 Projects & 0 Checklists · ${areaHealth.reviewDueCount} review due"

        return Report(
            stages = listOf(
                Stage(1, "1. Get Clear", clearSummary, clearDetails),
                Stage(2, "2. Get Current", currentSummary, currentDetails),
                Stage(3, "3. Get Creative (Horizon 2 · Areas of Focus)", creativeSummary, creativeDetails),
            ),
        )
    }
}
