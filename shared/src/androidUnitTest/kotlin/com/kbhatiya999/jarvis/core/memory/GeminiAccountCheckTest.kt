package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 10/2.3: reading which account the Gemini app opened on, and what to say. */
class GeminiAccountCheckTest {
    @Test fun findsTheOneEmailInWhatWasReadAndKeepsNothingElse() {
        assertEquals("someone@gmail.com", GeminiAccountCheck.emailIn(listOf("Someone", "Someone@Gmail.com", "Pro", "Manage your Google Account")))
        assertNull(GeminiAccountCheck.emailIn(listOf("Gemini Auto", "Ask Gemini", "Microphone")))
        assertNull(GeminiAccountCheck.emailIn(emptyList()))
    }

    @Test fun theVerdictSaysMatchMismatchNotSetOrUnknownAndNeverAnOkWhenItCouldNotRead() {
        assertIs<GeminiAccountCheck.Match>(GeminiAccountCheck.verdict(" A@b.com ", "a@b.com"))
        val wrong = GeminiAccountCheck.verdict("a@b.com", "c@d.com")
        assertIs<GeminiAccountCheck.Mismatch>(wrong)
        assertTrue("c@d.com" in wrong.line && "a@b.com" in wrong.line && "switch account" in wrong.line, wrong.line)
        assertIs<GeminiAccountCheck.NotSet>(GeminiAccountCheck.verdict(null, "c@d.com"))
        assertIs<GeminiAccountCheck.NotSet>(GeminiAccountCheck.verdict("  ", "c@d.com"))
        assertEquals(GeminiAccountCheck.Unknown, GeminiAccountCheck.verdict("a@b.com", null))
        assertTrue("could not check" in GeminiAccountCheck.Unknown.line)
    }

    @Test fun theWindowIsAboutAMinute() = assertEquals(60_000L, GeminiAccountCheck.WINDOW_MS)
}
