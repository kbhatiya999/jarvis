package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core merged settings rules: pace progression, call safety, speak-aloud mapping, and day derivation. */
class SettingsMergedTest {
    @Test fun paceOrderingNearestAndCallAlwaysWaits() {
        val p = SettingsMerged.Pace.entries
        assertEquals(3, p.size)
        assertTrue(p[0].dailyCap < p[1].dailyCap && p[1].dailyCap < p[2].dailyCap)
        assertTrue(p[0].cooldownSeconds > p[1].cooldownSeconds && p[1].cooldownSeconds > p[2].cooldownSeconds)
        assertEquals(SettingsMerged.Pace.OFTEN, SettingsMerged.Pace.nearest(0))
        assertEquals(SettingsMerged.Pace.RARELY, SettingsMerged.Pace.nearest(3))
        assertEquals(SettingsMerged.Pace.SOMETIMES, SettingsMerged.Pace.nearest(8))
        for (s in SettingsMerged.SpeakAloud.entries) assertFalse(s.onCalls, s.key)
    }

    @Test fun speakAloudNearestAndMyDayDerivesRanges() {
        assertEquals(SettingsMerged.SpeakAloud.ANYWHERE, SettingsMerged.SpeakAloud.nearest(speaker = true, locked = true))
        assertEquals(SettingsMerged.SpeakAloud.NOTIFICATIONS, SettingsMerged.SpeakAloud.nearest(speaker = false, locked = false))
        assertEquals(SettingsMerged.SpeakAloud.HEADPHONES, SettingsMerged.SpeakAloud.nearest(speaker = false, locked = true))
        assertFalse(SettingsMerged.SpeakAloud.NOTIFICATIONS.aloudAtAll)

        val night = HourRange(23, 7)
        assertEquals(8, SettingsMerged.sleepHours(night))
        assertEquals(20, SettingsMerged.eveningHour(night))
        assertEquals(18 to 23, SettingsMerged.askRange(night, freeFrom = 18).let { it.from to it.to })
        assertEquals(SettingsMerged.DEFAULT_SLEEP_HOURS, SettingsMerged.sleepHours(HourRange(0, 0)))
    }

    /** 129/1.1 Regression: all quiet ranges count when deriving the primary stretch (not only the first). */
    @Test fun primaryQuietMergesAndPrefersOvernightOverEarlierDayRange() {
        // Nap listed before night sleep: night sleep wins for evening/sleep/ask derivation.
        val napFirst = listOf(HourRange(13, 15), HourRange(23, 7))
        val primary = SettingsMerged.primaryQuiet(napFirst)
        assertEquals(HourRange(23, 7), primary)
        assertEquals(20, SettingsMerged.eveningHour(primary))
        assertEquals(8, SettingsMerged.sleepHours(primary))
        assertEquals(18 to 23, SettingsMerged.askRange(primary, freeFrom = 18).let { it.from to it.to })

        // Adjacent ranges spanning midnight merge into one stretch.
        val splitNight = listOf(HourRange(22, 2), HourRange(2, 7))
        assertEquals(HourRange(22, 7), SettingsMerged.primaryQuiet(splitNight))
        assertEquals(9, SettingsMerged.sleepHours(SettingsMerged.primaryQuiet(splitNight)))
        assertEquals(19, SettingsMerged.eveningHour(SettingsMerged.primaryQuiet(splitNight)))

        // Empty or full-day returns empty sentinel.
        assertEquals(HourRange(0, 0), SettingsMerged.primaryQuiet(emptyList()))
        assertEquals(HourRange(0, 0), SettingsMerged.primaryQuiet(listOf(HourRange(0, 12), HourRange(12, 0))))
    }
}
