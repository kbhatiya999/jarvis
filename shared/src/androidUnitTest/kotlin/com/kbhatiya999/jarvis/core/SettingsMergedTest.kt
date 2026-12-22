package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 110/1.2 The merged settings and their numbers. */
class SettingsMergedTest {
    @Test fun paceHasNoNoneAndGrowsWithTheLevel() {
        val p = SettingsMerged.Pace.entries
        assertEquals(3, p.size)
        for (x in p) assertTrue(x.dailyCap > 0 && x.cooldownSeconds > 0 && x.askPerDay > 0 && x.askPerGo > 0, x.key)
        assertTrue(p[0].dailyCap < p[1].dailyCap && p[1].dailyCap < p[2].dailyCap)
        assertTrue(p[0].cooldownSeconds > p[1].cooldownSeconds && p[1].cooldownSeconds > p[2].cooldownSeconds)
    }

    @Test fun anInstallThatNeverSetALimitIsReadAsOften() {
        assertEquals(SettingsMerged.Pace.OFTEN, SettingsMerged.Pace.nearest(0))
        assertEquals(SettingsMerged.Pace.RARELY, SettingsMerged.Pace.nearest(3))
        assertEquals(SettingsMerged.Pace.SOMETIMES, SettingsMerged.Pace.nearest(8))
        assertNotNull(SettingsMerged.Pace.of("rarely"))
    }

    @Test fun aCallAlwaysWaits() {
        for (s in SettingsMerged.SpeakAloud.entries) assertFalse(s.onCalls, s.key)
    }

    @Test fun speakAloudNearestKeepsTheOldMeaning() {
        assertEquals(SettingsMerged.SpeakAloud.ANYWHERE, SettingsMerged.SpeakAloud.nearest(speaker = true, locked = true))
        assertEquals(SettingsMerged.SpeakAloud.NOTIFICATIONS, SettingsMerged.SpeakAloud.nearest(speaker = false, locked = false))
        assertEquals(SettingsMerged.SpeakAloud.HEADPHONES, SettingsMerged.SpeakAloud.nearest(speaker = false, locked = true))
        assertFalse(SettingsMerged.SpeakAloud.NOTIFICATIONS.aloudAtAll)
    }

    @Test fun myDayDerivesTheRest() {
        val night = HourRange(23, 7)
        assertEquals(8, SettingsMerged.sleepHours(night))
        assertEquals(20, SettingsMerged.eveningHour(night))
        val ask = SettingsMerged.askRange(night, freeFrom = 18)
        assertEquals(18, ask.from)
        assertEquals(23, ask.to)
        assertEquals(SettingsMerged.DEFAULT_SLEEP_HOURS, SettingsMerged.sleepHours(HourRange(0, 0)), "quiet hours off still leaves a default sleep length")
    }
}
