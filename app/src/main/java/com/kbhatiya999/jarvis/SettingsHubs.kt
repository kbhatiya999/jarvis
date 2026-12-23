package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.MergedChoices
import com.kbhatiya999.jarvis.core.app.AppChoices
import com.kbhatiya999.jarvis.living.LocalLook

/**
 * 110/2.1 The Settings screens. The landing (SettingsScreen) is the one-tap stop and six entries; each entry opens one of these: Memory & data, Gemini & accounts, Phone & privacy and More (Look & persona,
 * Models & keys, Diagnostics). Quiet & voice is the Proactive screen (route `jarvis`) and Help is its own screen. The rows only open the screens that already do the work, or draw a setting by its id.
 */

/** 110/2.1 "Stop everything now": Payment mode as the first thing on Settings: one tap, its state said plainly, a content-sized button, no persona colour. */
@Composable
internal fun PauseRow(vm: JarvisViewModel) {
    val look = LocalLook.current
    val context = LocalContext.current
    val on = vm.jarvis.app.choices.live().paymentMode
    var open by remember { mutableStateOf(false) }
    Block {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Stop everything now", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = look.text)
                Text(
                    if (on) "Not listening. Payment mode is on: nothing is heard, said, posted or read." else "Pauses listening, speaking, notices and reading the screen, so a payment app is left alone.",
                    fontSize = 14.sp, color = look.muted,
                )
            }
            Chip(if (on) "Not listening" else "Off", if (on) ChipKind.Warn else ChipKind.Neutral)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            AppButton(if (on) "Resume or add time" else "Stop", ButtonKind.Secondary, compact = true, modifier = Modifier.heightIn(min = 44.dp)) { open = true }
        }
    }
    if (open) PaymentDialog(
        on = on,
        onEnter = { m -> open = false; PaymentSwitch.enter(context, m) },
        onExit = { open = false; PaymentSwitch.exit(context, restore = true) },
        onPlus = { open = false; PaymentSwitch.plusThirty(context) },
        onDismiss = { open = false },
    )
}

/** One line for the landing's Quiet & voice row: the three merged choices. */
internal fun quietSummary(vm: JarvisViewModel): String {
    val store = vm.jarvis.active
    return "${store.pace.label} · ${store.speakAloud.label}"
}

/** One line for the landing's Gemini & accounts row. */
@Composable
internal fun geminiHubSummary(settings: AppChoices): String {
    settings.live()
    val emails = settings.googleEmails()
    if (emails.isEmpty()) return "Add the Google accounts you use with Gemini"
    val done = settings.routineAccounts().keys.count { it in emails }
    return "${emails.size} Google account${if (emails.size == 1) "" else "s"} · wake routine in $done"
}

@Composable
fun MemoryDataScreen(vm: JarvisViewModel) {
    val settings = vm.jarvis.app.choices.live()
    Page("Memory & data", onBack = { vm.closeScreen() }) {
        Group {
            PrefRow("Memory", memorySummary(settings), onClick = { vm.open("memory", "set-memory") }) { MemoryChip(settings) }
            PrefRow("Sync", "Waiting for Gemini, Reconnect, and Test", onClick = { vm.open("gemini", "set-memory") })
            PrefRow("Export your memory", "A copy you can keep", onClick = { vm.open("memory-export", "set-memory") })
            PrefRow("Phone copy snapshot", "What the phone's copy of your memory holds", onClick = { vm.open("advanced", "set-memory") }, last = true)
        }
        PhoneCopyRows(vm)
    }
}

