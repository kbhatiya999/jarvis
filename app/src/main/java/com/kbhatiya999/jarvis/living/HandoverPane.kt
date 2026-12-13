package com.kbhatiya999.jarvis.living

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.kbhatiya999.jarvis.GeminiAccountWatcher
import com.kbhatiya999.jarvis.GeminiLink
import com.kbhatiya999.jarvis.core.memory.Basics
import com.kbhatiya999.jarvis.core.memory.Contract
import com.kbhatiya999.jarvis.GeminiPage
import com.kbhatiya999.jarvis.core.memory.GeminiTarget
import com.kbhatiya999.jarvis.core.memory.HandOverHelp
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.Offload
import com.kbhatiya999.jarvis.core.memory.SkillUpdate
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.observe
import com.kbhatiya999.jarvis.openAccessibilitySettings
import com.kbhatiya999.jarvis.skillDisplay
import com.kbhatiya999.jarvis.stealthScrub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.core.memory.QueueView
import com.kbhatiya999.jarvis.observeQueue

/**
 * 84/5.1 The queue hand-over pane in the living world UI: shows the queued count, warnings and items,
 * and opens the classic Sync tab via `vm.go("gemini")` where the guarded hand-off lives.
 */
@Composable
fun HandoverPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    val view = observeQueue(vm)
    val memory = vm.jarvis.memory
    val subtitle = when {
        !view.any -> "Nothing waiting"
        view.attentionLevel == QueueView.AttentionLevel.URGENT -> "${view.count} queued · needs attention"
        else -> "${view.count} queued"
    }

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LivingHeader("Hand over", subtitle) {
            LivingButton("Back") { host.back() }
        }

        if (view.authIssues.isNotEmpty() || view.skillWarning != null || view.splitNotice != null || view.failedWrites > 0) {
            LivingCard {
                Text("Needs a look", style = LivingType.small, color = look.warn)
                view.authIssues.forEach { issue ->
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            if (stealth) "Sign-in needed" else issue.line,
                            style = LivingType.small,
                            color = look.warn,
                            modifier = Modifier.weight(1f),
                        )
                        issue.route?.let { route ->
                            LivingButton("Fix") { vm.open(route, null) }
                        }
                    }
                }
                view.skillWarning?.let { warning ->
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            if (stealth) "Skill setup needed" else warning,
                            style = LivingType.small,
                            color = look.warn,
                            modifier = Modifier.weight(1f),
                        )
                        LivingButton("Open Skill") { vm.open("gemini-skill", null) }
                    }
                }
                view.splitNotice?.let { notice ->
                    Text(
                        if (stealth) "Some items are still waiting." else notice,
                        style = LivingType.small,
                        color = look.warn,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (view.failedWrites > 0) {
                    Text("${view.failedWrites} failed local write${if (view.failedWrites == 1) "" else "s"}", style = LivingType.small, color = look.warn)
                }
            }
        }

        LivingCard {
            if (!view.any) {
                Text("Nothing is waiting in the queue.", style = LivingType.body, color = look.muted)
            } else {
                Text(
                    "${view.count} item${if (view.count == 1) "" else "s"} waiting",
                    style = LivingType.small,
                    color = look.accent,
                )
                view.entries.forEach { entry ->
                    Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${entry.kind.label}: ${safe(entry.text)}",
                                style = LivingType.body,
                                color = look.text,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (entry.age.isNotEmpty()) {
                                Text(entry.age, style = LivingType.small, color = look.muted)
                            }
                        }
                        when (entry.action) {
                            QueueView.Action.DROP -> LivingButton("Drop") {
                                memory.dropWaiting(entry.id)
                                host.note(Outcome.APPLIED)
                            }
                            QueueView.Action.UNDO -> LivingButton("Undo") {
                                memory.undoChange(entry.id)
                                host.note(Outcome.APPLIED)
                            }
                            QueueView.Action.NONE -> Unit
                        }
                    }
                }
            }
        }

        SyncCards(vm)
    }
}

