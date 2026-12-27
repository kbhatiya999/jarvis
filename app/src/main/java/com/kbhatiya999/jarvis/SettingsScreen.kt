package com.kbhatiya999.jarvis

import com.kbhatiya999.jarvis.core.ListenMode
import com.kbhatiya999.jarvis.core.SettingsMerged
import com.kbhatiya999.jarvis.core.memory.Memory
import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.kbhatiya999.jarvis.core.presenter.SettingsGroup
import com.kbhatiya999.jarvis.domain.HeavyMoment
import com.kbhatiya999.jarvis.living.LivingType
import com.kbhatiya999.jarvis.living.LocalLook
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.app.AppChoices
import com.kbhatiya999.jarvis.core.app.ModelsFacade
import com.kbhatiya999.jarvis.core.memory.MemoryState
import dev.freellm.Provider
import com.kbhatiya999.jarvis.core.memory.SetupGuide

/** 145/40.132 Short Settings page: Stop listening while I pay, Help now, Trusted person, one Fix line when broken, then six plain rows (Quiet, Voice, Reminders, My memory and password, Looks, Help). Technical rows live inside Help under "For whoever is fixing this". Nothing removed. */
@Composable
fun SettingsScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val choices = vm.jarvis.app.choices.live()
    val shell = vm.jarvis.app.shell
    val listening = rememberActiveSwitch(vm)
    var changed by remember { androidx.compose.runtime.mutableIntStateOf(0) } // these values are not observable
    fun set(change: () -> Unit) { change(); changed++ }
    changed
    val fanOn = remember(changed) { FanExtras.on(context) }
    val (permStatus, _) = rememberPermissionStatus()
    val rev = HeavyMomentStore.revision
    val trusted = remember(context, rev) { HeavyMomentStore.trustedPerson(context) }
    val phonePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            HeavyMomentStore.readPickedPhone(context, result.data?.data)?.let { person ->
                HeavyMomentStore.saveTrustedPerson(context, person)
            }
        }
    }
    var showAllExpired by rememberSaveable { mutableStateOf(false) }

    Page("Settings", onBack = { vm.closeScreen() }) {
        PauseRow(vm)

        Group("Support") {
            PrefRow(
                HeavyMoment.HELP_NOW_LABEL,
                HeavyMoment.HELP_NOW_SUMMARY_SETTINGS_SCREEN,
                onClick = { HeavyMomentStore.openHelpNow() },
            )
            PrefRow(
                HeavyMoment.TRUSTED_PERSON_TITLE,
                trusted?.let { HeavyMoment.trustedPersonSummary(it.name, it.number) } ?: HeavyMoment.TRUSTED_PERSON_EMPTY_SUMMARY,
                onClick = { runCatching { phonePicker.launch(HeavyMomentStore.pickTrustedPhoneIntent()) } },
                last = true,
            )
        }

        // One Fix line only when a setup step that was ready needs doing again; extra fixes expand inline so every Fix link still lands.
        val expired = vm.jarvis.app.setup.setupExpired()
        if (expired.isNotEmpty()) Block(tone = CardTone.Highlight) {
            val first = expired.first()
            PrefRow(first.cause, null, onClick = { first.route?.let { vm.open(it, "settings") } }, last = expired.size == 1) {
                Chip("Fix", ChipKind.Warn)
            }
            if (expired.size > 1) {
                val rest = expired.drop(1)
                PrefRow(
                    if (showAllExpired) "Hide other fixes" else "Show ${rest.size} more",
                    onClick = { showAllExpired = !showAllExpired },
                    last = !showAllExpired,
                )
                if (showAllExpired) {
                    rest.forEachIndexed { idx, e ->
                        PrefRow(
                            e.cause,
                            null,
                            onClick = { e.route?.let { vm.open(it, "settings") } },
                            last = idx == rest.lastIndex,
                        ) { Chip("Fix", ChipKind.Warn) }
                    }
                }
            }
        }

        val quietUntil = choices.quietUntil
        val quiet = quietUntil > System.currentTimeMillis()
        fun hush(q: Memory.QuietFor) = set { QuietMode.stopSounds(context, vm); shell.quietFor(q) }
        val quietText = if (quiet) "Silent till ${java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date(quietUntil))}" else "Not silenced"
        val reminderSummary = when {
            !permStatus.notifications && !permStatus.batteryUnrestricted -> "Notifications off · battery saving on"
            !permStatus.notifications -> "Notifications are off"
            !permStatus.batteryUnrestricted -> "Battery saving is on"
            else -> "Notifications and battery on"
        }

        Group {
            DailyChoiceInline(
                "Quiet",
                "$quietText · quiet hours, my day, weekly review",
                listOf("1 hour" to false, "Till 6 pm" to false, "Till 7 am" to false, "Off" to !quiet),
                onClick = { vm.open("jarvis", "settings") },
            ) { i -> if (i == 3) set { shell.clearQuiet() } else hush(listOf(Memory.QuietFor.HOUR, Memory.QuietFor.EVENING, Memory.QuietFor.TOMORROW)[i]) }
            PrefRow(
                "Voice",
                "${if (listening.mode == ListenMode.OFF) "not listening" else "listening"}; ${languageSummary(vm)}",
                onClick = { vm.open("talking", "settings") },
            )
            PrefRow(
                "Reminders",
                reminderSummary,
                onClick = { vm.open("permissions", "settings") },
            )
            PrefRow(
                "My memory and password",
                "${memorySummary(choices)} · data and privacy",
                onClick = { vm.open("memory", "settings") },
            ) { MemoryChip(choices) }
            PrefRow(
                "Looks",
                "${themeSummary()}; ${if (fanOn) "extras on" else "extras off"}",
                onClick = { vm.open("appearance", "settings") },
            )
            PrefRow(
                "Help",
                "Everyday guide and tools for fixing",
                onClick = { vm.open("help", "settings") },
                last = true,
            )
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DailyChoiceInline(
    title: String,
    now: String,
    options: kotlin.collections.List<Pair<String, Boolean>>,
    onClick: (() -> Unit)? = null,
    last: Boolean = false,
    pick: (Int) -> Unit,
) {
    val look = LocalLook.current
    Column {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick).heightIn(min = 44.dp) else it },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = LivingType.body.copy(fontWeight = FontWeight.Medium), color = look.text)
                    Text(now, style = LivingType.small, color = look.muted)
                }
                if (onClick != null) Text("›", color = look.muted, fontSize = 20.sp)
            }
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEachIndexed { i, (label, on) -> AppButton(label, if (on) ButtonKind.Primary else ButtonKind.Secondary, compact = true) { pick(i) } }
            }
        }
        if (!last) HorizontalDivider(color = look.line, thickness = 0.7.dp)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DailyChoice(title: String, now: String, options: kotlin.collections.List<Pair<String, Boolean>>, pick: (Int) -> Unit) {
    val look = LocalLook.current
    Block {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = look.text)
        Text(now, fontSize = 14.sp, color = look.muted)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEachIndexed { i, (label, on) -> AppButton(label, if (on) ButtonKind.Primary else ButtonKind.Secondary, compact = true) { pick(i) } }
        }
    }
}

