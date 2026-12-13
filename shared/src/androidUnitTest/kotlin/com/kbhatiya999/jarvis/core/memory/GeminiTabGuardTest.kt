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
