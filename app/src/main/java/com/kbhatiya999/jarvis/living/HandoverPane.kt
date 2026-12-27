package com.kbhatiya999.jarvis.living

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.kbhatiya999.jarvis.GeminiPage
import com.kbhatiya999.jarvis.ReviewEditDialog
import com.kbhatiya999.jarvis.rememberHeldRejects
import com.kbhatiya999.jarvis.core.memory.GeminiHandoverSession
import com.kbhatiya999.jarvis.core.memory.GeminiTarget
import com.kbhatiya999.jarvis.core.memory.HandOverHelp
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.Offload
import com.kbhatiya999.jarvis.core.memory.SkillUpdate
import com.kbhatiya999.jarvis.domain.HandoverSessionRef
import com.kbhatiya999.jarvis.domain.HandoverState
import com.kbhatiya999.jarvis.domain.HandoverTurn
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.observe
import com.kbhatiya999.jarvis.openAccessibilitySettings
import com.kbhatiya999.jarvis.skillDisplay
import com.kbhatiya999.jarvis.rememberSkillFix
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
    val view = observeQueue(vm)
    val handover = vm.jarvis.app.handover
    val scope = rememberCoroutineScope()
    var reviewError by remember { mutableStateOf<String?>(null) }
    // 144/3.1
    val held = rememberHeldRejects { handover.rejectReviewChange(it) }
    var editing by remember { mutableStateOf<QueueView.ReviewEntry?>(null) }
    editing?.let { e -> ReviewEditDialog(e, { text, at -> handover.editReviewChange(e.id, text, at) }) { editing = null } }
    val subtitle = when {
        view.reviewCount > 0 && view.count > 0 -> "${view.reviewCount} to review · ${view.count} queued"
        view.reviewCount > 0 -> "${view.reviewCount} to review"
        !view.any -> "Nothing waiting"
        view.attentionLevel == QueueView.AttentionLevel.URGENT -> "${view.count} queued · needs attention"
        else -> "${view.count} queued"
    }

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LivingHeader("Send to Gemini", subtitle) {
            LivingButton("Back") { host.back() }
        }

        val fix = rememberSkillFix(vm) { vm.open("gemini-skill", null) }
        if (view.skillWarning == null && fix.line != null) LivingCard { Text(fix.line, style = LivingType.body, color = look.go) }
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
                            issue.line,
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
                    Text(warning, style = LivingType.small, color = look.warn, modifier = Modifier.padding(top = 6.dp))
                    if (fix.label == "Update Gemini") Text("You copy the new instructions into Gemini. About 2 minutes. Then this says Done.", style = LivingType.small, color = look.muted)
                    fix.line?.let { Text(it, style = LivingType.small, color = look.text) }
                    LivingButtons {
                        fix.label?.let { label -> LivingButton(label, primary = true) { fix.run() } }
                        if (fix.canRedo) LivingButton("Update Gemini again") { vm.open("gemini-skill", null) }
                    }
                }
                view.splitNotice?.let { notice ->
                    Text(
                        notice,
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

        // T75 one question at a time; "Not sure" changes nothing and moves it to the back
        var skipped by remember { mutableStateOf(0) }
        var asked by remember { mutableStateOf<String?>(null) }
        if (view.questions.isNotEmpty()) {
            val at = skipped % view.questions.size
            val q = view.questions[at]
            LivingCard {
                Text("Question ${at + 1} of ${view.questions.size}", style = LivingType.small, color = look.muted)
                Text(q.title, style = LivingType.body, color = look.text, modifier = Modifier.padding(top = 6.dp))
                q.detail?.let { Text(it, style = LivingType.small, color = look.muted) }
                asked?.let { Text(it, style = LivingType.small, color = look.muted) }
                // T108, ADR-031: answered right here; the answer goes to Gemini with the next hand-over
                var answer by androidx.compose.runtime.saveable.rememberSaveable(q.id) { mutableStateOf("") }
                val qContext = androidx.compose.ui.platform.LocalContext.current
                LivingField(answer, { answer = it }, "Say it in a few words")
                LivingButtons {
                    if (answer.isNotBlank()) LivingButton("Keep my answer", primary = true) {
                        val trimmedAns = answer.trim()
                        if (com.kbhatiya999.jarvis.HeavyMomentStore.triggerIfHeavy(
                                context = qContext,
                                rawWords = trimmedAns,
                                onContinue = { continued ->
                                    val outcome = host.actions.capture("Answer to \"${q.title}\": ${continued.trim()}", bypassHeavy = true)
                                    host.note(outcome)
                                    if (outcome != Outcome.NOT_SAVED) { asked = "Kept. It goes to Gemini with the next hand-over."; answer = ""; skipped++ }
                                },
                            )
                        ) {
                            return@LivingButton
                        }
                        val outcome = host.actions.capture("Answer to \"${q.title}\": $trimmedAns")
                        host.note(outcome)
                        if (outcome != Outcome.NOT_SAVED) { asked = "Kept. It goes to Gemini with the next hand-over."; answer = ""; skipped++ }
                    }
                    LivingButton("Answer in Gemini") { asked = handover.answerInGemini() }
                    q.takeBackId?.let { id ->
                        LivingButton("Forget this one, change nothing") {
                            scope.launch {
                                handover.withdrawChange(id)
                                host.note(Outcome.APPLIED)
                            }
                        }
                    }
                    LivingButton("Not sure") { skipped++; asked = null }
                }
            }
        }

        if (view.reviewTalks.isNotEmpty()) {
            LivingCard {
                Text(
                    "For your review (${view.reviewCount})",
                    style = LivingType.small,
                    color = look.go,
                )
                reviewError?.let { err ->
                    Text(err, style = LivingType.small, color = look.warn, modifier = Modifier.padding(top = 6.dp))
                }
                view.reviewTalks.forEach { talk ->
                    Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val goes = talk.entries.filter { it.id in held.ids }.flatMapTo(HashSet()) { it.dependentIds }
                        talk.entries.forEach { entry ->
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(entry.text, style = LivingType.body, color = look.text, modifier = Modifier.weight(1f))
                                    if (entry.age.isNotEmpty()) Text(entry.age, style = LivingType.small, color = look.muted)
                                }
                                val diff = when {
                                    entry.oldValue != null && entry.newValue != null -> "${entry.oldValue} → ${entry.newValue}"
                                    entry.newValue != null -> "New: ${entry.newValue}"
                                    else -> entry.oldValue
                                }
                                if (diff != null) Text(diff, style = LivingType.small, color = look.text.copy(alpha = 0.85f))
                                entry.quote?.let { q -> Text("“$q”", style = LivingType.small, color = look.muted) }
                                if (entry.dependentLabels.isNotEmpty()) {
                                    Text("Also rejects: ${entry.dependentLabels.joinToString("; ")}", style = LivingType.small, color = look.muted)
                                }
                                if (entry.id in held.ids) LivingButtons {
                                    Text("Rejected", style = LivingType.small, color = look.warn)
                                    LivingButton("Undo") { held.ids = held.ids - entry.id; handover.holdReviewReject(entry.id, false) }
                                } else if (entry.id in goes) {
                                    Text("Goes with the rejected one", style = LivingType.small, color = look.warn)
                                } else LivingButtons {
                                    LivingButton("Yes", primary = true, tone = LivingTone.GO) {
                                        scope.launch {
                                            val err = handover.approveReviewChange(entry.id)
                                            reviewError = err
                                            if (err == null) host.note(Outcome.APPLIED)
                                        }
                                    }
                                    if (entry.editText != null || entry.editAtMs != null) LivingButton("Change") {
                                        reviewError = null
                                        editing = entry
                                    }
                                    LivingButton("No", tone = LivingTone.DESTRUCTIVE) {
                                        reviewError = null
                                        held.ids = held.ids + entry.id
                                        handover.holdReviewReject(entry.id, true)
                                    }
                                }
                            }
                        }
                        if (talk.canGiveToGemini) {
                            LivingButtons {
                                LivingButton("Give to Gemini", tone = LivingTone.MOVE) {
                                    scope.launch {
                                        reviewError = null
                                        if (handover.giveReviewTalkToGemini(talk.captureId)) host.note(Outcome.APPLIED)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // T81 what is sent, to whom and why, then one button; checking is offered, never required
        var showItems by remember { mutableStateOf(false) }
        var more by remember { mutableStateOf(false) }
        var sent by remember { mutableStateOf<String?>(null) }
        var sending by remember { mutableStateOf(false) }
        if (view.any) {
            LivingCard {
                Text("${view.count} thing${if (view.count == 1) "" else "s"} to send", style = LivingType.body, color = look.text)
                Text("Sent to Gemini, so it can file them in your memory.", style = LivingType.small, color = look.muted)
                if (view.reviewCount > 0) Text("Changes you have not checked are not applied. They wait.", style = LivingType.small, color = look.muted)
                vm.jarvis.app.choices.live().geminiCardNotes().forEach { Text(it, style = LivingType.small, color = look.muted) }
                sent?.let { Text(it, style = LivingType.small, color = look.text) }
                LivingButtons {
                    LivingButton(if (sending) "Opening..." else "Send to Gemini", primary = view.skillWarning == null && view.questions.isEmpty() && view.reviewTalks.isEmpty()) {
                        if (!sending) {
                            sending = true
                            scope.launch {
                                sent = try {
                                    handover.handOffBacklog(GeminiTarget.DEFAULT)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    "Could not send: ${e.message ?: "something went wrong"}."
                                }
                                sending = false
                            }
                        }
                    }
                    LivingButton(if (showItems) "Hide" else "Show") { showItems = !showItems }
                }
            }
        }
        if (showItems || !view.any) LivingCard {
            if (!view.any) {
                Text("Nothing is waiting in the queue.", style = LivingType.body, color = look.muted)
            } else {
                Text(
                    "${view.count} item${if (view.count == 1) "" else "s"} waiting",
                    style = LivingType.small,
                    color = look.muted,
                )
                view.entries.forEach { entry ->
                    Row(
                        Modifier.fillMaxWidth().padding(top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "${entry.kind.label}: ${entry.text}",
                                style = LivingType.body,
                                color = look.text,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (entry.age.isNotEmpty()) {
                                Text(entry.age, style = LivingType.small, color = look.muted)
                            }
                            if (entry.dependentLabels.isNotEmpty()) {
                                Text("Also removes: ${entry.dependentLabels.joinToString("; ")}", style = LivingType.small, color = look.muted)
                            }
                        }
                        when (entry.action) {
                            QueueView.Action.DROP -> LivingButton("Drop") {
                                handover.dropWaiting(entry.id)
                                host.note(Outcome.APPLIED)
                            }
                            QueueView.Action.UNDO -> LivingButton("Undo") {
                                handover.undoChange(entry.id)
                                host.note(Outcome.APPLIED)
                            }
                            QueueView.Action.WITHDRAW -> LivingButton("Withdraw") {
                                scope.launch {
                                    handover.withdrawChange(entry.id)
                                    host.note(Outcome.APPLIED)
                                }
                            }
                            QueueView.Action.NONE -> Unit
                        }
                    }
                }
            }
        }

        LivingButtons { LivingButton(if (more) "Hide more" else "More") { more = !more } }
        SyncCards(vm, more)
    }
}

/** 84/9.6 Everything the classic Sync tab did: hand over, queue requests, failed writes, skill status, reconnect and the connection test. */
@Composable
private fun SyncCards(vm: JarvisViewModel, more: Boolean) {
    val look = LocalLook.current
    val context = LocalContext.current
    val handover = vm.jarvis.app.handover
    val settings = vm.jarvis.app.choices.live()
    val clock = vm.jarvis.agent.clock
    val (skill, handshake) = skillDisplay(vm)
    val ws = handover.workingSet.observe()?.takeIf { handover.currentWorkingSet() != null }
    val failed = handover.queue.failed.observe()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var reading by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    var helperOn by remember { mutableStateOf(GeminiAccountWatcher.isEnabled(context)) }
    val handoverSession = remember(handover) { handover.createHandoverSession() }
    var sessionRef by remember { mutableStateOf<HandoverSessionRef?>(null) }
    var sessionLines by remember { mutableStateOf<List<Pair<Boolean, String>>>(emptyList()) }
    var sessionBusy by remember { mutableStateOf(false) }
    var sessionError by remember { mutableStateOf<String?>(null) }
    var sessionNotice by remember { mutableStateOf<String?>(null) }
    var filterNote by remember { mutableStateOf<String?>(null) }
    var replyDraft by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var noSpeech by remember { mutableStateOf(false) }
    var turnCounter by remember { mutableStateOf(0) }
    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { spoken ->
                replyDraft = if (replyDraft.isBlank()) spoken else "${replyDraft.trimEnd()} $spoken"
            }
        }
    }
    LifecycleResumeEffect(Unit) {
        helperOn = GeminiAccountWatcher.isEnabled(context)
        onPauseOrDispose {}
    }
    @Composable fun small(text: String, warn: Boolean = false) = Text(text, style = LivingType.small, color = if (warn) look.warn else look.muted)
    @Composable fun kicker(text: String) = Text(text, style = LivingType.small, color = look.muted)

    if (settings.memoryState == MemoryState.NO_LOGIN || settings.memoryState == MemoryState.NOT_SET_UP) LivingCard {
        kicker("Memory connection")
        small(if (settings.memoryState == MemoryState.NO_LOGIN) "Not signed in to Neo4j Aura. Changes stay on this phone." else "The database is not set up yet.", true)
        LivingButtons { LivingButton(if (settings.memoryState == MemoryState.NO_LOGIN) "Sign in to memory" else "Check memory") { vm.open("memory", null) } }
    }
    if (more && skill.needsPaste) LivingCard {
        kicker("Gemini skill")
        small(SkillUpdate.line(skill.status, handshake), true)
        SkillUpdate.steps(firstTime = !settings.skillAdded || skill.status == SkillUpdate.Status.NOT_INSTALLED).forEach { small(it) }
        LivingButtons { LivingButton("Update skill") { vm.open("gemini-skill", null) } }
    }
    if (more) LivingCard {
        kicker("Temporary chat and requests")
        val raw = (ws?.unsortedRaw ?: 0) + (ws?.unsortedInbox ?: 0)
        LivingButtons {
            @Composable fun queue(what: String, queued: Boolean, add: () -> Unit) = LivingButton(if (queued) "Queued: $what" else "Queue: $what") { if (!queued) add() }
            if (raw > 0) queue("file $raw unsorted", handover.isQueued(Memory.SORT_REQUEST)) { note = handover.sortInGemini(open = false) }
            if ((ws?.unsortedJournal ?: 0) > 0) queue("sort the journal", handover.isQueued(Memory.JOURNAL_SORT_REQUEST)) { note = handover.sortJournalInGemini(open = false) }
            queue("refresh the basics", handover.isQueued(Basics.REQUEST)) { note = handover.refreshBasicsFromGemini(open = false) }
        }
        val startSession = {
            if (!sessionBusy) {
                if (settings.paymentMode) {
                    sessionError = GeminiHandoverSession.PAYMENT_MODE_BLOCK
                } else {
                    sessionBusy = true
                    sessionError = null
                    sessionNotice = null
                    scope.launch {
                        try {
                            sessionRef?.let { handoverSession.delete(it) }
                            val topic = handover.buildHandoverSessionTopic()
                            val ref = handoverSession.open(topic)
                            if (ref.state == HandoverState.FAILED) {
                                sessionError = ref.failureReason ?: "Could not open session."
                            } else {
                                sessionRef = ref
                                val firstText = topic.context.ifBlank { topic.title }
                                val filteredPreview = GeminiHandoverSession.filterForHandover(firstText).text
                                sessionLines = listOf(true to filteredPreview)
                                val turn = handoverSession.send(
                                    ref,
                                    HandoverTurn(
                                        id = "t-${++turnCounter}",
                                        text = firstText,
                                        createdAtMs = clock.now(),
                                    ),
                                )
                                filterNote = handoverSession.filterSummary(ref.id)
                                if (turn.state == HandoverState.FAILED) {
                                    sessionError = turn.failureReason ?: "Could not get a reply."
                                } else {
                                    val latest = handoverSession.replies(ref).lastOrNull()
                                    if (latest != null) sessionLines = sessionLines + (false to latest.text)
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            sessionError = e.message ?: "Could not start session."
                        }
                        sessionBusy = false
                    }
                }
            }
        }
        fun dispatchReply(text: String, bypassHeavy: Boolean) {
            val ref = sessionRef ?: return
            if (settings.paymentMode) {
                sessionError = GeminiHandoverSession.PAYMENT_MODE_BLOCK
            } else {
                sessionBusy = true
                sessionError = null
                replyDraft = ""
                scope.launch {
                    try {
                        val preview = GeminiHandoverSession.filterForHandover(text).text
                        sessionLines = sessionLines + (true to preview.ifBlank { "[filtered]" })
                        val turn = handoverSession.send(
                            ref,
                            HandoverTurn(
                                id = "t-${++turnCounter}",
                                text = text,
                                createdAtMs = clock.now(),
                                bypassHeavy = bypassHeavy,
                            ),
                        )
                        filterNote = handoverSession.filterSummary(ref.id)
                        if (turn.state == HandoverState.FAILED) {
                            sessionError = turn.failureReason ?: "Could not send reply."
                        } else {
                            val latest = handoverSession.replies(ref).lastOrNull()
                            if (latest != null) sessionLines = sessionLines + (false to latest.text)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        sessionError = e.message ?: "Could not send reply."
                    }
                    sessionBusy = false
                }
            }
        }
        val sendReply = {
            val ref = sessionRef
            val text = replyDraft.trim()
            if (ref != null && text.isNotEmpty() && !sessionBusy) {
                if (com.kbhatiya999.jarvis.HeavyMomentStore.triggerIfHeavy(
                        context = context,
                        rawWords = text,
                        onContinue = { continued -> dispatchReply(continued, bypassHeavy = true) },
                    )
                ) {
                    // Words stay in replyDraft; screen opens.
                } else {
                    dispatchReply(text, bypassHeavy = false)
                }
            }
        }
        val settleAndDelete = {
            val ref = sessionRef
            if (ref != null && !sessionBusy) {
                sessionBusy = true
                scope.launch {
                    val settled = handoverSession.settle(ref)
                    handoverSession.delete(settled)
                    sessionRef = null
                    sessionLines = emptyList()
                    filterNote = null
                    replyDraft = ""
                    sessionError = null
                    sessionNotice = "Settled and deleted locally."
                    sessionBusy = false
                }
            }
        }
        small("Temporary conversation (deleted locally when settled). It cannot change memory — read-only search and capture-to-inbox only.")
        if (settings.paymentMode) small(GeminiHandoverSession.PAYMENT_MODE_BLOCK, true)
        LivingButtons {
            LivingButton(if (sessionBusy && sessionRef == null) "Starting..." else if (sessionRef != null) "Restart session" else "Start session") { startSession() }
            LivingButton("What this does") { help = !help }
        }
        if (sessionRef != null) {
            sessionLines.forEach { (fromUser, text) ->
                Text(
                    if (fromUser) "You: $text" else "Gemini: $text",
                    style = LivingType.small,
                    color = if (fromUser) look.text else look.accent,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            filterNote?.let { small("Filtered before sending: $it.", true) }
            LivingField(replyDraft, { replyDraft = it }, "Reply in this temporary chat")
            LivingButtons {
                LivingButton(if (sessionBusy) "Sending..." else "Send", primary = true) { sendReply() }
                LivingButton("Speak", tone = LivingTone.NEUTRAL) {
                    val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Reply to Gemini")
                    noSpeech = runCatching { speechLauncher.launch(ask) }.isFailure
                }
                LivingButton("Settled") { settleAndDelete() }
            }
            if (noSpeech) small("This phone has no speech input. Type your reply instead.", true)
        }
        sessionError?.let { small(it, true) }
        sessionNotice?.let { small(it) }
        if (help) HandOverHelp.LINES.forEach { small(it) }
        note?.let { small(it) }
    }
    if (failed > 0) LivingCard {
        kicker("Failed local writes")
        val kinds = handover.queue.setAside().map { it.kind }.distinct().joinToString(", ")
        small("$failed write${if (failed == 1) "" else "s"} failed after 8 attempts and were set aside" + (if (kinds.isNotEmpty()) " ($kinds)." else "."), true)
        LivingButtons {
            LivingButton("Retry", primary = true) { scope.launch { val n = handover.retryFailedWrites(); note = if (n > 0) "Retried $n." else null } }
            LivingButton("Dismiss") { scope.launch { val n = handover.dismissFailedWrites(); note = if (n > 0) "Dismissed $n." else null } }
        }
    }
    if (more) LivingCard {
        kicker("Horizon snapshot")
        val now = System.currentTimeMillis()
        small(Basics.line(ws?.basicsAtMs, ws?.basicsBy, now, clock::describe), Basics.state(ws?.basicsAtMs, now) != Basics.State.FRESH)
        handover.loopHealth().problems.filterNot { it.startsWith("The Gemini skill is not installed") || it.startsWith("The Gemini skill is outdated") }.forEach { small(it, true) }
    }
    if (more) LivingCard {
        kicker("Reconnect")
        small("Types ${SkillUpdate.RECONNECT_REQUEST} into Gemini on the web as ${settings.webEmail() ?: "your Google account"} and sends it. Needs \"Jarvis\" on in Accessibility; stay on that page.")
        LivingButtons {
            LivingButton("Reconnect Jarvis memory", primary = true) { note = handover.reconnectJarvisMemory() }
            LivingButton(if (helperOn) "Manage accessibility" else "Turn on accessibility") { openAccessibilitySettings(context) }
            if (helperOn) LivingButton("Turn off accessibility") { GeminiAccountWatcher.disable(context); helperOn = false; note = "Jarvis accessibility turned off." }
            LivingButton(if (reading) "Reading..." else "Read memory again") {
                if (!reading) {
                    reading = true
                    scope.launch {
                        val ok = try { handover.refreshWorkingSet() != null } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
                        reading = false
                        note = if (ok) "Memory read again." else "Could not read memory now."
                    }
                }
            }
        }
    }
    if (more) LivingCard {
        kicker("Test connection")
        LivingButtons {
            LivingButton(if (settings.geminiTestToken != null) "Send the test again" else "Send a test") {
                note = if (handover.startGeminiTest()) "The test message is copied; open Task mode in Gemini, type @jar and pick jarvis, paste and send." else "This device cannot open Gemini."
            }
            if (settings.geminiTestToken != null) LivingButton("Check the test") {
                handover.checkGeminiTestAsync { ok, error ->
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
