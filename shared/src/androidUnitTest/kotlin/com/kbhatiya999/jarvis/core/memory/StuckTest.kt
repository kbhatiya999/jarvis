package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.StructureTestKit.DAY
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.HOUR
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.NOW
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 31/1.2 The Stuck card: the DKB case as a fixture (a hard deadline from "remind me", 4 days of ignores), the climb unchanged for a fresh deadline, the five exits and what each does to the phone's view. */
class StuckTest {
    private val kit = StructureTestKit
    private val ws = kit.ws(listOf(kit.dkbDeadline()), kit.dkbHistory())
    private val describe: (Long) -> String = { "t$it" }

    @Test fun theDkbCaseIsStuckAfterFourDaysOfIgnoresAndNotAfterOne() {
        val cards = Stuck.cards(ws, Ledger.EMPTY, emptyMap(), NOW)
        assertEquals(listOf("dkb"), cards.map { it.id })
        assertEquals(Stuck.Why.RAISED_OFTEN, cards[0].why)
        assertEquals(4, cards[0].raises)
        assertEquals(3, cards[0].urgency, "a passed hard deadline is urgency 3: it never decays by itself")
        assertTrue(cards[0].line(describe).contains("raised 4 times with no real answer"))
        // the same deadline one day after it passed, raised once: still the climb's, not stuck
        val fresh = kit.ws(listOf(kit.deadline("dkb", "Call DKB", NOW - DAY, crit = 1)), kit.dkbHistory().take(1))
        assertEquals(emptyList(), Stuck.cards(fresh, Ledger.EMPTY, emptyMap(), NOW))
    }

    @Test fun aWeekPassedIsStuckWithNoRaisesAtAll() {
        val old = kit.ws(listOf(kit.deadline("x", "Renew", NOW - 8 * DAY)))
        assertEquals(Stuck.Why.PASSED_LONG, Stuck.cards(old, Ledger.EMPTY, emptyMap(), NOW).single().why)
        assertEquals(emptyList(), Stuck.cards(kit.ws(listOf(kit.deadline("x", "Renew", NOW - 6 * DAY))), Ledger.EMPTY, emptyMap(), NOW))
    }

    @Test fun notHardNotPassedOrCriticalIsNeverStuck() {
        val history = kit.dkbHistory()
        for (d in listOf(
            kit.deadline("dkb", "soft", kit.DKB_DUE, hard = false, crit = 1), kit.deadline("dkb", "future", NOW + DAY, crit = 1), kit.deadline("dkb", "critical", kit.DKB_DUE, crit = 2),
        )) assertEquals(emptyList(), Stuck.cards(kit.ws(listOf(d), history), Ledger.EMPTY, emptyMap(), NOW), d.toString())
    }

    @Test fun raisesOlderThanAWeekDoNotCount() {
        val old = kit.dkbHistory().map { it.copy(atMs = NOW - 9 * DAY) }
        assertEquals(0, Stuck.raises(kit.ws(history = old), Ledger.EMPTY, "dkb", NOW))
    }

    @Test fun keepSilencesTheCardAndItComesBackWhenTheSilenceEnds() {
        val kept = mapOf("dkb" to NOW + Stuck.KEEP_MS)
        assertEquals(emptyList(), Stuck.cards(ws, Ledger.EMPTY, kept, NOW))
        assertEquals(listOf("dkb"), Stuck.cards(ws, Ledger.EMPTY, kept, NOW + Stuck.KEEP_MS + 1).map { it.id })
        assertEquals(setOf("dkb"), Stuck.ids(ws, Ledger.EMPTY, NOW), "a kept item is still stuck: it is left out of the Needs you cards, not shown twice")
    }

    @Test fun atMostThreeCardsMostUrgentFirst() {
        val many = (1..5).map { kit.deadline("d$it", "D$it", NOW - (8 + it) * DAY) }
        assertEquals(3, Stuck.cards(kit.ws(many), Ledger.EMPTY, emptyMap(), NOW).size)
    }

    @Test fun theExitsAreFiveAndOnlyThreeAskInWords() {
        assertEquals(listOf("Done", "Move to a date", "Only a reminder", "Drop", "Keep"), Stuck.Exit.entries.map { it.label })
        assertEquals(listOf(null, ReorgRequest.Op.MOVE_DATE, ReorgRequest.Op.ONLY_REMINDER, ReorgRequest.Op.DROP, null), Stuck.Exit.entries.map { it.op })
        val card = Stuck.cards(ws, Ledger.EMPTY, emptyMap(), NOW).single()
        assertNull(Stuck.request(card, Stuck.Exit.DONE, null, describe))
        assertNull(Stuck.request(card, Stuck.Exit.KEEP, null, describe))
        val only = Stuck.request(card, Stuck.Exit.ONLY_REMINDER, null, describe)!!
        assertTrue("only a reminder, never a deadline" in only.request && "id dkb" in only.request && "due_kind to none" in only.request)
        assertEquals(Proposals.Action.EDIT, only.proposal.action)
        assertEquals(only.request, only.proposal.confirmed, "the owner's tap is the confirmation")
        assertTrue(only.proposal.sure && !ReadBack.needsYes(only.proposal))
        assertEquals(Proposals.Action.DROP, Stuck.request(card, Stuck.Exit.DROP, null, describe)!!.proposal.action)
        val move = Stuck.request(card, Stuck.Exit.MOVE, NOW + 3 * DAY, describe)!!
        assertEquals(Proposals.Action.RESCHEDULE, move.proposal.action)
        assertTrue("(epoch milliseconds ${NOW + 3 * DAY})" in move.request)
    }

    private fun entry(op: ReorgRequest.Op, to: Long? = null) = PhoneChange(
        "capture:c1", NOW, ChangeKind.NOTE, ChangeTarget("dkb", "item", "Call DKB"), buildMap { put(PhoneChange.OP, op.wire); to?.let { put(PhoneChange.TO, it.toString()) } }, "", "para",
        capture = "c1", transport = com.kbhatiya999.jarvis.core.memory.local.Transport.CAPTURE,
    )

    @Test fun eachExitShowsAtOnceOnThePhonesViewAndLeavesTheCard() {
        for (op in listOf(ReorgRequest.Op.DROP, ReorgRequest.Op.ONLY_REMINDER)) {
            val view = Overlay.view(ws, listOf(entry(op)), NOW)
            assertEquals(emptyList(), view.deadlines, op.wire)
            assertEquals(emptyList(), Stuck.cards(view, Ledger.EMPTY, emptyMap(), NOW))
        }
        val moved = Overlay.view(ws, listOf(entry(ReorgRequest.Op.MOVE_DATE, NOW + 3 * DAY)), NOW)
        assertEquals(NOW + 3 * DAY, moved.deadlines.single().dueMs)
        assertEquals(emptyList(), Stuck.cards(moved, Ledger.EMPTY, emptyMap(), NOW), "a deadline in the future is not stuck")
        val done = Overlay.view(ws, listOf(PhoneChange("d1", NOW, ChangeKind.DONE, ChangeTarget("dkb", "deadline", "Call DKB"), mapOf(PhoneChange.OUTCOME to "done"), "done", "today")), NOW)
        assertEquals(emptyList(), done.deadlines, "Done is the existing `done` change, which the apply script already handles")
        assertNotNull(Overlay.apply(ws, listOf(entry(ReorgRequest.Op.DROP)), NOW).view.changedOnPhone.takeIf { "dkb" in it })
    }
}
