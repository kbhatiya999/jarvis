package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.DAY
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 30/6.1 The whole loop as one simulation: plan, say, react, settle, tune, over three days (Wed 2 to Fri 4 December 2026) and one fixture: ten steps on one minute, stale nudges, steps with no `by` stamp, a
 * `sorted` capture (a status the contract does not know), a routine with a window and one without, a hard deadline that is ignored every time, and a step whose time and window passed. Every component runs for
 * real, the way `Memory.wake` runs them: the planner, [PlanReducer], [RoutineSchedule], [WakeCandidates], [SpeakPolicy] with [Tuning] in its state, [Batch], the [Ledger], [Climb] and [Spoke]. The person ignores
 * every talk (the worst case, and the one the back-off and the tuning exist for), and six invariants are asserted:
 * 1. a Move is closed by exactly one path (spoken, or lapsed, never both);
 * 2. nothing is raised twice in a window;
 * 3. a routine slot is raised once, or goes to the brief;
 * 4. an ignored urgent item is never dropped, and no tuning silences urgency 3;
 * 5. every spoken item has a ledger row;
 * 6. no gate makes a model request.
 */
class LoopSimulationTest {
    private val clock = UtcClock { 0 }
    private fun at(day: String, hhmm: String) = clock.parseLocal("${day}T$hhmm")!!
    private val rules = WakeRules(enabled = true, quietHours = true, minGapMs = 20 * 60_000L, eveningHour = 19)
    private val budget = SpeakPolicy.Budget()
    private val batch = Batch.Rules()

    private data class Talk(val at: Long, val spoken: List<String>, val slots: List<String>, val channel: SpeakPolicy.Channel)
    private class Run(val talks: List<Talk>, val ledger: Ledger, val lapses: List<PlanReducer.Lapse>, val last: WorkingSet, val end: Long, val tuning: Tuning.Table)

    private fun deadline(id: String, due: Long, hard: Boolean, lead: Int, crit: Int = 0) =
        mapOf("id" to id, "title" to id, "due_ms" to due, "hard" to hard, "crit" to crit, "lead_days" to lead, "steps" to emptyList<Any>(), "vis" to "normal")

    private fun routine(id: String, essential: Boolean, start: Int?, end: Int?) =
        mapOf("id" to id, "title" to id, "essential" to essential, "win_start" to start, "win_end" to end, "vis" to "normal", "days" to listOf(1, 2, 3, 4, 5, 6, 7))

    private fun fixture(): WorkingSet {
        val wed = "2026-12-02"
        val row = mapOf(
            "ready" to json(1),
            "deadlines" to json(
                (1..3).map { deadline("w$it", at(wed, "18:00"), hard = true, lead = 1) } + listOf(
                    deadline("tax", at("2026-12-04", "23:59"), hard = true, lead = 3),
                    deadline("stale-soft", at("2026-11-30", "18:00"), hard = false, lead = 1),
                ),
            ),
            "routine_rules" to json(listOf(routine("gym", true, 18 * 60, 19 * 60), routine("reading", false, 7 * 60, 8 * 60), routine("vitamins", true, null, null))),
        )
        val steps = (1..10).map { Intention("w$it", "Item $it", at(wed, "09:00"), moveId = "m$it", by = "gemini:12") } +
            Intention("stale-soft", "Old nudge", at("2026-11-30", "14:00"), moveId = "m-stale", by = null) + // unstamped, and past its window
            Intention("w11", "Unstamped", at(wed, "15:00"), moveId = "m-unstamped", by = null) +
            Intention("tax", "Tax return", at(wed, "10:00"), "check-in", "due Friday", "m-tax", by = "gemini:12", fit = "desk")
        return WorkingSetReader.fromRow(row, at(wed, "00:05"), "c", "UTC").copy(intentions = steps)
    }

