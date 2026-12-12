package com.kbhatiya999.jarvis

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.persona.PersonaGifPurpose
import com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry
import com.kbhatiya999.jarvis.core.memory.AskWindows
import com.kbhatiya999.jarvis.core.memory.Candidate
import com.kbhatiya999.jarvis.core.memory.DayMode
import com.kbhatiya999.jarvis.core.memory.GtdContext
import com.kbhatiya999.jarvis.core.memory.LaterChoices
import com.kbhatiya999.jarvis.core.memory.NowPicker
import kotlinx.coroutines.launch

/**
 * Plan 66 (`66/1.1`): Official GTD Daily Execution View:
 * 1) Hard Landscape (Calendar): anchors, free window, fixed Appointments & hard cutoffs, AskWindow status, and post-wake DayMode selector.
 * 2) Next Actions: context-filtered (`@desk`, `@home`, `@calls`, `@anywhere`) primary action + alternates, collapsible Checklists, Waiting For jump, and Overdue nudges counter.
 * 3) Rapid Capture bar (text or voice).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NowScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    memory.workingSet.observe()
    memory.catalogue.observe()
    memory.changes.entries.observe()
    memory.blockedNowIds.observe()
    memory.queue.failed.observe()
    memory.settings.live()
    val context = LocalContext.current
    val activePlugin = memory.settings.activePersonaPlugin()
    var heroGifTick by remember { mutableStateOf(0) }
    var celebrateDoneTick by remember { mutableStateOf(0) }
    val queueView = memory.queueView()
    val showSignedOutBanner = memory.isMemorySignedOut() && queueView.count >= 1

    var note by remember { mutableStateOf<String?>(null) }
    var gtdFilter by rememberSaveable { mutableStateOf(GtdContext.ALL) }
    var tick by remember { mutableStateOf(0) }
    var showMore by remember { mutableStateOf(false) }
    var showRoutines by remember { mutableStateOf(false) }
    var blocking by remember { mutableStateOf<NowPicker.ActionPick?>(null) }
    var blockerText by remember { mutableStateOf("") }

    val state = remember(
        tick,
        gtdFilter,
        memory.currentWorkingSet(),
        memory.blockedNowIds.value,
        memory.changes.entries.observe(),
    ) { memory.nowState(gtdFilter) }

    blocking?.let { item ->
        AlertDialog(
            onDismissRequest = { blocking = null; blockerText = "" },
            title = { Text("What's blocking it?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(item.title, fontSize = 14.sp, color = Ui.Muted)
                    OutlinedTextField(
                        value = blockerText,
                        onValueChange = { blockerText = it },
                        placeholder = { Text("e.g., waiting on dishes, missing PDF...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                AppButton("Save blocker", ButtonKind.Primary, enabled = blockerText.isNotBlank()) {
                    val reason = blockerText.trim()
                    blocking = null
                    blockerText = ""
                    memory.blockItem(item.id, item.title, reason) { note = it; tick++ }
                    tick++
                }
            },
            dismissButton = {
                AppButton("Cancel", ButtonKind.Text) { blocking = null; blockerText = "" }
            },
        )
    }

    Page(
        "Now",
        null,
        action = {
            AppButton("Read", ButtonKind.Text) {
                note = "Reading…"
                scope.launch {
                    val ok = memory.refreshWorkingSet() != null
                    note = if (ok) "Updated." else "Could not read right now."
                    tick++
                }
            }
            PersonaTopBarBadge(vm, "now")
            QuietIconButton(memory, clock::describe)
            SkillTopBarPill(vm)
            SettingsGearButton(settingsGearBadge(vm)) { vm.open("settings", "now") }
        },
        banner = if (showSignedOutBanner) ({ MemorySignedOutBanner(vm, originScreen = "now") }) else null,
        bottom = {
            Column {
                note?.let { Hint(it) }
                MessageBar(
                    vm,
                    "Capture a task, note, or blocker...",
                    onSend = { text -> note = "Capturing…"; vm.sendFromNow(text) { note = it; tick++ } },
                )
            }
        },
    ) {
        // ---- Stage Hero Banner & Celebration (Plan 75b #34)
        if (activePlugin.id != PersonaPluginRegistry.DEFAULT_ID) {
            Block(activePlugin.uiCopy?.nowBannerTag ?: activePlugin.displayName) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PersonaGifView(
                        plugin = activePlugin,
                        purpose = if (celebrateDoneTick > 0) PersonaGifPurpose.CELEBRATION_DONE else PersonaGifPurpose.RANDOM_STAGE,
                        shuffleTick = heroGifTick + celebrateDoneTick,
                        localGifFolderUri = memory.settings.personaGifFolder(activePlugin.id),
                        localPhotoFolderUri = memory.settings.personaPhotoFolder(activePlugin.id),
                        modifier = Modifier.width(104.dp).aspectRatio(4f / 5f).clip(RoundedCornerShape(10.dp)),
                    ) { heroGifTick++ }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Chip("VIP Super Coach → Jarvis", ChipKind.Neutral)
                        Text(
                            if (celebrateDoneTick > 0) "Standing Ovation — task completed!"
                            else (activePlugin.uiCopy?.motto?.ifBlank { activePlugin.subtitle } ?: activePlugin.subtitle),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (celebrateDoneTick > 0) Ui.Ok else Ui.Text,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            AppButton("Play MJ Quote", ButtonKind.Primary, compact = true) {
                                val (sMs, eMs) = memory.settings.personaAudioTrim(activePlugin.id)
                                PersonaAudioVault.playNextOrSpeak(
                                    context,
                                    activePlugin.id,
                                    activePlugin.audio,
                                    memory.settings.personaAudioFolder(activePlugin.id),
                                    sMs,
                                    eMs,
                                ) {}
                            }
                            if (celebrateDoneTick > 0) {
                                AppButton("Done", ButtonKind.Text, compact = true) { celebrateDoneTick = 0 }
                            } else {
                                AppButton("Stage alert", ButtonKind.Open, compact = true) {
                                    context.startActivity(
                                        FullScreenPersonaAlertActivity.intent(
                                            context,
                                            PersonaGifPurpose.WAKE_GREETING,
                                            state.anchors.line,
                                            activePlugin.uiCopy?.motto ?: activePlugin.subtitle,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---- Block 1: Hard Landscape (Calendar)
        Block("Hard Landscape (Calendar)") {
            val hasTodayPlan = remember(tick, memory.currentWorkingSet(), memory.settings.live()) {
                memory.currentWorkingSet()?.deadlines?.any { it.horizon == "today" } == true || memory.effectiveAnchors().isNotEmpty()
            }
            val askStatus = remember(tick, memory.currentWorkingSet(), memory.settings.live()) {
                memory.askWindowStatus()
            }
            val dayModeUnset = remember(tick, memory.currentWorkingSet(), memory.settings.live()) {
                !memory.isDayModeConfirmedToday() && memory.afterMorningWake()
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(state.anchors.line, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                AppButton(if (hasTodayPlan) "Calendar" else "Set anchors", ButtonKind.Open, compact = true) {
                    vm.open("day-plan", "now")
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Chip(
                    askStatus.label,
                    when (askStatus.state) {
                        AskWindows.StatusState.ACTIVE -> ChipKind.Ok
                        AskWindows.StatusState.QUIET, AskWindows.StatusState.NONE -> ChipKind.Neutral
                    },
                    onClick = { vm.open("coaching-limits", "now") },
                )
                if (dayModeUnset) {
                    Text("Set Day Mode:", fontSize = 12.sp, color = Ui.Muted)
                }
            }
            if (dayModeUnset) {
                FlowRow(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DayMode.entries.forEach { mode ->
                        ChoiceChip(mode.label, selected = false) {
                            note = memory.setDayMode(mode)
                            tick++
                        }
                    }
                }
            }
            if (state.hardLandscape.isNotEmpty()) {
                BlockDivider()
                state.hardLandscape.take(3).forEachIndexed { idx, h ->
                    val timeLabel = h.atMs?.let { at ->
                        clock.describe(at) + (h.endMs?.takeIf { e -> e > at }?.let { e -> "–${memory.hhmmOf(e)}" } ?: "")
                    }
                    val sub = listOfNotNull(
                        h.code,
                        if (h.isAppointment) "Appointment" else "Hard cutoff",
                        timeLabel,
                    ).joinToString(" · ").ifBlank { null }
                    PrefRow(
                        title = if (h.visibility == "normal") h.title else "Private commitment",
                        subtitle = sub,
                        onClick = if (h.visibility == "normal" && !h.id.isNullOrBlank()) ({ vm.openItem(h.id!!, "now") }) else null,
                        last = idx == minOf(state.hardLandscape.size, 3) - 1,
                    )
                }
            }
            state.anchors.prereq?.let { p ->
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(p.label, fontSize = 13.sp, color = Ui.Accent, modifier = Modifier.weight(1f))
                    AppButton("Done", ButtonKind.Done, compact = true) {
                        p.readySource?.let { memory.ackReady(it) }
                        tick++
                        note = "Marked ready."
                    }
                }
            }
        }

        // ---- Block 2: Next Actions by Context + Checklists + Waiting For
        Block("Next Actions") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GtdContext.entries.forEach { ctx ->
                    ChoiceChip(ctx.label, gtdFilter == ctx) { gtdFilter = ctx }
                }
            }
            val primary = state.primary
            if (primary == null) {
                Text(state.clearLine, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Hint("Nothing fits right now. Enjoy the space or switch context above.")
            } else {
                NowActionCard(
                    vm = vm,
                    pick = primary,
                    onDone = {
                        scope.launch {
                            note = memory.tick(Candidate(primary.id, "deadline", primary.title, primary.dueMs, primary.visibility)).text
                            celebrateDoneTick++
                            tick++
                        }
                    },
                    onLater = { atMs ->
                        scope.launch {
                            note = memory.later(Candidate(primary.id, "deadline", primary.title, primary.dueMs, primary.visibility), atMs).text
                            tick++
                        }
                    },
                    onBlocked = { blocking = primary },
                    onSetFit = { fitVal ->
                        scope.launch {
                            note = memory.setItemFit(primary.id, fitVal).text
                            tick++
                        }
                    },
                )
            }

            if (state.alternates.isNotEmpty()) {
                BlockDivider()
                AppButton(
                    if (showMore) "Hide alternates" else "${state.alternates.size} more fit right now",
                    ButtonKind.Text,
                    compact = true,
                ) { showMore = !showMore }
                if (showMore) {
                    state.alternates.forEachIndexed { idx, alt ->
                        if (idx > 0) BlockDivider()
                        NowActionCard(
                            vm = vm,
                            pick = alt,
                            onDone = {
                                scope.launch {
                                    note = memory.tick(Candidate(alt.id, "deadline", alt.title, alt.dueMs, alt.visibility)).text
                                    tick++
                                }
                            },
                            onLater = { atMs ->
                                scope.launch {
                                    note = memory.later(Candidate(alt.id, "deadline", alt.title, alt.dueMs, alt.visibility), atMs).text
                                    tick++
                                }
                            },
                            onBlocked = { blocking = alt },
                            onSetFit = { fitVal ->
                                scope.launch {
                                    note = memory.setItemFit(alt.id, fitVal).text
                                    tick++
                                }
                            },
                        )
                    }
                }
            }

            if (state.routines.openCount > 0) {
                BlockDivider()
                AppButton(
                    if (showRoutines) "Hide checklists" else "Checklists (${state.routines.openCount} open)",
                    ButtonKind.Text,
                    compact = true,
                ) { showRoutines = !showRoutines }
                if (showRoutines) {
                    state.routines.routines.forEachIndexed { idx, r ->
                        val windowSub = r.winStart?.let { wsMin ->
                            val we = r.winEnd?.takeIf { it > wsMin }?.let { "–${com.kbhatiya999.jarvis.core.memory.LivingDay.hhmm(it.toInt())}" }.orEmpty()
                            "${com.kbhatiya999.jarvis.core.memory.LivingDay.hhmm(wsMin.toInt())}$we"
                        } ?: r.timeAnchor?.takeIf { it.isNotBlank() }
                        val sub = listOfNotNull(windowSub, if (r.essential) "Essential" else null)
                            .joinToString(" · ")
                            .ifEmpty { null }
                        PrefRow(
                            r.title,
                            sub,
                            onClick = { vm.openItem(r.id, "now") },
                            last = idx == state.routines.routines.lastIndex,
                            leading = {
                                TickBox(r.reported == "done", "Mark ${r.title} done") {
                                    scope.launch {
                                        note = memory.tick(Candidate(r.id, "routine", r.title, null, r.visibility)).text
                                        tick++
                                    }
                                }
                            },
                        )
                    }
                }
            }

            if (state.waitingForCount > 0) {
                BlockDivider()
                AppButton(
                    "Waiting For (${state.waitingForCount}) · Review",
                    ButtonKind.Text,
                    compact = true,
                ) { vm.open("review", "now") }
            }

            if (state.overdueNudgesCount > 0) {
                BlockDivider()
                AppButton(
                    "Overdue nudges (${state.overdueNudgesCount}) · Review",
                    ButtonKind.Text,
                    compact = true,
                ) { vm.open("review", "now") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NowActionCard(
    vm: JarvisViewModel,
    pick: NowPicker.ActionPick,
    onDone: () -> Unit,
    onLater: (Long) -> Unit,
    onBlocked: () -> Unit,
    onSetFit: (String) -> Unit,
) {
    var laterMenu by remember { mutableStateOf(false) }
    val choices = LaterChoices.choices(vm.jarvis.agent.clock)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().clickable { vm.openItem(pick.id, "now") },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val ctxPrefix = pick.fit?.takeIf { it.isNotBlank() }?.let { "@${it.lowercase()} · " }.orEmpty()
            Text(ctxPrefix + pick.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            pick.tip?.let { Hint(it) }
            pick.dueLine?.takeIf { it != pick.tip }?.let { Hint(it) }
            pick.nextNudgeMs?.let { Hint("Nudge: ${vm.jarvis.agent.clock.describe(it)}") }
        }
        if (pick.fit.isNullOrBlank()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("desk" to "@desk", "home" to "@home", "calls" to "@calls", "anywhere" to "@anywhere").forEach { (fitValue, fitLabel) ->
                    Chip(fitLabel, ChipKind.Neutral) { onSetFit(fitValue) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AppButton("Done", ButtonKind.Done, compact = true, onClick = onDone)
            Box {
                AppButton("Later", ButtonKind.Secondary, compact = true) { laterMenu = true }
                DropdownMenu(expanded = laterMenu, onDismissRequest = { laterMenu = false }) {
                    choices.forEach { c ->
                        DropdownMenuItem(text = { Text(c.label) }, onClick = { laterMenu = false; onLater(c.atMs) })
                    }
                }
            }
            AppButton("Blocked", ButtonKind.Text, compact = true, onClick = onBlocked)
        }
    }
}
