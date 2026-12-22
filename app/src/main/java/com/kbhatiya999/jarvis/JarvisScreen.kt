package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kbhatiya999.jarvis.core.ActiveMode
import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.memory.AskWindows
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.Tuning
import com.kbhatiya999.jarvis.core.memory.Weekly
import com.kbhatiya999.jarvis.living.LocalLook

/** 12/3.1 The limits that are on, in a few words ("no limits" when none is): for the Settings summary. */
internal fun limitsLabel(settings: MemorySettings, active: ActiveMode): String {
    val on = buildList {
        if (active.quietHours) add("quiet hours")
        if (active.cooldownSeconds > 0) add("wait ${active.cooldownSeconds / 60} min")
        if (settings.dailyCap > 0) add("${settings.dailyCap} a day")
        if (settings.speakBudget > 0) add("${settings.speakBudget} interruptions a day")
    }
    return if (on.isEmpty()) "no limits" else on.joinToString(", ")
}

/**
 * 24/4.1 When Jarvis speaks up (screen `jarvis`, also `active`): how it reaches you, when it may, how often, and where and when out loud. It was one long page with how a talk goes and how you wake it;
 * those are [TalkingScreen] now. The listening-mode and quiet switches are also in the chat bar; they are the same settings.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SpeakUpScreen(vm: JarvisViewModel) {
    val look = LocalLook.current
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val active = vm.jarvis.active
    val activeSwitch = rememberActiveSwitch(vm)
    val gate = rememberPreflightGate(vm)
    val clock = vm.jarvis.agent.clock
    var quietOn by remember { mutableStateOf(active.quietHours) }
    var quietRanges by remember { mutableStateOf(active.quietRanges) }
    var privateAloud by remember { mutableStateOf(active.privateAloud) }
    var ifCannot by remember { mutableStateOf(active.ifCannotSpeak) }
    var morning by remember { mutableStateOf(active.morningPlan) }
    var evening by remember { mutableStateOf(active.eveningLookBack) }

    // Minimal proactive & quiet-hours core; limits, ask windows, stats, and cooldowns live on CoachingLimitsScreen.
    Page("Quiet & voice", onBack = { vm.closeScreen() }) {
        // 110/2.1 the three merged choices come first: how much, where it may speak, and my day
        Group("How Jarvis behaves") {
            SettingRow("active-mode", vm)
            SettingRow("pace", vm)
            SettingRow("speak-aloud", vm)
            SettingRow("martin-voice", vm)
            SettingRow("my-day", vm, last = true)
        }

        Group("Reaching you") {
            SettingRow("reach-me", vm)
            GroupNote("Out loud needs Active mode (the icon in the chat bar, or Voice). With it off this reads Notification: Jarvis still looks around and plans, and a notification lets you answer.")
            GroupActions { QuietMenu(memory, clock::describe) }
            PrefRow("Next look around", memory.nextWake.observe()?.let { clock.describe(it.at) } ?: if (settings.proactive) "Not armed yet" else "Jarvis waits until you ask", onClick = { vm.open("now", "jarvis") }, last = true) {
                AppButton("Test now", ButtonKind.Text) { ActiveModeService.test(context) }
            }
        }

        Group("Looking around") {
            PrefSwitch(
                "Morning brief",
                if (morning) "The first time you unlock the phone after quiet hours, Jarvis gives the day: routines, what is urgent, what passed, what was kept aside" else "Off: no brief when you unlock",
                morning,
                below = if (morning) ({ PreflightInlineWarning(com.kbhatiya999.jarvis.core.memory.Preflight.Target.PROACTIVE_SUBSETTING, gate) }) else null,
            ) { morning = it; active.morningPlan = it }
            PrefSwitch(
                "Evening look-back",
                if (evening) "At ${"%02d:%02d".format(active.eveningHour, active.eveningMinute)}, how the day went" else "Off",
                evening,
                last = false,
                below = if (evening) ({ PreflightInlineWarning(com.kbhatiya999.jarvis.core.memory.Preflight.Target.PROACTIVE_SUBSETTING, gate) }) else null,
            ) { evening = it; active.eveningLookBack = it; memory.planNextWake() }
            GroupDetail {
                Text("Look around every", color = look.text)
                PrefChoice(listOf(2, 3, 4, 6, 8).map { it to "$it h" }, settings.floorHours.takeIf { it in listOf(2, 3, 4, 6, 8) } ?: -1) { settings.floorHours = it; memory.planNextWake() }
                Hint("Not a limit: how often Jarvis checks what it knows when nothing is planned. Each look is a model request.")
            }
        }

        Group("When it may talk") {
            GroupDetail {
                Text("Private things out loud", color = look.text)
                PrefChoice(listOf(ActiveMode.PRIVATE_HEADPHONES to "Headphones only", ActiveMode.PRIVATE_ALWAYS to "Always", ActiveMode.PRIVATE_NEVER to "Never"), privateAloud) { privateAloud = it; active.privateAloud = it }
                Hint("A talk about a private thing that stays off the speaker arrives as a notification that does not show what it is about.")
                Text("If it cannot speak right now", color = look.text)
                PrefChoice(listOf(ActiveMode.CANNOT_NOTIFY to "Notify me", ActiveMode.CANNOT_WAIT to "Wait", ActiveMode.CANNOT_DROP to "Drop it"), ifCannot) { ifCannot = it; active.ifCannotSpeak = it }
                Hint("Do Not Disturb, silent mode and a ringing phone always hold it back. That is not a setting.")
            }
        }

        Group("More about talking") {
            PrefRow("Voice", talkingSummary(vm), onClick = { vm.open("talking", "jarvis") })
            PrefRow("Google Home wake", "Hey Google routine wake & lock-screen setup, per Google account", onClick = { vm.open("routine", "jarvis") })
            PrefRow("Last 7 days and snapshots", "How Jarvis did, brief cooldowns, and reviews", onClick = { vm.open("coaching-limits", "jarvis") }, last = true)
        }
    }
}

/**
 * Secondary coaching-tuning screen (route: `coaching-limits`): last 7 days adherence, rate limits,
 * ask windows, brief cooldowns, and review/suggestion switches.
 */
