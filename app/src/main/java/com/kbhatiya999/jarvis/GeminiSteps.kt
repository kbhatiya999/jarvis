package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.GeminiSkill

private val Amber = Color(0xFFFFC107)
private val Good = Color(0xFF7FE0A8)

/** The connector part of the Gemini steps, as the conversion flow shows it (the wizard has its own, one screen per click). */
@Composable
internal fun ConnectorStep(vm: JarvisViewModel, showSkip: Boolean = true) {
    val settings = vm.jarvis.memory.settings.live()
    val address = settings.mcpUrl
    Note("This is done in Gemini on the web, in a browser. Open the Connectors page, choose to add a custom app (MCP), and enter these two values. Leave Client ID and secret empty.")
    AccountPicker(settings)
    GeminiLink(GeminiPage.CONNECTORS, settings)
    CopyBlock("Connector name", GeminiSkill.CONNECTOR_NAME, number = 1)
    CopyBlock("MCP address", address.ifBlank { "Not set: sign in first" }, number = 2, enabled = address.isNotBlank())
    Note("In Aura, under Organization, Security, turn on \"Tool authentication with Aura user\" for the instance. If the page shows the app download instead, use the browser's Desktop site.")
    Marked(settings.connectorAdded, "I added the connector", "Marked: the connector is added in Gemini.", { settings.connectorAdded = it })
    if (showSkip) SkipGemini(settings)
}

/** The skill part of the Gemini steps, as the conversion flow shows it. */
@Composable
internal fun SkillStep(vm: JarvisViewModel, showSkip: Boolean = true) {
    val settings = vm.jarvis.memory.settings.live()
    val instructions = androidx.compose.runtime.remember { GeminiSkill.instructions() }
    Note("This is done in Gemini on the web too. Open the Skills page, then Create, Create manually. A skill has three parts: paste each into its field.")
    AccountPicker(settings)
    GeminiLink(GeminiPage.SKILLS, settings)
    CopyBlock("Name", GeminiSkill.NAME, number = 1)
    CopyBlock("Description", GeminiSkill.DESCRIPTION, number = 2)
    CopyBlock("Instructions", instructions, number = 3, long = true)
    Marked(settings.skillAdded, "I created the skill", "Marked: the skill is created in Gemini.", { settings.skillAdded = it })
    if (showSkip) SkipGemini(settings)
}

/**
 * Gemini keeps a memory of its own (Personal Intelligence: past chats, saved info), and its progress list shows a step called "Memory" when it looks there. That is
 * not Jarvis: Jarvis's memory is the graph. The skill tells Gemini to keep to the graph; this says how to tell the two apart and how to switch Gemini's off.
 */
@Composable
internal fun GeminiOwnMemoryNote() {
    Note("Gemini has a memory of its own (past chats, saved info), separate from Jarvis's. In Gemini's progress list, steps called \"Memory\" are Gemini's own; the ones called Reading your profile, Examining your database schema and Querying your graph database are Jarvis's. The skill tells Gemini to use the graph only. To keep them fully apart, switch Gemini's off while you use Jarvis: its menu, your profile picture, Personal Intelligence (called Personal context in older versions): turn off Past chats or Memory, and check Saved info too. The names vary by version and region. This is your choice and it applies to all of Gemini.", Amber)
}

/** A "done" button that shows it was pressed: the app cannot see Gemini, so it says what it was told, and the person can take it back. */
@Composable
internal fun Marked(done: Boolean, label: String, doneText: String, set: (Boolean) -> Unit) {
    if (done) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("✓ $doneText", color = Good, fontSize = 13.sp, modifier = Modifier.weight(1f))
            AppButton("Undo", ButtonKind.Text) { set(false) }
        }
    } else {
        AppButton(label) { set(true) }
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
    settings.live()
    val manage = LocalManageAccounts.current
    val email = settings.googleEmail
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Google account")
            Text(if (email.isBlank()) "Not set. Tell Jarvis the email Gemini is signed in with" else email, fontSize = 13.sp, color = if (email.isBlank()) Amber else Color.Gray)
        }
        manage?.let { AppButton(if (email.isBlank()) "Set" else "Change", ButtonKind.Text, onClick = it) }
    }
}

@Composable
private fun SkipGemini(settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) {
    AppButton("Use only this phone: skip Gemini", ButtonKind.Text) { settings.geminiSkipped = true }
}
