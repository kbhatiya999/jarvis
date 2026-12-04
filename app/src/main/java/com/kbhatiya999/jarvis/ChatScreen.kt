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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
import com.kbhatiya999.jarvis.core.ChatThread
import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.ThreadIds
import com.kbhatiya999.jarvis.core.ThreadKind
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.SetupGuide
import dev.freellm.Provider


/**
 * The home screen: the conversation, what state memory is in (two chips) and a setup card until Jarvis is ready. Everything else is under Settings.
 * 36/2.1 No hand-off of any kind is here (no buttons, menu items, waiting list or hand-off card): the Gemini tab is the one place.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val listState = rememberLazyListState()

    val chats = vm.jarvis.chats
    val threads = chats.threads.observe()
    var tab by remember { mutableStateOf(TAB_JARVIS) }
    var openPeople by remember { mutableStateOf<String?>(null) } // a friend's thread id (or the Gemini thread) opened in People
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    // 24/2.1 What a menu action answers (it used to be thrown away), shown once in a dialog.
    var menuNote by remember { mutableStateOf<String?>(null) }
    val menuScope = androidx.compose.runtime.rememberCoroutineScope()
    // 22/5.3: only the thread that is open is watched and folded; what is shown is the chat the owner opened, or the current one (an open talk, or typed within the last 30 minutes), or an empty new one.
    val shown = vm.viewing?.takeIf { chats.thread(it) != null } ?: chats.peekTyped()
    val watched = when (tab) {
        TAB_ACTIVITY -> ThreadIds.ACTIVITY
        TAB_JARVIS -> if (vm.showChats) null else shown
        else -> null
    }
    val noLines = remember { Watchable<List<Message>>(emptyList()) }
    val messages = (watched?.let { chats.messagesOf(it) } ?: noLines).observe()
    val entries = remember(messages) { if (tab == TAB_ACTIVITY) messages.map { ChatEntry.Single(it) } else foldChat(messages) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val friendsNew = threads.any { (it.kind == ThreadKind.CONTACT || it.kind == ThreadKind.GEMINI) && it.unread } && tab != TAB_PEOPLE
    val activityNew = chats.thread(ThreadIds.ACTIVITY)?.unread == true && tab != TAB_ACTIVITY
    // The thread that is open is read, and a line that arrives in it is not unread.
    val openId = when (tab) { TAB_JARVIS -> watched; TAB_PEOPLE -> openPeople; TAB_ACTIVITY -> ThreadIds.ACTIVITY; else -> null }
    DisposableEffect(openId) {
        chats.openThread = openId
        openId?.let { chats.markRead(it) }
        onDispose { chats.openThread = null }
    }
    val requests = vm.jarvis.contacts.requests.observe()
    val settings = vm.jarvis.memory.settings
    settings.changes.observe() // the chips and the setup card follow the settings
    val activeSwitch = rememberActiveSwitch(vm)
    val setupSteps = rememberSetupSteps(vm)
    val showSetup = !settings.setupHidden && !SetupGuide.complete(setupSteps)
    // 22/5.3: the list follows new lines only while it is at the bottom: scrolling up to read stays where it is.
    var follow by remember(watched) { mutableStateOf(true) }
    LaunchedEffect(listState, watched) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) {
                val info = listState.layoutInfo
                follow = info.visibleItemsInfo.lastOrNull()?.let { it.index >= info.totalItemsCount - 1 } ?: true
            }
        }
    }
    LaunchedEffect(watched, entries.size, messages.lastOrNull()?.text?.length) {
        if (follow && entries.isNotEmpty()) listState.animateScrollToItem(entries.lastIndex)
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
                if (tab == TAB_JARVIS || tab == TAB_CHATS) SearchIconButton(searching) { searching = !searching; query = "" }
                ActiveIconButton(activeSwitch.mode) { activeSwitch.cycle() }
                QuietIconButton(memory, clock::describe)
            }
            // 24/2.1 Short, most-used first, Settings last. Accounts, Essential settings and Next look around are gone from here: Settings has Every day and Accounts & free tiers, and Today has the plan.
            OverflowMenu { close ->
                if (tab == TAB_JARVIS && !vm.showChats && shown != null && chats.isKept(shown)) MenuItem("Delete this chat") { close(); confirmDelete = shown }
                if (showSetup) MenuItem("Hide setup reminder") { close(); settings.setupHidden = true }
                MenuDivider()
                MenuItem("Settings") { close(); vm.go("settings") }
            }
        }
        // Jarvis's own chat, and one chat per friend (their Jarvis-to-Jarvis messages).
        // 22/5: the chat that is open, the list of chats, what Jarvis did in the background, and the friends'. New chat sits beside them.
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrefChoice(
                listOf(TAB_JARVIS to "Jarvis", TAB_CHATS to "Chats", TAB_ACTIVITY to if (activityNew) "Activity •" else "Activity", TAB_PEOPLE to if (friendsNew) "People •" else "People"),
                tab, Modifier.weight(1f),
            ) { tab = it; searching = false; if (it == TAB_JARVIS) vm.showChats = false }
            NewChatIconButton { tab = TAB_JARVIS; searching = false; vm.newChat() }
        }
        if (needsAttention) {
            FlowRow(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                MemoryChip(vm, settings)
                keyProblems.forEach { (text, kind) -> Chip(text, kind) }
            }
        }
        JournalAskCard(vm)
        if (showSetup) SetupStrip(vm)
        Spacer(Modifier.padding(bottom = 6.dp))
    }) {

        if (tab == TAB_PEOPLE) {
            Box(Modifier.weight(1f)) { PeoplePane(vm, openPeople) { openPeople = it } }
            return@TopBarFrame
        }

        if (searching) {
            Box(Modifier.weight(1f)) {
                SearchPane(vm, query, { query = it }) { id ->
                    // 22/5.5: a hit opens the thread it is in.
                    searching = false; query = ""
                    when (chats.thread(id)?.kind) {
                        ThreadKind.CONTACT, ThreadKind.GEMINI -> { tab = TAB_PEOPLE; openPeople = id }
                        ThreadKind.ACTIVITY -> tab = TAB_ACTIVITY
                        null -> {}
                        else -> { tab = TAB_JARVIS; vm.openChat(id) }
                    }
                }
            }
            return@TopBarFrame
        }

        if (tab == TAB_CHATS) {
            Box(Modifier.weight(1f)) { ChatsList(vm, threads) { confirmDelete = it } }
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
                    item {
                        Text(
                            if (tab == TAB_ACTIVITY) "Nothing yet. What Jarvis does on its own (a plan, a check, staying quiet, a hand-off) is listed here." else "Tell me what is on your mind, or ask what is on today.",
                            color = Ui.Muted, modifier = Modifier.padding(8.dp),
                        )
                    }
                }
                items(entries, key = { it.key }) { e -> ChatEntryView(vm, e) }
            }
        }

        // The message bar is one piece of the kit, shared with Today (09/3.1). Activity is not a chat: nothing is typed there.
        if (tab != TAB_ACTIVITY) MessageBar(vm)
    }

    menuNote?.let { note ->
        AlertDialog(
            onDismissRequest = { menuNote = null },
            text = { Text(note) },
            confirmButton = { AppButton("OK", ButtonKind.Text) { menuNote = null } },
        )
    }

    confirmDelete?.let { id ->
        val title = chats.thread(id)?.title?.ifBlank { null } ?: "this chat"
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete this chat?") },
            text = { Text("\u201C${title.take(60)}\u201D and everything said in it is deleted from this phone. What memory already has is not touched. This can't be undone.") },
            confirmButton = { AppButton("Delete", ButtonKind.Danger) { confirmDelete = null; vm.deleteChat(id) } },
            dismissButton = { AppButton("Cancel", ButtonKind.Text) { confirmDelete = null } },
        )
    }

    vm.pendingConfirm?.let { ask ->
        AlertDialog(
            onDismissRequest = { vm.answerConfirm(false) },
            title = { Text("Change a lot of memory?") },
            text = { SelectionContainer { Text("Jarvis wants to run this on your memory. It deletes or changes many things at once.\n\n" + ask.statement.take(500)) } },
            confirmButton = { AppButton("Allow", ButtonKind.Done) { vm.answerConfirm(true) } },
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
    val providers = if (settings.powerful) dev.freellm.Provider.entries else listOf(dev.freellm.Provider.GEMINI)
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
            if (settings.skillAdded) Chip("Memory: connected elsewhere ›", ChipKind.Neutral, setup) else Chip("Memory: off, set up ›", ChipKind.Warn, setup)
    }
}

/**
 * 10/6.1: a message the model read as a journal entry is not written until the person says how: Private, Normal, or Not a journal (kept as a note for Gemini). Nothing is guessed, and who may
 * read it is the person's choice.
 */
