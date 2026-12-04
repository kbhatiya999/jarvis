package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Candidate
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Decision
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 30/3.3 What is due together is one brief: the window, the order, the three that are spoken and the rest that are offered. */
class BatchTest {
    private val clock = UtcClock { 0 }
    private fun at(hhmm: String, day: String = "2027-01-13") = clock.parseLocal("${day}T$hhmm")!!
    private val rules = Batch.Rules()
    private fun c(id: String, urgency: Int, due: Long = at("09:00")) = Candidate(id, Origin.STEP, urgency, due, id)
    private fun ws(vararg i: Intention) = WorkingSetReader.fromRow(mapOf("ready" to JsonPrimitive(1)), at("08:00"), "c", "UTC").copy(intentions = i.toList())

    @Test fun threeAreSpokenInUrgencyOrderAndTheRestAreOffered() {
        val decided = listOf(c("low", 2, at("09:05")), c("late", 3, at("09:10")), c("first", 3, at("09:00")), c("mid", 2, at("09:00")), c("last", 2, at("09:20"))).map { it to (Decision.Speak("urgent") as Decision) }
        val a = Batch.assemble(decided, rules)
        assertEquals(Channel.VOICE, a.channel)
        assertEquals(listOf("first", "late", "mid"), a.spoken.map { it.id }, "most urgent first, then the nearest time")
        assertEquals(listOf("low", "last"), a.offered.map { it.id })
        assertEquals("3 spoken, 2 offered by voice", a.summary())
    }

    @Test fun theNumberSpokenIsASetting() {
        val decided = (1..5).map { c("i$it", 2, at("09:00") + it) to (Decision.Speak("x") as Decision) }
        assertEquals(1, Batch.assemble(decided, Batch.Rules(maxSpoken = 1)).spoken.size)
        assertEquals(5, Batch.assemble(decided, Batch.Rules(maxSpoken = 6)).spoken.size)
        assertEquals(1, Batch.assemble(decided, Batch.Rules(maxSpoken = 0)).spoken.size, "never none: a talk has something to say")
    }

    @Test fun whatTheGateKeptForTheDigestIsOnlyKeptAndRefusalsAreOnlyLogged() {
        val decided = listOf(c("a", 2) to Decision.Speak("x"), c("b", 0) to Decision.Digest("below"), c("d", 2) to Decision.Drop("cooldown"))
        val a = Batch.assemble(decided, rules)
        assertEquals(listOf("a"), a.spoken.map { it.id }); assertEquals(listOf("b"), a.digested.map { it.id })
        assertEquals(2, a.refused.size); assertTrue(a.refused.any { "cooldown" in it })
    }

    @Test fun withNothingAdmittedThereIsNoTalkAndNoModel() {
        val a = Batch.assemble(listOf(c("a", 0) to Decision.Digest("below the voice"), c("b", 2) to Decision.Drop("quiet hours")), rules)
        assertNull(a.channel); assertTrue(a.spoken.isEmpty())
        assertEquals("a: below the voice; b: quiet hours", a.summary())
    }

    @Test fun aQuietNotificationIsTheChannelWhenNothingMayBeSpoken() {
        val a = Batch.assemble(listOf(c("a", 2) to Decision.Notify("cannot speak"), c("b", 3) to Decision.Notify("cannot speak")), rules)
        assertEquals(Channel.NOTIFY, a.channel); assertEquals(listOf("b", "a"), a.spoken.map { it.id })
    }

    @Test fun theRhythmEventOpensATalkButIsNotAnItem() {
        val look = Candidate("look:morning", Origin.RHYTHM, title = "the first look of the day")
        val a = Batch.assemble(listOf(look to Decision.Speak("rhythm"), c("a", 2) to Decision.Speak("x")), Batch.Rules(maxSpoken = 1))
        assertEquals(look, a.rhythm); assertEquals(listOf("a"), a.spoken.map { it.id })
        val alone = Batch.assemble(listOf(look to Decision.Speak("rhythm")), rules)
        assertEquals(Channel.VOICE, alone.channel); assertTrue(alone.spoken.isEmpty()); assertEquals(look, alone.rhythm)
    }

    // ---- what a wake finds

    private val plan = WakePlan(at("09:00"), WakeReason.PLANNED, "s1", "m1")
    private fun steps(vararg i: Intention, ledger: Ledger = Ledger.EMPTY, now: Long = at("09:00")) = WakeCandidates.steps(ws(*i), emptyList(), now, emptyList(), emptySet(), emptyList(), ledger)

    @Test fun thingsDueWithinTheWindowJoinTheWakeAndLaterOnesDoNot() {
        val all = arrayOf(Intention("a", "A", at("09:00")), Intention("b", "B", at("09:19")), Intention("c", "C", at("09:21")), Intention("d", "D", at("08:30")), Intention("far", "Far", at("15:00")))
        val e = WakeCandidates.entries(plan, ws(*all), at("09:00"), steps(*all), emptyList(), Ledger.EMPTY, rules, voiceFrom = 0, retryAbout = null)
        assertEquals(setOf("a", "b", "d"), e.map { it.candidate.id }.toSet(), "20 minutes is the window; an overdue one (within the grace) comes at once")
        val none = WakeCandidates.entries(plan, ws(*all), at("09:00"), steps(*all), emptyList(), Ledger.EMPTY, Batch.Rules(windowMs = 0), 0, null)
        assertEquals(setOf("a", "d"), none.map { it.candidate.id }.toSet(), "a window of 0: only what is due now")
    }

