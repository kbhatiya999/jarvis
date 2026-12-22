package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Core screen and sub-page name parsing for voice/model navigation. */
class ScreensTest {
    @Test fun parseScreenNamesRejectsUnknownAndAllRoundTrip() {
        val cases = listOf(
            "the Journal tab" to Screens.JOURNAL,
            "show me Now" to Screens.CALENDAR,
            "show me Today" to Screens.CALENDAR,
            "open plan" to Screens.REVIEW,
            "open para" to Screens.AREAS,
            "open lists" to Screens.LISTS,
            "go to settings" to Screens.SETTINGS,
            "Jarvis" to Screens.CHAT,
            "open item" to Screens.ITEM,
            "my goals" to Screens.HORIZONS,
            "the in-tray" to Screens.INTRAY,
            "" to null,
            "the moon" to null,
            "open" to null,
        )
        for ((input, expected) in cases) assertEquals(expected, Screens.parse(input), input)
        for (s in Screens.ALL) assertEquals(s, Screens.parse(s), s)
    }

    @Test fun parseSubPages() {
        val cases = listOf(
            "show my week" to (Screens.CALENDAR to "Week"),
            "calendar month" to (Screens.CALENDAR to "Month"),
            "what needs me" to (Screens.CALENDAR to Screens.NEEDS_YOU),
            "Thursday" to (Screens.CALENDAR to "Day:4"),
            "waiting for" to (Screens.LISTS to "Waiting"),
            "open projects" to (Screens.AREAS to "Projects"),
            "open the journal" to null,
        )
        for ((input, expected) in cases) assertEquals(expected, Screens.page(input), input)
    }
}
