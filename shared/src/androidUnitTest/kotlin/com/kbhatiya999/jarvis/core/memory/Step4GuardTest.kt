package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 30/4.1 and 30/5.1 to 30/5.2 Source guards for the Android half of Steps 4 and 5: the platform fills the new signals, the unlock and the Home routine
 * reach the shared logic, and the setting that turns the calendar on asks for the permission rather than assuming it.
 */
class Step4GuardTest {
    private val app = AppSources.kotlinDir
    private fun text(name: String) = AppSources.file(name).readText()
    private val manifest get() = AppSources.manifest.readText()

    /** 86/1.3 The phone calendar is not read at all: no permission and no reader. */
    @Test fun theManifestAsksForNoCalendarPermission() {
        assertTrue("_CALENDAR" !in manifest, "the phone calendar is neither read nor written")
        assertTrue("BLUETOOTH_CONNECT" !in manifest, "the car signal reads the device name a free read can see")
    }

    @Test fun theProactiveHostFillsTheNewSenses() {
        val code = text("AndroidProactive.kt")
        for (f in listOf("asleep = ", "nextAlarmMs = ", "inUse = ", "car = ", "batteryLow = ")) assertTrue(f in code, "senses() fills $f")
        assertTrue("Presence.asleep(" in code && "Presence.batteryLow(" in code && "looksLikeCar" in code)
    }

    @Test fun theUnlockAndTheHomeRoutineReachTheSharedLogic() {
        val service = text("ActiveModeService.kt")
        assertTrue("memory.onUnlocked()" in service, "30/5.1 the unlock starts the morning")
        assertTrue("routineOpening()" in service, "30/5.2 the routine wake opens with the brief")
    }
}