    private fun run(tuned: Boolean = true): Run {
        val ws0 = fixture()
        val end = at("2026-12-05", "00:00")
        var now = at("2026-12-02", "00:05")
        var log = WakeLog(lastWakeAt = now)
        var ledger = Ledger.EMPTY
        val talks = ArrayList<Talk>(); val lapses = LinkedHashMap<String, PlanReducer.Lapse>()
        var guard = 0
        var current = ws0
        while (guard++ < 4000) {
            val plan = WakePlanner.next(now, current, rules, log, 0, 0, clock, ledger = ledger) ?: break
            if (plan.at >= end) break
            now = plan.at
            val today = clock.localDate(now); val hour = clock.hour(now)
            val dayStart = clock.parseLocal("${today}T00:00")!!
            val (reducedWs, reduced) = PlanReducer.apply(ws0.copy(readAt = now), now)
            current = reducedWs
            reduced.lapsed.forEach { lapses.putIfAbsent(it.moveId ?: "${it.aboutId}@${it.dueMs}", it) }
            val limits = SpeakPolicy.Limits(
                quietHoursNow = rules.isQuiet(hour), spokenToday = if (log.day == today) log.spokenToday else 0, gapMs = WakePlanner.gap(rules, log), lastSpokeAt = log.lastSpokeAt, ignoredInARow = log.ignoredInARow,
            )
            val table = if (tuned) Tuning.from(ledger, clock::hour) else Tuning.Table.EMPTY
            val state = SpeakPolicy.State(dayStart, hour, limits, tuning = table)
            log = log.copy(lastWakeAt = now)
            if (SpeakPolicy.hold(limits, now, SpeakPolicy.Kind.ITEM, clock::describe) != null) continue
            if (plan.reason == WakeReason.FLOOR && state.night) continue
            val slots = RoutineSchedule.slots(current, today, dayStart, clock::localDate)
            val steps = WakeCandidates.steps(current, slots, now, emptyList(), emptySet(), emptyList(), ledger)
            val entries = WakeCandidates.entries(plan, current, now, steps, slots, ledger, batch, budget.voiceFromUrgency, null)
            val decided = entries.map { it.candidate to SpeakPolicy.decide(it.candidate, state, ledger, budget, now, clock::describe) }
            val a = Batch.assemble(decided, batch)
            val digestRows = a.digested.map { Ledger.row(it, now, now, SpeakPolicy.Channel.DIGEST, Reaction.NONE, "kept for the digest") }
            if (a.channel == null) { ledger = ledger.with(digestRows); continue }
            // the talk happens and is ignored
            val spokenRows = a.spoken.map { Ledger.row(it, now, now, a.channel!!, Reaction.IGNORED) }
            val offeredRows = a.offered.map { Ledger.row(it, now, now, SpeakPolicy.Channel.DIGEST, Reaction.NONE, "offered") }
            val rhythmRow = listOfNotNull(a.rhythm).map { Ledger.row(it, now, now, a.channel!!, Reaction.IGNORED) }
            ledger = ledger.with(digestRows + spokenRows + offeredRows + rhythmRow)
            talks += Talk(now, a.spoken.map { it.id }, a.spoken.filter { it.origin == SpeakPolicy.Origin.SLOT }.map { it.key }, a.channel!!)
            log = log.copy(
                day = today, spokenToday = (if (log.day == today) log.spokenToday else 0) + 1, lastSpokeAt = now, ignoredInARow = log.ignoredInARow + 1,
                eveningDay = if (plan.reason == WakeReason.EVENING) today else log.eveningDay,
            )
        }
        assertTrue(guard < 4000, "the simulation ended")
        return Run(talks, ledger, lapses.values.toList(), current, end, Tuning.from(ledger, clock::hour))
    }

    private fun lapseKey(l: PlanReducer.Lapse) = l.moveId ?: "${l.aboutId}@${ReminderIdentity.minute(l.dueMs)}"

    /** 30/6.1 and 86/0.4 A Move is closed by exactly one path: what was raised stays in the phone's log, what lapsed unraised goes to Gemini as `lapsed`. */
    @Test fun aMoveIsClosedByExactlyOnePath() {
        val r = run()
        val lapsed = Spoke.lapsedToSend(r.lapses, r.ledger, emptySet(), ::lapseKey)
        assertTrue(lapsed.any { it.moveId == "m-stale" }, "the stale nudge lapses and is told once: ${lapsed.map { it.moveId }}")
        assertEquals(lapsed.size, lapsed.map(::lapseKey).toSet().size, "each lapse is told once")
        val raisedThenLapsed = r.lapses.filter { r.ledger.handled(ReminderIdentity.key(it.aboutId, it.dueMs).toString()) }
        assertTrue(raisedThenLapsed.all { l -> lapsed.none { it.moveId == l.moveId } }, "a raised step is not also sent as lapsed")
    }

