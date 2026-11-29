package com.kbhatiya999.jarvis

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.memory.GeminiSkill
import com.kbhatiya999.jarvis.core.memory.HandOff
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.SetupGuide


/**
 * The home screen: the conversation, what state memory is in (two chips), a setup card until Jarvis is ready, and, when a request
 * is better run in the Gemini app, a card in the conversation that copies it and opens Gemini. Everything else is under Settings.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val listState = rememberLazyListState()

    val all = vm.jarvis.conversation.messages.observe()
    val messages = all.filter { it.inJarvisThread }
    val entries = remember(messages) { foldChat(messages) }
    var tab by remember { mutableStateOf(TAB_JARVIS) }
    var searching by remember { mutableStateOf(false) }
    var geminiMenu by remember { mutableStateOf(false) }
    var showWaiting by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val friendsNew = all.lastOrNull { !it.inJarvisThread }?.let { it.role == Message.RECEIVED } == true && tab != TAB_PEOPLE
    val requests = vm.jarvis.contacts.requests.observe()
    val settings = vm.jarvis.memory.settings
    settings.changes.observe() // the chips and the setup card follow the settings
    val activeSwitch = rememberActiveSwitch(vm)
    val setupSteps = rememberSetupSteps(vm)
    val showSetup = !settings.setupHidden && !SetupGuide.complete(setupSteps)
    LaunchedEffect(entries.size, messages.lastOrNull()?.text?.length) {
        if (entries.isNotEmpty()) listState.animateScrollToItem(entries.lastIndex)
    }

    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val nextWake = memory.nextWake.observe()
    val keyProblems = keyProblems(settings)
    val needsAttention = settings.memoryState != MemoryState.READY || keyProblems.isNotEmpty()
    // The top is a band of its own surface: the title and what is happening, the three dots for what is not needed all the time, the two chats, and a row of chips only when something needs attention.
    TopBarFrame(bar = {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Jarvis", color = Ui.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                // What is happening right now, and for how long: a request that waits on a model is never a silent "Working on it".
                val step = memory.working.observe()
                var waited by remember { mutableIntStateOf(0) }
                LaunchedEffect(vm.asking) { waited = 0; while (vm.asking) { delay(1000); waited += 1 } }
                Text(
                    if (vm.asking) (step ?: "Working on it…") + (if (waited >= 3) " · $waited s" else "") else vm.status,
                    fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    color = if (vm.connected || vm.asking) Ui.Accent else Ui.Muted,
                )
            }
            if (vm.asking) AppButton("Stop", ButtonKind.Danger) { vm.stopAsking() }
            // What is used often is an icon of its own next to the three dots: search, active mode (blue when on) and quiet (amber while Jarvis holds back).
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (tab == TAB_JARVIS) SearchIconButton(searching) { searching = !searching; query = "" }
                ActiveIconButton(activeSwitch.mode) { activeSwitch.cycle() }
                QuietIconButton(memory, clock::describe)
                val waitingNow = settings.waiting().size
                val copy = if (waitingNow > 0) " (copies $waitingNow)" else ""
                Box {
                    GeminiIconButton(waitingNow) { geminiMenu = true }
                    androidx.compose.material3.DropdownMenu(expanded = geminiMenu, onDismissRequest = { geminiMenu = false }) {
                        androidx.compose.material3.DropdownMenuItem(text = { Text("Gemini app$copy") }, onClick = { geminiMenu = false; vm.openGeminiNow(com.kbhatiya999.jarvis.core.memory.GeminiTarget.APP) })
                        androidx.compose.material3.DropdownMenuItem(text = { Text("Gemini on the web$copy") }, onClick = { geminiMenu = false; vm.openGeminiNow(com.kbhatiya999.jarvis.core.memory.GeminiTarget.WEB) })
                        if (waitingNow > 0) androidx.compose.material3.DropdownMenuItem(text = { Text(if (showWaiting) "Hide what is waiting" else "See what is waiting ($waitingNow)") }, onClick = { geminiMenu = false; showWaiting = !showWaiting })
                    }
                }
                GeminiLiveIconButton { vm.talkInGemini() }
            }
            OverflowMenu { close ->
                MenuItem("Accounts") { close(); vm.open("accounts") }
                MenuItem("Essential settings") { close(); vm.open("essentials") }
                if (nextWake != null && settings.proactive) MenuItem("Next look around ${clock.describe(nextWake.at)}") { close(); vm.go("today") }
                if (showSetup) MenuItem("Hide setup reminder") { close(); settings.setupHidden = true }
            }
        }
        // Jarvis's own chat, and one chat per friend (their Jarvis-to-Jarvis messages).
        PrefChoice(listOf(TAB_JARVIS to "Jarvis", TAB_PEOPLE to if (friendsNew) "People •" else "People"), tab, Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) { tab = it }
        if (needsAttention) {
            FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MemoryChip(vm, settings)
                keyProblems.forEach { (text, kind) -> Chip(text, kind) }
            }
        }
        GeminiWaiting(vm, showWaiting)
        JournalAskCard(vm)
        if (showSetup) SetupStrip(vm)
        Spacer(Modifier.padding(bottom = 6.dp))
    }) {

        if (tab == TAB_PEOPLE) {
            Box(Modifier.weight(1f)) { PeoplePane(vm) }
            return@TopBarFrame
        }

        if (searching) {
            Box(Modifier.weight(1f)) { SearchPane(vm, query) { query = it } }
            return@TopBarFrame
        }

        // A selection that spans a list whose rows scroll away is fragile, so the list is not one selection and each message is its own: long-press a message to copy from it.
        DisableSelection {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (entries.isEmpty()) {
                    item { Text("Tell me what is on your mind, or ask what is on today.", color = Ui.Muted, modifier = Modifier.padding(8.dp)) }
                }
                items(entries, key = { it.key }) { e -> ChatEntryView(vm, e) }
            }
        }

        // The message bar is one piece of the kit, shared with Today (09/3.1).
        MessageBar(vm)
    }

    vm.pendingConfirm?.let { ask ->
        AlertDialog(
            onDismissRequest = { vm.answerConfirm(false) },
            title = { Text("Change a lot of memory?") },
            text = { SelectionContainer { Text("Jarvis wants to run this on your memory. It deletes or changes many things at once.\n\n" + ask.statement.take(500)) } },
            confirmButton = { AppButton("Allow", ButtonKind.Text) { vm.answerConfirm(true) } },
            dismissButton = { AppButton("Don't", ButtonKind.Text) { vm.answerConfirm(false) } },
        )
    }
}

// ---- chips

internal enum class ChipKind { Neutral, Ok, Warn, Bad }

@Composable
internal fun Chip(text: String, kind: ChipKind, onClick: (() -> Unit)? = null) {
    val (bg, fg) = when (kind) {
        ChipKind.Ok -> Ui.OkBg to Ui.Ok
        ChipKind.Warn -> Ui.WarnBg to Ui.Warn
        ChipKind.Bad -> Ui.BadBg to Ui.Bad
        ChipKind.Neutral -> Ui.Surface2 to Ui.Muted
    }
    Text(
        text, color = fg, fontSize = 11.sp,
        modifier = Modifier.background(bg, RoundedCornerShape(50)).let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(10.dp, 3.dp),
    )
}

/** A key that failed its last request or test is named at the top of the chat, so a failure is seen before the next request hits it. Empty when every key is fine. */
private fun keyProblems(settings: MemorySettings): List<Pair<String, ChipKind>> {
    val providers = if (settings.powerful) com.kbhatiya999.jarvis.core.memory.Provider.entries else listOf(com.kbhatiya999.jarvis.core.memory.Provider.GEMINI)
    return providers.mapNotNull { p ->
        val k = settings.activeKey(p) ?: return@mapNotNull null
        val h = settings.keyHealth(p, k.id) ?: return@mapNotNull null
        if (!h.ok) "${p.label} key \u201C${k.label}\u201D failing" to ChipKind.Bad
        else if (h.partial) "${p.label} key \u201C${k.label}\u201D: some models fail" to ChipKind.Warn
        else null
    }
}

