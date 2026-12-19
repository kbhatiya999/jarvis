package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 09/2.3: the names a model may pass for a screen, and what each means. */
class ScreensTest {
    @Test fun aNameIsReadTheWayAPersonSaysIt() {
        assertEquals(Screens.JOURNAL, Screens.parse("journal"))
        assertEquals(Screens.JOURNAL, Screens.parse("the Journal tab"))
        assertEquals(Screens.CALENDAR, Screens.parse("show me Now"))
        assertEquals(Screens.CALENDAR, Screens.parse("show me Today"))
        assertEquals(Screens.REVIEW, Screens.parse("open plan"))
        assertEquals(Screens.AREAS, Screens.parse("open para"))
        assertEquals(Screens.LISTS, Screens.parse("open lists"))
        assertEquals(Screens.REVIEW, Screens.parse("open Review"))
        assertEquals(Screens.SETTINGS, Screens.parse("go to settings"))
        assertEquals(Screens.CHAT, Screens.parse("back to the chat"))
        assertEquals(Screens.CHAT, Screens.parse("Jarvis"))
    }

    @Test fun somethingElseIsNoScreen() {
        for (no in listOf("", "the moon", "wake", "   ", "open")) assertNull(Screens.parse(no), no)
    }

    @Test fun everyDeclaredScreenMapsDirectlyToARoute() {
        assertEquals("chat", Screens.route(Screens.CHAT))
        assertEquals("journal", Screens.route(Screens.JOURNAL))
        assertEquals(listOf("calendar", "lists", "areas", "chat", "review", "journal", "settings", "help", "horizons", "intray"), Screens.ALL)
        assertEquals("the journal", Screens.label(Screens.JOURNAL))
        assertEquals("item", Screens.ITEM)
        assertEquals("item", Screens.route(Screens.ITEM))
        assertEquals("Item", Screens.label(Screens.ITEM))
        assertTrue(Screens.ITEM !in Screens.ALL)
        assertEquals(Screens.ITEM, Screens.parse("open item"))
        assertEquals("t1", ScreenRequest(Screens.ITEM, 1L, "t1").itemId)
    }

    @Test fun everyScreenHasANameAndALabel() {
        for (s in Screens.ALL) assertEquals(s, Screens.parse(s), s)
        for (s in Screens.ALL) assert(Screens.label(s).isNotBlank())
    }

    /** 90/4.1 Pages inside a screen, the way a person asks for them. */
    @Test fun aPageIsFoundInsideItsScreen() {
        assertEquals(Screens.CALENDAR to "Week", Screens.page("show my week"))
        assertEquals(Screens.CALENDAR to "Month", Screens.page("calendar month"))
        assertEquals(Screens.CALENDAR to Screens.NEEDS_YOU, Screens.page("what needs me"))
        assertEquals(Screens.CALENDAR to "Day:4", Screens.page("Thursday"))
        assertEquals(Screens.LISTS to "Waiting", Screens.page("waiting for"))
        assertEquals(Screens.AREAS to "Projects", Screens.page("open projects"))
        assertEquals(Screens.HORIZONS, Screens.parse("my goals"))
        assertEquals(Screens.INTRAY, Screens.parse("the in-tray"))
        assertNull(Screens.page("open the journal"))
        assertEquals("Thursday", Screens.pageLabel("Day:4"))
        assertEquals("Week", Screens.pageLabel("Week"))
    }
}
