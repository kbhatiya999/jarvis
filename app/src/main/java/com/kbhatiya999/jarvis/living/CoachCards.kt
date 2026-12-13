package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.core.ChatThread
import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.ThreadKind

/**
 * 84/3.1 Message folding, message cards, "you can say" hints, and chat thread list for [CoachPane].
 */
internal sealed interface CoachEntry {
    val key: Long
    data class Single(val m: Message) : CoachEntry { override val key get() = m.id }
    data class Reply(val m: Message, val details: List<Message>) : CoachEntry { override val key get() = m.id }
    data class Steps(val lines: List<Message>) : CoachEntry { override val key get() = lines.first().id }
}

private fun shownAlways(m: Message) = m.isDecision && Chats.isNotice(m.role, m.text)

internal fun foldCoachMessages(messages: List<Message>): List<CoachEntry> {
    val out = ArrayList<CoachEntry>()
    val before = ArrayList<Message>()
    var reply = -1
    fun flush() { if (before.isNotEmpty()) { out += CoachEntry.Steps(before.toList()); before.clear() } }
    for (m in messages) {
        when {
            m.fromUser -> { flush(); out += CoachEntry.Single(m); reply = -1 }
            m.role == Message.JARVIS -> { out += CoachEntry.Reply(m, before.toList()); before.clear(); reply = out.lastIndex }
            (m.isRoute || m.isDecision) && !shownAlways(m) -> {
                val r = out.getOrNull(reply) as? CoachEntry.Reply
                if (r != null) out[reply] = r.copy(details = r.details + m) else before += m
            }
            else -> { flush(); out += CoachEntry.Single(m); if (!m.isDecision) reply = -1 }
        }
    }
    flush()
    return out
}

@Composable
internal fun CoachEntryView(
    entry: CoachEntry,
    assistantName: String,
    stealth: Boolean,
    scrub: (String) -> String,
) {
    when (entry) {
        is CoachEntry.Single -> SelectionContainer { CoachMessageItem(entry.m, assistantName, scrub) }
        is CoachEntry.Reply -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SelectionContainer { CoachMessageItem(entry.m, assistantName, scrub) }
            if (entry.details.isNotEmpty()) CoachSteps(entry.details, hide = stealth)
        }
        is CoachEntry.Steps -> CoachSteps(entry.lines, openAtFirst = entry.lines.any { "✗" in it.text }, hide = stealth)
    }
}

