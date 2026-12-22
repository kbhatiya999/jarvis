package com.kbhatiya999.jarvis.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core LiveSession resilience: resumption, transcript/recap across reconnects, silence placeholder guard, and cut-in tracking. */
class SessionResumeTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform

    private class Audio : AudioIO {
        override fun startCapture(onChunk: (ByteArray) -> Unit) {}
        override fun stopCapture() {}
        override fun play(pcm: ByteArray) {}
        override fun flush() {}
        override fun remainingMs() = 0L
        override fun shutdown() {}
    }

    private class CountingListener : LiveSession.Listener {
        var ready = 0
        var closed = 0
        override fun onReady() { ready++ }
        override fun onUserText(delta: String) {}
        override fun onJarvisText(delta: String) {}
        override fun onTurnComplete() {}
        override fun onInterrupted() {}
        override fun onClosed(reason: String?) { closed++ }
        override fun onEndRequested() {}
    }

    private fun session(l: LiveSession.Listener = CountingListener()) = LiveSession(jarvis, "key", "prompt", l, audioOverride = Audio())
    private fun resumption(s: LiveSession) = (s.setupMessage()["setup"] as JsonObject)["sessionResumption"].toString()
    private fun LiveSession.user(t: String) = handle("""{"serverContent":{"inputTranscription":{"text":"$t"}}}""")
    private fun LiveSession.jarvisSays(t: String) = handle("""{"serverContent":{"outputTranscription":{"text":"$t"}}}""")
    private fun LiveSession.turnEnds() = handle("""{"serverContent":{"turnComplete":true}}""")

    private fun sent(s: LiveSession): List<JsonObject> {
        val f = LiveSession::class.java.getDeclaredField("pending").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val pending = f.get(s) as MutableList<String>
        @Suppress("UNCHECKED_CAST") val queue = LiveSession::class.java.getDeclaredField("queue").apply { isAccessible = true }.get(s) as kotlinx.coroutines.channels.Channel<String>
        val out = mutableListOf<String>()
        out += pending
        while (true) out += queue.tryReceive().getOrNull() ?: break
        return out.mapNotNull { parseJson(it) as? JsonObject }
    }

    private fun contexts(msgs: List<JsonObject>) = msgs.mapNotNull { it["clientContent"]?.jsonObject }
        .filter { it["turnComplete"]?.jsonPrimitive?.content == "false" }
        .map { it["turns"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content }

    @Test fun resumptionHandleAndShouldResumeTable() {
        val s = session()
        assertEquals("{}", resumption(s))
        s.handle("""{"sessionResumptionUpdate":{"newHandle":"h1","resumable":true}}""")
        s.handle("""{"sessionResumptionUpdate":{"newHandle":"h2","resumable":false}}""")
        assertEquals("""{"handle":"h1"}""", resumption(s))

        fun drop(code: Int?, message: String = "", failed: String? = null) = LiveSession.Drop(code, message, failed)
        assertTrue(LiveSession.shouldResume("h", drop(1000), goAway = true, attempts = 0))
        assertTrue(LiveSession.shouldResume("h", drop(null, failed = "socket reset"), goAway = false, attempts = 0))
        assertTrue(LiveSession.shouldResume("h", drop(1011, "internal error"), goAway = false, attempts = 1))
        assertFalse(LiveSession.shouldResume(null, drop(1011, "internal error"), goAway = true, attempts = 0))
        assertFalse(LiveSession.shouldResume("h", drop(1000), goAway = false, attempts = 0))
        assertFalse(LiveSession.shouldResume("h", drop(1011, "Resource has been exhausted"), goAway = true, attempts = 0))
        assertFalse(LiveSession.shouldResume("h", drop(1008, "API key not valid"), goAway = false, attempts = 0))
        assertFalse(LiveSession.shouldResume("h", drop(null, failed = "x"), goAway = true, attempts = LiveSession.MAX_RESUME_ATTEMPTS))
    }

    @Test fun resumedSessionKeepsTurnAcrossReconnectWithoutClosing() {
        val l = CountingListener()
        val kept = mutableListOf<String>()
        val resumed = mutableListOf<Int>()
        val s = session(l).also {
            it.onSpeechKept = { w -> kept.add(w) }
            it.onResumed = { n -> resumed.add(n) }
        }
        s.handle("""{"setupComplete":{}}""")
        s.user("move the dentist ")
        s.handle("""{"goAway":{"timeLeft":"5s"}}""")
        s.prepareResume()
        s.handle("""{"setupComplete":{}}""")
        s.user("to Friday")
        assertEquals(1, l.ready)
        assertEquals(0, l.closed)
        assertEquals(listOf(1), resumed)
        s.close()
        assertEquals(listOf("move the dentist to Friday"), kept)
    }

    @Test fun transcriptAcrossReconnectAndRecapWaitsForTurnEnd() {
        val talk = Talk(0)
        assertNull(talk.recap())
        talk.notes = "x".repeat(Talk.MAX_RECAP_CHARS + 50)
        assertEquals(Talk.RECAP_HEADER.length + Talk.MAX_RECAP_CHARS, talk.recap()!!.length)

        val s = session()
        s.handle("""{"setupComplete":{}}""")
        sent(s)
        s.jarvisSays("Yes, Sir?")
        s.turnEnds()
        s.talk.notes = "Dentist to Friday."
        s.user("and also ")
        s.prepareResume()
        s.handle("""{"setupComplete":{}}""")
        assertTrue(contexts(sent(s)).isEmpty(), "recap waits while user is mid-turn")
        s.user("the gym")
        s.jarvisSays("<no speech>")
        s.turnEnds()
        assertEquals(1, contexts(sent(s)).size)
        assertEquals("Jarvis: Yes, Sir?\nUser: and also the gym", s.talk.transcript())
        s.turnEnds()
        assertTrue(contexts(sent(s)).isEmpty(), "sent once only")
        s.sendContext("note")
        assertEquals(JsonPrimitive(false), sent(s).single()["clientContent"]!!.jsonObject["turnComplete"])
    }

    @Test fun placeholdersCaughtAndRealRepliesAllowed() {
        for (p in listOf("<no speech>{pause}", "<no speech>", "{pause}", "[silence]", "(silence)", "(no response)", " <noise> ", "No speech.", "silence")) {
            assertTrue(LiveSession.isPlaceholder(p), p)
        }
        for (r in listOf("Sir, it is time to stretch.", "Yes, Sir?", "Pause the music? Done.", "Silence is golden, Sir.")) {
            assertFalse(LiveSession.isPlaceholder(r), r)
        }
        assertTrue("call stay_silent" in Prompts.addressedRules)
    }

    @Test fun cutInRecordedOnlyShortlyAfterUserTurn() {
        val s = session()
        s.user("so I was thinking ")
        platform.now += 2100
        s.handle("""{"serverContent":{"modelTurn":{"parts":[]}}}""")
        platform.now += 800
        s.handle("""{"serverContent":{"interrupted":true}}""")
        assertEquals(listOf(Talk.CutIn(platform.now, 2100, 800)), s.talk.cutIns)

        val late = session()
        late.user("tell me about my week")
        platform.now += 2000
        late.handle("""{"serverContent":{"modelTurn":{"parts":[]}}}""")
        platform.now += LiveSession.CUT_IN_WINDOW_MS + 1
        late.handle("""{"serverContent":{"interrupted":true}}""")
        assertTrue(late.talk.cutIns.isEmpty())
    }

    @Test fun thinkingAloudPromptAndHandOffRules() {
        assertTrue(Prompts.thinkingAloud in jarvis.systemPrompt())
        assertFalse("long discussion" in jarvis.systemPrompt())
        val hand = jarvis.tools.memoryFunctions(enabled = true).toString()
        assertFalse("long discussion" in hand)
        assertTrue("A long talk by itself is not a reason" in hand)
    }
}
