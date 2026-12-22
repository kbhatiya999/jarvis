package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 27/4.2 and 27/4.3 The Home routine page and what feeds it: the words on the page come from `RoutineTrigger` (the constant the listener matches, never a copy), the listener and the service write the
 * log, the checklist has its five lines, and the page sits under the listening mode on Talking & voice. It reads the sources.
 */
class RoutineWakeGuardTest {
    private val dir = AppSources.kotlinDir
    private fun code(name: String) = AppSources.file(name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")

    @Test fun thePageNeverTypesTheWordsTheListenerMatches() {
        val screen = code("RoutineScreen.kt")
        for (literal in listOf("Hey Jarvis", "hey jarvis", "Jarvis wake up", "wake up")) assertTrue(literal !in screen, "27/4.3 RoutineScreen does not type \"$literal\": it uses RoutineTrigger")
        for (use in listOf("RoutineTrigger.PHRASE", "RoutineTrigger.homeSteps()", "RoutineTrigger.listensFor()")) assertTrue(use in screen, "the page draws $use")
        val listener = code("RoutineListener.kt")
        assertTrue("RoutineTrigger.matches(text)" in listener || "RoutineWake.classify" in listener, "the listener matches with the same object")
        assertTrue("setOf(" !in listener && "com.google.android.apps" !in listener, "the Google package list is RoutineTrigger's, not a copy in the listener")
    }

    /** 108/1.1 One home for the routine's words: `RoutineTrigger`. The setup automation, the settings text and the service notice read it; none types it again. */
    @Test fun noOneTypesTheRoutineWordsAgain() {
        for (name in listOf("GoogleHomeRoutineSetupAutomator.kt", "SettingsScreen.kt", "GeminiAccountWatcher.kt", "SetupScreen.kt", "RoutineScreen.kt", "JarvisScreen.kt")) {
            val c = code(name)
            for (literal in listOf("Activate listener", "Hey Jarvis", "hey jarvis", "Hey Google, hey")) assertTrue(literal !in c, "108/1.1 $name does not type \"$literal\": it uses RoutineTrigger.STARTER or RoutineTrigger.PHRASE")
        }
        assertTrue("RoutineTrigger.STARTER" in code("GoogleHomeRoutineSetupAutomator.kt") && "RoutineTrigger.PHRASE" in code("GoogleHomeRoutineSetupAutomator.kt"), "the automation names the routine with the starter and sends the phrase")
    }

    @Test fun theListenerAndTheServiceWriteTheLog() {
        val listener = code("RoutineListener.kt")
        for (outcome in listOf("WakeOutcome.NO_MATCH", "WakeOutcome.NOT_GOOGLE", "RoutineWake.classify", "RoutineWakeStore.record")) assertTrue(outcome in listener, "27/4.2 the listener uses $outcome")
        assertTrue("if (outcome == WakeOutcome.WOKE) ActiveModeService.wake(" in listener, "the wake happens only for the WOKE outcome")
        assertTrue("WakeOutcome.SKIPPED" in code("ActiveModeService.kt"), "a routine wake the service refuses is logged with its reason")
        val store = code("RoutineWakeStore.kt")
        assertTrue("jarvis_routine_wake" in store && "RoutineWakeLog.encode" in store, "its own prefs file, the shared text form")
        assertTrue(!Regex("""\b[tT]ext\b""").containsMatchIn(store), "the store never takes the notification's text")
    }

    @Test fun theChecklistHasTheFiveLinesAndTheScreenDrawsThem() {
        val checks = code("SelfCheck.kt").substringAfter("fun routineChecks(").substringBefore("private fun micCheck")
        for (title in listOf("Notification access", "Listener connected")) assertTrue("\"$title\"" in checks, "27/4.3 $title")
        for (call in listOf("serviceCheck(c)", "batteryCheck(c)", "micCheck(c)")) assertTrue(call in checks, "27/4.3 $call")
        val screen = code("RoutineScreen.kt")
        assertTrue("SelfCheck.routineChecks(context)" in screen && "ChipKind.Ok" in screen && "ChipKind.Bad" in screen, "green or red, from the live checks")
        assertTrue("activeSwitch.set(true)" in screen, "active mode has a button that turns it on")
        assertTrue("RoutineWakeStore.read(context)" in screen && "\"Last wake attempts\"" in screen, "the log is on the page")
    }

    @Test fun thePageIsUnderTheListeningModeOnTalkingAndVoice() {
        val talking = code("JarvisScreen.kt").substringAfter("fun TalkingScreen(")
        val listening = talking.substringAfter("SectionLabel(\"Listening mode\")").substringBefore("SectionLabel(\"How a talk goes\")")
        assertTrue("SettingRow(\"active-mode\"" in listening && "vm.open(\"routine\"" in listening, "27/4.3 the Home routine row is in the Listening mode section")
        assertTrue("Wake from the lock screen" !in talking, "the old row was moved, not copied")
    }
}
