package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.memory.local.Words

/** 84/7.1 Highlights [matchedWords] inside [text] with [accent] for living search results. */
fun highlightMatches(text: String, matchedWords: List<String>, accent: Color): AnnotatedString {
    val ranges = Words.highlightRanges(text, matchedWords)
    if (ranges.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        var cursor = 0
        for (range in ranges) {
            if (range.first > cursor) append(text.substring(cursor, range.first))
            pushStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold))
            append(text.substring(range.first, range.last + 1))
            pop()
            cursor = range.last + 1
        }
        if (cursor < text.length) append(text.substring(cursor))
    }
}

/** Search result row matching [LivingRow] styling while highlighting [matchedWords] when Stealth is off. */
@Composable
fun PackSearchRow(
    title: String,
    matchedWords: List<String>,
    detail: String? = null,
    trailing: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val look = LocalLook.current
    val stealth = LocalStealth.current
    val displayTitle = safe(title)
    val words = if (stealth) emptyList() else matchedWords
    Row(
        Modifier
            .fillMaxWidth()
            .let { if (onClick != null) it.clickable(role = Role.Button, onClick = onClick) else it }
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(highlightMatches(displayTitle, words, look.accent), style = LivingType.body, color = look.text)
            if (detail != null && !stealth) {
                Text(highlightMatches(detail, words, look.accent), style = LivingType.small, color = look.muted)
            }
        }
        if (trailing != null) Text(trailing, style = LivingType.body, color = look.muted)
    }
}
