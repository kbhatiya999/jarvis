package com.kbhatiya999.jarvis

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.GeminiLinks
import com.kbhatiya999.jarvis.core.memory.GeminiSkill
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.SetupGuide
import com.kbhatiya999.jarvis.core.memory.SetupStep
import com.kbhatiya999.jarvis.core.memory.SetupStepId
import com.kbhatiya999.jarvis.core.memory.StepState

private val Accent = Color(0xFF4FC3F7)
private val Good = Color(0xFF7FE0A8)
private val Amber = Color(0xFFFFC107)
private val CardBg = Color(0xFF161C2A)

/** The setup steps for the current state of this phone: what is done, what to do now, and what waits. See [SetupGuide]. */
@Composable
internal fun rememberSetupSteps(vm: JarvisViewModel): List<SetupStep> {
    val settings = vm.jarvis.memory.settings.live()
    val hasKey = !vm.jarvis.apiKey.observe().isNullOrBlank()
    return SetupGuide.steps(settings, hasKey)
}

/**
 * One place for setup, in order: sign in to memory, prepare the database, then the Gemini app (connector, skill, and a test that proves both).
 * Done steps fold up, the step to do now is open, the rest wait. Nothing here changes the database except the one "Set up the database" button,
 * which only appears for an empty one.
 */
@Composable
fun SetupScreen(vm: JarvisViewModel) {
    val steps = rememberSetupSteps(vm)
    val (done, total) = SetupGuide.progress(steps)
    BackHandler { vm.closeScreen() }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.closeScreen() }) { Text("Back") }
            Text("Set up Jarvis", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Text("$done of $total done", color = Color.LightGray)
        AccountPicker(vm.jarvis.memory.settings)
        if (SetupGuide.complete(steps)) {
            Column(Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Jarvis is set up.", fontWeight = FontWeight.Bold, color = Good)
                Button(onClick = { vm.closeScreen() }) { Text("Back to the chat") }
            }
        }
        steps.forEachIndexed { i, step -> StepCard(vm, step, i + 1) }
    }
}

@Composable
private fun StepCard(vm: JarvisViewModel, step: SetupStep, number: Int) {
    val mark = when (step.state) { StepState.DONE -> "✓"; StepState.CURRENT -> "●"; StepState.WAITING -> "○"; StepState.SKIPPED -> "–" }
    val markColor = when (step.state) { StepState.DONE -> Good; StepState.CURRENT -> Accent; else -> Color.Gray }
    Column(Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(mark, color = markColor, modifier = Modifier.width(24.dp))
            Text(
                "$number. ${step.title}",
                fontWeight = if (step.state == StepState.CURRENT) FontWeight.Bold else FontWeight.Normal,
                color = if (step.state == StepState.WAITING || step.state == StepState.SKIPPED) Color.Gray else Color.White,
                modifier = Modifier.weight(1f),
            )
            when (step.state) {
                StepState.SKIPPED -> Note("Skipped")
                StepState.WAITING -> Note("Later")
                else -> {}
            }
        }
        if (step.state == StepState.CURRENT) {
            when (step.id) {
                SetupStepId.KEY -> {
                    Note("Make a key in Google AI Studio, then set it under Settings, Change Gemini API key. Which Google account the page opens as can be changed under Settings, Accounts and keys.")
                    KeyPageButton(com.kbhatiya999.jarvis.core.memory.Provider.GEMINI, vm.jarvis.memory.settings)
                }
                SetupStepId.SIGN_IN -> SignInStep(vm)
                SetupStepId.DATABASE -> DatabaseStep(vm)
                SetupStepId.CONNECTOR -> ConnectorStep(vm)
                SetupStepId.SKILL -> SkillStep(vm)
                SetupStepId.TEST -> TestStep(vm)
                SetupStepId.CONVERT -> ConvertStep(vm)
            }
        }
    }
}

// ---- memory

