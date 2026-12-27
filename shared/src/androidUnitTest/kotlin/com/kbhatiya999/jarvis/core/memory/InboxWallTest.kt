package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.conversation
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import dev.freellm.ChatMessage
import dev.freellm.ModelRef
import dev.freellm.Provider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core inbox-wall safety: old writes off, write-cypher removed, queue filtered, typed/journal requests captured only. */
class InboxWallTest {
    private val jarvis = Jarvis.fresh(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform

    private fun fine(s: String, p: JsonObject, w: Boolean) = if (w) qr(listOf("id"), listOf("row-1")) else if ("Person {id:'me'}" in s) profileRow() else qr(emptyList())

    private fun walled(graph: FakeGraph = FakeGraph(::fine), chat: FakeChat = FakeChat()): Memory {
        platform.files.remove("write_queue.json"); platform.files.remove("phone_changes.json"); platform.files.remove("phone_copy.json")
        return Memory(jarvis, graph, chat).also { m ->
            m.settings.inboxWall = true
            jarvis.active.quietHours = false
            m.scope = CoroutineScope(Dispatchers.Unconfined)
            m.settings.apply {
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"
                graphReady = true; clearWaiting()
            }
        }
    }

    private fun writes(g: FakeGraph) = g.calls.filter { it.third }.map { it.first }

    @Test fun aSkillRunBehindTheWallIsNotOfferedTheWriteToolAndARefusedWriteNeverReachesTheGraph() = runBlocking<Unit> {
        val chat = FakeChat(call("write-cypher", "query" to "CREATE (t:Task {id:'x'})", "reason" to "r"), say("It is in your inbox for Gemini to file."))
        val graph = FakeGraph(::fine)
        val r = SkillRuntime(chat, graph).run("remind me to pay rent", ModelRef(Provider.GEMINI, "gemini-3.8-flash"), "Monday", readOnly = true)
        assertTrue(writes(graph).isEmpty())
        assertFalse(r.wrote)
        assertTrue((chat.seen.first().first() as ChatMessage.System).text.endsWith(SkillRuntime.READ_ONLY))
        val openChat = FakeChat(say("ok")).also { SkillRuntime(it, FakeGraph(::fine)).run("x", ModelRef(Provider.GEMINI, "gemini-3.8-flash"), "Monday") }
        assertEquals(openChat.toolsOffered.first() - 1, chat.toolsOffered.first())
    }

    @Test fun onlyCapturesLeaveTheQueueBehindTheWallAndTheRestWait() = runBlocking<Unit> {
        platform.files.remove("write_queue.json"); platform.files.remove("phone_changes.json"); platform.files.remove("phone_copy.json")
        val q = WriteQueue(platform)
        q.add(QueuedWrite("e1", "edit", "MATCH (t:Task {id:'a'}) SET t.status='done' RETURN t.id AS id", JsonObject(emptyMap()), 1))
        q.add(QueuedWrite("c1", Inbox.KIND, Inbox.STATEMENT, JsonObject(emptyMap()), 2))
        val graph = FakeGraph(::fine)
        val r = q.flush(graph, only = setOf(Inbox.KIND))
        assertEquals(1, r.sent)
        assertEquals(listOf(Inbox.STATEMENT), writes(graph))
        assertEquals(listOf("e1"), q.items().map { it.id })
    }

    @Test fun theOldWritesAreOffBehindTheWall() = runBlocking<Unit> {
        val graph = FakeGraph(::fine)
        val m = walled(graph)
        jarvis.conversation.clear()
        jarvis.conversation.add(Message.USER, "I walked 5 km today")
        m.keepSaid("words of a cut talk")
        assertNull(m.recordTalks(force = true))
        assertFalse(m.digest())
        assertTrue(writes(graph).isEmpty())
        assertTrue(m.queue.items().isEmpty())
    }

    @Test fun aTypedRequestBehindTheWallIsAnsweredReadOnlyAndGoesIntoTheInboxWithItsAnswer() = runBlocking<Unit> {
        val graph = FakeGraph(::fine)
        val chat = FakeChat(say("It is in your inbox for Gemini to file."))
        val m = walled(graph, chat)
        m.handOffHost = FakeHost()
        m.settings.apply {
            powerful = false; skillAdded = false; offloadFirst = false
            setKey(Provider.GROQ, ""); setKey(Provider.OPENROUTER, "")
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            setDeferred(emptyList()); clearPendingHandOffs(); geminiQuotaUntil = 0L; quietUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        jarvis.chats.clearAll()
        val tid = jarvis.chats.typedThread(); jarvis.chats.add(tid, Message.USER, "mark the report done")
        val a = m.ask("mark the report done", Source.TEXT, threadId = tid)
        assertTrue(graph.calls.none { it.third })
        m.captureTypedThreads(force = true)
        val w = graph.calls.filter { it.third }
        // T62/T66 (145/19.1, 145/22.1): captures are accompanied by append-only Remark copies behind the wall.
        assertTrue(w.all { it.first == Inbox.STATEMENT || it.first == RemarkDbCopy.STATEMENT })
        assertTrue(a is Answer.Replied, a.toString())
        val c = w.single { it.first == Inbox.STATEMENT }.second
        assertEquals("User: mark the report done\nJarvis: It is in your inbox for Gemini to file.", (c["transcript"] as JsonPrimitive).content)
        assertEquals("chat (typed)", (c["where"] as JsonPrimitive).content)
    }

    @Test fun aJournalEntryBehindTheWallBecomesACaptureAndDeletingIsGeminis() = runBlocking<Unit> {
        val graph = FakeGraph(::fine)
        val m = walled(graph)
        val r = m.journal("A hard day at work", listOf("Tired"), "private", "app")
        assertTrue(r.ok, r.text)
        assertEquals("Kept in your inbox: Gemini files it in your journal.", r.text)
        val allWrites = writes(graph)
        assertTrue(allWrites.all { it == Inbox.STATEMENT || it == RemarkDbCopy.STATEMENT })
        val params = graph.calls.single { it.third && it.first == Inbox.STATEMENT }.second
        assertEquals("User: Journal entry (mood: tired) [private]: A hard day at work", (params["transcript"] as JsonPrimitive).content)
        assertEquals("journal (app)", (params["where"] as JsonPrimitive).content)
        val beforeDelete = allWrites.size
        val d = m.deleteJournal("j-1")
        assertFalse(d.ok)
        assertTrue("Gemini" in d.text)
        assertEquals(beforeDelete, writes(graph).size)
    }

    @Test fun flushMergesConcurrentAddReplaceAndRemoveWithoutLosingWrites() = runBlocking {
        platform.files.remove("write_queue.json")
        val q = WriteQueue(platform)
        q.add(QueuedWrite("e1", Inbox.KIND, Inbox.STATEMENT, JsonObject(emptyMap()), 1))
        q.add(QueuedWrite("e2", Inbox.KIND, Inbox.STATEMENT, JsonObject(emptyMap()), 2))
        q.add(QueuedWrite("e3", Inbox.KIND, Inbox.STATEMENT, JsonObject(emptyMap()), 3))
        var mutated = false
        val graph = FakeGraph { _, _, _ ->
            if (!mutated) {
                mutated = true
                q.add(QueuedWrite("e4", Inbox.KIND, Inbox.STATEMENT, JsonObject(emptyMap()), 4))
                q.add(QueuedWrite("e2", Inbox.KIND, Inbox.STATEMENT, JsonObject(emptyMap()), 20))
                q.remove("e3")
            }
            qr(listOf("id"), listOf("ok"))
        }
        val r = q.flush(graph)
        assertEquals(3, r.sent)
        val remaining = q.items().associateBy { it.id }
        assertEquals(setOf("e2", "e4"), remaining.keys, "added and replaced entries must survive flush; removed entry must not resurrect")
        assertEquals(20L, remaining["e2"]?.at)
    }

    @Test fun flushCancellationPreservesConcurrentChanges() = runBlocking {
        platform.files.remove("write_queue.json")
        val q = WriteQueue(platform)
        q.add(QueuedWrite("e1", Inbox.KIND, Inbox.STATEMENT, JsonObject(emptyMap()), 1))
        q.add(QueuedWrite("e2", Inbox.KIND, Inbox.STATEMENT, JsonObject(emptyMap()), 2))
        val graph = FakeGraph { _, _, _ ->
            q.add(QueuedWrite("e3", Inbox.KIND, Inbox.STATEMENT, JsonObject(emptyMap()), 3))
            q.remove("e2")
            throw kotlinx.coroutines.CancellationException("cancelled mid-flight")
        }
        val caught = try {
            q.flush(graph)
            false
        } catch (_: kotlinx.coroutines.CancellationException) {
            true
        }
        assertTrue(caught)
        assertEquals(listOf("e1", "e3"), q.items().map { it.id })
    }
}