@Composable
private fun MemoryChip(vm: JarvisViewModel, settings: MemorySettings) {
    settings.live()
    // Every state opens something: the setup steps while memory is not ready, the memory login once it is.
    val setup = { vm.open("setup") }
    when (settings.memoryState) {
        MemoryState.READY -> Unit // fine: nothing to say
        MemoryState.NOT_SET_UP -> Chip("Memory: not set up ›", ChipKind.Warn, setup)
        MemoryState.UNTESTED -> Chip("Memory: not tested ›", ChipKind.Warn, setup)
        MemoryState.NO_LOGIN ->
            if (settings.skillAdded) Chip("Memory: via Gemini app ›", ChipKind.Neutral, setup) else Chip("Memory: off, set up ›", ChipKind.Warn, setup)
    }
}

/**
 * 10/6.1: a message the model read as a journal entry is not written until the person says how: Private, Normal, or Not a journal (kept as a note for Gemini). Nothing is guessed, and who may
 * read it is the person's choice.
 */
@Composable
private fun JournalAskCard(vm: JarvisViewModel) {
    val ask = vm.jarvis.memory.journalAsk.observe() ?: return
    AppCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Text("Is this a journal entry?", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(ask.text.take(140), fontSize = 13.sp, color = Ui.Muted, maxLines = 3)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("Private", ButtonKind.Primary, modifier = Modifier.weight(1f)) { vm.answerJournal(com.kbhatiya999.jarvis.core.memory.JournalChoice.PRIVATE) }
            AppButton("Normal", ButtonKind.Secondary, modifier = Modifier.weight(1f)) { vm.answerJournal(com.kbhatiya999.jarvis.core.memory.JournalChoice.NORMAL) }
        }
        AppButton("Not a journal: just keep it", ButtonKind.Text, modifier = Modifier.fillMaxWidth()) { vm.answerJournal(com.kbhatiya999.jarvis.core.memory.JournalChoice.NOT_A_JOURNAL) }
    }
}

