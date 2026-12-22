package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.ThreadIds
import dev.freellm.Provider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core thread isolation, quiet typed-thread capture, bounded history, and search (wall ON). */
class ChatMemoryTest {
    private val min = 60_000L
    private fun fine(s: String, p: JsonObject, w: Boolean) = if (w) qr(listOf("id"), listOf("row-1")) else if ("Person {id:'me'}" in s) profileRow() else qr(emptyList())

    private fun memory(platform: FakePlatform, chat: FakeChat, graph: FakeGraph = FakeGraph(::fine)): Pair<Jarvis, Memory> {
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, graph, chat)
        m.settings.inboxWall = true
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            powerful = false; skillAdded = false; offloadFirst = false
            setKey(Provider.GROQ, ""); setKey(Provider.OPENROUTER, "")
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            setDeferred(emptyList()); clearPendingHandOffs(); clearWaiting(); geminiQuotaUntil = 0L; quietUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        return jarvis to m
    }

    private fun captures(g: FakeGraph) = g.calls.filter { it.third && it.first.startsWith("MERGE (c:Capture") }.map { it.second }
    private fun JsonObject.s(k: String) = (this[k] as JsonPrimitive).content

    @Test fun aRequestsCaptionAndReplyLandInItsOwnThread() = runBlocking<Unit> {
        val p = FakePlatform()
        val (j, m) = memory(p, chat = FakeChat(say("Two things today.")))
        val a = j.chats.typedThread(); j.chats.add(a, Message.USER, "what is on today")
        p.now += 2 * 3_600_000L
        val b = j.chats.typedThread(); j.chats.add(b, Message.USER, "another matter")
        m.ask("what is on today", Source.TEXT, threadId = a)
        assertEquals(listOf("what is on today", "Two things today."), j.chats.linesOf(a).filter { it.role == Message.USER || it.role == Message.JARVIS }.map { it.text })
        assertTrue(j.chats.linesOf(a).any { it.isRoute })
        assertEquals(listOf("another matter"), j.chats.linesOf(b).map { it.text })
        assertTrue(j.chats.linesOf(ThreadIds.ACTIVITY).none { it.isRoute })
        assertNull(j.chats.runThread)
    }

    @Test fun aVoiceRequestRunsInItsTalksThread() = runBlocking<Unit> {
        val p = FakePlatform()
        val (j, m) = memory(p, chat = FakeChat(say("Done.")))
        val talk = Talk(p.now)
        j.chats.writerFor(talk).addUser("mark the report done")
        m.ask("mark the report done", Source.VOICE, Memory.VoiceAsk(talk, "mark the report done"))
        assertTrue(j.chats.linesOf(talk.id).any { it.isRoute })
        assertTrue(j.chats.typedThread() == talk.id || j.chats.threads.value.size == 1)
    }

    @Test fun aTypedThreadIsOneCaptureWrittenOnceTheChatIsQuiet() = runBlocking<Unit> {
        val p = FakePlatform()
        val graph = FakeGraph(::fine)
        val (j, m) = memory(p, chat = FakeChat(say("Noted."), say("Also noted."), say("Third.")), graph = graph)
        val tid = j.chats.typedThread()
        for (words in listOf("I walked 5 km", "and I slept badly")) {
            j.chats.add(tid, Message.USER, words)
            m.ask(words, Source.TEXT, threadId = tid)
            p.now += min
        }
        assertTrue(captures(graph).isEmpty())
        m.captureTypedThreads()
        assertTrue(captures(graph).isEmpty())
        p.now += 5 * min
        m.captureTypedThreads()
        val c = captures(graph).single()
        assertEquals(tid, c.s("id"))
        assertEquals("chat (typed)", c.s("where"))
        assertTrue(c.s("transcript").startsWith("User: I walked 5 km\nJarvis: Noted.\nUser: and I slept badly\nJarvis: Also noted."), c.s("transcript"))
        assertEquals(tid, j.chats.thread(tid)!!.captureId)
        assertTrue(j.chats.undigested(tid).isEmpty())
        m.captureTypedThreads(force = true)
        assertEquals(1, captures(graph).size)
        j.chats.add(tid, Message.USER, "one more thing")
        m.captureTypedThreads(force = true)
        val second = captures(graph)[1]
        assertNotEquals(tid, second.s("id"))
        assertTrue(second.s("id").startsWith("$tid-"))
        assertEquals("User: one more thing", second.s("transcript"))
    }

    @Test fun historyIsOnlyTheRequestsThreadAndCappedBySize() {
        val chats = Chats(FakePlatform())
        val a = chats.typedThread(); chats.add(a, Message.USER, "in a"); chats.add(a, Message.JARVIS, "reply in a")
        val b = chats.typedThread(newChat = true); chats.add(b, Message.USER, "in b")
        assertEquals(listOf("in a", "reply in a"), chats.history(a, 8, 1_000).map { it.text })
        assertEquals(listOf("in b"), chats.history(b, 8, 1_000).map { it.text })
        assertTrue(chats.history("nope", 8, 1_000).isEmpty())
        val c = chats.typedThread(newChat = true)
        repeat(10) { chats.add(c, Message.USER, "x".repeat(100) + it) }
        val h = chats.history(c, 8, 350)
        assertEquals(3, h.size)
        assertTrue(h.last().text.endsWith("9"))
        chats.add(c, Message.JARVIS, "y".repeat(5_000))
        assertEquals(200, chats.history(c, 8, 200).single().text.length)
    }

    @Test fun aRequestIsGivenOnlyItsOwnThreadAsHistory() = runBlocking<Unit> {
        val p = FakePlatform()
        val chat = FakeChat(say("ok"))
        val (j, m) = memory(p, chat = chat)
        val other = j.chats.typedThread(); j.chats.add(other, Message.USER, "secret from another chat")
        val mine = j.chats.typedThread(newChat = true)
        j.chats.add(mine, Message.USER, "earlier question"); j.chats.add(mine, Message.JARVIS, "earlier answer"); j.chats.add(mine, Message.USER, "now")
        m.ask("now", Source.TEXT, threadId = mine)
        val seen = chat.seen.single().joinToString("\n") { it.toString() }
        assertTrue("earlier question" in seen && "earlier answer" in seen)
        assertFalse("secret from another chat" in seen)
    }

    @Test fun searchFindsAnOldThreadsLineAndNamesItsThread() = runBlocking<Unit> {
        val p = FakePlatform()
        val (j, m) = memory(p, chat = FakeChat())
        val old = j.chats.typedThread(); j.chats.add(old, Message.USER, "remember the zebra crossing petition")
        p.now += 20L * 86_400_000L
        val fresh = j.chats.typedThread(); j.chats.add(fresh, Message.USER, "something else entirely")
        val hit = m.searchHere("zebra petition").single { it.doc.kind == "chat" }
        assertEquals(old, j.chats.threadOfHit(hit.doc.id))
        val again = Jarvis.fresh(p)
        val m2 = Memory(again, FakeGraph(::fine), FakeChat())
        assertEquals(old, again.chats.threadOfHit(m2.searchHere("zebra").single { it.doc.kind == "chat" }.doc.id))
        j.chats.add(fresh, Message.USER, "zebra again")
        assertEquals(2, m.searchHere("zebra").count { it.doc.kind == "chat" })
    }
}
