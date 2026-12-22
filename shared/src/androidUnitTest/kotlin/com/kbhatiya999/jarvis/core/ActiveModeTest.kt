package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Core ActiveMode rules: cooldown, quiet hours, API key gate, call safety, hyper mode, and wake-word debounce. */
class ActiveModeTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform = jarvis.platform as FakePlatform
    private val active = jarvis.active

    private fun reset() {
        jarvis.saveApiKey("test-key")
        active.cooldownSeconds = 600
        active.quietHours = true
        active.lastPromptAt = 0
    }

    @Test fun cooldownQuietHoursAndApiKeyGate() {
        reset()
        assertTrue(active.allowed(hour = 12))
        active.markSpoke()
        assertFalse(active.allowed(hour = 12))
        assertTrue(active.allowed(hour = 12, ignoreCooldown = true))
        platform.now += 599_000
        assertFalse(active.allowed(hour = 12))
        platform.now += 1_000
        assertTrue(active.allowed(hour = 12))

        val store = platform.store("jarvis_active") as MemStore
        store.map.remove("quiet_ranges")
        assertFalse(active.allowed(hour = 23))
        assertFalse(active.allowed(hour = 6))
        assertTrue(active.allowed(hour = 7))
        active.quietRanges = listOf(HourRange(9, 9), HourRange(13, 15), HourRange(18, 0))
        assertEquals(listOf(HourRange(13, 15), HourRange(18, 0)), active.quietRanges, "same start/end dropped")
        assertTrue(active.allowed(hour = 9))
        assertFalse(active.allowed(hour = 14))
        assertFalse(active.allowed(hour = 21))
        active.quietHours = false
        assertTrue(active.allowed(hour = 14))
        active.quietHours = true
        active.quietRanges = emptyList()
        assertTrue(active.allowed(hour = 2))
        store.map.remove("quiet_ranges")

        jarvis.saveApiKey("")
        assertFalse(active.allowed(hour = 12))
    }

    @Test fun hourRangeParseRejectsDamageAndWraps() {
        assertEquals("23-7;13-15", HourRange.format(listOf(HourRange(23, 7), HourRange(13, 15))))
        assertEquals(listOf(HourRange(23, 7), HourRange(13, 15)), HourRange.parse("23-7;13-15"))
        assertEquals(emptyList(), HourRange.parse("-"))
        assertEquals(null, HourRange.parse(null))
        assertEquals(null, HourRange.parse("late"))
        assertEquals(HourRange(1, 0), HourRange.parse("25-24")!!.single())
    }

    @Test fun callAlwaysWaitsAndWakePauseRules() {
        assertFalse(active.speakOnCalls, "a call is never spoken over")
        active.quietHours = true
        active.wakePauseAtNight = true
        active.wakeMinBattery = 20
        assertEquals(null, active.wakePauseReason(12, 80, charging = false, batterySaver = false))
        assertEquals("quiet hours", active.wakePauseReason(23, 80, charging = false, batterySaver = false))
        assertEquals("battery below 20%", active.wakePauseReason(12, 19, charging = false, batterySaver = false))
        assertEquals("Battery Saver is on", active.wakePauseReason(12, 80, charging = false, batterySaver = true))
        assertEquals(null, active.wakePauseReason(2, 5, charging = true, batterySaver = true), "charging always listens")
    }

    @Test fun hyperModeListensAlwaysAndModeCycle() {
        active.wakeMode = ActiveMode.WAKE_CONVERSATION
        active.wakePauseAtNight = true
        active.wakeMinBattery = 20
        active.hyper = true
        try {
            assertTrue(active.listensAlways)
            assertEquals(null, active.wakePauseReason(23, 5, charging = false, batterySaver = true))
        } finally {
            active.hyper = false
            active.wakePauseAtNight = false
            active.wakeMinBattery = 0
        }
        assertEquals(ListenMode.ACTIVE, ListenMode.OFF.next())
        assertEquals(ListenMode.HYPER, ListenMode.ACTIVE.next())
        assertEquals(ListenMode.OFF, ListenMode.HYPER.next())
        assertEquals(ListenMode.OFF, ListenMode.of(running = false, hyper = true))
        assertEquals(ListenMode.HYPER, ListenMode.of(running = true, hyper = true))
    }

    @Test fun wakesOnNameDebounceAndSessionGuard() {
        try {
            active.wakeMode = ActiveMode.WAKE_CONVERSATION
            active.hyper = false
            assertFalse(active.wakesOnName(100_000L, 0L, sessionOpen = false))
            active.hyper = true
            assertTrue(active.wakesOnName(100_000L, 0L, sessionOpen = false))
            assertFalse(active.wakesOnName(105_000L, 100_000L, sessionOpen = false))
            assertTrue(active.wakesOnName(110_001L, 100_000L, sessionOpen = false))
            assertFalse(active.wakesOnName(500_000L, 0L, sessionOpen = true))
            active.hyper = false
            active.wakeMode = ActiveMode.WAKE_ALWAYS
            assertTrue(active.wakesOnName(100_000L, 0L, sessionOpen = false))
        } finally {
            active.hyper = false
            active.wakeMode = ActiveMode.WAKE_CONVERSATION
        }
    }
}
