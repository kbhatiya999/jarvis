package com.kbhatiya999.jarvis

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.kbhatiya999.jarvis.core.HelpGuide
import com.kbhatiya999.jarvis.domain.HeavyMoment

/**
 * 39/1.3 The Help tab (screen `help`, the last slot of the bottom bar): how to use Jarvis, told as moments of a day ([HelpGuide.SCENARIOS]), not as features. The list is one
 * [Group] of moments, then (40/5.1) the words on the screens; tapping a moment opens it as a [Playbook] (one step at a time, the detail behind Why?), and Done or Cancel goes back to the list.
 */
@Composable
fun HelpScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var showTech by rememberSaveable { mutableStateOf(false) }
    val scenario = HelpGuide.SCENARIOS.firstOrNull { it.id == open }
    val rev = HeavyMomentStore.revision
    val trusted = remember(context, rev) { HeavyMomentStore.trustedPerson(context) }
    val phonePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            HeavyMomentStore.readPickedPhone(context, result.data?.data)?.let { person ->
                HeavyMomentStore.saveTrustedPerson(context, person)
            }
        }
    }
    androidx.activity.compose.BackHandler(enabled = scenario != null) { open = null }
    Page("Help", onBack = { vm.closeScreen() }) {
        Group("Support") {
            PrefRow(
                HeavyMoment.HELP_NOW_LABEL,
                HeavyMoment.HELP_NOW_SUMMARY_HELP_SCREEN,
                onClick = { HeavyMomentStore.openHelpNow() },
            )
            PrefRow(
                HeavyMoment.TRUSTED_PERSON_TITLE,
                trusted?.let { HeavyMoment.trustedPersonSummary(it.name, it.number) } ?: HeavyMoment.TRUSTED_PERSON_EMPTY_SUMMARY,
                onClick = { runCatching { phonePicker.launch(HeavyMomentStore.pickTrustedPhoneIntent()) } },
                last = trusted == null,
            )
            if (trusted != null) {
                PrefRow(
                    HeavyMoment.TRUSTED_PERSON_REMOVE_TITLE,
                    HeavyMoment.TRUSTED_PERSON_REMOVE_SUMMARY,
                    onClick = { HeavyMomentStore.clearTrustedPerson(context) },
                    last = true,
                )
            }
        }
        Block("How Jarvis works") { Hint(HelpGuide.IDEA) }
        if (scenario == null) {
            Group("Moments of a day") {
                HelpGuide.SCENARIOS.forEachIndexed { i, s -> PrefRow(s.title, s.moment, onClick = { open = s.id }, last = i == HelpGuide.SCENARIOS.lastIndex) }
            }
            // 40/5.1 the words on the screens, in plain words
            Group("Words on the screens") {
                HelpGuide.WORDS.forEachIndexed { i, w -> PrefRow(w.term, w.meaning, last = i == HelpGuide.WORDS.lastIndex) }
            }
            // 145/40.132 Technical rows moved here from Settings (nothing removed; no "Advanced").
            Group {
                PrefRow(
                    "For whoever is fixing this",
                    if (showTech) "Tap to hide" else "Search, repair, data, keys, models, logs, tools",
                    onClick = { showTech = !showTech },
                    last = true,
                )
            }
            if (showTech) {
                TechnicalSettingsRows(vm, origin = "help")
            }
        } else {
            Playbook(
                scenario.steps.map { PlaybookStep(it.title, it.line, more = it.more.ifBlank { null }) },
                key = "help-${scenario.id}", title = scenario.title, finishLabel = "Done", onFinish = { open = null }, onCancel = { open = null },
            )
        }
    }
}
