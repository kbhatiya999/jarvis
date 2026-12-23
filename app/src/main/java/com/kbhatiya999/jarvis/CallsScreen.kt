package com.kbhatiya999.jarvis

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.launch
import com.kbhatiya999.jarvis.core.memory.CallRecord
import com.kbhatiya999.jarvis.core.memory.PhoneTurnLog
import dev.freellm.PingKind
import com.kbhatiya999.jarvis.core.memory.SliceGroup
import com.kbhatiya999.jarvis.living.LocalLook
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Model calls: the last calls Jarvis made to a model, each with the prompt that was sent and what it weighed. The list says which call, when, how big and how it went;
 * a call opens into its size breakdown (the biggest part first: the sections of the skill, the earlier conversation, each tool result, the tool definitions) and its
 * whole text, to read, copy or share. It answers "what filled the context of this request".
 */
@Composable
fun CallsScreen(vm: JarvisViewModel) {
    val log = vm.jarvis.app.diagnostics.callLog
    val calls = log.calls.observe().reversed()
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    val call = calls.firstOrNull { it.id == selected }
    Page(if (call == null) "Usage" else "One call", onBack = { if (call != null) selected = null else vm.closeScreen() }) {
        if (call == null) CallList(vm, calls) { selected = it.id } else CallDetail(call)
    }
}

@Composable
private fun CallList(vm: JarvisViewModel, calls: List<CallRecord>, open: (CallRecord) -> Unit) {
    val look = LocalLook.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Group("Model calls") {
        GroupNote("The last ${calls.size.coerceAtLeast(1)} calls to a model, with the whole prompt of each and its size. The prompts hold your memory, private items included: they stay on this phone unless you copy or share one.")
        if (calls.isEmpty()) GroupNote("No call yet. Ask Jarvis something and its call shows here.")
        calls.forEachIndexed { i, c ->
            PrefRow(
                "${c.purpose.label} · ${c.model.provider.label} ${c.model.id}" + if (c.round > 1) " · round ${c.round}" else "",
                "${whenText(c.at)} · ${sizeLine(c)} · ${seconds(c.ms)}",
                onClick = { open(c) }, last = i == calls.lastIndex,
            ) { OutcomeChip(c) }
        }
        if (calls.isNotEmpty()) GroupActions {
            AppButton("Clear the list", ButtonKind.Secondary) {
                scope.launch { vm.jarvis.app.diagnostics.callLog.clear() }
                File(File(context.filesDir, "logs"), SHARE_FILE).delete()
            }
        }
    }
    val turnLog = vm.jarvis.app.diagnostics.turnLog
    var turnCount by remember { mutableStateOf(turnLog.all().size) }
    var replayStatus by remember { mutableStateOf<String?>(null) }
    Group("Turn log") {
        GroupNote("One line per turn ($turnCount kept on this phone): words, stage, choice, result, time, and any correction. Secret-shaped text is withheld. Never sent to any provider or the database.")
        replayStatus?.let { GroupNote(it) }
        GroupActions {
            AppButton("Save replay set", ButtonKind.Secondary) {
                val n = (turnLog as? PhoneTurnLog)?.writeReplaySet() ?: 0
                replayStatus = if (n > 0) "Saved $n lines to ${PhoneTurnLog.REPLAY_FILE}." else "No non-redacted turns to export."
            }
            if (turnCount > 0) {
                AppButton("Clear turn log", ButtonKind.Secondary) {
                    turnLog.clear()
                    turnCount = 0
                    replayStatus = "Turn log cleared."
                }
            }
        }
    }
}

@Composable
private fun OutcomeChip(c: CallRecord) {
    when {
        c.ok -> Chip("Answered", ChipKind.Ok)
        c.kind == PingKind.TOO_LARGE -> Chip("Too large", ChipKind.Bad)
        c.kind == PingKind.QUOTA -> Chip("Quota", ChipKind.Warn)
        c.kind == PingKind.KEY -> Chip("Key refused", ChipKind.Bad)
        c.kind == PingKind.MODEL -> Chip("Model gone", ChipKind.Bad)
        c.kind == PingKind.BUSY -> Chip("Busy", ChipKind.Warn)
        else -> Chip("Failed", ChipKind.Bad)
    }
}

