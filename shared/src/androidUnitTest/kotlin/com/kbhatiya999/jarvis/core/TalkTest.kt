package com.kbhatiya999.jarvis.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 16/2.2: the talk so far is kept outside the session (the transcript of record and the mind's notes) and the notes are given back to the
 * voice after a reconnect, as context and never over the user's speech.
 */
class TalkTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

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

    private fun session() = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = Audio())
    private fun LiveSession.user(t: String) = handle("""{"serverContent":{"inputTranscription":{"text":"$t"}}}""")
    private fun LiveSession.jarvisSays(t: String) = handle("""{"serverContent":{"outputTranscription":{"text":"$t"}}}""")
    private fun LiveSession.turnEnds() = handle("""{"serverContent":{"turnComplete":true}}""")

    @Test fun theTranscriptOfRecordHoldsEveryTurnAcrossAReconnect() {
        val s = session()
        s.handle("""{"setupComplete":{}}""")
        s.jarvisSays("Yes, Sir?")
        s.turnEnds()
        s.user("move the dentist ")
        s.prepareResume()
        s.handle("""{"setupComplete":{}}""")
        s.user("to Friday")
        s.jarvisSays("Done, Friday it is.")
        s.turnEnds()
        assertEquals("Jarvis: Yes, Sir?\nUser: move the dentist to Friday\nJarvis: Done, Friday it is.", s.talk.transcript())
        assertEquals(1, s.talk.resumes)
    }

    @Test fun wordsOfACutTurnAndNotPlaceholdersAreInTheTranscript() {
        val s = session()
        s.user("one more thing")
        s.close()
        assertEquals("User: one more thing", s.talk.transcript(), "a cut turn is part of the record")
        val t = session()
        t.user("hello there")
        t.jarvisSays("<no speech>")
        t.turnEnds()
        assertEquals("User: hello there", t.talk.transcript(), "a stage direction Jarvis started to voice is not something it said")
    }

    @Test fun theRecapIsTheNotesFramedAsContextAndNothingWithoutThem() {
        val talk = Talk(0)
        assertNull(talk.recap(), "no notes: the resumed session already holds the context")
        talk.notes = "  "
        assertNull(talk.recap())
        talk.notes = "Dentist moved to Friday; gym open."
        val r = talk.recap()!!
        assertTrue(r.startsWith(Talk.RECAP_HEADER) && r.endsWith("gym open."), r)
        talk.notes = "x".repeat(Talk.MAX_RECAP_CHARS + 50)
        assertEquals(Talk.RECAP_HEADER.length + Talk.MAX_RECAP_CHARS, talk.recap()!!.length)
    }

    // The messages the session sends before a connection exists wait in its pending list; read them through the setup's next drain.
    private fun sent(s: LiveSession): List<JsonObject> {
        val f = LiveSession::class.java.getDeclaredField("pending").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val pending = f.get(s) as MutableList<String>
        val queue = LiveSession::class.java.getDeclaredField("queue").apply { isAccessible = true }.get(s) as kotlinx.coroutines.channels.Channel<String>
        val out = mutableListOf<String>()
        out += pending
        while (true) out += queue.tryReceive().getOrNull() ?: break
        return out.mapNotNull { parseJson(it) as? JsonObject }
    }

    private fun contexts(msgs: List<JsonObject>) = msgs.mapNotNull { it["clientContent"]?.jsonObject }
        .filter { it["turnComplete"]?.jsonPrimitive?.content == "false" }
        .map { it["turns"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content }

    @Test fun afterAReconnectTheNotesGoBackToTheVoiceButNotOverTheUsersSpeech() {
        val s = session()
        s.handle("""{"setupComplete":{}}""")
        sent(s)
        s.talk.notes = "Dentist to Friday."
        s.user("and also ")
        s.prepareResume()
        s.handle("""{"setupComplete":{}}""")
        assertTrue(contexts(sent(s)).isEmpty(), "the user is mid-turn: the recap waits")
        s.user("the gym")
        s.turnEnds()
        val c = contexts(sent(s))
        assertEquals(1, c.size, "sent once the turn ended")
        assertTrue(c[0].startsWith(Talk.RECAP_HEADER) && c[0].endsWith("Dentist to Friday."))
        s.turnEnds()
        assertTrue(contexts(sent(s)).isEmpty(), "sent once only")
    }

    @Test fun contextIsSentWithoutAskingForAReply() {
        val s = session()
        s.handle("""{"setupComplete":{}}""")
        sent(s)
        s.sendContext("note")
        val m = sent(s).single()["clientContent"]!!.jsonObject
        assertEquals(JsonPrimitive(false), m["turnComplete"])
    }
}
