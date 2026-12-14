package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.memory.ChecklistLines
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import java.util.Calendar

private enum class ListsChip { INBOX, NEXT, PROJECTS, WAITING, SOMEDAY, CHECKLISTS }

internal enum class NotThisStep { CHOICES, BLOCKED, MOVE }

/**
 * 86/1.4 Lists tab: scrollable chip row (Inbox with count, Next by default, Projects, Waiting, Someday, Checklists),
 * context-grouped Next actions (`desk`, `home`, `calls`, `anywhere`) with "Not this" (smaller, swap, blocked, move),
 * tickable Checklists with "Uncheck all", owner-action-only sync/question alerts, and a compact "More" block.
 */
@Composable
fun ExplorePane(host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    var selected by rememberSaveable { mutableStateOf(ListsChip.NEXT) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val stamp = LocalDataStamp.current
    var activeRow by remember { mutableStateOf<ListRow?>(null) }
    var notThisRow by remember { mutableStateOf<ListRow?>(null) }
    var fetchedBodies by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var bodiesLoaded by remember { mutableStateOf(false) }

    val inboxCount = remember(refreshTick, stamp) { host.reads.inboxCount() }
    val attention = remember(refreshTick, stamp) { host.reads.listsAttention() }
    val checklists = remember(refreshTick, stamp) { host.reads.checklists() }
    val checklistIds = remember(checklists) { checklists.map { it.id } }

    LaunchedEffect(selected, checklistIds, refreshTick) {
        if (selected == ListsChip.CHECKLISTS && checklistIds.isNotEmpty()) {
            bodiesLoaded = false
            val map = host.reads.fetchChecklistBodies(checklistIds)
            fetchedBodies = map
            bodiesLoaded = true
        }
    }

    val chips = remember(inboxCount) {
        listOf(
            ListsChip.INBOX to "Inbox ($inboxCount)",
            ListsChip.NEXT to "Next",
            ListsChip.PROJECTS to "Projects",
            ListsChip.WAITING to "Waiting",
            ListsChip.SOMEDAY to "Someday",
            ListsChip.CHECKLISTS to "Checklists",
        )
    }

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LazyRow(
            contentPadding = PaddingValues(start = 2.dp, end = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(chips, key = { it.first.name }) { (chip, label) ->
                LivingFilterChip(
                    label = label,
                    selected = selected == chip,
                    onClick = { selected = chip },
                )
            }
        }

        if (attention.any) {
            ListsAttentionCard(attention) { host.open(LivingRoute.Handover) }
        }

        when (selected) {
            ListsChip.INBOX -> {
                val page = remember(refreshTick, stamp) { host.reads.list(ListKind.INBOX) }
                val rows = page.sections.flatMap { it.rows }
                if (rows.isEmpty()) {
                    LivingCard {
                        Text(page.empty.ifBlank { "Inbox is clear." }, style = LivingType.body, color = look.muted)
                        LivingButtons {
                            LivingButton("Capture", tone = LivingTone.GO) { host.capture() }
                        }
                    }
                } else {
                    LivingCard {
                        rows.forEach { row ->
                            LivingRow(
                                title = row.title,
                                detail = if (stealth) null else row.detail,
                                trailing = row.trailing,
                                onClick = { activeRow = row },
                            )
                        }
                    }
                }
            }

            ListsChip.NEXT -> {
                val page = remember(refreshTick, stamp) { host.reads.list(ListKind.NEXT_ACTIONS) }
                val sections = page.sections.filter { it.rows.isNotEmpty() }
                if (sections.isEmpty()) {
                    LivingCard {
                        Text(page.empty.ifBlank { "No active next actions right now." }, style = LivingType.body, color = look.muted)
                        LivingButtons {
                            LivingButton("Capture", tone = LivingTone.GO) { host.capture() }
                        }
                    }
                } else {
                    sections.forEach { section ->
                        LivingCard {
                            section.title?.let { title ->
                                Text(
                                    title,
                                    style = LivingType.small.copy(fontWeight = FontWeight.Medium),
                                    color = look.accent,
                                    modifier = Modifier.padding(bottom = 4.dp),
                                )
                            }
                            section.rows.forEach { row ->
                                NextActionItemRow(
                                    row = row,
                                    stealth = stealth,
                                    onDone = {
                                        host.done(TaskRow(id = row.id, title = row.title, detail = row.detail))
                                        refreshTick++
                                    },
                                    onNotThis = { notThisRow = row },
                                    onOpen = { activeRow = row },
                                )
                            }
                        }
                    }
                }
            }

            ListsChip.PROJECTS -> {
                val projects = remember(refreshTick, stamp) { host.reads.projectsList() }
                if (projects.isEmpty()) {
                    LivingCard {
                        Text("No active projects right now.", style = LivingType.body, color = look.muted)
                        LivingButtons {
                            LivingButton("Areas", tone = LivingTone.MOVE) { host.open(LivingRoute.Areas) }
                        }
                    }
                } else {
                    LivingCard {
                        projects.forEach { row ->
                            LivingRow(
                                title = row.title,
                                detail = if (stealth) null else row.detail,
                                trailing = row.trailing,
                                onClick = { host.open(LivingRoute.Project(row.id)) },
                            )
                        }
                    }
                }
            }

            ListsChip.WAITING -> {
                val page = remember(refreshTick, stamp) { host.reads.list(ListKind.WAITING) }
                val rows = page.sections.flatMap { it.rows }
                if (rows.isEmpty()) {
                    LivingCard {
                        Text(page.empty.ifBlank { "Nothing you are waiting on." }, style = LivingType.body, color = look.muted)
                    }
                } else {
                    LivingCard {
                        rows.forEach { row ->
                            LivingRow(
                                title = row.title,
                                detail = if (stealth) null else row.detail,
                                trailing = row.trailing,
                                onClick = {
                                    if (row.opensProject) host.open(LivingRoute.Project(row.id))
                                    else activeRow = row
                                },
                            )
                        }
                    }
                }
            }

            ListsChip.SOMEDAY -> {
                val rows = remember(refreshTick, stamp) { host.reads.somedayItems() }
                if (rows.isEmpty()) {
                    LivingCard {
                        Text("Nothing parked in Someday.", style = LivingType.body, color = look.muted)
                    }
                } else {
                    LivingCard {
                        rows.forEach { row ->
                            LivingRow(
                                title = row.title,
                                detail = if (stealth) null else row.detail,
                                trailing = row.trailing,
                                onClick = {
                                    if (row.opensProject) host.open(LivingRoute.Project(row.id))
                                    else activeRow = row
                                },
                            )
                        }
                    }
                }
            }

            ListsChip.CHECKLISTS -> {
                if (checklists.isEmpty()) {
                    LivingCard {
                        Text("No checklists yet.", style = LivingType.body, color = look.muted)
                    }
                } else {
                    checklists.forEach { checklist ->
                        val body = fetchedBodies[checklist.id] ?: checklist.body
                        ChecklistCard(
                            checklist = checklist,
                            body = body,
                            loaded = bodiesLoaded,
                            stealth = stealth,
                            onToggle = { lineIdx ->
                                host.note(host.actions.toggleChecklistLine(checklist.id, lineIdx))
                                refreshTick++
                            },
                            onUncheckAll = {
                                host.note(host.actions.uncheckAllChecklist(checklist.id))
                                refreshTick++
                            },
                        )
                    }
                }
            }
        }

        // Compact More block keeping access to Journal, Weekly review, Reference notes, and Hand over
        LivingCard {
            Text("More", style = LivingType.small, color = look.muted)
            LivingButtons {
                LivingButton("Journal") { host.open(LivingRoute.Journal) }
                LivingButton("Weekly review") { host.open(LivingRoute.Review) }
                LivingButton("Reference notes") { host.open(LivingRoute.List(ListKind.REFERENCE)) }
                LivingButton("Hand over", tone = LivingTone.MOVE) { host.open(LivingRoute.Handover) }
            }
        }

        Spacer(Modifier.height(4.dp))
    }

    activeRow?.let { row ->
        ItemSheet(
            row = row,
            host = host,
            onUpdated = { refreshTick++ },
            onClose = { activeRow = null },
        )
    }

    notThisRow?.let { row ->
        NotThisSheet(
            row = row,
            host = host,
            onUpdated = { refreshTick++ },
            onClose = { notThisRow = null },
        )
    }
}

@Composable
private fun ListsAttentionCard(attention: ListsAttention, onOpenHandover: () -> Unit) {
    val look = LocalLook.current
    val parts = buildList {
        if (attention.signedOut || attention.authIssues.isNotEmpty()) add("Sign-in needed")
        if (attention.failedWrites > 0) add("${attention.failedWrites} failed sync${if (attention.failedWrites == 1) "" else "s"}")
        if (attention.needsAsking > 0) add("${attention.needsAsking} question${if (attention.needsAsking == 1) "" else "s"} for you")
        if (attention.skillWarning != null) add("Skill needs update")
    }
    if (parts.isEmpty()) return
    LivingCard(highlight = true) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Action needed", style = LivingType.small, color = look.warn)
                Text(parts.joinToString(" · "), style = LivingType.body, color = look.text)
            }
            LivingButton("Hand over", tone = LivingTone.MOVE, onClick = onOpenHandover)
        }
    }
}

