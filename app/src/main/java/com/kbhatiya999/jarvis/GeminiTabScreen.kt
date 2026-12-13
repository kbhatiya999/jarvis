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
import com.kbhatiya999.jarvis.core.memory.GeminiTarget
import com.kbhatiya999.jarvis.core.memory.HandOverHelp
import com.kbhatiya999.jarvis.core.memory.Basics
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.Offload
import com.kbhatiya999.jarvis.core.memory.SkillUpdate
import kotlinx.coroutines.launch

/** What the handshake says, for the bar's badge and this screen (34/1.1 + 46/1.2). Reads the phone's copy only: no request. */
@Composable
internal fun skillDisplay(vm: JarvisViewModel): Pair<SkillUpdate.Display, com.kbhatiya999.jarvis.core.memory.Contract.Handshake?> {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val ws = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }
    val status = SkillUpdate.status(ws?.handshake, known = ws != null && ws.ready)
    return SkillUpdate.describe(ws?.handshake, known = ws != null && ws.ready, skillAdded = settings.skillAdded, tested = settings.geminiTested).copy(status = status) to ws?.handshake
}

/** 34/1.2 True while a newer Gemini skill is waiting: the dot on the Gemini tab. */
@Composable
fun geminiUpdateWaiting(vm: JarvisViewModel): Boolean = SkillUpdate.updateWaiting(skillDisplay(vm).first.status)

/** 36/1.2 The dot on Sync in Settings: a newer skill is waiting, something waits to be handed over, or Aura is signed out. */
@Composable
fun geminiTabBadge(vm: JarvisViewModel): Boolean {
    val memory = vm.jarvis.memory
    memory.settings.live()
    return geminiUpdateWaiting(vm) || memory.backlog().any || memory.settings.memoryState == MemoryState.NO_LOGIN
}

/** 48/1.1 Compact top-bar warning pill shown next to the Settings gear when the Gemini skill needs setup or updating. */
@Composable
fun SkillTopBarPill(vm: JarvisViewModel) {
    skillDisplay(vm).first.pillLabel?.let { label ->
        SkillWarnPill(label) { vm.open("gemini-skill", vm.screen) }
    }
}

