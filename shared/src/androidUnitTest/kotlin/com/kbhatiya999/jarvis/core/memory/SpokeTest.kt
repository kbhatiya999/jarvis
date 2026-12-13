package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 30/7.3 + 86/0.4 What the phone tells Gemini: `spoke` queueing was retired in 86/0.4 (outcomes stay on the phone), while `lapsed` from the plan reducer and the apply script contract checks remain. */
class SpokeTest {
    private val min = 60_000L
    private fun row(item: String, at: Long, reaction: Reaction, origin: Origin = Origin.STEP, channel: Channel = Channel.VOICE) =
        LedgerRow(item, ReminderIdentity.key(item, at).toString(), at, at, channel, reaction, origin, dueMs = at, action = "remind", reason = "why")

    /** 30/7.3 A lapse is sent once, never for the phone's own, and not for a step that was raised (handled in the ledger). */
    @Test fun aLapseIsSentOnceAndNotWhenItWasRaised() {
        val a = PlanReducer.Lapse("m1", "w1", 10 * min, null); val b = PlanReducer.Lapse("phone:m2", "w2", 20 * min, null); val c = PlanReducer.Lapse("m3", "w3", 30 * min, null)
        val key = { l: PlanReducer.Lapse -> l.moveId!! }
        val ledger = Ledger.EMPTY.with(listOf(row("w3", 30 * min, Reaction.IGNORED)))
        assertEquals(listOf("m1"), Spoke.lapsedToSend(listOf(a, b, c), ledger, emptySet(), key).map { it.moveId })
        assertTrue(Spoke.lapsedToSend(listOf(a), ledger, setOf("m1"), key).isEmpty())
    }

    /** 30/7.3 The new kinds are in the contract's list, so the skill and the phone name them alike. */
    @Test fun theKindsAreInTheContract() {
        assertTrue("spoke" in Contract.PHONE_CHANGE_KINDS && "lapsed" in Contract.PHONE_CHANGE_KINDS)
        assertTrue(SkillParts.GRAPH_PHONE_CHANGE.text.contains("withdraw|spoke|lapsed"))
        assertTrue(ChangeKind.SPOKE.name.lowercase() in Contract.PHONE_CHANGE_KINDS && ChangeKind.LAPSED.name.lowercase() in Contract.PHONE_CHANGE_KINDS)
    }

    /** 30/7.3 One apply statement per group of kinds, each reading the batch from the graph, checking target, status and age, and returning the ids applied and left; the skill's inbox rule tells Gemini to run them first. */
    @Test fun theApplyScriptsCheckAndReturnWhatTheyLeft() {
        val scripts = listOf(SkillParts.SHAPE_APPLY_RESULT, SkillParts.SHAPE_APPLY_POSTPONE, SkillParts.SHAPE_APPLY_ACK, SkillParts.SHAPE_APPLY_RAISED, SkillParts.SHAPE_APPLY_SPOKE, SkillParts.SHAPE_APPLY_LAPSED, SkillParts.SHAPE_APPLY_WITHDRAW)
        for (s in scripts) {
            val q = Templates.cypher(s)
            assertTrue("UNWIND ps AS p" in q && "LIMIT 100" in q && "status: 'new'" in q, s.id)
            assertTrue("AS applied" in q, "${s.id} returns the ids applied")
            assertTrue(s.id == "shape.applyWithdraw" || "AS left" in q, "${s.id} returns the ids left")
            assertFalse("DELETE" in q, "${s.id} never deletes")
        }
        for (s in listOf(SkillParts.SHAPE_APPLY_RESULT, SkillParts.SHAPE_APPLY_POSTPONE, SkillParts.SHAPE_APPLY_ACK)) {
            val q = Templates.cypher(s)
            assertTrue("w.status = 'active'" in q && "coalesce(w.updated_at, w.created_at) <= p.at" in q, "${s.id} checks the target is active and unchanged since the entry")
        }
        val rule = SkillParts.FILING_PHONE_CHANGES.text
        for (name in listOf("apply withdrawals", "apply results", "apply postpones", "apply spoke", "apply lapsed steps")) assertTrue(name in rule, name)
    }
}
