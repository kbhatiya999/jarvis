package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.LivingDay
import com.kbhatiya999.jarvis.core.memory.ReadyChecks

/**
 * 40/6.1 "Your day": the day worked out backwards from the owner's fixed times (the Basics `anchors`, written by Gemini at Hand over). A view and nothing else: it holds no button, no chip that decides and no
 * link that changes anything; the fixed times, the free slots and the next prerequisite are lines of text. With no anchors it shows the one line that says how to get them.
 */
@Composable
fun YourDayBlock(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    memory.workingSet.observe()
    memory.catalogue.observe()
    val input = memory.dayInput() ?: return
    val plan = LivingDay.build(input)
    if (!plan.hasAnchors) {
        Text(
            LivingDay.NO_ANCHORS,
            color = Ui.Muted,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        return
    }
    Group("Your day") {
        plan.marks.forEachIndexed { i, m ->
            val sub = when (m.kind) {
                "wake-by" -> "tomorrow"
                "sleep-by" -> plan.sleepMinutes?.let { "${it / 60} h ${it % 60} min before waking".replace(" 0 min", "") }
                else -> null
            }
            PrefRow("${LivingDay.hhmm(m.atMin)}  ${m.label}", sub, last = i == plan.marks.lastIndex && plan.free.isEmpty() && plan.nextNeed(input.nowMin) == null && plan.freeNote == null)
        }
        if (plan.marks.isEmpty()) GroupNote("Nothing fixed is left today.")
        if (plan.free.isNotEmpty()) PrefRow("Free", plan.free.joinToString(", ") { LivingDay.freeLine(it) }, last = plan.nextNeed(input.nowMin) == null)
        else plan.freeNote?.let { GroupNote(it) }
        plan.nextNeed(input.nowMin)?.let { GroupNote(LivingDay.nextNeedLine(it)) }
    }
}

/**
 * 40/6.2 "Ready before it starts": the readiness check of an anchor, routine or appointment with open prerequisites or blockers, when its time has come. "Ready" is the person's own answer and is kept on this
 * phone for today; "Not yet" keeps it here with what is still open. Anything structural is said to Jarvis in words and queued; nothing is changed here.
 */
@Composable
fun ReadyBlock(vm: JarvisViewModel, say: (String) -> Unit) {
    val memory = vm.jarvis.memory
    var tick by remember { mutableStateOf(0) }
    val cards = remember(tick, memory.workingSet.observe(), memory.catalogue.observe()) { memory.readyCards() }
    if (cards.isEmpty()) return
    Block("Ready before it starts") {
        cards.forEachIndexed { i, s ->
            if (i > 0) BlockDivider()
            Text(ReadyChecks.readyWords(s, memory::hhmmOf), fontWeight = FontWeight.Bold)
            Hint(ReadyChecks.dependLine(s))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Ready", ButtonKind.Done, compact = true) { memory.ackReady(s); tick++; say("Noted: ready.") }
                AppButton("Not yet", ButtonKind.Text, compact = true) { say("Kept here until it is ready. Tell Jarvis what is in the way: it is queued for Gemini.") }
            }
        }
    }
}