@Composable
private fun JournalAskCard(vm: JarvisViewModel) {
    val ask = vm.jarvis.memory.journalAsk.observe() ?: return
    Block("Is this a journal entry?", Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Text(ask.text.take(140), fontSize = 13.sp, color = Ui.Muted, maxLines = 3)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton("Private", ButtonKind.Primary) { vm.answerJournal(com.kbhatiya999.jarvis.core.memory.JournalChoice.PRIVATE) }
            AppButton("Normal", ButtonKind.Secondary) { vm.answerJournal(com.kbhatiya999.jarvis.core.memory.JournalChoice.NORMAL) }
        }
        AppButton("Not a journal: just keep it", ButtonKind.Text) { vm.answerJournal(com.kbhatiya999.jarvis.core.memory.JournalChoice.NOT_A_JOURNAL) }
    }
}

// ---- the setup strip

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
        AppButton("Continue", ButtonKind.Open) { vm.open("setup") }
    }
}

// ---- messages

private const val TAB_JARVIS = "jarvis"
private const val TAB_CHATS = "chats"
private const val TAB_ACTIVITY = "activity"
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
private fun shownAlways(m: Message) = m.isDecision && Chats.isNotice(m.role, m.text)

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

/** The friends' chats (22/5.5: each is a CONTACT thread; the Gemini app's reports are one more): a list, then one chat with its own box that sends straight to that friend's Jarvis. */
@Composable
private fun PeoplePane(vm: JarvisViewModel, open: String?, setOpen: (String?) -> Unit) {
    val chats = vm.jarvis.chats
    val threads = chats.threads.observe()
    val contacts = vm.jarvis.contacts.contacts.observe()
    val thread = open?.let { chats.thread(it) }
    if (open == null || thread == null) {
        val gemini = threads.firstOrNull { it.kind == ThreadKind.GEMINI }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (contacts.isEmpty() && gemini == null) item { Text("No friends yet. Add their Jarvis under Settings, Contacts.", color = Ui.Muted, modifier = Modifier.padding(8.dp)) }
            items(contacts.filter { !vm.jarvis.bridge.isBridge(it.address) }, key = { it.address }) { c ->
                val id = ThreadIds.contact(c.name)
                val t = threads.firstOrNull { it.id == id }
                val last = remember(t?.lastAt) { t?.let { chats.linesOf(id).lastOrNull()?.text } }
                AppCard(onClick = { setOpen(id) }) {
                    Text((if (t?.unread == true) "• " else "") + c.name, fontWeight = FontWeight.Bold)
                    Text(last ?: "No messages yet.", color = Ui.Muted, fontSize = 12.sp, maxLines = 2)
                }
            }
            if (gemini != null) item(key = "gemini") {
                val last = remember(gemini.lastAt) { chats.linesOf(gemini.id).lastOrNull()?.text }
                AppCard(onClick = { setOpen(gemini.id) }) {
                    Text((if (gemini.unread) "• " else "") + "Gemini app", fontWeight = FontWeight.Bold)
                    Text(last ?: "No reports yet.", color = Ui.Muted, fontSize = 12.sp, maxLines = 2)
                }
            }
        }
        return
    }
    var input by remember(open) { mutableStateOf("") }
    val lines = chats.messagesOf(open).observe()
    val name = thread.contact ?: thread.title
    val canSend = thread.kind == ThreadKind.CONTACT
    LaunchedEffect(open) { chats.markRead(open) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            AppButton("‹ People", ButtonKind.Text) { setOpen(null) }
            Text(if (thread.kind == ThreadKind.GEMINI) "Gemini app" else name, fontWeight = FontWeight.Bold)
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
        if (canSend) Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, placeholder = { Text("Message $name's Jarvis") }, modifier = Modifier.weight(1f), maxLines = 4)
            Spacer(Modifier.padding(4.dp))
            AppButton("Send", ButtonKind.Primary, enabled = input.isNotBlank()) { vm.sendToFriend(name, input); input = "" }
        }
    }
}

