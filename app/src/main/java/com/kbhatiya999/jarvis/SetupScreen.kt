package com.kbhatiya999.jarvis

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.ConnectionMode
import com.kbhatiya999.jarvis.core.memory.GeminiSkill
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.SetupGuide
import com.kbhatiya999.jarvis.core.memory.SetupStep
import com.kbhatiya999.jarvis.core.memory.SetupStepId
import com.kbhatiya999.jarvis.core.memory.StepState
import dev.freellm.Provider

/** The setup steps for the current state of this phone: what is done, what to do now, and what waits. See [SetupGuide]. */
@Composable
internal fun rememberSetupSteps(vm: JarvisViewModel): List<SetupStep> {
    val settings = vm.jarvis.memory.settings.live()
    val hasKey = !vm.jarvis.apiKey.observe().isNullOrBlank()
    return SetupGuide.steps(settings, hasKey)
}

/** One step of a part, as 35/2.1 shows it in a [Playbook]: a short title, ONE sentence, detail behind "Why?", its screenshot behind "Picture", what to copy or tap, and when it may go on. */
private class Step(
    val title: String,
    val text: String,
    val image: Int? = null,
    /** False while something must happen first (an address pasted, a sign-in done): Next waits for it. */
    val ready: @Composable () -> Boolean = { true },
    /** 11/4.3: what the one status line under the playbook shows for this step: a label and whether it is done. */
    val checks: @Composable () -> List<Pair<String, Boolean>> = { emptyList() },
    /** The detail that sits behind "Why?". */
    val more: String? = null,
    val content: @Composable () -> Unit = {},
)

/**
 * Setup (35/2.1): one [Playbook] whose steps are the parts (keys, memory, the Gemini connector, the Gemini skill, the test), at the part you are on, with one compact button to open it. Each part is
 * a [Playbook] of its own steps. It remembers where you stopped in each.
 */
@Composable
fun SetupScreen(vm: JarvisViewModel) {
    val steps = rememberSetupSteps(vm)
    val open = SetupState.part // kept outside the composition (11/4.2): a trip to the browser must not send the person back to the overview
    if (open == null) Overview(vm, steps) { SetupState.part = it } else PartScreen(vm, open) { SetupState.part = null }
}

/** Which part of setup is open. Process-wide, so it survives the sign-in's trip to the browser and back. */
internal object SetupState {
    var part by mutableStateOf<SetupStepId?>(null)
}

private val PART_NOTES = mapOf(
    SetupStepId.KEY to "Your Google email and API keys.",
    SetupStepId.SIGN_IN to "Make a free Aura database and sign in.",
    SetupStepId.DATABASE to "Jarvis checks the database and sets it up.",
    SetupStepId.CONNECTOR to "Connect Gemini to your memory.",
    SetupStepId.SKILL to "Teach Gemini to be Jarvis.",
    SetupStepId.TEST to "Send one message, check it arrived.",
    SetupStepId.CONVERT to "Optional: bring your earlier memory over.",
)

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
private fun Overview(vm: JarvisViewModel, steps: List<SetupStep>, open: (SetupStepId) -> Unit) {
    val settings = vm.jarvis.memory.settings.live()
    val complete = SetupGuide.complete(steps)
    Page("Set up Jarvis", onBack = { vm.closeScreen() }) {
        Playbook(
            steps.map { s ->
                PlaybookStep(
                    s.title + if (s.optional) " (optional)" else "", PART_NOTES[s.id].orEmpty() + when (s.state) { StepState.DONE -> " Done."; StepState.SKIPPED -> " Skipped."; else -> "" },
                    content = {
                        val go = { if (s.id == SetupStepId.CONVERT) vm.open("memory-convert", "setup") else open(s.id) }
                        // 37/2.8 the one way out of the overview sits in the step's own row, so the playbook is the page's one block
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            AppButton(when (s.state) { StepState.DONE -> "Open again"; StepState.CURRENT -> "Continue"; else -> "Open" }, if (s.state == StepState.CURRENT) ButtonKind.Primary else ButtonKind.Open, s.state != StepState.WAITING, compact = true, onClick = go)
                            if (complete) AppButton("Back to the chat", ButtonKind.Text, compact = true) { vm.go(null) }
                            else if (s.id in setOf(SetupStepId.CONNECTOR, SetupStepId.SKILL, SetupStepId.TEST)) AppButton("Skip Gemini: use only this phone", ButtonKind.Text, compact = true) { settings.geminiSkipped = true }
                        }
                    },
                )
            },
            key = "setup-overview", showNav = false, startAt = steps.indexOfFirst { it.state == StepState.CURRENT }.coerceAtLeast(0),
        )
        val context = LocalContext.current
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        var skipVoiceTriggers by remember { mutableStateOf(false) }
        if (!skipVoiceTriggers) {
            Block {
                Text("Voice & Routine Triggers (optional)", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Hint("Set up Gemini / Google Home voice triggers to wake Jarvis hands-free.")
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppButton("Auto-Setup Google Home Wake", ButtonKind.Primary, compact = true) {
                        GoogleHomeRoutineSetupAutomator.start(context)
                    }
                    AppButton("Test Active Mode", ButtonKind.Open, compact = true) {
                        context.startActivity(android.content.Intent(MainActivity.ACTION_START_ACTIVE_MODE).setPackage(context.packageName))
                    }
                    AppButton("Copy phrase", ButtonKind.Secondary, compact = true) {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString("Open Active Mode in Jarvis"))
                    }
                    AppButton("Skip for now", ButtonKind.Text, compact = true) {
                        skipVoiceTriggers = true
                    }
                }
            }
        }
    }
}

