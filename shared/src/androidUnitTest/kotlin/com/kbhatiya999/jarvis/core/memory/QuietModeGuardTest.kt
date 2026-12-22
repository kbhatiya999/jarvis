package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertTrue

/** 92/3.34, 116/1.1 A requested quiet must hold every sound Jarvis makes on its own: unasked speech, chimes and coach lines. */
class QuietModeGuardTest {
    private fun body(file: String, from: String) = AppSources.file(file).readText().substringAfter(from).substringBefore("\n    }")

    @Test fun nothingIsSpokenUnaskedWhileQuiet() {
        assertTrue("VoicePolicy.decide(" in body("ActiveModeService.kt", "private fun cantSpeak()"), "reminders would still be spoken")
        assertTrue("VoicePolicy.decide(" in body("ActiveModeService.kt", "private fun allowedNow("), "app-opened and message prompts would still speak")
    }

    @Test fun chimesAndCoachLinesAreSilentWhileQuiet() {
        assertTrue("VoicePolicy.decide(" in body("ActiveModeService.kt", "private fun chime("))
        assertTrue("QuietMode.on" in body("LivingLines.kt", "fun play(context: Context, personaId: String, cue: Cue)"))
    }
}