@Composable
private fun CoachMessageItem(m: Message, assistantName: String, scrub: (String) -> String) {
    val look = LocalLook.current
    when {
        m.isHandOff -> Text(
            "Queued for the next hand-off.",
            style = LivingType.small,
            color = look.muted,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        m.isRoute -> Text(
            scrub(m.text),
            style = LivingType.small,
            color = if ("✗" in m.text) look.warn else look.muted,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        m.isDecision -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            LivingCard(Modifier.widthIn(max = 340.dp)) {
                Text(
                    "Jarvis decided · " + scrub(m.text),
                    style = LivingType.small,
                    color = look.muted,
                )
            }
        }
        m.isRelay -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            LivingCard(Modifier.widthIn(max = 340.dp)) {
                Text(scrub(m.text), style = LivingType.body, color = look.warn)
            }
        }
        m.fromUser -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            LivingCard(Modifier.fillMaxWidth(0.86f), highlight = true) {
                Text("You", style = LivingType.small, color = look.accent)
                Text(scrub(m.text), style = LivingType.body, color = look.text, modifier = Modifier.padding(top = 4.dp))
            }
        }
        else -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
            LivingCard(Modifier.fillMaxWidth(0.86f)) {
                Text(assistantName, style = LivingType.small, color = look.muted)
                Text(
                    formatCoachMarkdown(scrub(m.text)),
                    style = LivingType.body,
                    color = look.text,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun CoachSteps(lines: List<Message>, openAtFirst: Boolean = false, hide: Boolean = false) {
    val look = LocalLook.current
    var open by remember(lines.first().id) { mutableStateOf(openAtFirst) }
    val failed = lines.any { "✗" in it.text }
    val saved = lines.count { it.isDecision && it.text.startsWith("Saved") }
    val summary = buildString {
        append(if (open) "▾ " else "▸ ")
        append("${lines.size} step${if (lines.size == 1) "" else "s"}")
        if (saved > 0) append(" · saved $saved")
        if (failed) append(" · something failed")
    }
    Column(Modifier.padding(start = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            summary,
            style = LivingType.small,
            color = if (failed) look.warn else look.muted,
            modifier = Modifier.clickable { open = !open }.padding(vertical = 2.dp),
        )
        if (open && !hide) {
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    lines.forEach { m ->
                        Text(
                            (if (m.isDecision) "· " else "") + m.text,
                            style = LivingType.small,
                            color = if ("✗" in m.text) look.warn else look.muted,
                        )
                    }
                }
            }
        }
    }
}

private val COACH_SAY_HINTS = listOf(
    "What is on today?",
    "Remind me in 20 minutes",
    "Move it to next Friday",
    "Hold on, listen",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CoachYouCanSayCard(onPick: (String) -> Unit) {
    val look = LocalLook.current
    LivingCard {
        Text("You can say", style = LivingType.small, color = look.accent)
        Text(
            "Tell me what is on your mind, or capture a task.",
            style = LivingType.body,
            color = look.muted,
            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            COACH_SAY_HINTS.forEach { hint ->
                LivingButton(hint) { onPick(hint) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CoachPersonaPromptsCard(onSend: (String) -> Unit) {
    val look = LocalLook.current
    LivingCard {
        Text("Stage coach", style = LivingType.small, color = look.accent)
        FlowRow(
            modifier = Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LivingButton("Filter my tasks (MJ 5-Lens)") { onSend("Filter my tasks today using the 5 MJ lenses.") }
            LivingButton("Stage pep talk") { onSend("Give me a crisp stage pep talk for my top focus right now.") }
            LivingButton("Man in the Mirror check-in") { onSend("Run a quick Man in the Mirror accountability check-in.") }
        }
    }
}

@Composable
internal fun CoachPendingConfirmCard(
    statement: String,
    onAllow: () -> Unit,
    onDeny: () -> Unit,
) {
    val look = LocalLook.current
    LivingCard(highlight = true) {
        Text("Change a lot of memory?", style = LivingType.title, color = look.text)
        SelectionContainer {
            Text(
                "Jarvis wants to run this on your memory. It deletes or changes many things at once.\n\n$statement",
                style = LivingType.body,
                color = look.muted,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        LivingButtons {
            LivingButton("Allow", primary = true, onClick = onAllow)
            LivingButton("Don't", onClick = onDeny)
        }
    }
}

@Composable
internal fun CoachDeleteConfirmCard(
    title: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val look = LocalLook.current
    LivingCard(highlight = true) {
        Text("Delete this chat?", style = LivingType.title, color = look.text)
        Text(
            "\u201C${title.take(60)}\u201D and everything said in it is deleted from this phone. What memory already has is not touched. This can't be undone.",
            style = LivingType.body,
            color = look.muted,
            modifier = Modifier.padding(top = 6.dp),
        )
        LivingButtons {
            LivingButton("Delete", primary = true, onClick = onConfirm)
            LivingButton("Cancel", onClick = onCancel)
        }
    }
}

@Composable
internal fun CoachChatsList(
    vm: JarvisViewModel,
    threads: List<ChatThread>,
    stealth: Boolean,
    onDeleteRequest: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLook.current
    val chats = vm.jarvis.chats
    val clock = vm.jarvis.agent.clock
    val mine = threads.filter { it.kind == ThreadKind.VOICE || it.kind == ThreadKind.TYPED }
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (mine.isEmpty()) {
            item {
                LivingCard {
                    Text(
                        "No chats yet. Tell me what is on your mind: each talk, and each time you type after a while, is a chat of its own.",
                        style = LivingType.body,
                        color = look.muted,
                    )
                }
            }
        }
        items(mine, key = { it.id }) { t ->
            val said = remember(t.lastAt) {
                chats.linesOf(t.id)
                    .lastOrNull { (it.role == Message.USER || it.role == Message.JARVIS) && it.text.isNotBlank() }
                    ?.text
                    .orEmpty()
            }
            val last = if (stealth) "" else said
            val title = if (stealth) "Chat" else t.title.ifBlank { last.ifBlank { "Jarvis spoke first" } }
            val kindLabel = if (t.kind == ThreadKind.VOICE) "Talk" else "Typed"
            LivingCard(onClick = { vm.openChat(t.id) }) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        title,
                        style = LivingType.body.copy(fontWeight = FontWeight.Medium),
                        color = look.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (t.unread) Text("New", style = LivingType.small, color = look.accent)
                    Text("$kindLabel · ${clock.describe(t.lastAt)}", style = LivingType.small, color = look.muted)
                }
                if (last.isNotBlank()) {
                    Text(
                        last,
                        style = LivingType.small,
                        color = look.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                LivingButtons {
                    LivingButton("Delete") { onDeleteRequest(t.id) }
                }
            }
        }
    }
}

private fun formatCoachMarkdown(text: String): AnnotatedString = buildAnnotatedString {
    val lines = text.lines()
    lines.forEachIndexed { idx, raw ->
        val t = raw.trimEnd()
        val trimmed = t.trim()
        if (trimmed == "---" || trimmed == "***") return@forEachIndexed
        val heading = Regex("""^(#{1,4})\s+(.+)$""").matchEntire(trimmed)
        if (heading != null) {
            if (length > 0 && !toString().endsWith("\n\n")) append("\n")
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { appendInlineMarkdown(heading.groupValues[2]) }
            if (idx < lines.lastIndex) append("\n")
            return@forEachIndexed
        }
        val bullet = Regex("""^[-*]\s+(.+)$""").matchEntire(trimmed)
        if (bullet != null) {
            append("• ")
            appendInlineMarkdown(bullet.groupValues[1])
        } else {
            appendInlineMarkdown(t)
        }
        if (idx < lines.lastIndex) append("\n")
    }
}

private fun AnnotatedString.Builder.appendInlineMarkdown(line: String) {
    var i = 0
    while (i < line.length) {
        if (line.startsWith("**", i)) {
            val end = line.indexOf("**", i + 2)
            if (end > i + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(line.substring(i + 2, end)) }
                i = end + 2
                continue
            }
        }
        append(line[i])
        i++
    }
}
