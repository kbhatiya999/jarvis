package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 107/1.1 Payment mode rules. */
class PaymentModeTest {
    private val allOn = SetupGate.Facts(true, true, true, true, true, true, true, true, true)

    @Test fun noTimerByDefaultAndTheChoicesAre15And30() {
        assertEquals(listOf(15, 30), PaymentMode.timerChoices)
        assertEquals(0L, PaymentMode.untilMs(1_000, 0))
        assertEquals(1_000 + 15 * 60_000L, PaymentMode.untilMs(1_000, 15))
    }

    @Test fun plusThirtyExtendsWhatIsLeftOrStartsFromNow() {
        assertEquals(10_000 + 30 * 60_000L, PaymentMode.extended(0, 10_000))
        assertEquals(500_000 + 30 * 60_000L, PaymentMode.extended(500_000, 10_000))
        assertEquals(10_000 + 30 * 60_000L, PaymentMode.extended(5_000, 10_000))
    }

    @Test fun onlyAnOnModeWithARunOutTimerExpires() {
        assertTrue(PaymentMode.expired(true, 100, 100))
        assertFalse(PaymentMode.expired(true, 100, 99))
        assertFalse(PaymentMode.expired(true, 0, 1_000_000))
        assertFalse(PaymentMode.expired(false, 100, 200))
    }

    @Test fun listenModeRoundTrips() {
        for (m in ListenMode.entries) assertEquals(m, PaymentMode.decode(PaymentMode.encode(m)))
        assertEquals(ListenMode.OFF, PaymentMode.decode(null))
        assertEquals(ListenMode.OFF, PaymentMode.decode("nonsense"))
    }

    @Test fun listeningComesBackOnlyThroughTheGate() {
        assertEquals(PaymentMode.Restore(ListenMode.HYPER, emptyList()), PaymentMode.restore(ListenMode.HYPER, allOn))
        val noMic = PaymentMode.restore(ListenMode.ACTIVE, allOn.copy(microphone = false))
        assertEquals(ListenMode.OFF, noMic.mode)
        assertEquals(listOf(SetupGate.Need.MICROPHONE), noMic.missing)
        val noBattery = PaymentMode.restore(ListenMode.HYPER, allOn.copy(battery = false))
        assertEquals(ListenMode.OFF, noBattery.mode)
        assertEquals(listOf(SetupGate.Need.BATTERY), noBattery.missing)
        assertEquals(PaymentMode.Restore(ListenMode.OFF, emptyList()), PaymentMode.restore(ListenMode.OFF, allOn.copy(microphone = false)))
    }
}
