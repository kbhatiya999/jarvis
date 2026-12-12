package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 47/3.2–47/3.3 Source guards for lean [ItemDetailScreen], nested `"item"` route, and clickable inspector navigation across the 4 screens. */
class ItemDetailGuardTest {
    private val appDir = AppSources.kotlinDir
    private fun app(name: String) =
        AppSources.file(name).readLines()
            .filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }
            .joinToString("\n")

    @Test
    fun itemDetailScreenUsesKitBlocksAndExcludesStructuralParaSurgery() {
        val src = app("ItemDetailScreen.kt")
        for (kit in listOf("Page(", "Block(", "Group(", "PrefRow(", "ChoiceChip(", "AppButton(", "Chip(")) {
            assertTrue(kit in src, "ItemDetailScreen uses $kit")
        }
        assertFalse(Regex("""(?<![A-Za-z])(Button|TextButton|OutlinedButton|IconButton)\(""").containsMatchIn(src), "no Material button")
        for (forbidden in listOf("ReorgRequest", "\"Convert\"", "\"Archive\"", "\"Move home\"", "\"Terminate\"", "\"Retire\"", "FreeLlm", "askModel", "notify(")) {
            assertFalse(forbidden in src, "ItemDetailScreen excludes $forbidden")
        }
        assertTrue("AppButton(\"In Structure\", ButtonKind.Open" in src, "In Structure uses ButtonKind.Open")
    }

    @Test
    fun mainActivityAndAllFourScreensWireItemInspector() {
        val main = app("MainActivity.kt")
        assertTrue("vm.screen == \"item\" -> ItemDetailScreen(vm)" in main)
        assertTrue("vm.openItem(" in app("ParaScreen.kt"))
        assertTrue("vm.openItem(" in app("ReviewScreen.kt"))
        assertTrue("vm.openItem(" in app("DayPlanScreen.kt"))
        assertTrue("vm.openItem(" in app("NowScreen.kt"))
    }
}