// ---- the setup strip

/**
 * What waits for Gemini and what was sent (11/6): shown under the top bar only when there is something to say. The Gemini icon of the bar opens "See what is waiting"; each request can be dropped.
 * There is no banner when nothing waits.
 */
@Composable
private fun GeminiWaiting(vm: JarvisViewModel, show: Boolean) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val waiting = settings.waiting()
    val sent = settings.pendingHandOffs().size
    if (show && waiting.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            Text("Waiting for Gemini", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            waiting.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(item.text.take(90), fontSize = 13.sp, maxLines = 2, modifier = Modifier.weight(1f))
                    AppButton("Drop", ButtonKind.Text) { memory.dropWaiting(item.id) }
                }
            }
        }
    } else if (sent > 0 && waiting.isEmpty()) {
        Text("Sent to Gemini: I will tell you what changed", fontSize = 12.sp, color = Ui.Muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
    }
}

/** The step to do now, in the top band so it cannot scroll away: how far along, its title, and one button to the Setup screen. Gone when setup is done, or hidden from the three dots. */
@Composable
private fun SetupStrip(vm: JarvisViewModel) {
    val steps = rememberSetupSteps(vm)
    val current = SetupGuide.current(steps) ?: return
    val (done, total) = SetupGuide.progress(steps)
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 2.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text("Setup $done of $total", color = Ui.Muted, fontSize = 11.sp)
            Text(current.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        AppButton("Continue", ButtonKind.Secondary) { vm.open("setup") }
    }
}

// ---- messages

private const val TAB_JARVIS = "jarvis"
private const val TAB_PEOPLE = "people"

/**
 * One row of Jarvis's chat: a message, or a reply with the steps behind it folded under it (the route caption, each tool call, each "Saved", the
 * decisions), or a run of steps with no reply (a failure). Notices the person must see stay as their own rows.
 */
internal sealed interface ChatEntry {
    val key: Long
    data class Single(val m: Message) : ChatEntry { override val key get() = m.id }
    data class Reply(val m: Message, val details: List<Message>) : ChatEntry { override val key get() = m.id }
    data class Steps(val lines: List<Message>) : ChatEntry { override val key get() = lines.first().id }
}

/** Decisions the person should see without opening anything: Jarvis spoke up, could not, is waiting, or Gemini changed something. */
private fun shownAlways(m: Message) = m.isDecision && listOf("Spoke up", "Couldn't speak", "Waiting:", "Since the hand-off", "Nothing new in memory", "Gemini's free limit", "Stayed quiet:", "Could not send").any { m.text.startsWith(it) }

/** Groups each turn's steps under its reply (pure, so it can be tested and remembered). */
internal fun foldChat(messages: List<Message>): List<ChatEntry> {
    val out = ArrayList<ChatEntry>()
    val before = ArrayList<Message>()
    var reply = -1
    fun flush() { if (before.isNotEmpty()) { out += ChatEntry.Steps(before.toList()); before.clear() } }
    for (m in messages) {
        when {
            m.fromUser -> { flush(); out += ChatEntry.Single(m); reply = -1 }
            m.role == Message.JARVIS -> { out += ChatEntry.Reply(m, before.toList()); before.clear(); reply = out.lastIndex }
            (m.isRoute || m.isDecision) && !shownAlways(m) -> {
                val r = out.getOrNull(reply) as? ChatEntry.Reply
                if (r != null) out[reply] = r.copy(details = r.details + m) else before += m
            }
            else -> { flush(); out += ChatEntry.Single(m); if (!m.isDecision) reply = -1 }
        }
    }
    flush()
    return out
}

