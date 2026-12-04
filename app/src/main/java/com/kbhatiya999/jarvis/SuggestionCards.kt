package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.memory.ReorgRequest
import com.kbhatiya999.jarvis.core.memory.Suggest

/**
 * 31/3.4 One suggestion by rule, drawn inside the [Block] of its screen (37/2.2, never a card of its own): its title, the evidence in numbers, one button per offer (each is a [ReorgRequest], shown as a preview and sent to Gemini only on "Send to Gemini"), Plan ahead when it
 * is about the days, and "Not now" (twice mutes it for 30 days). Kit pieces only. It asks no model: the rules are [Suggest], the delivery is the speak gate's digest.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SuggestionItem(vm: JarvisViewModel, s: Suggest.Suggestion, say: (String) -> Unit) {
    val memory = vm.jarvis.memory
    var preview by remember(s.key) { mutableStateOf<ReorgRequest.Preview?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(s.title, fontWeight = FontWeight.Bold)
        Hint(s.rule.label + " · " + s.evidence)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            s.offers.forEach { o ->
                AppButton(o.label, if (o.op == ReorgRequest.Op.DROP || o.op == ReorgRequest.Op.TERMINATE) ButtonKind.Danger else ButtonKind.Secondary) {
                    preview = memory.suggestionPreview(s, o)
                    if (preview == null) say("I cannot build that request from what I know. Open it in Structure.")
                }
            }
            if (s.opensPlan && vm.screen != "plan") AppButton("Plan ahead", ButtonKind.Open) { vm.open("plan", vm.screen) }
            AppButton("Not now", ButtonKind.Text) { say(memory.suggestionNotNow(s)) }
        }
        preview?.let { p ->
            p.touches.forEach { Hint("• $it", Ui.Text) }
            Hint(p.limits)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Queue", ButtonKind.Done) { say(memory.askGeminiToReorganise(p)); preview = null }
                AppButton("Cancel", ButtonKind.Text) { preview = null }
            }
        }
    }
}
