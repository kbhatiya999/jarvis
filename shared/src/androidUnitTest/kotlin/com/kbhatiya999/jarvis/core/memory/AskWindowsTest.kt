package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.AskWindows.Span
import com.kbhatiya999.jarvis.core.memory.AskWindows.Window
import com.kbhatiya999.jarvis.core.memory.AskWindows.Windows
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Candidate
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Decision
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 40/4.1 Ask windows: the shape, the rules, the gate that obeys them and the planner that waits for them. All pure. */
class AskWindowsTest {
    private val clock = UtcClock { 0 }
    // 2027-01-15 is a Friday (ISO 5); 2027-01-16 a Saturday (6)
    private fun at(hhmm: String, day: String = "2027-01-15") = clock.parseLocal("${day}T$hhmm")!!
    private val weekdays = setOf(1, 2, 3, 4, 5)
    private val morning = Window("w1", weekdays, listOf(Span(9 * 60, 11 * 60)), perGo = 2, perDay = 3)

    @Test fun spansParseAndWrap() {
        assertEquals(Span(540, 660), Span.parse("09:00-11:00"))
        assertEquals(Span(540, 660), Span.parse("9-11"))
        assertEquals(Span(1320, 1440), Span.parse("22:00-24:00"))
        assertNull(Span.parse("nine to eleven")); assertNull(Span.parse("09:00-25:00"))
        assertTrue(23 * 60 in Span(22 * 60, 2 * 60) && 60 in Span(22 * 60, 2 * 60) && 12 * 60 !in Span(22 * 60, 2 * 60))
        assertTrue(600 !in Span(600, 600), "same time twice covers nothing")
    }

    @Test fun windowsReadFromTheWorkingSetRows() {
        val rows = (Json.parseToJsonElement("""[
            {"id":"a","days":[1,2,3,4,5],"ranges":["09:00-11:00","18:00-20:00"],"per_go":2,"per_day":3,"topic":null,"about":[]},
            {"id":"b","days":[6,7],"ranges":[],"per_go":null,"per_day":null,"topic":"MongoDB","about":["w-mongo"]},
            {"days":[1]}]""") as JsonArray).map { it as JsonObject }
        val w = AskWindows.fromRows(rows)
        assertEquals(2, w.all.size, "a row with no id is skipped")
        assertEquals(setOf(1, 2, 3, 4, 5), w.all[0].days); assertEquals(2, w.all[0].spans.size); assertEquals(2, w.all[0].perGo); assertEquals(3, w.all[0].perDay)
        assertTrue(w.all[1].isTopic && w.all[1].matches("w-mongo", "x") && w.all[1].matches("zz", "Learn mongodb indexes") && !w.all[1].matches("zz", "Learn Postgres"))
        assertEquals(listOf("weekdays 09:00 to 11:00, 18:00 to 20:00, up to 2 at a time, 3 times a day", "About \"MongoDB\": weekends all day"), AskWindows.lines(w))
    }

    @Test fun noWindowsChangesNothing() {
        val c = Candidate("w", Origin.STEP, 2, at("10:00"), "x")
        assertNull(AskWindows.closed(c, Windows.EMPTY, 5, 0, Ledger.EMPTY, at("00:00")))
        assertTrue(Windows.EMPTY.open(5, 0))
        assertEquals(Windows.EMPTY, AskWindows.effective(Windows.EMPTY, null))
    }

    @Test fun theGraphWinsOverTheLocalFallback() {
        val local = AskWindows.fallback(9, 17, 2, 0)
        assertNotNull(local); assertNull(AskWindows.fallback(0, 0, 0, 0))
        assertEquals(listOf("local"), AskWindows.effective(Windows.EMPTY, local).all.map { it.id })
        assertEquals(listOf("w1"), AskWindows.effective(Windows(listOf(morning)), local).all.map { it.id })
    }