@Composable
private fun ChatEntryView(vm: JarvisViewModel, e: ChatEntry) {
    when (e) {
        is ChatEntry.Single -> SelectionContainer { ChatItem(vm, e.m) }
        is ChatEntry.Reply -> Column {
            SelectionContainer { ChatItem(vm, e.m) }
            if (e.details.isNotEmpty()) Steps(e.details, start = 6)
        }
        is ChatEntry.Steps -> Steps(e.lines, start = 6, openAtFirst = e.lines.any { "✗" in it.text })
    }
}

/** The steps behind a reply, folded to one line ("3 steps · saved"); a failure shows on the folded line and opens it. */
@Composable
private fun Steps(lines: List<Message>, start: Int, openAtFirst: Boolean = false) {
    var open by remember(lines.first().id) { mutableStateOf(openAtFirst) }
    val failed = lines.any { "✗" in it.text }
    val saved = lines.count { it.isDecision && it.text.startsWith("Saved") }
    val summary = buildString {
        append(if (open) "▾ " else "▸ ")
        append("${lines.size} step${if (lines.size == 1) "" else "s"}")
        if (saved > 0) append(" · saved $saved")
        if (failed) append(" · something failed")
    }
    Column(Modifier.padding(start = start.dp)) {
        Text(summary, color = if (failed) Ui.Warn else Ui.Muted, fontSize = 11.sp, modifier = Modifier.clickable { open = !open }.padding(vertical = 2.dp))
        if (open) SelectionContainer {
            Column { lines.forEach { m -> Text((if (m.isDecision) "· " else "") + m.text, color = if ("✗" in m.text) Ui.Warn else Ui.Muted, fontSize = 11.sp) } }
        }
    }
}

/** The friends' chats: a list, then one chat with its own box that sends straight to that friend's Jarvis. */
@Composable
private fun PeoplePane(vm: JarvisViewModel) {
    val all = vm.jarvis.conversation.messages.observe()
    val contacts = vm.jarvis.contacts.contacts.observe()
    var open by remember { mutableStateOf<String?>(null) } // a contact's name
    val name = open
    if (name == null) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (contacts.isEmpty()) item { Text("No friends yet. Add their Jarvis under Settings, Contacts.", color = Ui.Muted, modifier = Modifier.padding(8.dp)) }
            items(contacts, key = { it.address }) { c ->
                val last = all.lastOrNull { it.thread == Message.contactThread(c.name) }
                AppCard(onClick = { open = c.name }) {
                    Text(c.name, fontWeight = FontWeight.Bold)
                    Text(last?.text ?: "No messages yet.", color = Ui.Muted, fontSize = 12.sp, maxLines = 2)
                }
            }
        }
        return
    }
    var input by remember(name) { mutableStateOf("") }
    val lines = all.filter { it.thread == Message.contactThread(name) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            AppButton("‹ People", ButtonKind.Text) { open = null }
            Text(name, fontWeight = FontWeight.Bold)
        }
        DisableSelection {
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(lines, key = { it.id }) { m ->
                    SelectionContainer {
                        Box(Modifier.fillMaxWidth(), contentAlignment = if (m.role == Message.SENT) Alignment.CenterEnd else Alignment.CenterStart) {
                            Text(
                                m.text.substringAfter(": "),
                                color = if (m.role == Message.SENT) Ui.OnAccent else Ui.Text,
                                modifier = Modifier.widthIn(max = 300.dp).background(if (m.role == Message.SENT) Ui.Accent else Ui.Surface2, RoundedCornerShape(14.dp)).padding(12.dp, 8.dp),
                            )
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, placeholder = { Text("Message $name's Jarvis") }, modifier = Modifier.weight(1f), maxLines = 4)
            Spacer(Modifier.padding(4.dp))
            AppButton("Send", ButtonKind.Primary, enabled = input.isNotBlank()) { vm.sendToFriend(name, input); input = "" }
        }
    }
}

