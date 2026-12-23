package com.kbhatiya999.jarvis

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.QueueView
import com.kbhatiya999.jarvis.core.presenter.UiShellContract
import com.kbhatiya999.jarvis.living.LocalLook
import kotlinx.coroutines.launch

/** Watches what the queue view reads, so the pill and the sheet redraw when the queue changes. */
@Composable
internal fun observeQueue(vm: JarvisViewModel): QueueView.View {
    val queue = vm.jarvis.app.queue
    vm.jarvis.app.choices.live()
    queue.changes.observe()
    queue.workingSet.observe()
    queue.queue.failed.observe()
    return queue.queueView()
}

/**
 * 76/4.4 The queue sheet: what is waiting, with Drop or Undo on an entry, the sign-in, skill, split and failed-write warnings, and one way on: Process, which opens Gemini and Memory where the hand-over
 * lives (`HandOffOnlyInGeminiTabGuardTest`). It opens only from the pill and never talks to Gemini itself.
 */
@Composable
fun QueueSheet(vm: JarvisViewModel, onClose: () -> Unit) {
    val look = LocalLook.current
    val queue = vm.jarvis.app.queue
    val view = observeQueue(vm)
    val scope = rememberCoroutineScope()
    var reviewError by remember { mutableStateOf<String?>(null) }
    val actionLabel = vm.jarvis.app.choices.activePersonaPlugin().uiCopy?.queueActionLabel ?: "Process"
    Column(Modifier.fillMaxWidth().well(0.dp)) {
        com.kbhatiya999.jarvis.living.LayerTag(com.kbhatiya999.jarvis.living.Layer.IN_TRAY, Modifier.padding(start = 16.dp, top = 12.dp))
        HorizontalDivider(color = look.line, thickness = 0.7.dp)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (view.hasAny) view.title() else "Nothing queued", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = look.text, modifier = Modifier.weight(1f))
            AppButton("Close", ButtonKind.Text, compact = true) { onClose() }
        }
        // 78/1.3 a step that was ready and needs doing again: one tap opens the screen that fixes it
        view.authIssues.forEach { issue ->
            Text(
                issue.line, fontSize = 12.sp, color = look.red,
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Fix it") { issue.route?.let { onClose(); vm.open(it, vm.screen) } }.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        view.skillWarning?.let {
            Text(
                it, fontSize = 12.sp, color = look.amber,
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open Skill setup") { onClose(); vm.open("gemini-skill", vm.screen) }.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        view.splitNotice?.let { Text(it, fontSize = 12.sp, color = look.amber, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
        if (view.failedWrites > 0) Text("${view.failedWrites} failed local write${if (view.failedWrites == 1) "" else "s"} — open Gemini and Memory to retry or dismiss", fontSize = 12.sp, color = look.amber, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        // 144/3.1
        val held = rememberHeldRejects { queue.rejectReviewChange(it) }
        var editing by remember { mutableStateOf<QueueView.ReviewEntry?>(null) }
        editing?.let { e -> ReviewEditDialog(e, { text, at -> queue.editReviewChange(e.id, text, at) }) { editing = null } }
        reviewError?.let {
            Text(it, fontSize = 13.sp, color = look.red, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        }
        val cap = (LocalConfiguration.current.screenHeightDp * 0.4f).dp
        Column(Modifier.heightIn(max = cap).verticalScroll(rememberScrollState())) {
            if (view.reviewTalks.isNotEmpty()) {
                Text(
                    "For your review (${view.reviewCount})",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = look.go,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                )
                view.reviewTalks.forEach { talk ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val goes = talk.entries.filter { it.id in held.ids }.flatMapTo(HashSet()) { it.dependentIds }
                        talk.entries.forEach { r ->
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(r.text, fontSize = 13.sp, color = look.text, modifier = Modifier.weight(1f))
                                    if (r.age.isNotEmpty()) Text(r.age, fontSize = 13.sp, color = look.muted)
                                }
                                val diff = when {
                                    r.oldValue != null && r.newValue != null -> "${r.oldValue} → ${r.newValue}"
                                    r.newValue != null -> "New: ${r.newValue}"
                                    else -> r.oldValue
                                }
                                if (diff != null) Text(diff, fontSize = 13.sp, color = look.text.copy(alpha = 0.85f))
                                r.quote?.let { Text("“$it”", fontSize = 13.sp, color = look.muted) }
                                if (r.dependentLabels.isNotEmpty()) {
                                    Text("Also rejects: ${r.dependentLabels.joinToString("; ")}", fontSize = 13.sp, color = look.muted)
                                }
                                if (r.id in held.ids) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Rejected", fontSize = 13.sp, color = look.red)
                                    AppButton("Undo reject", ButtonKind.Text, compact = true) { held.ids = held.ids - r.id; queue.holdReviewReject(r.id, false) }
                                } else if (r.id in goes) {
                                    Text("Goes with the rejected one", fontSize = 13.sp, color = look.red)
                                } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AppButton("Approve", ButtonKind.Done, compact = true) {
                                        scope.launch {
                                            reviewError = queue.approveReviewChange(r.id)
                                        }
                                    }
                                    if (r.editText != null || r.editAtMs != null) AppButton("Edit", ButtonKind.Text, compact = true) {
                                        reviewError = null
                                        editing = r
                                    }
                                    AppButton("Reject", ButtonKind.Danger, compact = true) {
                                        reviewError = null
                                        held.ids = held.ids + r.id
                                        queue.holdReviewReject(r.id, true)
                                    }
                                }
                            }
                        }
                        if (talk.canGiveToGemini) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AppButton("Give to Gemini", ButtonKind.Open, compact = true) {
                                    scope.launch {
                                        reviewError = null
                                        talk.entries.forEach { if (it.id in held.ids) queue.holdReviewReject(it.id, false) }
                                        held.ids = held.ids - talk.entries.map { it.id }.toSet()
                                        queue.giveReviewTalkToGemini(talk.captureId)
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = look.line, thickness = 0.7.dp)
                }
            }
            view.entries.forEach { e ->
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${e.kind.label}: ${e.text}", fontSize = 13.sp, color = look.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                        if (e.age.isNotEmpty()) Text(e.age, fontSize = 12.sp, color = look.muted)
                        when (e.action) {
                            QueueView.Action.DROP -> AppButton("Drop", ButtonKind.Text, compact = true) { queue.dropWaiting(e.id) }
                            QueueView.Action.UNDO -> AppButton("Undo", ButtonKind.Text, compact = true) { queue.undoChange(e.id) }
                            QueueView.Action.WITHDRAW -> AppButton("Withdraw", ButtonKind.Text, compact = true) { scope.launch { queue.withdrawChange(e.id) } }
                            QueueView.Action.NONE -> {}
                        }
                    }
                    if (e.dependentLabels.isNotEmpty()) {
                        Text("Also removes: ${e.dependentLabels.joinToString("; ")}", fontSize = 12.sp, color = look.muted, modifier = Modifier.padding(bottom = 6.dp))
                    }
                }
            }
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            AppButton(if (view.any) actionLabel else "Gemini and Memory", if (view.any) ButtonKind.Primary else ButtonKind.Open, compact = true) { onClose(); vm.open("gemini", vm.screen) }
        }
        HorizontalDivider(color = look.line, thickness = 0.7.dp)
    }
}
