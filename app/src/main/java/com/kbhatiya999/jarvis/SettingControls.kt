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
import com.kbhatiya999.jarvis.core.TalkAudio
import com.kbhatiya999.jarvis.core.memory.Offload
import com.kbhatiya999.jarvis.core.memory.Preflight

/**
 * A setting that can be shown in more than one place. Most settings live on one page; the few used every day also show under "Every day" at the top of Settings (24/3.1), a list of the person's own choosing.
 * Both places draw the SAME control (this one, from [SettingCatalog]) and write the same stored value, so a setting is never two copies that can disagree. A page that has the setting
 * in its own list calls [SettingRow] with its id instead of drawing it again.
 */
internal class SettingEntry(
    val id: String,
    /** The section it is under in the chooser of "Every day". */
    val group: String,
    val title: String,
    /** Where it is in Settings, said in words, for the chooser of "Every day". */
    val place: String,
    /** The row: inside a [Group]; [last] is true for the row at the bottom, which has no line under it. */
    val content: @Composable (vm: JarvisViewModel, last: Boolean) -> Unit,
)

/** A row with a title, a line under it, and a choice of a few under that: the shape of a setting with several values. */
@Composable
internal fun <T> ChoiceRow(
    title: String,
    hint: String?,
    options: List<Pair<T, String>>,
    selected: T,
    last: Boolean = false,
    below: (@Composable () -> Unit)? = null,
    onSelect: (T) -> Unit,
) {
    Column {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                if (hint != null) Text(hint, color = Ui.Muted, fontSize = 13.sp)
            }
            PrefChoice(options, selected, onSelect = onSelect)
        }
        below?.invoke()
        if (!last) HorizontalDivider(color = Ui.Line)
    }
}

/** 14/7.3 How often a kind of brief may run on the phone: it costs model requests, so within this time the last result is shown instead (each kind has its own). */
@Composable
private fun BriefCooldownRow(vm: JarvisViewModel, kind: com.kbhatiya999.jarvis.core.memory.Briefs.Kind, last: Boolean) {
    val settings = vm.jarvis.memory.settings.live()
    val minutes = settings.briefCooldownMinutes(kind)
    val options = listOf(0, 15, 30, 60, 180, 360, 720, 1440)
    ChoiceRow(
        "How often the ${kind.title} may run", "It reads your whole memory with a strong model, so it costs requests. Inside this time Jarvis shows the last one instead; \"Run now\" in Settings runs it anyway.",
        (options + minutes).distinct().sorted().map { it.toString() to if (it == 0) "Every time" else com.kbhatiya999.jarvis.core.memory.Briefs.age(it * 60_000L) }, minutes.toString(), last,
    ) { settings.setBriefCooldownMinutes(kind, it.toInt()) }
}

/** Draws the setting called [id] (see [SettingCatalog]). */
@Composable
internal fun SettingRow(id: String, vm: JarvisViewModel, last: Boolean = false) = SettingCatalog.entry(id).content(vm, last)

internal object SettingCatalog {
    // 24/3.3: where each setting lives now, said in the words of the Settings screen (the chooser for "Every day" shows it).
    private val SPEECH = "Coaching, Proactive"
    private val COACHING = "Coaching, Limits"
    private val TALK = "Coaching, Voice"
    private val PRIVACY = "Phone, Privacy"
    private val GEMINI = "Gemini, Automation"

