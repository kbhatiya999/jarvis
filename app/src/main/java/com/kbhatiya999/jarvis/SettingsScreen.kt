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
import kotlinx.coroutines.launch
import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import dev.freellm.Provider
import com.kbhatiya999.jarvis.core.memory.SetupGuide

/**
 * Settings, organised by what the person is trying to do and how often (24/3.3). From the top: the setup card until setup is done; **Every day**, the person's own list of switches drawn right here
 * (24/3.1); **Right now**, the two phone-copy actions (24/3.2); then pages grouped by task: how Jarvis behaves (Talking & voice, When Jarvis speaks up), Memory & Gemini, you and this phone (Privacy &
 * data, People & languages, Appearance), and setup (Accounts & free tiers, Advanced & diagnostics). Every row has a one-line description. A setting lives on one page; the ones under Every day are
 * also drawn there by the same control (SettingCatalog), so the two are one setting.
 */
@Composable
fun SettingsScreen(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    val ws = vm.jarvis.memory.workingSet.observe()?.takeIf { vm.jarvis.memory.currentWorkingSet() != null }
    val steps = rememberSetupSteps(vm)
    val (done, total) = SetupGuide.progress(steps)
    Page("Settings", onBack = { vm.closeScreen() }) {
        if (!SetupGuide.complete(steps)) {
            Block(tone = CardTone.Highlight) {
                Text("Finish setting up", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                Text("$done of $total done. Next: ${SetupGuide.current(steps)?.title ?: "the last step"}.", color = Ui.Text, fontSize = 14.sp)
                AppButton("Continue setup", ButtonKind.Open, compact = true) { vm.open("setup", "settings") }
            }
        }

        EveryDayRows(vm)
        PhoneCopyRows(vm)

        Group("Gemini") {
            PrefRow("Sync", "Waiting queue, Basics snapshot, Reconnect, and Test", onClick = { vm.open("gemini", "settings") }) { if (geminiTabBadge(vm)) Chip("Waiting", ChipKind.Warn) }
            PrefRow("Connector", if (settings.connectorAdded) "${com.kbhatiya999.jarvis.core.memory.GeminiSkill.CONNECTOR_NAME}, added" else "Not added yet in Gemini", onClick = { vm.open("gemini-connector", "settings") }) { Chip(if (settings.connectorAdded) "Added" else "To do", if (settings.connectorAdded) ChipKind.Ok else ChipKind.Warn) }
            PrefRow("Skill", skillSummary(settings, ws?.geminiSkillVersion), onClick = { vm.open("gemini-skill", "settings") }) { SkillChip(settings, ws?.geminiSkillVersion) }
            PrefRow("Automation", "Gemini helper, hand-off routing, and auto-fill", onClick = { vm.open("gemini-automation", "settings") })
            PrefRow("Memory", memorySummary(settings), onClick = { vm.open("memory", "settings") }, last = true) { MemoryChip(settings) }
        }

        Group("Coaching") {
            PrefRow("Voice", talkingSummary(vm), onClick = { vm.open("talking", "settings") })
            PrefRow("Proactive", jarvisSummary(vm), onClick = { vm.open("jarvis", "settings") })
            PrefRow("Limits", "Last 7 days, talk limits, ask windows, brief cooldowns, reviews", onClick = { vm.open("coaching-limits", "settings") }, last = true)
        }

        Group("Accounts") {
            PrefRow("Google accounts", settings.webEmail() ?: "Not set: the email you use with Gemini", onClick = { vm.open("google-account", "settings") })
            PrefRow("API keys", keysSummary(settings), onClick = { vm.open("accounts", "settings") }) { KeysChip(settings) }
            PrefRow("Models", modelsSummary(settings), onClick = { vm.open("models", "settings") })
            PrefRow("Usage", "Model call prompts, token sizes, and recent calls", onClick = { vm.open("calls", "settings") }, last = true)
        }

        Group("Phone") {
            PrefRow("Permissions", permissionsSummary(), onClick = { vm.open("permissions", "settings") }) { PermissionsChip() }
            PrefRow("Privacy", "Talk recordings, chats kept on this phone, export your memory", onClick = { vm.open("privacy", "settings") })
            PrefRow("Languages", languageSummary(vm), onClick = { vm.open("languages", "settings") })
            PrefRow("Appearance", themeSummary(), onClick = { vm.open("appearance", "settings") })
            PrefRow("Diagnostics", "Self-check, logs, phone copy snapshot, run setup again", onClick = { vm.open("advanced", "settings") })
            PrefRow("Help", "How Jarvis works in everyday moments", onClick = { vm.open("help", "settings") }, last = true)
        }
    }
}

/** 24/3.2 "Right now": what the phone changed on its own copy, checked or cleaned from here (it was at the bottom of Today, and only while a change was open). Same calls as Today's buttons. */
@Composable
internal fun PhoneCopyRows(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    memory.settings.live()
    val waiting = memory.changes.entries.observe().count { it.waiting }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var confirmClean by remember { mutableStateOf(false) }
    Group("Right now") {
        // 36/2.3 "Check what the phone did" opened Gemini: the Gemini tab's one hand-over now sends the phone's changes with the rest.
        PrefRow("Clean my phone copy", if (waiting == 0) "Drops what was not seen and reads your memory again" else "$waiting change${if (waiting == 1) "" else "s"} not applied yet. Drops what was not seen and reads your memory again", onClick = { confirmClean = true }, last = note == null)
        note?.let { GroupNote(it) }
    }
    if (confirmClean) {
        AlertDialog(
            onDismissRequest = { confirmClean = false },
            title = { Text("Clean my phone copy?") },
            text = { Text("This drops what the phone changed that was not seen, withdraws what it has not applied, cancels the phone's reminders for those and reads your memory again.") },
            confirmButton = { AppButton("Yes, clean my copy", ButtonKind.Danger) { confirmClean = false; note = "Cleaning…"; scope.launch { note = memory.cleanPhoneCopy() } } },
            dismissButton = { AppButton("Keep it", ButtonKind.Text) { confirmClean = false } },
        )
    }
}

/** "Wake word always on · speech model ready": the Talking & voice row in one line. */
@Composable
private fun talkingSummary(vm: JarvisViewModel): String {
    val word = when (vm.wakeMode) {
        com.kbhatiya999.jarvis.core.ActiveMode.WAKE_ALWAYS -> "Listens for “Jarvis” always"
        com.kbhatiya999.jarvis.core.ActiveMode.WAKE_CONVERSATION -> "Listens for “Jarvis” while talking"
        else -> "Does not listen for “Jarvis”"
    }
    return "$word · how a talk goes"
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

/** "3 of 4 keys working": the API keys row in one line. */
@Composable
internal fun keysSummary(settings: MemorySettings): String {
    settings.live()
    val working = Provider.entries.count { settings.keyUsable(it) }
    val expected = Provider.entries.count { !it.optional || settings.key(it) != null }
    return "$working of $expected keys working"
}

/** "3 of 4 keys working · you@gmail.com": summary for the Every day Accounts shortcut. */
@Composable
internal fun accountsSummary(settings: MemorySettings): String {
    settings.live()
    return keysSummary(settings) + " · " + (settings.webEmail() ?: "no Google email yet")
}

@Composable
internal fun modelsSummary(settings: MemorySettings): String {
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

/** One-line summary of the Gemini skill state for Settings. */
@Composable
internal fun skillSummary(settings: MemorySettings, remoteVersion: String?): String {
    settings.live()
    val current = com.kbhatiya999.jarvis.core.memory.SkillText.SKILL_VERSION
    val older = remoteVersion != null && remoteVersion != current
    return when {
        !settings.skillAdded -> "Not added yet"
        older -> "Older than this app ($current)"
        settings.geminiTested -> "Version $current, tested"
        else -> "Version $current"
    }
}

@Composable
internal fun SkillChip(settings: MemorySettings, remoteVersion: String?) {
    settings.live()
    val older = remoteVersion != null && remoteVersion != com.kbhatiya999.jarvis.core.memory.SkillText.SKILL_VERSION
    Chip(
        if (!settings.skillAdded) "To do" else if (older) "Older" else "Current",
        if (!settings.skillAdded || older) ChipKind.Warn else ChipKind.Ok,
    )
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

/**
 * 24/4.3 Privacy & data: what stays on the phone and how to get rid of it. The recordings' two settings are the catalog's controls (also under Every day); clearing the chats and exporting the
 * memory were under Help and Memory's three dots.
 */
@Composable
fun PrivacyScreen(vm: JarvisViewModel) {
    var confirmForget by remember { mutableStateOf(false) }
    Page("Privacy", onBack = { vm.closeScreen() }) {
        Group("Talk recordings") {
            GroupNote("What this phone keeps, and how to delete it. Recordings and chats never go into your Neo4j memory or a backup.")
            SettingRow("keep-recordings", vm)
            SettingRow("delete-recordings", vm, last = true)
        }
        Group("Chats") { PrefRow("Clear all Jarvis chats", "Deletes every chat with Jarvis from this phone. Friends' chats and your Neo4j memory are not touched", onClick = { confirmForget = true }, last = true) }
        Group("Your memory") { PrefRow("Export memory", "Save a copy of what Jarvis remembers", onClick = { vm.open("memory-export", "privacy") }, last = true) }
    }
    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            title = { Text("Clear all Jarvis chats?") },
            text = { Text("Every talk and typed chat with Jarvis is deleted from this phone. Friends' chats and your Neo4j memory are not touched. This can't be undone.") },
            confirmButton = { AppButton("Clear", ButtonKind.Danger) { confirmForget = false; vm.clearMemory(); vm.closeScreen() } },
            dismissButton = { AppButton("Cancel", ButtonKind.Text) { confirmForget = false } },
        )
    }
}

/**
 * 24/4.5 Advanced & diagnostics (was Help, with Models): for when something is wrong or the setup needs doing again, and the developer's views: model order and allowed lists, the self-check, the
 * log, the prompt of each model call. Nothing here is needed day to day.
 */
@Composable
internal fun MemoryChip(settings: MemorySettings) {
    when (settings.live().memoryState) {
        MemoryState.READY -> Chip("Ready", ChipKind.Ok)
        MemoryState.NO_LOGIN -> Chip("Sign in", ChipKind.Warn)
        else -> Chip("Check", ChipKind.Warn)
    }
}

@Composable
fun AdvancedScreen(vm: JarvisViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val ws = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }
    val clock = vm.jarvis.agent.clock
    val wakeLog = settings.wakeLog()
    var details by remember { mutableStateOf(false) }
    val version = remember { try { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() } catch (e: Exception) { "" } }
    Page("Diagnostics", onBack = { vm.closeScreen() }) {
        Group("When something is wrong") {
            GroupNote("For checking device health, logs, and restarting setup.")
            PrefRow("Self-check", "Tests each part and says which one is not working", onClick = { vm.open("check", "advanced") })
            PrefRow("Logs", "What Jarvis did, to read or share", onClick = { vm.open("logs", "advanced") })
            PrefRow("Run setup again", "The step-by-step setup, from the start", onClick = { settings.setupHidden = false; vm.open("setup", "advanced") }, last = version.isEmpty())
            if (version.isNotEmpty()) GroupNote("Version $version")
        }
        // 41/3.1 Moved off Today ("What it knows") into Diagnostics.
        Block("Phone copy snapshot") {
            Hint(
                (ws?.let { "Memory read ${clock.describe(it.readAt)} · " } ?: "Nothing read yet · ") +
                    "talks today ${if (wakeLog.day == clock.localDate(System.currentTimeMillis())) wakeLog.spokenToday else 0}" + (if (settings.dailyCap > 0) " of ${settings.dailyCap}" else "") +
                    (if (wakeLog.ignoredInARow >= 2) " · waits longer after talks that get no answer" else ""),
            )
            if (ws != null) {
                AppButton(if (details) "Hide what it knows" else "Everything it knows", ButtonKind.Text) { details = !details }
                if (details) Text(com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.render(ws, clock::describe, privateAllowed = true), fontSize = 13.sp, modifier = Modifier.well().padding(10.dp))
            }
        }
    }
}

@Composable
private fun languageSummary(vm: JarvisViewModel): String =
    vm.jarvis.languages.codes.observe().joinToString(", ") { com.kbhatiya999.jarvis.core.Languages.label(it) }.ifEmpty { "Default" }