@Composable
fun GeminiAccountsHubScreen(vm: JarvisViewModel) {
    val settings = vm.jarvis.app.choices.live()
    val shell = vm.jarvis.app.shell
    val ws = shell.workingSet.observe()?.takeIf { shell.currentWorkingSet() != null }
    val emails = settings.googleEmails()
    val skillState = com.kbhatiya999.jarvis.core.memory.SkillUpdate.describe(
        ws?.handshake, known = ws != null && ws.ready, skillAdded = settings.skillAdded, tested = settings.geminiTested,
    )
    val look = LocalLook.current
    // T134: one plain status card ("Gemini is ready" or the single thing to do) before the detail rows.
    Page("Gemini", onBack = { vm.closeScreen() }) {
        when {
            emails.isEmpty() -> Block(tone = CardTone.Highlight) {
                Text("Add a Google account.", fontWeight = FontWeight.SemiBold, fontSize = 19.sp, color = look.text)
                Text("Pick the Google account you use with Gemini.", color = look.muted, fontSize = 14.sp)
                AppButton("Open", ButtonKind.Primary, compact = true) { vm.open("google-account", "set-gemini") }
            }
            !settings.connectorAdded -> Block(tone = CardTone.Highlight) {
                Text("Connect Gemini.", fontWeight = FontWeight.SemiBold, fontSize = 19.sp, color = look.text)
                Text("Add the ${com.kbhatiya999.jarvis.core.memory.GeminiSkill.CONNECTOR_NAME} connector so Gemini can read your notes.", color = look.muted, fontSize = 14.sp)
                AppButton("Open", ButtonKind.Primary, compact = true) { vm.open("gemini-connector", "set-gemini") }
            }
            skillState.warn -> Block(tone = CardTone.Highlight) {
                Text("Update Gemini.", fontWeight = FontWeight.SemiBold, fontSize = 19.sp, color = look.text)
                Text(skillState.settingsSummary, color = look.muted, fontSize = 14.sp)
                AppButton("Open", ButtonKind.Primary, compact = true) { vm.open("gemini-skill", "set-gemini") }
            }
            else -> Block(tone = CardTone.Highlight) {
                Text("Gemini is ready.", fontWeight = FontWeight.SemiBold, fontSize = 19.sp, color = look.go)
                Text("${emails.size} Google account${if (emails.size == 1) "" else "s"} connected.", color = look.muted, fontSize = 14.sp)
            }
        }
        Group {
            PrefRow("Google accounts", geminiHubSummary(settings), onClick = { vm.open("google-account", "set-gemini") })
            PrefRow(
                "Connector", if (settings.connectorAdded) "${com.kbhatiya999.jarvis.core.memory.GeminiSkill.CONNECTOR_NAME}, added" else "Not added yet",
                onClick = { vm.open("gemini-connector", "set-gemini") },
            )
            PrefRow("Skill", skillSummary(settings, ws), onClick = { vm.open("gemini-skill", "set-gemini") }) { SkillChip(settings, ws) }
            PrefRow("Hand over", "Review and send waiting items to Gemini", onClick = { vm.open("gemini", "set-gemini") }, last = true)
        }
        Group("Advanced") {
            PrefRow("Gemini automation (experimental)", "Helper, hand-off routing, and auto-fill", onClick = { vm.open("gemini-automation", "set-gemini") }, last = true)
        }
    }
}

@Composable
fun PhonePrivacyScreen(vm: JarvisViewModel) {
    vm.jarvis.app.choices.live()
    Page("Phone & privacy", onBack = { vm.closeScreen() }) {
        Group {
            PrefRow("Permissions", permissionsSummary(), onClick = { vm.open("permissions", "set-phone") }) { PermissionsChip() }
            PrefRow("Privacy", "Talk recordings and the chats kept on this phone", onClick = { vm.open("privacy", "set-phone") }, last = true)
        }
    }
}

@Composable
fun MoreSettingsScreen(vm: JarvisViewModel) {
    val models = vm.jarvis.app.models.live()
    val settings = vm.jarvis.app.choices.live()
    Page("Advanced", onBack = { vm.closeScreen() }) {
        Group("Search & repair") {
            PrefRow("Permissions (full list)", permissionsSummary(), onClick = { vm.open("permissions", "set-more") }) { PermissionsChip() }
            PrefRow("Self-check", "Tests each part and says which one is not working", onClick = { vm.open("check", "set-more") })
            PrefRow("Setup and repair", "Search all settings or run a check", onClick = { vm.open("set-repair", "set-more") })
            PrefRow("Run setup again", "The step-by-step setup, from the start", onClick = { settings.setupHidden = false; vm.open("setup", "set-more") }, last = true)
        }
        Group("Models & keys") {
            PrefRow("API keys", keysSummary(models), onClick = { vm.open("accounts", "set-more") }) { KeysChip(models) }
            PrefRow("Models", modelsSummary(models), onClick = { vm.open("models", "set-more") })
            PrefRow("Usage", "Model call prompts, token sizes, and recent calls", onClick = { vm.open("calls", "set-more") })
            PrefRow("Logs", "What Jarvis did, to read or share", onClick = { vm.open("logs", "set-more") }, last = true)
        }
        Group("Memory & Gemini tools") {
            PrefRow("Memory", memorySummary(settings), onClick = { vm.open("memory", "set-more") }) { MemoryChip(settings) }
            PrefRow("Gemini and accounts", geminiHubSummary(settings), onClick = { vm.open("set-gemini", "set-more") })
            PrefRow("Gemini automation", "Experimental helper, hand-off routing, and auto-fill", onClick = { vm.open("gemini-automation", "set-more") })
            PrefRow("Google Home wake", "Hey Google routine wake setup", onClick = { vm.open("routine", "set-more") })
            PrefRow("Diagnostics", "Shadow typed changes and phone copy snapshot", onClick = { vm.open("set-diag", "set-more") }, last = true)
        }
        Group("Look & language") {
            PrefRow("Languages", languageSummary(vm), onClick = { vm.open("languages", "set-more") })
            PrefRow("Appearance", themeSummary(), onClick = { vm.open("appearance", "set-more") })
            PrefRow("Help", "How Jarvis works in everyday moments", onClick = { vm.open("help", "set-more") }, last = true)
        }
    }
}

