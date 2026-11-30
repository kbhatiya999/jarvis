package com.kbhatiya999.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.Provider
import com.kbhatiya999.jarvis.core.memory.SetupGuide

/**
 * Settings: Essentials on top (the few settings the person chose as the ones that matter most), then six pages, each with its state in one line, in the order people ask the
 * questions: Jarvis (when and how it talks), Models & keys, Memory, Gemini app, People & language, Help. A setting lives on one of them; the ones on Essentials are also drawn there,
 * by the same control, so the two are one setting. Anywhere else a setting only shows its state and leads here. Setup shows as a card until it is finished.
 */
@Composable
fun SettingsScreen(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    val requests = vm.jarvis.contacts.requests.observe()
    val steps = rememberSetupSteps(vm)
    val (done, total) = SetupGuide.progress(steps)
    Page("Settings", null) {
        if (!SetupGuide.complete(steps)) {
            AppCard(tone = CardTone.Highlight) {
                Text("Finish setting up", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                Text("$done of $total done. Next: ${SetupGuide.current(steps)?.title ?: "the last step"}.", color = Ui.Text, fontSize = 14.sp)
                AppButton("Continue setup") { vm.open("setup", "settings") }
            }
        }

        Group { PrefRow("Essentials", "${EssentialsStore.ids(LocalContext.current).size} settings that matter most, in one place", onClick = { vm.open("essentials", "settings") }, last = true) }

        SectionLabel("Accounts")
        Group { PrefRow("Accounts", accountsSummary(settings), onClick = { vm.open("accounts", "settings") }, last = true) { KeysChip(settings) } }

        SectionLabel("Jarvis")
        Group { PrefRow("Jarvis", jarvisSummary(vm), onClick = { vm.open("jarvis", "settings") }, last = true) }

        SectionLabel("Models, memory, Gemini")
        Group {
            PrefRow("Models", modelsSummary(settings), onClick = { vm.open("models", "settings") })
            PrefRow("Memory", memorySummary(settings), onClick = { vm.open("memory", "settings") }) { MemoryChip(settings) }
            PrefRow("Gemini app", geminiSummary(settings), onClick = { vm.open("gemini-app", "settings") }, last = true) { GeminiChip(settings) }
        }

        SectionLabel("You")
        Group {
            PrefRow("People & language", "${vm.jarvis.contacts.contacts.observe().size} contacts · ${languageSummary(vm)}", onClick = { vm.open("people", "settings") }, last = true) {
                if (requests.isNotEmpty()) Chip("${requests.size} new", ChipKind.Warn)
            }
        }

        SectionLabel("Look")
        Group { PrefRow("Appearance", themeSummary(), onClick = { vm.open("appearance", "settings") }, last = true) }

        SectionLabel("Help")
        Group { PrefRow("Help", "Self-check, logs, run setup again", onClick = { vm.open("help", "settings") }, last = true) }
    }
}

/** "Out loud · balanced · quiet 11 pm to 7 am": the Jarvis page in one line. */
@Composable
internal fun jarvisSummary(vm: JarvisViewModel): String {
    val settings = vm.jarvis.memory.settings.live()
    val active = vm.jarvis.active
    val how = when {
        !settings.proactive -> "Waits for you"
        active.enabled && ActiveModeService.running -> "Out loud"
        else -> "Notifications"
    }
    return how + " · " + limitsLabel(settings, active) + if (active.quietHours) " · quiet " + HourRange.describe(active.quietRanges).removePrefix("quiet ") else ""
}

/** "3 of 4 keys working · you@gmail.com": the Accounts row in one line. */
@Composable
internal fun accountsSummary(settings: MemorySettings): String {
    settings.live()
    val working = Provider.entries.count { settings.keyUsable(it) }
    val expected = Provider.entries.count { !it.optional || settings.key(it) != null }
    return "$working of $expected keys working · " + (settings.webEmail() ?: "no Google email yet")
}

@Composable
private fun modelsSummary(settings: MemorySettings): String {
    settings.live()
    val working = Provider.entries.count { settings.keyUsable(it) }
    // An optional provider counts only once it has a key.
    val expected = Provider.entries.count { !it.optional || settings.key(it) != null }
    return (if (settings.autoRanking) "Automatic ranking" else "Ranked by hand") + " · $working of $expected keys working"
}

@Composable
internal fun memorySummary(settings: MemorySettings): String = when (settings.live().memoryState) {
    MemoryState.NO_LOGIN -> "Not signed in"
    MemoryState.UNTESTED -> "Signed in, not checked yet"
    MemoryState.NOT_SET_UP -> "Signed in, database not set up"
    MemoryState.READY -> "Signed in · database ready"
}

@Composable
private fun geminiSummary(settings: MemorySettings): String {
    settings.live()
    return when {
        settings.geminiSkipped -> "Skipped: Jarvis runs only on this phone"
        settings.geminiTested -> "Connector and skill added · tested"
        settings.connectorAdded && settings.skillAdded -> "Connector and skill added · not tested"
        settings.connectorAdded -> "Connector added · skill not yet"
        else -> "Not set up"
    }
}

@Composable
internal fun MemoryChip(settings: MemorySettings) {
    when (settings.live().memoryState) {
        MemoryState.READY -> Chip("Ready", ChipKind.Ok)
        MemoryState.NO_LOGIN -> Chip("Sign in", ChipKind.Warn)
        else -> Chip("Check", ChipKind.Warn)
    }
}

@Composable
private fun GeminiChip(settings: MemorySettings) {
    settings.live()
    when {
        settings.geminiSkipped -> Chip("Skipped", ChipKind.Neutral)
        settings.geminiTested -> Chip("Works", ChipKind.Ok)
        settings.connectorAdded && settings.skillAdded -> Chip("Test", ChipKind.Warn)
        else -> Chip("Set up", ChipKind.Warn)
    }
}

@Composable
internal fun KeysChip(settings: MemorySettings) {
    settings.live()
    val failing = Provider.entries.mapNotNull { p -> settings.activeKey(p)?.let { k -> if (settings.keyHealth(p, k.id)?.ok == false) p.label else null } }
    when {
        failing.isNotEmpty() -> Chip("${failing.first()} failing", ChipKind.Bad)
        settings.missingKeys().isNotEmpty() -> Chip("Keys missing", ChipKind.Warn)
        else -> Chip("OK", ChipKind.Ok)
    }
}

/** Help: self-check, logs, setup again, forgetting the chat, and which version this is. */
@Composable
fun HelpScreen(vm: JarvisViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var confirmForget by remember { mutableStateOf(false) }
    val version = remember { try { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() } catch (e: Exception) { "" } }
    Page("Help", onBack = { vm.closeScreen() }) {
        Group {
            PrefRow("Self-check", "Tests each part and says which one is not working", onClick = { vm.open("check", "help") })
            PrefRow("Logs", "What Jarvis did, to read or share", onClick = { vm.open("logs", "help") })
            PrefRow("Model calls", "The prompt of each call to a model and what it weighed", onClick = { vm.open("calls", "help") })
            PrefRow("Run setup again", "The step-by-step setup, from the start", onClick = { vm.jarvis.memory.settings.setupHidden = false; vm.open("setup", "help") }, last = true)
        }
        Group { PrefRow("Forget the conversation", "Clears this chat. Your Neo4j memory is not touched", onClick = { confirmForget = true }, last = true) }
        if (version.isNotEmpty()) Hint("Version $version")
    }
    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Forget the conversation?") },
            text = { Text("Jarvis will lose its memory of everything said so far in this chat. Your Neo4j memory is not touched. This can't be undone.") },
            confirmButton = { AppButton("Forget", ButtonKind.Danger) { confirmForget = false; vm.clearMemory(); vm.closeScreen() } },
            dismissButton = { AppButton("Cancel", ButtonKind.Text) { confirmForget = false } },
        )
    }
}

/** People & language: contacts and languages. */
@Composable
fun PeopleScreen(vm: JarvisViewModel) {
    val requests = vm.jarvis.contacts.requests.observe()
    Page("People & language", onBack = { vm.closeScreen() }) {
        Group {
            PrefRow("Contacts", "${vm.jarvis.contacts.contacts.observe().size} contacts", onClick = { vm.open("contacts", "people") }) {
                if (requests.isNotEmpty()) Chip("${requests.size} new", ChipKind.Warn)
            }
            PrefRow("Languages", languageSummary(vm), onClick = { vm.open("languages", "people") }, last = true)
        }
    }
}

@Composable
private fun languageSummary(vm: JarvisViewModel): String =
    vm.jarvis.languages.codes.observe().joinToString(", ") { com.kbhatiya999.jarvis.core.Languages.label(it) }.ifEmpty { "Default" }
