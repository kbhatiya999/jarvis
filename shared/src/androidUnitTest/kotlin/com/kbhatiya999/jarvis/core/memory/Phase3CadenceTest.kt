package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.Screens
import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 42/3.1 & 42/3.3 Shared core primitives for DayPlan route, BandEnd check-in, DayClose evening wrap, and WakeReason.BAND_END. */
class Phase3CadenceTest {
    private val clock = UtcClock { 0 }
    private val day = "2026-12-06"
    private fun ms(hhmm: String, d: String = day): Long = clock.parseLocal("${d}T$hhmm")!!
    private val startOfDayMs = ms("00:00")

    private val defaultBands = listOf(
        LivingDay.BandWindow(LivingDay.TimeBand.MORNING, 7 * 60, 12 * 60 + 30),
        LivingDay.BandWindow(LivingDay.TimeBand.AFTERNOON, 12 * 60 + 30, 17 * 60 + 30),
        LivingDay.BandWindow(LivingDay.TimeBand.EVENING, 17 * 60 + 30, 21 * 60 + 30),
        LivingDay.BandWindow(LivingDay.TimeBand.NIGHT, 21 * 60 + 30, 23 * 60),
    )

    private fun slot(
        id: String,
        title: String,
        start: String,
        end: String,
        essential: Boolean = true,
        reported: String? = null,
        vis: String = "normal",
    ) = RoutineSchedule.Slot(
        routineId = id,
        title = title,
        day = day,
        startMs = ms(start),
        endMs = ms(end),
        essential = essential,
        tied = false,
        reported = reported,
        visibility = vis,
    )

    private fun deadline(
        id: String,
        title: String,
        horizon: String? = "today",
        timeAnchor: String? = null,
        hard: Boolean = false,
        dueMs: Long? = null,
        vis: String = "normal",
    ) = WorkingSet.Deadline(
        id = id,
        title = title,
        dueMs = dueMs,
        hard = hard,
        visibility = vis,
        horizon = horizon,
        timeAnchor = timeAnchor,
    )

    private fun emptyWs(
        deadlines: List<WorkingSet.Deadline> = emptyList(),
        outcomes: List<Pair<String, Long>> = emptyList(),
        waitingFor: List<WorkingSet.WaitingFor> = emptyList(),
    ): WorkingSet {
        val dlJson = JsonArray(deadlines.map { d ->
            JsonObject(buildMap {
                put("id", JsonPrimitive(d.id))
                put("title", JsonPrimitive(d.title))
                d.dueMs?.let { put("due_ms", JsonPrimitive(it)) }
                put("hard", JsonPrimitive(d.hard))
                put("vis", JsonPrimitive(d.visibility))
                d.horizon?.let { put("horizon", JsonPrimitive(it)) }
                d.timeAnchor?.let { put("time_anchor", JsonPrimitive(it)) }
            })
        })
        val outJson = JsonArray(outcomes.map { (about, at) ->
            JsonObject(mapOf("type" to JsonPrimitive("done"), "about" to JsonPrimitive(about), "at_ms" to JsonPrimitive(at)))
        })
        val wfJson = JsonArray(waitingFor.map { w ->
            JsonObject(buildMap {
                put("id", JsonPrimitive(w.id))
                put("title", JsonPrimitive(w.title))
                put("waiting_on", JsonPrimitive(w.waitingOn))
                w.wakeMs?.let { put("wake_ms", JsonPrimitive(it)) }
                put("vis", JsonPrimitive(w.visibility))
            })
        })
        return WorkingSet(
            readAt = startOfDayMs,
            connection = "c",
            tz = "UTC",
            ready = true,
            profile = emptyMap(),
            intentions = emptyList(),
            sections = JsonObject(mapOf("deadlines" to dlJson, "outcomes" to outJson, "waiting_for" to wfJson)),
            unsortedRaw = 0,
            unsortedInbox = 0,
            oldestUnsortedMs = null,
            geminiBy = null,
        )
    }

