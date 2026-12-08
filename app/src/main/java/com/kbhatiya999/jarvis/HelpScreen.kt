package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.kbhatiya999.jarvis.core.HelpGuide

/**
 * 39/1.3 The Help tab (screen `help`, the last slot of the bottom bar): how to use Jarvis, told as moments of a day ([HelpGuide.SCENARIOS]), not as features. The list is one
 * [Group] of moments, then (40/5.1) the words on the screens; tapping a moment opens it as a [Playbook] (one step at a time, the detail behind Why?), and Done or Cancel goes back to the list.
 */
@Composable
fun HelpScreen(vm: JarvisViewModel) {
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val scenario = HelpGuide.SCENARIOS.firstOrNull { it.id == open }
    androidx.activity.compose.BackHandler(enabled = scenario != null) { open = null }
    Page("Help", onBack = { vm.closeScreen() }) {
        Block("How Jarvis works") { Hint(HelpGuide.IDEA) }
        if (scenario == null) {
            Group("Reference") {
                PrefRow(
                    "Coaching & PARA glossary",
                    "Shared terms for coaching modes, PARA + GTD + WOOP, and Skill contract",
                    onClick = { vm.open("glossary", "help") },
                    last = true,
                )
            }
            Group("Moments of a day") {
                HelpGuide.SCENARIOS.forEachIndexed { i, s -> PrefRow(s.title, s.moment, onClick = { open = s.id }, last = i == HelpGuide.SCENARIOS.lastIndex) }
            }
            // 40/5.1 the words on the screens, in plain words
            Group("Words on the screens") {
                HelpGuide.WORDS.forEachIndexed { i, w -> PrefRow(w.term, w.meaning, last = i == HelpGuide.WORDS.lastIndex) }
            }
        } else {
            Playbook(
                scenario.steps.map { PlaybookStep(it.title, it.line, more = it.more.ifBlank { null }) },
                key = "help-${scenario.id}", title = scenario.title, finishLabel = "Done", onFinish = { open = null }, onCancel = { open = null },
            )
        }
    }
}
