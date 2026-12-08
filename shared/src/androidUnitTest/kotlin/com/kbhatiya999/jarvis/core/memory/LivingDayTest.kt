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

    @Test fun sleepByIsDerivedFromTheNextMorningAndTheSleepLengthWhenNoSleepAnchorSaysIt() {
        val plain = listOf(Basics.Anchor("office", min("10:30"), "start", readyByMin = min("08:30")))
        val plan = LivingDay.build(input("17:00", a = plain, sleepHours = 8))
        assertEquals(min("08:30") + 1440, plan.wakeByMin, "no wake anchor: the ready_by of the first start anchor")
        assertEquals(min("00:30") + 1440, plan.sleepByMin, "8 hours before 08:30")
        assertNull(LivingDay.build(input("17:00", a = plain)).sleepByMin, "no sleep length given: not guessed")
        assertNull(LivingDay.build(input("17:00", a = listOf(Basics.Anchor("office", min("10:30"), "start")), sleepHours = 8)).wakeByMin, "no ready_by: not guessed")
    }

    @Test fun anchorsFollowTheirDays() {
        val weekdayWake = Basics.Anchor("wake", min("08:30"), "wake", days = setOf(1, 2, 3, 4, 5))
        val saturday = LivingDay.build(LivingDay.Input(listOf(weekdayWake), 6, emptyList(), 600))
        assertTrue(saturday.anchors.isEmpty() && saturday.wakeByMin == null, "Saturday has no wake anchor and Sunday's is not asked for")
        val thursday = LivingDay.build(LivingDay.Input(listOf(weekdayWake), 4, emptyList(), 600))
        assertEquals(min("08:30") + 1440, thursday.wakeByMin, "Thursday night: Friday's wake")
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

    @Test fun noAnchorsMeansNoDay() {
        val plan = LivingDay.build(LivingDay.Input(emptyList(), 5, emptyList(), 600))
        assertTrue(!plan.hasAnchors && plan.marks.isEmpty() && plan.needs.isEmpty())
        assertEquals(LivingDay.NO_ANCHORS, LivingDay.answer(plan, LivingDay.Input(emptyList(), 5, emptyList(), 600), LivingDay.Change("dishes", lateBy = 30)))
        assertEquals("Tell Jarvis your fixed times (office, sleep, cooking) and they will show here after Hand over.", LivingDay.NO_ANCHORS)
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

    @Test fun aLateBlockThatReachesTheNightSaysSleepSlips() {
        val tight = listOf(office, wake, Basics.Anchor("sleep by", min("20:15"), "sleep"), cooking)
        val i = input("17:00", listOf(call), a = tight); val plan = LivingDay.build(i)
        assertEquals("If Call with Sam runs to 20:00: dishes and kitchen cloths are not done by 19:15, so Cooking at 20:00 starts about 45 min late; sleep by 20:15 slips by 30 min.", LivingDay.ripple(plan, i, LivingDay.Change("Call with Sam", lateBy = 60)))
    }

    @Test fun aPrerequisiteStartedLateSaysWhenItIsDone() {
        val i = input("17:00"); val plan = LivingDay.build(i)
        assertEquals(
            "If dishes starts at 19:30, it is done about 20:00: dishes and kitchen cloths are not done by 19:15, so Cooking at 20:00 starts about 45 min late; sleep by 00:30 still holds.",
            LivingDay.answer(plan, i, LivingDay.Change("dishes", toMin = min("19:30"))),
        )
        assertEquals("If dishes starts at 18:00, it is done about 18:30: nothing else today is pushed; sleep by 00:30 still holds.", LivingDay.answer(plan, i, LivingDay.Change("the dishes", toMin = min("18:00"))))
        assertEquals("I do not see the gym on today's day, so I cannot say what it pushes.", LivingDay.answer(plan, i, LivingDay.Change("the gym", lateBy = 20)))
        assertEquals("Say how late it runs, or when it would start.", LivingDay.answer(plan, i, LivingDay.Change("dishes")))
    }

    @Test fun theRippleOverlapsAreNamed() {
        val after = Block("c2", "Gym", min("19:20"), min("20:00"), BlockKind.APPOINTMENT)
        val i = input("17:00", listOf(call, after)); val plan = LivingDay.build(i)
        assertTrue("it overlaps Gym at 19:20" in LivingDay.ripple(plan, i, LivingDay.Change("Call with Sam", lateBy = 30))!!)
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

    @Test fun prepLeadMinEnablesStandaloneRoutineReadinessAndOverridesDefaultLead() {
        val leave = ReadyChecks.Source("r-leave", "Leave for office", ms("09:40"), null, emptyList(), emptyList(), prepLeadMin = 25)
        assertTrue(leave.open)
        val intention = ReadyChecks.readiness(listOf(leave), ms("09:00"), 45 * 60_000L, emptySet(), ::time).single()
        assertEquals(ms("09:15"), intention.dueMs)
        assertEquals("Prep for Leave for office at 09:40.", intention.reason)
        assertTrue(ReadyChecks.dueCards(listOf(leave), ms("09:10"), 45 * 60_000L, emptySet()).isEmpty(), "not yet inside 25m window")
        assertEquals(listOf(leave), ReadyChecks.dueCards(listOf(leave), ms("09:20"), 45 * 60_000L, emptySet()), "inside 25m window")
    }

    @Test fun theWordsOfAReadinessCheckAreShortAndPrivateOnesAreNotNamed() {
        assertEquals("Cooking at 20:00: are the dishes and the kitchen cloths ready, and is a sore wrist out of the way?", ReadyChecks.readyWords(cookingSource.copy(blockedBy = listOf("a sore wrist")), ::time))
        assertEquals("Cooking at 20:00: is a sore wrist out of the way?", ReadyChecks.readyWords(cookingSource.copy(needs = emptyList(), blockedBy = listOf("a sore wrist")), ::time))
        assertEquals("Something private at 20:00: is it ready?", ReadyChecks.readyWords(cookingSource.copy(visibility = "private"), ::time))
        assertEquals("Needs first: the dishes; the kitchen cloths", ReadyChecks.dependLine(cookingSource))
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

    @Test fun anIgnoredReadinessCheckCountsInTheNeglectStoreLikeAnyRaise() {
        val c = Candidate("anchor-cooking", Origin.READINESS, ReadyChecks.URGENCY, ms("18:30"), "Cooking")
        val ledger = Ledger.EMPTY.with(listOf(Ledger.row(c, ms("18:30"), ms("18:30"), Channel.VOICE, Reaction.PENDING)))
        assertEquals(listOf("anchor-cooking"), ledger.latestPendingItems().map { it.item }, "it is an item that strikes")
        val n = Neglect.Store().miss("anchor-cooking", "Cooking", ms("18:30"), "normal")
        assertEquals(1, n.entries.single().count)
        // it is never a card on Today (that is for deadlines), and never sent to Gemini as a Move outcome
        assertTrue(Climb.cards(ledger.with((1..3).map { Ledger.row(c.copy(dueMs = ms("18:30") + it), ms("18:30") + it, ms("18:30") + it, Channel.VOICE, Reaction.IGNORED) }), null, ms("19:00")).isEmpty())
        assertTrue(!Spoke.eligible(ledger.rows.single().copy(reaction = Reaction.IGNORED)))
    }

    @Test fun theWakeFindsAndThePlannerWaitsForAReadinessCheck() {
        val now = ms("17:00")
        val derived = ReadyChecks.readiness(listOf(cookingSource), now, 45 * 60_000L, emptySet(), ::time)
        val steps = WakeCandidates.steps(null, emptyList(), now, emptyList(), emptySet(), emptyList(), Ledger.EMPTY, derived)
        assertEquals(1, steps.size)
        val plan = WakePlan(ms("18:30"), WakeReason.PLANNED, "anchor-cooking", derived.single().moveId)
        val e = WakeCandidates.entries(plan, null, ms("18:30"), steps, emptyList(), Ledger.EMPTY, Batch.Rules(), 2, null).single()
        assertEquals(Origin.READINESS, e.candidate.origin); assertEquals(ReadyChecks.URGENCY, e.candidate.urgency)
        val wake = WakePlanner.next(now, null, WakeRules(enabled = true, quietHours = false), WakeLog(), 0L, 0L, clock, derived = derived)
        assertNotNull(wake); assertEquals(WakeReason.PLANNED, wake.reason); assertEquals(ms("18:30"), wake.at); assertEquals("anchor-cooking", wake.aboutId)
        // raised and handled: the same moment is not planned again
        val c = e.candidate
        val handled = Ledger.EMPTY.with(listOf(Ledger.row(c, ms("18:30"), ms("18:30"), Channel.VOICE, Reaction.PENDING)))
        assertTrue(WakeCandidates.steps(null, emptyList(), ms("18:31"), emptyList(), emptySet(), emptyList(), handled, derived).isEmpty())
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

    @Test fun aPlannedDeadlineIsLeftAloneUnlessThereIsLittleRoom() {
        val now = report.dueMs - 2 * day
        assertTrue(ReadyChecks.before(listOf(report.copy(planned = true)), now, Ledger.EMPTY, ::describe).isEmpty())
        assertEquals("Tax return is due Fri 11 Dec and there is little room before it. Plan some time for it?", ReadyChecks.before(listOf(report.copy(planned = true, squeezed = true)), now, Ledger.EMPTY, ::describe).single().reason)
        assertTrue(ReadyChecks.before(listOf(report.copy(hard = false)), now, Ledger.EMPTY, ::describe).isEmpty(), "only a hard deadline")
        assertEquals(listOf(7, 3, 1), ReadyChecks.leadDays("Project")); assertEquals(listOf(3, 1), ReadyChecks.leadDays("Task"))
        assertEquals(report.dueMs - 7 * day, ReadyChecks.before(listOf(report.copy(kind = "Project")), report.dueMs - 10 * day, Ledger.EMPTY, ::describe).single().dueMs)
    }

    @Test fun aMissedDeadlineGetsOneShortRenegotiationInPlainWords() {
        val due = report.dueMs
        val a = ReadyChecks.after(listOf(report), due + 2 * 3_600_000L, Ledger.EMPTY, emptySet(), emptySet()).single()
        assertEquals("The deadline for Tax return passed. Shift it, or do a bit more each day?", a.reason)
        assertTrue(a.moveId!!.startsWith(ReadyChecks.AFTER_PREFIX)); assertEquals(Origin.SENTINEL, ReadyChecks.originOf(a.moveId))
        assertTrue(ReadyChecks.after(listOf(report), due + 600_000L, Ledger.EMPTY, emptySet(), emptySet()).isEmpty(), "not pounced on the minute it passes")
        assertTrue(ReadyChecks.after(listOf(report), due + 4 * day, Ledger.EMPTY, emptySet(), emptySet()).isEmpty(), "after a few days it is the Keeps coming back card's")
        assertTrue(ReadyChecks.after(listOf(report), due + 2 * 3_600_000L, Ledger.EMPTY, setOf("t1"), emptySet()).isEmpty(), "already a card")
        assertTrue(ReadyChecks.after(listOf(report), due + 2 * 3_600_000L, Ledger.EMPTY, emptySet(), setOf("t1")).isEmpty(), "the morning brief asked already")
        val c = Candidate("t1", Origin.SENTINEL, 2, a.dueMs, "Tax return")
        assertTrue(ReadyChecks.after(listOf(report), due + 3 * 3_600_000L, Ledger.EMPTY.with(listOf(Ledger.row(c, due + 2 * 3_600_000L, due + 2 * 3_600_000L, Channel.VOICE, Reaction.IGNORED))), emptySet(), emptySet()).isEmpty(), "once")
        assertEquals("A deadline passed. Shift it, or do a bit more each day?", ReadyChecks.afterWords(report.copy(visibility = "private")))
        // the morning brief does not ask the same thing again
        val ws = com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.fromRow(mapOf("ready" to kotlinx.serialization.json.JsonPrimitive(1)), due, "c", "UTC")
        assertTrue(Climb.passed(ws, Ledger.EMPTY.with(listOf(Ledger.row(c, due + 2 * 3_600_000L, due + 2 * 3_600_000L, Channel.VOICE, Reaction.IGNORED))), due + 5 * 3_600_000L, emptySet()).isEmpty())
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

    @Test fun approximateTimeBandsResolveFromAnchorsAndStayWiderThanSlotBlockMax() {
        val defaults = LivingDay.bands(emptyList(), isoDay = 5)
        assertEquals(
            listOf(
                LivingDay.BandWindow(LivingDay.TimeBand.MORNING, 7 * 60, 12 * 60 + 30),
                LivingDay.BandWindow(LivingDay.TimeBand.AFTERNOON, 12 * 60 + 30, 17 * 60 + 30),
                LivingDay.BandWindow(LivingDay.TimeBand.EVENING, 17 * 60 + 30, 21 * 60 + 30),
                LivingDay.BandWindow(LivingDay.TimeBand.NIGHT, 21 * 60 + 30, 23 * 60),
            ),
            defaults,
        )
        assertTrue(defaults.all { it.durationMin > LivingDay.SLOT_BLOCK_MAX_MIN })

        val customAnchors = anchors + Basics.Anchor("Lunch", min("13:15"), "meal")
        val custom = LivingDay.bands(customAnchors, isoDay = 5, sleepHours = 8, freeFromHour = 18)
        assertEquals(min("08:30") to min("13:15"), custom[0].startMin to custom[0].endMin, "morning: wake to lunch")
        assertEquals(min("13:15") to min("18:00"), custom[1].startMin to custom[1].endMin, "afternoon: lunch to freeFromHour")
        assertEquals(min("18:00") to min("22:00"), custom[2].startMin to custom[2].endMin, "evening: freeFromHour to 22:00 (sleep 00:30 - 60 > 22:00)")
        assertEquals(min("22:00") to min("00:30") + 1440, custom[3].startMin to custom[3].endMin, "night: 22:00 to 00:30")
        assertTrue(custom.all { it.durationMin > LivingDay.SLOT_BLOCK_MAX_MIN })
        assertEquals(LivingDay.TimeBand.EVENING, LivingDay.bandForMinute(min("19:30"), custom))

        // Extreme late wake + early sleep still guarantees duration > SLOT_BLOCK_MAX_MIN (60)
        val tight = LivingDay.bands(
            listOf(Basics.Anchor("wake", min("12:00"), "wake"), Basics.Anchor("sleep", min("22:00"), "sleep")),
            isoDay = 5,
        )
        assertTrue(tight.all { it.durationMin > LivingDay.SLOT_BLOCK_MAX_MIN }, "all bands wider than 60m: $tight")
    }
}
