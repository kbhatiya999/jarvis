package com.kbhatiya999.jarvis

import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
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
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.Talkativeness

/** "Balanced", "Rarely", "Often", or "custom": how talkative Jarvis is. */
internal fun talkativeLabel(settings: MemorySettings) = settings.talkativeness?.label?.lowercase() ?: "custom"

/**
 * Jarvis: when it speaks up and how. Everything about its talking in one place, in the order people ask: how it reaches you, when it may, how often, how a talk goes, and how
 * you reach it. Replaces Active mode. The two quick switches are also on Chat; they are the same settings.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun JarvisScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val active = vm.jarvis.active
    val activeSwitch = rememberActiveSwitch(vm)
    val clock = vm.jarvis.agent.clock
    var quietOn by remember { mutableStateOf(active.quietHours) }
    var quietRanges by remember { mutableStateOf(active.quietRanges) }
    var calls by remember { mutableStateOf(active.speakOnCalls) }
    var locked by remember { mutableStateOf(active.speakWhenLocked) }
    var speaker by remember { mutableStateOf(active.speakWithoutHeadphones) }
    var privateAloud by remember { mutableStateOf(active.privateAloud) }
    var ifCannot by remember { mutableStateOf(active.ifCannotSpeak) }
    var morning by remember { mutableStateOf(active.morningPlan) }
    var evening by remember { mutableStateOf(active.eveningLookBack) }
    var eveningHour by remember { mutableStateOf(active.eveningHour) }
    var listen by remember { mutableStateOf(active.listenSeconds) }
    var interrupt by remember { mutableStateOf(active.interruptMode) }
    var chimes by remember { mutableStateOf(active.chimes) }
    var minBattery by remember { mutableStateOf(active.wakeMinBattery) }
    var custom by remember { mutableStateOf(settings.talkativeness == null) }
    var watcherOn by remember { mutableStateOf(AppWatcher.isEnabled(context)) }
    LifecycleResumeEffect(Unit) { watcherOn = AppWatcher.isEnabled(context); onPauseOrDispose {} }
    LaunchedEffect(settings.dailyCap, settings.minGapMinutes, settings.floorHours) { if (settings.talkativeness == null) custom = true }

    Page("Jarvis", onBack = { vm.closeScreen() }) {
        // ---- how it reaches you
        SectionLabel("When Jarvis has something to say")
        val how = when { !settings.proactive -> "wait"; activeSwitch.enabled -> "loud"; else -> "notify" }
        PrefChoice(listOf("loud" to "Out loud", "notify" to "Notification", "wait" to "Wait for me"), how) { choice ->
            when (choice) {
                "loud" -> { settings.proactive = true; memory.planNextWake(); activeSwitch.set(true) }
                "notify" -> { settings.proactive = true; activeSwitch.set(false); memory.planNextWake() }
                else -> { settings.proactive = false; memory.planNextWake() }
            }
        }
        Hint("Out loud needs Active mode, the switch on Chat. With it off this reads Notification: Jarvis still looks around and plans, and a notification lets you answer.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { QuietMenu(memory, clock::describe) }
        Group {
            PrefRow("Next look around", memory.nextWake.observe()?.let { clock.describe(it.at) } ?: if (settings.proactive) "Not armed yet" else "Jarvis waits until you ask", onClick = { vm.open("today", "jarvis") }) {
                AppButton("Test now", ButtonKind.Text) { ActiveModeService.test(context) }
            }
        }

        // ---- when it may talk
        SectionLabel("When it may talk")
        Group {
            PrefSwitch("Quiet hours", if (quietOn) "Silent in the hours below" else "Off: it may speak at any hour", quietOn, last = !quietOn) { quietOn = it; active.quietHours = it; memory.planNextWake() }
            if (quietOn) {
                quietRanges.forEachIndexed { i, r ->
                    PrefRow(r.label(), if (r.isEmpty) "Same hour twice: this covers nothing" else null) {
                        HourPicker(r.from) { h -> quietRanges = quietRanges.toMutableList().also { it[i] = r.copy(from = h) }; active.quietRanges = quietRanges; memory.planNextWake() }
                        Text("to")
                        HourPicker(r.to) { h -> quietRanges = quietRanges.toMutableList().also { it[i] = r.copy(to = h) }; active.quietRanges = quietRanges; memory.planNextWake() }
                        AppButton("Remove", ButtonKind.Danger) { quietRanges = quietRanges.filterIndexed { j, _ -> j != i }; active.quietRanges = quietRanges; memory.planNextWake() }
                    }
                }
                PrefRow("Add a range", "An end earlier than the start runs through midnight", last = true) {
                    AppButton("Add", ButtonKind.Secondary) { quietRanges = quietRanges + HourRange(13, 14); active.quietRanges = quietRanges; memory.planNextWake() }
                }
            }
        }
        if (quietOn) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Sleep" to HourRange(23, 7), "Lunch" to HourRange(13, 14), "Work block" to HourRange(10, 12)).forEach { (name, r) ->
                Chip("+ $name", ChipKind.Neutral) { quietRanges = quietRanges + r; active.quietRanges = quietRanges; memory.planNextWake() }
            }
        }
        Group {
            PrefSwitch("Speak during calls", if (calls) "On: it may speak up on a call" else "Off: it waits until the call ends", calls) { calls = it; active.speakOnCalls = it }
            PrefSwitch("Speak while the phone is locked", if (locked) "On" else "Off: a notification instead", locked) { locked = it; active.speakWhenLocked = it }
            PrefSwitch("Out loud without headphones", if (speaker) "On: the speaker is fine" else "Off: a notification unless headphones are on", speaker, last = true) { speaker = it; active.speakWithoutHeadphones = it }
        }
        Text("Private things out loud", modifier = Modifier.padding(start = 4.dp))
        PrefChoice(listOf(ActiveMode.PRIVATE_HEADPHONES to "Headphones only", ActiveMode.PRIVATE_ALWAYS to "Always", ActiveMode.PRIVATE_NEVER to "Never"), privateAloud) { privateAloud = it; active.privateAloud = it }
        Hint("A talk about a private thing that stays off the speaker arrives as a notification that does not show what it is about.")
        Text("If it cannot speak right now", modifier = Modifier.padding(start = 4.dp))
        PrefChoice(listOf(ActiveMode.CANNOT_NOTIFY to "Notify me", ActiveMode.CANNOT_WAIT to "Wait", ActiveMode.CANNOT_DROP to "Drop it"), ifCannot) { ifCannot = it; active.ifCannotSpeak = it }
        Hint("Do Not Disturb, silent mode and a ringing phone always hold it back. That is not a setting.")

        // ---- how often
        SectionLabel("How talkative")
        PrefChoice(listOf(Talkativeness.RARELY to "Rarely", Talkativeness.BALANCED to "Balanced", Talkativeness.OFTEN to "Often", null to "Custom"), if (custom) null else settings.talkativeness) { choice ->
            if (choice == null) custom = true else { custom = false; settings.talkativeness = choice; memory.planNextWake() }
        }
        Hint("At most ${settings.dailyCap} talks a day, ${settings.minGapMinutes} minutes apart, a look around every ${settings.floorHours} hours. It waits longer after talks that get no answer and goes back to normal when you answer.")
        if (custom) {
            Text("Talks a day, at most", modifier = Modifier.padding(start = 4.dp))
            PrefChoice(listOf(4, 6, 8, 12, 20).map { it to "$it" }, settings.dailyCap.takeIf { it in listOf(4, 6, 8, 12, 20) } ?: -1) { settings.dailyCap = it; memory.planNextWake() }
            Text("Minutes between two talks, at least", modifier = Modifier.padding(start = 4.dp))
            PrefChoice(listOf(10, 20, 30, 60, 120).map { it to "$it" }, settings.minGapMinutes.takeIf { it in listOf(10, 20, 30, 60, 120) } ?: -1) { settings.minGapMinutes = it; memory.planNextWake() }
            Text("Hours between looks around", modifier = Modifier.padding(start = 4.dp))
            PrefChoice(listOf(2, 3, 4, 6, 8).map { it to "$it" }, settings.floorHours.takeIf { it in listOf(2, 3, 4, 6, 8) } ?: -1) { settings.floorHours = it; memory.planNextWake() }
        }
        Group {
            PrefSwitch("Morning plan", if (morning) "The first look after quiet hours plans the day" else "Off: that look is just a look", morning) { morning = it; active.morningPlan = it; memory.planNextWake() }
            PrefSwitch("Evening look-back", if (evening) "At ${HourRange.hourLabel(eveningHour)}, how the day went" else "Off", evening, last = !evening) { evening = it; active.eveningLookBack = it; memory.planNextWake() }
            if (evening) PrefRow("Evening look-back at", HourRange.hourLabel(eveningHour), last = true) { HourPicker(eveningHour) { eveningHour = it; active.eveningHour = it; memory.planNextWake() } }
        }

        // ---- how a talk goes
        SectionLabel("Talking with Jarvis")
        Text("How long it waits for your answer", modifier = Modifier.padding(start = 4.dp))
        PrefChoice(listOf(8, 12, 20, 30).map { it to "$it s" }, listOf(8, 12, 20, 30).minBy { kotlin.math.abs(it - listen) }) { listen = it; active.listenSeconds = it }
        Text("Cutting it off", modifier = Modifier.padding(start = 4.dp))
        PrefChoice(listOf(ActiveMode.INTERRUPT_NAME to "Say “Jarvis”", ActiveMode.INTERRUPT_ANY to "Any talking", ActiveMode.INTERRUPT_NEVER to "Never"), interrupt) { interrupt = it; active.interruptMode = it }
        Group { PrefSwitch("Wake and sleep sounds", if (chimes) "A chime when it starts and when it stops listening" else "Off", chimes, last = true) { chimes = it; active.chimes = it } }

        // ---- reaching it
        SectionLabel("Reaching Jarvis")
        Text("The phone listens for “Jarvis”", modifier = Modifier.padding(start = 4.dp))
        PrefChoice(listOf(ActiveMode.WAKE_CONVERSATION to "Only while talking", ActiveMode.WAKE_ALWAYS to "Always", ActiveMode.WAKE_OFF to "Never"), vm.wakeMode, ) { vm.chooseWakeMode(it) }
        Hint("Offline, on the phone; nothing leaves it. It rests in quiet hours, and on a low battery unless charging. Only the word “Jarvis” wakes it; after it, say anything.")
        if (vm.wakeMode == ActiveMode.WAKE_ALWAYS) {
            Text("Rest below this battery", modifier = Modifier.padding(start = 4.dp))
            PrefChoice(listOf(0, 15, 20, 30, 50).map { it to if (it == 0) "Never" else "$it%" }, listOf(0, 15, 20, 30, 50).minBy { kotlin.math.abs(it - minBattery) }) { minBattery = it; active.wakeMinBattery = it; ActiveModeService.refreshWake(context) }
        }
        Group {
            PrefRow("Start talks from the background", if (watcherOn) "App watcher is allowed" else "Needs the App watcher permission", onClick = { context.startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                Chip(if (watcherOn) "Allowed" else "Allow", if (watcherOn) ChipKind.Ok else ChipKind.Warn)
            }
            PrefRow("Speech model", if (vm.wakeModelReady) "Downloaded (40 MB, once)" else "Needed for the word “Jarvis”", last = false) {
                if (vm.wakeDownload != null) Text("${(vm.wakeDownload!! * 100).toInt()}%")
                else if (vm.wakeModelReady) Chip("Ready", ChipKind.Ok) else AppButton("Download", ButtonKind.Secondary) { vm.downloadModel() }
            }
            PrefRow("Advanced", "Wake from the lock screen with a Google Home routine", onClick = { vm.open("routine", "jarvis") }, last = true)
        }
        vm.wakeError?.let { Hint(it, Ui.Bad) }
    }
}

/** An hour of the day, chosen from a menu ("11 pm", "midnight"). */
@Composable
internal fun HourPicker(hour: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text(HourRange.hourLabel(hour)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            (0..23).forEach { h -> DropdownMenuItem(text = { Text(HourRange.hourLabel(h)) }, onClick = { onPick(h); open = false }) }
        }
    }
}
