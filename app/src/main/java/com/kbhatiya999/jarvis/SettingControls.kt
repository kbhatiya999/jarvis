package com.kbhatiya999.jarvis

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.ListenMode
import com.kbhatiya999.jarvis.core.ActiveMode

/**
 * A setting that can be shown in more than one place. Most settings live on one page; the few that matter most also show on Essentials, a focused page of the person's own choosing.
 * Both places draw the SAME control (this one, from [SettingCatalog]) and write the same stored value, so a setting is never two copies that can disagree. A page that has the setting
 * in its own list calls [SettingRow] with its id instead of drawing it again.
 */
internal class SettingEntry(
    val id: String,
    /** The section it is under on Essentials. */
    val group: String,
    val title: String,
    /** Where it is in Settings, said in words, for the list of what to show on Essentials. */
    val place: String,
    /** The row: inside a [Group]; [last] is true for the row at the bottom, which has no line under it. */
    val content: @Composable (vm: JarvisViewModel, last: Boolean) -> Unit,
)

/** A row with a title, a line under it, and a choice of a few under that: the shape of a setting with several values. */
@Composable
internal fun <T> ChoiceRow(title: String, hint: String?, options: List<Pair<T, String>>, selected: T, last: Boolean = false, onSelect: (T) -> Unit) {
    Column {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                if (hint != null) Text(hint, color = Ui.Muted, fontSize = 13.sp)
            }
            PrefChoice(options, selected, onSelect = onSelect)
        }
        if (!last) HorizontalDivider(color = Ui.Line)
    }
}

/** Draws the setting called [id] (see [SettingCatalog]). */
@Composable
internal fun SettingRow(id: String, vm: JarvisViewModel, last: Boolean = false) = SettingCatalog.entry(id).content(vm, last)

internal object SettingCatalog {
    private val SPEECH = "Jarvis page, when it may talk"
    private val TALK = "Jarvis page, talking with Jarvis"

