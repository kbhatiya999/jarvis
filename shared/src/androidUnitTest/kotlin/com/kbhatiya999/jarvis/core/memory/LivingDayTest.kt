package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.AskWindows.Span
import com.kbhatiya999.jarvis.core.memory.AskWindows.Window
import com.kbhatiya999.jarvis.core.memory.AskWindows.Windows
import com.kbhatiya999.jarvis.core.memory.LivingDay.Block
import com.kbhatiya999.jarvis.core.memory.LivingDay.BlockKind
import com.kbhatiya999.jarvis.core.memory.LivingDay.Needs
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Candidate
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Decision
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import com.kbhatiya999.jarvis.core.memory.local.Intention
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 40/6.1 to 40/6.3 The living day: the day worked out backwards from the anchors, the readiness checks and the deadline sentinel. All pure. The owner's example is the fixture: office 10:30, wake 8:30, sleep by
 * 00:30, cooking at 20:00 with the dishes and the cloths ready by 19:15.
 */
class LivingDayTest {
    private val clock = UtcClock { 0 }
    private fun min(hhmm: String) = hhmm.substringBefore(':').toInt() * 60 + hhmm.substringAfter(':').toInt()
    private fun ms(hhmm: String, day: String = "2027-01-15") = clock.parseLocal("${day}T$hhmm")!!
    private fun time(ms: Long) = LivingDay.hhmm(((ms - ms("00:00")) / 60_000L).toInt())

    private val office = Basics.Anchor("office", min("10:30"), "start")
    private val wake = Basics.Anchor("wake", min("08:30"), "wake")
    private val sleep = Basics.Anchor("sleep by", min("00:30"), "sleep")
    private val cooking = Basics.Anchor("Cooking", min("20:00"), "meal", readyByMin = min("19:15"))
    private val anchors = listOf(office, wake, sleep, cooking)
    private val needs = { _: String?, label: String -> if (label == "Cooking") Needs(listOf("dishes", "kitchen cloths")) else Needs() }

    private fun input(now: String, blocks: List<Block> = emptyList(), a: List<Basics.Anchor> = anchors, sleepHours: Int? = null, freeFrom: String? = null) =
        LivingDay.Input(a, 5, blocks, min(now), sleepHours, freeFrom?.let(::min), needs)

    // ---- the day, backwards

    @Test fun theHardTimesAndThePrerequisiteDeadlineComeFromTheAnchors() {
        val plan = LivingDay.build(input("17:00"))
        assertEquals(min("08:30") + 1440, plan.wakeByMin, "tomorrow's wake anchor")
        assertEquals(min("00:30") + 1440, plan.sleepByMin, "a sleep anchor before the wake belongs to the end of the day")
        assertEquals(8 * 60, plan.sleepMinutes)
        val n = plan.needs.single()
        assertEquals("Cooking", n.ownerLabel); assertEquals(min("19:15"), n.byMin); assertEquals(min("20:00"), n.atMin); assertEquals(listOf("dishes", "kitchen cloths"), n.names)
        assertEquals(n, plan.nextNeed(min("17:00")))
        assertNull(plan.nextNeed(min("19:30")), "its time has passed")
        assertEquals("Next to do: dishes and kitchen cloths by 19:15, for Cooking at 20:00.", LivingDay.nextNeedLine(n))
        // past anchors are left out of the timeline, the night after is in it
        assertEquals(listOf("20:00 Cooking", "00:30 Sleep by", "08:30 Wake by"), plan.marks.map { LivingDay.hhmm(it.atMin) + " " + it.label })
    }

    @Test fun freeSlotsAreWorkedOutOnlyWhereTheyAreKnown() {
        // the person is usually free from 18:00: after office, and before the cooking prerequisites
        val free = LivingDay.build(input("17:00", freeFrom = "18:00")).free
        assertEquals(listOf(LivingDay.Free(min("18:00"), min("19:15"))), free, "about 18:00 to 19:15, as the owner said")
        assertEquals("18:00–19:15", LivingDay.freeLine(free.single()))
        // a block takes time out of it
        val busy = LivingDay.build(input("17:00", listOf(Block("a1", "Call", min("18:00"), min("18:30"), BlockKind.APPOINTMENT)), freeFrom = "17:30")).free
        assertEquals(listOf(LivingDay.Free(min("17:30"), min("18:00")), LivingDay.Free(min("18:30"), min("19:15"))), busy)
        assertEquals(listOf(LivingDay.Free(min("18:40"), min("19:15"))), LivingDay.build(input("17:00", listOf(Block("a1", "Call", min("17:50"), min("18:40"), BlockKind.APPOINTMENT)), freeFrom = "17:30")).free, "a gap under half an hour is not shown")
        // a wide routine window is flexible and takes none
        val wide = LivingDay.build(input("17:00", listOf(Block("r1", "Walk", min("18:00"), min("21:00"), BlockKind.SLOT, flexible = true)), freeFrom = "18:00")).free
        assertEquals(1, wide.size)
        // before the day starts, up to the first anchor's prerequisites
        assertEquals(listOf(LivingDay.Free(min("09:00"), min("10:30"))), LivingDay.build(input("09:00")).free.take(1))
        // after office with nothing said about when they are free: not guessed
        val unknown = LivingDay.build(input("14:00"))
        assertTrue(unknown.free.isEmpty() && unknown.freeNote == "Free time after office is not known.", unknown.freeNote)
    }