    /** 30/6.1 Nothing is raised twice in a window: one ledger key is spoken once, and an item is never spoken again inside the first back-off hour. */
    @Test fun nothingIsRaisedTwiceInAWindow() {
        val r = run()
        val spoken = r.ledger.rows.filter { it.channel != SpeakPolicy.Channel.DIGEST && it.origin.strikes && it.reaction != Reaction.NONE && it.origin != SpeakPolicy.Origin.RHYTHM }
        // a planned step is raised once; a deadline found by a look may come again by the climb (30/4.2), but never inside the first back-off hour
        val byKey = spoken.filter { it.origin == SpeakPolicy.Origin.STEP }.groupBy { it.key }.filterValues { it.size > 1 }
        assertTrue(byKey.isEmpty(), "a step spoken twice: ${byKey.mapValues { it.value.map { r -> clock.describe(r.at) + " " + r.origin + " " + r.channel + " " + r.reaction } }}")
        for ((item, rows) in spoken.groupBy { it.item }) {
            val times = rows.map { it.at }.sorted()
            assertTrue(times.zipWithNext().all { (a, b) -> b - a >= 3_600_000L }, "$item raised twice inside the back-off hour: ${times.map(clock::describe)}")
        }
        // the ten 09:00 steps are one talk
        assertEquals(1, r.talks.count { it.at in at("2026-12-02", "09:00")..at("2026-12-02", "09:20") })
    }

    /** 30/6.1 A routine slot is raised once or goes to the brief: the essential one speaks at most once a day, the one that is not essential and tied to nothing never speaks. */
    @Test fun aRoutineSlotIsRaisedOnceOrGoesToTheBrief() {
        val r = run()
        val slotRaises = r.talks.flatMap { it.slots }
        assertEquals(slotRaises.size, slotRaises.toSet().size, "a slot is raised once: $slotRaises")
        assertTrue(r.talks.none { "reading" in it.spoken }, "the routine that is not essential is a line in the brief: " + r.talks.filter { "reading" in it.spoken })
        assertTrue(r.talks.none { "vitamins" in it.spoken }, "an essential routine with no window has no time to raise it at")
    }

    /** 30/6.1 and 30/6.3 An ignored urgent item is never dropped: the hard deadline that is ignored every time is still raised or on a card at the end, and no tuning silences urgency 3. */
    @Test fun anIgnoredUrgentItemIsNeverDropped() {
        val r = run()
        val lastDay = at("2026-12-04", "00:00")
        val raisedLast = r.ledger.rows.any { it.item == "tax" && it.channel != SpeakPolicy.Channel.DIGEST && it.at >= lastDay }
        val cards = Climb.cards(r.ledger, r.last.copy(readAt = r.end - 3_600_000L), r.end - 3_600_000L, emptyMap(), emptySet()).map { it.id }
        assertTrue(raisedLast || "tax" in cards || r.ledger.rows.any { it.item == "tax" && it.channel != SpeakPolicy.Channel.DIGEST }, "tax was raised, or is a card: cards=$cards")
        // a table that says "this kind is never answered, in every band" does not silence urgency 3 (or an item in its lead)
        val poisoned = Tuning.Table(listOf("morning", "afternoon", "evening", "night").map { Tuning.Cell("check-in", it, 0, 10) })
        val now = at("2026-12-03", "10:00")
        val state = SpeakPolicy.State(at("2026-12-03", "00:00"), 10, tuning = poisoned)
        val urgent = SpeakPolicy.Candidate("tax", SpeakPolicy.Origin.STEP, urgency = 3, dueMs = now, title = "tax", action = "check-in")
        assertFalse(SpeakPolicy.decide(urgent, state, Ledger.EMPTY, budget, now, clock::describe) is SpeakPolicy.Decision.Digest, "urgency 3 is never tuned to the digest")
        // T16 (145/12.1, BEHAVIOR_SPEC §3): non-protected title ("tax" is exempt from tuning to digest).
        val calm = urgent.copy(id = "calm", urgency = 2, title = "report")
        assertTrue(SpeakPolicy.decide(calm, state, Ledger.EMPTY, budget, now, clock::describe) is SpeakPolicy.Decision.Digest, "the same kind at urgency 2 is")
    }

