package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 34/1.2 to 34/1.4: the Gemini tab is a tab of the bar with a badge from the shared decision, its screen is made of kit pieces only, nothing opens a link by itself, and Reconnect goes through the existing
 * Gemini helper (13/4.3) instead of a new automation.
 */
class GeminiTabGuardTest {
    private val dir = java.io.File("../app/src/main/java/com/kbhatiya999/jarvis")
    private fun code(name: String) = java.io.File(dir, name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") }.joinToString("\n")

    @Test fun theBarHasAGeminiTabWithABadgeAndMainRoutesIt() {
        val kit = code("UiKit.kt")
        assertTrue("BarTab(\"gemini\", \"Gemini\", GeminiIcon, selected, onSelect, badge = geminiBadge)" in kit)
        val main = code("MainActivity.kt")
        assertTrue("vm.screen == \"gemini\" -> GeminiTabScreen(vm)" in main && "geminiBadge = geminiTabBadge(vm)" in main && "\"gemini\" -> \"gemini\"" in main)
        assertTrue("vm.screen == \"gemini\" ||" in main, "a top-level screen: the bar stays")
    }

    @Test fun theBadgeAndTheStatusComeFromTheSharedDecisionAndTheScreenUsesTheKitAndNoAutoOpen() {
        val tab = code("GeminiTabScreen.kt")
        assertTrue("SkillUpdate.status(" in tab && "SkillUpdate.updateWaiting(" in tab && "SkillUpdate.steps(" in tab)
        assertTrue("GeminiLink(GeminiPage.SKILLS" in tab && "vm.open(\"gemini-skill\"" in tab, "the existing skill page and links are reused")
        for (bad in listOf("startActivity", "openInBrowser", "Intent(", "OutlinedButton(", " Button(")) assertFalse(bad in tab, "no $bad: links open on a tap through the kit, buttons are AppButton")
    }

    @Test fun reconnectUsesTheExistingWebHelperAndTypesAtJarvisBrief() {
        assertTrue("memory.reconnectJarvisMemory()" in code("GeminiTabScreen.kt"))
        val hand = code("GeminiHandOff.kt")
        assertTrue("override fun sendOnWeb(" in hand && "forceSend = true" in hand && "armWeb(prompt, forceSend)" in hand, "the same armWeb and GeminiAccountWatcher steps, with send forced")
        assertFalse("AccessibilityNodeInfo" in code("GeminiTabScreen.kt"), "no new automation")
        val memory = java.io.File("../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt").readText()
        assertTrue("host.sendOnWeb(SkillUpdate.RECONNECT_REQUEST)" in memory && "settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(SkillUpdate.RECONNECT_REQUEST)" in memory)
    }
}