    @Test fun hoursDaysAndCountsDecide() {
        val w = Windows(listOf(morning))
        val c = Candidate("w", Origin.STEP, 2, at("10:00"), "x")
        val day = at("00:00")
        assertNull(AskWindows.closed(c, w, 5, 10 * 60, Ledger.EMPTY, day), "Friday 10:00 is inside")
        assertEquals("outside your ask windows (today 09:00 to 11:00)", AskWindows.closed(c, w, 5, 13 * 60, Ledger.EMPTY, day))
        assertEquals("your ask windows are closed today", AskWindows.closed(c, w, 6, 10 * 60, Ledger.EMPTY, day))
        val three = Ledger((1..3).map { n -> Ledger.row(Candidate("o$n", Origin.STEP, 2, at("09:00"), "o$n"), at("09:00") + n, at("09:00") + n, Channel.VOICE, Reaction.ANSWERED) })
        assertEquals("your ask windows allow 3 a day and today's are used", AskWindows.closed(c, w, 5, 10 * 60, three, day))
        assertEquals(2, w.perGo(5)); assertNull(w.perGo(6)); assertEquals(3, w.perDay(5)); assertNull(w.perDay(6))
    }

    @Test fun aTopicWindowJudgesItsOwnItemsOnly() {
        val mongo = Window("m", setOf(6, 7), emptyList(), topic = "MongoDB")
        val w = Windows(listOf(morning, mongo))
        val onMongo = Candidate("w-m", Origin.STEP, 2, at("10:00"), "Learn MongoDB indexes")
        val other = Candidate("w-o", Origin.STEP, 2, at("10:00"), "Pay rent")
        val day = at("00:00")
        assertNotNull(AskWindows.closed(onMongo, w, 5, 10 * 60, Ledger.EMPTY, day), "MongoDB waits for the weekend, even inside the weekday hours")
        assertNull(AskWindows.closed(onMongo, w, 6, 15 * 60, Ledger.EMPTY, day), "Saturday afternoon, all day")
        assertNull(AskWindows.closed(other, w, 5, 10 * 60, Ledger.EMPTY, day))
        assertNotNull(AskWindows.closed(other, w, 6, 10 * 60, Ledger.EMPTY, day), "other things are closed on Saturday")
    }

    @Test fun nextOpenFindsTheNextWindowAndSkipsAFullDay() {
        val w = Windows(listOf(morning))
        val empty = Ledger.EMPTY
        assertEquals(at("09:00", "2027-01-18"), AskWindows.nextOpen(at("12:00"), w, clock, empty), "Friday noon: the next window is Monday 09:00")
        assertEquals(at("10:30"), AskWindows.nextOpen(at("10:30"), w, clock, empty), "already inside")
        val full = Ledger((1..3).map { n -> Ledger.row(Candidate("o$n", Origin.STEP, 2, at("09:00"), "o$n"), at("09:00") + n, at("09:00") + n, Channel.VOICE, Reaction.ANSWERED) })
        assertEquals(at("09:00", "2027-01-18"), AskWindows.nextOpen(at("10:30"), w, clock, full), "today's three are used: Monday")
        assertNull(AskWindows.nextOpen(at("10:30"), Windows(listOf(Window("x", setOf(1), listOf(Span(540, 541))))), clock, empty) { false }, "nothing acceptable in eight days")
    }

    // ---- the gate

    private val day = at("00:00")
    private fun state(minute: Int, dow: Int = 5, w: Windows = Windows(listOf(morning))) = SpeakPolicy.State(dayStartMs = day, hour = minute / 60, asks = w, dayOfWeek = dow, minute = minute)
    private fun decide(c: Candidate, s: SpeakPolicy.State, ledger: Ledger = Ledger.EMPTY) = SpeakPolicy.decide(c, s, ledger, SpeakPolicy.Budget(), at("10:00"))
    private val hard = Candidate("w-hard", Origin.STEP, 2, at("10:00"), "hard thing")

