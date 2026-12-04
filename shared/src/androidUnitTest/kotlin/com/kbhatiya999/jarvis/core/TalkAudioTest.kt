package com.kbhatiya999.jarvis.core

import com.kbhatiya999.jarvis.core.memory.Inbox
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 16/3.2: a talk's microphone audio is kept on the phone, its name and length go on the Capture, and old audio goes past the limits. */
class TalkAudioTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    private class Store : TalkAudioStore {
        val files = mutableMapOf<String, Int>()
        val closed = mutableSetOf<String>()
        val kept = mutableListOf<KeptAudio>()
        override fun open(name: String): TalkAudioFile {
            files[name] = 0
            return object : TalkAudioFile {
                override fun write(pcm: ByteArray) { files[name] = files.getValue(name) + pcm.size }
                override fun close() { closed += name }
            }
        }
        override fun list() = kept + files.map { (n, b) -> KeptAudio(n, b.toLong(), Long.MAX_VALUE) }
        override fun delete(name: String) { files.remove(name); kept.removeAll { it.name == name } }
    }

    private class Mic : AudioIO {
        var onChunk: ((ByteArray) -> Unit)? = null
        override fun startCapture(onChunk: (ByteArray) -> Unit) { this.onChunk = onChunk }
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

    private fun <T> withStore(memoryOn: Boolean = true, block: (Store) -> T): T {
        val store = Store()
        jarvis.talkAudio = store
        jarvis.memory.settings.skillAdded = memoryOn
        try { return block(store) } finally { jarvis.talkAudio = null; jarvis.memory.settings.skillAdded = false }
    }

    @Test fun whatGeminiHearsIsKeptAndTheCaptureNamesItWithItsLength() = withStore { store ->
        val mic = Mic()
        val s = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = mic)
        s.startMic()
        repeat(4) { mic.onChunk!!(ByteArray(TalkAudio.BYTES_PER_SECOND / 2)) }
        s.handle("""{"serverContent":{"inputTranscription":{"text":"park the car at the station"}}}""")
        s.close()
        val name = TalkAudio.name(s.talk.startedAt)
        assertEquals(mapOf(name to 2 * TalkAudio.BYTES_PER_SECOND), store.files)
        assertTrue(name in store.closed)
        assertEquals(name, s.talk.audio)
        assertEquals(2, s.talk.audioSeconds)
        val c = Inbox.of(s.talk, 9)!!
        assertEquals(name, c.audio)
        assertEquals(2, c.audioSeconds)
    }

    @Test fun aTalkTheUserSaidNothingInKeepsNoAudio() = withStore { store ->
        val mic = Mic()
        val s = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = mic)
        s.startMic()
        mic.onChunk!!(ByteArray(640))
        s.close()
        assertTrue(store.files.isEmpty())
        assertNull(s.talk.audio)
    }

    @Test fun nothingIsRecordedWithTheMemoryFeatureOff() = withStore(memoryOn = false) { store ->
        // Jarvis is one per test run: another test may have left a graph connection set, which turns memory on.
        org.junit.Assume.assumeFalse(jarvis.memory.enabled)
        val mic = Mic()
        val s = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = mic)
        s.startMic()
        mic.onChunk!!(ByteArray(640))
        assertTrue(store.files.isEmpty(), "no Capture would name it")
        s.close()
    }

    @Test fun oldAudioGoesByAgeThenOldestFirstPastTheSizeLimitButNeverTheTalkJustKept() {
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
        assertEquals(listOf("new", "mid", "old", "ancient"), TalkAudio.toDelete(kept, now, keep = "this-talk", maxBytes = 100), "the talk just kept stays even past the limit")
    }
}
