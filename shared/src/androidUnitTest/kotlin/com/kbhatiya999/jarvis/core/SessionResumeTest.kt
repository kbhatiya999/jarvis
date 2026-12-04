package com.kbhatiya999.jarvis.core

import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import dev.freellm.Counting

/**
 * 16/2.1: a talk survives the server's reconnects. A Live connection lasts about ten minutes; the session asks for resumption handles and goes on
 * over a new connection with the newest one, without telling its listener it closed.
 */
class SessionResumeTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    private class Audio : AudioIO {
        override fun startCapture(onChunk: (ByteArray) -> Unit) {}
        override fun stopCapture() {}
        override fun play(pcm: ByteArray) {}
        override fun flush() {}
        override fun remainingMs() = 0L
        override fun shutdown() {}
    }

    private class Counting : LiveSession.Listener {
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

    private fun resumption(s: LiveSession) = (s.setupMessage()["setup"] as JsonObject)["sessionResumption"].toString()

    @Test fun theSetupAsksForResumptionAndResumesWithTheNewestResumableHandle() {
        val s = LiveSession(jarvis, "key", "prompt", Counting(), audioOverride = Audio())
        assertEquals("{}", resumption(s), "the first connection asks for handles")
        s.handle("""{"sessionResumptionUpdate":{"newHandle":"h1","resumable":true}}""")
        s.handle("""{"sessionResumptionUpdate":{"newHandle":"h2","resumable":false}}""")
        assertEquals("""{"handle":"h1"}""", resumption(s), "a handle the server marks not resumable (mid-reply) is not used")
        s.handle("""{"sessionResumptionUpdate":{"newHandle":"h3","resumable":true}}""")
        assertEquals("""{"handle":"h3"}""", resumption(s))
    }

    @Test fun aDroppedConnectionIsResumedOnlyWhenItCanAndShould() {
        fun drop(code: Int?, message: String = "", failed: String? = null) = LiveSession.Drop(code, message, failed)
        assertTrue(LiveSession.shouldResume("h", drop(1000), goAway = true, attempts = 0), "the server warned, then closed normally")
        assertTrue(LiveSession.shouldResume("h", drop(null, failed = "socket reset"), goAway = false, attempts = 0), "the network broke")
        assertTrue(LiveSession.shouldResume("h", drop(1011, "internal error"), goAway = false, attempts = 1))
        assertFalse(LiveSession.shouldResume(null, drop(1011, "internal error"), goAway = true, attempts = 0), "no handle: nothing to resume")
        assertFalse(LiveSession.shouldResume("h", drop(1000), goAway = false, attempts = 0), "a normal close without a warning is the end")
        assertFalse(LiveSession.shouldResume("h", drop(1011, "Resource has been exhausted"), goAway = true, attempts = 0), "the free-tier limit")
        assertFalse(LiveSession.shouldResume("h", drop(1008, "API key not valid"), goAway = false, attempts = 0), "a refused request")
        assertFalse(LiveSession.shouldResume("h", drop(null, failed = "x"), goAway = true, attempts = LiveSession.MAX_RESUME_ATTEMPTS), "too many tries in a row")
    }

    @Test fun aResumedSessionGoesOnWithoutTellingTheListenerAndKeepsTheWordsOfTheTurn() {
        val l = Counting()
        val kept = mutableListOf<String>()
        val resumed = mutableListOf<Int>()
        val s = LiveSession(jarvis, "key", "prompt", l, audioOverride = Audio()).also {
            it.onSpeechKept = { w -> kept.add(w) }
            it.onResumed = { n -> resumed.add(n) }
        }
        s.handle("""{"setupComplete":{}}""")
        s.handle("""{"serverContent":{"inputTranscription":{"text":"move the dentist "}}}""")
        s.handle("""{"goAway":{"timeLeft":"5s"}}""")
        s.prepareResume()
        s.handle("""{"setupComplete":{}}""")
        s.handle("""{"serverContent":{"inputTranscription":{"text":"to Friday"}}}""")
        assertEquals(1, l.ready, "the listener heard ready once, for the talk, not per connection")
        assertEquals(0, l.closed)
        assertEquals(listOf(1), resumed)
        s.close()
        assertEquals(listOf("move the dentist to Friday"), kept, "the turn spans the reconnect")
    }
}
