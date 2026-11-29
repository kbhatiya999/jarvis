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
}
