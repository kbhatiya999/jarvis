package com.kbhatiya999.jarvis

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.TextButton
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

/** The setup steps for the current state of this phone: what is done, what to do now, and what waits. See [SetupGuide]. */
@Composable
internal fun rememberSetupSteps(vm: JarvisViewModel): List<SetupStep> {
    val settings = vm.jarvis.memory.settings.live()
    val hasKey = !vm.jarvis.apiKey.observe().isNullOrBlank()
    return SetupGuide.steps(settings, hasKey)
}

/** One screen of the wizard: one thing to do, its screenshot, what to copy or tap, and when it may go on. */
private class Step(
    val title: String,
    val text: String,
    val image: Int? = null,
    /** False while something must happen first (an address pasted, a sign-in done): Done, next waits for it. */
    val ready: @Composable () -> Boolean = { true },
    val content: @Composable () -> Unit = {},
)

/**
 * Setup, step by step: the same order you tested in the jarvis-memory repo, one instruction per screen with the real screenshot under it. It starts at an overview of the
 * parts (keys, memory, the Gemini connector, the Gemini skill, the test) and remembers where you stopped in each. Replaces the card list.
 */
@Composable
fun SetupScreen(vm: JarvisViewModel) {
    val steps = rememberSetupSteps(vm)
    var part by remember { mutableStateOf<SetupStepId?>(null) }
    val open = part
    if (open == null) Overview(vm, steps) { part = it } else PartScreen(vm, open) { part = null }
}

private val PART_NOTES = mapOf(
    SetupStepId.KEY to "Your Google email and the three keys.",
    SetupStepId.SIGN_IN to "Make a free database in Aura, copy its address, sign in. 10 steps.",
    SetupStepId.DATABASE to "Jarvis looks at the database and sets it up. 1 step.",
    SetupStepId.CONNECTOR to "Connect Gemini to your memory. 7 steps.",
    SetupStepId.SKILL to "Teach Gemini to be Jarvis. 4 steps.",
    SetupStepId.TEST to "Send one message and check it arrived. 2 steps.",
    SetupStepId.CONVERT to "Optional: bring your earlier memory over.",
)

@Composable
private fun Overview(vm: JarvisViewModel, steps: List<SetupStep>, open: (SetupStepId) -> Unit) {
    val settings = vm.jarvis.memory.settings.live()
    val (done, total) = SetupGuide.progress(steps)
    Page("Set up Jarvis", onBack = { vm.closeScreen() }) {
        Text(if (SetupGuide.complete(steps)) "Jarvis is set up" else "About 10 minutes, all free", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Hint("You can stop any time. Setup remembers where you are in each part.")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            repeat(total) { i -> Box(Modifier.weight(1f).height(4.dp).background(if (i < done) Ui.Accent else Ui.Line, RoundedCornerShape(2.dp))) }
        }
        Group {
            steps.forEachIndexed { i, s ->
                val mark = when (s.state) { StepState.DONE -> "✓"; StepState.CURRENT -> "●"; StepState.SKIPPED -> "–"; StepState.WAITING -> "○" }
                PrefRow(
                    s.title + if (s.optional) " (optional)" else "", PART_NOTES[s.id].orEmpty(),
                    onClick = if (s.state == StepState.WAITING) null else ({ if (s.id == SetupStepId.CONVERT) vm.open("memory-convert", "setup") else open(s.id) }), last = i == steps.lastIndex,
                    leading = { Text(mark, color = if (s.state == StepState.DONE) Ui.Ok else if (s.state == StepState.CURRENT) Ui.Accent else Ui.Muted, fontWeight = FontWeight.Bold, modifier = Modifier.size(24.dp)) },
                )
            }
        }
        if (!SetupGuide.complete(steps)) {
            SetupGuide.current(steps)?.let { cur -> AppButton("Continue: ${cur.title}", modifier = Modifier.fillMaxWidth()) { open(cur.id) } }
            Hint("Parts 4 to 6 are for the Gemini app. If you only want Jarvis on this phone, skip them: you can add them later from Settings, Gemini app.")
            AppButton("Use only this phone: skip Gemini", ButtonKind.Text, modifier = Modifier.fillMaxWidth()) { settings.geminiSkipped = true }
        } else {
            AppButton("Back to the chat", modifier = Modifier.fillMaxWidth()) { vm.go(null) }
        }
    }
}

