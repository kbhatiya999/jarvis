package com.kbhatiya999.jarvis.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 107/1.2 Feature gate. */
class FeatureGateTest {
    private val allOn = SetupGate.Facts(true, true, true, true, true, true, true, true, true)
    private val none = SetupGate.Facts(false, false, false, false, false, false, false, false, false)

    @Test fun allOnMeansEveryFeatureIsReady() {
        for (feature in SetupGate.Feature.entries) {
            assertTrue(SetupGate.gate(feature, allOn).isEmpty())
        }
        assertTrue(SetupGate.gateAll(allOn).values.all { it.isEmpty() })
    }

    @Test fun hyperModeAddsBatteryOverActiveMode() {
        assertEquals(setOf(SetupGate.Need.BATTERY), SetupGate.Feature.HYPER_MODE.needs - SetupGate.Feature.ACTIVE_MODE.needs)
        val noBattery = allOn.copy(battery = false)
        assertTrue(SetupGate.gate(SetupGate.Feature.ACTIVE_MODE, noBattery).isEmpty())
        assertEquals(listOf(SetupGate.Need.BATTERY), SetupGate.gate(SetupGate.Feature.HYPER_MODE, noBattery))
    }

    @Test fun missingNeedsComeInNeedDeclarationOrder() {
        assertEquals(
            listOf(SetupGate.Need.MICROPHONE, SetupGate.Need.NOTIFICATIONS, SetupGate.Need.BATTERY),
            SetupGate.gate(SetupGate.Feature.HYPER_MODE, none),
        )
        assertEquals(
            listOf(SetupGate.Need.NOTIFICATION_ACCESS, SetupGate.Need.GOOGLE_ASSISTANT, SetupGate.Need.GOOGLE_HOME),
            SetupGate.gate(SetupGate.Feature.ROUTINE_WAKE, none),
        )
        for (feature in SetupGate.Feature.entries) {
            assertEquals(SetupGate.Need.entries.filter { it in feature.needs }, SetupGate.gate(feature, none))
        }
    }

    @Test fun gateAlwaysChecksWithoutSetupGateFlag() {
        val noMic = allOn.copy(microphone = false)
        assertEquals(listOf(SetupGate.Need.MICROPHONE), SetupGate.gate(SetupGate.Feature.ACTIVE_MODE, noMic))
        assertEquals(listOf(SetupGate.Need.MICROPHONE), SetupGate.gate(SetupGate.Feature.HYPER_MODE, noMic))
    }

    @Test fun nextReturnsFirstMissingOrNull() {
        assertNull(SetupGate.next(SetupGate.Feature.HYPER_MODE, allOn))
        assertEquals(SetupGate.Need.MICROPHONE, SetupGate.next(SetupGate.Feature.HYPER_MODE, allOn.copy(microphone = false, battery = false)))
        assertEquals(SetupGate.Need.BATTERY, SetupGate.next(SetupGate.Feature.HYPER_MODE, allOn.copy(battery = false)))
    }

    @Test fun gateAllHasOneEntryPerFeature() {
        val result = SetupGate.gateAll(allOn.copy(notifications = false, accessibility = false))
        assertEquals(SetupGate.Feature.entries.size, result.size)
        assertEquals(SetupGate.Feature.entries.toSet(), result.keys)
        for (feature in SetupGate.Feature.entries) {
            assertEquals(SetupGate.gate(feature, allOn.copy(notifications = false, accessibility = false)), result[feature])
        }
    }

    @Test fun routineWakeIgnoresMicrophoneOff() {
        val noMic = allOn.copy(microphone = false)
        assertTrue(SetupGate.gate(SetupGate.Feature.ROUTINE_WAKE, noMic).isEmpty())
        assertNull(SetupGate.next(SetupGate.Feature.ROUTINE_WAKE, noMic))
    }
}
