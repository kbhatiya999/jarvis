package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.ThreadIds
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
import dev.freellm.ChatMessage
import dev.freellm.Provider

/** 22/3.3, 22/3.6, 22/4.1, 22/4.3, 22/4.4, 22/4.5: what Memory does with threads. Each test has its own Jarvis (`Jarvis.fresh`), so no other test's chats are in it. */
class ChatMemoryTest {
    private val min = 60_000L
    private fun fine(s: String, p: JsonObject, w: Boolean) = if (w) qr(listOf("id"), listOf("row-1")) else if ("Person {id:'me'}" in s) profileRow() else qr(emptyList())

    private fun memory(platform: FakePlatform, wall: Boolean, chat: FakeChat, graph: FakeGraph = FakeGraph(::fine)): Pair<Jarvis, Memory> {
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, graph, chat)
        m.settings.inboxWall = wall
        m.scope = CoroutineScope(Dispatchers.Unconfined)
        m.handOffHost = FakeHost()
        m.settings.apply {
            connectionMode = ConnectionMode.PASSWORD; neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true
            powerful = false; skillAdded = false; offloadFirst = wall && false
            setKey(Provider.GROQ, ""); setKey(Provider.OPENROUTER, "")
            resetChosen(TaskClass.LIGHT); resetChosen(TaskClass.HEAVY)
            setDeferred(emptyList()); clearPendingHandOffs(); clearWaiting(); geminiQuotaUntil = 0L; quietUntil = 0L
        }
        jarvis.saveApiKey("gemini-test-key")
        return jarvis to m
    }

    private fun captures(g: FakeGraph) = g.calls.filter { it.third && it.first.startsWith("MERGE (c:Capture") }.map { it.second }
    private fun JsonObject.s(k: String) = (this[k] as JsonPrimitive).content

    // ---- 3.3

    @Test fun aRequestsCaptionAndReplyLandInItsOwnThread() = runBlocking<Unit> {
        val p = FakePlatform()
        val (j, m) = memory(p, wall = false, chat = FakeChat(say("Two things today.")))
        val a = j.chats.typedThread(); j.chats.add(a, Message.USER, "what is on today")
        p.now += 2 * 3_600_000L
        val b = j.chats.typedThread(); j.chats.add(b, Message.USER, "another matter")
        m.ask("what is on today", Source.TEXT, threadId = a)
        assertEquals(listOf("what is on today", "Two things today."), j.chats.linesOf(a).filter { it.role == Message.USER || it.role == Message.JARVIS }.map { it.text })
        assertTrue(j.chats.linesOf(a).any { it.isRoute }, "the caption is under its reply")
        assertEquals(listOf("another matter"), j.chats.linesOf(b).map { it.text })
        assertTrue(j.chats.linesOf(ThreadIds.ACTIVITY).none { it.isRoute }, "not in ACTIVITY")
        assertNull(j.chats.runThread, "and the thread is let go when the request ends")
    }

    @Test fun aVoiceRequestRunsInItsTalksThread() = runBlocking<Unit> {
        val p = FakePlatform()
        val (j, m) = memory(p, wall = false, chat = FakeChat(say("Done.")))
        val talk = Talk(p.now)
        j.chats.writerFor(talk).addUser("mark the report done")
        m.ask("mark the report done", Source.VOICE, Memory.VoiceAsk(talk, "mark the report done"))
        assertTrue(j.chats.linesOf(talk.id).any { it.isRoute }, "its caption is in the talk's thread")
        assertTrue(j.chats.typedThread() == talk.id || j.chats.ofKindCount() == 1)
    }

    private fun Chats.ofKindCount() = threads.value.size

    // ---- 3.6

    @Test fun aTypedThreadIsOneCaptureWrittenOnceTheChatIsQuiet() = runBlocking<Unit> {
        val p = FakePlatform()
        val graph = FakeGraph(::fine)
        val (j, m) = memory(p, wall = true, chat = FakeChat(say("Noted."), say("Also noted."), say("Third.")), graph = graph)
        val tid = j.chats.typedThread()
        for (words in listOf("I walked 5 km", "and I slept badly")) {
            j.chats.add(tid, Message.USER, words)
            m.ask(words, Source.TEXT, threadId = tid)
            p.now += min
        }
        assertTrue(captures(graph).isEmpty(), "nothing is captured while the chat goes on")
        m.captureTypedThreads()
        assertTrue(captures(graph).isEmpty(), "and not before 5 minutes of quiet")
        p.now += 5 * min
        m.captureTypedThreads()
        val c = captures(graph).single()
        assertEquals(tid, c.s("id"), "the Capture is the thread's")
        assertEquals("chat (typed)", c.s("where"))
        assertTrue(c.s("transcript").startsWith("User: I walked 5 km\nJarvis: Noted.\nUser: and I slept badly\nJarvis: Also noted."), c.s("transcript"))
        assertEquals(tid, j.chats.thread(tid)!!.captureId)
        assertTrue(j.chats.undigested(tid).isEmpty(), "its lines are marked had")
        m.captureTypedThreads(force = true)
        assertEquals(1, captures(graph).size, "never twice")
        // a line added to the same chat later goes in a second Capture
        j.chats.add(tid, Message.USER, "one more thing")
        m.captureTypedThreads(force = true)
        val second = captures(graph)[1]
        assertNotEquals(tid, second.s("id"))
        assertTrue(second.s("id").startsWith("$tid-"))
        assertEquals("User: one more thing", second.s("transcript"))
    }

    @Test fun aVoiceCaptureHasTheTalksIdAndMarksItsThread() = runBlocking<Unit> {
        val p = FakePlatform()
        val graph = FakeGraph(::fine)
        val (j, m) = memory(p, wall = false, chat = FakeChat(), graph = graph)
        val talk = Talk(p.now).apply { endTurn(p.now, "hello there", "Hi.") }
        assertEquals(talk.id, Inbox.of(talk, p.now)!!.id)
        talk.captureId = "named-earlier"
        assertEquals("named-earlier", Inbox.of(talk, p.now)!!.id, "an id the phone named before is kept")
        talk.captureId = null
        j.chats.writerFor(talk).addUser("hello there")
        assertTrue(m.captureTalk(talk))
        assertEquals(talk.id, captures(graph).single().s("id"))
    }

    // ---- 4.1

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
        assertEquals(3, h.size, "the newest lines that fit in 350 characters")
        assertTrue(h.last().text.endsWith("9"))
        chats.add(c, Message.JARVIS, "y".repeat(5_000))
        assertEquals(200, chats.history(c, 8, 200).single().text.length, "a newest line too long is cut from its start")
    }

    @Test fun aRequestIsGivenOnlyItsOwnThreadAsHistory() = runBlocking<Unit> {
        val p = FakePlatform()
        val chat = FakeChat(say("ok"))
        val (j, m) = memory(p, wall = false, chat = chat)
        val other = j.chats.typedThread(); j.chats.add(other, Message.USER, "secret from another chat")
        val mine = j.chats.typedThread(newChat = true)
        j.chats.add(mine, Message.USER, "earlier question"); j.chats.add(mine, Message.JARVIS, "earlier answer"); j.chats.add(mine, Message.USER, "now")
        m.ask("now", Source.TEXT, threadId = mine)
        val seen = chat.seen.single().joinToString("\n") { it.toString() }
        assertTrue("earlier question" in seen && "earlier answer" in seen)
        assertFalse("secret from another chat" in seen)
    }

    // ---- 4.4

    @Test fun eachThreadIsItsOwnTalkRecordFromItsOwnLines() = runBlocking<Unit> {
        val p = FakePlatform()
        val graph = FakeGraph(::fine)
        val (j, m) = memory(p, wall = false, chat = FakeChat(), graph = graph)
        val a = j.chats.typedThread(); j.chats.add(a, Message.USER, "plan the week"); j.chats.add(a, Message.JARVIS, "Sure.")
        val talk = Talk(p.now); j.chats.writerFor(talk).apply { addUser("call the plumber"); closeTurn() }
        p.now += 10 * min
        fun records() = graph.calls.count { it.third && "Talk" in it.first }
        m.recordTalks()
        assertEquals(1, records(), "the typed thread is a record; the voice talk that is open waits")
        assertEquals(j.chats.thread(a)!!.lastAt, j.chats.thread(a)!!.recordedUntil)
        assertEquals(0L, j.chats.thread(talk.id)!!.recordedUntil)
        j.chats.voiceClosed(talk)
        m.recordTalks()
        assertEquals(2, records(), "one record per thread")
        m.recordTalks(force = true)
        assertEquals(2, records(), "never twice")
        j.chats.add(a, Message.USER, "and Friday")
        p.now += 10 * min
        m.recordTalks()
        assertEquals(3, records(), "only the lines after the last record are a new one")
    }

    @Test fun aDigestReadsEachThreadAndMarksThemSeparately() = runBlocking<Unit> {
        val p = FakePlatform()
        val chat = FakeChat(say("Saved."))
        val (j, m) = memory(p, wall = false, chat = chat)
        val a = j.chats.typedThread(); j.chats.add(a, Message.USER, "my knee hurts")
        val b = j.chats.typedThread(newChat = true); j.chats.add(b, Message.USER, "I started running")
        assertTrue(m.digest())
        val request = (chat.seen.single().last() as ChatMessage.User).text
        assertTrue("User: my knee hurts" in request && "User: I started running" in request)
        assertTrue(j.chats.undigestedThreads().isEmpty())
        assertTrue(j.chats.linesOf(a).single().digested && j.chats.linesOf(b).single().digested)
    }

    // ---- 4.5

    @Test fun searchFindsAnOldThreadsLineAndNamesItsThread() = runBlocking<Unit> {
        val p = FakePlatform()
        val (j, m) = memory(p, wall = false, chat = FakeChat())
        val old = j.chats.typedThread(); j.chats.add(old, Message.USER, "remember the zebra crossing petition")
        p.now += 20L * 86_400_000L
        val fresh = j.chats.typedThread(); j.chats.add(fresh, Message.USER, "something else entirely")
        val hit = m.searchHere("zebra petition").single { it.doc.kind == "chat" }
        assertEquals(old, j.chats.threadOfHit(hit.doc.id))
        val again = Jarvis.fresh(p) // a restart: the files are the only memory
        val m2 = Memory(again, FakeGraph(::fine), FakeChat())
        assertEquals(old, again.chats.threadOfHit(m2.searchHere("zebra").single { it.doc.kind == "chat" }.doc.id))
        j.chats.add(fresh, Message.USER, "zebra again")
        assertEquals(2, m.searchHere("zebra").count { it.doc.kind == "chat" }, "a new line is found at once")
    }

    // ---- 4.3

    @Test fun theWordsOfAVoiceRequestComeFromItsTalkNotFromAnotherChat() = runBlocking<Unit> {
        val p = FakePlatform()
        val graph = FakeGraph(::fine)
        val (j, m) = memory(p, wall = false, chat = FakeChat(say("Done.")), graph = graph)
        val typed = j.chats.typedThread(); j.chats.add(typed, Message.USER, "words typed in another chat")
        val talk = Talk(p.now); j.chats.writerFor(talk).addUser("um push the gym thing to seven")
        m.ask("Move the gym session to 7 pm", Source.VOICE, Memory.VoiceAsk(talk, "um push the gym thing to seven"))
        val said = graph.calls.filter { it.third }.joinToString { it.second.toString() }
        assertTrue("um push the gym thing to seven" in said, said)
        assertFalse("words typed in another chat" in said)
    }
}
