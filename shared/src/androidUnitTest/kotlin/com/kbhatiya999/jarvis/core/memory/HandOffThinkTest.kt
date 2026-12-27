package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 148/4.2 What is offered to Gemini when no model here can think. */
class HandOffThinkTest {
    @Test fun questionsAndLongSentencesNeedThought() {
        assertTrue(HandOff.needsThought("how do I start?"))
        assertTrue(HandOff.needsThought("gym, odd knee, and Thursday is full"))
        assertFalse(HandOff.needsThought("done"))
        assertFalse(HandOff.needsThought("not today"))
    }

    @Test fun thePromptCarriesTheWordsAndAsksOnlyForSuggestions() {
        val prompt = HandOff.thinkPrompt("  my knee is odd  ")
        assertTrue(prompt.endsWith("my knee is odd"))
        assertTrue("Only suggest" in prompt)
        assertFalse("@jarvis" in prompt)
    }
}
