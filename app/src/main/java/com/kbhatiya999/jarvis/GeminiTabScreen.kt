package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.material3.AlertDialog
import com.kbhatiya999.jarvis.core.memory.HandOverHelp
import com.kbhatiya999.jarvis.core.memory.Basics
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.SkillUpdate
import kotlinx.coroutines.launch

/** What the handshake says, for the bar's badge and this screen (34/1.1). Reads the phone's copy only: no request. */
@Composable
private fun skillStatus(vm: JarvisViewModel): Pair<SkillUpdate.Status, com.kbhatiya999.jarvis.core.memory.Contract.Handshake?> {
    val memory = vm.jarvis.memory
    val ws = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }
    return SkillUpdate.status(ws?.handshake, known = ws != null && ws.ready) to ws?.handshake
}

/** 34/1.2 True while a newer Gemini skill is waiting: the dot on the Gemini tab. */
@Composable
fun geminiUpdateWaiting(vm: JarvisViewModel): Boolean = SkillUpdate.updateWaiting(skillStatus(vm).first)

/** 36/1.2 The dot on the Gemini tab: a newer skill is waiting, or something waits to be handed over (the only trace of Gemini on the other screens). */
@Composable
fun geminiTabBadge(vm: JarvisViewModel): Boolean {
    val memory = vm.jarvis.memory
    memory.settings.live()
    return geminiUpdateWaiting(vm) || memory.backlog().any
}

/** 38/4.1 A Queue button (green, the yes): once its request is in the tray it shows as queued and cannot be pressed again. */
@Composable
private fun QueueButton(what: String, queued: Boolean, onClick: () -> Unit) =
    AppButton(if (queued) "Queued: $what" else "Queue: $what", ButtonKind.Done, enabled = !queued, compact = true, onClick = onClick)

