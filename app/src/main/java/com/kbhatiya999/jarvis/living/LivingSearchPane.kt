package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/**
 * 86/1.1 Dedicated top-bar search page over the phone's cached copy via [LivingReads.search].
 */
@Composable
fun LivingSearchPane(host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    var query by rememberSaveable { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }
    val stamp = LocalDataStamp.current
    var activeRow by remember { mutableStateOf<ListRow?>(null) }
    var movingFolder by remember { mutableStateOf<FolderRow?>(null) }
    var capturedQuery by remember { mutableStateOf<String?>(null) }

    val trimmed = query.trim()
    val results = remember(trimmed, refreshTick, stamp) {
        if (trimmed.isEmpty()) emptyList() else host.reads.search(trimmed)
    }
    // 92/3.29 single sync-blocker check shared with Calendar, plus archived PARA folders for Move
    val syncBlocker = remember(refreshTick, stamp) { syncBlocked(host.reads) }
    val archiveFolders = remember(results, refreshTick, stamp) {
        if (results.none { it.archived }) emptyMap()
        else LivingV2.reads.folders(Pillar.ARCHIVE).associateBy { it.id }
    }

    // 92/3.19 no keyboard until the field is tapped

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LivingHeader("Ask", "Find anything saved on this phone") {
            LivingButton("Talk to the coach") { host.open(LivingRoute.Coach) }
            LivingButton("Back") { host.back() }
        }

        LivingCard(highlight = true) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("Search titles, tasks, notes, Archive…", style = LivingType.body, color = look.muted)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it; capturedQuery = null },
                        singleLine = true,
                        textStyle = LivingType.body.copy(color = look.text),
                        cursorBrush = SolidColor(look.text),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester),
                    )
                }
                if (query.isNotEmpty()) {
                    LivingButton("Clear") {
                        query = ""
                        capturedQuery = null
                        focusManager.clearFocus()
                    }
                }
            }
        }

        if (trimmed.isEmpty()) {
            LivingCard {
                Text(
                    // 92/3.28 empty state copy naming all searchable kinds + voice
                    "Search tasks, projects, calendar, notes, and Archive, or ask by voice.",
                    style = LivingType.body,
                    color = look.muted,
                )
            }
        } else if (results.isEmpty()) {
            // 92/3.28 + 92/3.29 zero-results copy in Jarvis's voice (sync-blocker aware) + direct In-Tray capture
            val shownQuery = "\"$trimmed\""
            val emptyMessage = if (syncBlocker != null) {
                "No local match for $shownQuery. Sync is paused ($syncBlocker), so newer memory items are not here yet."
            } else {
                "Nothing matched $shownQuery in active items or Archive. Keep it to sort?"
            }
            LivingCard {
                Text(emptyMessage, style = LivingType.body, color = look.muted)
                if (capturedQuery == trimmed) {
                    Text(
                        "Kept to sort.",
                        style = LivingType.small,
                        color = look.go,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                val searchContext = androidx.compose.ui.platform.LocalContext.current
                LivingButtons {
                    if (capturedQuery != trimmed) {
                        LivingButton("Capture") {
                            if (com.kbhatiya999.jarvis.HeavyMomentStore.triggerIfHeavy(
                                    context = searchContext,
                                    rawWords = trimmed,
                                    onContinue = { continued ->
                                        host.note(host.actions.capture(continued, bypassHeavy = true))
                                        capturedQuery = continued
                                        focusManager.clearFocus()
                                    },
                                )
                            ) {
                                return@LivingButton
                            }
                            host.note(host.actions.capture(trimmed))
                            capturedQuery = trimmed
                            focusManager.clearFocus()
                        }
                    }
                    LivingButton("Clear search") {
                        query = ""
                        capturedQuery = null
                        focusManager.clearFocus()
                    }
                }
            }
        } else {
            LivingCard {
                Text(
                    "${results.size} ${if (results.size == 1) "match" else "matches"}",
                    style = LivingType.small,
                    color = look.muted,
                    modifier = Modifier.padding(bottom = 2.dp),
                )
                results.forEach { row ->
                    val archivedFolder = if (row.archived) archiveFolders[row.id] else null
                    HighlightedSearchRow(
                        row = row,
                        query = trimmed,
                        pendingMove = archivedFolder?.pending,
                        onMove = archivedFolder?.let { folder -> { movingFolder = folder } },
                        onClick = {
                            if (row.opensProject) host.open(LivingRoute.Project(row.id))
                            else activeRow = row
                        },
                    )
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

    movingFolder?.let { f ->
        MoveSheet(
            f = f,
            onPick = { to ->
                movingFolder = null
                if (to != f.pillar) {
                    host.note(LivingV2.actions.moveTo(f.id, to))
                    refreshTick++
                }
            },
            onClose = { movingFolder = null },
        )
    }
}

@Composable
private fun HighlightedSearchRow(
    row: ListRow,
    query: String,
    pendingMove: String? = null,
    onMove: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val look = LocalLook.current
    val tokens = remember(query) {
        query.split(Regex("\\s+")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
    val hasHit = remember(row.title, row.detail, tokens) {
        tokens.any { row.title.contains(it, ignoreCase = true) || (row.detail?.contains(it, ignoreCase = true) == true) }
    }
    if (!hasHit && !row.archived) {
        LivingRow(row.title, row.detail, row.trailing, onClick)
        return
    }
    val style = SpanStyle(color = look.text, fontWeight = FontWeight.Bold)
    val titleText = if (hasHit) highlightMatches(row.title, tokens, style) else AnnotatedString(row.title)
    val detailText = row.detail?.let { if (hasHit) highlightMatches(it, tokens, style) else AnnotatedString(it) }
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(titleText, style = LivingType.body, color = look.text)
            detailText?.let { Text(it, style = LivingType.small, color = look.muted) }
            pendingMove?.let { Text(it, style = LivingType.small, color = look.amber) }
        }
        // 92/3.24 distinct badge for archived search hits
        if (row.archived) {
            Text(
                "Archived",
                style = LivingType.small,
                color = look.amber,
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(look.amber.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        row.trailing?.let { Text(it, style = LivingType.body, color = look.muted) }
        // 92/3.29 + 92/3.31 quiet borderless Move for archived PARA folders (reuses MoveSheet; non-folders show no Move; >= 40dp touch target)
        if (row.archived && onMove != null) {
            Box(
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClickLabel = "Move") { onMove() }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Move",
                    style = LivingType.small.copy(fontWeight = FontWeight.Medium),
                    color = look.muted,
                )
            }
        }
    }
}

private fun highlightMatches(text: String, tokens: List<String>, highlight: SpanStyle): AnnotatedString {
    if (tokens.isEmpty()) return AnnotatedString(text)
    val pattern = Regex(tokens.joinToString("|") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
    return buildAnnotatedString {
        var cursor = 0
        for (match in pattern.findAll(text)) {
            val s = match.range.first
            val e = match.range.last + 1
            if (s > cursor) append(text.substring(cursor, s))
            withStyle(highlight) { append(text.substring(s, e)) }
            cursor = e
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
}
