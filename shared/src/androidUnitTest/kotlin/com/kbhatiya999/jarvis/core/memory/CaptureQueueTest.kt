package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.conversation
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
import kotlin.test.assertIs
import kotlin.test.assertTrue
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.Provider

/** Nothing said to Jarvis is lost: the phone writes the raw words first, queues them when the memory is out of reach, and sends them later once. */
class CaptureQueueTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform

    private fun memory(chat: ChatClient, graph: GraphStore, configure: MemorySettings.() -> Unit = {}): Memory {
        platform.files.remove(WriteQueue.FILE); platform.files.remove(WriteQueue.FAILED)
        val m = Memory(jarvis, graph, chat).also { it.settings.inboxWall = false }
        m.settings.offloadFirst = false; m.settings.clearWaiting() // these tests are about the phone running requests itself; offload first has its own tests
        m.handOffHost = FakeHost()
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD
            neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
            graphReady = true
            powerful = false
            setKey(Provider.GROQ, ""); setKey(Provider.OPENROUTER, "")
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            setDeferred(emptyList()); clearPendingHandOffs(); geminiQuotaUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        m.settings.configure()
        return m
    }

    private fun ok() = FakeGraph { s, p, _ ->
        when {
            s.contains("Person {id:'me'}") -> profileRow()
            s.startsWith("MERGE (e:Event {id: \$id})") -> qr(listOf("id"), listOf((p["id"] as JsonPrimitive).content))
            else -> qr(emptyList())
        }
    }

    private fun captured(graph: FakeGraph) = graph.calls.filter { it.first == SaidWords.STATEMENT }

    @Test fun theWordsAreWrittenFirstAndTheModelIsToldWhereTheyAre() = runBlocking {
        val graph = ok()
        val chat = FakeChat(say("Noted."))
        memory(chat, graph).ask("I want to run on Sunday morning", Source.TEXT)
        val write = captured(graph).single()
        assertEquals("I want to run on Sunday morning", (write.second["text"] as JsonPrimitive).content)
        assertEquals("text", (write.second["channel"] as JsonPrimitive).content)
        assertTrue(write.third, "it is a write")
        val id = (write.second["id"] as JsonPrimitive).content
        val system = chat.seen.single().first() as ChatMessage.System
        assertTrue("YOUR WORDS: the user's message is already saved as Event {id: '$id'}" in system.text, "the model files FROM it instead of capturing again")
        assertTrue(graph.calls.indexOf(write) < graph.calls.indexOfFirst { it.first.contains("Person {id:'me'}") }, "before any model runs")
    }

    @Test fun aSecretIsNeverWritten() = runBlocking {
        val graph = ok()
        memory(FakeChat(say("I won't keep that.")), graph).ask("my password is hunter2", Source.TEXT)
        assertEquals("[secret withheld]", (captured(graph).single().second["text"] as JsonPrimitive).content)
    }

    @Test fun whenTheMemoryIsOutOfReachTheWordsWaitAndAreSentOnceLater() = runBlocking {
        var down = true
        val graph = FakeGraph { s, p, _ ->
            if (down) throw GraphException("Can't reach Neo4j", unreachable = true)
            if (s.startsWith("MERGE (e:Event {id: \$id})")) qr(listOf("id"), listOf((p["id"] as JsonPrimitive).content)) else qr(emptyList())
        }
        val m = memory(FakeChat(say("never")), graph)
        m.ask("call the plumber tomorrow", Source.TEXT)
        assertEquals(1, m.queue.pending.value, "the words wait on the phone")
        val id = m.queue.items().single().id
        down = false
        m.flushQueue()
        assertEquals(0, m.queue.pending.value)
        val sent = captured(graph).last()
        assertEquals(id, (sent.second["id"] as JsonPrimitive).content, "the same id: sending it again could never make a second copy")
        assertEquals("call the plumber tomorrow", (sent.second["text"] as JsonPrimitive).content)
    }

    @Test fun theQueueKeepsOrderStopsWhenUnreachableAndSetsAsideWhatIsAlwaysRefused() = runBlocking {
        platform.files.remove(WriteQueue.FILE); platform.files.remove(WriteQueue.FAILED)
        val q = WriteQueue(platform)
        val a = SaidWords.said("a", "first", 1, "text"); val b = SaidWords.said("b", "second", 2, "text"); val c = SaidWords.said("c", "third", 3, "text")
        q.add(a); q.add(b); q.add(c)
        val order = mutableListOf<String>()
        var downAt: String? = "b"
        val graph = FakeGraph { _, p, _ ->
            val id = (p["id"] as JsonPrimitive).content
            order += id
            if (id == downAt) throw GraphException("down", unreachable = true)
            qr(listOf("id"), listOf(id))
        }
        val r1 = q.flush(graph)
        assertEquals(listOf("a", "b"), order, "oldest first, and nothing after the memory became unreachable")
        assertEquals(1, r1.sent); assertEquals(listOf("b", "c"), q.items().map { it.id })
        downAt = null
        q.flush(graph)
        assertTrue(q.items().isEmpty())
        // A write the graph always refuses (not unreachable) is set aside after MAX_ATTEMPTS, so it never blocks the rest and is never silently lost.
        q.add(SaidWords.said("bad", "x", 4, "text")); q.add(SaidWords.said("good", "y", 5, "text"))
        val refusing = FakeGraph { _, p, _ ->
            val id = (p["id"] as JsonPrimitive).content
            if (id == "bad") throw GraphException("syntax error") else qr(listOf("id"), listOf(id))
        }
        repeat(WriteQueue.MAX_ATTEMPTS) { q.flush(refusing) }
        assertTrue(q.items().isEmpty())
        assertEquals(listOf("bad"), q.setAside().map { it.id })
    }

    @Test fun aSpokenRequestCapturesWhatThePersonSaidNotTheVoiceModelsRewording() = runBlocking {
        val graph = ok()
        val m = memory(FakeChat(say("Moved.")), graph)
        val writer = jarvis.conversation.createWriter()
        writer.addUser("um can you push the gym thing to like seven")
        writer.closeTurn()
        m.ask("Move the gym session to 7 pm", Source.VOICE)
        assertEquals("um can you push the gym thing to like seven", (captured(graph).single().second["text"] as JsonPrimitive).content)
    }

    @Test fun aHandOffTellsGeminiWhereTheWordsAlreadyAre() = runBlocking {
        val graph = ok()
        val m = memory(FakeChat(call("escalate", "reason" to "a plan across projects")), graph)
        val a = m.ask("replan my whole quarter", Source.TEXT)
        assertIs<Answer.HandOffCard>(a)
        val id = (captured(graph).single().second["id"] as JsonPrimitive).content
        assertTrue("captured=$id" in a.prompt, a.prompt)
        assertEquals("replan my whole quarter", HandOff.requestOf(a.prompt))
    }

    @Test fun onlyGeminisWritesAnswerAHandOff() = runBlocking {
        val graph = ok()
        val m = memory(FakeChat(), graph)
        m.settings.addPendingHandOff(PendingHandOff("replan", platform.now - 60_000))
        m.checkHandOffs()
        assertTrue(graph.calls.any { "NOT e.by STARTS WITH 'phone'" in it.first }, "the phone's own captures are not Gemini's answer")
    }

    @Test fun nothingIsCapturedWhenTheMemoryIsNotSetUp() = runBlocking {
        val graph = ok()
        memory(FakeChat(say("ok")), graph) { graphReady = false }.ask("hello", Source.TEXT)
        assertTrue(captured(graph).isEmpty(), "a database that is not set up for this layout is never written to")
    }

    @Test fun writeQueueFailedWatchableRetrySetAsideAndDismissSetAsideWorkEndToEnd() = runBlocking<Unit> {
        platform.files.remove(WriteQueue.FILE); platform.files.remove(WriteQueue.FAILED)
        val q = WriteQueue(platform)
        assertEquals(0, q.failed.value)
        assertEquals(0, q.retrySetAside())
        assertEquals(0, q.dismissSetAside())

        q.add(SaidWords.said("bad-1", "first bad", 1L, "text"))
        q.add(SaidWords.said("bad-2", "second bad", 2L, "text"))
        val refusing = FakeGraph { _, _, _ -> throw GraphException("syntax error") }
        repeat(WriteQueue.MAX_ATTEMPTS) { q.flush(refusing) }

        assertTrue(q.items().isEmpty())
        assertEquals(0, q.pending.value)
        assertEquals(2, q.failed.value)
        assertEquals(listOf("bad-1", "bad-2"), q.setAside().map { it.id })
        assertTrue(q.setAside().all { it.attempts == WriteQueue.MAX_ATTEMPTS })

        // retrySetAside moves entries out of FAILED back to FILE with attempts = 0 and resets failed.value to 0
        val moved = q.retrySetAside()
        assertEquals(2, moved)
        assertEquals(0, q.failed.value)
        assertTrue(q.setAside().isEmpty())
        assertFalse(platform.files.containsKey(WriteQueue.FAILED))
        assertEquals(2, q.pending.value)
        assertEquals(listOf("bad-1", "bad-2"), q.items().map { it.id })
        assertTrue(q.items().all { it.attempts == 0 })

        // Flushing against a healthy graph now delivers the retried entries
        val accepting = ok()
        val flushed = q.flush(accepting)
        assertEquals(2, flushed.sent)
        assertEquals(0, flushed.left)
        assertEquals(0, q.pending.value)
        assertEquals(0, q.failed.value)

        // Set aside again and dismissSetAside discards them cleanly without moving back to FILE
        q.add(SaidWords.said("bad-3", "third bad", 3L, "text"))
        repeat(WriteQueue.MAX_ATTEMPTS) { q.flush(refusing) }
        assertEquals(1, q.failed.value)
        assertEquals(1, q.dismissSetAside())
        assertEquals(0, q.failed.value)
        assertTrue(q.setAside().isEmpty())
        assertFalse(platform.files.containsKey(WriteQueue.FAILED))
        assertTrue(q.items().isEmpty())
        assertEquals(0, q.pending.value)
        assertEquals(0, q.dismissSetAside())
    }

    @Test fun memoryRetryAndDismissFailedWritesDelegateToWriteQueue() = runBlocking<Unit> {
        var refuse = true
        val graph = FakeGraph { s, p, _ ->
            if (refuse && s.startsWith("MERGE (e:Event {id: \$id})")) throw GraphException("bad syntax")
            if (s.startsWith("MERGE (e:Event {id: \$id})")) qr(listOf("id"), listOf((p["id"] as JsonPrimitive).content))
            else qr(emptyList())
        }
        val m = memory(FakeChat(), graph)
        m.queue.add(SaidWords.said("m-bad", "retry me", 10L, "text"))
        repeat(WriteQueue.MAX_ATTEMPTS) { m.flushQueue() }
        assertEquals(1, m.queue.failed.value)
        assertEquals(1, m.queueView().failedWrites)

        refuse = false
        assertEquals(1, m.retryFailedWrites())
        assertEquals(0, m.queue.failed.value)
        assertEquals(0, m.queue.pending.value)
        assertEquals(0, m.queueView().failedWrites)

        refuse = true
        m.queue.add(SaidWords.said("m-dismiss", "dismiss me", 20L, "text"))
        repeat(WriteQueue.MAX_ATTEMPTS) { m.flushQueue() }
        assertEquals(1, m.queue.failed.value)
        assertEquals(1, m.dismissFailedWrites())
        assertEquals(0, m.queue.failed.value)
        assertTrue(m.queue.items().isEmpty())
    }
}
