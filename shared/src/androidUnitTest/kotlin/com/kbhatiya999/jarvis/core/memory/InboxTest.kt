package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AudioIO
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.LiveSession
import com.kbhatiya999.jarvis.core.Talk
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 16/3.1: a talk becomes one `:Capture` in the inbox, written once by the phone and linked to nothing. */
class InboxTest {
    private fun talk(vararg turns: Pair<String, String>) = Talk(1_000).also { t ->
        turns.forEachIndexed { i, (u, j) -> t.endTurn(2_000L + i, u, j) }
    }

    @Test fun theCaptureKeepsTheTranscriptAndTheTalksFactsAndWithholdsASecret() {
        val t = talk("move the dentist to Friday" to "Done.", "my password is hunter2" to "")
        t.where = "lock screen, wake word"
        t.notes = " Dentist to Friday. "
        val c = assertNotNull(Inbox.of(t, 9_000, id = "c1", audio = "talks/c1.m4a"))
        assertEquals("User: move the dentist to Friday\nJarvis: Done.\nUser: ${MemoryConvert.REDACTED}", c.transcript)
        assertEquals(Inbox.Capture("c1", 1_000, 9_000, c.transcript, "lock screen, wake word", "Dentist to Friday.", "[]", "talks/c1.m4a", 0, 0), c)
    }

    @Test fun theWriteOnlyAddsACaptureLinkedToNothingAndIsSafeToRetry() {
        val s = Inbox.STATEMENT
        assertTrue(s.startsWith("MERGE (c:Capture {id: \$id}) ON CREATE SET"), "a retried write from the queue changes nothing that is there")
        assertFalse(" ON MATCH " in s || "-[" in s || "DELETE" in s.uppercase() || "REMOVE" in s.uppercase(), s)
        assertEquals(1, Regex("""\(\w*:\w+""").findAll(s).count(), "one node, one label")
        assertTrue("c.status = \$status" in s && "c.by = 'phone'" in s)
        val w = Inbox.write(Inbox.Capture("c2", 1, 2, "User: hi", "chat screen", null, "[]", null, 1, 2))
        assertEquals(Inbox.KIND, w.kind)
        assertEquals("c2", w.id)
        assertEquals(JsonPrimitive(Inbox.NEW), w.params["status"])
        assertEquals(JsonNull, w.params["notes"])
        assertEquals(JsonPrimitive(2), w.params["cutIns"])
        val named = Regex("""\$(\w+)""").findAll(s).map { it.groupValues[1] }.toSet()
        assertEquals(named, w.params.keys, "every parameter the statement names is passed, and no other")
        val reviewWrite = Inbox.write(Inbox.Capture("c3", 1, 2, "User: hi", "phone", null, "[]", null, 0, 0), status = Inbox.REVIEW)
        assertEquals(JsonPrimitive(Inbox.REVIEW), reviewWrite.params["status"])
        val transition = Inbox.setStatusWrite("c3", Inbox.FILED, 5_000L)
        assertEquals(Inbox.STATUS_KIND, transition.kind)
        assertEquals(JsonPrimitive(Inbox.FILED), transition.params["status"])
        val statusNamed = Regex("""\$(\w+)""").findAll(Inbox.SET_STATUS_STATEMENT).map { it.groupValues[1] }.toSet()
        assertEquals(statusNamed, transition.params.keys)
    }

    private class Audio : AudioIO {
        override fun startCapture(onChunk: (ByteArray) -> Unit) {}
        override fun stopCapture() {}
        override fun play(pcm: ByteArray) {}
        override fun flush() {}
        override fun remainingMs() = 0L
        override fun shutdown() {}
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

    @Test fun aSessionHandsItsTalkOverOnceWhenItEndsWithTheCutTurnInIt() {
        val jarvis = Jarvis.setUp(FakePlatform())
        val ended = mutableListOf<Talk>()
        val s = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = Audio()).also { it.onTalkEnded = { t -> ended.add(t) } }
        s.handle("""{"serverContent":{"inputTranscription":{"text":"remind me about the trip"}}}""")
        s.close()
        s.close()
        assertEquals(1, ended.size)
        assertEquals("User: remind me about the trip", ended[0].transcript())
    }
}
