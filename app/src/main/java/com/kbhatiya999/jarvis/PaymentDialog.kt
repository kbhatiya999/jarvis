package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.PaymentMode
import com.kbhatiya999.jarvis.living.LocalLook

/**
 * 107/1.1 The Payment mode switch's one question. Off: "Back on in 15 minutes, 30 minutes, or not?" (no timer is the plain answer). On: Exit, +30 min, or stay.
 * Buttons are sized to their text; green only on the buttons that act.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PaymentDialog(on: Boolean, onEnter: (Int) -> Unit, onExit: () -> Unit, onPlus: () -> Unit, onDismiss: () -> Unit) {
    val look = LocalLook.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = look.sheet, titleContentColor = look.text, textContentColor = look.text,
        title = { Text(if (on) "Payment mode is on" else "Payment mode") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (on) "Jarvis is not listening, posting or reading anything. Exit puts listening back if it can."
                    else "Jarvis steps back completely: no listening, no messages, nothing read from other apps. Back on in:",
                    color = look.muted,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (on) {
                        AppButton("Exit", ButtonKind.Done, compact = true, onClick = onExit)
                        AppButton("+30 min", ButtonKind.Secondary, compact = true, onClick = onPlus)
                    } else {
                        PaymentMode.timerChoices.forEach { m -> AppButton("$m minutes", ButtonKind.Secondary, compact = true) { onEnter(m) } }
                        AppButton("No timer", ButtonKind.Done, compact = true) { onEnter(0) }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { AppButton(if (on) "Stay in it" else "Not now", ButtonKind.Text, compact = true, onClick = onDismiss) },
    )
}
