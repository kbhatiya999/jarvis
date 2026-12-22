package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core offline WriteQueue ordering, idempotence, retry/dismiss of failed writes, and secret redaction. */
class CaptureQueueTest {
    private fun freshMemory(graph: GraphStore): Pair<Memory, FakePlatform> {
        val platform = FakePlatform()
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, graph, FakeChat()).also { it.settings.inboxWall = true }
        m.handOffHost = FakeHost()
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            graphReady = true
        }
        return m to platform
    }

    private fun ok() = FakeGraph { s, p, _ ->
        when {
            s.contains("Person {id:'me'}") -> profileRow()
            s.startsWith("MERGE (e:Event {id: \$id})") -> qr(listOf("id"), listOf((p["id"] as JsonPrimitive).content))
            else -> qr(emptyList())
        }
    }

    @Test fun secretTextIsWithheldBeforeQueuing() {
        val q = SaidWords.said("s1", "my password is hunter2", 1L, "text")
        assertEquals("[secret withheld]", (q.params["text"] as JsonPrimitive).content)
    }

    @Test fun queueKeepsOrderStopsWhenUnreachableAndSetsAsideRefused() = runBlocking {
        val platform = FakePlatform()
        val q = WriteQueue(platform)
        q.add(SaidWords.said("a", "first", 1, "text"))
        q.add(SaidWords.said("b", "second", 2, "text"))
        q.add(SaidWords.said("c", "third", 3, "text"))
        val order = mutableListOf<String>()
        var downAt: String? = "b"
        val graph = FakeGraph { _, p, _ ->
            val id = (p["id"] as JsonPrimitive).content
            order += id
            if (id == downAt) throw GraphException("down", unreachable = true)
            qr(listOf("id"), listOf(id))
        }
        val r1 = q.flush(graph)
        assertEquals(listOf("a", "b"), order)
        assertEquals(1, r1.sent); assertEquals(listOf("b", "c"), q.items().map { it.id })
        downAt = null
        q.flush(graph)
        assertTrue(q.items().isEmpty())

        q.add(SaidWords.said("bad", "x", 4, "text")); q.add(SaidWords.said("good", "y", 5, "text"))
        val refusing = FakeGraph { _, p, _ ->
            val id = (p["id"] as JsonPrimitive).content
            if (id == "bad") throw GraphException("syntax error") else qr(listOf("id"), listOf(id))
        }
        repeat(WriteQueue.MAX_ATTEMPTS) { q.flush(refusing) }
        assertTrue(q.items().isEmpty())
        assertEquals(listOf("bad"), q.setAside().map { it.id })
    }

    @Test fun retryAndDismissSetAsideWorkEndToEnd() = runBlocking<Unit> {
        val platform = FakePlatform()
        val q = WriteQueue(platform)
        q.add(SaidWords.said("bad-1", "first bad", 1L, "text"))
        q.add(SaidWords.said("bad-2", "second bad", 2L, "text"))
        val refusing = FakeGraph { _, _, _ -> throw GraphException("syntax error") }
        repeat(WriteQueue.MAX_ATTEMPTS) { q.flush(refusing) }

        assertEquals(2, q.failed.value)
        assertEquals(2, q.retrySetAside())
        assertEquals(0, q.failed.value)
        assertFalse(platform.files.containsKey(WriteQueue.FAILED))
        assertEquals(2, q.pending.value)
        assertTrue(q.items().all { it.attempts == 0 })

        val flushed = q.flush(ok())
        assertEquals(2, flushed.sent)
        assertEquals(0, q.pending.value)

        q.add(SaidWords.said("bad-3", "third bad", 3L, "text"))
        repeat(WriteQueue.MAX_ATTEMPTS) { q.flush(refusing) }
        assertEquals(1, q.dismissSetAside())
        assertEquals(0, q.failed.value)
        assertTrue(q.items().isEmpty())
    }

    @Test fun memoryRetryAndDismissFailedWritesDelegateToWriteQueue() = runBlocking<Unit> {
        var refuse = true
        val graph = FakeGraph { s, p, _ ->
            if (refuse && s.startsWith("MERGE (e:Event {id: \$id})")) throw GraphException("bad syntax")
            if (s.startsWith("MERGE (e:Event {id: \$id})")) qr(listOf("id"), listOf((p["id"] as JsonPrimitive).content))
            else qr(emptyList())
        }
        val (m, _) = freshMemory(graph)
        m.queue.add(SaidWords.said("m-bad", "retry me", 10L, "text"))
        repeat(WriteQueue.MAX_ATTEMPTS) { m.flushQueue() }
        assertEquals(1, m.queueView().failedWrites)

        refuse = false
        assertEquals(1, m.retryFailedWrites())
        assertEquals(0, m.queueView().failedWrites)

        refuse = true
        m.queue.add(SaidWords.said("m-dismiss", "dismiss me", 20L, "text"))
        repeat(WriteQueue.MAX_ATTEMPTS) { m.flushQueue() }
        assertEquals(1, m.dismissFailedWrites())
        assertEquals(0, m.queue.failed.value)
    }

    @Test fun onlyGeminisWritesAnswerAHandOff() = runBlocking {
        val graph = ok()
        val (m, platform) = freshMemory(graph)
        m.settings.addPendingHandOff(PendingHandOff("replan", platform.now - 60_000))
        m.checkHandOffs()
        assertTrue(graph.calls.any { "NOT e.by STARTS WITH 'phone'" in it.first })
    }
}
