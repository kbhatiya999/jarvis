package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.GeminiSkill
import com.kbhatiya999.jarvis.living.LocalLook


/**
 * 36/2.3 The only pointer to Gemini that a setup or convert step carries: a button that opens the Gemini tab, which holds the links to Gemini's pages (Connectors, Skills, a new chat) and the test.
 * Nothing opens from here, and no link to gemini.google.com lives outside that tab.
 */
@Composable
internal fun ToGeminiTab(vm: JarvisViewModel) = AppButton("Open the Gemini tab", ButtonKind.Open, compact = true) { vm.open("gemini") }

/** The connector part of the Gemini steps, as the conversion flow shows it (the wizard has its own, one screen per click). 35/2.2: a [Playbook] of four short steps. */
@Composable
internal fun ConnectorStep(vm: JarvisViewModel, showSkip: Boolean = true) {
    val settings = vm.jarvis.memory.settings.live()
    val address = settings.mcpUrl
    AccountPicker(settings)
    Playbook(
        listOf(
            PlaybookStep("Open Connectors", "In Gemini on the web, add a custom app (MCP).", more = "Use a browser. If the page shows the app download instead, use the browser's Desktop site.") { GeminiLink(GeminiPage.CONNECTORS, settings, primary = true) },
            PlaybookStep("Enter the two values", "Leave Client ID and secret empty.") {
                CopyBlock("Connector name", GeminiSkill.CONNECTOR_NAME, number = 1)
                CopyBlock("MCP address", address.ifBlank { "Not set: sign in first" }, number = 2, enabled = address.isNotBlank())
            },
            PlaybookStep("Allow it in Aura", "Organization, Security: turn on “Tool authentication with Aura user”."),
        ),
        key = "convert-connector", finishLabel = "I added it", onFinish = { settings.connectorAdded = true },
    )
    if (settings.connectorAdded) Marked(true, "", "Marked: connector added.", { settings.connectorAdded = it })
    if (showSkip) SkipGemini(settings)
}

/** The skill part of the Gemini steps, as the conversion flow shows it. 35/2.2: a [Playbook] of four short steps. */
@Composable
internal fun SkillStep(vm: JarvisViewModel, showSkip: Boolean = true) {
    val settings = vm.jarvis.memory.settings.live()
    val instructions = androidx.compose.runtime.remember { GeminiSkill.instructions() }
    AccountPicker(settings)
    Playbook(
        listOf(
            PlaybookStep("Open Skills", "In Gemini on the web: Create, then Create manually.") { GeminiLink(GeminiPage.SKILLS, settings, primary = true) },
            PlaybookStep("Name and description", "Paste each into its field.") {
                CopyBlock("Name", GeminiSkill.NAME, number = 1)
                CopyBlock("Description", GeminiSkill.DESCRIPTION, number = 2)
            },
            PlaybookStep("Instructions", "Paste all into the long field.") { CopyBlock("Instructions", instructions, number = 3, long = true) },
        ),
        key = "convert-skill", finishLabel = "I created it", onFinish = { settings.skillAdded = true },
    )
    if (settings.skillAdded) Marked(true, "", "Marked: skill created.", { settings.skillAdded = it })
    if (showSkip) SkipGemini(settings)
}

/**
 * Gemini keeps a memory of its own (Personal Intelligence: past chats, saved info), and its progress list shows a step called "Memory" when it looks there. That is
 * not Jarvis: Jarvis's memory is the graph. 35/2.2: one short note; the skill tells Gemini to keep to the graph.
 */
@Composable
internal fun GeminiOwnMemoryNote() {
    Note("Gemini has its own memory (past chats, saved info). In its progress list, “Memory” steps are Gemini's own; Reading your profile and Querying your graph database are Jarvis's. To keep them apart, turn off Past chats or Memory in Gemini's Personal Intelligence settings (names vary). It applies to all of Gemini.", LocalLook.current.amber)
}

/** A "done" button that shows it was pressed: the app cannot see Gemini, so it says what it was told, and the person can take it back. */
@Composable
internal fun Marked(done: Boolean, label: String, doneText: String, set: (Boolean) -> Unit) {
    if (done) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("✓ $doneText", color = LocalLook.current.go, fontSize = 13.sp)
            AppButton("Undo", ButtonKind.Text, compact = true) { set(false) }
        }
    } else {
        AppButton(label, ButtonKind.Done, compact = true) { set(true) }
    }
}

/** Where "Add or edit accounts" goes: set by [MainActivity] (null on the first-run key screen, which has no other screen to go to). */
internal val LocalManageAccounts = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }

/**
 * The Google account Gemini's web pages open as: its email, or a button to give it. One setting for every Gemini and AI Studio link; it has nothing to do with API keys.
 * Changing it goes to the Google account page ([LocalManageAccounts]).
 */
@Composable
internal fun AccountPicker(settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) {
    val look = LocalLook.current
    settings.live()
    val manage = LocalManageAccounts.current
    val email = settings.googleEmail
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Google account", color = look.text)
            Text(if (email.isBlank()) "Not set. Tell Jarvis the email Gemini is signed in with" else email, fontSize = 13.sp, color = if (email.isBlank()) look.amber else look.muted)
        }
        manage?.let { AppButton(if (email.isBlank()) "Set" else "Change", ButtonKind.Text, onClick = it) }
    }
}

@Composable
private fun SkipGemini(settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) {
    AppButton("Skip Gemini: use only this phone", ButtonKind.Text, compact = true) { settings.geminiSkipped = true }
}