@Composable
private fun SignInStep(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    if (settings.memoryState == MemoryState.NO_LOGIN) {
        Note("Sign in to the Neo4j database that holds your memory. Jarvis opens Aura's sign-in in your browser.")
        Button(onClick = { vm.open("memory-login", "setup") }) { Text("Sign in") }
    } else {
        Note("Signed in. Check that the database answers.")
        CheckButton(vm, "Check the connection")
    }
}

/** Looks at the database and says what it found. The result is kept in the settings, so the steps follow it. */
@Composable
private fun CheckButton(vm: JarvisViewModel, label: String) {
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    OutlinedButton(enabled = !busy, onClick = {
        busy = true; result = "Checking…"
        vm.jarvis.memory.checkGraph { _, error -> busy = false; result = error?.let { "Failed: $it" } }
    }) { Text(label) }
    result?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Failed")) Color(0xFFE57373) else Color.LightGray) }
}

@Composable
private fun DatabaseStep(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    when (settings.graphLayout) {
        "EMPTY" -> {
            Note("The database is empty. Setting it up creates Jarvis's labels, indexes and your profile node. It adds none of your data.")
            Button(enabled = !busy, onClick = { busy = true; result = "Setting up…"; memory.setUpGraph { result = it; busy = false } }) { Text("Set up the database") }
            result?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Setup stopped")) Color(0xFFE57373) else Color.LightGray) }
        }
        "OLD", "OTHER" -> {
            val old = settings.graphLayout == "OLD"
            Text(
                if (old) "This database already holds your earlier Jarvis memory, in the old layout."
                else "This database already holds other data.",
                color = Amber,
            )
            Note("Jarvis does not change it and does not write to it. Nothing has been deleted.")
            if (old) {
                Note("Two ways to move to the new format. Replace this database in place: the app makes a complete backup and checks it (an Aura snapshot is a welcome extra, not required), and only then is it emptied, set up and your memory converted into it (every word copied, then formed by Gemini, nothing lost). Or sign in to a second, empty database, and this one stays exactly as it is.")
                Button(onClick = { vm.open("memory-convert", "setup") }) { Text("Convert this memory (backup first)") }
                OutlinedButton(onClick = { vm.open("memory-export", "setup") }) { Text("Only export a copy for now") }
            } else {
                Note("The new layout needs an empty database of its own. Jarvis will not set one up here.")
            }
            OutlinedButton(onClick = { vm.open("memory-login", "setup") }) { Text("Use another database") }
            CheckButton(vm, "Check again")
        }
        else -> {
            Note("Look at what the database holds before setting anything up.")
            CheckButton(vm, "Check the database")
        }
    }
}

// ---- the earlier memory

@Composable
private fun ConvertStep(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    when (settings.convertStage) {
        "INTERRUPTED" -> {
            Text("Your conversion was cut short (the app was closed or updated while it ran).", color = Amber)
            Note("Open it and choose the same backup file again: it carries on from where it stopped and nothing is duplicated.")
            Button(onClick = { vm.open("memory-convert", "setup") }) { Text("Finish the conversion") }
        }
        "FORMING" -> {
            Text("Your memory is copied and drafted. Gemini still has to form it.", color = Amber)
            Button(onClick = { vm.open("memory-convert", "setup") }) { Text("Continue: step 7, Gemini forms it") }
        }
        "CHECKING" -> {
            Text("Gemini has formed everything. Next: check that nothing was lost.", color = Amber)
            Button(onClick = { vm.open("memory-convert", "setup") }) { Text("Continue: step 8, check") }
        }
        else -> {
            Note("If you used Jarvis before, convert that memory. It needs a complete backup file made first (it is made on the convert screen). Jarvis copies your whole memory in word for word, then Gemini forms it into the new shape, and a program checks that nothing is lost.")
            Button(onClick = { vm.open("memory-convert", "setup") }) { Text("Convert my earlier memory") }
            TextButton(onClick = { settings.convertSkipped = true }) { Text("I have nothing to bring over", color = Color.Gray) }
        }
    }
}

