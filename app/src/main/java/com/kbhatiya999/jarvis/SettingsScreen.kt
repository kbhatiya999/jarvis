package com.kbhatiya999.jarvis

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.GeminiSkill
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.SetupGuide
import com.kbhatiya999.jarvis.core.memory.Provider

private val Accent = Color(0xFF4FC3F7)
private val Muted = Color(0xFF9AA4B8)

/**
 * Settings: one page, four groups. Each row says where it stands; a row that needs more than a switch opens its own page, and Back
 * from there returns here.
 */
@Composable
fun SettingsScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val settings = vm.jarvis.memory.settings
    settings.changes.observe()
    val requests = vm.jarvis.contacts.requests.observe()
    var confirmForget by remember { mutableStateOf(false) }
    BackHandler { vm.closeScreen() }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.closeScreen() }) { Text("Back") }
            Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }

        Group("Setup")
        SetupRow(vm)

        Group("Memory")
        Item("Memory connection", onClick = { vm.open("memory-login", "settings") }) { LoginChip(settings) }
        Item("Database", onClick = { vm.open("memory-login", "settings") }) { DatabaseChip(settings) }
        Item("Export memory", "A file to keep, or to upload to Gemini.", onClick = { vm.open("memory-export", "settings") }) {}
        Item("Convert earlier memory", "Bring an export file over into this database.", onClick = { vm.open("memory-convert", "settings") }) { ConvertChip(settings) }

        Group("Models")
        PowerfulRow(settings)
        Item("Accounts and keys", accountsSummary(settings), onClick = { vm.open("accounts", "settings") }) {}
        Item("Gemini", onClick = { vm.open("models", "settings") }) { Chip("Free models only", ChipKind.Ok) }
        Item("Groq and OpenRouter", onClick = { vm.open("models", "settings") }) { KeysChip(settings) }

        Group("Gemini app")
        Item("Jarvis in the Gemini app", "Where big requests are copied to.", onClick = { vm.open("gemini-app", "settings") }) { SkillChip(settings) }

        Group("Voice")
        Item("Active mode", onClick = { vm.open("active", "settings") }) {}
        Item("What Jarvis has in mind", "Its next look around, the talks it planned, and what it knows of today.", onClick = { vm.open("mind", "settings") }) {}
        Item("Contacts", onClick = { vm.open("contacts", "settings") }) {
            if (requests.isNotEmpty()) Chip("${requests.size} new", ChipKind.Warn)
        }
        Item("Languages", onClick = { vm.open("languages", "settings") }) {}

        Group("App")
        Item("Change Gemini API key", onClick = { vm.editingKey = true }) {}
        Item("Self-check", onClick = { vm.open("check", "settings") }) {}
        Item("Logs", onClick = { vm.open("logs", "settings") }) {}
        Item("Forget conversation", onClick = { confirmForget = true }) {}
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Forget conversation?") },
            text = { Text("Jarvis will lose its memory of everything said so far in this chat. Your Neo4j memory is not touched. This can't be undone.") },
            confirmButton = { TextButton(onClick = { confirmForget = false; vm.clearMemory(); vm.closeScreen() }) { Text("Forget") } },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Group(title: String) = Text(title, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))

/** A row of Settings: the title (and one line under it), then whatever shows its state; a tap opens its page when there is one. */
@Composable
private fun Item(title: String, subtitle: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title)
            if (subtitle != null) Text(subtitle, color = Muted, fontSize = 12.sp)
        }
        trailing()
        if (onClick != null) Text("›", color = Muted, fontSize = 18.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

// Each of these reads a setting inside its own composable and subscribes with live(), so a change redraws it even when the page around it is skipped.

@Composable
private fun ConvertChip(settings: MemorySettings) {
    when (settings.live().convertStage) {
        "INTERRUPTED" -> Chip("Cut short", ChipKind.Warn)
        "FORMING" -> Chip("Gemini to form", ChipKind.Warn)
        "CHECKING" -> Chip("To check", ChipKind.Warn)
        "DONE" -> Chip("Done", ChipKind.Ok)
        else -> {}
    }
}

/** "Gemini key Work ✓ · Groq key Personal ✗ · OpenRouter: none": the key each provider is using, by name, with whether it last worked. */
@Composable
private fun accountsSummary(settings: MemorySettings): String {
    settings.live()
    fun name(p: Provider): String {
        val k = settings.activeKey(p) ?: return "${p.label}: none"
        val h = settings.keyHealth(p, k.id)
        return "${p.label} key ${k.label}" + (if (h == null) "" else if (!h.ok) " ✗" else if (h.partial) " ◐" else " ✓")
    }
    return Provider.entries.joinToString(" · ") { name(it) } + " · Google account u/${settings.geminiAccount}"
}

@Composable
private fun LoginChip(settings: MemorySettings) {
    when (settings.live().memoryState) {
        MemoryState.NO_LOGIN -> Chip("Not set", ChipKind.Warn)
        MemoryState.UNTESTED -> Chip("Not tested", ChipKind.Warn)
        else -> Chip("Connected", ChipKind.Ok)
    }
}

@Composable
private fun DatabaseChip(settings: MemorySettings) {
    if (settings.live().memoryState == MemoryState.READY) Chip("Ready", ChipKind.Ok) else Chip("Not set up", ChipKind.Warn)
}

@Composable
private fun KeysChip(settings: MemorySettings) {
    settings.live()
    val failing = Provider.entries.mapNotNull { p -> settings.activeKey(p)?.let { k -> if (settings.keyHealth(p, k.id)?.ok == false) k.label else null } }
    val saved = Provider.entries.count { settings.key(it) != null }
    when {
        failing.isNotEmpty() -> Chip("${failing.first()} failing", ChipKind.Bad)
        saved == 0 -> Chip("No keys", ChipKind.Neutral)
        else -> Chip("$saved key${if (saved == 1) "" else "s"}", ChipKind.Neutral)
    }
}

@Composable
private fun PowerfulRow(settings: MemorySettings) {
    val on = settings.live().powerful
    Item(
        "Run everything on this phone",
        if (on) "On: every request runs here, and none goes to the Gemini app." else "Off: light requests run here, heavy ones go to the Gemini app.",
    ) { LiveSwitch(settings, { powerful }, { powerful = it }) }
}

@Composable
private fun SkillChip(settings: MemorySettings) {
    if (settings.live().skillAdded) Chip("Skill added", ChipKind.Ok) else Chip("Skill not added", ChipKind.Warn)
}

@Composable
private fun SetupRow(vm: JarvisViewModel) {
    val steps = rememberSetupSteps(vm)
    val (done, total) = SetupGuide.progress(steps)
    Item("Set up Jarvis", SetupGuide.current(steps)?.title ?: "Everything is set up.", onClick = { vm.open("setup", "settings") }) {
        if (SetupGuide.complete(steps)) Chip("Done", ChipKind.Ok) else Chip("$done of $total", ChipKind.Warn)
    }
}
