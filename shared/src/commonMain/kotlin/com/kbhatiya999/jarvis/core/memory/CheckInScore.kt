package com.kbhatiya999.jarvis.core.memory

/**
 * Schema v6 (`PROJECT-10` / `TASK-62` / `TASK-63`):
 * Deterministic check-in scoring (`criticality`, `deadlineProximity`, `openBlockers`, `actionableRemaining`,
 * minus `cooldownPenalty`) plus first-class parked-milestone silence checks (`parked_until` / external `waiting_on`).
 * Pure KMP.
 */
object CheckInScore {
    data class Factors(
        val basePriority: Int = 0,
        val criticality: Int = 0,
        val deadlineProximity: Int = 0,
        val openBlockers: Int = 0,
        val actionableRemaining: Int = 0,
        val cooldownPenalty: Int = 0,
    )

    fun score(f: Factors): Int {
        val critPts = f.criticality.coerceIn(0, 3) * 18
        val blockerPts = f.openBlockers.coerceIn(0, 2) * 12
        val actionablePts = f.actionableRemaining.coerceIn(0, 3) * 8
        return (f.basePriority + critPts + f.deadlineProximity + blockerPts + actionablePts - f.cooldownPenalty.coerceAtLeast(0))
            .coerceAtLeast(0)
    }

    fun deadlineProximity(dueMs: Long?, now: Long): Int {
        val due = dueMs ?: return 0
        val left = due - now
        return when {
            left <= 0L -> 40
            left <= 2 * 3_600_000L -> 34
            left <= 6 * 3_600_000L -> 26
            left <= 24 * 3_600_000L -> 18
            left <= 72 * 3_600_000L -> 10
            else -> 0
        }
    }

    /**
     * Open-until-release milestone tickets with zero immediate action and future `parked_until` (or explicit
     * non-overdue external `waiting_on` with no wake due yet and zero blockers) stay silent in proactive wakes.
     */
    fun isParkedMilestone(
        status: String?,
        waitingOn: String?,
        parkedUntilMs: Long?,
        wakeAtMs: Long?,
        dueMs: Long?,
        blockerCount: Int,
        actionableCount: Int?,
        now: Long,
    ): Boolean {
        if (parkedUntilMs != null && parkedUntilMs > now && blockerCount == 0) return true
        val blockedExternal = status == "waiting" && !waitingOn.isNullOrBlank() && !waitingOn.equals("paused", ignoreCase = true)
        if (blockedExternal && blockerCount == 0 && (actionableCount ?: 0) == 0) {
            val wakeDue = wakeAtMs != null && wakeAtMs <= now
            val duePassed = dueMs != null && dueMs <= now
            if (!wakeDue && !duePassed) return true
        }
        return false
    }
}
