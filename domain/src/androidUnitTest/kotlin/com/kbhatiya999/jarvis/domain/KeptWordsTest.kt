package com.kbhatiya999.jarvis.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 148/1.1 What counts as a sentence to keep, and how it is listed. */
class KeptWordsTest {
    @Test fun answersAndFillerAreNotKept() {
        listOf("", null, "done", "Done.", "yes", "okay, thanks", "half an hour", "not today", "coach off", "[unk] [unk]")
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

    @Test fun onlyAShortSentenceCanBeTheWholeInstruction() {
        assertTrue(KeptWords.isShortInstruction("move it to six please"))
        assertFalse(KeptWords.isShortInstruction("done and also the plumber is coming on Friday morning"))
    }

    @Test fun aRecordingIsNeverShownAsText() {
        val word = KeptWord(id = "kept:1", atMs = 0L, text = "", recording = "1.wav")
        assertEquals(KeptWords.RECORDING_TITLE, KeptWords.title(word))
        assertEquals("Said to the coach about water the plants", KeptWords.detail(word.copy(about = "water the plants")))
    }
}