    val all: List<SettingEntry> = listOf(
        // ---- Jarvis
        SettingEntry("active-mode", "Proactive", "Active mode", "the icon in the chat bar") { vm, last ->
            val sw = rememberActiveSwitch(vm)
            val gate = rememberPreflightGate(vm)
            ChoiceRow(
                "Active mode", "Active: Jarvis can speak up and listen, and wakes by voice after you start it. Hyper: the phone listens for \"Jarvis\" all the time, even locked, with no Google routine (uses more battery).",
                listOf(ListenMode.OFF to "Off", ListenMode.ACTIVE to "Active", ListenMode.HYPER to "Hyper"),
                sw.mode,
                last,
                below = if (sw.enabled || vm.settings.activeEnabled) ({ PreflightInlineWarning(if (sw.hyper || vm.settings.hyper) Preflight.Target.HYPER_MODE else Preflight.Target.ACTIVE_MODE, gate) }) else null,
            ) { sw.choose(it) }
        },
        SettingEntry("reach-me", "Proactive", "How Jarvis reaches you", SPEECH) { vm, last ->
            val memory = vm.jarvis.memory
            val settings = memory.settings.live()
            val sw = rememberActiveSwitch(vm)
            val gate = rememberPreflightGate(vm)
            val how = when { !settings.proactive -> "wait"; sw.enabled -> "loud"; else -> "notify" }
            val activeTarget = when {
                !settings.proactive -> null
                sw.enabled || vm.settings.activeEnabled -> Preflight.Target.REACH_OUT_LOUD
                else -> Preflight.Target.REACH_NOTIFICATION
            }
            ChoiceRow(
                "When Jarvis has something to say",
                "Out loud needs Active mode. With it off, a notification lets you answer.",
                listOf("loud" to "Out loud", "notify" to "Notification", "wait" to "Wait for me"),
                how,
                last,
                below = activeTarget?.let { target -> ({ PreflightInlineWarning(target, gate) }) },
            ) { choice ->
                when (choice) {
                    "loud" -> gate.checkAndApply(Preflight.Target.REACH_OUT_LOUD) { settings.proactive = true; memory.planNextWake(); sw.set(true) }
                    "notify" -> gate.checkAndApply(Preflight.Target.REACH_NOTIFICATION) { settings.proactive = true; sw.set(false); memory.planNextWake() }
                    else -> { settings.proactive = false; memory.planNextWake() }
                }
            }
        },
        SettingEntry("wait-between-talks", "Limits", "Wait between talks", "$COACHING, limits") { vm, last ->
            val active = vm.jarvis.active
            var minutes by remember { mutableStateOf(active.cooldownSeconds / 60) }
            val options = listOf(0 to "None", 10 to "10 min", 30 to "30 min", 60 to "1 h", 120 to "2 h")
            ChoiceRow(
                "Wait between talks", if (minutes == 0) "None: Jarvis may speak again at once" else "At least $minutes minutes between two talks it starts",
                options, minutes.takeIf { m -> options.any { it.first == m } } ?: -1, last,
            ) { minutes = it; active.cooldownSeconds = it * 60; vm.jarvis.memory.planNextWake() }
        },
        SettingEntry("daily-limit", "Limits", "Daily limit", "$COACHING, limits") { vm, last ->
            val memory = vm.jarvis.memory
            val settings = memory.settings.live()
            val options = listOf(0 to "None", 4 to "4", 8 to "8", 12 to "12", 20 to "20")
            ChoiceRow(
                "Daily limit", if (settings.dailyCap == 0) "None: as many talks a day as there is to say" else "At most ${settings.dailyCap} talks a day that Jarvis starts",
                options, settings.dailyCap.takeIf { c -> options.any { it.first == c } } ?: -1, last,
            ) { settings.dailyCap = it; memory.planNextWake() }
        },
        // 30/3.1 and 30/3.3: the gate's budget and voice threshold, and the batch.
        SettingEntry("interruption-budget", "Limits", "Interruptions a day", "$COACHING, limits") { vm, last ->
            val memory = vm.jarvis.memory
            val settings = memory.settings.live()
            val options = listOf(0 to "No limit", 3 to "3", 6 to "6", 10 to "10", 20 to "20")
            ChoiceRow(
                "Interruptions a day", if (settings.speakBudget == 0) "No limit: talks and notifications Jarvis starts are not counted" else "At most ${settings.speakBudget} talks and notifications together that Jarvis starts (a hard deadline due within a day may use two more)",
                options, settings.speakBudget.takeIf { c -> options.any { it.first == c } } ?: -1, last,
            ) { settings.speakBudget = it; memory.planNextWake() }
        },
        SettingEntry("voice-for", "Limits", "Speak aloud for", "$COACHING, limits") { vm, last ->
            val memory = vm.jarvis.memory
            val settings = memory.settings.live()
            val options = listOf(0 to "Everything", 1 to "Deadlines", 2 to "Hard deadlines", 3 to "Due today")
            ChoiceRow(
                "Speak aloud for", when (settings.voiceFromUrgency) {
                    0 -> "Everything it plans; nothing waits for a digest"
                    1 -> "Any deadline that is close or past; the rest waits for the digest"
                    2 -> "A hard deadline that is close or past; the rest waits for the digest"
                    else -> "Only a hard deadline due within a day; the rest waits for the digest"
                },
                options, settings.voiceFromUrgency, last,
            ) { settings.voiceFromUrgency = it; memory.planNextWake() }
        },
        SettingEntry("batch-window", "Limits", "Bring things together within", "$COACHING, limits") { vm, last ->
            val memory = vm.jarvis.memory
            val settings = memory.settings.live()
            val options = listOf(0 to "Don't", 10 to "10 min", 20 to "20 min", 45 to "45 min", 60 to "1 h")
            ChoiceRow(
                "Bring things together within", if (settings.batchWindowMinutes == 0) "Each thing is its own talk" else "Things due within ${settings.batchWindowMinutes} minutes of each other are one talk",
                options, settings.batchWindowMinutes.takeIf { c -> options.any { it.first == c } } ?: -1, last,
            ) { settings.batchWindowMinutes = it; memory.planNextWake() }
        },
        SettingEntry("batch-items", "Limits", "Things in one talk", "$COACHING, limits") { vm, last ->
            val memory = vm.jarvis.memory
            val settings = memory.settings.live()
            val options = listOf(1 to "1", 2 to "2", 3 to "3", 4 to "4", 6 to "6")
            ChoiceRow(
                "Things in one talk", "Up to ${settings.batchMaxItems} are spoken, most urgent first; the rest are only offered",
                options, settings.batchMaxItems.takeIf { c -> options.any { it.first == c } } ?: -1, last,
            ) { settings.batchMaxItems = it; memory.planNextWake() }
        },
        // 40/4.1 The local fallback for the ask windows: used only while the graph holds none (what you said to Jarvis, written by Gemini at Hand over, always wins).
        SettingEntry("ask-hours", "Limits", "Hours Jarvis may ask", "$COACHING (ask windows)") { vm, last ->
            val memory = vm.jarvis.memory
            val settings = memory.settings.live()
            val options = listOf("0-0" to "Any time", "9-12" to "Mornings", "9-17" to "Daytime", "17-21" to "Evenings", "9-21" to "9 to 9")
            val now = "${settings.askFromHour}-${settings.askToHour}"
            ChoiceRow(
                "Hours Jarvis may ask", if (now == "0-0") "Any time outside quiet hours. Say it in words (\"ask me only in the mornings\") and Gemini keeps it for good" else "Only between ${settings.askFromHour}:00 and ${settings.askToHour}:00 (a hard deadline due within a day may still reach you quietly)",
                options, now.takeIf { c -> options.any { it.first == c } } ?: "0-0", last,
            ) { v -> settings.askFromHour = v.substringBefore('-').toInt(); settings.askToHour = v.substringAfter('-').toInt(); memory.planNextWake() }
        },
        SettingEntry("ask-per-day", "Limits", "Times a day Jarvis may ask", "$COACHING (ask windows)") { vm, last ->
            val memory = vm.jarvis.memory
            val settings = memory.settings.live()
            val options = listOf(0 to "No limit", 1 to "1", 2 to "2", 3 to "3", 5 to "5")
            ChoiceRow(
                "Times a day Jarvis may ask", if (settings.askPerDay == 0) "No limit beyond the interruptions a day above" else "At most ${settings.askPerDay} times a day inside your hours",
                options, settings.askPerDay.takeIf { c -> options.any { it.first == c } } ?: -1, last,
            ) { settings.askPerDay = it; memory.planNextWake() }
        },
        SettingEntry("ask-per-go", "Limits", "Things Jarvis may ask at once", "$COACHING (ask windows)") { vm, last ->
            val memory = vm.jarvis.memory
            val settings = memory.settings.live()
            val options = listOf(0 to "As above", 1 to "1", 2 to "2", 3 to "3")
            ChoiceRow(
                "Things Jarvis may ask at once", if (settings.askPerGo == 0) "As many as Things in one talk allows" else "At most ${settings.askPerGo} in one talk",
                options, settings.askPerGo.takeIf { c -> options.any { it.first == c } } ?: -1, last,
            ) { settings.askPerGo = it; memory.planNextWake() }
        },
        SettingEntry("neglect-threshold", "Limits", "Ask keep, schedule or drop after", "$COACHING (ask windows)") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val options = listOf(2 to "2", 3 to "3", 5 to "5")
            ChoiceRow(
                "Ask keep, schedule or drop after", "When Jarvis has asked about something, or pushed it back, this many times, it says so in plain words and asks. It never drops or moves anything itself",
                options, settings.neglectThreshold.takeIf { c -> options.any { it.first == c } } ?: -1, last,
            ) { settings.neglectThreshold = it }
        },
        // 40/6.2 The lead of the readiness check, and 40/6.1 the two numbers the day block needs that the anchors do not say.
        SettingEntry("ready-lead", "Limits", "Check readiness ahead", "$COACHING (ask windows)") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val options = listOf(15 to "15 min", 30 to "30 min", 45 to "45 min", 60 to "1 hour", 90 to "90 min")
            ChoiceRow(
                "Check readiness ahead", "How long before what must be ready is due Jarvis asks \"are the dishes ready?\". It asks inside your ask windows and quiet hours, and only when something is still open",
                options, settings.readyLeadMin.takeIf { c -> options.any { it.first == c } } ?: -1, last,
            ) { settings.readyLeadMin = it; vm.jarvis.memory.planNextWake() }
        },
        SettingEntry("sleep-hours", "Limits", "Hours of sleep", "$COACHING (ask windows)") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val options = listOf(0 to "Not set", 6 to "6", 7 to "7", 8 to "8", 9 to "9")
            ChoiceRow(
                "Hours of sleep", if (settings.sleepHours == 0) "Not set: Your day shows the time to sleep by only when a sleep time was told to Jarvis" else "Your day counts back ${settings.sleepHours} hours from tomorrow's first fixed time",
                options, settings.sleepHours.takeIf { c -> options.any { it.first == c } } ?: -1, last,
            ) { settings.sleepHours = it }
        },
        SettingEntry("free-from", "Limits", "Usually free from", "$COACHING (ask windows)") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val options = listOf(0 to "Not set", 17 to "17:00", 18 to "18:00", 19 to "19:00", 20 to "20:00")
            ChoiceRow(
                "Usually free from", if (settings.freeFromHour == 0) "Not set: Your day does not guess free time after office or another fixed time" else "Free slots are worked out from ${settings.freeFromHour}:00, after your fixed times",
                options, settings.freeFromHour.takeIf { c -> options.any { it.first == c } } ?: -1, last,
            ) { settings.freeFromHour = it }
        },
        SettingEntry("quiet-hours", "Proactive", "Quiet hours", "$SPEECH (the hours are set there)") { vm, last ->
            val active = vm.jarvis.active
            var on by remember { mutableStateOf(active.quietHours) }
            PrefSwitch("Quiet hours", if (on) "Silent in the hours set on the Jarvis page" else "Off: it may speak at any hour", on, last) { on = it; active.quietHours = it; vm.jarvis.memory.planNextWake() }
        },
        // 30/4.1 The meeting signal: the phone's calendar, read only, on the phone. Turning it on asks for READ_CALENDAR (optional); refused, it stays off.
        SettingEntry("meeting-signal", "Proactive", "Know when I am in a meeting", SPEECH) { vm, last ->
            val context = androidx.compose.ui.platform.LocalContext.current
            val settings = vm.jarvis.memory.settings.live()
            var asked by remember { mutableStateOf(false) }
            val permission = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
                settings.meetingSignal = ok
                asked = !ok
            }
            val on = settings.meetingSignal && AndroidCalendar.permitted(context)
            PrefSwitch(
                "Know when I am in a meeting",
                when {
                    on -> "On: Jarvis does not speak aloud while a busy event of your calendar is on (read only, on this phone, nothing leaves it)"
                    asked -> "Off: the calendar permission was not given"
                    else -> "Off: Jarvis has no way to know. Turning it on asks to read your calendar, only on this phone"
                },
                on, last,
            ) { want ->
                if (!want) { settings.meetingSignal = false; asked = false }
                else if (AndroidCalendar.permitted(context)) settings.meetingSignal = true
                else permission.launch(android.Manifest.permission.READ_CALENDAR)
            }
        },
        // 30/4.3 and 30/5.1 The day's sort time: the evening wrap and the one quiet notification about what waits for Gemini.
        SettingEntry("sort-time", "Proactive", "Evening wrap and sort time", SPEECH) { vm, last ->
            val active = vm.jarvis.active
            var minutes by remember { mutableStateOf(active.eveningHour * 60 + active.eveningMinute) }
            val options = listOf(18 * 60, 19 * 60, 19 * 60 + 30, 20 * 60, 20 * 60 + 30, 21 * 60, 21 * 60 + 30, 22 * 60)
            fun label(m: Int) = "%02d:%02d".format(m / 60, m % 60)
            ChoiceRow(
                "Evening wrap and sort time", "At ${label(minutes)}: how the day went (when the evening look-back is on), and at most one quiet notification a day about what waits for Gemini",
                options.map { it to label(it) }, minutes.takeIf { m -> m in options } ?: -1, last,
            ) { minutes = it; active.eveningHour = it / 60; active.eveningMinute = it % 60; vm.jarvis.memory.planNextWake() }
        },
        SettingEntry("speak-calls", "Proactive", "Speak during calls", SPEECH) { vm, last ->
            val active = vm.jarvis.active
            val gate = rememberPreflightGate(vm)
            var on by remember { mutableStateOf(active.speakOnCalls) }
            PrefSwitch(
                "Speak during calls",
                if (on) "On: it may speak up on a call" else "Off: it waits until the call ends",
                on,
                last,
                below = if (on) ({ PreflightInlineWarning(Preflight.Target.PROACTIVE_SUBSETTING, gate) }) else null,
            ) { on = it; active.speakOnCalls = it }
        },
        SettingEntry("speak-locked", "Proactive", "Speak while the phone is locked", SPEECH) { vm, last ->
            val active = vm.jarvis.active
            val gate = rememberPreflightGate(vm)
            var on by remember { mutableStateOf(active.speakWhenLocked) }
            PrefSwitch(
                "Speak while the phone is locked",
                if (on) "On" else "Off: a notification instead",
                on,
                last,
                below = if (on) ({ PreflightInlineWarning(Preflight.Target.PROACTIVE_SUBSETTING, gate) }) else null,
            ) { on = it; active.speakWhenLocked = it }
        },
        SettingEntry("speak-no-headphones", "Proactive", "Out loud without headphones", SPEECH) { vm, last ->
            val active = vm.jarvis.active
            val gate = rememberPreflightGate(vm)
            var on by remember { mutableStateOf(active.speakWithoutHeadphones) }
            PrefSwitch(
                "Out loud without headphones",
                if (on) "On: the speaker is fine" else "Off: a notification unless headphones are on",
                on,
                last,
                below = if (on) ({ PreflightInlineWarning(Preflight.Target.PROACTIVE_SUBSETTING, gate) }) else null,
            ) { on = it; active.speakWithoutHeadphones = it }
        },
        // ---- Talking
        SettingEntry("listen-seconds", "Voice", "How long it waits for your answer", TALK) { vm, last ->
            val active = vm.jarvis.active
            var seconds by remember { mutableStateOf(active.listenSeconds) }
            val options = listOf(8, 12, 20, 30)
            ChoiceRow("How long it waits for your answer", null, options.map { it to "$it s" }, options.minBy { kotlin.math.abs(it - seconds) }, last) { seconds = it; active.listenSeconds = it }
        },
        SettingEntry("interrupt", "Voice", "Cutting it off", TALK) { vm, last ->
            val active = vm.jarvis.active
            var mode by remember { mutableStateOf(active.interruptMode) }
            ChoiceRow("Cutting it off", "What may stop Jarvis while it speaks", listOf(ActiveMode.INTERRUPT_NAME to "Say “Jarvis”", ActiveMode.INTERRUPT_ANY to "Any talking", ActiveMode.INTERRUPT_NEVER to "Never"), mode, last) { mode = it; active.interruptMode = it }
        },
        SettingEntry("chimes", "Voice", "Wake and sleep sounds", TALK) { vm, last ->
            val active = vm.jarvis.active
            var on by remember { mutableStateOf(active.chimes) }
            PrefSwitch("Wake and sleep sounds", if (on) "A chime when it starts and when it stops listening" else "Off", on, last) { on = it; active.chimes = it }
        },
        // 23/3.1: the talks' voice recordings (16/3.2): keep or not, and delete them now.
        SettingEntry("keep-recordings", "Privacy", "Keep talk recordings", PRIVACY) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefSwitch(
                "Keep talk recordings",
                if (settings.keepTalkRecordings) "On: each talk's microphone audio stays on this phone (never in Neo4j, never in a backup) for 30 days, so a better recogniser can check the words again" else "Off: new talks are not recorded. Recordings already kept stay until you delete them",
                settings.keepTalkRecordings, last,
            ) { settings.keepTalkRecordings = it }
        },
        SettingEntry("delete-recordings", "Privacy", "Delete recordings now", PRIVACY) { vm, last ->
            val store = vm.jarvis.talkAudio
            var bytes by remember { mutableStateOf(store?.let { TalkAudio.totalBytes(it) } ?: 0L) }
            var confirm by remember { mutableStateOf(false) }
            PrefRow(
                "Delete recordings now",
                "Kept on this phone: ${TalkAudio.sizeText(bytes)}",
                onClick = if (store != null && bytes > 0) ({ confirm = true }) else null,
                last = last,
            )
            if (confirm && store != null) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirm = false },
                    title = { Text("Delete the recordings?") },
                    text = { Text("Every kept talk recording (${TalkAudio.sizeText(bytes)}) is deleted from this phone. What was written to your memory is not touched. This can't be undone.") },
                    confirmButton = { AppButton("Delete", ButtonKind.Danger) { confirm = false; TalkAudio.deleteAll(store); bytes = 0L } },
                    dismissButton = { AppButton("Cancel", ButtonKind.Text) { confirm = false } },
                )
            }
        },
        SettingEntry("wake-mode", "Voice", "The phone listens for “Jarvis”", TALK) { vm, last ->
            val gate = rememberPreflightGate(vm)
            val target = when (vm.wakeMode) {
                ActiveMode.WAKE_CONVERSATION -> Preflight.Target.WAKE_CONVERSATION
                ActiveMode.WAKE_ALWAYS -> Preflight.Target.WAKE_ALWAYS
                else -> null
            }
            ChoiceRow(
                "The phone listens for “Jarvis”",
                "Offline, on the phone; nothing leaves it",
                listOf(ActiveMode.WAKE_CONVERSATION to "Only while talking", ActiveMode.WAKE_ALWAYS to "Always", ActiveMode.WAKE_OFF to "Never"),
                vm.wakeMode,
                last,
                below = target?.let { t -> ({ PreflightInlineWarning(t, gate) }) },
            ) { mode ->
                when (mode) {
                    ActiveMode.WAKE_CONVERSATION -> gate.checkAndApply(Preflight.Target.WAKE_CONVERSATION) { vm.chooseWakeMode(mode) }
                    ActiveMode.WAKE_ALWAYS -> gate.checkAndApply(Preflight.Target.WAKE_ALWAYS) { vm.chooseWakeMode(mode) }
                    else -> vm.chooseWakeMode(mode)
                }
            }
        },
        // 16/5.1: the names from memory given to the voice's transcription.
        SettingEntry("voice-vocabulary", "Voice", "Listen for my names", TALK) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefSwitch(
                "Listen for my names",
                when {
                    !settings.voiceVocabulary -> "Off"
                    settings.vocabularyRefusedBy.isNotEmpty() -> "The voice model refused the list, so it is not sent; a misheard name is still corrected in the saved talk, with what was heard beside it. Switch off and on to try again"
                    else -> "On: the names of people and projects in your memory are given to the voice, so it hears them right, and a misheard name is corrected in the saved talk, with what was heard beside it"
                },
                settings.voiceVocabulary, last,
            ) { settings.voiceVocabulary = it; settings.vocabularyRefusedBy = "" }
        },
        // ---- Models and Gemini
        // 16/3.3: the inbox wall; off brings the old app-side memory writes back.
        SettingEntry("inbox-wall", "Gemini", "Only Gemini writes memory", GEMINI) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefSwitch(
                "Only Gemini writes memory",
                if (settings.inboxWall) "On: every talk goes into your inbox and Gemini files it; this phone only reads your memory" else "Off: this phone also writes your memory itself (the old way)",
                settings.inboxWall, last,
            ) { settings.inboxWall = it }
        },
        SettingEntry("changes-ready", "Gemini", "Tell me when changes are ready", GEMINI) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val gate = rememberPreflightGate(vm)
            PrefSwitch(
                "Tell me when changes are ready",
                if (settings.changesReadyNotice) "On: after a talk, a notification says how many changes wait; tap it to open the Gemini tab" else "Off: no notification; Gemini still finds your talks when you open it",
                settings.changesReadyNotice,
                last,
                below = if (settings.changesReadyNotice) ({ PreflightInlineWarning(Preflight.Target.CHANGES_READY_NOTICE, gate) }) else null,
            ) { want ->
                if (!want) settings.changesReadyNotice = false
                else gate.checkAndApply(Preflight.Target.CHANGES_READY_NOTICE) { settings.changesReadyNotice = true }
            }
        },
        SettingEntry("offload-first", "Gemini", "Offload to Gemini first", GEMINI) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefSwitch(
                "Offload to Gemini first",
                if (settings.offloadFirst) "On: small changes are made here; deep requests go to Gemini first and I keep track here" else "Off: this phone's own models answer, and Gemini is offered for the deep ones",
                settings.offloadFirst, last,
            ) { settings.offloadFirst = it }
        },
        SettingEntry("run-on-phone", "Models", "Run everything on this phone", "Accounts, Models") { vm, last ->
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
        SettingEntry("auto-ranking", "Models", "Automatic ranking", "Accounts, Models") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefSwitch("Automatic ranking", if (settings.autoRanking) "Jarvis tests the models and puts the best first" else "Off: the order of the lists, as you ticked them", settings.autoRanking, last) { settings.autoRanking = it }
        },
        SettingEntry("accounts", "Accounts", "API keys", "Accounts, API keys") { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefRow("API keys", keysSummary(settings), onClick = { vm.open("accounts", vm.screen) }, last = last) { KeysChip(settings) }
        },
        // 11/2.5: the email is typed right here: no screen to open for the common case. Several emails: pick one; the default is what Gemini web opens as.
        SettingEntry("gemini-account", "Accounts", "Google accounts", "Accounts, Google accounts") { vm, last ->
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
                AppButton("Save", ButtonKind.Done, enabled = email.isNotBlank() && valid) {
                    if (settings.addGoogleEmail(email)) { settings.googleEmail = email; email = "" }
                }
                if (emails.size > 1) ChoiceRow("Use another saved email", null, emails.map { it to it }, settings.webEmail().orEmpty(), last = true) { settings.googleEmail = it }
            }
        },
        SettingEntry("gemini-fill", "Gemini", "Fill Gemini for me", GEMINI) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val gate = rememberPreflightGate(vm)
            ChoiceRow(
                "Fill Gemini for me",
                "Experimental (Gemini app & Chrome). After Jarvis opens Gemini: type what you handed over into the chat, and press send if you choose.",
                listOf("off" to "Paste myself", "type" to "Type it, I send", "send" to "Type and send"),
                settings.geminiFillMode,
                last,
                below = if (settings.geminiFillMode != "off") ({ PreflightInlineWarning(Preflight.Target.GEMINI_FILL, gate) }) else null,
            ) { mode ->
                if (mode == "off") settings.geminiFillMode = mode
                else gate.checkAndApply(Preflight.Target.GEMINI_FILL) { settings.geminiFillMode = mode }
            }
        },
        SettingEntry("gemini-read-reply", "Gemini", "Bring Gemini's answer back", GEMINI) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val gate = rememberPreflightGate(vm)
            PrefSwitch(
                "Bring Gemini's answer back",
                if (settings.geminiReadReply) "On (Gemini app & Chrome): waits and shows Gemini's answer here when typing is enabled. Not saved." else "Off: you read the answer in Gemini",
                settings.geminiReadReply,
                last,
                below = if (settings.geminiReadReply) ({ PreflightInlineWarning(Preflight.Target.GEMINI_READ_REPLY, gate) }) else null,
            ) { want ->
                if (!want) settings.geminiReadReply = false
                else gate.checkAndApply(Preflight.Target.GEMINI_READ_REPLY) { settings.geminiReadReply = true }
            }
        },
        SettingEntry("gemini-switch-account", "Gemini", "Switch the Gemini app's account", GEMINI) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val gate = rememberPreflightGate(vm)
            PrefSwitch(
                "Switch the Gemini app's account",
                if (settings.geminiSwitchAccount) "Gemini app only. Picks ${settings.googleEmail.ifBlank { "your email" }} in the Gemini app account list" else "Gemini app only. Off: on another account, Jarvis stops and tells you",
                settings.geminiSwitchAccount,
                last,
                below = if (settings.geminiSwitchAccount) ({ PreflightInlineWarning(Preflight.Target.GEMINI_SWITCH_ACCOUNT, gate) }) else null,
            ) { want ->
                if (!want) settings.geminiSwitchAccount = false
                else gate.checkAndApply(Preflight.Target.GEMINI_SWITCH_ACCOUNT) { settings.geminiSwitchAccount = true }
            }
        },
        SettingEntry("gemini-speak-for-me", "Gemini", "Speak for me in Gemini Live", GEMINI) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val gate = rememberPreflightGate(vm)
            PrefSwitch(
                "Speak for me in Gemini Live",
                if (settings.geminiSpeakForMe) "Gemini app only. Starts Gemini Live in the app and speaks your request aloud" else "Gemini app only. Off: Jarvis types instead (if typing is on)",
                settings.geminiSpeakForMe,
                last,
                below = if (settings.geminiSpeakForMe) ({ PreflightInlineWarning(Preflight.Target.GEMINI_SPEAK_FOR_ME, gate) }) else null,
            ) { want ->
                if (!want) settings.geminiSpeakForMe = false
                else gate.checkAndApply(Preflight.Target.GEMINI_SPEAK_FOR_ME) { settings.geminiSpeakForMe = true }
            }
        },
        SettingEntry("gemini-send-unreadable", "Gemini", "Send even if I cannot read the account", GEMINI) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val gate = rememberPreflightGate(vm)
            PrefSwitch(
                "Send even if I cannot read the account",
                if (settings.geminiSendUnreadable) "Gemini app only. Presses send even when Android hides the Gemini app account" else "Gemini app only. Off: types only and lets you tap send if the account is hidden",
                settings.geminiSendUnreadable,
                last,
                below = if (settings.geminiSendUnreadable) ({ PreflightInlineWarning(Preflight.Target.GEMINI_SEND_UNREADABLE, gate) }) else null,
            ) { want ->
                if (!want) settings.geminiSendUnreadable = false
                else gate.checkAndApply(Preflight.Target.GEMINI_SEND_UNREADABLE) { settings.geminiSendUnreadable = true }
            }
        },
        SettingEntry("gemini-basics-morning", "Gemini", "Refresh horizon snapshot every morning", GEMINI) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            PrefSwitch(
                "Refresh horizon snapshot every morning",
                if (settings.geminiBasicsMorning) "On: first morning look refreshes the cached Horizon Snapshot (overdue items and priorities) when not written yet" else "Off: refresh it yourself from Sync",
                settings.geminiBasicsMorning, last,
            ) { settings.geminiBasicsMorning = it }
        },
        SettingEntry("handover-batch-size", "Gemini", "Items per handover", GEMINI) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            ChoiceRow(
                "Items per handover",
                "50 or 100 items go per handover bundle (100 by default), or All up to 80,000 characters.",
                Offload.BATCH_OPTIONS.map { it to Offload.batchLabel(it) },
                settings.handoverBatchSize,
                last,
            ) { settings.handoverBatchSize = it }
        },
        SettingEntry("brief-cooldown-today", "Limits", "How often Calendar & Next Actions snapshot may run", COACHING) { vm, last -> BriefCooldownRow(vm, com.kbhatiya999.jarvis.core.memory.Briefs.Kind.TODAY, last) },
        SettingEntry("brief-cooldown-checkin", "Limits", "How often the check-in may run", COACHING) { vm, last -> BriefCooldownRow(vm, com.kbhatiya999.jarvis.core.memory.Briefs.Kind.CHECKIN, last) },
        SettingEntry("brief-cooldown-brief", "Limits", "How often Full Horizon Snapshot may run", COACHING) { vm, last -> BriefCooldownRow(vm, com.kbhatiya999.jarvis.core.memory.Briefs.Kind.BRIEF, last) },
        SettingEntry("suggest-rules", "Limits", "Suggestions by rule", COACHING) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val off = settings.suggestOff()
            com.kbhatiya999.jarvis.core.memory.Suggest.Rule.entries.forEachIndexed { i, rule ->
                PrefSwitch("Suggest: ${rule.label.lowercase()}", if (rule.key in off) "off" else "on", rule.key !in off, last = last && i == com.kbhatiya999.jarvis.core.memory.Suggest.Rule.entries.lastIndex) { settings.setSuggestOff(rule.key, !it) }
            }
        },
        SettingEntry("review-rituals", "Limits", "Review rituals", COACHING) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val reviewsOff = settings.reviewsOff()
            com.kbhatiya999.jarvis.core.memory.Reviews.Kind.entries.forEachIndexed { i, k ->
                PrefSwitch("Review: ${k.title.lowercase()}", if (k.wire in reviewsOff) "off" else "on", k.wire !in reviewsOff, last = last && i == com.kbhatiya999.jarvis.core.memory.Reviews.Kind.entries.lastIndex) { settings.setReviewOff(k.wire, !it) }
            }
        },
        SettingEntry("gemini-in-browser", "Gemini", "Open Gemini in the browser", GEMINI) { vm, last ->
            val settings = vm.jarvis.memory.settings.live()
            val gate = rememberPreflightGate(vm)
            PrefSwitch(
                "Open Gemini in the browser",
                if (settings.handOffInBrowser) "On: a hand-off opens Gemini on the web as ${settings.googleEmail.ifBlank { "your browser's account" }}" else "Off: a hand-off opens the Gemini app, which uses the account signed in inside it",
                settings.handOffInBrowser,
                last,
                below = if (!settings.handOffInBrowser) ({ PreflightInlineWarning(Preflight.Target.GEMINI_IN_APP, gate) }) else null,
            ) { want ->
                if (want) settings.handOffInBrowser = true
                else gate.checkAndApply(Preflight.Target.GEMINI_IN_APP) { settings.handOffInBrowser = false }
            }
        },
    )

    private val byId = all.associateBy { it.id }

    fun find(id: String): SettingEntry? = byId[id]
    fun entry(id: String): SettingEntry = byId[id] ?: error("no setting called $id")
}