/**
 * Settings, organised by what the person is trying to do and how often (24/3.3). From the top: the setup card until setup is done; **Every day**, the person's own list of switches drawn right here
 * (24/3.1); **Right now**, the two phone-copy actions (24/3.2); then pages grouped by task: how Jarvis behaves (Talking & voice, When Jarvis speaks up), Memory & Gemini, you and this phone (Privacy &
 * data, People & languages, Appearance), and setup (Accounts & free tiers, Advanced & diagnostics). Every row has a one-line description. A setting lives on one page; the ones under Every day are
 * also drawn there by the same control (SettingCatalog), so the two are one setting.
 */
@Composable
fun SetupRepairScreen(vm: JarvisViewModel) {
    val settings = vm.jarvis.app.choices.live()
    val shell = vm.jarvis.app.shell
    val models = vm.jarvis.app.models.live()
    val setup = vm.jarvis.app.setup
    val context = LocalContext.current
    val ws = shell.workingSet.observe()?.takeIf { shell.currentWorkingSet() != null }
    val steps = rememberSetupSteps(vm)
    val (done, total) = SetupGuide.progress(steps)
    val (permStatus, refreshPerms) = rememberPermissionStatus()
    var fixOpened by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    val q = query.trim()
    val look = LocalLook.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refreshPerms()
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Page("Something is not working", onBack = { vm.closeScreen() }) {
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
            SettingsSearchResults(vm, q, settings, models, skillSummary(settings, ws))
            return@Page
        }
        // T132 + ADR-038: show the one real blocker first, and say "Done" when the person returns fixed.
        val fixedNotifs = fixOpened == "notifications" && permStatus.notifications
        val fixedMic = fixOpened == "mic" && permStatus.microphone
        val fixedBattery = fixOpened == "battery" && permStatus.batteryUnrestricted
        when {
            fixedNotifs -> Block(tone = CardTone.Highlight) {
                Text("Done.", fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = look.go)
                Text("Notifications are on now, so reminders can reach you.", color = look.muted, fontSize = 14.sp)
            }
            fixedMic -> Block(tone = CardTone.Highlight) {
                Text("Done.", fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = look.go)
                Text("Microphone is allowed now.", color = look.muted, fontSize = 14.sp)
            }
            fixedBattery -> Block(tone = CardTone.Highlight) {
                Text("Done.", fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = look.go)
                Text("Battery is unrestricted now.", color = look.muted, fontSize = 14.sp)
            }
            !permStatus.notifications -> Block(tone = CardTone.Highlight) {
                Text("Notifications are off.", fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = look.text)
                Text("So nothing can reach you when the app is closed. Tap Open, switch on \"Allow notifications\", then come back.", color = look.muted, fontSize = 14.sp)
                androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, androidx.compose.ui.Alignment.End)) {
                    AppButton("Later", ButtonKind.Text, compact = true) { vm.closeScreen() }
                    AppButton("Open", ButtonKind.Primary, compact = true) { fixOpened = "notifications"; openNotificationSettings(context) }
                }
            }
            !permStatus.microphone -> Block(tone = CardTone.Highlight) {
                Text("Microphone is off.", fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = look.text)
                Text("So Jarvis cannot hear you. Tap Open, allow Microphone, then come back.", color = look.muted, fontSize = 14.sp)
                androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, androidx.compose.ui.Alignment.End)) {
                    AppButton("Later", ButtonKind.Text, compact = true) { vm.closeScreen() }
                    AppButton("Open", ButtonKind.Primary, compact = true) { fixOpened = "mic"; openAppDetails(context) }
                }
            }
            !permStatus.batteryUnrestricted -> Block(tone = CardTone.Highlight) {
                Text("Battery saving may stop reminders.", fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = look.text)
                Text("Tap Open, choose Unrestricted, then come back.", color = look.muted, fontSize = 14.sp)
                androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, androidx.compose.ui.Alignment.End)) {
                    AppButton("Later", ButtonKind.Text, compact = true) { vm.closeScreen() }
                    AppButton("Open", ButtonKind.Primary, compact = true) { fixOpened = "battery"; openBatterySettings(context) }
                }
            }
        }
        if (!SetupGuide.complete(steps)) {
            Block(tone = CardTone.Highlight) {
                Text("Finish setting up", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = look.text)
                LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth(), color = look.go, trackColor = look.line)
                Text("$done of $total done. Next: ${SetupGuide.current(steps)?.title ?: "the last step"}.", color = look.muted, fontSize = 14.sp)
                AppButton("Continue setup", ButtonKind.Open, compact = true) { vm.open("setup", "settings") }
            }
        }

        // T132 four plain choices to existing checks; full lists stay in Advanced.
        Group("What is wrong?") {
            PrefRow("Reminders are not coming", quietSummary(vm), onClick = { vm.open("permissions", "settings") })
            PrefRow("It does not hear me", talkingSummary(vm), onClick = { vm.open("talking", "settings") })
            PrefRow("Gemini is not updating", geminiHubSummary(settings), onClick = { vm.open("set-gemini", "settings") })
            PrefRow("Something else", "Runs a check", onClick = { vm.open("check", "settings") }, last = true)
        }
        Block { Text(com.kbhatiya999.jarvis.domain.PrivacyPolicy.VOICE_TO_TEXT_NOTICE_SHORT, fontSize = 14.sp, color = look.muted) }
        Group("Everything else") {
            PrefRow("Your data", "Export, recordings, chats, memory", onClick = { vm.open("privacy", "settings") }) { MemoryChip(settings) }
            PrefRow("Help", "Everyday guide and tools for fixing", onClick = { vm.open("help", "settings") }, last = true)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SettingsSearchResults(
    vm: JarvisViewModel,
    q: String,
    settings: AppChoices,
    models: ModelsFacade,
    skillSummaryLine: String,
) {
    settings.live()
    models.live()
    val allRows = listOf(
        Triple("Memory & data", "Memory, sync, export and the phone copy", "set-memory"),
        Triple("Gemini & accounts", geminiHubSummary(settings), "set-gemini"),
        Triple("For whoever is fixing this", "Keys, models, logs, permissions, tools", "help"),
        Triple(com.kbhatiya999.jarvis.core.PaymentMode.TITLE, "Stops listening, speaking, notices and reading the screen while you pay", "settings"),
        Triple("My memory and password", "${memorySummary(settings)} · password copy and download", "memory"),
        Triple("Reminders", "Notifications, battery, and start after restart", "permissions"),
        Triple("Sync", "Waiting for Gemini, Reconnect, and Test", "gemini"),
        Triple(
            com.kbhatiya999.jarvis.core.memory.AuraCredentials.DOWNLOAD_MEMORY_TITLE,
            com.kbhatiya999.jarvis.core.memory.AuraCredentials.DOWNLOAD_MEMORY_NOTE,
            "memory-export",
        ),
        Triple("Phone copy snapshot", "What the phone's copy of your memory holds", "advanced"),
        Triple("Google accounts", geminiHubSummary(settings), "google-account"),
        Triple("Connector", if (settings.connectorAdded) "${com.kbhatiya999.jarvis.core.memory.GeminiSkill.CONNECTOR_NAME}, added" else "Not added yet", "gemini-connector"),
        Triple("Skill", skillSummaryLine, "gemini-skill"),
        Triple("Automation", "Gemini helper, hand-off routing, and auto-fill", "gemini-automation"),
        Triple("Quiet", "${quietSummary(vm)} · quiet hours, my day, weekly review", "jarvis"),
        Triple("Voice", talkingSummary(vm), "talking"),
        Triple("Google Home wake", "Hey Google routine wake & lock-screen setup, per Google account", "routine"),
        Triple("Permissions", permissionsSummary(), "permissions"),
        Triple("Privacy", "Talk recordings and the chats kept on this phone", "privacy"),
        Triple("Languages", languageSummary(vm), "languages"),
        Triple("Looks", "Appearance: ${themeSummary()}", "appearance"),
        Triple("Fan extras", "A persona in a few moments; off until you turn it on", "appearance"),
        Triple("API keys", keysSummary(models), "accounts"),
        Triple("Models", modelsSummary(models), "models"),
        Triple("Usage", "Model call prompts, token sizes, and recent calls", "calls"),
        Triple("Logs", "What Jarvis did, to read or share", "logs"),
        Triple("Run setup again", "The step-by-step setup, from the start", "setup"),
        Triple(HeavyMoment.HELP_NOW_LABEL, HeavyMoment.HELP_NOW_SUMMARY_SETTINGS_SCREEN, "help"),
        Triple(HeavyMoment.TRUSTED_PERSON_TITLE, "One tap away on a hard day", "help"),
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
private fun VoiceRoutineTriggersCard(vm: JarvisViewModel, settings: AppChoices) {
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
        var routineStarter by remember { mutableStateOf(com.kbhatiya999.jarvis.core.RoutineTrigger.STARTER) }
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
        Text("Tap to copy Gemini test phrases:", color = look.muted, fontSize = 13.sp)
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
            "Google Home Personal Routine: starter \"${com.kbhatiya999.jarvis.core.RoutineTrigger.STARTER}\" → action Notify \"${com.kbhatiya999.jarvis.core.RoutineTrigger.PHRASE}\".",
            color = look.muted,
            fontSize = 13.sp,
        )
    }
}

/** 24/3.2 "Right now": what the phone changed on its own copy, checked or cleaned from here (it was at the bottom of Today, and only while a change was open). Same calls as Today's buttons. */
@Composable
internal fun PhoneCopyRows(vm: JarvisViewModel) {
    val shell = vm.jarvis.app.shell
    val setup = vm.jarvis.app.setup
    vm.jarvis.app.choices.live()
    val waiting = shell.changes.observe().count { it.waiting }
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
            confirmButton = { AppButton("Yes, clean my copy", ButtonKind.Danger) { confirmClean = false; note = "Cleaning…"; scope.launch { note = setup.cleanPhoneCopy() } } },
            dismissButton = { AppButton("Keep it", ButtonKind.Text) { confirmClean = false } },
        )
    }
}