    @Test fun screensDayPlanRouteAndLabelLeaveAllAndPlanIntact() {
        assertEquals("day-plan", Screens.DAY_PLAN)
        assertEquals("Day plan", Screens.label(Screens.DAY_PLAN))
        assertEquals("day-plan", Screens.route(Screens.DAY_PLAN))
        assertFalse(Screens.DAY_PLAN in Screens.ALL)
        assertEquals(Screens.REVIEW, Screens.parse("plan"))
    }

    @Test fun bandEndReturnsNullWhenEssentialsAndFocusPicksAreClosed() {
        val slots = listOf(
            slot("r1", "Meds", "07:00", "10:00", essential = true, reported = "done"),
            slot("r2", "Walk", "08:00", "11:00", essential = false, reported = null),
            slot("r3", "Secret", "08:00", "11:00", essential = true, reported = null, vis = "private"),
        )
        val deadlines = listOf(
            deadline("d1", "Week item", horizon = "week", timeAnchor = "morning"),
            deadline("d2", "Afternoon pick", horizon = "today", timeAnchor = "afternoon"),
            deadline("d3", "Private pick", horizon = "today", timeAnchor = "morning", vis = "private"),
        )
        assertNull(BandEnd.detect(defaultBands, slots, deadlines, startOfDayMs, nowMin = 12 * 60 + 10, completedKey = null, day = day))
        val next = BandEnd.scheduledAt(defaultBands, slots, deadlines, startOfDayMs, nowMin = 9 * 60, completedKey = null, day = day)
        assertEquals(LivingDay.TimeBand.AFTERNOON to ms("17:00"), next, "morning is closed, so scheduledAt skips to afternoon")
    }

    @Test fun bandEndFiresOnceInLast30MinSuppressesAfterCompletedKeyAndBuildsCollapsedBatch() {
        val slots = listOf(
            slot("r1", "Medication", "07:00", "12:00", essential = true, reported = null),
            slot("r2", "Evening stretch", "18:00", "20:00", essential = true, reported = null),
        )
        val deadlines = listOf(
            deadline("d1", "Send invoice", horizon = "today", timeAnchor = null),
            deadline("d2", "Call bank", horizon = "today", timeAnchor = "morning"),
            deadline("d3", "Read paper", horizon = "today", timeAnchor = "afternoon"),
        )
        // Before 12:00 (endMin 12:30 - 30): not active yet
        assertNull(BandEnd.detect(defaultBands, slots, deadlines, startOfDayMs, nowMin = 11 * 60 + 59, completedKey = null, day = day))
        // Scheduled at 12:00 from 09:00
        assertEquals(
            LivingDay.TimeBand.MORNING to ms("12:00"),
            BandEnd.scheduledAt(defaultBands, slots, deadlines, startOfDayMs, nowMin = 9 * 60, completedKey = null, day = day),
        )
        // Inside [12:00, 12:30]: fires with Medication + Send invoice + Call bank
        val check = BandEnd.detect(defaultBands, slots, deadlines, startOfDayMs, nowMin = 12 * 60 + 10, completedKey = null, day = day)
        assertNotNull(check)
        assertEquals(LivingDay.TimeBand.MORNING, check.band)
        assertEquals(ms("12:30"), check.windowEndMs)
        assertEquals(listOf("r1"), check.openEssentials.map { it.routineId })
        assertEquals(listOf("d1", "d2"), check.openFocusPicks.map { it.id })
        // Clamps scheduledAt to nowMin when already inside window
        assertEquals(
            LivingDay.TimeBand.MORNING to ms("12:10"),
            BandEnd.scheduledAt(defaultBands, slots, deadlines, startOfDayMs, nowMin = 12 * 60 + 10, completedKey = null, day = day),
        )
        // Collapsed prompt & fallback include all open items in one check-in
        val prompt = BandEnd.promptLine(check) { clock.describe(it) }
        val fallback = BandEnd.fallbackText(check) { clock.describe(it) }
        for (expected in listOf("Medication", "Send invoice", "Call bank")) {
            assertTrue(expected in prompt, "prompt missing $expected: $prompt")
            assertTrue(expected in fallback, "fallback missing $expected: $fallback")
        }
        assertTrue("ONE gentle batch check-in" in prompt, prompt)

        // Suppressed once completedKey matches "$day:morning"
        assertNull(BandEnd.detect(defaultBands, slots, deadlines, startOfDayMs, nowMin = 12 * 60 + 15, completedKey = "$day:morning", day = day))
        assertEquals(
            LivingDay.TimeBand.AFTERNOON to ms("17:00"),
            BandEnd.scheduledAt(defaultBands, slots, deadlines, startOfDayMs, nowMin = 12 * 60 + 15, completedKey = "$day:morning", day = day),
        )
    }