@Composable
fun CoachingLimitsScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val clock = vm.jarvis.agent.clock
    var briefNote by remember { mutableStateOf<String?>(null) }
    val week = memory.weeklyReport()
    val weekLines = Weekly.lines(week)
    val adherence = memory.adherenceLines()
    val counted = "Counted from what Jarvis raised and how you answered. A kind of thing you rarely answer in a part of the day waits for the digest there; one you usually answer may speak. It needs ${Tuning.MIN_SAMPLE} answers before it changes anything."

    Page("Limits", onBack = { vm.closeScreen() }) {
        Group("Last 7 days") {
            weekLines.forEachIndexed { i, line -> PrefRow(line, last = i == weekLines.lastIndex) }
            if (adherence.isEmpty()) GroupNote(counted)
        }
        if (adherence.isNotEmpty()) Group("Routines") {
            adherence.forEachIndexed { i, line ->
                PrefRow(line, last = i == adherence.lastIndex)
            }
            GroupNote(counted)
        }

        val asks = memory.currentWorkingSet()?.askWindows
        Group("Ask windows") {
            val said = asks?.let { AskWindows.lines(it) }.orEmpty()
            if (said.isNotEmpty()) said.forEachIndexed { i, line ->
                PrefRow(line, "From what you said, kept in your memory", last = i == said.lastIndex)
            }
            else GroupNote("Nothing written in your memory yet. Tell Jarvis when it may ask (\"ask me between 9 and 11 on weekdays, two things at a time, three times a day\", or \"ask me about MongoDB on weekends\"); it is handed to Gemini, which keeps it. Until then these apply.")
            GroupNote("Outside the hours, Jarvis keeps things for the next window. Your own reminders and timers, and the morning and evening you switched on, are not held. A hard deadline due within a day may still reach you as a quiet notification, never aloud.")
        }

        Group("Horizon Snapshots") {
            com.kbhatiya999.jarvis.core.memory.Briefs.Kind.entries.forEachIndexed { idx, kind ->
                val lastRun = settings.briefLast(kind)
                PrefRow(
                    kind.title.replaceFirstChar { it.uppercase() },
                    (lastRun?.let { "Last run ${clock.describe(it.at)}" } ?: "Not run yet") + " · at most every ${com.kbhatiya999.jarvis.core.memory.Briefs.age(settings.briefCooldownMinutes(kind) * 60_000L)}",
                    last = idx == com.kbhatiya999.jarvis.core.memory.Briefs.Kind.entries.lastIndex,
                ) {
                    AppButton("Run now", ButtonKind.Secondary) { briefNote = "Running the ${kind.title}…"; vm.runBrief(kind) { briefNote = it } }
                }
            }
            briefNote?.let { GroupNote(it) }
            settings.briefRuns().firstOrNull()?.let { GroupNote("Last brief: " + it.line(clock::describe)) }
        }

        Group("Reviews") {
            GroupNote("Reviews are a card in Review and a line in the evening wrap, never a voice: the weekly one on Sunday evening, the monthly one from the first Sunday, the yearly one in the last week of December. Suggestions are cards and digest lines, never interruptions. An item you answer Not now twice is muted for ${com.kbhatiya999.jarvis.core.memory.Suggest.MUTE_DAYS} days.")
        }
    }
}