/** "Wake word always on · speech model ready": the Talking & voice row in one line. */
@Composable
internal fun talkingSummary(vm: JarvisViewModel): String {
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
    val settings = vm.jarvis.app.choices.live()
    val active = vm.jarvis.active
    val how = when {
        !settings.proactive -> "Waits for you"
        active.enabled && ActiveModeService.running -> "Out loud"
        else -> "Notifications"
    }
    return how + " · " + limitsLabel(vm.jarvis.app.choices, active) + if (active.quietHours) " · quiet " + HourRange.describe(active.quietRanges).removePrefix("quiet ") else ""
}

/** "3 of 4 keys working": the API keys row in one line. */
@Composable
internal fun keysSummary(models: ModelsFacade): String {
    models.live()
    val working = Provider.entries.count { models.keyUsable(it) }
    val expected = Provider.entries.count { !it.optional || models.key(it) != null }
    return "$working of $expected keys working"
}

/** "3 of 4 keys working · you@gmail.com": summary for the Every day Accounts shortcut. */
@Composable
internal fun accountsSummary(models: ModelsFacade, choices: AppChoices): String {
    choices.live()
    return keysSummary(models) + " · " + (choices.webEmail() ?: "no Google email yet")
}

@Composable
internal fun modelsSummary(models: ModelsFacade): String {
    models.live()
    val working = Provider.entries.count { models.keyUsable(it) }
    // An optional provider counts only once it has a key.
    val expected = Provider.entries.count { !it.optional || models.key(it) != null }
    return (if (models.autoRanking) "Automatic ranking" else "Ranked by hand") + " · $working of $expected keys working"
}

