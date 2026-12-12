package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 31/3.4 and 40/2.1 One suggestion by rule, drawn inside the [Block] of its screen (37/2.2, never a card of its own): its title, what kind of item it is and where it lives ([ItemChip], 40/2.2), the reason in plain
 * words, the sentences the person can say ([SayLines]), Plan ahead when it is about the days, and "Not now" (twice mutes it for 30 days). The phone only listens and queues: there is no button that chooses a date or an
 * end, because the Gemini Jarvis skill decides at Hand over. Kit pieces only. It asks no model: the rules are [com.kbhatiya999.jarvis.core.memory.Suggest], the delivery is the speak gate's digest.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SuggestionItem(vm: JarvisViewModel, s: com.kbhatiya999.jarvis.core.memory.Suggest.Suggestion, say: (String) -> Unit) {
    val memory = vm.jarvis.memory
    memory.catalogue.observe()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(s.title, fontWeight = FontWeight.Bold)
        if (!s.itemId.startsWith("day:")) { ItemChip(memory.itemChip(s.itemId)); memory.itemDepends(s.itemId)?.let { Hint(it) } }
        Hint(s.evidence)
        SayLines(s.sayPhrases)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s.opensPlan && com.kbhatiya999.jarvis.core.presenter.UiShellContract.navTab(vm.screen) != "review") AppButton("Review", ButtonKind.Open) { vm.open("review", vm.screen) }
            AppButton("Not now", ButtonKind.Text) { say(memory.suggestionNotNow(s)) }
        }
    }
}

/** 40/2.2 A small chip with an item's PARA kind and its home ("Project · Work", "Task · No home yet"): a label, not a button. */
@Composable
internal fun ItemChip(text: String) {
    Text(text, fontSize = 12.sp, color = Ui.Muted, modifier = Modifier.well(radius = 12.dp).padding(horizontal = 10.dp, vertical = 4.dp))
}

/** 40/2.1 "You can say" and 2 to 3 sentences the person can speak to Jarvis or type in the chat, as quoted phrases (no button: the Gemini Jarvis skill decides). */
@Composable
internal fun SayLines(phrases: List<String>) {
    if (phrases.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Hint("You can say, or type in the chat:")
        phrases.forEach { Text("“$it”", fontSize = 14.sp, modifier = Modifier.padding(horizontal = 4.dp)) }
    }
}