    val all: List<SettingEntry> = listOf(
        // ---- Jarvis
        SettingEntry("active-mode", "Jarvis", "Active mode", "Chat, the three dots") { vm, last ->
            val sw = rememberActiveSwitch(vm)
            ChoiceRow(
                "Active mode", "Active: Jarvis can speak up and listen, and wakes by voice after you start it. Hyper: the phone listens for \"Jarvis\" all the time, even locked, with no Google routine (uses more battery).",
                listOf(ListenMode.OFF to "Off", ListenMode.ACTIVE to "Active", ListenMode.HYPER to "Hyper"), sw.mode, last,
            ) { sw.choose(it) }
        },
        SettingEntry("reach-me", "Jarvis", "How Jarvis reaches you", "Jarvis page, when Jarvis has something to say") { vm, last ->
            val memory = vm.jarvis.memory
            val settings = memory.settings.live()
            val sw = rememberActiveSwitch(vm)
            val how = when { !settings.proactive -> "wait"; sw.enabled -> "loud"; else -> "notify" }
            ChoiceRow("When Jarvis has something to say", "Out loud needs Active mode. With it off, a notification lets you answer.", listOf("loud" to "Out loud", "notify" to "Notification", "wait" to "Wait for me"), how, last) { choice ->
                when (choice) {
                    "loud" -> { settings.proactive = true; memory.planNextWake(); sw.set(true) }
                    "notify" -> { settings.proactive = true; sw.set(false); memory.planNextWake() }
                    else -> { settings.proactive = false; memory.planNextWake() }
                }
            }
        },
        SettingEntry("wait-between-talks", "Jarvis", "Wait between talks", "Jarvis page, limits") { vm, last ->
            val active = vm.jarvis.active
            var minutes by remember { mutableStateOf(active.cooldownSeconds / 60) }
            val options = listOf(0 to "None", 10 to "10 min", 30 to "30 min", 60 to "1 h", 120 to "2 h")
            ChoiceRow(
                "Wait between talks", if (minutes == 0) "None: Jarvis may speak again at once" else "At least $minutes minutes between two talks it starts",
                options, minutes.takeIf { m -> options.any { it.first == m } } ?: -1, last,
            ) { minutes = it; active.cooldownSeconds = it * 60; vm.jarvis.memory.planNextWake() }
        },
        SettingEntry("daily-limit", "Jarvis", "Daily limit", "Jarvis page, limits") { vm, last ->
            val memory = vm.jarvis.memory
            val settings = memory.settings.live()
            val options = listOf(0 to "None", 4 to "4", 8 to "8", 12 to "12", 20 to "20")
            ChoiceRow(
                "Daily limit", if (settings.dailyCap == 0) "None: as many talks a day as there is to say" else "At most ${settings.dailyCap} talks a day that Jarvis starts",
                options, settings.dailyCap.takeIf { c -> options.any { it.first == c } } ?: -1, last,
            ) { settings.dailyCap = it; memory.planNextWake() }
        },
        SettingEntry("quiet-hours", "Jarvis", "Quiet hours", "$SPEECH (the hours are set there)") { vm, last ->
            val active = vm.jarvis.active
            var on by remember { mutableStateOf(active.quietHours) }
            PrefSwitch("Quiet hours", if (on) "Silent in the hours set on the Jarvis page" else "Off: it may speak at any hour", on, last) { on = it; active.quietHours = it; vm.jarvis.memory.planNextWake() }
        },
        SettingEntry("speak-calls", "Jarvis", "Speak during calls", SPEECH) { vm, last ->
            val active = vm.jarvis.active
            var on by remember { mutableStateOf(active.speakOnCalls) }
            PrefSwitch("Speak during calls", if (on) "On: it may speak up on a call" else "Off: it waits until the call ends", on, last) { on = it; active.speakOnCalls = it }
        },
        SettingEntry("speak-locked", "Jarvis", "Speak while the phone is locked", SPEECH) { vm, last ->
            val active = vm.jarvis.active
            var on by remember { mutableStateOf(active.speakWhenLocked) }
            PrefSwitch("Speak while the phone is locked", if (on) "On" else "Off: a notification instead", on, last) { on = it; active.speakWhenLocked = it }
        },
        SettingEntry("speak-no-headphones", "Jarvis", "Out loud without headphones", SPEECH) { vm, last ->
            val active = vm.jarvis.active
            var on by remember { mutableStateOf(active.speakWithoutHeadphones) }
            PrefSwitch("Out loud without headphones", if (on) "On: the speaker is fine" else "Off: a notification unless headphones are on", on, last) { on = it; active.speakWithoutHeadphones = it }
        },
        // ---- Talking
        SettingEntry("listen-seconds", "Talking", "How long it waits for your answer", TALK) { vm, last ->
            val active = vm.jarvis.active
            var seconds by remember { mutableStateOf(active.listenSeconds) }
            val options = listOf(8, 12, 20, 30)
            ChoiceRow("How long it waits for your answer", null, options.map { it to "$it s" }, options.minBy { kotlin.math.abs(it - seconds) }, last) { seconds = it; active.listenSeconds = it }
        },
        SettingEntry("interrupt", "Talking", "Cutting it off", TALK) { vm, last ->
            val active = vm.jarvis.active
            var mode by remember { mutableStateOf(active.interruptMode) }
            ChoiceRow("Cutting it off", "What may stop Jarvis while it speaks", listOf(ActiveMode.INTERRUPT_NAME to "Say “Jarvis”", ActiveMode.INTERRUPT_ANY to "Any talking", ActiveMode.INTERRUPT_NEVER to "Never"), mode, last) { mode = it; active.interruptMode = it }
        },
        SettingEntry("chimes", "Talking", "Wake and sleep sounds", TALK) { vm, last ->
            val active = vm.jarvis.active
            var on by remember { mutableStateOf(active.chimes) }
            PrefSwitch("Wake and sleep sounds", if (on) "A chime when it starts and when it stops listening" else "Off", on, last) { on = it; active.chimes = it }
        },
        SettingEntry("wake-mode", "Talking", "The phone listens for “Jarvis”", "Jarvis page, reaching Jarvis") { vm, last ->
            ChoiceRow("The phone listens for “Jarvis”", "Offline, on the phone; nothing leaves it", listOf(ActiveMode.WAKE_CONVERSATION to "Only while talking", ActiveMode.WAKE_ALWAYS to "Always", ActiveMode.WAKE_OFF to "Never"), vm.wakeMode, last) { vm.chooseWakeMode(it) }
        },
        // ---- Models and Gemini
        SettingEntry("offload-first", "Models and Gemini", "Offload to Gemini first", "Gemini app") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefSwitch(
                "Offload to Gemini first",
                if (settings.offloadFirst) "On: small changes are made here; deep requests go to Gemini first and I keep track here" else "Off: this phone's own models answer, and Gemini is offered for the deep ones",
                settings.offloadFirst, last,
            ) { settings.offloadFirst = it }
        },
        SettingEntry("run-on-phone", "Models and Gemini", "Run everything on this phone", "Models") { vm, last ->
            val memory = vm.jarvis.memory
            val settings = memory.settings.live()
            var asking by remember { mutableStateOf(false) }
            var wrong by remember { mutableStateOf(false) }
            val locked = !settings.powerUnlocked && !settings.powerful
            PrefSwitch(
                "Run everything on this phone",
                when {
                    locked -> "Locked: only Gemini answers here and deep requests go to Gemini. Tap to enter the code"
                    settings.powerful -> "On: Groq, OpenRouter and NVIDIA may answer too"
                    else -> "Off: only Gemini; heavy requests go to Gemini"
                },
                settings.powerful, last, locked,
            ) { on -> if (locked) { wrong = false; asking = true } else { settings.powerful = on; memory.planNextWake() } }
            if (asking) CodeDialog("Everything on this phone", "This spends the free allowances of every provider you added keys for. Type the code to unlock it.", wrong) { code ->
                when {
                    code == null -> asking = false
                    settings.unlockPower(code) -> { asking = false; wrong = false }
                    else -> wrong = true
                }
            }
        },
        SettingEntry("auto-ranking", "Models and Gemini", "Automatic ranking", "Models") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefSwitch("Automatic ranking", if (settings.autoRanking) "Jarvis tests the models and puts the best first" else "Off: the order of the lists, as you ticked them", settings.autoRanking, last) { settings.autoRanking = it }
        },
        SettingEntry("accounts", "Models and Gemini", "Accounts", "Settings, Accounts") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefRow("Accounts", accountsSummary(settings), onClick = { vm.open("accounts", vm.screen) }, last = last) { KeysChip(settings) }
        },
        // 11/2.5: the email is typed right here: no screen to open for the common case. Several emails: pick one; the default is what Gemini web opens as.
        SettingEntry("gemini-account", "Models and Gemini", "Gemini account", "Accounts") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            var email by remember { mutableStateOf("") }
            val valid = email.isBlank() || com.kbhatiya999.jarvis.core.memory.GeminiLinks.isEmail(email)
            val emails = settings.googleEmails()
            PrefRow("Gemini account", settings.webEmail() ?: "Not set: type the email you use with Gemini")
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    value = email, onValueChange = { email = it }, singleLine = true, isError = !valid, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Email") }, placeholder = { Text(settings.webEmail() ?: "you@gmail.com") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email),
                )
                if (!valid) Hint("That does not look like an email address.", Ui.Bad)
                AppButton("Save", ButtonKind.Primary, enabled = email.isNotBlank() && valid, modifier = Modifier.fillMaxWidth()) {
                    if (settings.addGoogleEmail(email)) { settings.googleEmail = email; email = "" }
                }
                if (emails.size > 1) ChoiceRow("Use another saved email", null, emails.map { it to it }, settings.webEmail().orEmpty(), last = true) { settings.googleEmail = it }
            }
        },
        SettingEntry("gemini-fill", "Models and Gemini", "Fill Gemini for me", "Gemini app") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            ChoiceRow(
                "Fill Gemini for me", "Experimental. After Jarvis opens Gemini (in Chrome, or the Gemini app): type what you handed over into the chat, and press send if you choose. Needs \"Jarvis Gemini helper\" in Accessibility settings.",
                listOf("off" to "Paste myself", "type" to "Type it, I send", "send" to "Type and send"), settings.geminiFillMode, last,
            ) { settings.geminiFillMode = it }
        },
        SettingEntry("gemini-read-reply", "Models and Gemini", "Bring Gemini's answer back", "Gemini app") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefSwitch(
                "Bring Gemini's answer back",
                if (settings.geminiReadReply) "On: after it types into Gemini (web or app), Jarvis waits and shows Gemini's answer here. Not saved." else "Off: you read the answer in Gemini",
                settings.geminiReadReply, last,
            ) { settings.geminiReadReply = it }
        },
        SettingEntry("gemini-switch-account", "Models and Gemini", "Switch the Gemini app's account", "Gemini app") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefSwitch(
                "Switch the Gemini app's account",
                if (settings.geminiSwitchAccount) "On: if the Gemini app is on another account, Jarvis picks ${settings.googleEmail.ifBlank { "your email" }} in its account list, then checks again" else "Off: on another account, Jarvis stops and tells you",
                settings.geminiSwitchAccount, last,
            ) { settings.geminiSwitchAccount = it }
        },
        SettingEntry("gemini-speak-for-me", "Models and Gemini", "Speak for me in Gemini Live", "Gemini app") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefSwitch(
                "Speak for me in Gemini Live",
                if (settings.geminiSpeakForMe) "On: a hand-off to the Gemini app starts Gemini Live and Jarvis says your request aloud instead of typing it" else "Off: Jarvis types it (if typing is on)",
                settings.geminiSpeakForMe, last,
            ) { settings.geminiSpeakForMe = it }
        },
        SettingEntry("gemini-in-browser", "Models and Gemini", "Open Gemini in the browser", "Gemini app") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefSwitch(
                "Open Gemini in the browser",
                if (settings.handOffInBrowser) "On: a hand-off opens gemini.google.com as ${settings.googleEmail.ifBlank { "your browser's account" }}" else "Off: a hand-off opens the Gemini app, which uses the account signed in inside it",
                settings.handOffInBrowser, last,
            ) { settings.handOffInBrowser = it }
        },
    )

    private val byId = all.associateBy { it.id }

    fun find(id: String): SettingEntry? = byId[id]
    fun entry(id: String): SettingEntry = byId[id] ?: error("no setting called $id")
}