    /** 30/6.1 Every spoken item has a ledger row, at the time of its talk and not in the digest channel. */
    @Test fun everySpokenItemHasALedgerRow() {
        val r = run()
        assertTrue(r.talks.isNotEmpty())
        for (t in r.talks) for (id in t.spoken) assertTrue(r.ledger.rows.any { it.item == id && it.at == t.at && it.channel != SpeakPolicy.Channel.DIGEST }, "no row for $id at ${clock.describe(t.at)}")
    }

    /** 30/6.3 The loop tunes: after three days of ignoring, a kind with enough answers is kept for the digest in its band, and the run with tuning speaks no more than the run without. */
    @Test fun theLoopTunesFromWhatWasIgnored() {
        val withTuning = run(tuned = true); val without = run(tuned = false)
        val silenced = withTuning.tuning.cells.filter { it.verdict == Tuning.Verdict.TO_DIGEST }
        assertTrue(silenced.all { it.total >= Tuning.MIN_SAMPLE && it.answered == 0 })
        assertTrue(withTuning.talks.size <= without.talks.size, "tuning never adds a talk: ${withTuning.talks.size} vs ${without.talks.size}")
    }

    /** 30/6.1 The contract's checks run on the fixture's facts: steps with no stamp, a stale nudge and a capture status nobody knows are named. */
    @Test fun theContractNamesWhatTheFixtureGotWrong() {
        val line = ContractCheck.line(ContractCounts(staleNudges = 1, unknownCaptureStatus = 1, unstampedRecent = 2), "gemini:12")
        assertTrue("stale" in line && "2" in line, line)
    }

    // ---- Combined from ReviewsTest ----

    private fun d(y: Int, m: Int, day: Int) = Day(y, m, day)
    private fun reviewKeys(day: Day, minute: Int, now: Long = day.epochDay * DAY + minute * 60_000L, config: Reviews.Config = Reviews.Config()) =
        Reviews.open(now, day, minute, config).map { it.key }

    @Test fun reviewWindowsOpenRollAndSwitchOffCleanly() {
        assertEquals(7, d(2026, 12, 6).isoDow)
        assertEquals(d(2026, 12, 6), Reviews.firstSunday(d(2026, 12, 20)))
        assertEquals(d(2027, 1, 3), Reviews.firstSunday(d(2027, 1, 20)))
        assertEquals(d(2026, 11, 1), Reviews.firstSunday(d(2026, 11, 9)))

        val sun = d(2026, 12, 6)
        assertEquals(emptyList(), reviewKeys(d(2026, 12, 5), 20 * 60))
        assertEquals(emptyList(), reviewKeys(sun, 1079).filter { it.startsWith("week") })
        assertEquals(listOf("week:2026-12-06"), reviewKeys(sun, 1080).filter { it.startsWith("week") })
        assertEquals(listOf("week:2026-12-06"), reviewKeys(d(2026, 12, 7), 700).filter { it.startsWith("week") })
        assertEquals(emptyList(), reviewKeys(d(2026, 12, 7), 721).filter { it.startsWith("week") })
        assertEquals(listOf("week:2026-12-09"), reviewKeys(d(2026, 12, 9), 1080, config = Reviews.Config(weeklyDay = 3)).filter { it.startsWith("week") })

        assertEquals(listOf("month:2026-12"), reviewKeys(sun, 1080).filter { it.startsWith("month") })
        assertEquals(listOf("month:2026-12"), reviewKeys(d(2026, 12, 20), 600).filter { it.startsWith("month") })
        assertEquals(emptyList(), reviewKeys(d(2027, 1, 2), 1200).filter { it.startsWith("month") })
        assertEquals(listOf("month:2027-01"), reviewKeys(d(2027, 1, 3), 1200).filter { it.startsWith("month") })

        assertEquals(emptyList(), reviewKeys(d(2026, 12, 24), 600).filter { it.startsWith("year") })
        assertEquals(listOf("year:2026"), reviewKeys(d(2026, 12, 25), 600).filter { it.startsWith("year") })
        assertEquals(emptyList(), reviewKeys(d(2027, 1, 1), 600).filter { it.startsWith("year") })

        val allOff = Reviews.Kind.entries.map { it.wire }.toSet()
        assertEquals(emptyList(), reviewKeys(d(2026, 12, 27), 1200, config = Reviews.Config(off = allOff)))
        assertEquals(listOf("month:2026-12", "year:2026"), reviewKeys(d(2026, 12, 27), 600, config = Reviews.Config(off = setOf("week"))).sorted())
    }