/**
 * 22/5.1: the list of chats with Jarvis, most recent first (a talk or a typed chat; the friends' are under People and what Jarvis did on its own under Activity): the kind, the title (the first thing
 * said), when, the last line and a dot while a reply is unread. A row opens it; Delete removes it after asking. Only the rows on screen read their last line.
 */
@Composable
private fun ChatsList(vm: JarvisViewModel, threads: List<ChatThread>, onDelete: (String) -> Unit) {
    val chats = vm.jarvis.chats
    val clock = vm.jarvis.agent.clock
    val mine = threads.filter { it.kind == ThreadKind.VOICE || it.kind == ThreadKind.TYPED }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (mine.isEmpty()) item { Text("No chats yet. Tell me what is on your mind: each talk, and each time you type after a while, is a chat of its own.", color = Ui.Muted, modifier = Modifier.padding(8.dp)) }
        items(mine, key = { it.id }) { t ->
            val last = remember(t.lastAt) { chats.linesOf(t.id).lastOrNull { (it.role == Message.USER || it.role == Message.JARVIS) && it.text.isNotBlank() }?.text.orEmpty() }
            AppCard(onClick = { vm.openChat(t.id) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThreadKindIcon(t.kind)
                    Text(
                        t.title.ifBlank { last.ifBlank { "Jarvis spoke first" } }, fontWeight = FontWeight.Bold, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    if (t.unread) Text("•", color = Ui.Accent, fontSize = 20.sp)
                    Text(clock.describe(t.lastAt), color = Ui.Muted, fontSize = 11.sp)
                }
                if (last.isNotBlank()) Text(last, color = Ui.Muted, fontSize = 12.sp, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { AppButton("Delete", ButtonKind.Text) { onDelete(t.id) } }
            }
        }
    }
}

@Composable
private fun ChatItem(vm: JarvisViewModel, m: Message) {
    when {
        m.isHandOff -> Text("Queued for the next hand-off.", color = Ui.Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 6.dp)) // 36/2.1 old hand-off cards: no prompt, no buttons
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
 * The phone's own word search, over memory's titles, what Jarvis knows now, the chats and words still waiting to be sent: instant, offline,
 * forgiving of typos and half words. The model uses the same search (search_here).
 */
@Composable
private fun SearchPane(vm: JarvisViewModel, query: String, onQuery: (String) -> Unit, openThread: (String) -> Unit) {
    val memory = vm.jarvis.memory
    val catalogue = memory.catalogue.observe()
    memory.workingSet.observe()
    val threads = vm.jarvis.chats.threads.observe()
    LaunchedEffect(Unit) { memory.refreshCatalogueIfStale() }
    val hits = remember(query, catalogue, threads) { if (query.isBlank()) emptyList() else memory.searchHere(query, limit = 25) }
    // 37/2.1 the search box and what it covers are one block, the hits another
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Block("Search") {
                OutlinedTextField(
                    value = query, onValueChange = onQuery, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search memory and chats on this phone") },
                )
                Text(
                    if (catalogue.items.isEmpty()) "Memory's titles are not on this phone yet: they are read with what Jarvis knows (needs the memory connection)."
                    else "${catalogue.items.size} items of memory, read ${vm.jarvis.agent.clock.describe(catalogue.readAt)}, plus your chats.",
                    fontSize = 12.sp, color = Ui.Muted,
                )
            }
        }
        if (query.isNotBlank()) item {
            if (hits.isEmpty()) Block("Results") { Text("Nothing here matches. Ask Jarvis: it can search the whole memory.", color = Ui.Muted) }
            else Group("Results") {
                hits.forEachIndexed { i, h ->
                    // 22/5.5: a line of a chat opens the chat it is in.
                    val thread = if (h.doc.kind == "chat") vm.jarvis.chats.threadOfHit(h.doc.id) else null
                    PrefRow(
                        com.kbhatiya999.jarvis.core.memory.local.LocalSearch.line(h.doc, vm.jarvis.agent.clock::describe),
                        onClick = if (thread != null) ({ openThread(thread) }) else null, last = i == hits.lastIndex,
                    )
                }
            }
        }
    }
}
