package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 09/2.3: the names a model may pass for a screen, and what each means. */
class ScreensTest {
    @Test fun aNameIsReadTheWayAPersonSaysIt() {
        assertEquals(Screens.JOURNAL, Screens.parse("journal"))
        assertEquals(Screens.JOURNAL, Screens.parse("the Journal tab"))
        assertEquals(Screens.TODAY, Screens.parse("show me Today"))
        assertEquals(Screens.SETTINGS, Screens.parse("go to settings"))
        assertEquals(Screens.CHAT, Screens.parse("back to the chat"))
        assertEquals(Screens.CHAT, Screens.parse("Jarvis"))
    }

    @Test fun somethingElseIsNoScreen() {
        for (no in listOf("", "the moon", "wake", "   ", "open")) assertNull(Screens.parse(no), no)
    }

    @Test fun theChatIsTheAppsHomeAndTheOthersAreRoutes() {
        assertNull(Screens.route(Screens.CHAT))
        assertEquals("journal", Screens.route(Screens.JOURNAL))
        assertEquals(listOf("chat", "today", "para", "journal", "settings"), Screens.ALL)
        assertEquals("the journal", Screens.label(Screens.JOURNAL))
    }

    @Test fun everyScreenHasANameAndALabel() {
        for (s in Screens.ALL) assertEquals(s, Screens.parse(s), s)
        for (s in Screens.ALL) assert(Screens.label(s).isNotBlank())
    }
}