/**
 * 11/4.3, then 35/2.1: a part of setup is one [Playbook]: its instructions one at a time with the picture on a tap, one status line under it (what is done, what is not, the last thing the sign-in said),
 * and the last step's button finishes the part. Before 35 it was one long page with every instruction and picture, a status card and a full-width Done.
 */
@Composable
private fun PartScreen(vm: JarvisViewModel, id: SetupStepId, back: () -> Unit) {
    val settings = vm.jarvis.memory.settings.live()
    val list = stepsFor(vm, id)
    val title = SetupGuide.steps(settings, true).firstOrNull { it.id == id }?.title ?: "Setup"
    val all = list.all { it.ready() }
    Page(title, onBack = back) {
        Playbook(
            list.map { st -> PlaybookStep(st.title, st.text, st.more, st.image, st.ready() && (st !== list.last() || all), content = { st.content() }) },
            key = "setup-$id", onFinish = { finish(vm, id); back() },
        )
        PartStatus(list)
    }
}

/** One line under the playbook: each thing that has to be true, ticked or not, and what the sign-in last said. Nothing when the part has nothing to check. */
@Composable
private fun PartStatus(list: List<Step>) {
    val checks = list.flatMap { it.checks() }
    val said = SignInStatus.message
    if (checks.isEmpty() && said == null) return
    Block {
        if (checks.isNotEmpty()) Hint(checks.joinToString("  ") { (if (it.second) "✓ " else "○ ") + it.first }, if (checks.all { it.second }) Ui.Ok else Ui.Text)
        said?.let { Hint(it, if (it.startsWith("Failed") || it.startsWith("Sign-in failed") || it.startsWith("Signed in, but")) Ui.Bad else Ui.Muted) }
    }
}

/** What finishing a part means: the Gemini parts are marked done (the app cannot see Gemini); the others are known from the memory itself. */
private fun finish(vm: JarvisViewModel, id: SetupStepId) {
    val s = vm.jarvis.memory.settings
    when (id) {
        SetupStepId.CONNECTOR -> s.connectorAdded = true
        SetupStepId.SKILL -> s.skillAdded = true
        SetupStepId.TEST -> { s.geminiTested = true; s.connectorAdded = true; s.skillAdded = true; s.geminiTestToken = null }
        else -> {}
    }
}

