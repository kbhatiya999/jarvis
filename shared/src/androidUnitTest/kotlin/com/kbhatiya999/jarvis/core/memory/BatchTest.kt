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

    @Test fun withNothingAdmittedThereIsNoTalkAndNoModel() {
        val a = Batch.assemble(listOf(c("a", 0) to Decision.Digest("below the voice"), c("b", 2) to Decision.Drop("quiet hours")), rules)
        assertNull(a.channel); assertTrue(a.spoken.isEmpty())
        assertEquals("a: below the voice; b: quiet hours", a.summary())
    }

    @Test fun aQuietNotificationIsTheChannelWhenNothingMayBeSpoken() {
        val a = Batch.assemble(listOf(c("a", 2) to Decision.Notify("cannot speak"), c("b", 3) to Decision.Notify("cannot speak")), rules)
        assertEquals(Channel.NOTIFY, a.channel); assertEquals(listOf("b", "a"), a.spoken.map { it.id })
    }

    // ---- what a wake finds

    private val plan = WakePlan(at("09:00"), WakeReason.PLANNED, "s1", "m1")
    private fun steps(vararg i: Intention, ledger: Ledger = Ledger.EMPTY, now: Long = at("09:00")) = WakeCandidates.steps(ws(*i), emptyList(), now, emptyList(), emptySet(), emptyList(), ledger)

    @Test fun aStepTheLedgerDealtWithIsNotFoundAndOneInItsCooldownWaits() {
        val a = Intention("a", "A", at("09:00")); val b = Intention("b", "B", at("09:00"))
        val handled = Ledger.EMPTY.with(listOf(Ledger.row(Candidate("a", Origin.STEP, 2, a.dueMs, "A"), at("09:00"), at("09:00"), Channel.DIGEST, Reaction.NONE)))
        assertEquals(listOf("b"), steps(a, b, ledger = handled).map { it.aboutId })
        val ignored = Ledger.EMPTY.with(listOf(Ledger.row(Candidate("b", Origin.STEP, 2, at("07:30"), "B"), at("08:30"), at("08:30"), Channel.VOICE, Reaction.IGNORED)))
        assertEquals(at("09:30"), WakeCandidates.effectiveMs(b, ignored), "ignored at 08:30: not again before 09:30")
        val e = WakeCandidates.entries(plan, ws(a, b), at("09:00"), steps(a, b, ledger = ignored), emptyList(), ignored, rules, 0, null)
        assertEquals(listOf("a"), e.map { it.candidate.id }, "b waits for the end of its back-off (09:30 is past the 20-minute window)")
    }

}
