package com.kbhatiya999.jarvis.core.memory

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 120/1.1 (G3) Guard test keeping [UserPreferences] within the owner-approved field budget
 * (13 choices across 15 fields: quiet hours has on/off + ranges, weekly review has day + time).
 *
 * If a change wants to add a preference, justify why it cannot be derived from existing choices first.
 */
class PreferencesDietGuardTest {
    @Test fun userPreferencesStaysWithinApprovedFieldLimit() {
        val file = File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/UserPreferences.kt")
        assertTrue(file.exists(), "UserPreferences.kt must exist")
        val ctor = file.readText()
            .substringAfter("data class UserPreferences(")
            .substringBefore(")")
        val fields = Regex("""\bval\s+(\w+)\s*:""").findAll(ctor).map { it.groupValues[1] }.toList()
        assertEquals(
            UserPreferences.MAX_FIELDS,
            fields.size,
            "UserPreferences has ${fields.size} fields ($fields); limit is ${UserPreferences.MAX_FIELDS}",
        )
    }

    @Test fun settingsDefaultsAndAppStateStoreExist() {
        val defaults = File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/SettingsDefaults.kt")
        val state = File("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/AppStateStore.kt")
        assertTrue(defaults.exists(), "SettingsDefaults.kt must exist (G1)")
        assertTrue(state.exists(), "AppStateStore.kt must exist (G2)")
        val stateSrc = state.readText()
        // Storage keys that must never be renamed or dropped (Payment pause snapshot + already-reminded marks)
        for (key in listOf(
            "payment_until",
            "payment_saved_listen",
            "payment_over_pending",
            "morning_day",
            "morning_pending_until",
            "waiting_raised",
            "band_end_key",
            "daily_notice_day",
            "neglect_start",
            "neglect_sent",
            "neglect_sent_at",
            "last_prompt_at",
        )) {
            assertTrue("\"$key\"" in stateSrc, "AppStateStore must preserve storage key \"$key\"")
        }
    }
}
