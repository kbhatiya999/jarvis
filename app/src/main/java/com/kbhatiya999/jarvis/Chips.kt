package com.kbhatiya999.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The small status chip the settings pages use. */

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
