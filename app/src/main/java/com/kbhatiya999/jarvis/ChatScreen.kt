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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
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
import com.kbhatiya999.jarvis.core.memory.SetupStepId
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
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    // 24/2.1 What a menu action answers (it used to be thrown away), shown once in a dialog.
    var menuNote by remember { mutableStateOf<String?>(null) }
    val menuScope = androidx.compose.runtime.rememberCoroutineScope()
    // 22/5.3: only the thread that is open is watched and folded; what is shown is the chat the owner opened, or the current one (an open talk, or typed within the last 30 minutes), or an empty new one.
    val shown = vm.viewing?.takeIf { chats.thread(it) != null } ?: chats.peekTyped()
    val watched = when (tab) {
        TAB_JARVIS -> if (vm.showChats) null else shown
        else -> null
    }
    val noLines = remember { Watchable<List<Message>>(emptyList()) }
    val messages = (watched?.let { chats.messagesOf(it) } ?: noLines).observe()
    val entries = remember(messages) { foldChat(messages) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    // The thread that is open is read, and a line that arrives in it is not unread.
    val openId = if (tab == TAB_JARVIS) watched else null
    DisposableEffect(openId) {
        chats.openThread = openId
        openId?.let { chats.markRead(it) }
        onDispose { chats.openThread = null }
    }
    val settings = vm.jarvis.memory.settings
    settings.live()
    settings.changes.observe()
    val activeSwitch = rememberActiveSwitch(vm)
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
    TopBarFrame(bar = {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, end = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Jarvis", color = Ui.Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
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
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                PersonaTopBarBadge(vm, null)
                if (tab == TAB_JARVIS || tab == TAB_CHATS) SearchIconButton(searching) { searching = !searching; query = "" }
                ActiveIconButton(activeSwitch.mode) { activeSwitch.cycle() }
                QuietIconButton(memory, clock::describe)
                SkillTopBarPill(vm)
                SettingsGearButton(settingsGearBadge(vm)) { vm.open("settings") }
            }
            OverflowMenu { close ->
                if (tab == TAB_JARVIS && !vm.showChats && shown != null && chats.isKept(shown)) MenuItem("Delete this chat") { close(); confirmDelete = shown }
                MenuItem("Journal") { close(); vm.open("journal") }
                MenuItem("Help") { close(); vm.open("help") }
                MenuDivider()
                MenuItem("Settings") { close(); vm.go("settings") }
            }
        }
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrefChoice(
                listOf(TAB_JARVIS to "Jarvis", TAB_CHATS to "Chats"),
                tab, Modifier.weight(1f),
            ) { tab = it; searching = false; if (it == TAB_JARVIS) vm.showChats = false }
            NewChatIconButton { tab = TAB_JARVIS; searching = false; vm.newChat() }
        }
        Spacer(Modifier.padding(bottom = 6.dp))
    }) {

        if (searching) {
            Box(Modifier.weight(1f)) {
                SearchPane(vm, query, { query = it }) { id ->
                    // 22/5.5: a hit opens the thread it is in.
                    searching = false; query = ""
                    when (chats.thread(id)?.kind) {
                        ThreadKind.ACTIVITY, ThreadKind.CONTACT, ThreadKind.GEMINI, null -> {}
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

        // 69/2 Pinned high-attention banner when Memory / Neo4j auth is signed out, expired, or disconnected.
        if (memory.isMemorySignedOut()) {
            MemorySignedOutBanner(vm, originScreen = null)
        }

        val activePlugin = settings.live().activePersonaPlugin()
        var stageStripExpanded by androidx.compose.runtime.saveable.rememberSaveable(activePlugin.id) { mutableStateOf(true) }
        var stageGifTick by remember { mutableIntStateOf(0) }
        var dismissedCelebId by remember { mutableStateOf<Long?>(null) }
        if (activePlugin.id != com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID) {
            AppCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), tone = CardTone.Highlight) {
                Row(
                    Modifier.fillMaxWidth().clickable { stageStripExpanded = !stageStripExpanded },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(activePlugin.badgeLabel ?: activePlugin.displayName, fontWeight = FontWeight.Bold, color = Ui.Accent, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(if (stageStripExpanded) "▾ Hide stage" else "▸ Show stage", color = Ui.Muted, fontSize = 12.sp)
                }
                if (stageStripExpanded) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PersonaGifView(
                            plugin = activePlugin,
                            purpose = com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose.RANDOM_STAGE,
                            shuffleTick = stageGifTick,
                            localGifFolderUri = settings.personaGifFolder(activePlugin.id),
                            localPhotoFolderUri = settings.personaPhotoFolder(activePlugin.id),
                            modifier = Modifier.width(64.dp).aspectRatio(4f / 5f).clip(RoundedCornerShape(8.dp)),
                        ) { stageGifTick++ }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                activePlugin.uiCopy?.motto?.ifBlank { activePlugin.subtitle } ?: activePlugin.subtitle,
                                fontSize = 12.sp,
                                color = Ui.Text,
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                AppButton("Play MJ Quote", ButtonKind.Primary, compact = true) {
                                    val (sMs, eMs) = settings.personaAudioTrim(activePlugin.id)
                                    PersonaAudioVault.playNextOrSpeak(
                                        context,
                                        activePlugin.id,
                                        activePlugin.audio,
                                        settings.personaAudioFolder(activePlugin.id),
                                        sMs,
                                        eMs,
                                    ) {}
                                }
                                AppButton("Shuffle GIF", ButtonKind.Secondary, compact = true) { stageGifTick++ }
                            }
                        }
                    }
                }
                if (vm.asking || vm.listening) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        }

        val lastJarvis = messages.lastOrNull { it.role == Message.JARVIS }
        val showCeleb = activePlugin.id != com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID &&
            lastJarvis != null &&
            lastJarvis.id != dismissedCelebId &&
            listOf("done", "completed", "saved", "moonwalk", "magic").any { it in lastJarvis.text.lowercase() }
        if (showCeleb && lastJarvis != null) {
            AppCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PersonaGifView(
                        plugin = activePlugin,
                        purpose = com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose.CELEBRATION_DONE,
                        shuffleTick = stageGifTick,
                        localGifFolderUri = settings.personaGifFolder(activePlugin.id),
                        localPhotoFolderUri = settings.personaPhotoFolder(activePlugin.id),
                        modifier = Modifier.width(56.dp).height(42.dp).clip(RoundedCornerShape(8.dp)),
                    )
                    Text("Stage Celebration!", fontWeight = FontWeight.SemiBold, color = Ui.Ok, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    AppButton("Dismiss", ButtonKind.Text, compact = true) { dismissedCelebId = lastJarvis.id }
                }
            }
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
                            "Tell me what is on your mind, or capture a task.",
                            color = Ui.Muted, modifier = Modifier.padding(8.dp),
                        )
                    }
                }
                items(entries, key = { it.key }) { e -> ChatEntryView(vm, e) }
            }
        }

        if (activePlugin.id != com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ChoiceChip("Filter my tasks (MJ 5-Lens)", selected = false) {
                    vm.sendText("Filter my tasks today using the 5 MJ lenses.")
                }
                ChoiceChip("Stage pep talk", selected = false) {
                    vm.sendText("Give me a crisp stage pep talk for my top focus right now.")
                }
                ChoiceChip("Man in the Mirror check-in", selected = false) {
                    vm.sendText("Run a quick Man in the Mirror accountability check-in.")
                }
                ChoiceChip("Play MJ quote", selected = false) {
                    val (sMs, eMs) = settings.personaAudioTrim(activePlugin.id)
                    PersonaAudioVault.playNextOrSpeak(
                        context,
                        activePlugin.id,
                        activePlugin.audio,
                        settings.personaAudioFolder(activePlugin.id),
                        sMs,
                        eMs,
                    ) {}
                }
            }
        }

        // The message bar is one piece of the kit, shared with Now.
        MessageBar(vm)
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