@Composable
private fun stepsFor(vm: JarvisViewModel, id: SetupStepId): List<Step> {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val auraSite: @Composable () -> Unit = { WebButton(WebSite.NEO4J_AURA, "Open Aura", AURA_CONSOLE_URL, primary = true, note = "Opens console.neo4j.io in your browser") }
    return when (id) {
        SetupStepId.KEY -> listOf(
            Step("Google account", "Add your Google email so AI Studio, Connectors, and Skills open in the right account.",
                ready = { settings.webEmail() != null }, checks = { listOf("Google email saved" to (settings.webEmail() != null)) },
                more = "Optional providers (Groq, OpenRouter, NVIDIA) can be added anytime under Settings, Accounts & free tiers.") {
                var email by remember { mutableStateOf(settings.googleEmail) }
                val valid = email.isBlank() || com.kbhatiya999.jarvis.core.memory.GeminiLinks.isEmail(email)
                OutlinedTextField(
                    email, { email = it; if (com.kbhatiya999.jarvis.core.memory.GeminiLinks.isEmail(it)) settings.googleEmail = it }, label = { Text("Google email") }, placeholder = { Text("you@gmail.com") }, singleLine = true,
                    isError = !valid,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
                )
                if (!valid) Hint("Enter a valid email address.", Ui.Bad)
                Hint(dev.freellm.Provider.entries.joinToString("   ") { p -> (if (settings.keyUsable(p)) "✓ " else "• ") + p.label + if (settings.key(p) == null && p.optional) " (optional)" else "" })
            },
        )
        SetupStepId.SIGN_IN -> listOf(
            Step("Open Aura", "Sign in with Google, then pick “Build a graph-powered application”.", R.drawable.setup_a1_goal) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    auraSite()
                    AppButton("Use database password instead", ButtonKind.Open, compact = true) { vm.open("memory-login", "setup") }
                }
            },
            Step("Your role", "Choose Student, or what fits.", R.drawable.setup_a2_role),
            Step("The use case", "Choose “Knowledge Graph”.", R.drawable.setup_a3_use_case),
            Step("A free instance", "Click “Create a free instance”. No card needed.", R.drawable.setup_a4_free_instance),
            Step("Credentials", "Tap “Download and continue” to proceed (Jarvis uses sign-in, not that file).", R.drawable.setup_a5_credentials),
            Step("Instances", "Click “Instances” in the left menu.", R.drawable.setup_a6_console_home),
            Step("Inspect", "On the RUNNING Free card, click ⋯, then “Inspect”.", R.drawable.setup_a7_instance_menu),
            Step("Copy the MCP URL", "Tap the copy icon next to “MCP URL”, then come back.", R.drawable.setup_a8_mcp_url, ready = { settings.mcpUrl.isNotBlank() }, checks = { listOf("MCP address pasted" to settings.mcpUrl.isNotBlank()) }, more = "It looks like https://xxxx.mcp-instances.neo4j.io.") {
                var typed by remember { mutableStateOf(settings.mcpUrl) }
                fun use(v: String) { typed = v; settings.mcpUrl = v.trim(); if (v.isNotBlank()) settings.connectionMode = ConnectionMode.OAUTH }
                val clip = remember { clipboardAddress(context) }
                if (clip != null && typed != clip) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("In your clipboard: $clip", fontSize = 12.sp, color = Ui.Muted, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    AppButton("Use it", ButtonKind.Done, compact = true) { use(clip) }
                }
                OutlinedTextField(typed, { use(it) }, label = { Text("MCP address") }, placeholder = { Text("https://xxxx.mcp-instances.neo4j.io") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            },
            Step("Tool authentication", "In Aura's left menu: Organization → Security → turn ON “Tool authentication with Aura user”.", more = "Required: without this toggle, Aura sign-in fails in the next step.", content = auraSite),
            Step("Sign in", "Jarvis opens Aura's sign-in and brings you back.", more = "No database password is kept on this phone.", ready = { settings.oauthSignedIn && settings.graphConnected },
                checks = { listOf("Signed in" to settings.oauthSignedIn, "Database answered" to settings.graphConnected) }) {
                var status by remember { mutableStateOf<String?>(null) }
                var busy by remember { mutableStateOf(false) }
                var checking by remember { mutableStateOf(false) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton(if (settings.oauthSignedIn) "Sign in again" else "Sign in with Aura", if (settings.oauthSignedIn) ButtonKind.Secondary else ButtonKind.Done, enabled = !busy && settings.mcpUrl.isNotBlank(), compact = true) {
                        busy = true; status = "Opening Aura's sign-in…"; SignInStatus.message = null; SignInStatus.origin = "setup"; SetupState.part = SetupStepId.SIGN_IN
                        memory.startSignIn { page, error -> busy = false; if (page != null) status = GeminiHandOff.launchAuraSignIn(context, settings.webEmail(), page) else { status = null; SignInStatus.message = "Failed: $error" } }
                    }
                    if (settings.oauthSignedIn && !settings.graphConnected) {
                        AppButton(if (checking) "Checking…" else "Check database", ButtonKind.Secondary, enabled = !checking, compact = true) {
                            checking = true; SignInStatus.message = "Checking the database…"
                            memory.checkGraph { _, problem -> checking = false; SignInStatus.message = problem?.let { "Signed in, but the database did not answer: $it" } ?: "The database answered." }
                        }
                    }
                }
                status?.let { Hint(it) }
            },
        )
        SetupStepId.DATABASE -> listOf(
            Step("Set up the database", "Jarvis checks it and sets it up if it is empty.", more = "It adds none of your data.", ready = { settings.memoryState == MemoryState.READY }) { DatabaseContent(vm) },
        )
        SetupStepId.CONNECTOR -> listOf(
            Step("Open Connectors", "Click “+ Custom”.", R.drawable.setup_c1_connectors) { GeminiLink(GeminiPage.CONNECTORS, settings, primary = true) },
            Step("Paste the address", "Paste it into “MCP server URL”, then Next.", R.drawable.setup_c2_mcp_url, more = "Leave Client ID and secret empty.") {
                CopyBlock("MCP server URL", settings.mcpUrl.ifBlank { "Not set: sign in first" }, number = 1, enabled = settings.mcpUrl.isNotBlank())
            },
            Step("Accept the risks", "Tick the box, then “Connect”.", R.drawable.setup_c3_risks),
            Step("Agree", "Click “Agree and continue”.", R.drawable.setup_c4_agree),
            Step("Continue with Aura", "Click “Continue with Neo4j Aura”.", R.drawable.setup_c5_aura),
            Step("Accept", "Click “Accept”.", R.drawable.setup_c6_accept),
            Step("Name it", "Name it Jarvis Memory, then “Connect”.", R.drawable.setup_c7_name, more = "Gemini suggests “Neo4j Mcp”. The name cannot be changed later.") {
                CopyBlock("Name", GeminiSkill.CONNECTOR_NAME, number = 1)
            },
        )
        SetupStepId.SKILL -> {
            val instructions = remember { GeminiSkill.instructions() }
            listOf(
                Step("Create the skill", "Open Skills, click “Create”, then “Create manually”.", R.drawable.setup_s1_create) { GeminiLink(GeminiPage.SKILLS, settings, primary = true) },
                Step("Name and description", "Copy each one, paste it into its field.", R.drawable.setup_s2_name) {
                    CopyBlock("Name", GeminiSkill.NAME, number = 1)
                    CopyBlock("Description", GeminiSkill.DESCRIPTION, number = 2)
                },
                Step("Instructions", "Copy all, paste all into the long field.", R.drawable.setup_s3_pasted, more = "After pasting it should start like the preview. If it does not, copy again.") {
                    CopyBlock("Instructions", instructions, number = 3, long = true)
                },
                Step("Create it", "Tap Create (top right) and wait for “Saved”.") {},
            )
        }
        SetupStepId.TEST -> listOf(
            Step("Send the test", "Send the test from the Gemini tab, then in a Task chat type @jar, pick jarvis, paste and send.", R.drawable.setup_t1_task) {
                var note by remember { mutableStateOf<String?>(null) }
                ToGeminiTab(vm) // 36/2.3 the test is sent from the Gemini tab
                note?.let { Hint(it, Ui.Bad) }
            },
            Step("Allow, then check", "Choose Always allow when Gemini asks, then check.", R.drawable.setup_t2_always, more = "Without Always allow it stops and waits at every save.") {
                var result by remember { mutableStateOf<String?>(null) }
                AppButton("Check now", ButtonKind.Secondary, compact = true) {
                    result = "Checking…"
                    memory.checkGeminiTestAsync { ok, error -> result = when { ok == true -> "Gemini wrote to your memory. It works."; ok == false -> "Nothing yet. Approve in Gemini, then check again."; else -> "Could not check: $error" } }
                }
                result?.let { Hint(it, if (it.startsWith("Could not")) Ui.Bad else if (it.startsWith("Gemini wrote")) Ui.Ok else Ui.Muted) }
            },
        )
        SetupStepId.CONVERT -> listOf(Step("Convert your earlier memory", "Open the convert page.") {})
    }
}