@Composable
private fun NextActionItemRow(
    row: ListRow,
    stealth: Boolean,
    onDone: () -> Unit,
    onNotThis: () -> Unit,
    onOpen: () -> Unit,
) {
    val look = LocalLook.current
    Row(
        Modifier
            .fillMaxWidth()
            .pointed(row.id)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LivingTickCircle(
            onClickLabel = "Mark ${safe(row.title)} done",
            onClick = onDone,
        )
        Column(Modifier.weight(1f)) {
            Text(safe(row.title), style = LivingType.body, color = look.text)
            if (!stealth) {
                val sub = listOfNotNull(row.detail, row.trailing).joinToString(" · ")
                if (sub.isNotBlank()) Text(sub, style = LivingType.small, color = look.muted)
            }
        }
        LivingCompactButton("Not this", onClick = onNotThis)
    }
}

@Composable
private fun ChecklistCard(
    checklist: ChecklistRow,
    body: String?,
    loaded: Boolean,
    stealth: Boolean,
    onToggle: (Int) -> Unit,
    onUncheckAll: () -> Unit,
) {
    val look = LocalLook.current
    val items = remember(body) { ChecklistLines.parse(body) }
    val anyChecked = remember(items) { items.any { it.checked } }

    LivingCard {
        Text(
            safe(checklist.title),
            style = LivingType.body.copy(fontWeight = FontWeight.Medium),
            color = look.text,
        )
        if (!stealth && !checklist.home.isNullOrBlank()) {
            Text(checklist.home, style = LivingType.small, color = look.muted)
        }
        Spacer(Modifier.height(6.dp))
        when {
            stealth -> {
                Text("Checklist lines hidden in Stealth.", style = LivingType.small, color = look.muted)
            }
            body == null -> {
                Text(
                    if (loaded) "Open while online to load checklist lines." else "Loading checklist…",
                    style = LivingType.small,
                    color = look.muted,
                )
            }
            items.isEmpty() -> {
                Text("No checklist lines.", style = LivingType.small, color = look.muted)
            }
            else -> {
                items.forEach { item ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Checkbox) { onToggle(item.lineIndex) }
                            .padding(vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LivingCheckbox(
                            checked = item.checked,
                            onClickLabel = if (item.checked) "Uncheck ${item.text}" else "Check ${item.text}",
                            onClick = { onToggle(item.lineIndex) },
                        )
                        Text(
                            item.text,
                            style = LivingType.body.copy(
                                textDecoration = if (item.checked) TextDecoration.LineThrough else TextDecoration.None,
                            ),
                            color = if (item.checked) look.muted else look.text,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (anyChecked) {
                    LivingButtons {
                        LivingButton("Uncheck all", tone = LivingTone.MOVE, onClick = onUncheckAll)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotThisSheet(
    row: ListRow,
    host: LivingHost,
    onUpdated: () -> Unit,
    onClose: () -> Unit,
    stuck: Boolean = false,
) {
    val look = LocalLook.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var step by remember(row.id) { mutableStateOf(NotThisStep.CHOICES) }
    var blocker by remember(row.id) { mutableStateOf("") }
    var dateText by remember(row.id) { mutableStateOf(tomorrowIso()) }
    var error by remember(row.id) { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = look.sheet,
        contentColor = look.text,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(safe(row.title), style = LivingType.title, color = look.text)
            when (step) {
                NotThisStep.CHOICES -> {
                    Text(if (stuck) "Passed over three times: smaller, blocked or drop?" else "Not this right now?", style = LivingType.small, color = look.muted)
                    var sure by remember(row.id) { mutableStateOf(false) }
                    if (stuck) LivingButton(if (sure) "Yes, drop it" else "Drop", tone = LivingTone.DESTRUCTIVE) {
                        if (!sure) sure = true else { host.note(host.actions.drop(row.id)); onUpdated(); onClose() }
                    }
                    LivingButtons {
                        LivingButton("Make it smaller", tone = LivingTone.NEUTRAL) {
                            host.note(host.actions.makeSmaller(row.id, row.title))
                            onUpdated()
                            onClose()
                        }
                        LivingButton("Swap", tone = LivingTone.NEUTRAL) {
                            host.actions.swapForToday(row.id)
                            onUpdated()
                            onClose()
                        }
                        LivingButton("Blocked", tone = LivingTone.DESTRUCTIVE) {
                            error = null
                            step = NotThisStep.BLOCKED
                        }
                        LivingButton("Move", tone = LivingTone.MOVE) {
                            error = null
                            step = NotThisStep.MOVE
                        }
                    }
                    LivingButtons {
                        LivingButton("Close", onClick = onClose)
                    }
                }

                NotThisStep.BLOCKED -> {
                    Text("What blocks it?", style = LivingType.small, color = look.accent)
                    LivingField(blocker, { blocker = it; error = null }, "One line about what's in the way")
                    error?.let { Text(it, style = LivingType.small, color = look.warn) }
                    LivingButtons {
                        LivingButton("Save", primary = true, tone = LivingTone.DESTRUCTIVE) {
                            val clean = blocker.trim()
                            if (clean.isEmpty()) {
                                error = "Enter one line about what blocks it."
                            } else {
                                host.note(host.actions.block(row.id, row.title, clean))
                                onUpdated()
                                onClose()
                            }
                        }
                        LivingButton("Back") { step = NotThisStep.CHOICES }
                    }
                }

                NotThisStep.MOVE -> {
                    Text("Move to a date or Someday", style = LivingType.small, color = look.accent)
                    LivingButtons {
                        LivingButton("Tomorrow", tone = LivingTone.MOVE) {
                            host.note(host.actions.pickDate(row.id, dayOffsetMs(1, 9)))
                            onUpdated()
                            onClose()
                        }
                        LivingButton("+3 days", tone = LivingTone.MOVE) {
                            host.note(host.actions.pickDate(row.id, dayOffsetMs(3, 9)))
                            onUpdated()
                            onClose()
                        }
                        LivingButton("Next week", tone = LivingTone.MOVE) {
                            host.note(host.actions.pickDate(row.id, dayOffsetMs(7, 9)))
                            onUpdated()
                            onClose()
                        }
                        LivingButton("Someday", tone = LivingTone.MOVE) {
                            host.note(host.actions.move(row.id, "future"))
                            onUpdated()
                            onClose()
                        }
                    }
                    LivingField(dateText, { dateText = it; error = null }, "YYYY-MM-DD")
                    error?.let { Text(it, style = LivingType.small, color = look.warn) }
                    LivingButtons {
                        LivingButton("Move date", primary = true, tone = LivingTone.MOVE) {
                            val parsed = RoutineSchedule.Day.parse(dateText.trim())
                            if (parsed == null) {
                                error = "Use YYYY-MM-DD"
                            } else {
                                val cal = Calendar.getInstance().apply {
                                    set(parsed.year, parsed.month - 1, parsed.day, 9, 0, 0)
                                    set(Calendar.MILLISECOND, 0)
                                }
                                host.note(host.actions.pickDate(row.id, cal.timeInMillis))
                                onUpdated()
                                onClose()
                            }
                        }
                        LivingButton("Back") { step = NotThisStep.CHOICES }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

/**
 * 84/4.1 Shared list page (still used for `Reference notes` via `LivingRoute.List(ListKind.REFERENCE)`).
 */
@Composable
fun ListPane(kind: ListKind, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    var refreshTick by remember { mutableIntStateOf(0) }
    val stamp = LocalDataStamp.current
    var activeRow by remember { mutableStateOf<ListRow?>(null) }

    val page = remember(kind, refreshTick, stamp) { host.reads.list(kind) }
    val sections = remember(page) { page.sections.filter { it.rows.isNotEmpty() } }
    val itemCount = remember(sections) { sections.sumOf { it.rows.size } }

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LivingHeader(
            title = kind.title,
            subtitle = if (itemCount > 0) "$itemCount ${if (itemCount == 1) "item" else "items"}" else null,
        ) {
            LivingButton("Back") { host.back() }
        }

        if (sections.isEmpty()) {
            val (buttonLabel, buttonAction) = emptyListHelp(kind, host)
            LivingCard {
                Text(
                    page.empty.ifBlank { "Nothing here right now." },
                    style = LivingType.body,
                    color = look.muted,
                )
                LivingButtons {
                    LivingButton(buttonLabel, onClick = buttonAction)
                }
            }
        } else {
            sections.forEach { section ->
                LivingCard {
                    section.title?.let { title ->
                        Text(
                            title,
                            style = LivingType.small,
                            color = look.accent,
                            modifier = Modifier.padding(bottom = 2.dp),
                        )
                    }
                    section.rows.forEach { row ->
                        LivingRow(
                            title = row.title,
                            detail = if (stealth) null else row.detail,
                            trailing = row.trailing,
                            onClick = {
                                if (row.opensProject) host.open(LivingRoute.Project(row.id))
                                else activeRow = row
                            },
                        )
                    }
                }
            }
        }
    }

    activeRow?.let { row ->
        ItemSheet(
            row = row,
            host = host,
            onUpdated = { refreshTick++ },
            onClose = { activeRow = null },
        )
    }
}

private fun emptyListHelp(kind: ListKind, host: LivingHost): Pair<String, () -> Unit> = when (kind) {
    ListKind.INBOX, ListKind.NEXT_ACTIONS, ListKind.WAITING, ListKind.REFERENCE ->
        "Capture" to { host.capture() }
    ListKind.CALENDAR ->
        "Open Calendar" to { host.open(LivingRoute.Calendar) }
    ListKind.HORIZONS, ListKind.REVIEW ->
        "Open Coach" to { host.open(LivingRoute.Coach) }
}

private fun tomorrowIso(): String {
    val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
    return "%04d-%02d-%02d".format(
        c.get(Calendar.YEAR),
        c.get(Calendar.MONTH) + 1,
        c.get(Calendar.DAY_OF_MONTH),
    )
}

private fun dayOffsetMs(days: Int, hour: Int): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, days)
    set(Calendar.HOUR_OF_DAY, hour)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis
