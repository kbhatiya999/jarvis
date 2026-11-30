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
    Page("Gemini app", onBack = { vm.closeScreen() }) {
        Group { PrefRow("Connector, skill, account and test", if (settings.connectorAdded && settings.skillAdded) "Set up: see Accounts" else "Not finished: see Accounts", onClick = { vm.open("accounts", "gemini-app") }, last = true) { Chip(if (settings.connectorAdded && settings.skillAdded) "Added" else "To do", if (settings.connectorAdded && settings.skillAdded) ChipKind.Ok else ChipKind.Warn) } }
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
        Hint("Typing into Gemini and reading its answer are experimental: Jarvis taps and reads the page, a Gemini update can break it, and it says what it did.")
        Group {
            SettingRow("offload-first", vm)
            SettingRow("gemini-fill", vm)
            SettingRow("gemini-read-reply", vm)
            SettingRow("gemini-switch-account", vm)
            SettingRow("gemini-speak-for-me", vm)
            SettingRow("gemini-in-browser", vm, last = true)
        }
        SectionLabel("Good to know")
        GeminiOwnMemoryNote()
    }
}

/** 11/2.2: the Gemini app's account rows (the Google user, the account check, the connector, the skill, the last test), now a section of Accounts. */
@Composable
internal fun GeminiAppStatusRows(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    memory.workingSet.observe()
    val gemini = memory.currentWorkingSet()?.geminiSkillVersion
    val older = gemini != null && gemini != SkillText.SKILL_VERSION
    var note by remember { mutableStateOf<String?>(null) }
        Group {
            PrefRow("Gemini helper", if (GeminiAccountWatcher.isEnabled(androidx.compose.ui.platform.LocalContext.current)) "On: types into Gemini (the app, or Chrome on the Gemini page only), switches to Task, starts Live, checks the account and reads the answer" else "Off: turn it on in Accessibility settings to let Jarvis type in Gemini") {
                val context = androidx.compose.ui.platform.LocalContext.current
                AppButton(if (GeminiAccountWatcher.isEnabled(context)) "Manage" else "Turn on", ButtonKind.Secondary) { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PrefRow("Connector", if (settings.connectorAdded) "${GeminiSkill.CONNECTOR_NAME}, added" else "Not added yet") { Chip(if (settings.connectorAdded) "Added" else "To do", if (settings.connectorAdded) ChipKind.Ok else ChipKind.Warn) }
            PrefRow("Skill", when { !settings.skillAdded -> "Not added yet"; older -> "Gemini has version $gemini, this app has version ${SkillText.SKILL_VERSION}"; else -> "Added, version ${SkillText.SKILL_VERSION}" }) {
                Chip(if (!settings.skillAdded) "To do" else if (older) "Older" else "Current", if (!settings.skillAdded) ChipKind.Warn else if (older) ChipKind.Warn else ChipKind.Ok)
            }
            PrefRow("Last test", if (settings.geminiTested) "It worked" else if (settings.geminiTestToken != null) "Waiting for Gemini" else "Not run", last = true) {
                AppButton("Run test", ButtonKind.Secondary) { note = if (memory.startGeminiTest()) null else "This device cannot open Gemini." }
            }
        }
    note?.let { Hint(it, Ui.Bad) }
}