private const val TAB_JARVIS = "jarvis"
private const val TAB_CHATS = "chats"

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

/**
 * 22/5.1: the list of chats with Jarvis, most recent first (a talk or a typed chat; what Jarvis did on its own is under Activity): the kind, the title (the first thing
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
            val activePersona = vm.jarvis.memory.settings.activePersonaPlugin()
            val showHandoff = !m.fromUser &&
                activePersona.id != com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.DEFAULT_ID &&
                (m.text.length > 60 || "jarvis" in m.text.lowercase())
            val mod = Modifier
                .widthIn(max = 316.dp)
                .background(if (m.fromUser) Ui.Accent else Ui.Surface2, RoundedCornerShape(14.dp))
                .padding(12.dp, 8.dp)
            if (m.fromUser) {
                Text(m.text, color = Ui.OnAccent, modifier = mod)
            } else {
                Column(mod, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (showHandoff) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Chip("VIP Super Coach → Jarvis", ChipKind.Warn)
                            HorizontalDivider(color = Ui.Accent, modifier = Modifier.weight(1f))
                        }
                    }
                    Text(formatChatMarkdown(m.text), color = Ui.Text)
                }
            }
        }
    }
}

private fun formatChatMarkdown(text: String): AnnotatedString = buildAnnotatedString {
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
