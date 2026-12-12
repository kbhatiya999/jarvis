package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 57/1.1 + 57/1.2 Guards unified Android audio-focus handling across `AudioFocus`, `ActiveModeService`, and `AndroidAudio`.
 */
class AudioFocusGuardTest {
    private val appDir = AppSources.kotlinDir
    private fun readApp(name: String) = AppSources.file(name).readText()

    @Test fun singleAudioFocusCoordinatorOwnsAudioFocusRequests() {
        val focus = readApp("AudioFocus.kt")
        val service = readApp("ActiveModeService.kt")
        val audio = readApp("AndroidAudio.kt")

        assertTrue("AudioFocusRequest.Builder(" in focus && "setOnAudioFocusChangeListener(" in focus)
        assertTrue("AUDIOFOCUS_LOSS_TRANSIENT" in focus && "AUDIOFOCUS_LOSS" in focus)
        assertFalse("AudioFocusRequest" in service || "requestAudioFocus(" in service, "ActiveModeService delegates audio focus to AudioFocus")
        assertFalse("AudioFocusRequest" in audio || "requestAudioFocus(" in audio, "AndroidAudio delegates audio focus to AudioFocus")
        assertTrue("AudioFocus.acquire(" in service && "AudioFocus.release(" in service)
        assertTrue("AudioFocus.acquire(" in audio && "AudioFocus.release(" in audio)
    }

    @Test fun activeModeServiceHandlesLossWithoutTearingDownOnCanDuck() {
        val service = readApp("ActiveModeService.kt")
        val handler = service.substringAfter("private fun handleAudioFocusChange(").substringBefore("private fun abandonFocus(")

        assertTrue("AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK" in handler && "return" in handler)
        assertTrue("AUDIOFOCUS_LOSS_TRANSIENT" in handler && "AUDIOFOCUS_LOSS" in handler)
        assertTrue("openingSpeechPending" in handler && "s.interrupt()" in handler)
        assertTrue("interruptedOutcome = outcome" in handler)
        assertTrue("jarvis.memory.talkInterrupted(" in service)
    }
}