/** 48/1.1 Dot on top-bar Settings gear: non-skill sync warnings only while the top-bar skill pill is already shown. */
@Composable
fun settingsGearBadge(vm: JarvisViewModel): Boolean {
    val memory = vm.jarvis.memory
    memory.settings.live()
    val skillPillHidden = skillDisplay(vm).first.pillLabel == null
    return (geminiUpdateWaiting(vm) && skillPillHidden) || memory.backlog().any || memory.settings.memoryState == MemoryState.NO_LOGIN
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
    val (skillDisplay, handshake) = skillDisplay(vm)
    val status = skillDisplay.status
    val ws = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }
    val failedCount = memory.queue.failed.observe()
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
    Page("Sync", onBack = { vm.closeScreen() }, action = { HelpIconButton { help = true } }) {
        // ---- 46/1.2 prominent Neo4j auth & Skill sync warnings before handing over
        if (settings.memoryState == MemoryState.NO_LOGIN || settings.memoryState == MemoryState.NOT_SET_UP) Block("Memory connection") {
            Hint(
                if (settings.memoryState == MemoryState.NO_LOGIN) "Not signed in to Neo4j Aura — phone changes stay on this phone and memory status may be out of date."
                else "Neo4j database is not set up yet — open Memory to check or prepare it.",
                Ui.Warn,
            )
            AppButton(if (settings.memoryState == MemoryState.NO_LOGIN) "Sign in to memory" else "Check memory", ButtonKind.Open, compact = true) { vm.open("memory", "gemini") }
        }
        if (settings.skillPendingVerify && (handshake?.skillVersion ?: 0) < com.kbhatiya999.jarvis.core.memory.Contract.EXPECTED_SKILL_VERSION) Block("Verify recreated skill", tone = CardTone.Highlight) {
            Hint("Recreated in Chrome — tap Verify in Gemini (in a fresh chat) to sync Contract v${com.kbhatiya999.jarvis.core.memory.Contract.EXPECTED_SKILL_VERSION}.", Ui.Warn)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Verify in Gemini", ButtonKind.Primary, compact = true) { note = memory.reconnectJarvisMemory() }
                AppButton("Dismiss", ButtonKind.Text, compact = true) { settings.skillPendingVerify = false }
            }
        }
        if (skillDisplay.needsPaste) Block("Gemini skill") {
            Hint(SkillUpdate.line(status, handshake), Ui.Warn)
            SkillUpdate.steps(firstTime = !settings.skillAdded || status == SkillUpdate.Status.NOT_INSTALLED)
                .forEachIndexed { idx, stepText -> Hint("${idx + 1}. $stepText") }
            AppButton("Update skill", ButtonKind.Open, compact = true) { vm.open("gemini-skill", "gemini") }
        }
        // ---- what waits, and explicit App / Web / Copy handover actions
        val backlog = memory.backlog()
        val tray = settings.waiting()
        val stealth = settings.stealthMode // 76/8.1
        val scrub = memory.stealthScrub()
        Block("Waiting") {
            if (backlog.any) {
                Hint(scrub(backlog.title(clock.now()).removePrefix("Waiting for Gemini: ")))
                settings.geminiCardNotes().forEach { Hint(scrub(it)) }
            } else Hint(if (settings.pendingHandOffs().isNotEmpty()) "Handed over: Jarvis tells you what changed." else "Nothing is waiting.")
            settings.lastSplitNotice?.let { Hint(scrub(it), Ui.Warn) }
            if (settings.handoverBatchSize != Offload.BATCH_100) {
                Hint("Batch limit: ${Offload.batchLabel(settings.handoverBatchSize)} items per handover (change in Automation).")
            }
            tray.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (stealth) memory.maskedTitle(item.text) else item.text.take(90), fontSize = 14.sp, modifier = Modifier.weight(1f))
                    AppButton("Drop", ButtonKind.Text, compact = true) { memory.dropWaiting(item.id) }
                }
            }
            // 38/1.2 top to bottom: what waits, Queue (adds one request, once), Hand over actions (Open App, Open Web, Copy)
            val raw = (ws?.unsortedRaw ?: 0) + (ws?.unsortedInbox ?: 0)
            val journal = ws?.unsortedJournal ?: 0
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (raw > 0) QueueButton("file $raw unsorted", memory.isQueued(Memory.SORT_REQUEST)) { note = memory.sortInGemini(open = false) }
                if (journal > 0) QueueButton("sort the journal", memory.isQueued(Memory.JOURNAL_SORT_REQUEST)) { note = memory.sortJournalInGemini(open = false) }
                QueueButton("refresh the basics", memory.isQueued(Basics.REQUEST)) { note = memory.refreshBasicsFromGemini(open = false) }
            }
            val launch = { target: GeminiTarget, copyOnly: Boolean ->
                handing = true
                scope.launch {
                    note = try {
                        memory.handOffBacklog(target, copyOnly = copyOnly)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        "Could not hand over: ${e.message ?: "something went wrong"}."
                    }
                    handing = false
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AppButton(if (handing) "Handing over..." else "Open App", ButtonKind.Open, compact = true, enabled = !handing) { launch(GeminiTarget.APP, false) }
                AppButton(if (handing) "Handing over..." else "Open Web", ButtonKind.Primary, compact = true, enabled = !handing) { launch(GeminiTarget.WEB, false) }
                AppButton("Copy", ButtonKind.Secondary, compact = true, enabled = !handing) { launch(GeminiTarget.DEFAULT, true) }
            }
            note?.let { Hint(scrub(it)) }
        }
        if (failedCount > 0) Block("Failed local writes") {
            val kinds = memory.queue.setAside().map { it.kind }.distinct().joinToString(", ")
            Hint(
                "$failedCount local write${if (failedCount == 1) "" else "s"} failed after 8 attempts and were set aside" +
                    (if (kinds.isNotEmpty()) " ($kinds)." else "."),
                Ui.Warn,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Retry", ButtonKind.Primary, compact = true) {
                    scope.launch {
                        val retried = memory.retryFailedWrites()
                        note = if (retried > 0) "Retried $retried failed local write${if (retried == 1) "" else "s"}." else null
                    }
                }
                AppButton("Dismiss", ButtonKind.Text, compact = true) {
                    scope.launch {
                        val dismissed = memory.dismissFailedWrites()
                        note = if (dismissed > 0) "Dismissed $dismissed failed local write${if (dismissed == 1) "" else "s"}." else null
                    }
                }
            }
        }
        // 14/3.3 The Basics: a snapshot with its age, never the truth
        val basicsNow = System.currentTimeMillis()
        val basics = com.kbhatiya999.jarvis.core.memory.Basics.state(ws?.basicsAtMs, basicsNow)
        Block("Horizon Snapshot") {
            Hint(com.kbhatiya999.jarvis.core.memory.Basics.line(ws?.basicsAtMs, ws?.basicsBy, basicsNow, clock::describe), if (basics == com.kbhatiya999.jarvis.core.memory.Basics.State.FRESH) Ui.Muted else Ui.Warn)
            memory.loopHealth().problems.filterNot { it.startsWith("The Gemini skill is not installed") || it.startsWith("The Gemini skill is outdated") }.forEach { Hint(scrub(it), Ui.Warn) }
        }

        // ---- reconnect
        Block("Reconnect") {
            Hint("Types ${SkillUpdate.RECONNECT_REQUEST} into Gemini on the web as ${(if (stealth) null else settings.webEmail()) ?: "your Google account"} and sends it. Needs \"Jarvis\" on in Accessibility; stay on that page.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Reconnect Jarvis memory", ButtonKind.Primary) { note = memory.reconnectJarvisMemory() }
                AppButton(if (helperOn) "Manage accessibility" else "Turn on accessibility", ButtonKind.Open) { openAccessibilitySettings(context) }
                if (helperOn) {
                    AppButton("Turn off accessibility", ButtonKind.Secondary) {
                        GeminiAccountWatcher.disable(context)
                        helperOn = false
                        note = "Jarvis accessibility turned off."
                    }
                }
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

        // ---- test connection
        Block("Test connection") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(if (settings.geminiTestToken != null) "Send the test again" else "Send a test", ButtonKind.Secondary) {
                    note = if (memory.startGeminiTest()) "The test message is copied; open Task mode in Gemini, type @jar and pick jarvis, paste and send." else "This device cannot open Gemini."
                }
                if (settings.geminiTestToken != null) {
                    AppButton("Check the test", ButtonKind.Text) {
                        memory.checkGeminiTestAsync { ok, error ->
                            note = when {
                                ok == true -> "Gemini wrote to your memory. It works."
                                ok == false -> "Nothing yet. If Gemini asked to confirm, approve it, then check again."
                                else -> "Could not check: ${error ?: "memory is not reachable"}."
                            }
                        }
                    }
                }
                GeminiLink(GeminiPage.CHAT, settings)
            }
        }
    }
}
