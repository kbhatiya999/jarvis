package com.kbhatiya999.jarvis

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.kbhatiya999.jarvis.core.memory.QueueView

/**
 * 40/3.1 The queue strip: one slim row just above the bottom bar on every top-level screen but the Gemini tab (which lists the same things), shown while something is queued for Gemini.
 * Collapsed: "Queued for Gemini: N" and a triangle. Tapped, it grows upward (it sits in the column above the bar, so it pushes the screen up and never covers it) into a scrolling list, at most
 * 40% of the screen high: one line per entry (its kind and words), with Drop on a tray request and Undo on a phone change that has not gone out (the same Undo as Today). The one button opens the
 * Gemini tab. **The strip never hands anything over:** Hand over is the Gemini tab's button (36/1.1). The model is [QueueView], the same sources as the Waiting card.
 */
@Composable
fun QueueStrip(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    memory.settings.live()
    memory.changes.entries.observe()
    memory.workingSet.observe()
    memory.queue.failed.observe()
    val view = memory.queueView()
    var open by rememberSaveable { mutableStateOf(false) }
    if (!view.any && view.failedWrites == 0 && view.splitNotice == null) return
    val summary = view.title() + if (view.failedWrites > 0) " · ${view.failedWrites} failed" else ""
    Column(Modifier.well(0.dp)) {
        HorizontalDivider(color = Ui.Line)
        if (open) {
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
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { AppButton("Open Gemini sync", ButtonKind.Open, compact = true) { vm.open("gemini", vm.screen) } }
            HorizontalDivider(color = Ui.Line)
        }
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Hide the queue" else "Show the queue", role = Role.Button) { open = !open }.heightIn(min = 40.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(summary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(if (open) "▾" else "▴", color = Ui.Muted, fontSize = 16.sp)
        }
    }
}
