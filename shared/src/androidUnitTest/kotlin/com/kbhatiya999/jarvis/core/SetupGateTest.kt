package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 104/1.1 + 104/1.2 Finish setup gate. */
class SetupGateTest {
    private val allOn = SetupGate.Facts(true, true, true, true, true, true, true, true, true)

    @Test fun nothingMissingMeansNoPage() {
        assertTrue(SetupGate.missing(true, allOn).isEmpty())
    }

    @Test fun theMotoCaseIsCaught() {
        assertEquals(listOf(SetupGate.Need.NOTIFICATION_ACCESS), SetupGate.missing(true, allOn.copy(notificationAccess = false)))
    }

    @Test fun missingOnesComeInTheAskingOrder() {
        val none = SetupGate.Facts(false, false, false, false, false, false, false, false, false)
        assertEquals(SetupGate.Need.entries, SetupGate.missing(true, none))
    }

    @Test fun theGoogleSideIsPartOfSetup() {
        val needs = SetupGate.missing(true, allOn.copy(assistantApp = false, homeApp = false, geminiHomeConfirmed = false, routineWoke = false))
        assertEquals(listOf(SetupGate.Need.GOOGLE_ASSISTANT, SetupGate.Need.GOOGLE_HOME, SetupGate.Need.GEMINI_HOME_LINK, SetupGate.Need.HEY_GOOGLE_ROUTINE), needs)
    }

    @Test fun theFlagTurnsThePageOff() {
        assertTrue(SetupGate.missing(false, allOn.copy(microphone = false, routineWoke = false)).isEmpty())
    }
}
