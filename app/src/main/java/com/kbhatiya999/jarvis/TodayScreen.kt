package com.kbhatiya999.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.SkillText
import com.kbhatiya999.jarvis.core.memory.WakeReason
import com.kbhatiya999.jarvis.core.memory.local.WorkingSetReader
import kotlinx.coroutines.launch

/**
 * Today: what Jarvis has in mind. Its next look around and why, the talks it planned (here or in Gemini), what is in the way, what is unsorted, and when memory was last read.
 * It shows the plan as the phone last read it; nothing here is a setting.
 */
@Composable
fun TodayScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val ws = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }
    val next = memory.nextWake.observe()
    val queued = memory.queue.pending.observe()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf(false) }
    val clock = vm.jarvis.agent.clock
    Page("Today", null, action = {
        AppButton("Read again", ButtonKind.Text) { note = "Reading…"; scope.launch { note = if (memory.refreshWorkingSet() != null) "Read just now." else "Could not read your memory now." } }
    }) {
        Column(Modifier.fillMaxWidth().background(Ui.Surface, RoundedCornerShape(16.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Next look around", color = Ui.Muted, fontSize = 13.sp)
            when {
                !settings.proactive -> Text("Jarvis waits until you ask", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                next == null -> { Text("Not armed yet", fontSize = 22.sp, fontWeight = FontWeight.Bold); Hint("It is armed after the next read of your memory.") }
                else -> {
                    Text(clock.describe(next.at), fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    Hint(when (next.reason) {
                        WakeReason.PLANNED -> "A talk it planned" + (ws?.intentions?.firstOrNull { it.aboutId == next.aboutId }?.let { ": ${it.action} about “${it.about}”" } ?: "")
                        WakeReason.MORNING -> "Its first look of the day"
                        WakeReason.FLOOR -> "Its regular look around"
                        WakeReason.RETRY -> "Trying again what it could not say"
                        WakeReason.FOLLOW_UP -> "Seeing what Gemini changed"
                        WakeReason.NIGHT_SORT -> "Sorting the night's pile"
                        else -> "Looking back at the day"
                    })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Look around now", ButtonKind.Secondary) { memory.lookAroundNow(); note = "It will look around in a few seconds." }
                QuietMenu(memory, clock::describe)
            }
            note?.let { Hint(it) }
        }

        val planned = ws?.intentions.orEmpty().take(8)
        if (planned.isNotEmpty()) {
            SectionLabel("Planned talks")
            Group { planned.forEachIndexed { i, t -> PrefRow(t.about, clock.describe(t.dueMs) + " · " + t.action + if (t.reason.isNotBlank()) ": ${t.reason}" else "", last = i == planned.lastIndex) } }
        }
        val hurdles = ws?.hurdles.orEmpty()
        if (hurdles.isNotEmpty()) {
            SectionLabel("In the way")
            Group { hurdles.forEachIndexed { i, h -> PrefRow(h.title, "Blocks “${h.want}”" + (h.dueMs?.let { ", due ${clock.describe(it)}" } ?: ""), last = i == hurdles.lastIndex) } }
        }
        if (ws != null && ws.unsortedRaw + ws.unsortedInbox > 0) {
            SectionLabel("Unsorted")
            Group {
                PrefRow("${ws.unsortedRaw} raw, ${ws.unsortedInbox} in the inbox", ws.oldestUnsortedMs?.let { "Oldest from ${clock.describe(it)}" } ?: "Already usable; sorting files them for the long run", last = true) {
                    AppButton("Sort in Gemini", ButtonKind.Secondary) { note = memory.sortInGemini() }
                }
            }
        }
        val gemini = ws?.geminiSkillVersion
        if (gemini != null && gemini != SkillText.SKILL_VERSION) Hint("Gemini's Jarvis runs version $gemini of the skill; this app has version ${SkillText.SKILL_VERSION}. Update it under Settings, Gemini app.", Ui.Warn)

        val log = settings.wakeLog()
        Hint(
            (ws?.let { "Memory read ${clock.describe(it.readAt)} · " } ?: "Nothing read yet · ") +
                "talks today ${if (log.day == clock.localDate(System.currentTimeMillis())) log.spokenToday else 0} of ${settings.dailyCap}" +
                (if (log.ignoredInARow >= 2) " · waits longer after talks that get no answer" else "") +
                (if (queued > 0) " · $queued write(s) waiting to be sent" else ""),
        )
        if (ws != null) {
            AppButton(if (details) "Hide what it knows" else "Everything it knows", ButtonKind.Text) { details = !details }
            if (details) Text(WorkingSetReader.render(ws, clock::describe, privateAllowed = true), fontSize = 13.sp, modifier = Modifier.fillMaxWidth().background(Ui.Surface, RoundedCornerShape(10.dp)).padding(10.dp))
        }
    }
}
