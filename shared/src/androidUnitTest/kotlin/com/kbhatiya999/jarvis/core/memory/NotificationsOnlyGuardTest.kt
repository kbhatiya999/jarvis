package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertTrue

/** 110/1.3, 116/1.1 "Notifications only" (and a requested quiet) must hold every way Jarvis starts speaking unasked, headphones or not, through [VoicePolicy]. */
class NotificationsOnlyGuardTest {
    private fun body(file: String, from: String) = AppSources.file(file).readText().substringAfter(from).substringBefore("\n    }")

    @Test fun everyUnaskedPathChecksThePolicy() {
        assertTrue("VoicePolicy.decide(" in body("ActiveModeService.kt", "private fun cantSpeak()"), "reminders would still be spoken")
        assertTrue("VoicePolicy.decide(" in body("ActiveModeService.kt", "private fun allowedNow("), "app-opened and message prompts would still speak")
        assertTrue("VoicePolicy.decide(" in body("AndroidProactive.kt", "private fun read("), "the planner would still choose a voice")
        assertTrue("VoicePolicy.decide(" in body("ReminderCard.kt", "private fun heldBack("), "reminder card sound would bypass policy")
        assertTrue("VoicePolicy.decide(" in body("A11yReminders.kt", "private fun canPostHeadsUpNow("), "a11y heads-up would bypass policy")
    }

    @Test fun aTalkStartedFromTheBackgroundChecksThePolicy() {
        val start = AppSources.file("AgentAndroid.kt").readText().substringAfter("private fun startTalkFromBackground(").substringBefore("\n}")
        assertTrue("VoicePolicy.decide(" in start)
        assertTrue("voiceOk = o.voiceOk" in start)
    }

    @Test fun snapshotReadsBothChoices() {
        val snap = AppSources.file("VoiceSnapshot.kt").readText()
        assertTrue("aloudAtAll" in snap)
        assertTrue("QuietMode.on" in snap)
    }
}