@Composable
internal fun memorySummary(settings: AppChoices): String = when (settings.live().memoryState) {
    MemoryState.NO_LOGIN -> "Not signed in"
    MemoryState.UNTESTED -> "Signed in, not checked yet"
    MemoryState.NOT_SET_UP -> "Signed in, database not set up"
    MemoryState.READY -> "Signed in · database ready"
}

/** One-line summary of the Gemini skill state for Settings (46/1.2 unified with Sync & Skill screen). */
@Composable
internal fun skillSummary(settings: AppChoices, ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?): String {
    settings.live()
    return com.kbhatiya999.jarvis.core.memory.SkillUpdate.describe(
        ws?.handshake, known = ws != null && ws.ready, skillAdded = settings.skillAdded, tested = settings.geminiTested,
    ).settingsSummary
}

@Composable
internal fun SkillChip(settings: AppChoices, ws: com.kbhatiya999.jarvis.core.memory.local.WorkingSet?) {
    settings.live()
    val d = com.kbhatiya999.jarvis.core.memory.SkillUpdate.describe(
        ws?.handshake, known = ws != null && ws.ready, skillAdded = settings.skillAdded, tested = settings.geminiTested,
    )
    Chip(d.chipLabel, if (d.warn) ChipKind.Warn else ChipKind.Ok)
}

