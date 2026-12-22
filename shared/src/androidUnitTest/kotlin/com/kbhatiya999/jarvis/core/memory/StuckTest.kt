package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.StructureTestKit.DAY
import com.kbhatiya999.jarvis.core.memory.StructureTestKit.NOW
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StuckTest {
    private val kit = StructureTestKit
    private val ws = kit.ws(listOf(kit.dkbDeadline()), kit.dkbHistory())

    @Test fun stuckConditionsKeepSilenceAndCap() {
        val cards = Stuck.cards(ws, Ledger.EMPTY, emptyMap(), NOW)
        assertEquals(listOf("dkb"), cards.map { it.id })
        assertEquals(Stuck.Why.RAISED_OFTEN, cards[0].why)
        assertEquals(emptyList(), Stuck.cards(kit.ws(listOf(kit.deadline("dkb", "Call DKB", NOW - DAY, crit = 1)), kit.dkbHistory().take(1)), Ledger.EMPTY, emptyMap(), NOW))
        assertEquals(Stuck.Why.PASSED_LONG, Stuck.cards(kit.ws(listOf(kit.deadline("x", "Renew", NOW - 8 * DAY))), Ledger.EMPTY, emptyMap(), NOW).single().why)
        for (d in listOf(kit.deadline("dkb", "soft", kit.DKB_DUE, hard = false, crit = 1), kit.deadline("dkb", "future", NOW + DAY, crit = 1), kit.deadline("dkb", "critical", kit.DKB_DUE, crit = 2))) {
            assertEquals(emptyList(), Stuck.cards(kit.ws(listOf(d), kit.dkbHistory()), Ledger.EMPTY, emptyMap(), NOW))
        }
        val kept = mapOf("dkb" to NOW + Stuck.KEEP_MS)
        assertEquals(emptyList(), Stuck.cards(ws, Ledger.EMPTY, kept, NOW))
        assertEquals(listOf("dkb"), Stuck.cards(ws, Ledger.EMPTY, kept, NOW + Stuck.KEEP_MS + 1).map { it.id })
        assertEquals(3, Stuck.cards(kit.ws((1..5).map { kit.deadline("d$it", "D$it", NOW - (8 + it) * DAY) }), Ledger.EMPTY, emptyMap(), NOW).size)
    }

    @Test fun exitsClearCardImmediatelyOnOverlay() {
        fun entry(op: ReorgRequest.Op, to: Long? = null) = PhoneChange(
            "capture:c1", NOW, ChangeKind.NOTE, ChangeTarget("dkb", "item", "Call DKB"),
            buildMap { put(PhoneChange.OP, op.wire); to?.let { put(PhoneChange.TO, it.toString()) } },
            "", "para", capture = "c1", transport = com.kbhatiya999.jarvis.core.memory.local.Transport.CAPTURE,
        )
        for (op in listOf(ReorgRequest.Op.DROP, ReorgRequest.Op.ONLY_REMINDER)) {
            val view = Overlay.view(ws, listOf(entry(op)), NOW)
            assertEquals(emptyList(), view.deadlines, op.wire)
            assertEquals(emptyList(), Stuck.cards(view, Ledger.EMPTY, emptyMap(), NOW))
        }
        val moved = Overlay.view(ws, listOf(entry(ReorgRequest.Op.MOVE_DATE, NOW + 3 * DAY)), NOW)
        assertEquals(emptyList(), Stuck.cards(moved, Ledger.EMPTY, emptyMap(), NOW))
        val done = Overlay.view(ws, listOf(PhoneChange("d1", NOW, ChangeKind.DONE, ChangeTarget("dkb", "deadline", "Call DKB"), mapOf(PhoneChange.OUTCOME to "done"), "done", "today")), NOW)
        assertTrue(done.deadlines.isEmpty())
    }
}
