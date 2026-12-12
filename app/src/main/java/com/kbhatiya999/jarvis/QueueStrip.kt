package com.kbhatiya999.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.GeminiTarget
import com.kbhatiya999.jarvis.core.memory.QueueView
import kotlinx.coroutines.launch

/**
 * 40/3.1 + 46/1.2 The queue strip above the bottom bar on every top-level screen except Sync: hidden at 0 (unless failed writes or split notice remain).
 * Expanded, shows any auth/skill/split/failed warnings, every queued item with Drop/Undo, and explicit user-tap handover buttons:
 * Open App, Open Web, Copy (clipboard only), and Open Gemini sync.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QueueStrip(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    memory.settings.live()
    memory.changes.entries.observe()
    memory.workingSet.observe()
    memory.queue.failed.observe()
    val view = memory.queueView()
    var open by rememberSaveable { mutableStateOf(false) }
    var handing by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    if (!view.any && view.failedWrites == 0 && view.splitNotice == null && view.authIssues.isEmpty()) return
    val summary = (if (!view.any && view.authIssues.isNotEmpty()) "Sign-in needed: ${view.authIssues.size}" else view.title()) + if (view.failedWrites > 0) " · ${view.failedWrites} failed" else ""
    val escalationSubtitle = QueueView.subtitle(view)
    val stripModifier = when (view.attentionLevel) {
        QueueView.AttentionLevel.URGENT -> Modifier.fillMaxWidth().background(Ui.BadBg)
        QueueView.AttentionLevel.WARM -> Modifier.fillMaxWidth().background(Ui.WarnBg)
        QueueView.AttentionLevel.CALM, QueueView.AttentionLevel.HIDDEN -> Modifier.well(0.dp)
    }
    val headerVertPad = when (view.attentionLevel) {
        QueueView.AttentionLevel.URGENT -> 6.dp
        QueueView.AttentionLevel.WARM -> 4.dp
        QueueView.AttentionLevel.CALM, QueueView.AttentionLevel.HIDDEN -> 0.dp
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
    Row(stripModifier.then(Modifier.height(IntrinsicSize.Min))) {
        if (view.attentionLevel == QueueView.AttentionLevel.URGENT) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(Ui.Bad))
        }
        Column(Modifier.weight(1f)) {
            HorizontalDivider(color = Ui.Line)
            if (open) {
                // 78/1.3 a step that was ready and needs doing again: one tap opens the screen that fixes it
                view.authIssues.forEach { issue ->
                    Text(
                        issue.line,
                        fontSize = 12.sp,
                        color = Ui.Bad,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button, onClickLabel = "Fix it") { issue.route?.let { vm.open(it, vm.screen) } }
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
                view.skillWarning?.let {
                    Text(
                        it,
                        fontSize = 12.sp,
                        color = Ui.Warn,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button, onClickLabel = "Open Skill setup") { vm.open("gemini-skill", vm.screen) }
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
                view.splitNotice?.let { Text(it, fontSize = 12.sp, color = Ui.Warn, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
                if (view.failedWrites > 0) Text("${view.failedWrites} failed local write${if (view.failedWrites == 1) "" else "s"} — open Sync to retry or dismiss", fontSize = 12.sp, color = Ui.Warn, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                val cap = (LocalConfiguration.current.screenHeightDp * 0.4f).dp
                Column(Modifier.heightIn(max = cap).verticalScroll(rememberScrollState())) {
                    view.entries.forEach { e ->
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${e.kind.label}: ${e.text}", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                            when (e.action) {
                                QueueView.Action.DROP -> AppButton("Drop", ButtonKind.Text, compact = true) { memory.dropWaiting(e.id) }
                                QueueView.Action.UNDO -> AppButton("Undo", ButtonKind.Text, compact = true) { memory.undoChange(e.id) }
                                QueueView.Action.NONE -> {}
                            }
                        }
                    }
                }
                FlowRow(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AppButton(if (handing) "Opening..." else "Open App", ButtonKind.Open, compact = true, enabled = !handing) { launch(GeminiTarget.APP, false) }
                    AppButton(if (handing) "Opening..." else "Open Web", ButtonKind.Primary, compact = true, enabled = !handing) { launch(GeminiTarget.WEB, false) }
                    AppButton("Copy manually", ButtonKind.Secondary, compact = true, enabled = !handing) { launch(GeminiTarget.DEFAULT, true) }
                    AppButton("Open Gemini sync", ButtonKind.Open, compact = true) { vm.open("gemini", vm.screen) }
                    if (view.canClearSynced) {
                        AppButton("Clear synced", ButtonKind.Text, compact = true) { memory.clearSyncedQueue() }
                    }
                }
                note?.let { Text(it, fontSize = 12.sp, color = Ui.Muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
                HorizontalDivider(color = Ui.Line)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = if (open) "Hide the queue" else "Show the queue", role = Role.Button) { open = !open }
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 16.dp, vertical = headerVertPad),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        summary,
                        fontSize = if (view.attentionLevel == QueueView.AttentionLevel.URGENT) 14.sp else 13.sp,
                        fontWeight = if (view.attentionLevel == QueueView.AttentionLevel.URGENT) FontWeight.SemiBold else FontWeight.Medium,
                        color = when (view.attentionLevel) {
                            QueueView.AttentionLevel.URGENT -> Ui.Bad
                            QueueView.AttentionLevel.WARM -> Ui.Warn
                            QueueView.AttentionLevel.CALM, QueueView.AttentionLevel.HIDDEN -> Ui.Text
                        },
                    )
                    escalationSubtitle?.let { sub ->
                        Text(
                            sub,
                            fontSize = 11.sp,
                            color = if (view.attentionLevel == QueueView.AttentionLevel.URGENT) Ui.Bad else Ui.Warn,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (view.any) {
                    val actionLabel = memory.settings.activePersonaPlugin().uiCopy?.queueActionLabel ?: "Process"
                    AppButton(
                        if (handing) "Cueing..." else actionLabel,
                        if (view.attentionLevel == QueueView.AttentionLevel.URGENT) ButtonKind.Danger else ButtonKind.Primary,
                        compact = true,
                        enabled = !handing,
                    ) { launch(GeminiTarget.DEFAULT, false) }
                }
                Text(if (open) "▾" else "▴", color = Ui.Muted, fontSize = 16.sp)
            }
        }
    }
}
