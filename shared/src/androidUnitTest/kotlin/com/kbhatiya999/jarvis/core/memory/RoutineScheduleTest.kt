package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 30/2.3 Routines as schedules: the days, the rrule, the window and the anchor, today's report, what may be raised, and the planner using the slots. */
class RoutineScheduleTest {
    private val clock = UtcClock { 0 }
    // 2026-12-02 is a Wednesday.
    private val wed = RoutineSchedule.Day.parse("2026-12-02")!!
    private val dayStart = clock.parseLocal("2026-12-02T00:00")!!
    private fun at(hhmm: String) = clock.parseLocal("2026-12-02T$hhmm")!!

    private fun r(id: String, days: Set<Int> = emptySet(), rrule: String? = null, ws: Long? = null, we: Long? = null, essential: Boolean = false, tied: Boolean = false, reported: String? = null, anchor: String? = null) =
        WorkingSet.Routine(id, "Routine $id", essential, ws, we, reported, "normal", days, rrule, null, anchor, tied)

    @Test fun dayArithmetic() {
        assertEquals(3, wed.isoDow); assertEquals(wed, RoutineSchedule.Day.ofEpochDay(wed.epochDay)); assertEquals("2026-12-02", wed.toString())
        assertEquals(7, RoutineSchedule.Day.parse("2026-12-06")!!.isoDow, "a Sunday")
        assertEquals(RoutineSchedule.Day(2027, 1, 1), RoutineSchedule.Day.ofEpochDay(wed.epochDay + 30))
        assertNull(RoutineSchedule.Day.parse("soon"))
    }

    @Test fun whichRoutinesFallOnTheDay() {
        val rows = listOf(
            Triple("days has Wednesday", r("a", days = setOf(1, 3)), true),
            Triple("days has not", r("b", days = setOf(1, 2)), false),
            Triple("nothing at all", r("c"), false),
            Triple("weekly on Wednesday", r("d", rrule = "FREQ=WEEKLY;BYDAY=WE,FR"), true),
            Triple("weekly on Monday", r("e", rrule = "FREQ=WEEKLY;BYDAY=MO"), false),
            Triple("daily", r("f", rrule = "FREQ=DAILY"), true),
            Triple("monthly on the 2nd", r("g", rrule = "RRULE:FREQ=MONTHLY;BYMONTHDAY=2"), true),
            Triple("monthly on the 15th", r("h", rrule = "FREQ=MONTHLY;BYMONTHDAY=15"), false),
            Triple("a numbered weekday is not guessed", r("i", rrule = "FREQ=MONTHLY;BYDAY=1WE"), false),
            Triple("yearly is not supported", r("j", rrule = "FREQ=YEARLY"), false),
        )
        for ((name, routine, want) in rows) assertEquals(want, RoutineSchedule.appliesOn(routine, wed), name)
        assertTrue(RoutineSchedule.appliesOn(r("k"), wed, nextDueDay = wed), "next_due_at is the day")
        assertFalse(RoutineSchedule.appliesOn(r("k"), wed, nextDueDay = RoutineSchedule.Day(2026, 12, 3)))
    }

    @Test fun intervalsCountFromTheNextDueDay() {
        val anchor = RoutineSchedule.Day(2026, 11, 25) // a Wednesday, a week before
        assertFalse(RoutineSchedule.ruleMatches("FREQ=WEEKLY;INTERVAL=2;BYDAY=WE", wed, anchor), "one week after the anchor is the off week")
        assertTrue(RoutineSchedule.ruleMatches("FREQ=WEEKLY;INTERVAL=2;BYDAY=WE", wed, RoutineSchedule.Day(2026, 11, 18)), "two weeks after")
        assertTrue(RoutineSchedule.ruleMatches("FREQ=DAILY;INTERVAL=3", wed, RoutineSchedule.Day(2026, 11, 29)))
        assertFalse(RoutineSchedule.ruleMatches("FREQ=DAILY;INTERVAL=3", wed, RoutineSchedule.Day(2026, 11, 30)))
        assertTrue(RoutineSchedule.ruleMatches("FREQ=WEEKLY;INTERVAL=2;BYDAY=WE", wed, null), "no anchor: the interval is not applied")
    }

    @Test fun slotsCarryTheWindowTheAnchorAndTodaysReport() {
        val slots = RoutineSchedule.slots(
            listOf(
                r("late", days = setOf(3), ws = 18 * 60, we = 20 * 60, essential = true), r("none", days = setOf(3)), r("anchored", days = setOf(3), anchor = "07:30", reported = "done"),
                r("word", days = setOf(3), anchor = "evening"), r("odd", days = setOf(3), anchor = "after the news"), r("off", days = setOf(1)),
            ), wed, dayStart,
        )
        assertEquals(listOf("anchored", "late", "word", "none", "odd"), slots.map { it.routineId }, "by window start (then title), no time last")
        val late = slots.first { it.routineId == "late" }
        assertEquals(at("18:00") to at("20:00"), late.startMs to late.endMs); assertEquals("late|2026-12-02", late.key)
        assertEquals(at("07:30"), slots.first { it.routineId == "anchored" }.endMs, "an anchor is a point")
        assertEquals(at("18:00"), slots.first { it.routineId == "word" }.startMs)
        assertNull(slots.first { it.routineId == "odd" }.startMs, "an anchor it does not understand gives no time")
    }

