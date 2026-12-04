package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActiveModeTest {
    // Jarvis is one instance per process: use its platform's clock.
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform = jarvis.platform as FakePlatform
    private val active = jarvis.active

    private fun reset() {
        jarvis.saveApiKey("test-key")
        active.cooldownSeconds = 600
        active.quietHours = true
        active.lastPromptAt = 0
    }

    @Test
    fun defaults() {
        // 12/2.1: no wait between talks by default. 30/5.1: quiet hours are on by default (23:00 to 07:00) and so is the evening wrap, at 20:30.
        val store = platform.store("jarvis_active") as MemStore
        val saved = store.map.toMap()
        store.map.clear()
        assertFalse(active.enabled)
        assertFalse(active.hasSettings)
        assertEquals(0, active.cooldownSeconds)
        assertTrue(active.quietHours)
        // What the user picked as defaults: listen 5 s after Jarvis finishes, also on the lock screen, no interrupting.
        assertEquals(20, active.listenSeconds)
        assertTrue(active.speakWhenLocked)
        assertFalse(active.interruptible)
        assertEquals(ActiveMode.INTERRUPT_NAME, active.interruptMode)
        assertEquals(ActiveMode.WAKE_CONVERSATION, active.wakeMode)
        assertTrue(active.wakePauseAtNight)
        assertEquals(20, active.wakeMinBattery)
        assertTrue(active.chimes)
        // The Jarvis page's rules start the way the design says: speaker fine, private things only with headphones, a notification when it cannot speak, a morning brief and an evening wrap.
        assertTrue(active.speakWithoutHeadphones); assertEquals(ActiveMode.PRIVATE_HEADPHONES, active.privateAloud); assertEquals(ActiveMode.CANNOT_NOTIFY, active.ifCannotSpeak)
        assertTrue(active.morningPlan); assertTrue(active.eveningLookBack); assertEquals(20, active.eveningHour); assertEquals(30, active.eveningMinute)
        store.map.putAll(saved)
    }

    @Test
    fun cooldown() {
        reset()
        assertTrue(active.allowed(hour = 12))
        active.markSpoke()
        assertFalse(active.allowed(hour = 12))
        assertTrue(active.allowed(hour = 12, ignoreCooldown = true))
        platform.now += 599_000
        assertFalse(active.allowed(hour = 12))
        platform.now += 1_000
        assertTrue(active.allowed(hour = 12))
    }

    @Test
    fun quietHours() {
        reset()
        assertFalse(active.allowed(hour = 23))
        assertFalse(active.allowed(hour = 6))
        assertTrue(active.allowed(hour = 7))
        active.quietHours = false
        assertTrue(active.allowed(hour = 2))
    }

    @Test
    fun quietHoursAreAListOfRangesStartingWithTheOldNight() {
        reset()
        val store = platform.store("jarvis_active") as MemStore
        store.map.remove("quiet_ranges")
        assertEquals(listOf(HourRange(23, 7)), active.quietRanges, "until chosen, quiet hours are what they always were")

        active.quietRanges = listOf(HourRange(23, 7), HourRange(13, 15), HourRange(18, 0))
        assertEquals(listOf(HourRange(23, 7), HourRange(13, 15), HourRange(18, 0)), active.quietRanges, "kept, in order")
        for (quiet in listOf(23, 0, 6, 13, 14, 18, 21)) assertFalse(active.allowed(hour = quiet), "$quiet is inside a range")
        for (open in listOf(7, 12, 15, 17)) assertTrue(active.allowed(hour = open), "$open is outside every range")

        active.quietHours = false
        assertTrue(active.allowed(hour = 13), "the switch turns every range off at once")
        active.quietHours = true

        active.quietRanges = emptyList()
        assertEquals(emptyList(), active.quietRanges, "an empty list is a choice: nothing is quiet")
        assertTrue(active.allowed(hour = 2))
        store.map.remove("quiet_ranges")
    }

    @Test
    fun aRangeWithTheSameStartAndEndCoversNothing() {
        reset()
        active.quietRanges = listOf(HourRange(9, 9), HourRange(12, 13))
        assertEquals(listOf(HourRange(12, 13)), active.quietRanges, "an empty range is not kept, so half an edit never silences the day")
        assertTrue(active.allowed(hour = 9))
        (platform.store("jarvis_active") as MemStore).map.remove("quiet_ranges")
    }

    @Test
    fun rangesAreStoredAndReadBackAndDamageIsIgnored() {
        assertEquals("23-7;13-15", HourRange.format(listOf(HourRange(23, 7), HourRange(13, 15))))
        assertEquals(listOf(HourRange(23, 7), HourRange(13, 15)), HourRange.parse("23-7;13-15"))
        assertEquals(emptyList(), HourRange.parse("-"))
        assertEquals(null, HourRange.parse(null)); assertEquals(null, HourRange.parse("late"))
        assertEquals(HourRange(1, 0), HourRange.parse("25-24")!!.single(), "hours wrap into the day")
        assertEquals("11 pm to 7 am, noon to 1 pm", HourRange.describe(listOf(HourRange(23, 7), HourRange(12, 13), HourRange(5, 5))))
        assertEquals("no quiet hours", HourRange.describe(emptyList()))
        assertEquals("6 pm to midnight", HourRange(18, 0).label())
    }

    @Test
    fun jarvisSpeaksDuringCallsUnlessToldNotTo() {
        val store = platform.store("jarvis_active") as MemStore
        store.map.remove("speak_on_calls")
        assertTrue(active.speakOnCalls, "a call is not a reason to stay silent by default")
        active.speakOnCalls = false
        assertFalse(active.speakOnCalls)
        active.speakOnCalls = true
        store.map.remove("speak_on_calls")
    }

    @Test
    fun needsApiKey() {
        reset()
        jarvis.saveApiKey("")
        assertFalse(active.allowed(hour = 12))
    }

    @Test
    fun promptWithoutListening() {
        reset()
        assertContains(active.appOpenedPrompt("Instagram", "9:00 AM", canListen = false), "don't ask questions")
        assertContains(active.appOpenedPrompt("Instagram", "9:00 AM"), "converse naturally")
    }

    @Test
    fun voiceCommandsRestToSaveBattery() {
        active.wakePauseAtNight = true
        active.wakeMinBattery = 20
        assertEquals(null, active.wakePauseReason(hour = 12, batteryPercent = 80, charging = false, batterySaver = false))
        assertEquals("quiet hours", active.wakePauseReason(23, 80, charging = false, batterySaver = false))
        assertEquals("battery below 20%", active.wakePauseReason(12, 19, charging = false, batterySaver = false))
        assertEquals("Battery Saver is on", active.wakePauseReason(12, 80, charging = false, batterySaver = true))
        // Charging always listens.
        assertEquals(null, active.wakePauseReason(2, 5, charging = true, batterySaver = true))
        active.wakePauseAtNight = false
        active.wakeMinBattery = 0
        assertEquals(null, active.wakePauseReason(2, 5, charging = false, batterySaver = false))
    }

    // ---- 10/5: hyper mode

    @Test
    fun hyperIsOffByDefaultAndListensAllTheTimeWithNoRests() {
        assertFalse(active.hyper, "off until the person turns it on")
        active.wakeMode = ActiveMode.WAKE_CONVERSATION
        assertFalse(active.listensAlways)
        active.wakePauseAtNight = true
        active.wakeMinBattery = 20
        assertEquals("quiet hours", active.wakePauseReason(23, 80, charging = false, batterySaver = false), "active mode still rests")
        active.hyper = true
        assertTrue(active.listensAlways, "hyper listens all the time whatever the voice-command setting says")
        assertEquals(null, active.wakePauseReason(23, 5, charging = false, batterySaver = true), "no battery, Battery Saver or quiet-hour rests in hyper")
        active.hyper = false
        active.wakePauseAtNight = false
        active.wakeMinBattery = 0
    }

    @Test
    fun theModeIconCyclesOffActiveHyperOffAndHyperOnlyCountsWhileTheServiceRuns() {
        assertEquals(ListenMode.ACTIVE, ListenMode.OFF.next())
        assertEquals(ListenMode.HYPER, ListenMode.ACTIVE.next())
        assertEquals(ListenMode.OFF, ListenMode.HYPER.next())
        assertEquals(ListenMode.OFF, ListenMode.of(running = false, hyper = true), "a stopped service is off, whatever was saved")
        assertEquals(ListenMode.ACTIVE, ListenMode.of(running = true, hyper = false))
        assertEquals(ListenMode.HYPER, ListenMode.of(running = true, hyper = true))
    }

    // ---- 11/1.1: the name wakes Jarvis in hyper

    @Test
    fun theNameWakesJarvisInHyperAndWhenVoiceCommandsAreAlwaysButNotOtherwise() {
        active.wakeMode = ActiveMode.WAKE_CONVERSATION
        active.hyper = false
        assertFalse(active.wakesOnName(100_000L, 0L, sessionOpen = false), "only while talking: the name does not wake it")
        assertContains(active.nameIgnoredReason(100_000L, 0L, false).orEmpty(), "only while talking")
        active.hyper = true
        assertTrue(active.wakesOnName(100_000L, 0L, sessionOpen = false), "hyper: the name wakes it, whatever the voice-command setting says (the bug on the phone)")
        assertEquals(null, active.nameIgnoredReason(100_000L, 0L, false))
        active.hyper = false
        active.wakeMode = ActiveMode.WAKE_ALWAYS
        assertTrue(active.wakesOnName(100_000L, 0L, sessionOpen = false), "always: unchanged")
        active.wakeMode = ActiveMode.WAKE_CONVERSATION
    }

    @Test
    fun theNameDoesNotWakeTwiceWithinTenSecondsOrDuringAConversation() {
        active.hyper = true
        assertFalse(active.wakesOnName(105_000L, 100_000L, false), "five seconds after the last wake")
        assertContains(active.nameIgnoredReason(105_000L, 100_000L, false).orEmpty(), "seconds since the last wake")
        assertTrue(active.wakesOnName(110_001L, 100_000L, false), "just over ten seconds")
        assertFalse(active.wakesOnName(500_000L, 0L, sessionOpen = true), "a conversation is going")
        assertContains(active.nameIgnoredReason(500_000L, 0L, true).orEmpty(), "already going")
        active.hyper = false
    }

    /** 12/2.2: reset everyone: the first run puts every limit to none, a later choice stays. */
    @Test
    fun theLimitsAreResetOnceAndLaterChoicesStay() {
        val store = platform.store("jarvis_active") as MemStore
        val saved = store.map.toMap()
        store.map.clear()
        active.cooldownSeconds = 1800; active.quietHours = true
        assertTrue(active.resetLimitsOnce())
        assertEquals(0, active.cooldownSeconds); assertFalse(active.quietHours)
        active.quietHours = true
        assertFalse(active.resetLimitsOnce(), "it runs once")
        assertTrue(active.quietHours, "what the person chose after stays")
        store.map.clear(); store.map.putAll(saved)
    }
}