@Composable
internal fun KeysChip(models: ModelsFacade) {
    models.live()
    val failing = Provider.entries.mapNotNull { p -> models.activeKey(p)?.let { k -> if (models.keyHealth(p, k.id)?.ok == false) p.label else null } }
    when {
        failing.isNotEmpty() -> Chip("${failing.first()} failing", ChipKind.Bad)
        models.missingKeys().isNotEmpty() -> Chip("Keys missing", ChipKind.Warn)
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
    val settings = vm.jarvis.app.choices.live()
    var confirmForget by remember { mutableStateOf(false) }
    Page("Your data", onBack = { vm.closeScreen() }) {
        Group("Voice & text") {
            GroupNote(com.kbhatiya999.jarvis.domain.PrivacyPolicy.VOICE_TO_TEXT_NOTICE)
        }
        Group("Talk recordings") {
            GroupNote("What this phone keeps, and how to delete it. Recordings and chats never go into your Neo4j memory or a backup.")
            SettingRow("keep-recordings", vm)
            SettingRow("delete-recordings", vm, last = true)
        }
        Group("Chats") { PrefRow("Clear all Jarvis chats", "Deletes every chat with Jarvis from this phone. Friends' chats and your Neo4j memory are not touched", onClick = { confirmForget = true }, last = true) }
        Group("Your memory") {
            PrefRow(
                com.kbhatiya999.jarvis.core.memory.AuraCredentials.DOWNLOAD_MEMORY_TITLE,
                com.kbhatiya999.jarvis.core.memory.AuraCredentials.DOWNLOAD_MEMORY_NOTE,
                onClick = { vm.open("memory-export", "privacy") },
            )
            PrefRow("Memory", memorySummary(settings), onClick = { vm.open("memory", "privacy") }) { MemoryChip(settings) }
            PrefRow("Sync", "Waiting for Gemini, Reconnect, and Test", onClick = { vm.open("gemini", "privacy") })
            PrefRow("Phone copy snapshot", "What the phone's copy of your memory holds", onClick = { vm.open("advanced", "privacy") }, last = true)
        }
        PhoneCopyRows(vm)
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
internal fun MemoryChip(settings: AppChoices) {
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
    val shell = vm.jarvis.app.shell
    val settings = vm.jarvis.app.choices.live()
    val ws = shell.workingSet.observe()?.takeIf { shell.currentWorkingSet() != null }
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
                if (details) Text(com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader.render(ws, clock::describe, privateAllowed = true), fontSize = 13.sp, color = look.text, modifier = Modifier.well().padding(10.dp))
            }
        }
    }
}

@Composable
internal fun languageSummary(vm: JarvisViewModel): String =
    vm.jarvis.languages.codes.observe().joinToString(", ") { com.kbhatiya999.jarvis.core.Languages.label(it) }.ifEmpty { "Default" }
