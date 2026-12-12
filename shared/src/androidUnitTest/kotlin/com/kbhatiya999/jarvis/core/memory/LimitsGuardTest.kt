package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import dev.freellm.Limits

/** 12/2 and 12/3: every speaking limit is a setting that is off by default, and there is no hidden one in a constant; the Jarvis page has one Limits section. */
class LimitsGuardTest {
    private val shared = com.kbhatiya999.jarvis.core.CoachSources.of("src/commonMain/kotlin/com/kbhatiya999/jarvis/core")
    private val app = AppSources.kotlinDir
    private fun code(f: java.io.File) = f.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")

    @Test fun noLimitIsHiddenInAConstantAndTheRulesStartAsNone() {
        val wake = code(com.kbhatiya999.jarvis.core.CoachSources.file(shared, "memory/Wake.kt"))
        assertFalse("MIN_SPACING_MS" in wake, "the 10-minute spacing is gone; the only constant is the loop guard between wakes")
        assertFalse("enum class Talkativeness" in wake, "Rarely/Balanced/Often are gone")
        val rules = WakeRules(enabled = true, quietHours = false)
        assertEquals(0L, rules.minGapMs); assertEquals(0, rules.dailyCap); assertFalse(rules.isQuiet(3))
    }

    @Test fun theJarvisPageHasOneLimitsSectionWithTheWaitAndTheDailyLimit() {
        val page = code(AppSources.file("JarvisScreen.kt"))
        assertTrue("Group(\"Limits\")" in page)
        assertTrue("SettingRow(\"wait-between-talks\", vm)" in page && "SettingRow(\"daily-limit\", vm)" in page)
        val catalog = code(AppSources.file("SettingControls.kt"))
        assertTrue("SettingEntry(\"wait-between-talks\"" in catalog && "SettingEntry(\"daily-limit\"" in catalog)
    }
}
