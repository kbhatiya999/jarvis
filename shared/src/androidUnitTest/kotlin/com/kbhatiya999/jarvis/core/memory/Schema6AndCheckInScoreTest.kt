package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Schema6AndCheckInScoreTest {
    private val now = 1_796_000_000_000L

    @Test
    fun parkedMilestoneStaysSilentUntilParkedUntilOrBlockerChanges() {
        assertTrue(
            CheckInScore.isParkedMilestone(
                status = "active",
                waitingOn = null,
                parkedUntilMs = now + 3 * 24 * 3_600_000L,
                wakeAtMs = null,
                dueMs = now + 12 * 3_600_000L,
                blockerCount = 0,
                actionableCount = 0,
                now = now,
            ),
        )
        assertFalse(
            CheckInScore.isParkedMilestone(
                status = "active",
                waitingOn = null,
                parkedUntilMs = now + 3 * 24 * 3_600_000L,
                wakeAtMs = null,
                dueMs = now + 12 * 3_600_000L,
                blockerCount = 1,
                actionableCount = 0,
                now = now,
            ),
        )
        assertFalse(
            CheckInScore.isParkedMilestone(
                status = "active",
                waitingOn = null,
                parkedUntilMs = now - 60_000L,
                wakeAtMs = null,
                dueMs = now + 12 * 3_600_000L,
                blockerCount = 0,
                actionableCount = 0,
                now = now,
            ),
        )
    }

    @Test
    fun deterministicCheckInScoreRanksCriticalBlockedWorkOverCooldownPenalizedItems() {
        val urgent = CheckInScore.score(
            CheckInScore.Factors(
                basePriority = 60,
                criticality = 3,
                deadlineProximity = CheckInScore.deadlineProximity(now + 3_600_000L, now),
                openBlockers = 1,
                actionableRemaining = 1,
                cooldownPenalty = 0,
            ),
        )
        val low = CheckInScore.score(
            CheckInScore.Factors(
                basePriority = 60,
                criticality = 0,
                deadlineProximity = 0,
                openBlockers = 0,
                actionableRemaining = 0,
                cooldownPenalty = 24,
            ),
        )
        assertTrue(urgent > low + 80, "expected urgent score ($urgent) >> penalized low score ($low)")
    }

    @Test
    fun attentionDetectorSuppressesParkedDeadlineItems() {
        val parkedEntry = CatalogueEntry(
            id = "task-62",
            kinds = listOf("Task"),
            title = "Release milestone gate",
            home = "Work",
            status = "active",
            horizon = "week",
            parkedUntilMs = now + 48 * 3_600_000L,
            dueMs = now + 12 * 3_600_000L,
            dueKind = "hard",
            code = "TASK-62",
        )
        val sections = JsonObject(
            mapOf(
                "deadlines" to JsonArray(
                    listOf(
                        JsonObject(
                            mapOf(
                                "id" to JsonPrimitive("task-62"),
                                "code" to JsonPrimitive("TASK-62"),
                                "title" to JsonPrimitive("Release milestone gate"),
                                "due_ms" to JsonPrimitive(now + 12 * 3_600_000L),
                                "hard" to JsonPrimitive(true),
                                "crit" to JsonPrimitive(2),
                                "parked_until_ms" to JsonPrimitive(now + 48 * 3_600_000L),
                                "vis" to JsonPrimitive("normal"),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val ws = WorkingSet(
            readAt = now,
            connection = "test",
            tz = "UTC",
            ready = true,
            profile = emptyMap(),
            intentions = emptyList(),
            sections = sections,
            unsortedRaw = 0,
            unsortedInbox = 0,
            oldestUnsortedMs = null,
            geminiBy = "gemini:24",
        )
        val detected = AttentionDetector.scan(listOf(parkedEntry), ws, now, { "soon" })
        assertTrue(detected.none { it.itemId == "task-62" }, "parked milestone must stay silent in AttentionDetector")
    }

    @Test
    fun schema6LabelsIndexesAndShapesPresent() {
        assertEquals(7, Contract.SCHEMA_VERSION)
        assertEquals(10, MemorySchema.VERSION)
        assertTrue(Contract.F_SCHEMA_6 in Contract.FEATURES)
        assertEquals(listOf("health_dip", "purchase_obs", "life_event"), Contract.EXPERIENCE_KINDS)
        assertEquals(listOf("trying", "worked", "failed", "superseded"), Contract.RESOLUTION_STATUSES)
        for (idx in listOf("experience_id", "conclusion_id", "resolution_id", "want_parked", "experience_at", "experience_kind", "resolution_status")) {
            assertTrue(idx in MemorySchema.NAMES, "missing index/constraint $idx")
        }
        assertTrue(SkillParts.SHAPE_EXPERIENCE in SkillParts.SHAPES)
        assertTrue(SkillParts.SHAPE_CONCLUSION in SkillParts.SHAPES)
        assertTrue(SkillParts.SHAPE_RESOLUTION in SkillParts.SHAPES)
    }
}
