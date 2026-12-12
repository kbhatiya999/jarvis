package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 34/1.2 to 34/1.4: the Gemini tab is a tab of the bar with a badge from the shared decision, its screen is made of kit pieces only, nothing opens a link by itself, and Reconnect goes through the existing
 * Gemini helper (13/4.3) instead of a new automation.
 */
class GeminiTabGuardTest {
    private val dir = AppSources.kotlinDir
    private fun code(name: String) = AppSources.file(name).readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") }.joinToString("\n")

    @Test fun theTopBarsCarryTheSkillPillAndSettingsAndQueueOpenGeminiScreen() {
        val kit = code("UiKit.kt")
        assertTrue("fun SkillWarnPill(" in kit && "fun SettingsGearButton(" in kit && "BottomBar(" in kit)
        val bar = kit.substringAfter("fun BottomBar(").substringBefore("private fun RowScope.BarTab")
        assertFalse("badge" in bar, "48/1.1 Review bottom tab no longer carries a leftover geminiBadge dot")
        val main = code("MainActivity.kt")
        assertTrue("vm.screen == \"gemini\" -> GeminiTabScreen(vm)" in main && "vm.screen == \"gemini-skill\" -> GeminiSkillScreen(vm)" in main)
        assertFalse("geminiBadge" in main, "48/1.1 BottomBar no longer receives geminiBadge")
        for (screen in listOf("ChatScreen.kt", "NowScreen.kt", "ReviewScreen.kt", "ParaScreen.kt", "DayPlanScreen.kt")) {
            val src = code(screen)
            assertTrue("SkillTopBarPill(vm)" in src && "SettingsGearButton(settingsGearBadge(vm))" in src, "$screen carries SkillTopBarPill and non-redundant settingsGearBadge")
        }
        assertTrue("vm.open(\"gemini\", \"settings\")" in code("SettingsScreen.kt") && "vm.open(\"gemini\", vm.screen)" in code("QueueSheet.kt"))
    }

    @Test fun theBadgeAndTheStatusComeFromTheSharedDecisionAndTheScreenUsesTheKitAndNoAutoOpen() {
        val tab = code("GeminiTabScreen.kt")
        assertTrue("SkillUpdate.status(" in tab && "SkillUpdate.updateWaiting(" in tab)
        assertTrue("SkillUpdate.describe(" in tab && "SkillUpdate.line(" in tab && "SkillUpdate.steps(" in tab, "46/1.2 Sync renders the Skill warning and steps")
        assertTrue("\"Update skill\"" in tab && "\"Sign in to memory\"" in tab, "46/1.2 Sync has direct Update skill and Sign in buttons")
        assertTrue("SkillUpdate.describe(" in code("SettingsScreen.kt") && "SkillUpdate.describe(" in code("GeminiSetupScreens.kt"), "Settings and Skill screens share SkillUpdate.describe")
        val setup = code("GeminiSetupScreens.kt")
        assertTrue("GeminiLink(GeminiPage.SKILLS" in setup && "GeminiLink(GeminiPage.CONNECTORS" in setup, "Connector and Skill screens hold their direct Gemini links")
        for (bad in listOf("openInBrowser", "Intent(", "OutlinedButton(", " Button(")) assertFalse(bad in tab, "no $bad: links open on a tap through the kit, buttons are AppButton")
    }

    @Test fun reconnectUsesTheExistingWebHelperAndTypesAtJarvisBrief() {
        assertTrue("memory.reconnectJarvisMemory()" in code("GeminiTabScreen.kt"))
        val hand = code("GeminiHandOff.kt")
        assertTrue("override fun sendOnWeb(" in hand && "forceSend = true" in hand && "armWeb(prompt, forceSend)" in hand, "the same armWeb and GeminiAccountWatcher steps, with send forced")
        assertFalse("AccessibilityNodeInfo" in code("GeminiTabScreen.kt"), "no new automation")
        val memory = java.io.File("../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory/Memory.kt").readText()
        assertTrue("host.sendOnWeb(SkillUpdate.RECONNECT_REQUEST)" in memory && "settings.addPendingHandOff(PendingHandOff(HandOff.requestOf(SkillUpdate.RECONNECT_REQUEST)" in memory)
    }

    @Test fun theSkillScreenShowsAllThreeFieldsOnOneScreenAndOpensSkillsDirectly() {
        val skill = code("GeminiSetupScreens.kt").substringAfter("fun GeminiSkillScreen(")
        assertTrue("CopyBlock(\"Name\", GeminiSkill.NAME" in skill, "Name field has a Copy button")
        assertTrue("CopyBlock(\"Description\", GeminiSkill.DESCRIPTION" in skill, "Description field has a Copy button")
        assertTrue("instructions, number = 3, long = true" in skill, "Instructions field has a Copy button")
        assertTrue("GeminiLink(GeminiPage.SKILLS" in skill && "ToGeminiTab(" !in skill, "opens Gemini Skills directly instead of bouncing back")
        assertTrue("\"Recreate skill\"" in skill && "memory.recreateGeminiSkill()" in skill, "54/1.2 Skill screen offers Recreate skill automation")
        assertTrue("Playbook(" !in skill && "First time? Show setup steps" in skill, "single-screen layout with collapsed tutorial toggle")
        val watcher = code("GeminiAccountWatcher.kt").substringAfter("fun isEnabled(").substringBefore("fun disable(")
        assertTrue("flattenToShortString()" in watcher && "unflattenFromString(" in watcher, "54/1.2 accepts both short (.GeminiAccountWatcher) and full Accessibility service names")
    }

    @Test fun theConnectorScreenShowsAllFieldsOnOneScreenAndOpensConnectorsDirectly() {
        val conn = code("GeminiSetupScreens.kt").substringAfter("fun GeminiConnectorScreen(").substringBefore("fun GeminiSkillScreen(")
        assertTrue("CopyBlock(\"MCP server URL\"" in conn, "MCP server URL field has a Copy button")
        assertTrue("CopyBlock(\"Name\", GeminiSkill.CONNECTOR_NAME" in conn, "Connector Name field has a Copy button")
        assertTrue("Client ID and secret empty" in conn && "Always allow" in conn, "auth/tool-allow instructions are shown inline")
        assertTrue("GeminiLink(GeminiPage.CONNECTORS" in conn && "ToGeminiTab(" !in conn, "opens Gemini Connectors directly instead of bouncing back")
        assertTrue("Playbook(" !in conn && "First time? Show setup steps" in conn, "single-screen layout with collapsed tutorial toggle")
    }
}
