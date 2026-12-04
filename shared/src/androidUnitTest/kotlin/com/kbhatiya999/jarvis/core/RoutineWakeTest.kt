package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 27/4.1 What happens to a notification the routine listener sees, and the log of the last attempts. */
class RoutineWakeTest {
    private val home = "com.google.android.apps.chromecast.app"

    @Test fun eachOutcomeHasItsCase() {
        assertEquals(WakeOutcome.WOKE, RoutineWake.classify(home, "Hey Jarvis", running = true))
        assertEquals(WakeOutcome.ACTIVE_OFF, RoutineWake.classify(home, "Hey Jarvis", running = false))
        assertEquals(WakeOutcome.NO_MATCH, RoutineWake.classify(home, "Front door motion", running = true))
        assertEquals(WakeOutcome.NOT_GOOGLE, RoutineWake.classify("com.whatsapp", "Hey Jarvis", running = true))
        assertEquals(WakeOutcome.WOKE, RoutineWake.classify("com.google.android.gms", "Jarvis wake up", running = true), "any com.google.* package counts")
        assertEquals(WakeOutcome.WOKE, RoutineWake.classify(home, RoutineTrigger.LEGACY_PHRASE, running = true))
    }

    @Test fun onlyTheAppsARoutinePostsThroughLogAMismatch() {
        assertTrue(RoutineWake.worthLogging(home, WakeOutcome.NO_MATCH))
        assertTrue(RoutineWake.worthLogging("com.google.android.apps.bard", WakeOutcome.NO_MATCH))
        assertFalse(RoutineWake.worthLogging("com.whatsapp", WakeOutcome.NO_MATCH))
        assertFalse(RoutineWake.worthLogging("com.google.android.calendar", WakeOutcome.NO_MATCH))
        for (o in listOf(WakeOutcome.WOKE, WakeOutcome.ACTIVE_OFF, WakeOutcome.NOT_GOOGLE, WakeOutcome.SKIPPED)) assertTrue(RoutineWake.worthLogging("com.whatsapp", o), o.name)
    }

    @Test fun theLogKeepsTheLast20NewestFirst() {
        var log = emptyList<WakeAttempt>()
        for (i in 1..25) log = RoutineWakeLog.add(log, WakeAttempt(i * 100_000L, home, WakeOutcome.WOKE))
        assertEquals(RoutineWakeLog.CAP, log.size)
        assertEquals(2_500_000L, log.first().atMs)
        assertEquals(600_000L, log.last().atMs)
    }

    @Test fun aChattyAppsMismatchesAreCountedOnOneLine() {
        var log = emptyList<WakeAttempt>()
        log = RoutineWakeLog.add(log, WakeAttempt(1_000, home, WakeOutcome.NO_MATCH))
        log = RoutineWakeLog.add(log, WakeAttempt(5_000, home, WakeOutcome.NO_MATCH))
        log = RoutineWakeLog.add(log, WakeAttempt(9_000, home, WakeOutcome.NO_MATCH))
        assertEquals(1, log.size)
        assertEquals(3, log.single().count)
        log = RoutineWakeLog.add(log, WakeAttempt(10_000, home, WakeOutcome.WOKE))
        log = RoutineWakeLog.add(log, WakeAttempt(11_000, home, WakeOutcome.NO_MATCH))
        assertEquals(3, log.size, "a mismatch after a real attempt is its own line")
    }

    @Test fun theLogSurvivesItsTextFormAndNeverHoldsAnythingElse() {
        val log = listOf(
            WakeAttempt(3, "com.google.android.apps.bard", WakeOutcome.SKIPPED, "in a call | maybe\nsecond line"),
            WakeAttempt(2, home, WakeOutcome.NO_MATCH, count = 4),
            WakeAttempt(1, home, WakeOutcome.WOKE),
        )
        val back = RoutineWakeLog.decode(RoutineWakeLog.encode(log))
        assertEquals(3, back.size)
        assertEquals(WakeOutcome.SKIPPED, back[0].outcome)
        assertEquals("in a call / maybe second line", back[0].detail)
        assertEquals(4, back[1].count)
        assertEquals(emptyList(), RoutineWakeLog.decode("garbage\n1|x|NOPE|1|"))
    }

    @Test fun thePageTextCarriesTheMatchedPhraseAndNothingElse() {
        val text = RoutineTrigger.homeSteps().joinToString("\n") + RoutineTrigger.listensFor()
        assertTrue("\"${RoutineTrigger.PHRASE}\"" in text)
        assertTrue("\"${RoutineTrigger.LEGACY_PHRASE}\"" in RoutineTrigger.listensFor())
        assertTrue(RoutineTrigger.matches(RoutineTrigger.PHRASE) && RoutineTrigger.matches(RoutineTrigger.LEGACY_PHRASE), "what the page says to paste is what the listener matches")
        assertEquals("Google Home", RoutineWake.sourceName(home))
    }
}
