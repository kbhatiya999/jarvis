package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.memory.GeminiSkill
import com.kbhatiya999.jarvis.core.memory.SkillText

/**
 * Gemini setup (screen `gemini-app`): connecting Gemini — Connector, Skill, connection test,
 * Google account, and viewing PARA structure. Automation/experimental typing lives on GeminiAutomationScreen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GeminiAppScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    memory.workingSet.observe()
    val gemini = memory.currentWorkingSet()?.geminiSkillVersion
    val older = gemini != null && gemini != SkillText.SKILL_VERSION
    var note by remember { mutableStateOf<String?>(null) }

    Page("Gemini setup", onBack = { vm.closeScreen() }) {
        Group("Set up in Gemini") {
            PrefRow(
                "Gemini connector",
                if (settings.connectorAdded) "${GeminiSkill.CONNECTOR_NAME}, added" else "Not added yet",
                onClick = { vm.open("gemini-connector", "gemini-app") },
            ) {
                Chip(if (settings.connectorAdded) "Added" else "To do", if (settings.connectorAdded) ChipKind.Ok else ChipKind.Warn)
            }
            PrefRow(
                "Gemini skill",
                when {
                    !settings.skillAdded -> "Not added yet"
                    older -> "Older than this app's (${SkillText.SKILL_VERSION})"
                    settings.geminiTested -> "Added, version ${SkillText.SKILL_VERSION}, tested"
                    else -> "Added, version ${SkillText.SKILL_VERSION}"
                },
                onClick = { vm.open("gemini-skill", "gemini-app") },
            ) {
                Chip(
                    if (!settings.skillAdded) "To do" else if (older) "Older" else "Current",
                    if (!settings.skillAdded || older) ChipKind.Warn else ChipKind.Ok,
                )
            }
            PrefRow(
                "Google account",
                settings.webEmail() ?: "Not set: the email you use with Gemini",
                onClick = { vm.open("google-account", "gemini-app") },
            )
            PrefRow("Your structure", "Projects, Areas, Resources and the Archive: see them in PARA", onClick = { vm.go("para") }, last = true)
        }

        Block("Open Gemini & test connection") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GeminiLink(GeminiPage.CONNECTORS, settings)
                GeminiLink(GeminiPage.SKILLS, settings, primary = !settings.skillAdded || older)
                GeminiLink(GeminiPage.CHAT, settings)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(if (settings.geminiTestToken != null) "Send the test again" else "Send a test", ButtonKind.Secondary) {
                    note = if (memory.startGeminiTest()) "The test message is copied; send it in a Task chat." else "This device cannot open Gemini."
                }
                if (settings.geminiTestToken != null) {
                    AppButton("Check the test", ButtonKind.Text) {
                        memory.checkGeminiTestAsync { ok, error ->
                            note = when {
                                ok == true -> "Gemini wrote to your memory. It works."
                                ok == false -> "Nothing yet. If Gemini asked to confirm, approve it, then check again."
                                else -> "Could not check: ${error ?: "memory is not reachable"}."
                            }
                        }
                    }
                }
            }
            note?.let { Hint(it) }
        }

        Block("Good to know") { GeminiOwnMemoryNote() }
    }
}