    @Test fun aSlotIsRaisedOnlyAtTheEndOfItsWindowWhenEssentialOrTiedAndUnreported() {
        fun raise(s: RoutineSchedule.Slot) = s.raiseAtMs
        fun slot(essential: Boolean = false, tied: Boolean = false, reported: String? = null, end: Long? = at("20:00")) = RoutineSchedule.Slot("x", "X", "2026-12-02", at("18:00"), end, essential, tied, reported)
        assertEquals(at("20:00"), raise(slot(essential = true)))
        assertEquals(at("20:00"), raise(slot(tied = true)))
        assertNull(raise(slot()), "neither essential nor tied: a line in the brief")
        assertNull(raise(slot(essential = true, end = null)), "no window, no raise")
        for (closed in listOf("done", "skipped", "missed")) assertNull(raise(slot(essential = true, reported = closed)), "$closed closes the slot")
        for (open in listOf("partial", "unsure")) assertEquals(at("20:00"), raise(slot(essential = true, reported = open)), "$open leaves it open")
    }

    @Test fun candidatesSkipWhatWasTalkedAboutSinceTheWindowOpenedOrIsLongPast() {
        val s = RoutineSchedule.Slot("x", "X", "2026-12-02", at("18:00"), at("20:00"), true, false, null)
        assertEquals(1, RoutineSchedule.candidates(listOf(s), at("19:00")).size)
        val c = RoutineSchedule.candidates(listOf(s), at("19:00")).single()
        assertEquals(at("20:00") to "slot:x|2026-12-02", c.dueMs to c.moveId)
        assertEquals(0, RoutineSchedule.candidates(listOf(s), at("19:00"), talkedAbout = listOf("x" to at("18:30"))).size, "talked about since the window opened")
        assertEquals(1, RoutineSchedule.candidates(listOf(s), at("19:00"), talkedAbout = listOf("x" to at("09:00"))).size, "talked about this morning does not count")
        assertEquals(0, RoutineSchedule.candidates(listOf(s), at("20:00") + WakePlanner.OVERDUE_GRACE_MS + 1).size, "long past")
    }

    @Test fun theSkillsPerDayMovesAboutARoutineWithASlotAreIgnoredButThePersonsOwnAreKept() {
        val s = RoutineSchedule.Slot("x", "X", "2026-12-02", at("09:00"), at("10:00"), false, false, null)
        val skill = Intention("x", "X", at("09:00"), moveId = "m1", by = "phone-skill")
        val unstamped = Intention("x", "X", at("09:00"), moveId = "m2")
        val geminiPre = Intention("x", "X", at("08:30"), action = "coach-toward", moveId = "g1", by = "gemini:22")
        val geminiAtEnd = Intention("x", "X", at("10:00"), action = "remind", moveId = "g2", by = "gemini:22")
        val mine = Intention("x", "X", at("10:00"), "check-in", "later", "phone:c1", "normal", "phone")
        val other = Intention("y", "Y", at("09:00"), moveId = "m3")
        assertEquals(
            listOf(geminiPre, mine, other),
            RoutineSchedule.withoutCovered(listOf(skill, unstamped, geminiPre, geminiAtEnd, mine, other), listOf(s)),
        )
        assertEquals(listOf(skill, other), RoutineSchedule.withoutCovered(listOf(skill, other), emptyList()))
    }

    @Test fun theWorkingSetsSlotsExpandAcrossMidnightWithoutStaleYesterdaysReported() {
        val row = mapOf(
            "ready" to json(1),
            "routines" to json(listOf(
                mapOf(
                    "id" to "gym", "title" to "Gym", "essential" to true,
                    "win_start" to 1080, "win_end" to 1200, "today" to true,
                    "days" to listOf(3, 4), "reported" to "done",
                    "reports" to listOf(mapOf("d" to "2026-12-02", "t" to "done", "c" to 1)),
                    "vis" to "normal",
                ),
                mapOf("id" to "rule", "title" to "Rule", "today" to false, "rrule" to "FREQ=WEEKLY;BYDAY=WE", "vis" to "normal"),
                mapOf("id" to "other", "title" to "Other", "today" to false, "rrule" to "FREQ=WEEKLY;BYDAY=MO", "vis" to "normal"),
            )),
        )
        val ws = WorkingSetReader.fromRow(row, at("12:00"), "c", "UTC")
        assertEquals(listOf("gym"), ws.routines.map { it.id }, "what Today and the prompt list is what the graph chose")
        assertEquals(setOf("rule", "other"), ws.ruleRoutines.map { it.id }.toSet())
        val slotsWed = RoutineSchedule.slots(ws, "2026-12-02", dayStart, clock::localDate)
        assertEquals(setOf("gym", "rule"), slotsWed.map { it.routineId }.toSet())
        assertEquals("done", slotsWed.first { it.routineId == "gym" }.reported)

        // Midnight rollover to Thursday 2026-12-03: Wed-only rrule drops off, Thu-matching `gym` stays open (yesterday's `reported='done'` ignored).
        val slotsThu = RoutineSchedule.slots(ws, "2026-12-03", dayStart + 86_400_000L, clock::localDate)
        assertEquals(listOf("gym"), slotsThu.map { it.routineId })
        assertEquals(null, slotsThu.single().reported, "yesterday's reported must not close today's slot")

        // Monday 2026-12-07: cached `ruleRoutines` still expand across days even before a Neo4j refresh.
        val monStart = clock.parseLocal("2026-12-07T00:00")!!
        val slotsMon = RoutineSchedule.slots(ws, "2026-12-07", monStart, clock::localDate)
        assertEquals(listOf("other"), slotsMon.map { it.routineId })
    }