@Composable
private fun ChatItem(vm: JarvisViewModel, m: Message) {
    when {
        m.isHandOff -> HandOffCard(vm, m)
        // A caption under a reply, or a step of the request (a tool call, a failure): grey, and amber when it failed.
        m.isRoute -> Text(m.text, color = if ("✗" in m.text) Ui.Warn else Ui.Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp, top = 0.dp))
        m.isDecision -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            // What Jarvis decided on its own, and why: small and grey, so it's there to check, not in the way.
            Text(
                "Jarvis decided · " + m.text,
                color = Ui.Muted,
                fontSize = 12.sp,
                modifier = Modifier.widthIn(max = 340.dp).well(8.dp, strong = false).padding(10.dp, 5.dp),
            )
        }
        m.isRelay -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                m.text,
                color = Ui.Warn,
                fontSize = 13.sp,
                modifier = Modifier.widthIn(max = 320.dp).well(10.dp).padding(10.dp, 6.dp),
            )
        }
        else -> Box(Modifier.fillMaxWidth(), contentAlignment = if (m.fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
            Text(
                m.text,
                color = if (m.fromUser) Ui.OnAccent else Ui.Text,
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .background(if (m.fromUser) Ui.Accent else Ui.Surface2, RoundedCornerShape(14.dp))
                    .padding(12.dp, 8.dp),
            )
        }
    }
}

/**
 * A request the router sent to the Gemini app, shown in the conversation: the prompt that will be pasted, why, and the two things the
 * user can do. Nothing is copied or opened until a button is tapped.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HandOffCard(vm: JarvisViewModel, m: Message) {
    vm.jarvis.memory.settings.live()
    var opened by remember(m.id) { mutableStateOf(false) }
    val why = HandOff.whyOf(m.text)
    AppCard {
        Text("Offload this to Gemini", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text("Gemini keeps the whole memory in view and its work costs this phone nothing. Carry on the conversation there; I stay on top of it here and tell you what changed.", fontSize = 12.sp, color = Ui.Muted)
        if (why != null) Text("Why: $why", fontSize = 11.sp, color = Ui.Muted)
        Text(
            m.text,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            color = Ui.Muted,
            modifier = Modifier.fillMaxWidth().well(8.dp).padding(8.dp),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton(if (opened) "Copy again and open Gemini" else "Copy and open Gemini", ButtonKind.Primary) { vm.openGemini(m.text); opened = true }
        }
        if (!vm.jarvis.memory.settings.skillAdded) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("The Jarvis skill is not in Gemini yet.", fontSize = 11.sp, color = Ui.Warn, modifier = Modifier.weight(1f))
                AppButton("Set it up", ButtonKind.Text) { vm.open("setup") }
            }
        }
        if (opened) {
            Text(
                "In Gemini, start a Task chat (not Chat), paste, and send. Come back here and Jarvis will check what changed.",
                fontSize = 11.sp,
                color = Ui.Muted,
            )
        }
    }
}

/**
 * The phone's own word search, over memory's titles, what Jarvis knows now, the chats and words still waiting to be sent: instant, offline,
 * forgiving of typos and half words. The model uses the same search (search_here).
 */
@Composable
private fun SearchPane(vm: JarvisViewModel, query: String, onQuery: (String) -> Unit) {
    val memory = vm.jarvis.memory
    val catalogue = memory.catalogue.observe()
    memory.workingSet.observe()
    val messages = vm.jarvis.conversation.messages.observe()
    LaunchedEffect(Unit) { memory.refreshCatalogueIfStale() }
    val hits = remember(query, catalogue, messages.size) { if (query.isBlank()) emptyList() else memory.searchHere(query, limit = 25) }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        OutlinedTextField(
            value = query, onValueChange = onQuery, singleLine = true, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search memory and chats on this phone") },
        )
        Text(
            if (catalogue.items.isEmpty()) "Memory's titles are not on this phone yet: they are read with what Jarvis knows (needs the memory connection)."
            else "${catalogue.items.size} items of memory, read ${vm.jarvis.agent.clock.describe(catalogue.readAt)}, plus your chats.",
            fontSize = 12.sp, color = Ui.Muted, modifier = Modifier.padding(vertical = 6.dp),
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (query.isNotBlank() && hits.isEmpty()) item { Text("Nothing here matches. Ask Jarvis: it can search the whole memory.", color = Ui.Muted) }
            items(hits) { h ->
                Text(
                    com.kbhatiya999.jarvis.core.memory.local.LocalSearch.line(h.doc, vm.jarvis.agent.clock::describe),
                    fontSize = 14.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                )
            }
        }
    }
}
