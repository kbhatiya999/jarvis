package com.kbhatiya999.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.SkillText
import com.kbhatiya999.jarvis.core.memory.WakeReason
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.coroutines.launch

private val Card = Color(0xFF161C2A)
private val Warn = Color(0xFFFFC107)

/**
 * "What Jarvis has in mind": its next look around and why, the talks it planned (on this phone or in Gemini), what it knows of today, how much
 * is unsorted, how its talks went today, and what waits to be sent. The same working set the model reads, shown as it is.
 */
@Composable
fun MindScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val ws = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }
    val next = memory.nextWake.observe()
    val queued = memory.queue.pending.observe()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    val clock = vm.jarvis.agent.clock
    DetailPage(
        vm, "What Jarvis has in mind",
        "Jarvis keeps its own plan in your memory (the same plan Gemini's Jarvis sees and changes), wakes itself to look around, and speaks up when something is worth raising. This is that plan as the phone last read it.",
    ) {
        Title("Next")
        when {
            !settings.proactive -> Note("Speaking up on its own is off (Settings, Active mode).", Warn)
            next == null -> Note("Nothing armed yet: it is armed after the next read of your memory.")
            else -> Text(
                clock.describe(next.at) + " · " + when (next.reason) {
                    WakeReason.PLANNED -> "a talk it planned" + (ws?.intentions?.firstOrNull { it.aboutId == next.aboutId }?.let { " (${it.action} about “${it.about}”)" } ?: "")
                    WakeReason.MORNING -> "its first look of the day"
                    WakeReason.FLOOR -> "its regular look around"
                    WakeReason.RETRY -> "trying again what it could not say"
                    WakeReason.FOLLOW_UP -> "seeing what Gemini changed"
                    WakeReason.NIGHT_SORT -> "sorting the night's pile"
                },
            )
        }
        if (settings.quietUntil > System.currentTimeMillis()) {
            Note("You asked for quiet until ${clock.describe(settings.quietUntil)}.", Warn)
            OutlinedButton(onClick = { memory.clearQuiet() }) { Text("Speak up again") }
        }
        val log = settings.wakeLog()
        Note("Talks it started today: ${if (log.day == clock.localDate(System.currentTimeMillis())) log.spokenToday else 0} of ${settings.dailyCap}" +
            (if (log.ignoredInARow >= 2) " · the last ${log.ignoredInARow} got no answer, so it waits longer" else ""))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { memory.lookAroundNow(); note = "It will look around in a few seconds." }) { Text("Look around now") }
            OutlinedButton(onClick = { note = "Reading…"; scope.launch { note = if (memory.refreshWorkingSet() != null) "Read just now." else "Could not read your memory now." } }) { Text("Read again") }
        }
        note?.let { Note(it) }

        Title("What it knows")
        if (ws == null) {
            Note("Nothing read yet from this database.")
        } else {
            Text(
                WorkingSetReader.render(ws, clock::describe, privateAllowed = true),
                fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().background(Card, RoundedCornerShape(10.dp)).padding(10.dp),
            )
            if (ws.unsortedRaw + ws.unsortedInbox > 0) {
                Note("${ws.unsortedRaw + ws.unsortedInbox} things are captured but not sorted yet. They are already usable; sorting files them for the long run.")
                OutlinedButton(onClick = { note = memory.sortInGemini() }) { Text("Hand them to Gemini to sort") }
            }
            val gemini = ws.geminiSkillVersion
            if (gemini != null && gemini != SkillText.SKILL_VERSION) {
                Note("Gemini's Jarvis still runs version $gemini of the skill; this app has version ${SkillText.SKILL_VERSION}. Paste the new instructions (Settings, Gemini app).", Warn)
            }
        }

        Title("Waiting to be sent")
        Note(if (queued == 0) "Nothing: everything the phone wrote has reached your memory." else "$queued write(s) wait for your memory to be reachable; they are sent on their own.")
        memory.queue.setAside().takeIf { it.isNotEmpty() }?.let { Note("${it.size} write(s) were refused repeatedly and are kept aside on the phone.", Warn) }
        Text("", fontWeight = FontWeight.Light)
    }
}
