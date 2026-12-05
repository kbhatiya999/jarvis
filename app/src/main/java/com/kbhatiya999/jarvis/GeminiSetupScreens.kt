package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.kbhatiya999.jarvis.core.memory.GeminiSkill
import com.kbhatiya999.jarvis.core.memory.SkillText

/**
 * 18/2.1, then 35/2.2: the Gemini connector and the Gemini skill, each its own page in Settings. Each is a [Playbook] now (one step at a time, one sentence, copy rows and compact buttons), under one status line
 * that says whether it is added and takes it back. The connector page is where Gemini is pointed at the memory; the skill page is what Gemini is taught (and the way to update it when Gemini's copy is older).
 * First-time setup with pictures is still the wizard (Setup).
 */
@Composable
fun GeminiConnectorScreen(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    var showSteps by remember { mutableStateOf(false) }
    Page("Gemini connector", onBack = { vm.closeScreen() }) {
        Block("Gemini connector") {
            Text(if (settings.connectorAdded) "${GeminiSkill.CONNECTOR_NAME}: added in Gemini" else "Not added in Gemini yet", color = if (settings.connectorAdded) Ui.Ok else Ui.Warn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GeminiLink(GeminiPage.CONNECTORS, settings, primary = !settings.connectorAdded)
                AppButton("With pictures", ButtonKind.Open, compact = true) { vm.open("setup", "gemini-connector") }
                AppButton("Google account", ButtonKind.Open, compact = true) { vm.open("google-account", "gemini-connector") }
                if (settings.connectorAdded) AppButton("Mark not added", ButtonKind.Text, compact = true) { settings.connectorAdded = false }
            }
        }
        Block("Connector fields") {
            CopyBlock("MCP server URL", settings.mcpUrl.ifBlank { "Not set: sign in to your memory first" }, number = 1, enabled = settings.mcpUrl.isNotBlank())
            CopyBlock("Name", GeminiSkill.CONNECTOR_NAME, number = 2)
            Hint("Leave Client ID and secret empty (Aura uses dynamic OAuth). After connecting, set Get Neo4j Schema, Read Cypher, and Write Cypher to Always allow.")
            AppButton(if (settings.connectorAdded) "Added ✓" else "I added it", ButtonKind.Done, compact = true) { settings.connectorAdded = true }
        }
        Block("First time? Show setup steps") {
            AppButton(if (showSteps) "Hide setup steps" else "Show setup steps", ButtonKind.Text, compact = true) { showSteps = !showSteps }
            if (showSteps) {
                Hint("1. Open Gemini Connectors above and click “+ Custom”.")
                Hint("2. Paste MCP server URL and Name (${GeminiSkill.CONNECTOR_NAME}) using Copy above; leave Client ID and secret empty.")
                Hint("3. Tick the risks box, click Connect → Agree → Continue with Neo4j Aura → Accept.")
                Hint("4. Set all three tools to Always allow, then tap “I added it”.")
            }
        }
    }
}

@Composable
fun GeminiSkillScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    memory.workingSet.observe()
    val gemini = memory.currentWorkingSet()?.geminiSkillVersion
    val older = gemini != null && gemini != SkillText.SKILL_VERSION
    val instructions = remember { GeminiSkill.instructions() }
    var note by remember { mutableStateOf<String?>(null) }
    var showSteps by remember { mutableStateOf(false) }
    val conv = convertNote(settings).trim()
    Page("Gemini skill", onBack = { vm.closeScreen() }) {
        Block("Gemini skill") {
            Text(
                when { !settings.skillAdded -> "Skill not added yet"; older -> "Gemini has version $gemini, this app ${SkillText.SKILL_VERSION}"; else -> "Skill added, version ${SkillText.SKILL_VERSION}" + if (settings.geminiTested) ", tested" else "" },
                color = if (!settings.skillAdded || older) Ui.Warn else Ui.Ok, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GeminiLink(GeminiPage.SKILLS, settings, primary = !settings.skillAdded || older)
                AppButton("With pictures", ButtonKind.Open, compact = true) { vm.open("setup", "gemini-skill") }
                if (settings.skillAdded && !older) AppButton("Mark not added", ButtonKind.Text, compact = true) { settings.skillAdded = false }
            }
            note?.let { Hint(it, Ui.Bad) }
        }
        Block("Skill fields") {
            CopyBlock("Name", GeminiSkill.NAME, number = 1)
            CopyBlock("Description", GeminiSkill.DESCRIPTION, number = 2)
            CopyBlock(if (older) "New instructions" else "Instructions", instructions, number = 3, long = true)
            if (conv.isNotEmpty()) Hint(conv)
            AppButton(if (settings.skillAdded && !older) "Added ✓" else "I added it", ButtonKind.Done, compact = true) { settings.skillAdded = true }
        }
        Block("First time? Show setup steps") {
            AppButton(if (showSteps) "Hide setup steps" else "Show setup steps", ButtonKind.Text, compact = true) { showSteps = !showSteps }
            if (showSteps) {
                Hint("1. Open Gemini Skills above, then tap Create → Create manually (or ⋯ → Edit manually when updating).")
                Hint("2. Paste Name, Description, and Instructions into their matching fields using Copy above.")
                Hint("3. Tap Save / Create and wait for “Saved”, then tap “I added it”. Your memories are not touched.")
            }
        }
    }
}

/** While the earlier memory is being converted, the skill to paste is the convert one. */
private fun convertNote(settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) =
    if (settings.convertStage == "FORMING" || settings.convertStage == "CHECKING") " While your earlier memory is being converted, paste the convert instructions instead (Settings, Memory, Convert)." else ""