    @Test fun theGateHoldsWhatEarnsAnInterruptionOutsideTheWindows() {
        assertIs<Decision.Speak>(decide(hard, state(10 * 60)), "inside: unchanged")
        assertIs<Decision.Drop>(decide(hard, state(14 * 60)).also { assertTrue("ask windows" in it.reason, it.reason) })
        assertIs<Decision.Drop>(decide(Candidate("look:floor", Origin.LOOK, 2, null, "a look"), state(14 * 60)), "a look around is held too")
        assertIs<Decision.Speak>(decide(hard, state(14 * 60, w = Windows.EMPTY)), "no windows: as before")
    }

    @Test fun whatTheWindowsDoNotHold() {
        val outside = state(14 * 60)
        assertIs<Decision.Speak>(decide(hard.copy(own = true), outside), "a reminder the person set")
        assertIs<Decision.Speak>(decide(Candidate("look:morning", Origin.RHYTHM, title = "the first look of the day"), outside), "a rhythm event they switched on")
        assertIs<Decision.Digest>(decide(hard.copy(urgency = 1), outside), "below a voice it is the digest, not held")
        assertIs<Decision.Speak>(decide(Candidate("timer", Origin.TIMER, title = "t"), outside))
    }

    @Test fun anUrgentHardDeadlineMayPassButOnlyQuietly() {
        val urgent = hard.copy(urgency = Urgency.MAX)
        val d = decide(urgent, state(14 * 60))
        assertIs<Decision.Notify>(d)
        assertTrue("never a voice" in d.reason, d.reason)
        assertIs<Decision.Speak>(decide(urgent, state(10 * 60)), "inside the window it is spoken as always")
    }

    @Test fun theDaysCountStopsTheGate() {
        val three = Ledger((1..3).map { n -> Ledger.row(Candidate("o$n", Origin.STEP, 2, at("09:00"), "o$n"), at("09:00") + n, at("09:00") + n, Channel.VOICE, Reaction.ANSWERED) })
        val d = decide(hard, state(10 * 60), three)
        assertIs<Decision.Drop>(d); assertTrue("used" in d.reason, d.reason)
    }

    @Test fun aHeavyItemThatSaidNotTodayIsNotRaisedAgainToday() {
        val s = state(10 * 60, w = Windows.EMPTY).copy(notToday = setOf("w-hard"))
        val d = decide(hard, s)
        assertIs<Decision.Drop>(d); assertTrue("not a good day" in d.reason, d.reason)
        assertIs<Decision.Speak>(decide(hard.copy(id = "w-other"), s))
    }

    // ---- the planner

    @Test fun thePlannerWaitsForTheNextWindowButNotForAnUrgentDeadline() {
        val rules = WakeRules(enabled = true, quietHours = false)
        val ws = WorkingSetReader.fromRow(mapOf("ready" to kotlinx.serialization.json.JsonPrimitive(1)), at("09:00"), "c", "UTC").copy(intentions = listOf(Intention("w-a", "A", at("14:00"))))
        val now = at("13:00")
        val asked = WakePlanner.next(now, ws, rules, WakeLog(), 0, 0, clock, asks = Windows(listOf(morning)))!!
        assertEquals(at("09:00", "2027-01-18"), asked.at, "the 14:00 step waits for Monday's window")
        val plain = WakePlanner.next(now, ws, rules, WakeLog(), 0, 0, clock)!!
        assertEquals(at("14:00"), plain.at, "no windows: on time")
    }

    @Test fun theSkillAndTheContractKnowTheShape() {
        assertTrue(SkillParts.GRAPH_ASK.text.contains("AskWindow {id, title") && SkillParts.GRAPH_ASK.geminiOnly)
        assertEquals(setOf("title", "days", "ranges", "per_go", "per_day", "topic", "about"), Templates.parameters(SkillParts.SHAPE_ASK_WINDOW))
        assertTrue("ask_windows" in Contract.FEATURES && Contract.FEATURE_SINCE["ask_windows"] == 15)
    }
}