    @Test fun aStepTheLedgerDealtWithIsNotFoundAndOneInItsCooldownWaits() {
        val a = Intention("a", "A", at("09:00")); val b = Intention("b", "B", at("09:00"))
        val handled = Ledger.EMPTY.with(listOf(Ledger.row(Candidate("a", Origin.STEP, 2, a.dueMs, "A"), at("09:00"), at("09:00"), Channel.DIGEST, Reaction.NONE)))
        assertEquals(listOf("b"), steps(a, b, ledger = handled).map { it.aboutId })
        val ignored = Ledger.EMPTY.with(listOf(Ledger.row(Candidate("b", Origin.STEP, 2, at("07:30"), "B"), at("08:30"), at("08:30"), Channel.VOICE, Reaction.IGNORED)))
        assertEquals(at("09:30"), WakeCandidates.effectiveMs(b, ignored), "ignored at 08:30: not again before 09:30")
        val e = WakeCandidates.entries(plan, ws(a, b), at("09:00"), steps(a, b, ledger = ignored), emptyList(), ignored, rules, 0, null)
        assertEquals(listOf("a"), e.map { it.candidate.id }, "b waits for the end of its back-off (09:30 is past the 20-minute window)")
    }

    @Test fun anItemsUrgencyIsItsDeadlinesAndALookAlsoFindsTheUrgentDeadlines() {
        val now = at("09:00")
        val hardSoon = buildJsonObject { put("id", "w-hard"); put("title", "Tests for the milestone"); put("due_ms", now + 2 * 86_400_000L); put("hard", true); put("lead_days", 3); put("crit", 0); put("vis", "normal") }
        val soft = buildJsonObject { put("id", "w-soft"); put("title", "Old fix"); put("due_ms", now - 86_400_000L); put("hard", false); put("crit", 1); put("vis", "normal") }
        val none = buildJsonObject { put("id", "w-later"); put("title", "Far away"); put("due_ms", now + 30 * 86_400_000L); put("hard", true); put("lead_days", 3); put("crit", 0); put("vis", "normal") }
        val base = ws(Intention("w-hard", "Tests for the milestone", now), Intention("w-other", "Water", now))
        val w = base.copy(sections = buildJsonObject { put("deadlines", JsonArray(listOf(hardSoon, soft, none))) })
        assertEquals(2, WakeCandidates.urgencyOf(w.intentions[0], w, now))
        assertEquals(0, WakeCandidates.urgencyOf(w.intentions[1], w, now))
        assertEquals(WakeCandidates.SLOT_URGENCY, WakeCandidates.urgencyOf(Intention("r", "Meal", now, moveId = "slot:r|2027-01-13"), w, now))
        val look = WakePlan(now, WakeReason.FLOOR)
        val e = WakeCandidates.entries(look, w, now, WakeCandidates.steps(w, emptyList(), now, emptyList(), emptySet(), emptyList(), Ledger.EMPTY), emptyList(), Ledger.EMPTY, rules, voiceFrom = 2, retryAbout = null)
        assertEquals(setOf("w-hard", "w-other", "w-soft"), e.map { it.candidate.id }.toSet(), "the far deadline (outside its lead) is not found; the one that is a step is not found twice")
        assertEquals(Origin.DEADLINE, e.first { it.candidate.id == "w-soft" }.candidate.origin)
        assertTrue(WakeCandidates.entries(plan, w, now, WakeCandidates.steps(w, emptyList(), now, emptyList(), emptySet(), emptyList(), Ledger.EMPTY), emptyList(), Ledger.EMPTY, rules, 2, null).none { it.candidate.origin == Origin.DEADLINE }, "a planned wake raises its steps, not deadlines")
    }

    @Test fun theMorningAndTheFollowUpAreRhythmCandidatesAndAPlainLookNeedsTheOldThreshold() {
        val now = at("09:00")
        val empty = ws()
        fun entries(r: WakeReason, voiceFrom: Int) = WakeCandidates.entries(WakePlan(now, r), empty, now, emptyList(), emptyList(), Ledger.EMPTY, rules, voiceFrom, null)
        assertEquals(Origin.RHYTHM, entries(WakeReason.MORNING, 2).single().candidate.origin)
        assertEquals(Origin.RHYTHM, entries(WakeReason.EVENING, 2).single().candidate.origin)
        assertEquals(Origin.RHYTHM, entries(WakeReason.FOLLOW_UP, 2).single().candidate.origin)
        assertTrue(entries(WakeReason.FLOOR, 2).isEmpty(), "a plain look with nothing urgent has nothing to consider")
        assertEquals(Origin.LOOK, entries(WakeReason.FLOOR, 0).single().candidate.origin, "with everything allowed to speak a plain look is a candidate of its own, as before the gate")
        assertTrue(entries(WakeReason.NIGHT_SORT, 0).isEmpty())
        assertEquals(Origin.RETRY, WakeCandidates.entries(WakePlan(now, WakeReason.RETRY), empty, now, emptyList(), emptyList(), Ledger.EMPTY, rules, 2, "w-x").single().candidate.origin)
    }
}
