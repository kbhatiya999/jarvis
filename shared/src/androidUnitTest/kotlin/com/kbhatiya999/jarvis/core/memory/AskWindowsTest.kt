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

    @Test fun anUrgentHardDeadlineMayPassButOnlyQuietly() {
        val urgent = hard.copy(urgency = Urgency.MAX)
        val d = decide(urgent, state(14 * 60))
        assertIs<Decision.Notify>(d)
        assertTrue("never a voice" in d.reason, d.reason)
        assertIs<Decision.Speak>(decide(urgent, state(10 * 60)), "inside the window it is spoken as always")
    }

    // ---- the planner

}
