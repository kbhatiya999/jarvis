package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 148/1.1 What counts as a sentence to keep, and how it is listed. */
class KeptWordsTest {
    @Test fun answersAndFillerAreNotKept() {
        listOf("", null, "done", "Done.", "yes", "okay, thanks", "half an hour", "the done", "uh yes", "not today", "coach off", "[unk] [unk]")
            .forEach { assertTrue(KeptWords.isOnlyAnswer(it), "not kept: $it") }
    }

    @Test fun anySentenceIsKept() {
        listOf(
            "couldn't today, let's try this week",
            "the plumber is coming on Friday",
            "milk",
            "yes but ask my sister first",
            "आज नहीं हो पाया",
            "done आधा ही हुआ",
        ).forEach { assertFalse(KeptWords.isOnlyAnswer(it), "kept: $it") }
    }

    @Test fun onlyTheExactInstructionIsDroppedAfterAnAction() {
        listOf("done", "move it to six please", "i did it", "skip it today", "push it to 6:30")
            .forEach { assertTrue(KeptWords.isOnlyInstruction(it), "instruction: $it") }
        listOf("done, call mum tonight", "done and the plumber is coming Friday", "move it, I feel sick")
            .forEach { assertFalse(KeptWords.isOnlyInstruction(it), "says more: $it") }
    }

    @Test fun noiseReadingsAreNotWords() {
        listOf("", "[unk]", "the", "huh uh", "a the").forEach { assertFalse(KeptWords.hasRealWords(it), "noise: $it") }
        assertTrue(KeptWords.hasRealWords("the plumber"))
    }

    @Test fun aRecordingIsNeverShownAsText() {
        val word = KeptWord(id = "kept:1", atMs = 0L, text = "", recording = "1.wav")
        assertEquals(KeptWords.RECORDING_TITLE, KeptWords.title(word))
        assertEquals("Said to the coach about water the plants", KeptWords.detail(word.copy(about = "water the plants")))
    }
}
