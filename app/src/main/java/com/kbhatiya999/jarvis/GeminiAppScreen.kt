package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.kbhatiya999.jarvis.core.memory.GeminiSkill
import com.kbhatiya999.jarvis.core.memory.SkillText

/**
 * Gemini app: the connector and the skill Jarvis uses in the Gemini app. Their state, which Google account the links open as, and what to do when Gemini's copy of the skill is
 * older than this app's (copy the new instructions, paste them in Gemini). First-time setup is the wizard; this is where you come back to. Replaces the old Gemini app page and the
 * copies of its steps.
 */
@Composable
fun GeminiAppScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    memory.workingSet.observe()
    val gemini = memory.currentWorkingSet()?.geminiSkillVersion
    val older = gemini != null && gemini != SkillText.SKILL_VERSION
    val instructions = remember { GeminiSkill.instructions() }
    var note by remember { mutableStateOf<String?>(null) }
    Page("Gemini app", onBack = { vm.closeScreen() }) {
        Group {
            PrefRow("Google account", settings.googleEmail.ifBlank { "Not set: tell Jarvis the email Gemini is signed in with" }, onClick = { vm.open("google-account", "gemini-app") })
            PrefRow("Connector", if (settings.connectorAdded) "${GeminiSkill.CONNECTOR_NAME}, added" else "Not added yet") { Chip(if (settings.connectorAdded) "Added" else "To do", if (settings.connectorAdded) ChipKind.Ok else ChipKind.Warn) }
            PrefRow("Skill", when { !settings.skillAdded -> "Not added yet"; older -> "Gemini has version $gemini, this app has version ${SkillText.SKILL_VERSION}"; else -> "Added, version ${SkillText.SKILL_VERSION}" }) {
                Chip(if (!settings.skillAdded) "To do" else if (older) "Older" else "Current", if (!settings.skillAdded) ChipKind.Warn else if (older) ChipKind.Warn else ChipKind.Ok)
            }
            PrefRow("Last test", if (settings.geminiTested) "It worked" else if (settings.geminiTestToken != null) "Waiting for Gemini" else "Not run", last = true) {
                AppButton("Test", ButtonKind.Secondary) { note = if (memory.startGeminiTest()) null else "This device cannot open Gemini." }
            }
        }
        note?.let { Hint(it, Ui.Bad) }
        if (!settings.connectorAdded || !settings.skillAdded) {
            AppButton("Set up, step by step", modifier = Modifier.fillMaxWidth()) { vm.open("setup", "gemini-app") }
        }
        if (older || settings.skillAdded) {
            SectionLabel(if (older) "Update the skill in Gemini" else "The skill's instructions")
            CopyBlock(if (older) "New instructions" else "Instructions", instructions, number = 1, long = true)
            GeminiLink(GeminiPage.SKILLS, settings)
            Hint("In Gemini: the skill's ⋯ menu, Edit manually, replace everything with what you copied, Save. Your memories are not touched." + if (settings.convertStage == "FORMING" || settings.convertStage == "CHECKING") " While your earlier memory is being converted, paste the convert instructions instead (Settings, Memory, Convert)." else "")
        }
        SectionLabel("Other links")
        GeminiLink(GeminiPage.CONNECTORS, settings)
        GeminiLink(GeminiPage.CHAT, settings)
        SectionLabel("Hand-offs")
        Group {
            PrefSwitch("Open Gemini in the browser", if (settings.handOffInBrowser) "On: a hand-off opens gemini.google.com as ${settings.googleEmail.ifBlank { "your browser's account" }}" else "Off: a hand-off opens the Gemini app, which uses the account signed in inside it", settings.handOffInBrowser, last = true) { settings.handOffInBrowser = it }
        }
        SectionLabel("Good to know")
        GeminiOwnMemoryNote()
    }
}
