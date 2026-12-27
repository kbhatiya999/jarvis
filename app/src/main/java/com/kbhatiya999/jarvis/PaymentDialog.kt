package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.PaymentMode
import com.kbhatiya999.jarvis.living.FirstPiece
import com.kbhatiya999.jarvis.living.LocalLook

/**
 * 107/1.1, 145/40.128 Stop listening while paying: one question.
 * Off: choose a timer (15 minutes is the main button; 30 minutes and No timer are secondary).
 * On: shows what stopped and what happens to reminders, with Start again, +30 min, or Stay stopped.
 * Buttons are sized to their text; green only on the buttons that act.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PaymentDialog(on: Boolean, onEnter: (Int) -> Unit, onExit: () -> Unit, onPlus: () -> Unit, onDismiss: () -> Unit) {
    val look = LocalLook.current
    val context = LocalContext.current
    val firstPieceOn = FirstPiece.on(context)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = look.sheet, titleContentColor = look.text, textContentColor = look.text,
        title = { Text(if (on) PaymentMode.TITLE_ON else PaymentMode.TITLE) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (on) PaymentMode.stoppedLine(firstPieceOn) else PaymentMode.enterBody(firstPieceOn),
                    color = look.muted,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (on) {
                        AppButton(PaymentMode.START_AGAIN, ButtonKind.Done, compact = true, onClick = onExit)
                        AppButton("+30 min", ButtonKind.Secondary, compact = true, onClick = onPlus)
                    } else {
                        PaymentMode.timerChoices.forEach { m ->
                            AppButton("$m minutes", if (m == 15) ButtonKind.Done else ButtonKind.Secondary, compact = true) { onEnter(m) }
                        }
                        AppButton("No timer", ButtonKind.Secondary, compact = true) { onEnter(0) }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { AppButton(if (on) "Stay stopped" else "Not now", ButtonKind.Text, compact = true, onClick = onDismiss) },
    )
}
