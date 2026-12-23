package com.kbhatiya999.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.living.LocalLook
import com.kbhatiya999.jarvis.living.livingOutline

/** The small Monolith status pill the settings pages use. */

internal enum class ChipKind { Neutral, Ok, Warn, Bad }

@Composable
internal fun Chip(text: String, kind: ChipKind, onClick: (() -> Unit)? = null) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(8.dp)
    val (bg, border, fg) = when (kind) {
        ChipKind.Ok -> Triple(look.go.copy(alpha = 0.14f), look.go.copy(alpha = 0.65f), look.go)
        ChipKind.Warn -> Triple(look.amber.copy(alpha = 0.14f), look.amber.copy(alpha = 0.65f), look.amber)
        ChipKind.Bad -> Triple(look.red.copy(alpha = 0.14f), look.red.copy(alpha = 0.65f), look.red)
        ChipKind.Neutral -> Triple(Color.Transparent, look.line, look.muted)
    }
    val chipModifier = Modifier
        .background(bg, shape)
        .livingOutline(border, shape)
        .padding(horizontal = 9.dp, vertical = 3.dp)
    if (onClick != null) {
        Box(
            Modifier.heightIn(min = 44.dp).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = chipModifier)
        }
    } else {
        Text(text, color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = chipModifier)
    }
}
