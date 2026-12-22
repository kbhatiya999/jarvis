package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core wake trigger matching, notification classification/logging, wake button priority, and wake check verdicts. */
class RoutineTriggerTest {
    private val home = "com.google.android.apps.chromecast.app"

    @Test fun routineTriggerMatchesPhrasesAndRejectsOthers() {
        for (text in listOf("Hey Jarvis", "Hey, Jarvis!", "Home: Hey Jarvis ran", RoutineTrigger.PHRASE, "Jarvis wake up", "Wake up, Jarvis", "Jarvis wakeup")) {
            assertTrue(RoutineTrigger.matches(text), text)
        }
        for (text in listOf("", "Jarvis", "Hey Google", "wake up", "Heyjarvis is a band", RoutineTrigger.STARTER)) {
            assertFalse(RoutineTrigger.matches(text), text)
        }
    }

    @Test fun routineWakeClassificationAndWorthLogging() {
        val cases = listOf(
            Triple(home, "Hey Jarvis" to true, WakeOutcome.WOKE),
            Triple(home, "Hey Jarvis" to false, WakeOutcome.ACTIVE_OFF),
            Triple(home, "Front door motion" to true, WakeOutcome.NO_MATCH),
            Triple("com.whatsapp", "Hey Jarvis" to true, WakeOutcome.NOT_GOOGLE),
            Triple("com.google.android.gms", "Jarvis wake up" to true, WakeOutcome.WOKE),
        )
        for ((pkg, input, expected) in cases) {
            assertEquals(expected, RoutineWake.classify(pkg, input.first, input.second), "$pkg/$input")
        }
        assertTrue(RoutineWake.worthLogging(home, WakeOutcome.NO_MATCH))
        assertFalse(RoutineWake.worthLogging("com.whatsapp", WakeOutcome.NO_MATCH))
        assertFalse(RoutineWake.worthLogging("com.google.android.calendar", WakeOutcome.NO_MATCH))
        assertTrue(RoutineWake.worthLogging("com.whatsapp", WakeOutcome.WOKE))
    }

    @Test fun routineWakeLogCapCoalesceAndCodec() {
        var log = emptyList<WakeAttempt>()
        for (i in 1..25) log = RoutineWakeLog.add(log, WakeAttempt(i * 100_000L, home, WakeOutcome.WOKE))
        assertEquals(RoutineWakeLog.CAP, log.size)
        assertEquals(2_500_000L, log.first().atMs)

        var coalesced = emptyList<WakeAttempt>()
        repeat(3) { coalesced = RoutineWakeLog.add(coalesced, WakeAttempt(it * 1_000L, home, WakeOutcome.NO_MATCH)) }
        assertEquals(1, coalesced.size)
        assertEquals(3, coalesced.single().count)
        coalesced = RoutineWakeLog.add(coalesced, WakeAttempt(10_000, home, WakeOutcome.WOKE))
        coalesced = RoutineWakeLog.add(coalesced, WakeAttempt(11_000, home, WakeOutcome.NO_MATCH))
        assertEquals(3, coalesced.size)

        val encoded = RoutineWakeLog.encode(listOf(WakeAttempt(3, home, WakeOutcome.SKIPPED, "in a call | maybe\nline2")))
        assertEquals("in a call / maybe line2", RoutineWakeLog.decode(encoded).single().detail)
        assertEquals(emptyList(), RoutineWakeLog.decode("garbage\n1|x|NOPE|1|"))
    }

    @Test fun wakeActionPriorityTable() {
        val cases = listOf(
            Triple(false, false, false) to WakeAction.ENABLE_AND_WAKE,
            Triple(true, false, false) to WakeAction.WAKE,
            Triple(true, true, false) to WakeAction.SLEEP,
            Triple(false, true, false) to WakeAction.SLEEP,
            Triple(true, true, true) to WakeAction.STOP_CHAT,
            Triple(false, false, true) to WakeAction.STOP_CHAT,
        )
        for ((flags, expected) in cases) {
            assertEquals(expected, WakeAction.next(flags.first, flags.second, flags.third), flags.toString())
        }
        assertTrue(WakeAction.isAwake(awake = true, chatListening = false))
        assertTrue(WakeAction.isAwake(awake = false, chatListening = true))
        assertFalse(WakeAction.isAwake(awake = false, chatListening = false))
    }

    @Test fun wakeCheckVerdictsTable() {
        val start = 1_000_000L
        fun at(offset: Long, o: WakeOutcome) = WakeAttempt(start + offset, home, o)
        assertEquals(WakeCheck.Verdict.WOKE, WakeCheck.verdict(listOf(at(5_000, WakeOutcome.WOKE)), start, start + 6_000))
        assertEquals(WakeCheck.Verdict.WAITING, WakeCheck.verdict(listOf(at(-1, WakeOutcome.WOKE)), start, start + 1_000))
        assertEquals(WakeCheck.Verdict.WAITING, WakeCheck.verdict(emptyList(), start, start + WakeCheck.WAIT_MS - 1))
        assertEquals(WakeCheck.Verdict.NOTHING, WakeCheck.verdict(emptyList(), start, start + WakeCheck.WAIT_MS))
        assertEquals(WakeCheck.Verdict.WAITING, WakeCheck.verdict(listOf(at(2_000, WakeOutcome.NO_MATCH)), start, start + 10_000))
        assertEquals(WakeCheck.Verdict.NO_MATCH, WakeCheck.verdict(listOf(at(2_000, WakeOutcome.NO_MATCH)), start, start + WakeCheck.WAIT_MS))
        assertEquals(WakeCheck.Verdict.ACTIVE_OFF, WakeCheck.verdict(listOf(at(1_000, WakeOutcome.ACTIVE_OFF)), start, start + 2_000))
        assertEquals(WakeCheck.Verdict.WOKE, WakeCheck.verdict(listOf(at(1_000, WakeOutcome.NO_MATCH), at(9_000, WakeOutcome.WOKE)), start, start + 10_000))
    }
}
