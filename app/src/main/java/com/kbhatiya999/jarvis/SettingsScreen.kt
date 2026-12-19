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
import com.kbhatiya999.jarvis.core.presenter.SettingsGroup
import com.kbhatiya999.jarvis.living.LocalLook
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
    val look = LocalLook.current
    var query by remember { mutableStateOf("") }
    val q = query.trim()
    Page("Settings", onBack = { vm.closeScreen() }) {
        androidx.compose.material3.OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search settings…") },
            singleLine = true,
            colors = monolithFieldColors(),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        if (q.isNotEmpty()) {
            SettingsSearchResults(vm, q, settings, skillSummary(settings, ws))
            return@Page
        }
        if (!SetupGuide.complete(steps)) {
            Block(tone = CardTone.Highlight) {
                Text("Finish setting up", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = look.text)
                LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth(), color = look.go, trackColor = look.line)
                Text("$done of $total done. Next: ${SetupGuide.current(steps)?.title ?: "the last step"}.", color = look.muted, fontSize = 14.sp)
                AppButton("Continue setup", ButtonKind.Open, compact = true) { vm.open("setup", "settings") }
            }
        }

        EveryDayRows(vm)
        VoiceRoutineTriggersCard(vm, settings)
        PhoneCopyRows(vm)

        // 78/1.3 a setup step that was ready and needs doing again: a badge per Settings group, one tap to the screen that fixes it
        val expired = vm.jarvis.memory.setupExpired()
        if (expired.isNotEmpty()) {
            Block(tone = CardTone.Highlight) {
                Text("Needs your attention", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = look.amber)
                expired.forEach { e ->
                    PrefRow(e.cause, e.group.label, onClick = { e.route?.let { vm.open(it, "settings") } }) { Chip("Fix", ChipKind.Warn) }
                }
            }
        }

        // 76/4.3 The seven groups, in this order (SettingsGroup); a group whose setup step needs doing again shows a number after its name (78/1.3)
        val badges = com.kbhatiya999.jarvis.core.setup.SetupEngine.badges(expired)
        fun title(g: SettingsGroup) = g.label + (badges[g]?.takeIf { it > 0 }?.let { " ($it)" } ?: "")

        Group(title(SettingsGroup.GEMINI_MEMORY)) {
            PrefRow("Sync", "Waiting queue, hand-over to Gemini, Horizon snapshot, Reconnect, and Test", onClick = { vm.open("gemini", "settings") }) { if (geminiTabBadge(vm)) Chip("Waiting", ChipKind.Warn) }
            PrefRow("Connector", if (settings.connectorAdded) "${com.kbhatiya999.jarvis.core.memory.GeminiSkill.CONNECTOR_NAME}, added" else "Not added yet in Gemini", onClick = { vm.open("gemini-connector", "settings") })
            PrefRow("Skill", skillSummary(settings, ws), onClick = { vm.open("gemini-skill", "settings") }) { SkillChip(settings, ws) }
            PrefRow("Automation", "Gemini helper, hand-off routing, and auto-fill", onClick = { vm.open("gemini-automation", "settings") })
            PrefRow("Google accounts", settings.webEmail() ?: "Not set: the email you use with Gemini", onClick = { vm.open("google-account", "settings") })
            PrefRow("Memory", memorySummary(settings), onClick = { vm.open("memory", "settings") }, last = true) { MemoryChip(settings) }
        }

        Group(title(SettingsGroup.COACHING_VOICE)) {
            PrefRow("Voice", talkingSummary(vm), onClick = { vm.open("talking", "settings") })
            PrefRow("Proactive", jarvisSummary(vm), onClick = { vm.open("jarvis", "settings") })
            PrefRow("Limits", "Last 7 days, talk limits, ask windows, snapshot cooldowns, reviews", onClick = { vm.open("coaching-limits", "settings") })
            PrefRow("Google Home Automation", "Hey Google routine wake & lock-screen setup", onClick = { vm.open("routine", "settings") }, last = true)
        }

        Group(title(SettingsGroup.MODELS_KEYS)) {
            PrefRow("API keys", keysSummary(settings), onClick = { vm.open("accounts", "settings") }) { KeysChip(settings) }
            PrefRow("Models", modelsSummary(settings), onClick = { vm.open("models", "settings") }, last = true)
        }

        Group(title(SettingsGroup.PERMISSIONS_PHONE)) {
            PrefRow("Permissions", permissionsSummary(), onClick = { vm.open("permissions", "settings") }, last = true) { PermissionsChip() }
        }

        Group(title(SettingsGroup.LOOK_LANGUAGE)) {
            PrefRow("Languages", languageSummary(vm), onClick = { vm.open("languages", "settings") })
            PrefRow("Appearance", themeSummary(), onClick = { vm.open("appearance", "settings") })
            PrefRow("Persona plugins", personaSummary(settings), onClick = { vm.open("persona-plugins", "settings") })
            PrefRow("Stage", "The full-screen persona: tap, long press, swipe up", onClick = { vm.open("stage", "settings") }, last = true)
        }

        Group(title(SettingsGroup.PRIVACY_DATA)) {
            PrefRow("Privacy", "Talk recordings, chats kept on this phone, export your memory", onClick = { vm.open("privacy", "settings") }, last = true)
        }

        var advancedOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        Group(title(SettingsGroup.HELP_ADVANCED)) {
            PrefRow("Help", "How Jarvis works in everyday moments", onClick = { vm.open("help", "settings") })
            // The Advanced fold starts closed: Usage, Logs, Phone copy snapshot, Run setup again, Custom model entry (SettingsGroup.ADVANCED_ENTRIES)
            PrefRow("Advanced", SettingsGroup.ADVANCED_ENTRIES.joinToString(", "), onClick = { advancedOpen = !advancedOpen }, last = !advancedOpen) { Text(if (advancedOpen) "▾" else "▸", color = look.muted) }
            if (advancedOpen) {
                PrefRow("Usage", "Model call prompts, token sizes, and recent calls", onClick = { vm.open("calls", "settings") })
                PrefRow("Logs", "What Jarvis did, to read or share", onClick = { vm.open("logs", "settings") })
                PrefRow("Phone copy snapshot", "What the phone's copy of your memory holds", onClick = { vm.open("advanced", "settings") })
                PrefRow("Run setup again", "The step-by-step setup, from the start", onClick = { settings.setupHidden = false; vm.open("setup", "settings") })
                PrefRow("Custom model entry", "Add a model id the list does not have", onClick = { vm.open("models", "settings") }, last = true)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SettingsSearchResults(
    vm: JarvisViewModel,
    q: String,
    settings: MemorySettings,
    skillSummaryLine: String,
) {
    settings.live()
    val allRows = listOf(
        Triple("Sync", "Waiting queue, Horizon snapshot, Reconnect, and Test", "gemini"),
        Triple("Connector", if (settings.connectorAdded) "${com.kbhatiya999.jarvis.core.memory.GeminiSkill.CONNECTOR_NAME}, added" else "Not added yet in Gemini", "gemini-connector"),
        Triple("Skill", skillSummaryLine, "gemini-skill"),
        Triple("Google Home Automation", "Hey Google routine wake & lock-screen setup", "routine"),
        Triple("Automation", "Gemini helper, hand-off routing, and auto-fill", "gemini-automation"),
        Triple("Memory", memorySummary(settings), "memory"),
        Triple("Voice", talkingSummary(vm), "talking"),
        Triple("Proactive", jarvisSummary(vm), "jarvis"),
        Triple("Limits", "Last 7 days, talk limits, ask windows, snapshot cooldowns, reviews", "coaching-limits"),
        Triple("Google accounts", settings.webEmail() ?: "Not set: the email you use with Gemini", "google-account"),
        Triple("API keys", keysSummary(settings), "accounts"),
        Triple("Models", modelsSummary(settings), "models"),
        Triple("Usage", "Model call prompts, token sizes, and recent calls", "calls"),
        Triple("Permissions", permissionsSummary(), "permissions"),
        Triple("Privacy", "Talk recordings, chats kept on this phone, export your memory", "privacy"),
        Triple("Languages", languageSummary(vm), "languages"),
        Triple("Appearance", themeSummary(), "appearance"),
        Triple("Persona plugins", personaSummary(settings), "persona-plugins"),
        Triple("Stage", "The full-screen persona: tap, long press, swipe up", "stage"),
        Triple("Diagnostics", "Self-check, logs, phone copy snapshot, run setup again", "advanced"),
        Triple("Logs", "What Jarvis did, to read or share", "logs"),
        Triple("Run setup again", "The step-by-step setup, from the start", "setup"),
        Triple("Stealth mode", "Hide titles, persona art, sound and notification text", "privacy"),
        Triple("Search mode", "How search on this phone matches words", "advanced"),
        Triple("Help", "How Jarvis works in everyday moments", "help"),
    )
    val matches = allRows.filter { (t, d, _) -> t.contains(q, ignoreCase = true) || d.contains(q, ignoreCase = true) }
    Group("Results") {
        if (matches.isEmpty()) {
            GroupNote("No matching settings.")
        } else {
            matches.forEachIndexed { idx, (t, d, route) ->
                PrefRow(t, d, onClick = {
                    if (route == "setup") settings.setupHidden = false
                    vm.open(route, "settings")
                }, last = idx == matches.lastIndex)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun VoiceRoutineTriggersCard(vm: JarvisViewModel, settings: MemorySettings) {
    settings.live()
    val look = LocalLook.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    fun copyText(label: String) {
        clipboard.setText(androidx.compose.ui.text.AnnotatedString(label))
        android.widget.Toast.makeText(context, "Copied: $label", android.widget.Toast.LENGTH_SHORT).show()
    }
    fun triggerMode(hyper: Boolean) {
        val mic = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.RECORD_AUDIO,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!mic) {
            vm.open("permissions", "settings")
            return
        }
        val appSettings = Settings(context)
        appSettings.activeEnabled = true
        if (hyper) appSettings.hyper = true
        if (!ActiveModeService.running) ActiveModeService.start(context)
        ActiveModeService.refreshWake(context)
        val msg = if (hyper) "Hyper Mode started via external trigger" else "Active Mode started via external trigger"
        android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
    }

    Block {
        Text("Voice & Routine Triggers", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = look.text)
        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            Text(
                "Auto-start Active Mode when Jarvis opens",
                color = look.text,
                fontSize = 14.sp,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            androidx.compose.material3.Switch(
                checked = settings.wakeActiveOnOpen,
                onCheckedChange = { settings.wakeActiveOnOpen = it },
                colors = monolithSwitchColors(),
            )
        }
        var routineStarter by remember { mutableStateOf("Activate listener") }
        androidx.compose.material3.OutlinedTextField(
            value = routineStarter,
            onValueChange = { routineStarter = it },
            label = { Text("Google Home starter phrase") },
            singleLine = true,
            colors = monolithFieldColors(),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AppButton("Test Active Mode", ButtonKind.Open, compact = true) {
                triggerMode(hyper = false)
            }
            AppButton("Test Hyper Mode", ButtonKind.Open, compact = true) {
                triggerMode(hyper = true)
            }
        }
        AppButton("Auto-Setup Google Home Wake (Accessibility)", ButtonKind.Primary, compact = true) {
            GoogleHomeRoutineSetupAutomator.start(context, routineStarter)
        }
        Text("Tap to copy Gemini test phrases:", color = look.muted, fontSize = 12.sp)
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                "Open Active Mode in Jarvis",
                "Open Voice Listener in Jarvis",
                "Open Hyper Mode in Jarvis",
                "jarvis://active-mode",
                "jarvis://hyper-mode",
            ).forEach { phrase ->
                AppButton("Copy: $phrase", ButtonKind.Open, compact = true) {
                    copyText(phrase)
                }
            }
        }
        Text(
            "Google Home Personal Routine: add non-persona starter \"Activate listener\" → action Open app → Jarvis.",
            color = look.muted,
            fontSize = 12.sp,
        )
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
        val look = LocalLook.current
        AlertDialog(
            onDismissRequest = { confirmClean = false },
            containerColor = look.sheet,
            titleContentColor = look.text,
            textContentColor = look.text,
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

/** One-line summary of the Gemini skill state for Settings (46/1.2 unified with Sync & Skill screen). */
@Composable
internal fun skillSummary(settings: MemorySettings, ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): String {
    settings.live()
    return com.kbhatiya999.jarvis.core.memory.SkillUpdate.describe(
        ws?.handshake, known = ws != null && ws.ready, skillAdded = settings.skillAdded, tested = settings.geminiTested,
    ).settingsSummary
}

@Composable
internal fun SkillChip(settings: MemorySettings, ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?) {
    settings.live()
    val d = com.kbhatiya999.jarvis.core.memory.SkillUpdate.describe(
        ws?.handshake, known = ws != null && ws.ready, skillAdded = settings.skillAdded, tested = settings.geminiTested,
    )
    Chip(d.chipLabel, if (d.warn) ChipKind.Warn else ChipKind.Ok)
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
    val look = LocalLook.current
    var confirmForget by remember { mutableStateOf(false) }
    val privacy = vm.jarvis.memory.settings.live()
    Page("Privacy", onBack = { vm.closeScreen() }) {
        Group("Shared spaces") {
            PrefRow("Stealth mode", if (privacy.stealthMode) "On: titles, art, sound and notification text are hidden" else "Off", onClick = { privacy.stealthMode = !privacy.stealthMode }, last = true) { Text(if (privacy.stealthMode) "On" else "Off", color = if (privacy.stealthMode) look.go else look.muted) }
        }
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
            containerColor = look.sheet,
            titleContentColor = look.text,
            textContentColor = look.text,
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
    val look = LocalLook.current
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
        // 83/1.1
        Group("Search on this phone") {
            val modes = listOf("auto" to "Auto", "fast" to "Fast", "hybrid" to "Hybrid")
            PrefRow("Search mode", "Hybrid also matches synonyms. Tap to change", onClick = { settings.searchMode = modes[(modes.indexOfFirst { it.first == settings.searchMode } + 1) % modes.size].first }, last = true) { Text(modes.first { it.first == settings.searchMode }.second, color = look.muted) }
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
                if (details) Text(com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.render(ws, clock::describe, privateAllowed = true), fontSize = 13.sp, color = look.text, modifier = Modifier.well().padding(10.dp))
            }
        }
    }
}

@Composable
private fun languageSummary(vm: JarvisViewModel): String =
    vm.jarvis.languages.codes.observe().joinToString(", ") { com.kbhatiya999.jarvis.core.Languages.label(it) }.ifEmpty { "Default" }
