package com.kbhatiya999.jarvis.living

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
                    Text(
                        "${view.failedWrites} failed local write${if (view.failedWrites == 1) "" else "s"} — check Sync to retry or dismiss.",
                        style = LivingType.small,
                        color = look.warn,
                        modifier = Modifier.padding(top = 6.dp),
                    )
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

        LivingCard(highlight = view.any) {
            Text(
                if (view.any) "Open the Sync tab to hand the queue over." else "Open the Sync tab to check your connection or run a test.",
                style = LivingType.body,
                color = look.muted,
            )
            LivingButtons {
                LivingButton("Open the Gemini tab", primary = true) { vm.go("gemini") }
            }
        }
    }
}