/**
 * The settings the person put on Essentials, in the catalog's order. A fresh install starts with a suggestion ([DEFAULT]); the person changes it on "Choose what is here". Kept on the phone,
 * in its own file, and read as state so the page follows a change at once.
 */
internal object EssentialsStore {
    private const val PREFS = "jarvis_essentials"
    private const val KEY = "ids"

    /** What a new install shows: a first guess at the settings that matter most. */
    val DEFAULT = listOf("offload-first", "active-mode", "reach-me", "quiet-hours", "interrupt", "gemini-account", "gemini-in-browser")

    private var state = mutableStateOf<List<String>?>(null)

    private fun read(context: Context): List<String> {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        val ids = if (saved == null) DEFAULT else saved.split(',').filter { it.isNotBlank() }
        return SettingCatalog.all.map { it.id }.filter { it in ids } // the catalog's order, and nothing that no longer exists
    }

    /** The ids on Essentials. Reading it in a composable subscribes to changes. */
    fun ids(context: Context): List<String> {
        if (state.value == null) state.value = read(context)
        return state.value!!
    }

    fun set(context: Context, ids: Collection<String>) {
        val ordered = SettingCatalog.all.map { it.id }.filter { it in ids }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, ordered.joinToString(",")).apply()
        state.value = ordered
    }

    fun reset(context: Context) = set(context, DEFAULT)
}

