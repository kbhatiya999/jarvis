package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OfficialParaGtdViewsTest {
    private val clock = UtcClock { 0L }
    private val now = clock.parseLocal("2026-12-10T09:00")!!

    @Test
    fun nowPickerSeparatesHardLandscapeAndWaitingForCount() {
        val ws = WorkingSet(
            readAt = now,
            connection = "c",
            tz = "UTC",
            ready = true,
            profile = emptyMap(),
            intentions = emptyList(),
            sections = buildJsonObject {
                put(
                    "appointments",
                    JsonArray(
                        listOf(
                            buildJsonObject {
                                put("id", JsonPrimitive("a1"))
                                put("title", JsonPrimitive("Standup"))
                                put("at_ms", JsonPrimitive(now + 3_600_000L))
                                put("end_ms", JsonPrimitive(now + 5_400_000L))
                            },
                        ),
                    ),
                )
                put(
                    "deadlines",
                    JsonArray(
                        listOf(
                            buildJsonObject {
                                put("id", JsonPrimitive("t-hard"))
                                put("title", JsonPrimitive("Submit UAT"))
                                put("hard", JsonPrimitive(true))
                                put("due_kind", JsonPrimitive("hard"))
                                put("due_ms", JsonPrimitive(now + 7_200_000L))
                                put("code", JsonPrimitive("TASK-32"))
                            },
                            buildJsonObject {
                                put("id", JsonPrimitive("t-soft"))
                                put("title", JsonPrimitive("Read article"))
                                put("hard", JsonPrimitive(false))
                                put("due_kind", JsonPrimitive("none"))
                                put("horizon", JsonPrimitive("today"))
                            },
                        ),
                    ),
                )
                put(
                    "waiting_for",
                    JsonArray(
                        listOf(
                            buildJsonObject {
                                put("id", JsonPrimitive("w1"))
                                put("title", JsonPrimitive("Waiting on vendor"))
                                put("waiting_on", JsonPrimitive("vendor"))
                            },
                        ),
                    ),
                )
            },
            unsortedRaw = 0,
            unsortedInbox = 0,
            oldestUnsortedMs = null,
            geminiBy = null,
        )

        val state = NowPicker.build(
            dayPlan = null,
            nowMin = 9 * 60,
            readySources = emptyList(),
            ws = ws,
            routinesToday = emptyList(),
            gtdFilter = GtdContext.ALL,
            hiddenIds = emptySet(),
            dependLine = { null },
            nowMs = now,
            describe = clock::describe,
        )
        assertEquals(listOf("a1", "t-hard"), state.hardLandscape.map { it.id })
        assertTrue(state.hardLandscape.first().isAppointment)
        assertFalse(state.hardLandscape.last().isAppointment)
        assertEquals(1, state.waitingForCount)
    }

    @Test
    fun areaHealthReportsOfficialParaGtdFactsWithoutSyntheticLabels() {
        val cat = listOf(
            CatalogueEntry("area-money", listOf("Area"), "Money", null, "active", standard = "Keep bills paid on time"),
            CatalogueEntry("t-bill", listOf("Task"), "Review card T&C", "Money", "active", homeId = "area-money", homeKind = "Area"),
            CatalogueEntry("area-health", listOf("Area"), "Health", null, "active", standard = "6x/week gym + calm digestion"),
            CatalogueEntry("p-gym", listOf("Project"), "Gym habit", null, "active", servesId = "area-health", nextActions = 0),
            CatalogueEntry("r-gym", listOf("Routine"), "Exercise regularly", "Health", "active", homeId = "area-health", homeKind = "Area"),
            CatalogueEntry("area-work", listOf("Area"), "Work", null, "active", reviewedMs = now - 2 * AreaHealth.DAY_MS),
            CatalogueEntry("r-standup", listOf("Routine"), "Morning Work Launch", "Work", "active", homeId = "area-work", homeKind = "Area"),
        )
        val recentMiss = clock.localDate(now - 2 * AreaHealth.DAY_MS)
        val oldMiss = clock.localDate(now - 20 * AreaHealth.DAY_MS)
        val ws = WorkingSet(
            readAt = now,
            connection = "c",
            tz = "UTC",
            ready = true,
            profile = emptyMap(),
            intentions = emptyList(),
            sections = buildJsonObject {
                put(
                    "routines",
                    JsonArray(
                        listOf(
                            buildJsonObject {
                                put("id", JsonPrimitive("r-gym"))
                                put("title", JsonPrimitive("Exercise regularly"))
                                put("today", JsonPrimitive(true))
                                put(
                                    "reports",
                                    JsonArray(
                                        listOf(
                                            buildJsonObject {
                                                put("d", JsonPrimitive(recentMiss))
                                                put("t", JsonPrimitive("missed"))
                                                put("c", JsonPrimitive(2))
                                            },
                                            buildJsonObject {
                                                put("d", JsonPrimitive(oldMiss))
                                                put("t", JsonPrimitive("missed"))
                                                put("c", JsonPrimitive(3))
                                            },
                                        ),
                                    ),
                                )
                            },
                            buildJsonObject {
                                put("id", JsonPrimitive("r-standup"))
                                put("title", JsonPrimitive("Morning Work Launch"))
                                put("today", JsonPrimitive(true))
                                put(
                                    "reports",
                                    JsonArray(
                                        listOf(
                                            buildJsonObject {
                                                put("d", JsonPrimitive(recentMiss))
                                                put("t", JsonPrimitive("skipped"))
                                                put("c", JsonPrimitive(1))
                                            },
                                        ),
                                    ),
                                )
                            },
                        ),
                    ),
                )
            },
            unsortedRaw = 0,
            unsortedInbox = 0,
            oldestUnsortedMs = null,
            geminiBy = null,
        )

        val report = AreaHealth.scan(cat, ws, now, clock::localDate)
        assertEquals(3, report.areas.size)
        assertEquals(1, report.areasWithoutProjectsOrChecklists)
        assertEquals(1, report.totalStalledProjects)
        assertEquals(2, report.reviewDueCount)

        val money = report.areas.first { it.id == "area-money" }
        assertTrue(money.noActiveProjectsOrChecklists)
        assertEquals(0, money.activeProjects)
        assertEquals(0, money.activeChecklists)
        assertEquals(1, money.activeNextActions)
        assertEquals("Keep bills paid on time", money.standard)
        assertTrue(money.reviewDue)

        val health = report.areas.first { it.id == "area-health" }
        assertFalse(health.noActiveProjectsOrChecklists)
        assertEquals(1, health.activeProjects)
        assertEquals(1, health.stalledProjects)
        assertEquals(1, health.activeChecklists)
        assertEquals(2, health.checklistMisses14d)

        val work = report.areas.first { it.id == "area-work" }
        assertFalse(work.reviewDue)
        assertEquals(1, work.checklistMisses14d)

        val stages = WeeklyReviewStages.build(
            capturesWaiting = 0,
            unsortedRaw = 1,
            unsortedInbox = 0,
            unsortedJournal = 0,
            staleUngroundedCount = 2,
            overdueNudgesCount = 7,
            stuckCount = 1,
            waitingForCount = 2,
            activeProjects = 7,
            projectCap = ParaHealth.ACTIVE_PROJECT_CAP,
            stalledProjectsCount = 1,
            migrateCount = 0,
            somedayMaybeCount = 5,
            areaHealth = report,
        )
        assertEquals(listOf("1. Get Clear", "2. Get Current", "3. Get Creative (Horizon 2 · Areas of Focus)"), stages.stages.map { it.title })
        assertTrue("7 overdue nudges" in stages.stages[0].summary)
        assertTrue("7/8 Projects (1 Stalled)" in stages.stages[1].summary)
        assertTrue("1 with 0 Projects & 0 Checklists" in stages.stages[2].summary)
    }
}