@Composable
fun LookPersonaScreen(vm: JarvisViewModel) {
    vm.jarvis.app.choices.live()
    Page("Look", onBack = { vm.closeScreen() }) {
        Group {
            PrefRow("Languages", languageSummary(vm), onClick = { vm.open("languages", "set-look") })
            PrefRow("Appearance", themeSummary(), onClick = { vm.open("appearance", "set-look") })
            // T113 one switch for every persona moment, off until you turn it on
            val context = androidx.compose.ui.platform.LocalContext.current
            var fan by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(FanExtras.on(context)) }
            PrefSwitch("Fan extras", if (fan) "A persona shows up in moments" else "Off", fan, last = !fan) { FanExtras.set(context, it); fan = it }
            if (fan) PrefRow("Fan corner", "Pictures, clips, sounds and sources", onClick = { vm.open("fan", "set-look") }, last = true)
        }
    }
}

@Composable
fun ModelsKeysScreen(vm: JarvisViewModel) {
    val models = vm.jarvis.app.models.live()
    Page("Models & keys", onBack = { vm.closeScreen() }) {
        Group {
            PrefRow("API keys", keysSummary(models), onClick = { vm.open("accounts", "set-models") }) { KeysChip(models) }
            PrefRow("Models", modelsSummary(models), onClick = { vm.open("models", "set-models") }, last = true)
        }
    }
}

@Composable
fun DiagnosticsScreen(vm: JarvisViewModel) {
    val settings = vm.jarvis.app.choices.live()
    val shadow = remember(vm) { vm.jarvis.app.diagnostics.outboxShadowSummary() }
    val look = LocalLook.current
    Page("Diagnostics", onBack = { vm.closeScreen() }) {
        Group {
            PrefRow("Usage", "Model call prompts, token sizes, and recent calls", onClick = { vm.open("calls", "set-diag") })
            PrefRow("Logs", "What Jarvis did, to read or share", onClick = { vm.open("logs", "set-diag") })
            PrefRow("Run setup again", "The step-by-step setup, from the start", onClick = { settings.setupHidden = false; vm.open("setup", "set-diag") }, last = true)
        }
        Block(title = "Shadow typed changes (read-only)") {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Chip("Accepted: ${shadow.acceptedCount}", ChipKind.Ok)
                Chip("Rejected: ${shadow.rejectedCount}", if (shadow.rejectedCount > 0) ChipKind.Warn else ChipKind.Neutral)
            }
            if (shadow.records.isEmpty()) {
                Text(
                    "No talks measured yet. Nothing here changes memory.",
                    fontSize = 13.sp,
                    color = look.muted,
                )
            } else {
                shadow.records.take(10).forEach { record ->
                    Column(
                        Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            record.words.take(160).ifBlank { "(no user words)" },
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = look.text,
                        )
                        if (record.entries.isEmpty()) {
                            Text("No proposals from this talk.", fontSize = 13.sp, color = look.muted)
                        } else {
                            record.entries.forEach { entry ->
                                val target = entry.targetId?.let { " -> $it" }.orEmpty()
                                val date = entry.parsedDate?.let { " @ $it" }.orEmpty()
                                val status = if (entry.accepted) "OK" else "NOTE: ${entry.reasons.joinToString("; ")}"
                                Text(
                                    "${entry.op}$target$date · ${entry.what.take(80)} · $status",
                                    fontSize = 13.sp,
                                    color = if (entry.accepted) look.text else look.warn,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
