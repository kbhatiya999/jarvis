package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.kbhatiya999.jarvis.core.memory.Contract
import com.kbhatiya999.jarvis.core.memory.GeminiSkill
import com.kbhatiya999.jarvis.core.memory.SkillUpdate
import com.kbhatiya999.jarvis.living.LocalLook

/**
 * Connector (screen `gemini-connector`) and Skill (screen `gemini-skill`): standalone single-screen Gemini setup pages.
 */
@Composable
fun GeminiConnectorScreen(vm: JarvisViewModel) {
    val look = LocalLook.current
    val settings = vm.jarvis.memory.settings.live()
    var showSteps by remember { mutableStateOf(false) }
    Page("Connector", onBack = { vm.closeScreen() }) {
        Block("Gemini connector") {
            Text(if (settings.connectorAdded) "${GeminiSkill.CONNECTOR_NAME}: added in Gemini" else "Not added in Gemini yet", color = if (settings.connectorAdded) look.go else look.amber, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GeminiSkillScreen(vm: JarvisViewModel) {
    val look = LocalLook.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val context = LocalContext.current
    // 72/1.3 Observe live accessibility state instead of reading once on resume.
    val helperOn = rememberA11yOn()
    val ws = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }
    val display = SkillUpdate.describe(ws?.handshake, known = ws != null && ws.ready, skillAdded = settings.skillAdded, tested = settings.geminiTested)
    val older = display.needsPaste && settings.skillAdded
    val registry = remember { GeminiSkill.registry() }
    val coreInstructions = remember { GeminiSkill.coreKernelInstructions() }
    val legacyInstructions = remember { GeminiSkill.instructions() }
    var expandedId by remember { mutableStateOf<String?>(GeminiSkill.NAME) }
    var note by remember { mutableStateOf<String?>(null) }
    var showSteps by remember { mutableStateOf(false) }
    // A run that was cut short (the app was closed) leaves "running" or "queued" behind; with no run active that reads as failed, so it can be run again.
    fun recreateState(name: String): String = settings.skillRecreate(name).let { if ((it == "running" || it == "queued" || it == "deleting" || it == "deleted") && !GeminiAccountWatcher.skillRunActive()) "failed: interrupted" else it }
    val conv = convertNote(settings).trim()
    val pendingVerify = settings.skillPendingVerify && (ws?.handshake?.skillVersion ?: 0) < Contract.EXPECTED_SKILL_VERSION
    Page("Skill", onBack = { vm.closeScreen() }) {
        if (pendingVerify) {
            Block(tone = CardTone.Highlight) {
                Text("Recreated in Chrome", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = look.amber)
                Hint("Tap Verify in Gemini (in a fresh chat) to sync Contract v${Contract.EXPECTED_SKILL_VERSION}.")
                AppButton("Open Sync to Verify", ButtonKind.Primary, compact = true) { vm.open("gemini", "gemini-skill") }
            }
        }
        Block("Gemini skills") {
            Text(
                display.skillHeadline,
                color = if (display.warn) look.amber else look.go, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            )
            val states = registry.map { recreateState(it.name) }
            val busy = states.any { it == "running" || it == "queued" || it == "deleting" || it == "deleted" }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                GeminiLink(GeminiPage.SKILLS, settings, primary = display.needsPaste && !pendingVerify)
                AppButton("With pictures", ButtonKind.Open, compact = true) { vm.open("setup", "gemini-skill") }
                if (!busy) AppButton("Recreate all (${registry.size})", ButtonKind.Secondary, compact = true) { note = memory.recreateAllSkills() }
                if (!busy) AppButton("Check in Gemini", ButtonKind.Open, compact = true) { note = memory.checkSkillsInGemini() }
            }
            val done = states.count { it == "ok" }
            val failedCount = states.count { it.startsWith("failed") }
            if (busy) Hint(if (states.any { it == "deleting" || it == "queued" && states.none { s -> s == "deleted" || s == "running" } }) "Deleting the skills first, then creating them: ${states.count { it == "deleted" || it == "ok" || it == "running" }} of ${registry.size} deleted${if (failedCount > 0) ", $failedCount failed" else ""}. Stay in Chrome." else "Creating: $done of ${registry.size} done${if (failedCount > 0) ", $failedCount failed" else ""}. Stay in Chrome.")
            else if (failedCount > 0) Hint("$done of ${registry.size} recreated, $failedCount failed. Tap “Recreate again” on each one that failed.", look.amber)
            Hint("Modular decomposition (${registry.size} skills): lean jarvis Core Kernel (${"%,d".format(coreInstructions.length)} chars) + focused domain skills (jarvis-coach, jarvis-audit, jarvis-ledger, jarvis-usage, jarvis-persona). Recreate swaps only the selected skill in Chrome.")
            note?.let { msg ->
                val needsA11y = "Accessibility" in msg
                Hint(msg, if (needsA11y || "could not" in msg.lowercase() || "would not" in msg.lowercase()) look.amber else look.muted)
                if (needsA11y && !helperOn) {
                    AppButton("Turn on accessibility", ButtonKind.Open, compact = true) { openAccessibilitySettings(context) }
                }
            }
        }
        registry.forEach { spec ->
            val isPrimary = spec.name == GeminiSkill.NAME
            val specInstructions = remember(spec.id) { spec.instructions() }
            val localVer = settings.skillLocalVersion(spec.name)
            val expanded = expandedId == spec.id
            Block(spec.name) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${spec.roleLabel} · ${"%,d".format(specInstructions.length)} chars · v${spec.version}",
                        color = look.muted, fontSize = 13.sp, modifier = Modifier.weight(1f),
                    )
                    val inGemini = settings.skillInGemini(spec.name)
                    if (inGemini.isNotEmpty()) Chip(if (inGemini == "yes") "In Gemini ✓" else "Not in Gemini", if (inGemini == "yes") ChipKind.Ok else ChipKind.Warn)
                    val recreated = recreateState(spec.name)
                    if (recreated.isNotEmpty()) {
                        Chip(
                            when {
                                recreated == "ok" -> "Recreated ✓"
                                recreated == "running" -> "Creating…"
                                recreated == "deleting" -> "Deleting…"
                                recreated == "deleted" -> "Deleted, to create"
                                recreated == "queued" -> "Waiting"
                                else -> "Failed"
                            },
                            when {
                                recreated == "ok" -> ChipKind.Ok
                                recreated.startsWith("failed") -> ChipKind.Warn
                                else -> ChipKind.Neutral
                            },
                        )
                    } else if (spec.requiresContractSync) {
                        Chip(display.chipLabel, if (display.warn) ChipKind.Warn else ChipKind.Ok)
                    } else {
                        val (chipText, chipKind) = when {
                            localVer >= spec.version -> "Synced v$localVer" to ChipKind.Ok
                            localVer > 0 -> "Update v$localVer→${spec.version}" to ChipKind.Warn
                            else -> "Not pushed" to ChipKind.Neutral
                        }
                        Chip(chipText, chipKind)
                    }
                }
                if (recreateState(spec.name).startsWith("failed")) Hint(recreateState(spec.name).removePrefix("failed: ").replaceFirstChar { it.uppercase() } + ".", look.amber)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AppButton("Copy instructions", ButtonKind.Secondary, compact = true) {
                        copyText(context, specInstructions, sensitive = false)
                        note = "Copied ${spec.name} instructions (${"%,d".format(specInstructions.length)} chars)."
                    }
                    val state = recreateState(spec.name)
                    val failed = state.startsWith("failed")
                    if (state != "running" && state != "queued" && state != "deleting" && state != "deleted") {
                        AppButton(if (failed) "Recreate again" else "Recreate skill", if (failed) ButtonKind.Primary else ButtonKind.Secondary, compact = true) {
                            note = if (isPrimary) memory.recreateGeminiSkill() else memory.recreateSkill(spec.name)
                        }
                    }
                    AppButton(if (expanded) "Hide fields" else "Fields", ButtonKind.Text, compact = true) {
                        expandedId = if (expanded) null else spec.id
                    }
                }
                if (expanded) {
                    if (isPrimary) {
                        val instructions = specInstructions
                        CopyBlock("Name", GeminiSkill.NAME, number = 1)
                        CopyBlock("Description", GeminiSkill.DESCRIPTION, number = 2)
                        CopyBlock(if (older) "New instructions" else "Instructions", instructions, number = 3, long = true)
                        if (conv.isNotEmpty()) Hint(conv)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            AppButton(if (settings.skillAdded && !older) "Added ✓" else "I added it", ButtonKind.Done, compact = true) { settings.skillAdded = true }
                            if (settings.skillAdded && !display.needsPaste) AppButton("Mark not added", ButtonKind.Text, compact = true) { settings.skillAdded = false }
                            AppButton("Copy full monolith", ButtonKind.Text, compact = true) {
                                copyText(context, legacyInstructions, sensitive = false)
                                note = "Copied full monolith (${"%,d".format(legacyInstructions.length)} chars)."
                            }
                        }
                    } else {
                        CopyBlock("Name", spec.name, number = 1)
                        CopyBlock("Description", spec.description, number = 2)
                        CopyBlock("Instructions", specInstructions, number = 3, long = true)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            AppButton(if (localVer >= spec.version) "Synced v${spec.version} ✓" else "Mark pushed v${spec.version}", ButtonKind.Done, compact = true) {
                                settings.setSkillLocalVersion(spec.name, spec.version)
                            }
                            if (localVer > 0) AppButton("Reset", ButtonKind.Text, compact = true) { settings.setSkillLocalVersion(spec.name, 0) }
                        }
                    }
                }
            }
        }
        Block("First time? Show setup steps") {
            AppButton(if (showSteps) "Hide setup steps" else "Show setup steps", ButtonKind.Text, compact = true) { showSteps = !showSteps }
            if (showSteps) {
                Hint("1. Open Gemini Skills above, then tap Create → Create manually (or ⋯ → Edit manually when updating).")
                Hint("2. Paste Name, Description, and Instructions into their matching fields using Copy above.")
                Hint("3. Tap Save / Create and wait for “Saved”, then mark it added (or Verify in Gemini on Sync for jarvis).")
            }
        }
    }
}

/** While the earlier memory is being converted, the skill to paste is the convert one. */
private fun convertNote(settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) =
    if (settings.convertStage == "FORMING" || settings.convertStage == "CHECKING") " While your earlier memory is being converted, paste the convert instructions instead (Settings, Memory, Convert)." else ""