    @Test fun theWakePlannerRaisesAnEssentialSlotAtTheEndOfItsWindowAndIgnoresTheSkillsMove() {
        val rules = WakeRules(enabled = true, quietHours = false, floorMs = 48 * 3_600_000L)
        val s = RoutineSchedule.Slot("gym", "Gym", "2026-12-02", at("18:00"), at("20:00"), true, false, null)
        val skillMove = Intention("gym", "Gym", at("09:00"), moveId = "m1", by = "phone-skill")
        val ws = WorkingSetReader.fromRow(mapOf("ready" to json(1)), at("09:00"), "c", "UTC").copy(intentions = listOf(skillMove))
        val plan = WakePlanner.next(at("09:00"), ws, rules, WakeLog(lastWakeAt = at("08:59")), 0, 0, clock, slots = listOf(s))!!
        assertEquals(WakeReason.PLANNED to at("20:00"), plan.reason to plan.at, "the slot's end, not the skill's 09:00 Move")
        assertEquals("slot:gym|2026-12-02", plan.moveId)
        val after = WakePlanner.next(at("20:30"), ws.copy(intentions = emptyList()), rules, WakeLog(lastWakeAt = at("20:29")), 0, 0, clock, slots = listOf(s), talkedAbout = listOf("gym" to at("20:30")))!!
        assertEquals(WakeReason.FLOOR, after.reason, "raised once")
    }

    @Test fun anchorRangeResolvesBandWordsFromAnchorsWhileAnchorMinuteKeepsDefaults() {
        assertEquals(8 * 60, RoutineSchedule.anchorMinute("morning"))
        assertEquals(15 * 60, RoutineSchedule.anchorMinute("afternoon"))
        assertEquals(18 * 60, RoutineSchedule.anchorMinute("evening"))
        assertEquals(21 * 60, RoutineSchedule.anchorMinute("night"))

        val anchors = listOf(
            Basics.Anchor("Wake", 7 * 60 + 30, "wake"),
            Basics.Anchor("Lunch", 13 * 60, "meal"),
            Basics.Anchor("Sleep", 23 * 60 + 30, "sleep"),
        )
        assertEquals(7 * 60 + 30 to 13 * 60, RoutineSchedule.anchorRange("morning", anchors, isoDay = 3))
        assertEquals(13 * 60 to 18 * 60, RoutineSchedule.anchorRange("afternoon", anchors, isoDay = 3, freeFromHour = 18))
        assertEquals(18 * 60 to 22 * 60, RoutineSchedule.anchorRange("evening", anchors, isoDay = 3, freeFromHour = 18))
        assertEquals(22 * 60 to 23 * 60 + 30, RoutineSchedule.anchorRange("night", anchors, isoDay = 3, freeFromHour = 18))
        assertEquals(7 * 60 + 30 to 7 * 60 + 30, RoutineSchedule.anchorRange("07:30", anchors, isoDay = 3))
        assertNull(RoutineSchedule.anchorRange("after the news", anchors, isoDay = 3))

        val row = mapOf(
            "ready" to json(1),
            "person_anchors" to json(Basics.anchorsToJson(anchors)),
            "routines" to json(listOf(
                mapOf("id" to "walk", "title" to "Evening walk", "essential" to false, "today" to true, "days" to listOf(3), "time_anchor" to "evening", "vis" to "normal"),
            )),
        )
        val ws = WorkingSetReader.fromRow(row, at("12:00"), "c", "UTC")
        val slot = RoutineSchedule.slots(ws, "2026-12-02", dayStart, clock::localDate, freeFromHour = 18).single()
        assertEquals(at("18:00") to at("22:00"), slot.startMs to slot.endMs)
        assertTrue((slot.endMs!! - slot.startMs!!) / 60_000L > LivingDay.SLOT_BLOCK_MAX_MIN)
    }
}
