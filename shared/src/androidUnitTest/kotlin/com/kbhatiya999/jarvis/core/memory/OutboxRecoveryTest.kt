package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.neo4j.Neo4jMemoryReads
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 142/1.1 O5 recovery tests (written without running gradle in this environment). */
class OutboxRecoveryTest {
    private val t0 = 1_800_000_000_000L

    private fun memory(graph: GraphStore, wall: Boolean = true): Memory {
        val platform = FakePlatform(now = t0)
        val jarvis = Jarvis.fresh(platform)
        return Memory(jarvis, graph, FakeChat()).also {
            it.settings.inboxWall = wall
            it.settings.connectionMode = ConnectionMode.PASSWORD
            it.settings.neo4jUrl = "neo4j+s://test.databases.neo4j.io"
            it.settings.neo4jUser = "neo4j"
            it.settings.neo4jPassword = "pw"
            it.settings.graphReady = true
        }
    }

    private fun proposed(id: String, capture: String?, status: ChangeStatus = ChangeStatus.PROPOSED) = PhoneChange(
        id = id,
        at = t0 - 20 * 60_000L,
        kind = ChangeKind.DONE,
        target = ChangeTarget("t1", "Task", "Submit report"),
        values = mapOf(PhoneChange.OUTCOME to "done"),
        why = "Submit report",
        source = "talk",
        capture = capture,
        status = status,
    )

    @Test fun releasesOnlyOrphanedAgedReviewCaptures() = runBlocking {
        val graph = FakeGraph { stmt, _, write ->
            when {
                stmt == Neo4jMemoryReads.REVIEW_CAPTURE_IDS_QUERY ->
                    qr(
                        listOf("id"),
                        listOf("orphan-1"),
                        listOf("has-prop"),
                        listOf("has-talk-id-only"),
                        listOf("has-unsent"),
                        listOf("queued-status"),
                        listOf("queued-capture"),
                        listOf("queued-change"),
                    )
                write && stmt == Inbox.SET_STATUS_STATEMENT -> qr(listOf("id"), listOf("ok"))
                else -> qr(emptyList())
            }
        }
        val m = memory(graph)
        m.changes.add(proposed("talk:has-prop:0", capture = "has-prop", status = ChangeStatus.PROPOSED))
        m.changes.add(proposed("talk:has-talk-id-only:0", capture = null, status = ChangeStatus.PROPOSED))
        m.changes.add(proposed("talk:has-unsent:0", capture = "has-unsent", status = ChangeStatus.UNSENT))
        m.queue.add(Inbox.setStatusWrite("queued-status", Inbox.FILED, t0 - 1_000L))
        m.queue.add(
            Inbox.write(
                Inbox.Capture("queued-capture", t0 - 20 * 60_000L, t0 - 15 * 60_000L, "User: hi", "voice", null, "[]", null, 0, 0),
                status = Inbox.REVIEW,
            ),
        )
        m.queue.add(PhoneSync.write(listOf(proposed("talk:queued-change:0", capture = "queued-change", status = ChangeStatus.UNSENT))))

        val releasedCount = m.graphSyncUseCase.recoverOrphanedReviewCaptures()
        assertEquals(1, releasedCount)

        val readCall = graph.calls.single { it.first == Neo4jMemoryReads.REVIEW_CAPTURE_IDS_QUERY }
        val cutoffParam = (readCall.second["olderThanMs"] as JsonPrimitive).longOrNull
        assertEquals(t0 - GraphSyncUseCase.REVIEW_RECOVERY_MIN_AGE_MS, cutoffParam)

        val statusWrites = graph.calls.filter { it.first == Inbox.SET_STATUS_STATEMENT }
        assertEquals(1, statusWrites.size)
        assertEquals("orphan-1", (statusWrites.single().second["id"] as JsonPrimitive).contentOrNull)
        assertEquals(Inbox.NEW, (statusWrites.single().second["status"] as JsonPrimitive).contentOrNull)
    }

    @Test fun wallAndReadErrorsKeepRecoverySafe() = runBlocking {
        val readCalls = ArrayList<String>()
        val graph = FakeGraph { stmt, _, _ ->
            readCalls += stmt
            throw GraphException("boom")
        }
        val mWallOff = memory(graph, wall = false)
        assertEquals(0, mWallOff.graphSyncUseCase.recoverOrphanedReviewCaptures())
        assertTrue(readCalls.isEmpty(), "wall-off path must not run review capture recovery")

        val mWallOn = memory(graph, wall = true)
        assertEquals(0, mWallOn.graphSyncUseCase.recoverOrphanedReviewCaptures(), "read failure must not throw")
        assertEquals(listOf(Neo4jMemoryReads.REVIEW_CAPTURE_IDS_QUERY), readCalls)
    }

    @Test fun readQueryAndSetStatusPassThroughWall() = runBlocking {
        val inner = FakeGraph { stmt, _, write ->
            when {
                stmt == Neo4jMemoryReads.REVIEW_CAPTURE_IDS_QUERY -> qr(listOf("id"), listOf("c-old"))
                write && stmt == Inbox.SET_STATUS_STATEMENT -> qr(listOf("id"), listOf("c-old"))
                else -> qr(emptyList())
            }
        }
        val walled = WalledGraph(inner) { true }
        val reads = Neo4jMemoryReads(walled)
        assertEquals(listOf("c-old"), reads.readReviewCaptureIds(t0 - GraphSyncUseCase.REVIEW_RECOVERY_MIN_AGE_MS))
        assertTrue(WalledGraph.allowed(Inbox.SET_STATUS_STATEMENT))
    }

    @Test fun captureIdFromTalkChangeIdParsesEdgeCases() {
        assertEquals("c1", GraphSyncUseCase.captureIdFromTalkChangeId("talk:c1:0"))
        assertEquals("a:b:c", GraphSyncUseCase.captureIdFromTalkChangeId("talk:a:b:c:12"))
        assertNull(GraphSyncUseCase.captureIdFromTalkChangeId("capture:c1"))
        assertNull(GraphSyncUseCase.captureIdFromTalkChangeId("talk::0"))
        assertNull(GraphSyncUseCase.captureIdFromTalkChangeId("talk:c1:"))
        assertNotNull(GraphSyncUseCase.captureIdFromTalkChangeId("talk:cap-1:3"))
    }

    @Test fun sentPollRotatesInChunksSoOlderEntriesAreNeverStarved() {
        val m = memory(FakeGraph())
        val all = (0 until 230).map { i ->
            PhoneChange(
                id = "s-${i.toString().padStart(3, '0')}",
                at = t0 + i,
                kind = ChangeKind.DONE,
                target = ChangeTarget("t1", "Task", "Item $i"),
                transport = Transport.PHONE_CHANGE,
                status = ChangeStatus.SENT,
            )
        }
        val first = m.graphSyncUseCase.nextSentPollChunk(all)
        val second = m.graphSyncUseCase.nextSentPollChunk(all)
        val third = m.graphSyncUseCase.nextSentPollChunk(all)
        val wrapped = m.graphSyncUseCase.nextSentPollChunk(all)
        assertEquals(100, first.size)
        assertEquals(100, second.size)
        assertEquals(30, third.size)
        assertEquals(all.map { it.id }.toSet(), (first + second + third).toSet())
        assertEquals(first, wrapped, "chunk cursor wraps back to oldest after covering all entries")
    }
}