/** Essentials: the settings the person chose as the ones that matter most, on one page. Each is also in its own place in Settings (the same setting, drawn by the same control). */
@Composable
fun EssentialsScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    vm.jarvis.memory.settings.live()
    val entries = EssentialsStore.ids(context).mapNotNull { SettingCatalog.find(it) }
    Page("Essentials", onBack = { vm.closeScreen() }, action = {
        OverflowMenu { close ->
            MenuItem("Choose what is here") { close(); vm.open("essentials-edit") }
        }
    }) {
        Hint("The settings that matter most, in one place. Each is also in its own place in Settings: it is the same setting, so changing it here changes it there.")
        if (entries.isEmpty()) {
            Hint("Nothing is here yet.")
            AppButton("Choose what is here", ButtonKind.Primary, modifier = Modifier.fillMaxWidth()) { vm.open("essentials-edit") }
        }
        entries.groupBy { it.group }.forEach { (group, list) ->
            SectionLabel(group)
            Group { list.forEachIndexed { i, e -> e.content(vm, i == list.lastIndex) } }
        }
    }
}

/** Which settings are on Essentials: every setting that can be, each with a switch and where it is in Settings. */
@Composable
fun EssentialsEditScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val ids = EssentialsStore.ids(context)
    Page("Choose what is here", onBack = { vm.closeScreen() }) {
        Hint("Switch on the settings you want on Essentials. They stay in their own place in Settings too.")
        SettingCatalog.all.groupBy { it.group }.forEach { (group, list) ->
            SectionLabel(group)
            Group {
                list.forEachIndexed { i, e ->
                    PrefSwitch(e.title, "Also in: ${e.place}", e.id in ids, last = i == list.lastIndex) { on -> EssentialsStore.set(context, if (on) ids + e.id else ids - e.id) }
                }
            }
        }
        AppButton("Back to the suggested list", ButtonKind.Text) { EssentialsStore.reset(context) }
    }
}
