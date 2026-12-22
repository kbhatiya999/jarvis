package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 109/1.1 Which accounts have the wake routine, and whether Home and Gemini agree. Fake emails only. */
class RoutineAccountsTest {
    @Test fun roundTripsAndIgnoresJunk() {
        val m = RoutineAccounts.mark(RoutineAccounts.mark(emptyMap(), "A@x.com ", 5), "b@x.com", 9)
        assertEquals(m, RoutineAccounts.decode(RoutineAccounts.encode(m)))
        assertEquals(mapOf("a@x.com" to 5L), RoutineAccounts.decode("a@x.com=5;junk;=3;b@x.com=nope"))
    }

    @Test fun missingKeepsOrderAndSkipsDone() {
        assertEquals(listOf("b@x.com", "c@x.com"), RoutineAccounts.missing(listOf("A@x.com", "b@x.com", "c@x.com", "B@x.com"), mapOf("a@x.com" to 1L)))
    }

    @Test fun forgetRemoves() {
        assertTrue(RoutineAccounts.forget(mapOf("a@x.com" to 1L), "A@X.com").isEmpty())
    }

    @Test fun compareMatchesWholeEmailsOnly() {
        assertEquals(RoutineAccounts.Match.Same("a@x.com"), RoutineAccounts.compare("A@x.com", "a@x.com"))
        assertEquals(RoutineAccounts.Match.Different("ka1@x.com", "ka2@x.com"), RoutineAccounts.compare("ka1@x.com", "ka2@x.com"))
        assertEquals(RoutineAccounts.Match.Unknown, RoutineAccounts.compare(null, "a@x.com"))
        assertEquals(RoutineAccounts.Match.Unknown, RoutineAccounts.compare("a@x.com", " "))
    }

    @Test fun differentSaysWhichIsWhere() {
        val l = RoutineAccounts.line(RoutineAccounts.compare("home@x.com", "gem@x.com"))
        assertTrue("gem@x.com" in l && "home@x.com" in l)
    }
}
