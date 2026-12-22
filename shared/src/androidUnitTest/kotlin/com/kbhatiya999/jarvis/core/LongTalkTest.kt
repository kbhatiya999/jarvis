package com.kbhatiya999.jarvis.core

import com.kbhatiya999.jarvis.core.memory.Inbox
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core long-talk hold, mic-hold safety, and talk audio no-data-loss & pruning rules. */
class LongTalkTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val clock get() = jarvis.platform as FakePlatform
    private val start = 1_000_000L

    private class Mic : AudioIO {
        var onChunk: ((ByteArray) -> Unit)? = null
        var left = 0L
        override fun startCapture(onChunk: (ByteArray) -> Unit) { this.onChunk = onChunk }
        override fun stopCapture() { onChunk = null }
        override fun play(pcm: ByteArray) {}
        override fun flush() { left = 0 }
        override fun remainingMs() = left
        override fun shutdown() {}
    }

    private class Store : TalkAudioStore {
        val files = mutableMapOf<String, Int>()
        val closed = mutableSetOf<String>()
        override fun open(name: String): TalkAudioFile {
            files[name] = 0
            return object : TalkAudioFile {
                override fun write(pcm: ByteArray) { files[name] = files.getValue(name) + pcm.size }
                override fun close() { closed += name }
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

    private fun voice(s: LiveSession, bytes: Int) {
        val data = java.util.Base64.getEncoder().encodeToString(ByteArray(bytes))
        s.handle("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"$data"}}]}}}""")
    }

    private fun <T> withStore(memoryOn: Boolean = true, block: (Store) -> T): T {
        val store = Store()
        jarvis.talkAudio = store
        jarvis.memory.settings.skillAdded = memoryOn
        try { return block(store) } finally { jarvis.talkAudio = null; jarvis.memory.settings.skillAdded = false }
    }

    @Test fun speechHoldPauseTranscriptStartAndCeiling() {
        val v = start + 60_000
        assertFalse(SpeechHold.mayEnd(v + 7_900, v, 0, start, voiceChunks = 200))
        assertTrue(SpeechHold.mayEnd(v + SpeechHold.TALK_QUIET_MS, v, 0, start, voiceChunks = 200))
        assertFalse(SpeechHold.mayEnd(v + 9_000, v, v + 5_000, start, voiceChunks = 200))
        assertTrue(SpeechHold.mayEnd(v + 14_000, v, v + 5_000, start, voiceChunks = 200))
        assertFalse(SpeechHold.started(0, SpeechHold.STARTED_VOICE_CHUNKS - 1))
        assertTrue(SpeechHold.started(0, SpeechHold.STARTED_VOICE_CHUNKS))
        val past = start + SpeechHold.CEILING_MS + 1
        assertTrue(SpeechHold.mayEnd(past, past - 100, past - 100, start, voiceChunks = 5_000))
        assertEquals(25_000L, SpeechHold.waitAfterFirstText(10_000, 25_000))
        assertEquals(10_000L, SpeechHold.waitAfterFirstText(10_000, 4_000))
    }

    @Test fun heardSpeechWithoutTranscriptKeptAndNoiseDropped() = withStore { store ->
        val mic = Mic()
        val s = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = mic)
        s.startMic()
        repeat(40) { mic.onChunk!!(loud(250)) }
        s.close()
        val name = TalkAudio.name(s.talk.startedAt)
        assertTrue(name in store.files)
        val c = assertNotNull(Inbox.of(s.talk, 9))
        assertEquals(name, c.audio)
        assertEquals(10, c.audioSeconds)

        store.files.clear()
        val noise = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = mic)
        noise.startMic()
        mic.onChunk!!(loud(500))
        repeat(20) { mic.onChunk!!(ByteArray(640)) }
        noise.close()
        assertTrue(store.files.isEmpty())
        assertNull(Inbox.of(noise.talk, 9))
    }

    @Test fun toolCallTurnCountsAsAddressed() {
        val l = Quiet()
        val s = LiveSession(jarvis, "key", "prompt", l, audioOverride = Mic())
        l.session = s
        s.handle("""{"serverContent":{"inputTranscription":{"text":"tell Sam I am late"}}}""")
        s.handle("""{"toolCall":{"functionCalls":[{"id":"1","name":"send_message","args":{"to":"Sam","text":"late"}}]}}""")
        s.handle("""{"serverContent":{"turnComplete":true}}""")
        assertEquals(true, l.replied)
        s.close()
    }

    @Test fun stuckPlayerReleasesMicAndInterruptibleNeverHolds() {
        val audio = Mic()
        val s = LiveSession(jarvis, "key", "prompt", Quiet(), interruptible = false, audioOverride = audio).also { it.startMic() }
        voice(s, 4_800) // 100 ms
        audio.left = 5_000
        audio.onChunk!!(loud(64))
        assertEquals(0L, s.lastVoiceAt)
        clock.now += 100 + HOLD_GRACE_MS + 1
        audio.onChunk!!(loud(64))
        assertEquals(clock.now, s.lastVoiceAt)
        assertEquals(0L, s.playbackRemainingMs())
        assertFalse(SpeechHold.mayEnd(clock.now, s.lastVoiceAt, s.lastUserTextAt, clock.now - 30_000))

        val intrAudio = Mic()
        val intr = LiveSession(jarvis, "key", "prompt", Quiet(), interruptible = true, audioOverride = intrAudio).also { it.startMic() }
        voice(intr, 48 * 5_000)
        intrAudio.left = 4_000
        intrAudio.onChunk!!(loud(64))
        assertEquals(clock.now, intr.lastVoiceAt)
    }

    @Test fun talkAudioKeptWhenSpokenAndSkippedWhenSilentOrMemoryOff() {
        withStore(memoryOn = true) { store ->
            val mic = Mic()
            val s = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = mic)
            s.startMic()
            repeat(4) { mic.onChunk!!(ByteArray(TalkAudio.BYTES_PER_SECOND / 2)) }
            s.handle("""{"serverContent":{"inputTranscription":{"text":"park the car"}}}""")
            s.close()
            val name = TalkAudio.name(s.talk.startedAt)
            assertEquals(mapOf(name to 2 * TalkAudio.BYTES_PER_SECOND), store.files)
            assertTrue(name in store.closed)
            assertEquals(2, Inbox.of(s.talk, 9)!!.audioSeconds)
        }
        withStore(memoryOn = false) { store ->
            org.junit.Assume.assumeFalse(jarvis.memory.enabled)
            val mic = Mic()
            val s = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = mic)
            s.startMic()
            mic.onChunk!!(ByteArray(640))
            assertTrue(store.files.isEmpty())
            s.close()
        }
    }

    @Test fun oldAudioPrunedByAgeAndSizeNeverDroppingCurrentTalk() {
        val day = 24L * 60 * 60 * 1000
        val now = 100 * day
        val kept = listOf(
            KeptAudio("ancient", 10, now - 31 * day),
            KeptAudio("old", 40, now - 3 * day),
            KeptAudio("mid", 40, now - 2 * day),
            KeptAudio("new", 40, now - 1 * day),
            KeptAudio("this-talk", 500, now),
        )
        assertEquals(listOf("ancient"), TalkAudio.toDelete(kept, now, keep = "this-talk", maxBytes = 10_000))
        assertEquals(listOf("mid", "old", "ancient"), TalkAudio.toDelete(kept, now, keep = "this-talk", maxBytes = 545))
        assertEquals(listOf("new", "mid", "old", "ancient"), TalkAudio.toDelete(kept, now, keep = "this-talk", maxBytes = 100))
    }
}
