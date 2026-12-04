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
 * 24/4.2 Memory & Gemini (screen `gemini-app`): everything about the memory and about Gemini on one page, most-used first. The memory (its state, and the way to its sign-in, export and conversion),
 * then handing things to Gemini (the plain switches, then the experimental typing ones), then the one-time setup in Gemini (connector, skill). It was "Gemini app" (hand-off switches and two links);
 * the memory row was its own Settings page and the connector and skill rows were copied onto Accounts. 18/2.2 had moved their setup to GeminiSetupScreens.kt.
 */
@Composable
fun GeminiAppScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    memory.workingSet.observe()
    val gemini = memory.currentWorkingSet()?.geminiSkillVersion
    val older = gemini != null && gemini != SkillText.SKILL_VERSION
    Page("Memory & Gemini", onBack = { vm.closeScreen() }) {
        Group("Your memory") {
            PrefRow("Memory", memorySummary(settings), onClick = { vm.open("memory", "gemini-app") }) { MemoryChip(settings) }
            PrefRow("Your structure", "Projects, Areas, Resources and the Archive: see them, rename, move, pause or end one", onClick = { vm.go("para") })
            SettingRow("inbox-wall", vm, last = true)
        }
        Group("Handing things to Gemini") {
            SettingRow("offload-first", vm)
            SettingRow("gemini-in-browser", vm)
            SettingRow("changes-ready", vm)
            SettingRow("gemini-basics-morning", vm, last = true)
        }
        Group("Typing into Gemini for me (experimental)") {
            GroupNote("Typing into Gemini and reading its answer are experimental: Jarvis taps and reads the page, a Gemini update can break it, and it says what it did.")
            SettingRow("gemini-fill", vm)
            SettingRow("gemini-read-reply", vm)
            SettingRow("gemini-speak-for-me", vm)
            SettingRow("gemini-switch-account", vm)
            SettingRow("gemini-send-unreadable", vm, last = true)
        }
        Group("Set up in Gemini") {
            PrefRow("Gemini connector", if (settings.connectorAdded) "${GeminiSkill.CONNECTOR_NAME}, added" else "Not added yet", onClick = { vm.open("gemini-connector", "gemini-app") }) { Chip(if (settings.connectorAdded) "Added" else "To do", if (settings.connectorAdded) ChipKind.Ok else ChipKind.Warn) }
            PrefRow("Gemini skill", when { !settings.skillAdded -> "Not added yet"; older -> "Older than this app's"; settings.geminiTested -> "Added, version ${SkillText.SKILL_VERSION}, tested"; else -> "Added, version ${SkillText.SKILL_VERSION}" }, onClick = { vm.open("gemini-skill", "gemini-app") }) { Chip(if (!settings.skillAdded) "To do" else if (older) "Older" else "Current", if (!settings.skillAdded || older) ChipKind.Warn else ChipKind.Ok) }
            PrefRow("Gemini account", settings.webEmail() ?: "Not set: the email you use with Gemini", onClick = { vm.open("accounts", "gemini-app") }, last = true)
        }
        Block("Good to know") { GeminiOwnMemoryNote() }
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
        Group {
            PrefRow("Gemini helper", if (GeminiAccountWatcher.isEnabled(androidx.compose.ui.platform.LocalContext.current)) "On: types into Gemini (the app, or Chrome on the Gemini page only), switches to Task, starts Live, checks the account and reads the answer" else "Off: turn it on in Accessibility settings to let Jarvis type in Gemini") {
                val context = androidx.compose.ui.platform.LocalContext.current
                AppButton(if (GeminiAccountWatcher.isEnabled(context)) "Manage" else "Turn on", ButtonKind.Open) { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            // 24/4.4 The connector, the skill and the test are on Memory & Gemini only: one link here instead of three copies of their rows.
            PrefRow("Gemini connector and skill", if (settings.connectorAdded && settings.skillAdded) { if (older) "Added; the skill is older than this app's" else "Both added" + if (settings.geminiTested) ", tested" else ", not tested" } else "Not both added yet: set them up in Memory & Gemini", onClick = { vm.open("gemini-app", "accounts") }, last = true) {
                Chip(if (!settings.connectorAdded || !settings.skillAdded) "To do" else if (older) "Older" else "Added", if (!settings.connectorAdded || !settings.skillAdded || older) ChipKind.Warn else ChipKind.Ok)
            }
        }
}
