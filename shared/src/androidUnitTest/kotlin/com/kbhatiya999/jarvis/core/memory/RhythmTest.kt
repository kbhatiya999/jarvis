package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Candidate
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 30/4.3 and 30/5.1 What Today and the briefs show that is not an interruption, and when the day's rhythm happens: the digest, the Gemini card's words, the morning event, the brief and the sort time. */
class RhythmTest {
    private val hour = 3_600_000L
    private val now = 1_800_000_000_000L
    private val clock = UtcClock { 0 }
    private fun kept(id: String, at: Long, reason: String = "kept for the digest", origin: Origin = Origin.STEP, channel: Channel = Channel.DIGEST, title: String = "Item $id") =
        Ledger.row(Candidate(id, origin, 1, at, title), at, at, channel, Reaction.NONE, reason)

    // ---- the digest

    @Test fun theDigestIsWhatWasKeptAsideAndNotRaisedSince() {
        val ledger = Ledger(listOf(
            kept("a", now - 2 * hour), kept("b", now - hour),
            kept("c", now - 3 * hour), Ledger.row(Candidate("c", Origin.STEP, 2, now, "Item c"), now - hour, now - hour, Channel.VOICE, Reaction.ANSWERED), // raised and answered after it was kept
            kept("old", now - 30 * hour),
            kept("notice", now - hour, origin = Origin.OPEN_GEMINI), kept("blank", now - hour, title = ""),
        ))
        val items = Digest.items(ledger, now)
        assertEquals(listOf("b", "a"), items.map { it.id }, "newest first; raised since, too old, a notice and a blank title are not in it")
        assertEquals(listOf("a"), Digest.items(ledger, now, excluding = setOf("b")).map { it.id }, "the cards' items are not repeated")
        assertEquals("2 things kept for later", Digest.title(2)); assertEquals("1 thing kept for later", Digest.title(1))
        assertEquals(Digest.MAX_SHOWN, Digest.items(Ledger((1..20).map { kept("i$it", now - it * 60_000L) }), now).size)
    }

    // ---- the Gemini backlog

    @Test fun theBacklogIsTalksChangesRequestsAndTheOldest() {
        val ready = listOf(ChangesReady.Ready("c1", 4, 1, now - 11 * hour), ChangesReady.Ready("c2", 3, 0, now - hour))
        val b = GeminiBacklog.of(ready, phoneChangeTimes = listOf(now - 20 * hour), trayTimes = listOf(now - 2 * hour))
        assertEquals(GeminiBacklog.Backlog(2, 8, 1, now - 20 * hour), b)
        assertEquals("Waiting for Gemini: 2 talks, 8 changes, 1 request, oldest 20 h", b.title(now))
        assertEquals("Waiting for Gemini: 10 talks, 7 changes, oldest 11 h", GeminiBacklog.Backlog(10, 7, 0, now - 11 * hour).title(now), "the shape page 30 names")
        assertEquals("Waiting for Gemini: 1 talk, oldest 5 min", GeminiBacklog.Backlog(1, 0, 0, now - 5 * 60_000L).title(now))
        assertFalse(GeminiBacklog.of(emptyList(), emptyList(), emptyList()).any, "nothing waits: no card")
        assertEquals("3 d", GeminiBacklog.hours(72 * hour)); assertEquals("47 h", GeminiBacklog.hours(47 * hour))
        assertEquals("Tap to hand it to Gemini in one go. 2 things kept for later on Today.", GeminiBacklog.noticeText(b, 2))
    }

    // ---- the morning

    @Test fun theMorningIsTheFirstUnlockAfterTheQuietWindowOnceADay() {
        assertTrue(Morning.due(hour = 8, quietNow = false, today = "2026-12-03", lastDay = "2026-12-02", on = true))
        assertFalse(Morning.due(8, false, "2026-12-03", "2026-12-03", true), "a second unlock the same day gets no second brief")
        assertFalse(Morning.due(5, true, "2026-12-03", "2026-12-02", true), "an unlock inside the quiet window is not the morning")
        assertFalse(Morning.due(8, false, "2026-12-03", "2026-12-02", false), "the brief is switched off")
        assertFalse(Morning.due(17, false, "2026-12-03", "2026-12-02", true), "after ${Morning.UNTIL_HOUR}:00 the evening wrap takes over the day")
        assertTrue(Morning.due(13, false, "2026-12-03", null, true), "a late riser's first unlock still is the morning")
    }

