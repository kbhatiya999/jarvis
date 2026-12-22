package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The words a Google Home routine's notification must carry to wake Jarvis: "Hey Google, hey Jarvis", and the earlier "Jarvis wake up". */
class RoutineTriggerTest {
    @Test fun heyJarvisWakesIt() {
        for (text in listOf("Hey Jarvis", "hey jarvis", "Hey, Jarvis!", "hey   jarvis", "Home: Hey Jarvis ran", "HEY JARVIS", RoutineTrigger.PHRASE)) assertTrue(RoutineTrigger.matches(text), text)
    }

    @Test fun theEarlierPhraseStillWorks() {
        for (text in listOf("Jarvis wake up", "Wake up, Jarvis", "jarvis: wake up", "Jarvis wakeup")) assertTrue(RoutineTrigger.matches(text), text)
    }

    @Test fun otherTextDoesNot() {
        for (text in listOf("", "Jarvis", "Hey Google", "hey there", "wake up", "Heyjarvis is a band", "Tony said hey to jarvis")) assertFalse(RoutineTrigger.matches(text), text)
        assertEquals("Hey Jarvis", RoutineTrigger.PHRASE)
    }

    /** 108/1.1 The words are written once: the starter is what is said after "Hey Google", the phrase is what the notification says. */
    @Test fun theStarterAndTheMessageAreSeparateAndTheStepsUseBoth() {
        assertEquals("Activate listener", RoutineTrigger.STARTER)
        assertEquals("Hey Google, activate listener", RoutineTrigger.spoken())
        val steps = RoutineTrigger.homeSteps()
        assertTrue(steps.size == 7)
        assertTrue(RoutineTrigger.STARTER in steps[1] && RoutineTrigger.STARTER in steps[2], "name and starter use the starter words")
        assertTrue(RoutineTrigger.spoken() in steps[2] && RoutineTrigger.spoken() in steps[5], "the spoken command is the same everywhere")
        assertTrue(RoutineTrigger.PHRASE in steps[3], "the notification message is the matched phrase")
        assertFalse(RoutineTrigger.matches(RoutineTrigger.STARTER), "saying the starter is not the notification text")
    }

    /** 108/1.1 The gate page names the spoken command from the one source, so it cannot drift from what the routine is made with. */
    @Test fun theGatePageSaysTheSameSpokenCommand() {
        for (need in listOf(SetupGate.Need.HEY_GOOGLE_ROUTINE, SetupGate.Need.NOTIFICATION_ACCESS)) assertTrue(RoutineTrigger.spoken() in need.title + need.why, need.name)
        assertTrue(RoutineTrigger.spoken() in SetupGate.Feature.ROUTINE_WAKE.title)
        for (need in SetupGate.Need.entries) assertFalse("hey jarvis" in (need.title + need.why).lowercase(), "${need.name} names a command that is not the spoken one")
    }
}