    // ---- the ripple

    private val call = Block("c1", "Call with Sam", min("18:30"), min("19:00"), BlockKind.APPOINTMENT)

    @Test fun aBlockThatRunsLateSaysWhatItPushes() {
        val i = input("17:00", listOf(call)); val plan = LivingDay.build(i)
        assertEquals(
            "If Call with Sam runs to 19:30: dishes and kitchen cloths are not done by 19:15, so Cooking at 20:00 starts about 15 min late; sleep by 00:30 still holds.",
            LivingDay.ripple(plan, i, LivingDay.Change("call with sam", lateBy = 30)),
        )
        // "moved to HH:MM" is the same what-if from the new start
        assertEquals(
            "If Call with Sam moves to 19:00, it ends about 19:30: dishes and kitchen cloths are not done by 19:15, so Cooking at 20:00 starts about 15 min late; sleep by 00:30 still holds.",
            LivingDay.ripple(plan, i, LivingDay.Change("Call with Sam", toMin = min("19:00"))),
        )
        assertEquals("If Call with Sam runs to 19:10: nothing else today is pushed; sleep by 00:30 still holds.", LivingDay.ripple(plan, i, LivingDay.Change("sam", lateBy = 10)))
        assertEquals("Moving Call with Sam earlier pushes nothing later.", LivingDay.ripple(plan, i, LivingDay.Change("Call with Sam", toMin = min("17:00"))))
    }

    // ---- readiness

    private val cookingSource = ReadyChecks.Source("anchor-cooking", "Cooking", ms("20:00"), ms("19:15"), listOf("the dishes", "the kitchen cloths"), emptyList())

    @Test fun aReadinessCheckComesALeadBeforeThePrerequisitesAreDue() {
        val lead = 45 * 60_000L
        val now = ms("17:00")
        val c = ReadyChecks.readiness(listOf(cookingSource), now, lead, emptySet(), ::time).single()
        assertEquals(ms("18:30"), c.dueMs, "19:15 minus 45 minutes")
        assertEquals("Cooking at 20:00: are the dishes and the kitchen cloths ready?", c.reason)
        assertEquals(ReadyChecks.READY_PREFIX + "anchor-cooking@" + ms("20:00"), c.moveId); assertEquals("phone", c.by); assertEquals(ReadyChecks.ACTION_READY, c.action)
        assertEquals(Origin.READINESS, ReadyChecks.originOf(c.moveId))
        // a shorter lead is a later check
        assertEquals(ms("19:00"), ReadyChecks.readiness(listOf(cookingSource), now, 15 * 60_000L, emptySet(), ::time).single().dueMs)
        // answered "ready" today, started already, or nothing open: no check
        assertTrue(ReadyChecks.readiness(listOf(cookingSource), now, lead, setOf(ReadyChecks.ackKey("anchor-cooking", ms("20:00"))), ::time).isEmpty())
        assertTrue(ReadyChecks.readiness(listOf(cookingSource), ms("20:05"), lead, emptySet(), ::time).isEmpty())
        assertTrue(ReadyChecks.readiness(listOf(cookingSource.copy(needs = emptyList())), now, lead, emptySet(), ::time).isEmpty())
        // the check whose time has passed is due now
        assertTrue(ReadyChecks.readiness(listOf(cookingSource), ms("19:00"), lead, emptySet(), ::time).single().dueMs < ms("19:00"))
    }

