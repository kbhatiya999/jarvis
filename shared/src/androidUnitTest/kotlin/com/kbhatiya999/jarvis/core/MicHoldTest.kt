package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 16/2.4: a talk Gemini cannot hear is noticed and kept open. The mic is held silent only while Jarvis's voice really plays (a stuck player
 * count cannot keep it silent past the voice the session was given), and the phrase listener hearing the person keeps the talk open.
 */
class MicHoldTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val clock get() = jarvis.platform as FakePlatform

    private class Audio : AudioIO {
        var chunk: ((ByteArray) -> Unit)? = null
        var left = 0L
        override fun startCapture(onChunk: (ByteArray) -> Unit) { chunk = onChunk }
        override fun stopCapture() { chunk = null }
        override fun play(pcm: ByteArray) {}
        override fun flush() { left = 0 }
        override fun remainingMs() = left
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

    private fun session(audio: Audio, interruptible: Boolean = false) =
        LiveSession(jarvis, "key", "prompt", Quiet(), interruptible = interruptible, audioOverride = audio).also { it.startMic() }

    /** 64 ms of 16-bit little-endian samples at amplitude 5000: loud enough to be speech. */
    private fun loud(): ByteArray = ByteArray(2048).also { b -> for (i in b.indices step 2) { b[i] = (5000 and 0xff).toByte(); b[i + 1] = (5000 shr 8).toByte() } }

    /** Jarvis's voice from Gemini: [bytes] of 24 kHz PCM (48 bytes a millisecond). */
    private fun voice(s: LiveSession, bytes: Int) {
        val data = java.util.Base64.getEncoder().encodeToString(ByteArray(bytes))
        s.handle("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"$data"}}]}}}""")
    }

    @Test fun aStuckPlayerHoldsTheMicOnlyUntilTheVoiceItWasGivenHasEnded() {
        val audio = Audio()
        val s = session(audio)
        voice(s, 4_800) // 100 ms
        audio.left = 5_000 // the player's count never goes down
        audio.chunk!!(loud())
        assertEquals(0L, s.lastVoiceAt, "Jarvis is speaking: the mic is held")
        clock.now += 100 + HOLD_GRACE_MS + 1
        audio.chunk!!(loud())
        assertEquals(clock.now, s.lastVoiceAt, "the voice it was given has ended: the mic reaches Gemini again")
        assertEquals(0L, s.playbackRemainingMs(), "and listening may start")
    }

    @Test fun aPlayerThatIsReallyStillPlayingKeepsTheMicHeld() {
        val audio = Audio()
        val s = session(audio)
        voice(s, 48 * 5_000) // 5 s of voice
        audio.left = 4_000
        clock.now += 1_000
        audio.chunk!!(loud())
        assertEquals(0L, s.lastVoiceAt, "still speaking: held")
        assertEquals(4_000L, s.playbackRemainingMs())
    }

    @Test fun thePhraseListenerHearingThePersonKeepsTheTalkOpen() {
        val s = session(Audio())
        assertTrue(SpeechHold.mayEnd(clock.now, s.lastVoiceAt, s.lastUserTextAt, clock.now - 30_000), "nobody heard: a timer may end it")
        s.heardSpeech()
        assertEquals(clock.now, s.lastVoiceAt)
        assertFalse(SpeechHold.mayEnd(clock.now, s.lastVoiceAt, s.lastUserTextAt, clock.now - 30_000), "the phone heard them: it stays open")
    }

    @Test fun anInterruptibleSessionNeverHoldsTheMic() {
        val audio = Audio()
        val s = session(audio, interruptible = true)
        voice(s, 48 * 5_000)
        audio.left = 4_000
        audio.chunk!!(loud())
        assertEquals(clock.now, s.lastVoiceAt, "the person may talk over Jarvis")
    }
}
