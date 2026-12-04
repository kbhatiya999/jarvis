package com.kbhatiya999.jarvis.core

import com.kbhatiya999.jarvis.core.memory.Inbox
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 16/2.5: a long talk is held through pauses (8 s of real quiet ends it, a breath does not), the ceiling is 30 minutes, and a talk the mic heard is never lost. */
class LongTalkTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val start = 1_000_000L

    @Test fun aPauseAfterTalkingDoesNotEndTheTalkButEightSecondsOfQuietDoes() {
        val voice = start + 60_000
        for (pause in listOf(2_000L, 3_500L, 5_000L, 7_900L))
            assertFalse(SpeechHold.mayEnd(voice + pause, voice, 0, start, voiceChunks = 200), "a $pause ms pause is thinking, not the end")
        assertTrue(SpeechHold.mayEnd(voice + SpeechHold.TALK_QUIET_MS, voice, 0, start, voiceChunks = 200))
        // The transcript counts too, as the other half of "quiet".
        assertFalse(SpeechHold.mayEnd(voice + 9_000, voice, voice + 5_000, start, voiceChunks = 200))
        assertTrue(SpeechHold.mayEnd(voice + 14_000, voice, voice + 5_000, start, voiceChunks = 200))
    }

    @Test fun aTranscriptAloneCountsAsHavingStartedTalking() {
        val text = start + 20_000
        assertFalse(SpeechHold.mayEnd(text + 5_000, 0, text, start), "after words, 5 s of quiet is not enough")
        assertTrue(SpeechHold.mayEnd(text + 8_000, 0, text, start))
    }

    @Test fun beforeTalkingTheAnswerWindowRulesApply() {
        val now = start + 12_000
        assertFalse(SpeechHold.started(0, SpeechHold.STARTED_VOICE_CHUNKS - 1))
        assertTrue(SpeechHold.started(0, SpeechHold.STARTED_VOICE_CHUNKS))
        // A few loud chunks (a cough, the name said) are not a talk: today's 1.5 s rule.
        assertFalse(SpeechHold.mayEnd(now, now - 500, 0, start, voiceChunks = 3))
        assertTrue(SpeechHold.mayEnd(now, now - 2_000, 0, start, voiceChunks = 3))
        assertTrue(SpeechHold.mayEnd(now, 0, 0, start))
    }

    @Test fun theCeilingIsThirtyMinutesAndEndsEvenWhileHeard() {
        assertEquals(30 * 60_000L, SpeechHold.CEILING_MS)
        val late = start + 20 * 60_000
        assertFalse(SpeechHold.ceilingReached(late, start))
        assertFalse(SpeechHold.mayEnd(late, late - 100, late - 100, start, voiceChunks = 5_000), "a 20-minute rant is held")
        val past = start + SpeechHold.CEILING_MS + 1
        assertTrue(SpeechHold.ceilingReached(past, start))
        assertTrue(SpeechHold.mayEnd(past, past - 100, past - 100, start, voiceChunks = 5_000))
    }

    @Test fun theFirstTranscriptNeverShortensALongerWindow() {
        assertEquals(10_000L, SpeechHold.waitAfterFirstText(10_000, 4_000), "a shorter rest of the window gives the reply wait")
        assertEquals(25_000L, SpeechHold.waitAfterFirstText(10_000, 25_000), "a longer rest of the window is kept")
        assertEquals(10_000L, SpeechHold.waitAfterFirstText(10_000, -3_000))
    }

    // The session side: speech with no transcript.

    private class Mic : AudioIO {
        var onChunk: ((ByteArray) -> Unit)? = null
        override fun startCapture(onChunk: (ByteArray) -> Unit) { this.onChunk = onChunk }
        override fun stopCapture() {}
        override fun play(pcm: ByteArray) {}
        override fun flush() {}
        override fun remainingMs() = 0L
        override fun shutdown() {}
    }

    private class Store : TalkAudioStore {
        val files = mutableMapOf<String, Int>()
        override fun open(name: String): TalkAudioFile {
            files[name] = 0
            return object : TalkAudioFile {
                override fun write(pcm: ByteArray) { files[name] = files.getValue(name) + pcm.size }
                override fun close() {}
            }
        }
        override fun list() = files.map { (n, b) -> KeptAudio(n, b.toLong(), Long.MAX_VALUE) }
        override fun delete(name: String) { files.remove(name) }
    }

    private class Quiet : LiveSession.Listener {
        var replied: Boolean? = null
        var session: LiveSession? = null
        override fun onReady() {}
        override fun onUserText(delta: String) {}
        override fun onJarvisText(delta: String) {}
        override fun onTurnComplete() { replied = session?.lastTurnReplied }
        override fun onInterrupted() {}
        override fun onClosed(reason: String?) {}
        override fun onEndRequested() {}
    }

    private fun loud(ms: Int): ByteArray {
        val n = TalkAudio.BYTES_PER_SECOND * ms / 1000 / 2
        return ByteArray(n * 2) { i -> if (i % 2 == 0) (5000 and 0xFF).toByte() else (5000 shr 8).toByte() }
    }

    private fun <T> withStore(block: (Store) -> T): T {
        val store = Store()
        jarvis.talkAudio = store
        jarvis.memory.settings.skillAdded = true
        try { return block(store) } finally { jarvis.talkAudio = null; jarvis.memory.settings.skillAdded = false }
    }

    @Test fun aTalkTheMicHeardButGeminiNeverTranscribedKeepsItsAudioAndYieldsACapture() = withStore { store ->
        val mic = Mic()
        val s = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = mic)
        s.startMic()
        repeat(40) { mic.onChunk!!(loud(250)) } // 10 s of loud speech
        assertTrue(s.voiceChunks >= SpeechHold.STARTED_VOICE_CHUNKS)
        s.close()
        val name = TalkAudio.name(s.talk.startedAt)
        assertTrue(name in store.files, "the audio of a talk the mic heard is kept")
        assertEquals(name, s.talk.audio)
        assertEquals(10, s.talk.heardSeconds)
        val c = assertNotNull(Inbox.of(s.talk, 9))
        assertEquals("", c.transcript)
        assertEquals(name, c.audio)
        assertEquals(10, c.audioSeconds)
        assertTrue("heard about 10 s of speech that Gemini did not transcribe" in c.notes!!, c.notes)
    }

    @Test fun aBriefNoiseIsStillThrownAway() = withStore { store ->
        val mic = Mic()
        val s = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = mic)
        s.startMic()
        mic.onChunk!!(loud(500))
        repeat(20) { mic.onChunk!!(ByteArray(640)) }
        s.close()
        assertTrue(store.files.isEmpty())
        assertNull(s.talk.audio)
        assertNull(Inbox.of(s.talk, 9))
    }

    @Test fun aTurnAnsweredByAToolCallCountsAsAddressedToJarvis() {
        val l = Quiet()
        val s = LiveSession(jarvis, "key", "prompt", l, audioOverride = Mic())
        l.session = s
        s.handle("""{"serverContent":{"inputTranscription":{"text":"tell Sam I am late"}}}""")
        s.handle("""{"toolCall":{"functionCalls":[{"id":"1","name":"send_message","args":{"to":"Sam","text":"late"}}]}}""")
        s.handle("""{"serverContent":{"turnComplete":true}}""")
        assertEquals(true, l.replied)
        s.close()
    }
}