    private val morning = Window("w1", setOf(1, 2, 3, 4, 5), listOf(Span(9 * 60, 11 * 60)))
    private fun state(minute: Int, w: Windows = Windows(listOf(morning)), quiet: Boolean = false) =
        SpeakPolicy.State(dayStartMs = ms("00:00"), hour = minute / 60, asks = w, dayOfWeek = 5, minute = minute, limits = SpeakPolicy.Limits(quietHoursNow = quiet))
    private fun gate(c: Candidate, s: SpeakPolicy.State, ledger: Ledger = Ledger.EMPTY) = SpeakPolicy.decide(c, s, ledger, SpeakPolicy.Budget(), ms("10:00"))

    @Test fun aReadinessCheckGoesThroughTheGateAndTheAskWindowsAndQuiet() {
        val c = Candidate("anchor-cooking", Origin.READINESS, ReadyChecks.URGENCY, ms("10:00"), "Cooking", action = ReadyChecks.ACTION_READY)
        assertIs<Decision.Speak>(gate(c, state(10 * 60)), "inside the window it may speak")
        assertIs<Decision.Drop>(gate(c, state(14 * 60)).also { assertTrue("ask windows" in it.reason, it.reason) }, "outside the hours: held")
        assertIs<Decision.Drop>(gate(c, state(10 * 60, quiet = true)).also { assertTrue("quiet" in it.reason, it.reason) }, "quiet hours hold it")
        assertIs<Decision.Speak>(gate(c, state(14 * 60, Windows.EMPTY)), "no windows: as before")
        val row = Ledger.row(c, ms("10:00"), ms("10:00"), Channel.VOICE, Reaction.PENDING)
        assertIs<Decision.Drop>(gate(c, state(10 * 60), Ledger.EMPTY.with(listOf(row))), "the same check is not raised twice")
    }

    // ---- the deadline sentinel

    private val day = 86_400_000L
    private fun describe(ms: Long) = "Fri 11 Dec"
    private val report = ReadyChecks.Deadline("t1", "Tax return", ms("09:00", "2027-01-20"), true, "Task")

    @Test fun aHardDeadlineWithNoStepIsWarnedAboutThreeDaysThenOneDay() {
        val due = report.dueMs
        val a = ReadyChecks.before(listOf(report), due - 4 * day, Ledger.EMPTY, ::describe).single()
        assertEquals(due - 3 * day, a.dueMs, "four days out: the first warning is planned for three days before")
        assertEquals(Origin.SENTINEL, ReadyChecks.originOf(a.moveId))
        val now3 = due - 3 * day + 3_600_000L
        val b = ReadyChecks.before(listOf(report), now3, Ledger.EMPTY, ::describe).single()
        assertTrue(b.dueMs <= now3 && b.dueMs >= now3 - 120_000L, "the stage has begun: due now")
        assertEquals("Tax return is due Fri 11 Dec and nothing is planned to move it forward. Plan a step now?", b.reason)
        val c = Candidate("t1", Origin.SENTINEL, 2, b.dueMs, "Tax return")
        val raised = Ledger.EMPTY.with(listOf(Ledger.row(c, now3, now3, Channel.VOICE, Reaction.IGNORED)))
        assertEquals(due - day, ReadyChecks.before(listOf(report), now3 + 3_600_000L, raised, ::describe).single().dueMs, "raised once: the next stage is one day before")
        assertTrue(ReadyChecks.before(listOf(report), due - day + 60_000L, raised.with(listOf(Ledger.row(c, due - day, due - day + 1, Channel.VOICE, Reaction.IGNORED))), ::describe).isEmpty(), "both stages done")
    }

    @Test fun theRenegotiationOffersWordsAndNeverMovesADate() {
        val rule = ReadyChecks.voiceRule(ReadyChecks.AFTER_PREFIX + "t1@1", "Tax return")
        for (say in listOf("Shift the deadline of Tax return to next Friday", "Do a bit more of Tax return each day", "Drop Tax return")) assertTrue(say in rule, say)
        assertTrue("consult_mind" in rule && "Never pick or move a date" in rule)
        assertTrue("Never pick a date" in ReadyChecks.voiceRule(ReadyChecks.SENTINEL_PREFIX + "t1@1@2", "x"))
        assertTrue("Never set a time" in ReadyChecks.voiceRule(ReadyChecks.READY_PREFIX + "a@1", "x"))
        assertEquals("", ReadyChecks.voiceRule("slot:r|d", "x"))
        // the sentinel's own level is that of a talk worth a voice; a warning within a day keeps the deadline's level
        val i = Intention("t1", "Tax return", 0L, "sentinel", "w", ReadyChecks.AFTER_PREFIX + "t1@1", "normal", "phone")
        assertEquals(ReadyChecks.URGENCY, WakeCandidates.urgencyOf(i, null, 0L))
    }

    // ---- 42/2.1 approximate time bands

}
