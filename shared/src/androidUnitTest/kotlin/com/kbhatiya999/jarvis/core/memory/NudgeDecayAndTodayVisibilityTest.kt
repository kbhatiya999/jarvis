package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NudgeDecayAndTodayVisibilityTest {
    private val clock = UtcClock { 0L }
    private val now = clock.parseLocal("2026-12-10T09:00")!!

    private fun wsWithDeadlines(
        deadlines: List<kotlinx.serialization.json.JsonObject>,
        intentions: List<Intention> = emptyList(),
        stateRows: List<kotlinx.serialization.json.JsonObject> = emptyList(),
    ): WorkingSet = WorkingSet(
        readAt = now,
        connection = "c",
        tz = "UTC",
        ready = true,
        profile = emptyMap(),
        intentions = intentions,
        sections = buildJsonObject {
            put("deadlines", JsonArray(deadlines))
            put("state", JsonArray(stateRows))
        },
        unsortedRaw = 0,
        unsortedInbox = 0,
        oldestUnsortedMs = null,
        geminiBy = null,
    )

    @Test
    fun staleUndatedNudgesOver48hDecayFromNowPickerWakeAndBriefs() {
        val staleNudge = now - 49 * 3_600_000L
        val recentNudge = now - 24 * 3_600_000L
        val ws = wsWithDeadlines(
            deadlines = listOf(
                buildJsonObject {
                    put("id", JsonPrimitive("t-stale"))
                    put("title", JsonPrimitive("Old undated ping"))
                    put("hard", JsonPrimitive(false))
                    put("due_kind", JsonPrimitive("none"))
                    put("horizon", JsonPrimitive("today"))
                    put("nudge_ms", JsonPrimitive(staleNudge))
                },
                buildJsonObject {
                    put("id", JsonPrimitive("t-recent"))
                    put("title", JsonPrimitive("Fresh undated ping"))
                    put("hard", JsonPrimitive(false))
                    put("due_kind", JsonPrimitive("none"))
                    put("horizon", JsonPrimitive("today"))
                    put("nudge_ms", JsonPrimitive(recentNudge))
                },
                buildJsonObject {
                    put("id", JsonPrimitive("t-hard"))
                    put("title", JsonPrimitive("Hard deadline task"))
                    put("hard", JsonPrimitive(true))
                    put("due_kind", JsonPrimitive("hard"))
                    put("due_ms", JsonPrimitive(now + 3_600_000L))
                    put("nudge_ms", JsonPrimitive(staleNudge))
                },
            ),
            intentions = listOf(
                Intention("t-stale", "Old undated ping", now - 3_600_000L, action = "remind", by = "gemini:24"),
                Intention("t-recent", "Fresh undated ping", now - 3_600_000L, action = "remind", by = "gemini:24"),
                Intention("t-own", "Own phone reminder", now - 3_600_000L, action = "remind", by = "phone"),
            ),
        )

        val picked = NowPicker.build(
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
        assertEquals("t-hard", picked.primary?.id)
        assertEquals(listOf("t-recent"), picked.alternates.map { it.id })
        assertEquals(1, picked.overdueNudgesCount)

        val steps = WakeCandidates.steps(
            ws = ws,
            slots = emptyList(),
            now = now,
            talkedAbout = emptyList(),
            exactMoveIds = emptySet(),
            exactTimers = emptyList(),
            ledger = Ledger.EMPTY,
        )
        assertFalse(steps.any { it.aboutId == "t-stale" }, "stale >48h undated nudge must be excluded from WakeCandidates.steps")
        assertTrue(steps.any { it.aboutId == "t-recent" })
        assertTrue(steps.any { it.aboutId == "t-own" })

        val rendered = WorkingSetReader.render(ws, clock::describe, privateAllowed = true)
        assertFalse("Old undated ping" in rendered, "stale undated task must not crowd Today render")
        assertTrue("Fresh undated ping" in rendered)
        assertTrue("Overdue undated nudges (quiet): 1" in rendered)

        val close = DayClose.build(ws, emptyList(), now, now - 9 * 3_600_000L)
        assertEquals(listOf("t-recent"), close.openTodayPicks.map { it.id })
    }

    @Test
    fun activeDayModeReadsValidStateAndRejectsExpiredOrAsleep() {
        val validWs = wsWithDeadlines(
            deadlines = emptyList(),
            stateRows = listOf(
                buildJsonObject {
                    put("slot", JsonPrimitive("day_mode"))
                    put("value", JsonPrimitive("wfh"))
                    put("until_ms", JsonPrimitive(now + 3_600_000L))
                },
            ),
        )
        assertEquals(DayMode.WFH, validWs.activeDayMode(now))

        val expiredWs = wsWithDeadlines(
            deadlines = emptyList(),
            stateRows = listOf(
                buildJsonObject {
                    put("slot", JsonPrimitive("day_mode"))
                    put("value", JsonPrimitive("office"))
                    put("until_ms", JsonPrimitive(now - 60_000L))
                },
            ),
        )
        assertNull(expiredWs.activeDayMode(now))

        val asleepWs = wsWithDeadlines(
            deadlines = emptyList(),
            stateRows = listOf(
                buildJsonObject {
                    put("slot", JsonPrimitive("day_mode"))
                    put("value", JsonPrimitive("asleep"))
                    put("until_ms", JsonPrimitive(now + 3_600_000L))
                },
            ),
        )
        assertNull(asleepWs.activeDayMode(now))
    }

    @Test
    fun askWindowStatusReflectsActiveQuietAndNoneStates() {
        val dayStart = clock.parseLocal("2026-12-10T00:00")!!
        val dow = clock.dayOfWeek(now) // Thursday = 4
        assertEquals(
            AskWindows.StatusState.NONE,
            AskWindows.status(AskWindows.Windows.EMPTY, dow, 9 * 60, Ledger.EMPTY, dayStart, quietNow = false).state,
        )
        assertEquals(
            AskWindows.StatusState.QUIET,
            AskWindows.status(AskWindows.Windows.EMPTY, dow, 9 * 60, Ledger.EMPTY, dayStart, quietNow = true).state,
        )

        val w = AskWindows.Windows(
            listOf(AskWindows.Window("w1", days = setOf(1, 2, 3, 4, 5), spans = listOf(AskWindows.Span(9 * 60, 11 * 60)), perDay = 2)),
        )
        assertEquals(
            AskWindows.StatusState.ACTIVE,
            AskWindows.status(w, dow, 10 * 60, Ledger.EMPTY, dayStart, quietNow = false).state,
        )
        assertEquals(
            AskWindows.StatusState.QUIET,
            AskWindows.status(w, dow, 13 * 60, Ledger.EMPTY, dayStart, quietNow = false).state,
        )
        assertEquals(
            AskWindows.StatusState.QUIET,
            AskWindows.status(w, dow, 10 * 60, Ledger.EMPTY, dayStart, quietNow = true).state,
        )
    }
}