/**
 * The settings the person put under "Every day" (stored under the old name Essentials: the prefs file and key did not change), in the catalog's order. A fresh install starts with a suggestion ([DEFAULT]); the person changes it on "Change this list". Kept on the phone,
 * in its own file, and read as state so the page follows a change at once.
 */
internal object EssentialsStore {
    private const val PREFS = "jarvis_essentials"
    private const val KEY = "ids"

    /** What a new install shows under "Every day" (24/3.1): the switches used daily. A list the person saved is kept as it is. */
    val DEFAULT = listOf("active-mode", "reach-me", "offload-first", "run-on-phone", "quiet-hours", "keep-recordings", "delete-recordings")

    private var state = mutableStateOf<List<String>?>(null)

    private fun read(context: Context): List<String> {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        val ids = if (saved == null) DEFAULT else saved.split(',').filter { it.isNotBlank() }
        return SettingCatalog.all.map { it.id }.filter { it in ids } // the catalog's order, and nothing that no longer exists
    }

    /** The ids under Every day. Reading it in a composable subscribes to changes. */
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

/**
 * 24/3.1 "Every day": the settings the person chose as the ones used most, drawn at the top of Settings (there is no Essentials page between any more). One group, in the catalog's order; each row is
 * the same control the setting has on its own page. "Change this list" opens [EssentialsEditScreen].
 */
@Composable
internal fun EveryDayRows(vm: JarvisViewModel) {
    val context = LocalContext.current
    vm.jarvis.memory.settings.live()
    val entries = EssentialsStore.ids(context).mapNotNull { SettingCatalog.find(it) }
    Group("Every day") {
        entries.forEach { e -> e.content(vm, false) }
        PrefRow("Change this list", if (entries.isEmpty()) "Nothing is here yet: choose the settings you use every day" else "Choose which settings are shown here", onClick = { vm.open("essentials-edit", "settings") }, last = true)
    }
}

/** Which settings are under "Every day": every setting that can be, each with a switch and the page it also lives on (24/3.1). */
@Composable
fun EssentialsEditScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val ids = EssentialsStore.ids(context)
    Page("Change this list", onBack = { vm.closeScreen() }) {
        Block("Every day") {
            Hint("Switch on the settings you want under Every day, at the top of Settings. Each stays on its own page too: it is the same setting, so changing it in either place changes both.")
            AppButton("Back to the suggested list", ButtonKind.Text) { EssentialsStore.reset(context) }
        }
        SettingCatalog.all.groupBy { it.group }.forEach { (group, list) ->
            Group(group) {
                list.forEachIndexed { i, e ->
                    PrefSwitch(e.title, "Also in: ${e.place}", e.id in ids, last = i == list.lastIndex) { on -> EssentialsStore.set(context, if (on) ids + e.id else ids - e.id) }
                }
            }
        }
    }
}
