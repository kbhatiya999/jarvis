package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core feature and setup gate rules. */
class FeatureGateTest {
    private val allOn = SetupGate.Facts(true, true, true, true, true, true, true, true, true)
    private val none = SetupGate.Facts(false, false, false, false, false, false, false, false, false)

    @Test fun featureGateChecksMissingNeedsInOrder() {
        for (feature in SetupGate.Feature.entries) {
            assertTrue(SetupGate.gate(feature, allOn).isEmpty())
            assertEquals(SetupGate.Need.entries.filter { it in feature.needs }, SetupGate.gate(feature, none))
        }
        val noBattery = allOn.copy(battery = false)
        assertTrue(SetupGate.gate(SetupGate.Feature.ACTIVE_MODE, noBattery).isEmpty())
        assertEquals(listOf(SetupGate.Need.BATTERY), SetupGate.gate(SetupGate.Feature.HYPER_MODE, noBattery))
        assertEquals(SetupGate.Need.MICROPHONE, SetupGate.next(SetupGate.Feature.HYPER_MODE, allOn.copy(microphone = false, battery = false)))
        assertNull(SetupGate.next(SetupGate.Feature.ROUTINE_WAKE, allOn.copy(microphone = false)))
        assertEquals(SetupGate.Feature.entries.toSet(), SetupGate.gateAll(noBattery).keys)
    }

    @Test fun setupGateFlagAndMissingOrder() {
        assertTrue(SetupGate.missing(true, allOn).isEmpty())
        assertEquals(listOf(SetupGate.Need.NOTIFICATION_ACCESS), SetupGate.missing(true, allOn.copy(notificationAccess = false)))
        assertEquals(SetupGate.Need.entries, SetupGate.missing(true, none))
        assertTrue(SetupGate.missing(false, allOn.copy(microphone = false, routineWoke = false)).isEmpty())
    }
}
