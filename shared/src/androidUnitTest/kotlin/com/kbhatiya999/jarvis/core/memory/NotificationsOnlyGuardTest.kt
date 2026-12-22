package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertTrue

/** 110/1.3 "Notifications only" (and a requested quiet) must hold every way Jarvis starts speaking unasked, headphones or not. */
class NotificationsOnlyGuardTest {
    private fun body(file: String, from: String) = AppSources.file(file).readText().substringAfter(from).substringBefore("\n    }")

    @Test fun everyUnaskedPathChecksTheChoice() {
        assertTrue("aloudAtAll" in body("ActiveModeService.kt", "private fun cantSpeak()"), "reminders would still be spoken")
        assertTrue("aloudAtAll" in body("ActiveModeService.kt", "private fun allowedNow("), "app-opened and message prompts would still speak")
        assertTrue("aloudAtAll" in body("AndroidProactive.kt", "override fun senses()"), "the planner would still choose a voice")
    }

    @Test fun aTalkStartedFromTheBackgroundChecksBoth() {
        val start = AppSources.file("AgentAndroid.kt").readText().substringAfter("private fun startTalkFromBackground(").substringBefore("\n}")
        assertTrue("aloudAtAll" in start)
        assertTrue("QuietMode.on" in start)
    }
}
