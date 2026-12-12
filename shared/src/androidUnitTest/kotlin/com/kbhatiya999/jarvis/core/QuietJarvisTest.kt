package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Jarvis says something only when there is something to say: no canned status lines, no standing wellbeing nudges, no filler when an app opens. */
class QuietJarvisTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    private fun functionNames() = jarvis.tools.declarations.toString()

    @Test fun thePersonaNeverAnnouncesStatus() {
        val p = Prompts.PERSONA.lowercase()
        for (filler in listOf("fully operational", "importing preferences", "home interface", "status-oriented")) {
            assertFalse(filler in p, "the persona must not ask for \"$filler\"")
        }
        assertTrue("never announce that systems are up" in p, "and it says so")
    }

    @Test fun theSessionPromptHasNoStandingRemindersAndOffersNoVoiceToolForThem() {
        val prompt = jarvis.systemPrompt()
        assertFalse("standing reminders" in prompt || "add_reminder" in prompt || "remove_reminder" in prompt, prompt)
        val offTools = functionNames()
        assertFalse("add_reminder" in offTools || "remove_reminder" in offTools || "set_timed_reminder" in offTools, "standalone timed_reminder split-brain removed")
        jarvis.memory.settings.skillAdded = true
        val tools = functionNames()
        assertFalse("add_reminder" in tools || "remove_reminder" in tools || "set_timed_reminder" in tools, "standalone timed_reminder split-brain removed")
        assertTrue("remind" in tools && "quick_capture" in tools, "unified voice memory tools are exposed")
    }

    @Test fun quickCaptureCoversMidConversationGeminiNotesAndPromptForbidsHallucinatedNotes() {
        jarvis.memory.settings.skillAdded = true
        val quickCapture = jarvis.tools.memoryFunctions(enabled = true)
            .single { it.toString().contains("\"${Tools.QUICK_CAPTURE}\"") }
            .toString()
        assertFalse("without discussing it" in quickCapture, "quick_capture is not limited to skipping discussion")
        assertTrue("mid-conversation" in quickCapture && "make a note" in quickCapture && "Gemini" in quickCapture, quickCapture)
        val prompt = jarvis.systemPrompt()
        assertTrue("NOTE TAKING & GEMINI FOLLOW-UPS:" in prompt && Tools.QUICK_CAPTURE in prompt, prompt)
        assertTrue("NEVER say \"I'm making a note\"" in prompt && "without calling a capture/note tool" in prompt, prompt)
    }

    @Test fun nothingSpokenIsCanned() {
        // No spoken wake, already-awake or power-down lines remain to be recorded or played.
        val source = java.io.File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/ActiveMode.kt").readText()
        for (line in listOf("Systems up, Sir", "Jarvis online", "Powering down", "Already awake, Sir", "As you wish")) {
            assertFalse(line in source, "\"$line\" is gone")
        }
        assertFalse(java.io.File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/VoiceLines.kt").exists())
    }

    @Test fun anAppOpeningWithNothingWaitingTellsTheModelToSayNothing() {
        val quiet = Prompts.proactive("Maps", "10:00", emptyList())
        assertTrue(Tools.STAY_SILENT in quiet, quiet)
        val relay = Prompts.proactive("Maps", "10:00", listOf("Asha: running late"))
        assertTrue("Asha: running late" in relay && Tools.STAY_SILENT !in relay)
    }

    @Test fun wakeAndShutdownRepliesStayOneToTwoWords() {
        val ctx = Prompts.context(emptyList(), "kb")
        assertTrue("WAKE & SHUTDOWN REPLIES:" in ctx, ctx)
        assertTrue("1-2 words max" in ctx && "shut down" in ctx && "wake up" in ctx, ctx)
        val endTool = jarvis.tools.declarations.toString()
        assertTrue("1-2 words max" in endTool, "end_conversation reinforces ultra-short closing reply")
    }

    @Test fun theInboxCanBeAskedWhetherAnythingIsWaitingWithoutTakingIt() {
        jarvis.inbox.takePending()
        assertFalse(jarvis.inbox.hasPending())
        jarvis.inbox.receive("Asha", "running late")
        assertTrue(jarvis.inbox.hasPending())
        assertTrue(jarvis.inbox.hasPending(), "asking does not take it")
        assertEquals(1, jarvis.inbox.takePending().size)
        assertFalse(jarvis.inbox.hasPending())
    }
}
