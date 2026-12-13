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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
    val stealth = LocalStealth.current
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    var query by rememberSaveable { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }
    val stamp = LocalDataStamp.current
    var activeRow by remember { mutableStateOf<ListRow?>(null) }

    val trimmed = query.trim()
    val results = remember(trimmed, refreshTick, stamp) {
        if (trimmed.isEmpty()) emptyList() else host.reads.search(trimmed)
    }

    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    Column(
        modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LivingHeader("Search", "Phone copy") {
            LivingButton("Back") { host.back() }
        }

        LivingCard(highlight = true) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("Search titles, tasks, notes…", style = LivingType.body, color = look.muted)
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
                            .focusRequester(focusRequester),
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

        if (trimmed.isEmpty()) {
            LivingCard {
                Text(
                    "Type a word or code to search across your cached tasks, projects, appointments and notes.",
                    style = LivingType.body,
                    color = look.muted,
                )
            }
        } else if (results.isEmpty()) {
            LivingCard {
                Text("Nothing matches \"$trimmed\".", style = LivingType.body, color = look.muted)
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
                    HighlightedSearchRow(
                        row = row,
                        query = trimmed,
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
private fun HighlightedSearchRow(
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
    val hasHit = remember(row.title, row.detail, tokens) {
        tokens.any { row.title.contains(it, ignoreCase = true) || (row.detail?.contains(it, ignoreCase = true) == true) }
    }
    if (!hasHit) {
        LivingRow(row.title, row.detail, row.trailing, onClick)
        return
    }
    val style = SpanStyle(color = look.accent, fontWeight = FontWeight.Medium)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(highlightMatches(row.title, tokens, style), style = LivingType.body, color = look.text)
            row.detail?.let { d ->
                Text(highlightMatches(d, tokens, style), style = LivingType.small, color = look.muted)
            }
        }
        row.trailing?.let { Text(it, style = LivingType.body, color = look.muted) }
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