    @Test fun dayCloseIncludesOpenTodayPicksAndFormatsPromptAndFallbackOrNullWhenEmpty() {
        val now = ms("20:30")
        val empty = DayClose.build(emptyWs(), emptyList(), now, startOfDayMs)
        assertFalse(empty.hasContent)
        assertNull(DayClose.promptLine(empty, null))
        assertNull(DayClose.fallbackText(empty, null))
        assertNull(DayClose.promptLine(null, "   "))
        assertNull(DayClose.fallbackText(null, null))
        assertEquals("Weekly review is waiting.", DayClose.fallbackText(empty, "Weekly review is waiting."))

        val ws = emptyWs(
            deadlines = listOf(
                deadline("done-id", "Email Alex", horizon = "today"),
                deadline("open-id", "Draft proposal", horizon = "today"),
                deadline("slipped-id", "Submit form", horizon = "today", hard = true, dueMs = ms("17:00")),
                deadline("week-id", "Plan trip", horizon = "week"),
            ),
            outcomes = listOf("Email Alex" to ms("11:00")),
            waitingFor = listOf(WorkingSet.WaitingFor("wf1", "Courier reply", "delivery", null, wakeMs = ms("19:00"))),
        )
        val routines = listOf(
            WorkingSet.Routine("r1", "Meds", essential = true, winStart = null, winEnd = null, reported = "done", visibility = "normal"),
            WorkingSet.Routine("r2", "Journal", essential = false, winStart = null, winEnd = null, reported = null, visibility = "normal"),
        )
        val summary = DayClose.build(ws, routines, now, startOfDayMs)
        assertTrue(summary.hasContent)
        assertEquals(listOf("open-id"), summary.openTodayPicks.map { it.id })
        assertEquals(listOf("slipped-id"), summary.slipped.map { it.id })
        assertTrue("1 open today" in summary.headline(), summary.headline())

        val prompt = DayClose.promptLine(summary, "Weekly review is due.")!!
        val fallback = DayClose.fallbackText(summary, "Weekly review is due.")!!
        for (text in listOf(prompt, fallback)) {
            assertTrue("1 of 2" in text, text)
            assertTrue("Email Alex" in text, text)
            assertTrue("Draft proposal" in text, text)
            assertTrue("Submit form" in text, text)
            assertTrue("Tomorrow" in text && "Week" in text && "Future" in text, text)
            assertTrue("Weekly review is due." in text, text)
        }
        assertTrue("Courier reply" in prompt && "Courier reply" in fallback)
    }

