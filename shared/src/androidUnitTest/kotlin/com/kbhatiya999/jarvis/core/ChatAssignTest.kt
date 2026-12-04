package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** 22/3.1 to 22/3.5: which thread a line goes to. */
class ChatAssignTest {
    private val min = 60_000L

    @Test fun aVoiceTalkIsOneThreadAcrossAReconnect() {
        val p = FakePlatform()
        val j = Jarvis.fresh(p)
        val talk = Talk(p.now)
        j.chats.openVoice(talk)
        j.chats.writerFor(talk).apply { addUser("one"); jarvisDelta("Hi."); closeTurn() }
        // the server cut the connection and the session resumed: the same talk, the same thread (a second writer is a second turn writer, not a second thread)
        j.chats.writerFor(talk).apply { addUser("two"); closeTurn() }
        val voice = j.chats.ofKind(ThreadKind.VOICE)
        assertEquals(listOf(talk.id), voice.map { it.id })
        assertEquals(listOf("one", "Hi.", "two"), j.chats.linesOf(talk.id).map { it.text })
    }

    @Test fun twoTalksAreTwoThreads() {
        val p = FakePlatform()
        val chats = Chats(p)
        val a = Talk(p.now); chats.writerFor(a).addUser("first"); chats.voiceClosed(a)
        p.now += 5 * min
        val b = Talk(p.now); chats.writerFor(b).addUser("second")
        assertNotEquals(a.id, b.id)
        assertEquals(2, chats.ofKind(ThreadKind.VOICE).size)
    }

    @Test fun typedLinesWithin30MinutesShareAThreadAndALaterOneStartsAnother() {
        val p = FakePlatform()
        val chats = Chats(p)
        val a = chats.typedThread(); chats.add(a, Message.USER, "one")
        p.now += 29 * min
        assertEquals(a, chats.typedThread()); chats.add(a, Message.USER, "two")
        p.now += 29 * min
        assertEquals(a, chats.typedThread(), "the 30 minutes run from the last line")
        chats.add(a, Message.JARVIS, "three")
        p.now += 31 * min
        val b = chats.typedThread()
        assertNotEquals(a, b)
        chats.add(b, Message.USER, "four")
        assertEquals(listOf("one", "two", "three"), chats.linesOf(a).map { it.text })
    }

    @Test fun newChatStartsAThreadEvenWithinTheHalfHour() {
        val p = FakePlatform()
        val chats = Chats(p)
        val a = chats.typedThread(); chats.add(a, Message.USER, "one")
        val b = chats.typedThread(newChat = true)
        assertNotEquals(a, b)
        assertEquals(b, chats.typedThread(), "and the typed lines go on in it")
        chats.add(b, Message.USER, "fresh start")
        assertEquals(listOf("one"), chats.linesOf(a).map { it.text })
        assertEquals(b, chats.peekTyped())
    }

    @Test fun typingDuringAnOpenTalkGoesToThatTalksThread() {
        val p = FakePlatform()
        val chats = Chats(p)
        val typed = chats.typedThread(); chats.add(typed, Message.USER, "before")
        val talk = Talk(p.now)
        chats.openVoice(talk)
        assertEquals(talk.id, chats.typedThread())
        chats.add(chats.typedThread(), Message.USER, "typed while talking")
        assertEquals(listOf("typed while talking"), chats.linesOf(talk.id).map { it.text })
        chats.voiceClosed(talk)
        p.now += min
        assertEquals(typed, chats.typedThread(), "the talk is over: typing goes back to the typed thread")
    }

    @Test fun aFriendsMessageNeverEntersAJarvisThread() {
        val p = FakePlatform()
        val j = Jarvis.fresh(p)
        val typed = j.chats.typedThread(); j.chats.add(typed, Message.USER, "what is on today")
        j.inbox.receive("Priya", "running late")
        j.inbox.receive("Gemini", "I filed it", fromBridge = true)
        assertEquals(listOf("what is on today"), j.chats.linesOf(typed).map { it.text })
        assertEquals(listOf("From Priya's Jarvis: running late"), j.chats.linesOf("contact:priya").map { it.text })
        assertEquals(listOf("From the Gemini app: I filed it"), j.chats.linesOf(ThreadIds.GEMINI).map { it.text })
        assertTrue(j.chats.thread("contact:priya")!!.unread)
        // and what the voice is told of earlier chats does not hold them
        assertFalse("running late" in j.systemPrompt() || "I filed it" in j.systemPrompt())
    }

    @Test fun aLateToolResultLandsInItsTalksThreadNotTheCurrentOne() {
        val p = FakePlatform()
        val chats = Chats(p)
        val talk = Talk(p.now)
        chats.writerFor(talk).addUser("remind me to call")
        chats.voiceClosed(talk)
        p.now += 5 * min
        val typed = chats.typedThread(); chats.add(typed, Message.USER, "something else")
        chats.add(talk.id, Message.JARVIS, "Done: the reminder is set.") // what ActiveModeService.lateToolResult does
        assertEquals(listOf("remind me to call", "Done: the reminder is set."), chats.linesOf(talk.id).map { it.text })
        assertEquals(listOf("something else"), chats.linesOf(typed).map { it.text })
    }

    @Test fun noticesGoToActivityUnlessARequestIsRunning() {
        val chats = Chats(FakePlatform())
        val tid = chats.typedThread(); chats.add(tid, Message.USER, "plan my week")
        chats.note(Message.DECISION, "Stayed quiet: nothing due")
        chats.runThread = tid
        chats.note(Message.ROUTE, "ran here on Gemini")
        chats.runThread = null
        assertEquals(listOf("Stayed quiet: nothing due"), chats.linesOf(ThreadIds.ACTIVITY).map { it.text })
        assertEquals(listOf("plan my week", "ran here on Gemini"), chats.linesOf(tid).map { it.text })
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

    @Test fun aTalkOpenedByTheSessionOwnsItsThread() {
        val j = Jarvis.fresh(WithAudio(FakePlatform()))
        val s = j.createSession("prompt", Quiet())
        assertEquals(s.talk.id, j.chats.voiceThread())
        assertEquals(s.talk.id, j.chats.typedThread())
        s.talk.where = "lock screen, wake word"
        j.chats.writerFor(s.talk).addUser("hello")
        assertEquals("lock screen, wake word", j.chats.thread(s.talk.id)!!.origin, "the origin is where the talk began")
    }
}
