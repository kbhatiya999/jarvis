package com.kbhatiya999.jarvis.living

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.kbhatiya999.jarvis.ActiveModeService
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.observe
import kotlinx.coroutines.delay

/** 84/3.1 (lane 2) Coach: typed chat and voice, inline triage and the weekly review. */
@Composable
fun CoachPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val look = LocalLook.current
    val shell = vm.jarvis.app.shell
    val settings = vm.jarvis.app.choices.live()
    val chats = vm.jarvis.chats
    val threads = chats.threads.observe()
    val shown = vm.viewing?.takeIf { chats.thread(it) != null } ?: chats.peekTyped()
    val watched = if (vm.showChats) null else shown
    val noLines = remember { Watchable<List<Message>>(emptyList()) }
    val messages = (watched?.let { chats.messagesOf(it) } ?: noLines).observe()
    val entries = remember(messages) { foldCoachMessages(messages) }
    val assistantName = look.name
    val activePlugin = settings.activePersonaPlugin()
    val personaOn = activePlugin.id != PersonaPluginRegistry.DEFAULT_ID
    val step = shell.working.observe()
    val rant = shell.rantState.observe()

    var input by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    var waited by remember { mutableIntStateOf(0) }

    val listState = rememberLazyListState()
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.talkNow()
    }
    val rantPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.toggleRantMode()
    }

    LaunchedEffect(vm.listening) {
        if (vm.listening) host.react(Cue.LISTENING)
    }

    LaunchedEffect(vm.asking) {
        waited = 0
        while (vm.asking) {
            delay(1000)
            waited += 1
        }
    }

    val openId = if (vm.showChats) null else watched
    DisposableEffect(openId) {
        chats.openThread = openId
        openId?.let { chats.markRead(it) }
        onDispose { chats.openThread = null }
    }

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

    val statusNeedsKeys = !vm.showChats && !vm.asking &&
        com.kbhatiya999.jarvis.domain.KeyError.needsKeyScreen(vm.statusKind)
    val subtitle = when {
        vm.showChats -> "Previous talks and typed chats"
        vm.asking -> (step ?: "Working on it…") + if (waited >= 3) " · $waited s" else ""
        statusNeedsKeys -> com.kbhatiya999.jarvis.domain.NeedsYou.TALK_STOPPED_FULL
        vm.status.isNotBlank() -> vm.status
        else -> "Typed or spoken"
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LivingHeader("Coach", subtitle) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (vm.asking) LivingButton("Stop") { vm.stopAsking() }
                LivingButton("Back") { if (vm.showChats) vm.showChats = false else host.back() }
                if (!vm.showChats) LivingButton("Chats") { vm.showChats = true }
                LivingButton("New") { vm.newChat() }
            }
        }
        if (statusNeedsKeys) {
            LivingButtons {
                LivingButton(com.kbhatiya999.jarvis.domain.NeedsYou.ACTION_TYPE_REMINDER, primary = true, tone = LivingTone.GO) {
                    Redraw.requestTypeReminder()
                    host.open(LivingRoute.Home)
                }
                SmallQuietAction(com.kbhatiya999.jarvis.domain.NeedsYou.ACTION_MORE) { vm.open("accounts", vm.screen) }
                SmallQuietAction(com.kbhatiya999.jarvis.domain.HeavyMoment.HELP_NOW_LABEL) {
                    com.kbhatiya999.jarvis.HeavyMomentStore.openHelpNow()
                }
            }
        }

        PlainActionCard(vm)
        PlainResultUndoCard(vm)

        vm.pendingConfirm?.let { ask ->
            CoachPendingConfirmCard(
                statement = ask.statement.take(500),
                onAllow = { vm.answerConfirm(true) },
                onDeny = { vm.answerConfirm(false) },
            )
        }

        confirmDelete?.let { id ->
            val title = chats.thread(id)?.title?.ifBlank { null } ?: "this chat"
            CoachDeleteConfirmCard(
                title = title,
                onConfirm = {
                    confirmDelete = null
                    vm.deleteChat(id)
                },
                onCancel = { confirmDelete = null },
            )
        }

        if (vm.showChats) {
            CoachChatsList(
                vm = vm,
                threads = threads,
                onDeleteRequest = { confirmDelete = it },
                modifier = Modifier.weight(1f),
            )
            return@Column
        }

        val hub = host.reads.hub()
        val inboxCount = hub.firstOrNull { it.kind == ListKind.INBOX }?.count ?: 0
        val reviewDetail = hub.firstOrNull { it.kind == ListKind.REVIEW }?.detail

        if (inboxCount > 0) {
            LivingCard {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "$inboxCount in your inbox. Sort them?",
                        style = LivingType.body,
                        color = look.text,
                        modifier = Modifier.weight(1f),
                    )
                    // 92/3.24 open the v2 In-Tray whose item count inboxCount matches
                    LivingButton("Sort") { host.open(LivingRoute.InTray) }
                }
            }
        }

        LivingCard(onClick = { host.open(LivingRoute.List(ListKind.REVIEW)) }) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Weekly review",
                        style = LivingType.body.copy(fontWeight = FontWeight.Medium),
                        color = look.text,
                    )
                    if (!reviewDetail.isNullOrBlank()) {
                        Text(reviewDetail, style = LivingType.small, color = look.muted)
                    }
                }
                LivingButton("Open") { host.open(LivingRoute.List(ListKind.REVIEW)) }
            }
        }

        DisableSelection {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (entries.isEmpty()) {
                    item { CoachYouCanSayCard { hint -> input = hint } }
                }
                items(entries, key = { it.key }) { entry ->
                    CoachEntryView(entry, assistantName)
                }
            }
        }

        if (rant.active || vm.listening || vm.connected || ActiveModeService.awake) {
            LivingCard {
                if (rant.active) {
                    Text(
                        "Rant Mode · ${rant.segments} seg · ${rant.chars} ch (silent)",
                        style = LivingType.small,
                        color = look.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    LivingButtons {
                        LivingButton("Pause") { vm.toggleRantMode() }
                        LivingButton("Finish & Process", primary = true) { vm.finishRant() }
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        LivingButton("Rant Mode (No Interrupt)") {
                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            if (granted || ActiveModeService.awake) vm.toggleRantMode() else rantPermission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                        rant.statusNote?.let { msg ->
                            Text(
                                msg,
                                style = LivingType.small,
                                color = look.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        } else {
            rant.statusNote?.let { msg ->
                Text(
                    msg,
                    style = LivingType.small,
                    color = look.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }

        LivingCard {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    if (input.isEmpty()) {
                        Text(
                            "Message $assistantName",
                            style = LivingType.body,
                            color = look.muted,
                        )
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        textStyle = LivingType.body.copy(color = look.text),
                        cursorBrush = SolidColor(look.accent),
                        maxLines = 5,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Sentences,
                            imeAction = ImeAction.Default,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onPreviewKeyEvent { e ->
                                if (e.type == KeyEventType.KeyDown && e.key == Key.Enter && e.isCtrlPressed && input.isNotBlank()) {
                                    val said = input
                                    if (com.kbhatiya999.jarvis.HeavyMomentStore.triggerIfHeavy(
                                            context = context,
                                            rawWords = said,
                                            onContinue = { continued ->
                                                vm.sendText(continued)
                                                input = ""
                                            },
                                        )
                                    ) {
                                        true
                                    } else {
                                        vm.sendText(said)
                                        input = ""
                                        true
                                    }
                                } else {
                                    false
                                }
                            },
                    )
                }
                LivingButton("Send", primary = !vm.listening && input.isNotBlank()) {
                    val said = input
                    if (said.isNotBlank()) {
                        if (com.kbhatiya999.jarvis.HeavyMomentStore.triggerIfHeavy(
                                context = context,
                                rawWords = said,
                                onContinue = { continued ->
                                    vm.sendText(continued)
                                    input = ""
                                },
                            )
                        ) {
                            return@LivingButton
                        }
                        vm.sendText(said)
                        input = ""
                    }
                }
                LivingButton(if (vm.listening) "Stop" else "Talk", primary = vm.listening || input.isBlank()) {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    if (vm.listening) {
                        vm.toggleVoice()
                    } else if (granted) {
                        vm.talkNow()
                    } else {
                        micPermission.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            }
        }
    }
}