    @Test fun wakePlannerSchedulesBandEndRespectingQuietAskWindowsAndDailyCap() {
        val rules = WakeRules(enabled = true, quietHours = true, floorMs = 6 * 3_600_000L, dailyCap = 4, quietRanges = listOf(HourRange.NIGHT))
        val bandPlan = WakePlan(ms("12:00"), WakeReason.BAND_END)

        // Default bandEnd = null preserves existing behavior
        val withoutBandEnd = WakePlanner.next(ms("10:00"), null, rules, WakeLog(lastWakeAt = ms("09:00")), 0L, 0L, clock)!!
        assertEquals(WakeReason.FLOOR, withoutBandEnd.reason)

        // Schedules BAND_END when earlier than FLOOR
        val scheduled = WakePlanner.next(ms("10:00"), null, rules, WakeLog(lastWakeAt = ms("09:00")), 0L, 0L, clock, bandEnd = bandPlan)!!
        assertEquals(WakeReason.BAND_END, scheduled.reason)
        assertEquals(ms("12:00"), scheduled.at)

        // Respects quiet hours (e.g. a 23:30 bandEnd shifts to 07:00 next morning)
        val quietShifted = WakePlanner.next(
            ms("22:30"), null, rules, WakeLog(lastWakeAt = ms("22:00")), 0L, 0L, clock,
            bandEnd = WakePlan(ms("23:30"), WakeReason.BAND_END),
        )!!
        assertEquals(WakeReason.BAND_END, quietShifted.reason)
        assertEquals(ms("07:00", "2026-12-07"), quietShifted.at)

        // Respects AskWindows
        val asks = AskWindows.Windows(listOf(AskWindows.Window("w1", spans = listOf(AskWindows.Span(13 * 60, 14 * 60)))))
        val askShifted = WakePlanner.next(
            ms("10:00"), null, rules, WakeLog(lastWakeAt = ms("09:00")), 0L, 0L, clock,
            asks = asks, bandEnd = bandPlan,
        )!!
        assertEquals(WakeReason.BAND_END, askShifted.reason)
        assertEquals(ms("13:00"), askShifted.at)

        // Respects dailyCap
        val capped = WakePlanner.next(
            ms("10:00"), null, rules, WakeLog(day = day, spokenToday = 4, lastWakeAt = ms("09:00")), 0L, 0L, clock,
            bandEnd = bandPlan,
        )!!
        assertEquals(ms("07:00", "2026-12-07"), capped.at)
        assertEquals(WakeReason.FLOOR, capped.reason)
    }

    @Test fun wakeSituationAndCandidatesKeepBandEndAndEveningInRhythm() {
        val bandDesc = WakeSituation.describe(
            WakePlan(ms("12:00"), WakeReason.BAND_END),
            null, ms("12:00"), clock, null, emptyList(), WakeLog(),
            bandEndLine = "Open essential: Medication.",
        )
        assertTrue("end-of-band check-in" in bandDesc && "Open essential: Medication." in bandDesc, bandDesc)

        val evDesc = WakeSituation.describe(
            WakePlan(ms("20:30"), WakeReason.EVENING),
            null, ms("20:30"), clock, null, emptyList(), WakeLog(),
            dayCloseLine = "Nice work today: 1 of 1 routines done.",
            reviewLine = "Weekly review waits.",
        )
        assertTrue("your look back at the day" in evDesc, evDesc)
        assertTrue("Nice work today: 1 of 1 routines done." in evDesc, evDesc)
        assertTrue("Weekly review waits." in evDesc, evDesc)

        val entries = WakeCandidates.entries(
            WakePlan(ms("12:00"), WakeReason.BAND_END),
            null, ms("12:00"), emptyList(), emptyList(), Ledger.EMPTY, Batch.Rules(), voiceFrom = 0, retryAbout = null,
        )
        assertEquals(1, entries.size)
        assertEquals(SpeakPolicy.Origin.RHYTHM, entries.single().candidate.origin)
        assertEquals(SpeakPolicy.Kind.RHYTHM, entries.single().candidate.origin.kind)
    }

    @Test fun memorySettingsPersistsBandEndKey() {
        val settings = MemorySettings(FakePlatform(startOfDayMs), geminiKey = { null })
        assertEquals("", settings.bandEndKey)
        settings.bandEndKey = "$day:morning"
        assertEquals("$day:morning", settings.bandEndKey)
        settings.bandEndKey = ""
        assertEquals("", settings.bandEndKey)
    }
}
