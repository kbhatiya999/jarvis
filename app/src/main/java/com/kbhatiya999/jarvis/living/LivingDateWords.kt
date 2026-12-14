package com.kbhatiya999.jarvis.living

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.kbhatiya999.jarvis.core.memory.CalendarSchedule
import com.kbhatiya999.jarvis.core.memory.DateWords
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import java.util.Calendar

private val DAY_NAMES = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
private val MONTH_NAMES = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/**
 * 86/1.2 Say or type a new date beside the date buttons. What was understood is written on the button that sets it, so nothing moves to a
 * date the person has not seen. [baseMs] is where the item stands now (kept when only a time is said); [defaultMinute] when no time is said.
 */
@Composable
fun DateWordsField(baseMs: Long, defaultMinute: Int, onPick: (Long) -> Unit) {
    val look = LocalLook.current
    var text by remember { mutableStateOf("") }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { text = it }
    }
    var noSpeech by remember { mutableStateOf(false) }
    Column {
        LivingField(text, { text = it }, "Say or type: Friday 3pm, in 2 weeks, 18 Dec")
        val now = Calendar.getInstance()
        val today = RoutineSchedule.Day(now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH))
        val said = DateWords.read(text, today)
        val picked = said?.let {
            val base = Calendar.getInstance().apply { timeInMillis = baseMs }
            val day = it.day ?: RoutineSchedule.Day(base.get(Calendar.YEAR), base.get(Calendar.MONTH) + 1, base.get(Calendar.DAY_OF_MONTH))
            val minute = it.minute ?: defaultMinute
            val ms = Calendar.getInstance().apply { clear(); set(day.year, day.month - 1, day.day, minute / 60, minute % 60) }.timeInMillis
            Triple(day, minute, ms)
        }
        LivingButtons {
            LivingButton("Speak", tone = LivingTone.NEUTRAL) {
                val ask = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "When should it move to?")
                noSpeech = runCatching { speech.launch(ask) }.isFailure
            }
            picked?.takeIf { it.third > now.timeInMillis }?.let { (day, minute, ms) ->
                LivingButton("Move to ${DAY_NAMES[day.isoDow - 1]} ${day.day} ${MONTH_NAMES[day.month - 1]}, ${CalendarSchedule.formatHm(minute)}", primary = true, tone = LivingTone.MOVE) { onPick(ms) }
            }
        }
        if (noSpeech) androidx.compose.material3.Text("This phone has no speech input. Type it instead.", style = LivingType.small, color = look.warn)
        else if (text.isNotBlank() && (picked == null || picked.third <= now.timeInMillis))
            androidx.compose.material3.Text("I did not get a coming date from that.", style = LivingType.small, color = look.warn)
    }
}
