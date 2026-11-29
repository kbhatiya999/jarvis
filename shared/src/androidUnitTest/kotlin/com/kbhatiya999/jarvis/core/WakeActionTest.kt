package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 09/2.8: one tap on the Wake button does the next sensible thing. */
class WakeActionTest {
    @Test fun itTurnsActiveModeOnAndWakesWhenItIsOff() {
        assertEquals(WakeAction.ENABLE_AND_WAKE, WakeAction.next(activeOn = false, awake = false, chatListening = false))
    }

    @Test fun itWakesWhenActiveModeIsOnAndJarvisIsIdle() {
        assertEquals(WakeAction.WAKE, WakeAction.next(activeOn = true, awake = false, chatListening = false))
    }

    @Test fun itPutsJarvisToSleepWhileAConversationIsGoing() {
        assertEquals(WakeAction.SLEEP, WakeAction.next(activeOn = true, awake = true, chatListening = false))
        assertEquals(WakeAction.SLEEP, WakeAction.next(activeOn = false, awake = true, chatListening = false), "awake wins over the switch")
    }

    @Test fun itStopsTheChatsOwnTalkFirst() {
        for (on in listOf(true, false)) for (awake in listOf(true, false)) assertEquals(WakeAction.STOP_CHAT, WakeAction.next(on, awake, chatListening = true))
    }

    @Test fun theButtonShowsAwakeForAConversationOrTheChatListening() {
        assertTrue(WakeAction.isAwake(awake = true, chatListening = false))
        assertTrue(WakeAction.isAwake(awake = false, chatListening = true))
        assertFalse(WakeAction.isAwake(awake = false, chatListening = false))
    }
}