// ---- the Gemini app

@Composable
internal fun ConnectorStep(vm: JarvisViewModel, showSkip: Boolean = true) {
    val context = LocalContext.current
    val settings = vm.jarvis.memory.settings.live()
    var copied by remember { mutableStateOf<String?>(null) }
    val address = settings.mcpUrl
    Note("This is done in Gemini on the web, in a browser. Open the Connectors page, choose to add a custom app (MCP), and enter these two values. Leave Client ID and secret empty.")
    AccountPicker(settings)
    GeminiButton("Open the connectors page", settings, GeminiLinks::connectors)
    CopyField("Connector name", GeminiSkill.CONNECTOR_NAME, copied == "n") { copyText(context, GeminiSkill.CONNECTOR_NAME); copied = "n" }
    CopyField("MCP address", address.ifBlank { "Not set: sign in first" }, copied == "a", enabled = address.isNotBlank()) { copyText(context, address); copied = "a" }
    Note("In Aura, under Organization, Security, turn on \"Tool authentication with Aura user\" for the instance. If the page shows the app download instead, use the browser's Desktop site.")
    Marked(settings.connectorAdded, "I added the connector", "Marked: the connector is added in Gemini.", { settings.connectorAdded = it })
    if (showSkip) SkipGemini(settings)
}

@Composable
internal fun SkillStep(vm: JarvisViewModel, showSkip: Boolean = true) {
    val context = LocalContext.current
    val settings = vm.jarvis.memory.settings.live()
    var copied by remember { mutableStateOf<String?>(null) }
    val instructions = remember { GeminiSkill.instructions() }
    Note("This is done in Gemini on the web too. Open the Skills page, then Create, Create manually. A skill has three parts: paste each into its field.")
    AccountPicker(settings)
    GeminiButton("Open the skills page", settings, GeminiLinks::skills)
    CopyField("Name", GeminiSkill.NAME, copied == "n") { copyText(context, GeminiSkill.NAME); copied = "n" }
    CopyField("Description", GeminiSkill.DESCRIPTION, copied == "d") { copyText(context, GeminiSkill.DESCRIPTION); copied = "d" }
    CopyField("Instructions", "${instructions.length} characters: " + instructions.take(110).replace('\n', ' ') + "…", copied == "i") { copyText(context, instructions); copied = "i" }
    GeminiOwnMemoryNote()
    Marked(settings.skillAdded, "I created the skill", "Marked: the skill is created in Gemini.", { settings.skillAdded = it })
    if (showSkip) SkipGemini(settings)
}

/**
 * Gemini keeps a memory of its own (Personal Intelligence: past chats, saved info), and its progress list shows a step called "Memory" when it looks there. That is
 * not Jarvis: Jarvis's memory is the graph. The skill tells Gemini to keep to the graph; this says how to tell the two apart and how to switch Gemini's off.
 */
@Composable
internal fun GeminiOwnMemoryNote() {
    Note("Gemini has a memory of its own (past chats, saved info), separate from Jarvis's. In Gemini's progress list, steps called \"Memory\" are Gemini's own; the ones called Reading your profile, Examining your database schema and Querying your graph database are Jarvis's. The skill tells Gemini to use the graph only. To keep them fully apart, switch Gemini's off while you use Jarvis: its menu, your profile picture, Personal Intelligence (called Personal context in older versions): turn off Past chats or Memory, and check Saved info too. The names vary by version and region. This is your choice and it applies to all of Gemini.", Amber)
}

/** A "done" button that shows it was pressed: the app cannot see Gemini, so it says what it was told, and the person can take it back. */
@Composable
internal fun Marked(done: Boolean, label: String, doneText: String, set: (Boolean) -> Unit) {
    if (done) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("✓ $doneText", color = Good, fontSize = 13.sp, modifier = Modifier.weight(1f))
            TextButton(onClick = { set(false) }) { Text("Undo") }
        }
    } else {
        Button(onClick = { set(true) }) { Text(label) }
    }
}

