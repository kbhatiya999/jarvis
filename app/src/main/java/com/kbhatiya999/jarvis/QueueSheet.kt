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

/** Watches what the queue view reads, so the pill and the sheet redraw when the queue changes. */
@Composable
internal fun observeQueue(vm: JarvisViewModel): QueueView.View {
    val memory = vm.jarvis.memory
    memory.settings.live()
    memory.changes.entries.observe()
    memory.workingSet.observe()
    memory.queue.failed.observe()
    return memory.queueView()
}

/**
 * 76/4.1 The "N queued" pill in the top bar of the shell: hidden when nothing needs a look; neutral for 1 to 4, gold for 5 to 9, red for an overdue item, a failed sync, a sign-in to redo or
 * 10 or more (Rule 26, `UiShellContract.pill`). A tap opens the [QueueSheet]; when it is red, Process is one tap away. The pill never opens the sheet by itself and never hands anything over.
 */
@Composable
fun QueuePill(vm: JarvisViewModel, onOpen: () -> Unit) {
    val view = observeQueue(vm)
    val pill = UiShellContract.pill(view)
    if (!pill.visible) return
    val urgent = pill.level == QueueView.AttentionLevel.URGENT
    val colour = when (pill.level) {
        QueueView.AttentionLevel.URGENT -> Ui.Bad
        QueueView.AttentionLevel.WARM -> Ui.Warn
        QueueView.AttentionLevel.CALM, QueueView.AttentionLevel.HIDDEN -> Ui.Text
    }
    Row(
        Modifier.fillMaxWidth().well(0.dp).statusBarsPadding().padding(horizontal = 12.dp, vertical = 2.dp), // the row is the top of the screen: it starts below the status icons
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (pill.processOneTap) {
            val settings = vm.jarvis.memory.settings
            val actionLabel = settings.activePersonaPlugin().uiCopy?.queueActionLabel?.takeUnless { settings.stealthMode } ?: "Process"
            AppButton(actionLabel, ButtonKind.Danger, compact = true) { vm.open("gemini", vm.screen) }
        }
        Text(
            pill.label + if (view.failedWrites > 0) " · ${view.failedWrites} failed" else "",
            color = colour,
            fontSize = 13.sp,
            fontWeight = if (urgent) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier
                .clickable(role = Role.Button, onClickLabel = "Show the queue", onClick = onOpen)
                .heightIn(min = 40.dp)
                .padding(horizontal = 8.dp, vertical = 10.dp),
        )
    }
}

/**
 * 76/4.4 The queue sheet: what is waiting, with Drop or Undo on an entry, the sign-in, skill, split and failed-write warnings, and one way on: Process, which opens Gemini and Memory where the hand-over
 * lives (`HandOffOnlyInGeminiTabGuardTest`). It opens only from the pill and never talks to Gemini itself.
 */
@Composable
fun QueueSheet(vm: JarvisViewModel, onClose: () -> Unit) {
    val memory = vm.jarvis.memory
    val view = observeQueue(vm)
    val stealth = memory.settings.stealthMode // 76/8.1
    val scrub = memory.stealthScrub()
    val actionLabel = memory.settings.activePersonaPlugin().uiCopy?.queueActionLabel?.takeUnless { stealth } ?: "Process"
    Column(Modifier.fillMaxWidth().well(0.dp)) {
        HorizontalDivider(color = Ui.Line)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (view.any) view.title() else "Nothing queued", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
            AppButton("Close", ButtonKind.Text, compact = true) { onClose() }
        }
        // 78/1.3 a step that was ready and needs doing again: one tap opens the screen that fixes it
        view.authIssues.forEach { issue ->
            Text(
                scrub(issue.line), fontSize = 12.sp, color = Ui.Bad,
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Fix it") { issue.route?.let { onClose(); vm.open(it, vm.screen) } }.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        view.skillWarning?.let {
            Text(
                it, fontSize = 12.sp, color = Ui.Warn,
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open Skill setup") { onClose(); vm.open("gemini-skill", vm.screen) }.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        view.splitNotice?.let { Text(scrub(it), fontSize = 12.sp, color = Ui.Warn, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
        if (view.failedWrites > 0) Text("${view.failedWrites} failed local write${if (view.failedWrites == 1) "" else "s"} — open Gemini and Memory to retry or dismiss", fontSize = 12.sp, color = Ui.Warn, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        val cap = (LocalConfiguration.current.screenHeightDp * 0.4f).dp
        Column(Modifier.heightIn(max = cap).verticalScroll(rememberScrollState())) {
            view.entries.forEach { e ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${e.kind.label}: ${memory.maskedTitle(e.text)}", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                    if (e.age.isNotEmpty()) Text(e.age, fontSize = 12.sp, color = Ui.Muted)
                    when (e.action) {
                        QueueView.Action.DROP -> AppButton("Drop", ButtonKind.Text, compact = true) { memory.dropWaiting(e.id) }
                        QueueView.Action.UNDO -> AppButton("Undo", ButtonKind.Text, compact = true) { memory.undoChange(e.id) }
                        QueueView.Action.NONE -> {}
                    }
                }
            }
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            AppButton(if (view.any) actionLabel else "Gemini and Memory", if (view.any) ButtonKind.Primary else ButtonKind.Open, compact = true) { onClose(); vm.open("gemini", vm.screen) }
        }
        HorizontalDivider(color = Ui.Line)
    }
}
