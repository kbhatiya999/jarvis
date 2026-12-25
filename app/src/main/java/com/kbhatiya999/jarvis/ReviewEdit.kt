package com.kbhatiya999.jarvis

import androidx.compose.ui.unit.sp
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.kbhatiya999.jarvis.core.memory.QueueView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Calendar

/** 144/3.1 Outlives the screen: a held rejection is carried out as the list closes. */
private val rejectScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

/**
 * 144/3.1 Rejections not carried out yet, so each can be undone for as long as the list is open. They are carried out when it closes; if the
 * app dies first, the change is simply still waiting for review.
 */
class HeldRejects {
    var ids by mutableStateOf(emptySet<String>())
}

@Composable
fun rememberHeldRejects(reject: suspend (String) -> Unit): HeldRejects {
    val held = remember { HeldRejects() }
    DisposableEffect(held) {
        onDispose {
            val ids = held.ids
            held.ids = emptySet()
            if (ids.isNotEmpty()) rejectScope.launch { ids.forEach { reject(it) } }
        }
    }
    return held
}

/** 144/3.1 Change the words or the time of one suggestion. [save] returns null, or why it could not. */
@Composable
fun ReviewEditDialog(entry: QueueView.ReviewEntry, save: (text: String?, atMs: Long?) -> String?, close: () -> Unit) {
    val context = LocalContext.current
    var text by androidx.compose.runtime.saveable.rememberSaveable(entry.id) { mutableStateOf(entry.editText.orEmpty()) }
    var atMs by remember(entry.id) { mutableStateOf(entry.editAtMs) }
    var error by remember(entry.id) { mutableStateOf<String?>(null) }
    fun pick() {
        val c = Calendar.getInstance().apply { atMs?.let { timeInMillis = it } }
        DatePickerDialog(context, { _, y, m, d ->
            TimePickerDialog(context, { _, h, min ->
                c.set(y, m, d, h, min, 0)
                c.set(Calendar.MILLISECOND, 0)
                atMs = c.timeInMillis
            }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), DateFormat.is24HourFormat(context)).show()
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("What should it be?") },
        text = {
            Column {
                // T90 what it was stays in sight while you change it
                entry.editText?.let { Text("Was: $it", fontSize = 14.sp) }
                if (entry.editText != null) OutlinedTextField(text, { text = it }, label = { Text("Words") })
                atMs?.let { at ->
                    TextButton(onClick = { pick() }) { Text("When: ${PhoneClock.describe(at)} · change") }
                    QuietHoursApprovals.pickedTimeNote(context, at)?.let { note ->
                        Text(note, fontSize = 13.sp)
                    }
                }
                error?.let { Text(it) }
            }
        },
        confirmButton = {
            AppButton("Save", ButtonKind.Done, compact = true, onClick = {
                error = save(text.takeIf { entry.editText != null }, atMs.takeIf { it != entry.editAtMs })
                if (error == null) close()
            })
        },
        dismissButton = { AppButton("Cancel", ButtonKind.Text, compact = true, onClick = close) },
    )
}