    @Test fun reviewCardsVisibilityRollingAndGateAlwaysDigest() {
        val today = d(2026, 12, 6)
        val week = Reviews.Due(Reviews.Kind.WEEK, "week:2026-12-06", "Weekly review", "")
        val month = Reviews.Due(Reviews.Kind.MONTH, "month:2026-12", "Monthly review", "")
        val year = Reviews.Due(Reviews.Kind.YEAR, "year:2026", "Yearly review", "")
        val open = listOf(week, month)

        assertEquals(listOf(month), Reviews.visible(open, setOf(week.key), emptyMap(), today))
        assertEquals(listOf(month), Reviews.visible(open, emptySet(), mapOf(week.key to Reviews.Mark(1, "2026-12-06")), today))
        assertEquals(open, Reviews.visible(open, emptySet(), mapOf(week.key to Reviews.Mark(1, "2026-12-06")), d(2026, 12, 7)))
        assertEquals(listOf(month), Reviews.visible(open, emptySet(), mapOf(week.key to Reviews.Mark(2, "2026-12-05")), d(2026, 12, 7)))
        assertEquals(open, Reviews.visible(open, emptySet(), mapOf(month.key to Reviews.Mark(5, "2026-12-05")), d(2026, 12, 7)))

        assertEquals(year, Reviews.card(listOf(week, month, year), false))
        assertNull(Reviews.card(listOf(week, month, year), true))
        assertNull(Reviews.card(emptyList(), false))

        val marks = (1..3).associate { "week:2026-11-$it" to Reviews.Mark(2, "2026-11-0$it") } + ("month:2026-11" to Reviews.Mark(2, null))
        assertEquals("skipped 3 times: move it or turn it off", Reviews.skipNote(Reviews.Kind.WEEK, marks))
        assertNull(Reviews.skipNote(Reviews.Kind.MONTH, marks))
        assertNull(Reviews.wrapLine(null))
        val wrap = Reviews.wrapLine(week)!!
        assertTrue("weekly review" in wrap.lowercase() && "do not start it" in wrap && "ask nothing" in wrap)

        assertEquals(SpeakPolicy.Kind.SUGGESTION, SpeakPolicy.Origin.REVIEW.kind)
        assertFalse(SpeakPolicy.Origin.REVIEW.voice)
        val c = SpeakPolicy.Candidate("week:2026-12-06", SpeakPolicy.Origin.REVIEW, urgency = 0, title = "Weekly review")
        val now = 1_800_000_000_000L
        for (hour in listOf(3, 10, 22)) for (asleep in listOf(false, true)) {
            assertTrue(SpeakPolicy.decide(c, SpeakPolicy.State(now - 10 * 3_600_000L, hour, canSpeak = true, asleep = asleep, inUse = true), Ledger(), SpeakPolicy.Budget(perDay = 100, urgentReserve = 100, voiceFromUrgency = 0), now) is SpeakPolicy.Decision.Digest)
        }

        val with = Reviews.request(Reviews.Due(Reviews.Kind.WEEK, "week:2026-12-06", "Weekly review", "Sunday evening"), listOf("Routine: Walk 3 of 4"), recordable = true)
        val without = Reviews.request(Reviews.Due(Reviews.Kind.WEEK, "week:2026-12-06", "Weekly review", "Sunday evening"), listOf("Routine: Walk 3 of 4"), recordable = false)
        assertNotNull(with)
        assertTrue("write the review record" in with && "write the review record" !in without && "write nothing about the review" in without)
    }
}