/** 84/9.6 Everything the classic Sync tab did: hand over, queue requests, failed writes, skill status, reconnect and the connection test. */
@Composable
private fun SyncCards(vm: JarvisViewModel) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val clock = vm.jarvis.agent.clock
    val scrub = memory.stealthScrub()
    val (skill, handshake) = skillDisplay(vm)
    val ws = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }
    val failed = memory.queue.failed.observe()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var handing by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    var helperOn by remember { mutableStateOf(GeminiAccountWatcher.isEnabled(context)) }
    LifecycleResumeEffect(Unit) {
        helperOn = GeminiAccountWatcher.isEnabled(context)
        onPauseOrDispose {}
    }
    @Composable fun small(text: String, warn: Boolean = false) = Text(text, style = LivingType.small, color = if (warn) look.warn else look.muted)
    @Composable fun kicker(text: String) = Text(text, style = LivingType.small, color = look.accent)

    if (settings.memoryState == MemoryState.NO_LOGIN || settings.memoryState == MemoryState.NOT_SET_UP) LivingCard {
        kicker("Memory connection")
        small(if (settings.memoryState == MemoryState.NO_LOGIN) "Not signed in to Neo4j Aura. Changes stay on this phone." else "The database is not set up yet.", true)
        LivingButtons { LivingButton(if (settings.memoryState == MemoryState.NO_LOGIN) "Sign in to memory" else "Check memory") { vm.open("memory", null) } }
    }
    if (settings.skillPendingVerify && (handshake?.skillVersion ?: 0) < Contract.EXPECTED_SKILL_VERSION) LivingCard {
        kicker("Verify recreated skill")
        small("Recreated in Chrome: verify in a fresh chat to sync Contract v${Contract.EXPECTED_SKILL_VERSION}.", true)
        LivingButtons {
            LivingButton("Verify in Gemini", primary = true) { note = memory.reconnectJarvisMemory() }
            LivingButton("Dismiss") { settings.skillPendingVerify = false }
        }
    }
    if (skill.needsPaste) LivingCard {
        kicker("Gemini skill")
        small(SkillUpdate.line(skill.status, handshake), true)
        SkillUpdate.steps(firstTime = !settings.skillAdded || skill.status == SkillUpdate.Status.NOT_INSTALLED).forEach { small(it) }
        LivingButtons { LivingButton("Update skill") { vm.open("gemini-skill", null) } }
    }
    LivingCard(highlight = true) {
        kicker("Hand over")
        val backlog = memory.backlog()
        if (backlog.any) {
            small(scrub(backlog.title(clock.now()).removePrefix("Waiting for Gemini: ")))
            settings.geminiCardNotes().forEach { small(scrub(it)) }
        } else small(if (settings.pendingHandOffs().isNotEmpty()) "Handed over: Jarvis tells you what changed." else "Nothing is waiting.")
        if (settings.handoverBatchSize != Offload.BATCH_100) small("Batch limit: ${Offload.batchLabel(settings.handoverBatchSize)} items per handover.")
        val raw = (ws?.unsortedRaw ?: 0) + (ws?.unsortedInbox ?: 0)
        LivingButtons {
            @Composable fun queue(what: String, queued: Boolean, add: () -> Unit) = LivingButton(if (queued) "Queued: $what" else "Queue: $what") { if (!queued) add() }
            if (raw > 0) queue("file $raw unsorted", memory.isQueued(Memory.SORT_REQUEST)) { note = memory.sortInGemini(open = false) }
            if ((ws?.unsortedJournal ?: 0) > 0) queue("sort the journal", memory.isQueued(Memory.JOURNAL_SORT_REQUEST)) { note = memory.sortJournalInGemini(open = false) }
            queue("refresh the basics", memory.isQueued(Basics.REQUEST)) { note = memory.refreshBasicsFromGemini(open = false) }
        }
        val launch = { target: GeminiTarget, copyOnly: Boolean ->
            if (!handing) {
                handing = true
                scope.launch {
                    note = try {
                        memory.handOffBacklog(target, copyOnly = copyOnly)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        "Could not hand over: ${e.message ?: "something went wrong"}."
                    }
                    handing = false
                }
            }
        }
        LivingButtons {
            LivingButton(if (handing) "Handing over..." else "Open App", primary = true) { launch(GeminiTarget.APP, false) }
            LivingButton("Open Web") { launch(GeminiTarget.WEB, false) }
            LivingButton("Copy") { launch(GeminiTarget.DEFAULT, true) }
            LivingButton("What this does") { help = !help }
        }
        if (help) HandOverHelp.LINES.forEach { small(it) }
        note?.let { small(scrub(it)) }
    }
    if (failed > 0) LivingCard {
        kicker("Failed local writes")
        val kinds = memory.queue.setAside().map { it.kind }.distinct().joinToString(", ")
        small("$failed write${if (failed == 1) "" else "s"} failed after 8 attempts and were set aside" + (if (kinds.isNotEmpty()) " ($kinds)." else "."), true)
        LivingButtons {
            LivingButton("Retry", primary = true) { scope.launch { val n = memory.retryFailedWrites(); note = if (n > 0) "Retried $n." else null } }
            LivingButton("Dismiss") { scope.launch { val n = memory.dismissFailedWrites(); note = if (n > 0) "Dismissed $n." else null } }
        }
    }
    LivingCard {
        kicker("Horizon snapshot")
        val now = System.currentTimeMillis()
        small(Basics.line(ws?.basicsAtMs, ws?.basicsBy, now, clock::describe), Basics.state(ws?.basicsAtMs, now) != Basics.State.FRESH)
        memory.loopHealth().problems.filterNot { it.startsWith("The Gemini skill is not installed") || it.startsWith("The Gemini skill is outdated") }.forEach { small(scrub(it), true) }
    }
    LivingCard {
        kicker("Reconnect")
        small("Types ${SkillUpdate.RECONNECT_REQUEST} into Gemini on the web as ${(if (stealth) null else settings.webEmail()) ?: "your Google account"} and sends it. Needs \"Jarvis\" on in Accessibility; stay on that page.")
        LivingButtons {
            LivingButton("Reconnect Jarvis memory", primary = true) { note = memory.reconnectJarvisMemory() }
            LivingButton(if (helperOn) "Manage accessibility" else "Turn on accessibility") { openAccessibilitySettings(context) }
            if (helperOn) LivingButton("Turn off accessibility") { GeminiAccountWatcher.disable(context); helperOn = false; note = "Jarvis accessibility turned off." }
            LivingButton(if (reading) "Reading..." else "Read memory again") {
                if (!reading) {
                    reading = true
                    scope.launch {
                        val ok = try { memory.refreshWorkingSet() != null } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
                        reading = false
                        note = if (ok) "Memory read again." else "Could not read memory now."
                    }
                }
            }
        }
    }
    LivingCard {
        kicker("Test connection")
        LivingButtons {
            LivingButton(if (settings.geminiTestToken != null) "Send the test again" else "Send a test") {
                note = if (memory.startGeminiTest()) "The test message is copied; open Task mode in Gemini, type @jar and pick jarvis, paste and send." else "This device cannot open Gemini."
            }
            if (settings.geminiTestToken != null) LivingButton("Check the test") {
                memory.checkGeminiTestAsync { ok, error ->
                    note = when {
                        ok == true -> "Gemini wrote to your memory. It works."
                        ok == false -> "Nothing yet. If Gemini asked to confirm, approve it, then check again."
                        else -> "Could not check: ${error ?: "memory is not reachable"}."
                    }
                }
            }
            GeminiLink(GeminiPage.CHAT, settings)
        }
    }
}