/** The database step's body: what the database holds and the one thing to do about it, as compact buttons. */
@Composable
private fun DatabaseContent(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        when (settings.graphLayout) {
            "EMPTY" -> AppButton(if (busy) "Setting up…" else "Set up the database", ButtonKind.Done, enabled = !busy, compact = true) { busy = true; result = "Setting up…"; memory.setUpGraph { result = it; busy = false } }
            "OLD" -> AppButton("Convert (backup first)", ButtonKind.Open, compact = true) { vm.open("memory-convert", "setup") }
            else -> {}
        }
        if (settings.graphLayout == "OLD" || settings.graphLayout == "OTHER") AppButton("Another database", ButtonKind.Open, compact = true) { vm.open("memory-login", "setup") }
        AppButton(if (busy) "Checking…" else "Check", ButtonKind.Secondary, enabled = !busy, compact = true) {
            busy = true; result = "Checking…"; memory.checkGraph { _, error -> busy = false; result = error?.let { "Failed: $it" } }
        }
    }
    if (settings.graphLayout == "OLD") Hint("It holds your earlier Jarvis memory in the old layout. Nothing was deleted or changed.", Ui.Warn)
    if (settings.graphLayout == "OTHER") Hint("It holds other data. The new layout needs an empty database of its own.", Ui.Warn)
    result?.let { Hint(it, if (it.startsWith("Failed") || it.startsWith("Setup stopped")) Ui.Bad else Ui.Muted) }
}

/** An address that looks like an Aura MCP address in the clipboard, or null. Reading the clipboard is only done when this step is shown. */
private fun clipboardAddress(context: android.content.Context): String? = try {
    val text = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
    text.takeIf { it.startsWith("https://") && ".mcp-instances." in it && !it.contains(' ') }
} catch (e: Exception) {
    null
}