@Composable
private fun CallDetail(c: CallRecord) {
    val look = LocalLook.current
    val context = LocalContext.current
    Group("Call") {
        PrefRow("${c.purpose.label}${if (c.round > 1) ", round ${c.round}" else ""}", "${c.model.provider.label} ${c.model.id} · ${whenText(c.at)} · took ${seconds(c.ms)}", last = c.route == null) { OutcomeChip(c) }
        // 20/6.1 where the router sent it and why
        c.route?.let { PrefRow("Where it went", it, last = true) }
    }

    Group("How big") {
        PrefRow("Prompt", "${num(c.promptChars)} characters in ${c.messages.size} message${if (c.messages.size == 1) "" else "s"} and ${c.tools.size} tool definition${if (c.tools.size == 1) "" else "s"}")
        PrefRow("Request on the wire", "${num(c.bodyBytes)} bytes of JSON, as the provider received it")
        val exact = c.exactTokens
        when {
            c.usage != null -> PrefRow(
                "Tokens, counted by ${c.model.provider.label}",
                "${num(c.usage!!.prompt)} in the prompt, ${num(c.usage!!.completion)} in the reply, ${num(c.usage!!.total)} together" +
                    if (c.promptChars > 0) " · about ${"%.1f".format(c.promptChars.toDouble() / c.usage!!.prompt.coerceAtLeast(1))} characters per token" else "",
                last = c.limitTokens == null,
            )
            exact != null -> PrefRow("Tokens, quoted by ${c.model.provider.label}", "${num(exact)} requested" + (c.limitTokens?.let { " against a limit of ${num(it)}: over by ${num(exact - it)}" } ?: ""), last = true)
            else -> PrefRow("Tokens", if (c.ok) "The provider did not report them" else "Not counted: the call did not get that far", last = true)
        }
        if (c.exactTokens == null) GroupNote("Without the provider's count a rough size is characters divided by 4: about ${num(c.promptChars / 4)} tokens.")
    }

    if (!c.ok && c.error != null) {
        Block("What the provider said") { Text(c.error!!, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = look.red) }
    }

    val slices = c.slices()
    val total = c.promptChars.coerceAtLeast(1)
    var all by remember(c.id) { mutableStateOf(false) }
    Group("What took the room") {
        val shown = if (all) slices else slices.take(10)
        shown.forEachIndexed { i, s ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row {
                    Text(s.label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = look.text, modifier = Modifier.weight(1f))
                    Text("${num(s.chars)} · ${(s.chars * 100L / total)}%", fontSize = 13.sp, color = look.muted)
                }
                Box(Modifier.fillMaxWidth().height(6.dp).background(look.line, RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxWidth((s.chars.toFloat() / total).coerceIn(0.01f, 1f)).fillMaxHeight().background(groupColor(s.group), RoundedCornerShape(3.dp)))
                }
                Text(s.group.label + (c.tokensFor(s.chars)?.let { " · about ${num(it)} tokens" } ?: ""), fontSize = 13.sp, color = look.muted)
            }
            if (i < shown.lastIndex || slices.size > shown.size) HorizontalDivider(color = look.line, thickness = 0.7.dp)
        }
        if (slices.size > 10) PrefRow(if (all) "Show only the biggest 10" else "Show all ${slices.size} parts", onClick = { all = !all }, last = true)
        GroupNote(
            if (c.exactTokens != null) "Sizes are in characters. Tokens per part are the provider's exact total shared out by size, so they add up but each is an estimate."
            else "Sizes are in characters, the same count the prompt text has.",
        )
    }

    Group("The prompt") {
        c.messages.forEachIndexed { i, m -> TextRow("${m.label}", "${num(m.chars)} characters · ${m.role}", m.text, last = i == c.messages.lastIndex && c.tools.isEmpty()) }
        if (c.tools.isNotEmpty()) TextRow("Tool definitions", "${c.tools.size} tools · ${num(c.toolChars)} characters", c.tools.joinToString("\n\n") { it.text }, last = true)
        GroupActions {
            AppButton("Copy the whole prompt", ButtonKind.Primary) { copyText(context, c.promptText(), sensitive = true) }
            AppButton("Share it as a file", ButtonKind.Secondary) { share(context, c.promptText()) }
        }
    }

    if (c.answer != null || c.answerCalls.isNotEmpty()) {
        Group("What came back") {
            if (c.answerCalls.isNotEmpty()) TextRow("Tool calls", "${c.answerCalls.size}", c.answerCalls.joinToString("\n\n"), last = c.answer == null)
            if (c.answer != null) TextRow("Answer", "${num(c.answer!!.length)} characters", c.answer!!, last = true)
        }
    }
}

/** A row that opens to show a long text, selectable. */
@Composable
private fun TextRow(title: String, sub: String, text: String, last: Boolean) {
    val look = LocalLook.current
    var open by remember(title, text.length) { mutableStateOf(false) }
    Column {
        PrefRow(title, sub, onClick = { open = !open }, last = last && !open) { Text(if (open) "Hide" else "Read", color = look.go, fontSize = 13.sp) }
        if (open) {
            SelectionContainer {
                Text(
                    text, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = look.text, lineHeight = 15.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).well(8.dp).padding(10.dp),
                )
            }
            if (!last) HorizontalDivider(color = look.line, thickness = 0.7.dp)
        }
    }
}

private fun groupColor(g: SliceGroup): Color = when (g) {
    SliceGroup.SYSTEM -> Ui.Chart(0)
    SliceGroup.HISTORY -> Ui.Chart(1)
    SliceGroup.REQUEST -> Ui.Chart(2)
    SliceGroup.MODEL_CALL -> Ui.Chart(3)
    SliceGroup.TOOL_RESULT -> Ui.Chart(4)
    SliceGroup.TOOLS -> Ui.Chart(5)
}

private fun sizeLine(c: CallRecord): String {
    val tokens = c.exactTokens?.let { "${num(it)} tokens" } ?: "about ${num(c.promptChars / 4)} tokens (estimate)"
    return "${num(c.promptChars)} characters · $tokens"
}

private fun num(n: Int): String = NumberFormat.getIntegerInstance().format(n)

private fun seconds(ms: Long): String = "${ms / 1000}.${(ms % 1000) / 100} s"

private fun whenText(at: Long): String {
    val day = SimpleDateFormat("yyyyMMdd", Locale.US)
    val today = day.format(Date()) == day.format(Date(at))
    return SimpleDateFormat(if (today) "HH:mm:ss" else "d MMM HH:mm", Locale.getDefault()).format(Date(at))
}

private const val SHARE_FILE = "jarvis-call.txt"

/** The prompt as a text file through the share sheet: the text can be far bigger than an intent carries. The file is the app's own, handed to the chosen app only. */
private fun share(context: Context, text: String) {
    val dir = File(context.filesDir, "logs").apply { mkdirs() }
    val out = File(dir, SHARE_FILE).apply { writeText(text) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.logs", out)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, "Jarvis model call").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share this prompt").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}
