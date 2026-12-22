package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Core thread assignment, isolation, and voice-context tail/title rules. */
class ChatAssignTest {
    private val min = 60_000L
    private val hour = 3_600_000L

    @Test fun voiceTalkIsOneThreadAcrossReconnectAndTwoTalksAreTwo() {
        val p = FakePlatform()
        val j = Jarvis.fresh(p)
        val a = Talk(p.now)
        j.chats.openVoice(a)
        j.chats.writerFor(a).apply { addUser("one"); jarvisDelta("Hi."); closeTurn() }
        j.chats.writerFor(a).apply { addUser("two"); closeTurn() }
        assertEquals(listOf(a.id), j.chats.ofKind(ThreadKind.VOICE).map { it.id })
        assertEquals(listOf("one", "Hi.", "two"), j.chats.linesOf(a.id).map { it.text })
        j.chats.voiceClosed(a)

        p.now += 5 * min
        val b = Talk(p.now)
        j.chats.writerFor(b).addUser("second")
        assertNotEquals(a.id, b.id)
        assertEquals(2, j.chats.ofKind(ThreadKind.VOICE).size)
    }

    @Test fun typedThreadTimeoutNewChatAndTypingDuringTalk() {
        val p = FakePlatform()
        val chats = Chats(p)
        val a = chats.typedThread(); chats.add(a, Message.USER, "one")
        p.now += 29 * min
        assertEquals(a, chats.typedThread()); chats.add(a, Message.USER, "two")
        p.now += 31 * min
        val b = chats.typedThread()
        assertNotEquals(a, b)
        val c = chats.typedThread(newChat = true)
        assertNotEquals(b, c)
        assertEquals(c, chats.typedThread())

        val talk = Talk(p.now)
        chats.openVoice(talk)
        assertEquals(talk.id, chats.typedThread())
        chats.voiceClosed(talk)
        p.now += min
        assertEquals(c, chats.typedThread())
    }

    @Test fun friendsAndGeminiNeverEnterJarvisThreadOrPrompt() {
        val p = FakePlatform()
        val j = Jarvis.fresh(p)
        val typed = j.chats.typedThread(); j.chats.add(typed, Message.USER, "what is on today")
        j.inbox.receive("Priya", "running late")
        j.inbox.receive("Gemini", "I filed it", fromBridge = true)
        assertEquals(listOf("what is on today"), j.chats.linesOf(typed).map { it.text })
        assertEquals(listOf("From Priya's Jarvis: running late"), j.chats.linesOf("contact:priya").map { it.text })
        assertEquals(listOf("From the Gemini app: I filed it"), j.chats.linesOf(ThreadIds.GEMINI).map { it.text })
        assertTrue(j.chats.thread("contact:priya")!!.unread)
        assertFalse("running late" in j.systemPrompt() || "I filed it" in j.systemPrompt())
    }

    @Test fun lateToolResultAndActivityRouting() {
        val p = FakePlatform()
        val chats = Chats(p)
        val talk = Talk(p.now)
        chats.writerFor(talk).addUser("remind me to call")
        chats.voiceClosed(talk)
        p.now += 5 * min
        val typed = chats.typedThread(); chats.add(typed, Message.USER, "something else")
        chats.add(talk.id, Message.JARVIS, "Done: the reminder is set.")
        assertEquals(listOf("remind me to call", "Done: the reminder is set."), chats.linesOf(talk.id).map { it.text })
        assertEquals(listOf("something else"), chats.linesOf(typed).map { it.text })

        chats.note(Message.DECISION, "Stayed quiet")
        chats.runThread = typed
        chats.note(Message.ROUTE, "ran on Gemini")
        chats.runThread = null
        assertEquals(listOf("Stayed quiet"), chats.linesOf(ThreadIds.ACTIVITY).map { it.text })
        assertEquals(listOf("something else", "ran on Gemini"), chats.linesOf(typed).map { it.text })
    }

    @Test fun voiceContextReturnsTailOrRecentTitlesWithCapsAndIsolation() {
        val p = FakePlatform()
        val chats = Chats(p)
        assertEquals("", chats.voiceContext())
        chats.add(chats.contactThread("Priya"), Message.RECEIVED, "From Priya's Jarvis: secret relay")
        chats.add(chats.geminiThread(), Message.RECEIVED, "From the Gemini app: secret report")
        chats.note(Message.DECISION, "secret decision")
        assertEquals("", chats.voiceContext())

        val a = chats.typedThread()
        chats.add(a, Message.USER, "what is on today")
        chats.add(a, Message.ROUTE, "ran here")
        p.now += 20 * min
        assertEquals("User: what is on today", chats.voiceContext())

        repeat(60) { chats.add(a, Message.USER, "line $it " + "x".repeat(100)) }
        val tail = chats.voiceContext()
        assertTrue(tail.length <= Chats.MAX_TAIL && tail.endsWith("line 59 " + "x".repeat(100)))

        val p2 = FakePlatform()
        val c2 = Chats(p2)
        for (title in listOf("old", "plan the week", "call the plumber", "gym at seven", "buy milk")) {
            val t = c2.typedThread()
            c2.add(t, Message.USER, title)
            c2.add(t, Message.JARVIS, "secret answer for $title")
            p2.now += if (title == "old") 25 * hour else 2 * hour
        }
        val titles = c2.voiceContext()
        assertEquals("Earlier chats today, titles only:\n- call the plumber\n- gym at seven\n- buy milk", titles)
        assertFalse("secret answer" in titles)
    }

    private class Audio : AudioIO {
        override fun startCapture(onChunk: (ByteArray) -> Unit) {}
        override fun stopCapture() {}
        override fun play(pcm: ByteArray) {}
        override fun flush() {}
        override fun remainingMs() = 0L
        override fun shutdown() {}
    }

    private class WithAudio(private val inner: FakePlatform) : Platform by inner {
        override fun createAudio(speakOnly: Boolean): AudioIO = Audio()
    }

    private class Quiet : LiveSession.Listener {
        override fun onReady() {}
        override fun onUserText(delta: String) {}
        override fun onJarvisText(delta: String) {}
        override fun onTurnComplete() {}
        override fun onInterrupted() {}
        override fun onClosed(reason: String?) {}
        override fun onEndRequested() {}
    }

    @Test fun sessionOwnsItsThread() {
        val j = Jarvis.fresh(WithAudio(FakePlatform()))
        val s = j.createSession("prompt", Quiet())
        assertEquals(s.talk.id, j.chats.voiceThread())
        assertEquals(s.talk.id, j.chats.typedThread())
        s.talk.where = "lock screen"
        j.chats.writerFor(s.talk).addUser("hello")
        assertEquals("lock screen", j.chats.thread(s.talk.id)!!.origin)
    }
}
