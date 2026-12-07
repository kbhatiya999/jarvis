package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.Transport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 40/3.1 The queue strip's model: one list of what waits for Gemini, whose count is the one `GeminiBacklog` gives the card. */
class QueueViewTest {
    private fun change(id: String, at: Long, kind: ChangeKind = ChangeKind.DONE, status: ChangeStatus = ChangeStatus.UNSENT, transport: Transport = Transport.PHONE_CHANGE, queued: Boolean = false) =
        PhoneChange(id, at, kind, ChangeTarget("i-$id", "task", "Item $id"), status = status, transport = transport, queued = queued)

    private fun tray(id: String, text: String, at: Long) = TrayItem(id, text, at, Source.TEXT, "why", emptyList(), null)

    @Test fun entriesAreOldestFirstWithKindTextAndAction() {
        val v = QueueView.of(
            ready = listOf(ChangesReady.Ready("c1", 2, 0, 30)),
            changes = listOf(change("a", 10), change("b", 20, status = ChangeStatus.SENT)),
            tray = listOf(tray("t1", "sort my week", 5)),
        )
        assertEquals(listOf("t1", "a", "b", "c1"), v.entries.map { it.id })
        assertEquals(listOf(QueueView.Kind.REQUEST, QueueView.Kind.CHANGE, QueueView.Kind.CHANGE, QueueView.Kind.TALK), v.entries.map { it.kind })
        assertEquals(listOf(QueueView.Action.DROP, QueueView.Action.UNDO, QueueView.Action.NONE, QueueView.Action.NONE), v.entries.map { it.action }, "Drop for the tray, Undo only for an unsent change")
        assertEquals("A talk, 2 changes drafted", v.entries.last().text)
        assertEquals("Queued for Gemini: 4", v.title())
    }

    @Test fun theCountIsTheCardsCount() {
        val ready = listOf(ChangesReady.Ready("c1", 3, 1, 10), ChangesReady.Ready("c2", 0, 0, 20))
        val changes = listOf(
            change("a", 1), change("b", 2),
            change("j", 3, kind = ChangeKind.JOURNAL, transport = Transport.CAPTURE), // a talk, not a change (38/2.1)
            change("s", 4, kind = ChangeKind.SPOKE), // bookkeeping
            change("l", 5, transport = Transport.LOCAL),
            change("done", 6, status = ChangeStatus.APPLIED),
        )
        val trayItems = listOf(tray("t1", "plan ahead", 7), tray("t2", ChangesReady.REQUEST + ": 2 talks ready", 8), tray("t3", Memory.PHONE_REQUEST + ": 2 changes from the phone waiting", 9))
        for (graph in listOf(0, 2, 7)) {
            val card = GeminiBacklog.of(ready, changes.filter { it.forGemini }.map { it.at }, trayItems.filterNot { it.text.startsWith(ChangesReady.REQUEST) || it.text.startsWith(Memory.PHONE_REQUEST) }.map { it.at }, graph, 1L)
            val v = QueueView.of(ready, changes, trayItems, graph, 1L)
            // the card's changes also count the ones drafted inside talks; the strip lists the talks themselves
            assertEquals(card.talks + changes.count { it.forGemini } + card.requests, v.count, "graph $graph")
        }
    }

    @Test fun theGraphsOtherTalksAreOneLineThatCountsAll() {
        val v = QueueView.of(listOf(ChangesReady.Ready("c1", 0, 0, 10)), emptyList(), emptyList(), graphWaiting = 5, graphOldestMs = 3)
        assertEquals(5, v.count)
        assertEquals(2, v.entries.size)
        assertEquals(4, v.entries.first().n)
        assertTrue("4 more" in v.entries.first().text)
    }

    @Test fun anUnsentChangeInTheOutboxCannotBeUndone() {
        val v = QueueView.of(emptyList(), listOf(change("q", 1, queued = true)), emptyList())
        assertEquals(QueueView.Action.NONE, v.entries.single().action)
    }

    @Test fun nothingQueuedIsEmpty() {
        val v = QueueView.of(emptyList(), emptyList(), emptyList())
        assertFalse(v.any)
        assertEquals(0, v.count)
    }

    @Test fun preservedHandedOverReadyReducesUnnamedOverflowAndKeepsCountAndNotices() {
        val ready = listOf(ChangesReady.Ready("c1", 1, 0, 10))
        val handedOver = listOf(
            ChangesReady.Ready("c1", 1, 0, 10), // duplicate of ready: ignored
            ChangesReady.Ready("c2", 2, 1, 20),
            ChangesReady.Ready("c3", 0, 0, 30),
        )
        val changes = listOf(change("a", 5), change("b", 6, status = ChangeStatus.APPLIED))
        val trayItems = listOf(tray("t1", "plan my week", 40))

        // Partial preservation: graphWaiting=5, ready=1, preserved=2 -> unnamed=2
        val partial = QueueView.of(
            ready = ready,
            changes = changes,
            tray = trayItems,
            graphWaiting = 5,
            graphOldestMs = 2,
            handedOverReady = handedOver,
            splitNotice = "Sent 50 of 53 — 3 still queued.",
            failedWrites = 2,
        )
        assertEquals("Sent 50 of 53 — 3 still queued.", partial.splitNotice)
        assertEquals(2, partial.failedWrites)
        assertEquals(maxOf(ready.size, 5) + 1 + 1, partial.count)
        assertEquals(listOf("graph", "a", "c1", "c2", "c3", "t1"), partial.entries.map { it.id })
        assertEquals("2 more in your memory's inbox", partial.entries.first().text)
        assertEquals(2, partial.entries.first().n)
        assertEquals("A talk, 2 changes drafted", partial.entries.first { it.id == "c2" }.text)
        assertEquals("A talk to file", partial.entries.first { it.id == "c3" }.text)

        // Full preservation: graphWaiting=3, ready=1, preserved=2 -> unnamed=0 (no "more in your memory's inbox" line)
        val full = QueueView.of(
            ready = ready,
            changes = changes,
            tray = trayItems,
            graphWaiting = 3,
            graphOldestMs = 2,
            handedOverReady = handedOver,
        )
        assertEquals(maxOf(ready.size, 3) + 1 + 1, full.count)
        assertFalse(full.entries.any { it.id == "graph" })
        assertEquals(listOf("a", "c1", "c2", "c3", "t1"), full.entries.map { it.id })
    }
}