/**
 * 24/4.1 Talking & voice (screen `talking`): how a talk goes (how long it waits, cutting it off, the chimes, the names it listens for) and how you wake it by voice (the word "Jarvis", its battery
 * floor, the speech model, the App watcher); the Google Home routine is its own page one row under the listening mode (27/4.3). The listening mode is the first row. Recordings are in Privacy & data, one row away.
 */
@Composable
fun TalkingScreen(vm: JarvisViewModel) {
    val look = LocalLook.current
    val context = LocalContext.current
    val active = vm.jarvis.active
    vm.jarvis.memory.settings.live()
    var minBattery by remember { mutableStateOf(active.wakeMinBattery) }
    // 72/1.3 Observe live accessibility state instead of reading once on resume.
    val watcherOn = rememberA11yOn()

    Page("Voice", onBack = { vm.closeScreen() }) {
        Group("Listening mode") {
            SettingRow("active-mode", vm)
            // 27/4.3 Its own page: a live checklist, the Google Home steps and the last wake attempts.
            val routineReady = SelfCheck.routineChecks(context).all { it.ok == true }
            PrefRow("Google Home wake", if (routineReady) "Set up on this phone: say “${com.kbhatiya999.jarvis.core.RoutineTrigger.spoken()}”, even locked" else "Needs a fix on this phone; also the routine in Google Home", onClick = { vm.open("routine", "talking") }, last = true) {
                Chip(if (routineReady) "Ready" else "Fix", if (routineReady) ChipKind.Ok else ChipKind.Warn)
            }
        }
        Group("How a talk goes") {
            PrefRow("Talk recordings", "Keep them or not, and delete them: in Privacy & data", onClick = { vm.open("privacy", "talking") }, last = true)
        }

        // ---- reaching it
        Group("Waking Jarvis by voice") {
            GroupNote("Offline, on the phone; nothing leaves it. It rests in quiet hours, and on a low battery unless charging. Only the word “Jarvis” wakes it; after it, say anything.")
            if (vm.wakeMode == ActiveMode.WAKE_ALWAYS) GroupDetail {
                Text("Rest below this battery", color = look.text)
                PrefChoice(listOf(0, 15, 20, 30, 50).map { it to if (it == 0) "Never" else "$it%" }, listOf(0, 15, 20, 30, 50).minBy { kotlin.math.abs(it - minBattery) }) { minBattery = it; active.wakeMinBattery = it; ActiveModeService.refreshWake(context) }
            }
            PrefRow("Start talks from the background", if (watcherOn) "Jarvis accessibility is allowed" else "Needs Jarvis accessibility permission", onClick = { openAccessibilitySettings(context) }) {
                Chip(if (watcherOn) "Allowed" else "Allow", if (watcherOn) ChipKind.Ok else ChipKind.Warn)
            }
            PrefRow("Speech model", if (vm.wakeModelReady) "Downloaded (40 MB, once)" else "Needed for the word “Jarvis”", last = true) {
                if (vm.wakeDownload != null) Text("${(vm.wakeDownload!! * 100).toInt()}%", color = look.go)
                else if (vm.wakeModelReady) Chip("Ready", ChipKind.Ok) else AppButton("Download", ButtonKind.Primary) { vm.downloadModel() }
            }
            vm.wakeError?.let { GroupNote(it, look.red) }
        }
    }
}

/** An hour of the day, chosen from a menu ("11 pm", "midnight"). */
@Composable
internal fun HourPicker(hour: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AppButton(HourRange.hourLabel(hour), ButtonKind.Secondary) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (0..23).forEach { h -> DropdownMenuItem(text = { Text(HourRange.hourLabel(h)) }, onClick = { onPick(h); open = false }) }
        }
    }
}