    @Test fun aWeekOfUnlocksGivesOneMorningADayAndNoneInTheNight() {
        var last: String? = null
        val mornings = ArrayList<Long>()
        val start = clock.parseLocal("2026-12-02T00:00")!!
        // an unlock every 40 minutes for seven days, with quiet hours on (23:00 to 07:00)
        var t = start
        while (t < start + 7 * 24 * hour) {
            val h = clock.hour(t)
            if (Morning.due(h, com.kbhatiya999.jarvis.core.HourRange.NIGHT.contains(h), clock.localDate(t), last, true)) { last = clock.localDate(t); mornings += t }
            t += 40 * 60_000L
        }
        assertEquals(7, mornings.size, "one a day: " + mornings.map { clock.describe(it) })
        assertTrue(mornings.all { clock.hour(it) == 7 }, "each is the first unlock after 07:00: " + mornings.map { clock.describe(it) })
    }

    @Test fun theBriefHasTheDaysRoutinesThePassedDeadlineAndTheDigestAndNothingWhenThereIsNothing() {
        val slots = listOf(
            RoutineSchedule.Slot("r1", "Medication", "2026-12-02", null, now + 2 * hour, essential = true, tied = false, reported = null),
            RoutineSchedule.Slot("r2", "Gym", "2026-12-02", null, now + 5 * hour, essential = false, tied = false, reported = null),
            RoutineSchedule.Slot("r3", "Stretch", "2026-12-02", null, now + 1 * hour, essential = false, tied = false, reported = "done"),
            RoutineSchedule.Slot("r4", "Therapy", "2026-12-02", null, now + 3 * hour, essential = true, tied = false, reported = null, visibility = "private"),
        )
        val line = MorningBrief.slotsLine(slots) { "at ${it - now}" }!!
        assertTrue(line.startsWith("Today's routines: Medication by at 7200000 (essential); Gym by"), line)
        assertTrue("Stretch" !in line && "Therapy" !in line, "a done routine is not on the list and a private one is not spoken: $line")
        assertNull(MorningBrief.slotsLine(emptyList()) { it.toString() })
        val ws = WorkingSetReader.fromRow(mapOf("ready" to json(1), "deadlines" to json(listOf(mapOf("id" to "tax", "title" to "Pay the tax", "due_ms" to now - hour, "hard" to true, "crit" to 0, "lead_days" to 3, "steps" to emptyList<Any>(), "vis" to "normal")))), now, "c", "UTC")
        val text = MorningBrief.describe(slots, ws.deadlines.single(), listOf(Digest.Item("x", "A thing", "kept", now, 1, null)), { "earlier" }, maxItems = 3)!!
        assertTrue("at most 3 things" in text && "Medication" in text && "\"Pay the tax\" (id tax)" in text && "only time it is asked" in text && "1 thing kept for later: \"A thing\"" in text, text)
        assertNull(MorningBrief.describe(emptyList(), null, emptyList(), { it.toString() }, 3), "nothing to say: no brief")
        val many = MorningBrief.describe(emptyList(), null, (1..5).map { Digest.Item("d$it", "T$it", "", now, 0, null) }, { it.toString() }, 3)!!
        assertTrue("5 things kept for later" in many && "\"T1\"" !in many, "a long digest is counted, not read out: $many")
    }

    // ---- the sort time

    @Test fun theEveningWrapAndTheSortTimeAreOneTimeOfDay() {
        val log = WakeLog()
        val at = WakePlanner.nextEvening(clock.parseLocal("2026-12-02T10:00")!!, 20, log, clock, minute = 30)!!
        assertEquals(clock.parseLocal("2026-12-02T20:30"), at)
        assertEquals(clock.parseLocal("2026-12-03T20:30"), WakePlanner.nextEvening(at, 20, log, clock, 30), "after it, tomorrow's")
        assertEquals(clock.parseLocal("2026-12-03T20:30"), WakePlanner.nextEvening(clock.parseLocal("2026-12-02T10:00")!!, 20, WakeLog(eveningDay = "2026-12-02"), clock, 30), "not twice a day")
        val rules = WakeRules(enabled = true, quietHours = true, eveningHour = 20, eveningMinute = 30)
        val plan = WakePlanner.next(clock.parseLocal("2026-12-02T19:00")!!, null, rules.copy(floorMs = 12 * hour), WakeLog(lastWakeAt = clock.parseLocal("2026-12-02T18:50")!!), 0, 0, clock)!!
        assertEquals(WakeReason.EVENING, plan.reason); assertEquals(clock.parseLocal("2026-12-02T20:30"), plan.at)
    }
}