@Composable
private fun TestStep(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    var result by remember { mutableStateOf<String?>(null) }
    val waiting = settings.geminiTestToken != null
    if (!waiting) {
        Note("Send Gemini a test message. If the connector and the skill work, Gemini files it in your memory, and Jarvis sees it there.")
        Button(onClick = { result = if (memory.startGeminiTest()) null else "This device cannot open Gemini." }) { Text("Test in Gemini") }
        AccountPicker(settings)
        GeminiButton("Open a Gemini chat", settings, GeminiLinks::chat)
        Note("\"Test in Gemini\" copies the message and opens the Gemini app. If the skill is in your browser's account, open the chat here instead and paste it.")
    } else {
        Note("Waiting for Gemini. In Gemini, open a Task chat, paste what Jarvis copied, and send it. Then come back and check.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                result = "Checking…"
                memory.checkGeminiTestAsync { ok, error ->
                    result = when {
                        ok == true -> "Gemini wrote to your memory. It works."
                        ok == false -> "Nothing yet. If Gemini asked to confirm, approve it, then check again."
                        else -> "Could not check: $error"
                    }
                }
            }) { Text("Check now") }
            OutlinedButton(onClick = { memory.startGeminiTest() }) { Text("Send again") }
        }
    }
    result?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Could not") || it.startsWith("This device")) Color(0xFFE57373) else Color.LightGray) }
    TextButton(onClick = { settings.geminiTested = true; settings.connectorAdded = true; settings.skillAdded = true; settings.geminiTestToken = null }) { Text("It worked: mark it done") }
    SkipGemini(settings)
}

/**
 * Opens a Gemini or AI Studio page as **the one global Google account** (Settings: [com.kbhatiya999.jarvis.core.memory.MemorySettings.geminiAccount]). The label
 * says which account, so changing the number anywhere is visible on every button at once, and the address is built when the button is pressed, so it can never be
 * a stale one. Every such button goes through here, with a page from [GeminiLinks].
 */
@Composable
internal fun GeminiButton(label: String, settings: com.kbhatiya999.jarvis.core.memory.MemorySettings, page: (Int) -> String) {
    val context = LocalContext.current
    settings.live()
    val who = settings.activeWebAccount().label
    OutlinedButton(onClick = { GeminiHandOff.openInBrowser(context, page(settings.geminiAccount)) }) { Text("$label ($who · u/${settings.geminiAccount})") }
}

/** Where "Add or edit accounts" goes: set by [MainActivity] (null on the first-run key screen, which has no other screen to go to). */
internal val LocalManageAccounts = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }

/**
 * The Google account Gemini's web pages open as, with a chip for each saved one to switch: the number after /u/ in Gemini's address. It is one global setting, so a switch
 * here is a switch in every other place that shows or uses it. It has nothing to do with API keys (those are named, under Accounts and keys).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AccountPicker(settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) {
    settings.live()
    val accounts = settings.webAccounts()
    val active = settings.activeWebAccount()
    val manage = LocalManageAccounts.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Google account for Gemini")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            accounts.forEach { a ->
                androidx.compose.material3.FilterChip(
                    selected = a.id == active.id,
                    onClick = { settings.switchWebAccount(a.id) },
                    label = { Text("${a.label} · u/${a.number}") },
                )
            }
        }
        Note("Every Gemini link opens as the selected account (the number after /u/ in Gemini's address). Switching here switches everywhere.")
        manage?.let { TextButton(onClick = it) { Text("Add or edit accounts") } }
    }
}

@Composable
private fun SkipGemini(settings: com.kbhatiya999.jarvis.core.memory.MemorySettings) {
    TextButton(onClick = { settings.geminiSkipped = true }) { Text("Use only this phone: skip Gemini", color = Color.Gray) }
}