@Composable
private fun PartScreen(vm: JarvisViewModel, id: SetupStepId, back: () -> Unit) {
    val settings = vm.jarvis.memory.settings.live()
    val list = stepsFor(vm, id)
    var index by remember(id) { mutableStateOf(settings.wizardStep(id.name).coerceIn(0, (list.size - 1).coerceAtLeast(0))) }
    val step = list[index]
    var enlarge by remember { mutableStateOf(false) }
    fun go(i: Int) { index = i; settings.setWizardStep(id.name, i) }
    fun next() {
        if (index < list.lastIndex) go(index + 1) else { finish(vm, id); settings.setWizardStep(id.name, 0); back() }
    }
    val title = (SetupGuide.steps(settings, true).firstOrNull { it.id == id }?.title ?: "Setup") + " · step ${index + 1} of ${list.size}"
    Page(title, onBack = { if (index > 0) go(index - 1) else back() }) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            list.indices.forEach { i -> Box(Modifier.weight(1f).height(4.dp).background(if (i <= index) Ui.Accent else Ui.Line, RoundedCornerShape(2.dp))) }
        }
        Text(step.title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(step.text, color = Ui.Muted)
        step.image?.let { img ->
            Image(
                painterResource(img), contentDescription = step.title, contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, Ui.Line, RoundedCornerShape(12.dp)).clickable { enlarge = true },
            )
            Hint("Tap the picture to enlarge it.")
        }
        step.content()
        val ready = step.ready()
        AppButton(if (index == list.lastIndex) "Done" else "Done, next", enabled = ready, modifier = Modifier.fillMaxWidth()) { next() }
        AppButton(if (index > 0) "Back" else "Overview", ButtonKind.Text, modifier = Modifier.fillMaxWidth()) { if (index > 0) go(index - 1) else back() }
    }
    if (enlarge && step.image != null) AlertDialog(
        onDismissRequest = { enlarge = false },
        confirmButton = { TextButton(onClick = { enlarge = false }) { Text("Close") } },
        text = { Image(painterResource(step.image), contentDescription = step.title, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth()) },
    )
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
    val auraSite: @Composable () -> Unit = { WebButton(WebSite.NEO4J_AURA, "Create or open your database", AURA_CONSOLE_URL) }
    return when (id) {
        SetupStepId.KEY -> listOf(
            Step("Your Google account and keys", "Jarvis opens Gemini and AI Studio pages as your Google account: give its email. The Gemini and Groq API keys are already saved (OpenRouter is optional: add it under Models & keys).", ready = { settings.googleEmail.isNotBlank() || true }) {
                var email by remember { mutableStateOf(settings.googleEmail) }
                OutlinedTextField(
                    email, { email = it; if (com.kbhatiya999.jarvis.core.memory.GeminiLinks.isEmail(it)) settings.googleEmail = it }, label = { Text("Your Google email") }, placeholder = { Text("you@gmail.com") }, singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
                )
                com.kbhatiya999.jarvis.core.memory.Provider.entries.forEach { p -> Hint((if (settings.keyUsable(p)) "✓ " else "• ") + "${p.label} key" + if (settings.key(p) == null) (if (p.optional) " not added (optional)" else " is missing") else " saved") }
            },
        )
        SetupStepId.SIGN_IN -> listOf(
            Step("Tell Aura your goal", "In Aura, pick “Build a graph-powered application”. Open Aura first, and sign in with Google.", R.drawable.setup_a1_goal, content = auraSite),
            Step("Pick your role", "Choose Student, or whatever fits you.", R.drawable.setup_a2_role),
            Step("Pick the use case", "Pick “Knowledge Graph”.", R.drawable.setup_a3_use_case),
            Step("Create a free instance", "Click “Create a free instance”. No credit card is needed.", R.drawable.setup_a4_free_instance),
            Step("Download the credentials", "Click “Download and continue”. Jarvis does not need the password; keep the file somewhere private.", R.drawable.setup_a5_credentials),
            Step("Open Instances", "Click “Instances” in the left menu.", R.drawable.setup_a6_console_home),
            Step("Inspect your instance", "On the Free instance card (it says RUNNING), click ⋯, then “Inspect”.", R.drawable.setup_a7_instance_menu),
            Step("Copy the MCP URL", "Next to “MCP URL”, tap the copy icon. It looks like https://xxxx.mcp-instances.neo4j.io. Then come back here.", R.drawable.setup_a8_mcp_url, ready = { settings.mcpUrl.isNotBlank() }) {
                var typed by remember { mutableStateOf(settings.mcpUrl) }
                fun use(v: String) { typed = v; settings.mcpUrl = v.trim(); if (v.isNotBlank()) settings.connectionMode = ConnectionMode.OAUTH }
                val clip = remember { clipboardAddress(context) }
                if (clip != null && typed != clip) Column(Modifier.fillMaxWidth().background(Ui.Surface, RoundedCornerShape(14.dp)).border(1.dp, Ui.Accent, RoundedCornerShape(14.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Found in your clipboard", fontWeight = FontWeight.SemiBold); Text(clip, fontSize = 12.sp, color = Ui.Muted)
                    AppButton("Use this address", modifier = Modifier.fillMaxWidth()) { use(clip) }
                }
                OutlinedTextField(typed, { use(it) }, label = { Text("MCP address") }, placeholder = { Text("https://xxxx.mcp-instances.neo4j.io") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            },
            Step("Turn on tool authentication", "In Aura, pick your organization in the top bar, open Security in the left menu, and turn on “Tool authentication with Aura user” for your instance. Without it sign-in fails. (There is no screenshot of this page yet.)", content = auraSite),
            Step("Sign in", "Jarvis opens Aura's sign-in in your browser and brings you back here. No database password is kept on this phone.", ready = { settings.oauthSignedIn }) {
                var status by remember { mutableStateOf<String?>(null) }
                var busy by remember { mutableStateOf(false) }
                AppButton(if (settings.oauthSignedIn) "Sign in again" else "Sign in with Aura", if (settings.oauthSignedIn) ButtonKind.Secondary else ButtonKind.Primary, enabled = !busy && settings.mcpUrl.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    busy = true; status = "Opening Aura's sign-in…"; SignInStatus.message = null
                    memory.startSignIn { page, error -> busy = false; if (page != null) { status = "Finish signing in in the browser. It brings you back here."; openPage(context, page) } else status = "Failed: $error" }
                }
                (SignInStatus.message ?: status)?.let { Hint(it, if (it.startsWith("Failed") || it.startsWith("Sign-in failed")) Ui.Bad else Ui.Muted) }
                if (settings.oauthSignedIn) Hint("Signed in.", Ui.Ok)
            },
        )
        SetupStepId.DATABASE -> listOf(
            Step("Prepare the database", "Jarvis looks at what the database holds and sets it up when it is empty. It adds none of your data.", ready = { settings.memoryState == MemoryState.READY }) { DatabaseContent(vm) },
        )
        SetupStepId.CONNECTOR -> listOf(
            Step("Open Gemini's Connectors", "Open the Connectors page (the link below) and click “+ Custom”.", R.drawable.setup_c1_connectors) { GeminiLink(GeminiPage.CONNECTORS, settings) },
            Step("Paste the address in Gemini", "In the “Connect to an MCP server” box, paste it into “MCP server URL”, then tap Next. Leave Client ID and secret empty.", R.drawable.setup_c2_mcp_url) {
                CopyBlock("MCP server URL", settings.mcpUrl.ifBlank { "Not set: sign in first" }, number = 1, enabled = settings.mcpUrl.isNotBlank())
            },
            Step("Accept the risks", "Tick the box, then “Connect”.", R.drawable.setup_c3_risks),
            Step("Agree and continue", "Click “Agree and continue”.", R.drawable.setup_c4_agree),
            Step("Continue with Neo4j Aura", "Click “Continue with Neo4j Aura”.", R.drawable.setup_c5_aura),
            Step("Accept", "Click “Accept”.", R.drawable.setup_c6_accept),
            Step("Name it Jarvis Memory", "Gemini suggests “Neo4j Mcp”. Change the name to Jarvis Memory, then “Connect”. The name cannot be changed later.", R.drawable.setup_c7_name) {
                CopyBlock("Name", GeminiSkill.CONNECTOR_NAME, number = 1)
            },
        )
        SetupStepId.SKILL -> {
            val instructions = remember { GeminiSkill.instructions() }
            listOf(
                Step("Create the skill", "Open Skills (the link below), click “Create”, then “Create manually”.", R.drawable.setup_s1_create) { GeminiLink(GeminiPage.SKILLS, settings) },
                Step("Name it and describe it", "In the new skill, fill the two fields at the top, in this order: copy each one here, paste it there.", R.drawable.setup_s2_name) {
                    CopyBlock("Name", GeminiSkill.NAME, number = 1)
                    CopyBlock("Description", GeminiSkill.DESCRIPTION, number = 2)
                },
                Step("Paste the instructions", "This is the long field under Description. It is long on purpose: copy all of it here, paste all of it there.", R.drawable.setup_s3_pasted) {
                    CopyBlock("Instructions", instructions, number = 3, long = true)
                    Hint("After pasting it should start with the first words of the preview. If it does not, copy again.")
                },
                Step("Create it", "In Gemini tap Create (top right) and wait until it says Saved.") {},
            )
        }
        SetupStepId.TEST -> listOf(
            Step("Send the test message", "Jarvis copies a test message and opens Gemini. In a Task chat, type @jar, pick jarvis, paste and send.", R.drawable.setup_t1_task) {
                var note by remember { mutableStateOf<String?>(null) }
                AppButton(if (settings.geminiTestToken != null) "Send the test again" else "Test in Gemini", ButtonKind.Secondary, modifier = Modifier.fillMaxWidth()) { note = if (memory.startGeminiTest()) null else "This device cannot open Gemini." }
                note?.let { Hint(it, Ui.Bad) }
                GeminiLink(GeminiPage.CHAT, settings)
            },
            Step("Allow it, then check", "When Gemini asks to use Read Cypher or Write Cypher, choose Always allow, or it stops and waits at every save. Then check that it arrived.", R.drawable.setup_t2_always) {
                var result by remember { mutableStateOf<String?>(null) }
                AppButton("Check now", ButtonKind.Secondary, modifier = Modifier.fillMaxWidth()) {
                    result = "Checking…"
                    memory.checkGeminiTestAsync { ok, error -> result = when { ok == true -> "Gemini wrote to your memory. It works."; ok == false -> "Nothing yet. If Gemini asked to confirm, approve it, then check again."; else -> "Could not check: $error" } }
                }
                result?.let { Hint(it, if (it.startsWith("Could not")) Ui.Bad else if (it.startsWith("Gemini wrote")) Ui.Ok else Ui.Muted) }
            },
        )
        SetupStepId.CONVERT -> listOf(Step("Convert your earlier memory", "Open the convert page.") {})
    }
}

/** The database step's body: what the database holds and the one thing to do about it. */
@Composable
private fun DatabaseContent(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    when (settings.graphLayout) {
        "EMPTY" -> AppButton(if (busy) "Setting up…" else "Set up the database", enabled = !busy, modifier = Modifier.fillMaxWidth()) { busy = true; result = "Setting up…"; memory.setUpGraph { result = it; busy = false } }
        "OLD", "OTHER" -> {
            Hint(if (settings.graphLayout == "OLD") "This database already holds your earlier Jarvis memory, in the old layout. Jarvis does not change it; nothing was deleted." else "This database already holds other data. The new layout needs an empty database of its own.", Ui.Warn)
            if (settings.graphLayout == "OLD") AppButton("Convert this memory (backup first)", modifier = Modifier.fillMaxWidth()) { vm.open("memory-convert", "setup") }
            AppButton("Use another database", ButtonKind.Secondary, modifier = Modifier.fillMaxWidth()) { vm.open("memory-login", "setup") }
        }
        else -> {}
    }
    AppButton(if (busy) "Checking…" else "Check the database", ButtonKind.Secondary, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        busy = true; result = "Checking…"; memory.checkGraph { _, error -> busy = false; result = error?.let { "Failed: $it" } }
    }
    result?.let { Hint(it, if (it.startsWith("Failed") || it.startsWith("Setup stopped")) Ui.Bad else Ui.Muted) }
}

/** An address that looks like an Aura MCP address in the clipboard, or null. Reading the clipboard is only done when this step is shown. */
private fun clipboardAddress(context: android.content.Context): String? = try {
    val text = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
    text.takeIf { it.startsWith("https://") && ".mcp-instances." in it && !it.contains(' ') }
} catch (e: Exception) {
    null
}
