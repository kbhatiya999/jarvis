package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 30/4.1 and 30/5.1 to 30/5.2 Source guards for the Android half of Steps 4 and 5: the one new permission is the read-only calendar, the platform fills the new signals, the unlock and the Home routine
 * reach the shared logic, and the setting that turns the calendar on asks for the permission rather than assuming it.
 */
class Step4GuardTest {
    private val app = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private fun text(name: String) = java.io.File(app, name).readText()
    private val manifest get() = java.io.File("../app/src/main/AndroidManifest.xml").readText()

    /** 30/4.1 Only the read permission is declared; nothing here writes the calendar, and no Bluetooth permission is added for the car signal. */
    @Test fun theManifestAsksForTheCalendarReadOnly() {
        assertTrue("android.permission.READ_CALENDAR" in manifest)
        assertTrue("WRITE_CALENDAR" !in manifest, "the calendar is never written")
        assertTrue("BLUETOOTH_CONNECT" !in manifest, "the car signal reads the device name a free read can see")
    }

    @Test fun theCalendarReaderOnlyReadsAndChecksThePermission() {
        val code = text("AndroidCalendar.kt")
        assertTrue("CalendarContract.Instances" in code && "READ_CALENDAR" in code)
        for (write in listOf(".insert(", ".update(", ".delete(", "ContentValues", "WRITE_CALENDAR", "notify(")) assertTrue(write !in code, "AndroidCalendar must not use $write")
    }

    @Test fun theProactiveHostFillsTheNewSenses() {
        val code = text("AndroidProactive.kt")
        for (f in listOf("asleep = ", "nextAlarmMs = ", "inUse = ", "car = ", "calendarOn = ", "inMeeting = ", "batteryLow = ")) assertTrue(f in code, "senses() fills $f")
        assertTrue("Presence.asleep(" in code && "Presence.inMeeting(" in code && "Presence.batteryLow(" in code && "looksLikeCar" in code)
    }

    @Test fun theUnlockAndTheHomeRoutineReachTheSharedLogic() {
        val service = text("ActiveModeService.kt")
        assertTrue("memory.onUnlocked()" in service, "30/5.1 the unlock starts the morning")
        assertTrue("routineOpening()" in service, "30/5.2 the routine wake opens with the brief")
    }

    @Test fun theMeetingSettingAsksForThePermission() {
        val code = text("SettingControls.kt")
        assertTrue("meeting-signal" in code && "Manifest.permission.READ_CALENDAR" in code && "meetingSignal" in code)
    }
}
