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
    Page("Gemini connector", onBack = { vm.closeScreen() }) {
        Block("Gemini connector") {
            Text(if (settings.connectorAdded) "${GeminiSkill.CONNECTOR_NAME}: added in Gemini" else "Not added in Gemini yet", color = if (settings.connectorAdded) Ui.Ok else Ui.Warn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AppButton("With pictures", ButtonKind.Open, compact = true) { vm.open("setup", "gemini-connector") }
                AppButton("Google account", ButtonKind.Open, compact = true) { vm.open("accounts", "gemini-connector") }
                if (settings.connectorAdded) AppButton("Mark not added", ButtonKind.Text, compact = true) { settings.connectorAdded = false }
            }
        }
        Playbook(
            listOf(
                PlaybookStep("Open Connectors", "Click “+ Custom”.", more = "The connector is how Gemini reaches your memory: your Neo4j Aura database, added once as a custom app.") { ToGeminiTab(vm) },
                PlaybookStep("Paste the address", "Into “MCP server URL”. Leave Client ID and secret empty.", ready = settings.mcpUrl.isNotBlank()) {
                    CopyBlock("MCP server URL", settings.mcpUrl.ifBlank { "Not set: sign in to your memory first" }, number = 1, enabled = settings.mcpUrl.isNotBlank())
                },
                PlaybookStep("Connect", "Tick the risks box, Connect, Agree, Continue with Neo4j Aura, Accept."),
                PlaybookStep("Name it", "Name it exactly like this. It cannot be changed later.") { CopyBlock("Name", GeminiSkill.CONNECTOR_NAME, number = 2) },
                PlaybookStep("Always allow", "Set its three tools to Always allow.", more = "Get Neo4j Schema, Read Cypher and Write Cypher. Otherwise Gemini stops and waits at every save."),
            ),
            key = "gemini-connector", finishLabel = if (settings.connectorAdded) "Added ✓" else "I added it", onFinish = { settings.connectorAdded = true },
        )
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
    Page("Gemini skill", onBack = { vm.closeScreen() }) {
        Block("Gemini skill") {
            Text(
                when { !settings.skillAdded -> "Skill not added yet"; older -> "Gemini has version $gemini, this app ${SkillText.SKILL_VERSION}"; else -> "Skill added, version ${SkillText.SKILL_VERSION}" + if (settings.geminiTested) ", tested" else "" },
                color = if (!settings.skillAdded || older) Ui.Warn else Ui.Ok, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AppButton("With pictures", ButtonKind.Open, compact = true) { vm.open("setup", "gemini-skill") }
                if (settings.skillAdded && !older) AppButton("Mark not added", ButtonKind.Text, compact = true) { settings.skillAdded = false }
            }
            note?.let { Hint(it, Ui.Bad) }
        }
        Playbook(
            if (settings.skillAdded) listOf(
                PlaybookStep("Open Skills", "Open the skill's ⋯ menu, then “Edit manually”.", more = "The skill teaches Gemini to be Jarvis. It is made inside this app, so it matches this app's version.") { ToGeminiTab(vm) },
                PlaybookStep("Replace the instructions", "Copy all, replace everything in the field, Save.", more = "Your memories are not touched. After pasting it should start like the preview." + convertNote(settings)) {
                    CopyBlock(if (older) "New instructions" else "Instructions", instructions, number = 1, long = true)
                },
            ) else listOf(
                PlaybookStep("Create the skill", "In Skills: Create, then “Create manually”.", more = "The skill teaches Gemini to be Jarvis: how it files what you say and reads your memory.") { ToGeminiTab(vm) },
                PlaybookStep("Name and description", "Copy each one, paste it into its field.") {
                    CopyBlock("Name", GeminiSkill.NAME, number = 1)
                    CopyBlock("Description", GeminiSkill.DESCRIPTION, number = 2)
                },
                PlaybookStep("Instructions", "Copy all, paste all into the long field.", more = "After pasting it should start like the preview. Then tap Create and wait for “Saved”." + convertNote(settings)) {
                    CopyBlock("Instructions", instructions, number = 3, long = true)
                },
            ),
            key = "gemini-skill-${settings.skillAdded}", finishLabel = "I added it", onFinish = { settings.skillAdded = true },
        )
    }
}

/** While the earlier memory is being converted, the skill to paste is the convert one. */
private fun convertNote(settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) =
    if (settings.convertStage == "FORMING" || settings.convertStage == "CHECKING") " While your earlier memory is being converted, paste the convert instructions instead (Settings, Memory, Convert)." else ""
