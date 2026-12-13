package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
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
 * 84/4.1 (lane 3) Explore: search at top (with matched words highlighted in the accent colour)
 * and the hub of seven lists below as one card of LivingRows with counts.
 */
@Composable
fun ExplorePane(host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    val focusManager = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    var searchFocused by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var activeRow by remember { mutableStateOf<ListRow?>(null) }

    val hub = remember(refreshTick) { host.reads.hub() }
    val trimmedQuery = query.trim()
    val results = remember(trimmedQuery, refreshTick) {
        if (trimmedQuery.isEmpty()) emptyList() else host.reads.search(trimmedQuery)
    }

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LivingHeader("Explore", "Everything, searchable")
        LivingButtons {
            LivingButton("Weekly review") { host.open(LivingRoute.Review) }
            LivingButton("Journal") { host.open(LivingRoute.Journal) }
        }

        LivingCard(highlight = searchFocused) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            "Search tasks, projects, notes…",
                            style = LivingType.body,
                            color = look.muted,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = LivingType.body.copy(color = look.text),
                        cursorBrush = SolidColor(look.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { searchFocused = it.isFocused },
                    )
                }
                if (query.isNotEmpty()) {
                    LivingButton("Clear") {
                        query = ""
                        focusManager.clearFocus()
                    }
                }
            }
        }

        if (trimmedQuery.isNotEmpty()) {
            if (results.isEmpty()) {
                LivingCard {
                    Text(
                        "Nothing matches \"$trimmedQuery\".",
                        style = LivingType.body,
                        color = look.muted,
                    )
                    LivingButtons {
                        LivingButton("Clear search") {
                            query = ""
                            focusManager.clearFocus()
                        }
                    }
                }
            } else {
                LivingCard {
                    Text(
                        "${results.size} ${if (results.size == 1) "match" else "matches"}",
                        style = LivingType.small,
                        color = look.accent,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                    results.forEach { row ->
                        SearchResultRow(
                            row = row,
                            query = trimmedQuery,
                            stealth = stealth,
                            onClick = {
                                if (row.opensProject) host.open(LivingRoute.Project(row.id))
                                else activeRow = row
                            },
                        )
                    }
                }
            }
        }

        LivingCard {
            hub.forEach { h ->
                LivingRow(
                    title = h.kind.title,
                    detail = h.detail,
                    trailing = h.count?.toString(),
                    onClick = { host.open(LivingRoute.List(h.kind)) },
                )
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

/**
 * 84/4.1 (lane 3) One list design for all seven lists: sections as cards, rows with detail and trailing,
 * tapping a project row opens ProjectPane, tapping any other row opens ItemSheet.
 */
@Composable
fun ListPane(kind: ListKind, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    var refreshTick by remember { mutableIntStateOf(0) }
    var activeRow by remember { mutableStateOf<ListRow?>(null) }

    val page = remember(kind, refreshTick) { host.reads.list(kind) }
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
                            detail = row.detail,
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

@Composable
private fun SearchResultRow(
    row: ListRow,
    query: String,
    stealth: Boolean,
    onClick: () -> Unit,
) {
    if (stealth) {
        LivingRow(row.title, null, row.trailing, onClick)
        return
    }
    val look = LocalLook.current
    val tokens = remember(query) {
        query.split(Regex("\\s+")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }
    val titleMatched = remember(row.title, tokens) { hasMatch(row.title, tokens) }
    val detailMatched = remember(row.detail, tokens) { row.detail != null && hasMatch(row.detail, tokens) }
    if (!titleMatched && !detailMatched) {
        LivingRow(row.title, row.detail, row.trailing, onClick)
        return
    }
    val highlight = SpanStyle(color = look.accent, fontWeight = FontWeight.Medium)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(highlightWords(row.title, tokens, highlight), style = LivingType.body, color = look.text)
            row.detail?.let { d ->
                Text(highlightWords(d, tokens, highlight), style = LivingType.small, color = look.muted)
            }
        }
        row.trailing?.let { t ->
            Text(t, style = LivingType.body, color = look.muted)
        }
    }
}

private fun hasMatch(text: String, tokens: List<String>): Boolean =
    tokens.any { text.contains(it, ignoreCase = true) }

private fun highlightWords(text: String, tokens: List<String>, highlight: SpanStyle): AnnotatedString {
    if (tokens.isEmpty()) return AnnotatedString(text)
    val pattern = Regex(tokens.joinToString("|") { Regex.escape(it) }, RegexOption.IGNORE_CASE)
    return buildAnnotatedString {
        var cursor = 0
        for (match in pattern.findAll(text)) {
            val start = match.range.first
            val end = match.range.last + 1
            if (start > cursor) append(text.substring(cursor, start))
            withStyle(highlight) { append(text.substring(start, end)) }
            cursor = end
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
}

private fun emptyListHelp(kind: ListKind, host: LivingHost): Pair<String, () -> Unit> = when (kind) {
    ListKind.INBOX, ListKind.NEXT_ACTIONS, ListKind.WAITING, ListKind.REFERENCE ->
        "Capture" to { host.capture() }
    ListKind.CALENDAR ->
        "Open Today" to { host.open(LivingRoute.Today) }
    ListKind.HORIZONS, ListKind.REVIEW ->
        "Open Coach" to { host.open(LivingRoute.Coach) }
}