/**
 * 36/1.2 The one place in the app that hands work to Gemini or opens it (34/1.3, 34/1.4). Waiting: what waits (the tray, talks, the phone's changes) with Drop, the one hand-over button, and requests to
 * queue; then the skill status and update steps, Reconnect Jarvis memory, and the pages and test of the one-time setup. Only the UI kit's pieces, buttons sized to their label, no link opens without a tap.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GeminiTabScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val clock = vm.jarvis.agent.clock
    val (status, handshake) = skillStatus(vm)
    val waiting = SkillUpdate.updateWaiting(status)
    val ws = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }
    var note by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    var handing by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var helperOn by remember { mutableStateOf(GeminiAccountWatcher.isEnabled(context)) }
    LifecycleResumeEffect(Unit) {
        helperOn = GeminiAccountWatcher.isEnabled(context)
        onPauseOrDispose {}
    }
    val scope = rememberCoroutineScope()
    // 38/1.1 the "?" at the top: what waits, what Queue does, what Hand over does
    if (help) AlertDialog(
        onDismissRequest = { help = false },
        title = { Text(HandOverHelp.TITLE) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { HandOverHelp.LINES.forEach { Text(it, fontSize = 14.sp) } } },
        confirmButton = { AppButton("OK", ButtonKind.Text) { help = false } },
    )
    Page("Gemini", onBack = { vm.closeScreen() }, action = { HelpIconButton { help = true } }) {
        // ---- what waits, and the one hand-over
        val backlog = memory.backlog()
        val tray = settings.waiting()
        Block("Waiting") {
            if (backlog.any) {
                Hint(backlog.title(clock.now()).removePrefix("Waiting for Gemini: "))
                settings.geminiCardNotes().forEach { Hint(it) }
            } else Hint(if (settings.pendingHandOffs().isNotEmpty()) "Handed over: Jarvis tells you what changed." else "Nothing is waiting.")
            tray.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(item.text.take(90), fontSize = 14.sp, modifier = Modifier.weight(1f))
                    AppButton("Drop", ButtonKind.Text, compact = true) { memory.dropWaiting(item.id) }
                }
            }
            // 38/1.2 top to bottom: what waits, Queue (adds one request, once), Hand over (sends it all; no Queue needed)
            val raw = (ws?.unsortedRaw ?: 0) + (ws?.unsortedInbox ?: 0)
            val journal = ws?.unsortedJournal ?: 0
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (raw > 0) QueueButton("file $raw unsorted", memory.isQueued(Memory.SORT_REQUEST)) { note = memory.sortInGemini(open = false) }
                if (journal > 0) QueueButton("sort the journal", memory.isQueued(Memory.JOURNAL_SORT_REQUEST)) { note = memory.sortJournalInGemini(open = false) }
                QueueButton("refresh the basics", memory.isQueued(Basics.REQUEST)) { note = memory.refreshBasicsFromGemini(open = false) }
            }
            AppButton(if (handing) "Handing over..." else if (memory.toHandOver()) "Hand over" else "Open Gemini", ButtonKind.Primary, enabled = !handing) {
                handing = true
                scope.launch {
                    note = try { memory.handOffBacklog() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { "Could not hand over: ${e.message ?: "something went wrong"}." }
                    handing = false
                }
            }
            note?.let { Hint(it) }
        }
        Block("Talk in Gemini") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AppButton("Gemini Live", ButtonKind.Text, compact = true) { note = memory.talkInGemini() }
                AppButton("Dictate", ButtonKind.Text, compact = true) { note = memory.micInGemini() }
            }
        }
        // 14/3.3 The Basics: a snapshot with its age, never the truth (moved here from Today, 36/2.2)
        val basicsNow = System.currentTimeMillis()
        val basics = com.kbhatiya999.jarvis.core.memory.Basics.state(ws?.basicsAtMs, basicsNow)
        Block("Basics") {
            Hint(com.kbhatiya999.jarvis.core.memory.Basics.line(ws?.basicsAtMs, ws?.basicsBy, basicsNow, clock::describe), if (basics == com.kbhatiya999.jarvis.core.memory.Basics.State.FRESH) Ui.Muted else Ui.Warn)
            memory.loopHealth().problems.filterNot { it.startsWith("The Gemini skill is not installed") }.forEach { Hint(it, Ui.Warn) }
        }

        // ---- the skill
        Group("Skill") {
            PrefRow("Gemini skill", SkillUpdate.line(status, handshake), last = waiting) {
                when {
                    waiting -> Chip("Update waiting", ChipKind.Warn)
                    status == SkillUpdate.Status.UNKNOWN -> Chip("Not read", ChipKind.Warn)
                    else -> Chip("Current", ChipKind.Ok)
                }
            }
            if (!waiting) GroupActions { AppButton("The skill's instructions", ButtonKind.Open, compact = true) { vm.open("gemini-skill", "gemini") } }
        }
        if (waiting) {
            Playbook(
                SkillUpdate.steps(firstTime = status == SkillUpdate.Status.NOT_INSTALLED).mapIndexed { i, s -> PlaybookStep("Update the skill", s, content = {
                    if (i == 0) AppButton("Copy the skill text", ButtonKind.Open, compact = true) { vm.open("gemini-skill", "gemini") }
                }) },
                key = "gemini-skill-update",
            )
        }

        // ---- reconnect
        Block("Reconnect") {
            Hint("Types ${SkillUpdate.RECONNECT_REQUEST} into Gemini on the web as ${settings.webEmail() ?: "your Google account"} and sends it. Needs \"Jarvis Gemini helper\" on in Accessibility; stay on that page.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Reconnect Jarvis memory", ButtonKind.Primary) { note = memory.reconnectJarvisMemory() }
                AppButton(if (helperOn) "Manage Gemini helper" else "Turn on Gemini helper", ButtonKind.Open) { openAccessibilitySettings(context) }
                AppButton(if (reading) "Reading..." else "Read memory again", ButtonKind.Text) {
                    if (!reading) {
                        reading = true
                        scope.launch {
                            val ok = try { memory.refreshWorkingSet() != null } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false }
                            reading = false
                            note = if (ok) "Memory read again." else "Could not read memory now."
                        }
                    }
                }
            }
        }

        // ---- the one-time setup in Gemini: its pages and its test
        Block("Set up") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GeminiLink(GeminiPage.CONNECTORS, settings)
                GeminiLink(GeminiPage.SKILLS, settings, primary = waiting)
                GeminiLink(GeminiPage.CHAT, settings)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(if (settings.geminiTestToken != null) "Send the test again" else "Send a test", ButtonKind.Secondary) { note = if (memory.startGeminiTest()) "The test message is copied; send it in a Task chat." else "This device cannot open Gemini." }
                if (settings.geminiTestToken != null) AppButton("Check the test", ButtonKind.Text) {
                    memory.checkGeminiTestAsync { ok, error -> note = when { ok == true -> "Gemini wrote to your memory. It works."; ok == false -> "Nothing yet. If Gemini asked to confirm, approve it, then check again."; else -> "Could not check: ${error ?: "memory is not reachable"}." } }
                }
            }
            Hint("Gemini account: " + (settings.webEmail() ?: "not set, the email you use with Gemini"))
            AppButton("Gemini account", ButtonKind.Open, compact = true) { vm.open("google-account", "gemini") }
        }
    }
}
