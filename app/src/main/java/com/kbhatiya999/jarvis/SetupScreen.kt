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
    /** 11/4.3: what the status card at the top of the page shows for this step: a label and whether it is done. */
    val checks: @Composable () -> List<Pair<String, Boolean>> = { emptyList() },
    /** True when the step starts on a website: its button comes before the picture, so nobody scrolls past it. */
    val contentFirst: Boolean = false,
    val content: @Composable () -> Unit = {},
)

/**
 * Setup, step by step: the same order you tested in the jarvis-memory repo, one instruction per screen with the real screenshot under it. It starts at an overview of the
 * parts (keys, memory, the Gemini connector, the Gemini skill, the test) and remembers where you stopped in each. Replaces the card list.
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
    SetupStepId.KEY to "Your Google email and the three keys.",
    SetupStepId.SIGN_IN to "Make a free database in Aura, copy its address, sign in: one page.",
    SetupStepId.DATABASE to "Jarvis looks at the database and sets it up.",
    SetupStepId.CONNECTOR to "Connect Gemini to your memory: one page.",
    SetupStepId.SKILL to "Teach Gemini to be Jarvis: one page.",
    SetupStepId.TEST to "Send one message and check it arrived: one page.",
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

/**
 * 11/4.3: a part of setup is one scrollable page: a status card on top (what is done, what is not, the last thing the sign-in said), then every instruction with its picture in order, then one Done.
 * Before, each instruction was a screen of its own with Next and Back buttons, and nothing said where the sign-in stood until the last one.
 */
@Composable
private fun PartScreen(vm: JarvisViewModel, id: SetupStepId, back: () -> Unit) {
    val settings = vm.jarvis.memory.settings.live()
    val list = stepsFor(vm, id)
    var enlarge by remember { mutableStateOf<Step?>(null) }
    val title = SetupGuide.steps(settings, true).firstOrNull { it.id == id }?.title ?: "Setup"
    Page(title, onBack = back) {
        PartStatus(list)
        list.forEachIndexed { i, step ->
            if (list.size > 1) Text("${i + 1}. ${step.title}", fontSize = 18.sp, fontWeight = FontWeight.Bold) else Text(step.title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(step.text, color = Ui.Muted)
            if (step.contentFirst) step.content()
            step.image?.let { img ->
                Image(
                    painterResource(img), contentDescription = step.title, contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { enlarge = step },
                )
            }
            if (!step.contentFirst) step.content()
        }
        val ready = list.all { it.ready() }
        AppButton("Done", enabled = ready, modifier = Modifier.fillMaxWidth()) { finish(vm, id); back() }
        if (!ready) Hint("Done turns on when everything in the status card at the top is ticked.")
    }
    enlarge?.let { s -> AlertDialog(
        onDismissRequest = { enlarge = null },
        confirmButton = { AppButton("Close", ButtonKind.Text) { enlarge = null } },
        text = { Image(painterResource(s.image!!), contentDescription = s.title, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth()) },
    ) }
}

/** The card at the top of a part: each thing that has to be true, ticked or not, and what the sign-in last said. Nothing when the part has nothing to check. */
@Composable
private fun PartStatus(list: List<Step>) {
    val checks = list.flatMap { it.checks() }
    val said = SignInStatus.message
    if (checks.isEmpty() && said == null) return
    AppCard(tone = if (checks.isNotEmpty() && checks.all { it.second }) CardTone.Plain else CardTone.Highlight) {
        Text(if (checks.isNotEmpty() && checks.all { it.second }) "All done here" else "Where you are", fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        checks.forEach { (label, ok) -> Text((if (ok) "✓ " else "○ ") + label, color = if (ok) Ui.Ok else Ui.Text, fontSize = 15.sp) }
        said?.let { Text(it, color = if (it.startsWith("Failed") || it.startsWith("Sign-in failed") || it.startsWith("Signed in, but")) Ui.Bad else Ui.Muted, fontSize = 13.sp) }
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
    val auraSite: @Composable () -> Unit = { WebButton(WebSite.NEO4J_AURA, "Open Aura and create your free database", AURA_CONSOLE_URL, primary = true, note = "Opens console.neo4j.io in your browser. Sign in with Google.") }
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
            Step("Tell Aura your goal", "In Aura, pick “Build a graph-powered application”. Open Aura first, and sign in with Google.", R.drawable.setup_a1_goal, contentFirst = true, content = auraSite),
            Step("Pick your role", "Choose Student, or whatever fits you.", R.drawable.setup_a2_role),
            Step("Pick the use case", "Pick “Knowledge Graph”.", R.drawable.setup_a3_use_case),
            Step("Create a free instance", "Click “Create a free instance”. No credit card is needed.", R.drawable.setup_a4_free_instance),
            Step("Download the credentials", "Click “Download and continue”. Jarvis does not need the password; keep the file somewhere private.", R.drawable.setup_a5_credentials),
            Step("Open Instances", "Click “Instances” in the left menu.", R.drawable.setup_a6_console_home),
            Step("Inspect your instance", "On the Free instance card (it says RUNNING), click ⋯, then “Inspect”.", R.drawable.setup_a7_instance_menu),
            Step("Copy the MCP URL", "Next to “MCP URL”, tap the copy icon. It looks like https://xxxx.mcp-instances.neo4j.io. Then come back here.", R.drawable.setup_a8_mcp_url, ready = { settings.mcpUrl.isNotBlank() }, checks = { listOf("MCP address pasted" to settings.mcpUrl.isNotBlank()) }) {
                var typed by remember { mutableStateOf(settings.mcpUrl) }
                fun use(v: String) { typed = v; settings.mcpUrl = v.trim(); if (v.isNotBlank()) settings.connectionMode = ConnectionMode.OAUTH }
                val clip = remember { clipboardAddress(context) }
                if (clip != null && typed != clip) AppCard {
                    Text("Found in your clipboard", fontWeight = FontWeight.SemiBold); Text(clip, fontSize = 12.sp, color = Ui.Muted)
                    AppButton("Use this address", modifier = Modifier.fillMaxWidth()) { use(clip) }
                }
                OutlinedTextField(typed, { use(it) }, label = { Text("MCP address") }, placeholder = { Text("https://xxxx.mcp-instances.neo4j.io") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            },
            Step("Turn on tool authentication", "In Aura, pick your organization in the top bar, open Security in the left menu, and turn on “Tool authentication with Aura user” for your instance. Without it sign-in fails. (There is no screenshot of this page yet.)", content = auraSite),
            Step("Sign in", "Jarvis opens Aura's sign-in in your browser and brings you back here, then looks at the database. No database password is kept on this phone.", ready = { settings.oauthSignedIn && settings.graphConnected },
                checks = { listOf("Signed in to Aura" to settings.oauthSignedIn, "Database answered" to settings.graphConnected) }) {
                var status by remember { mutableStateOf<String?>(null) }
                var busy by remember { mutableStateOf(false) }
                var checking by remember { mutableStateOf(false) }
                AppButton(if (settings.oauthSignedIn) "Sign in again" else "Sign in with Aura", if (settings.oauthSignedIn) ButtonKind.Secondary else ButtonKind.Primary, enabled = !busy && settings.mcpUrl.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    busy = true; status = "Opening Aura's sign-in…"; SignInStatus.message = null; SignInStatus.origin = "setup"; SetupState.part = SetupStepId.SIGN_IN
                    memory.startSignIn { page, error -> busy = false; if (page != null) { status = "Finish signing in in the browser. It brings you back here."; openPage(context, page) } else { status = null; SignInStatus.message = "Failed: $error" } }
                }
                status?.let { Hint(it) }
                if (settings.oauthSignedIn && !settings.graphConnected) {
                    AppButton(if (checking) "Checking…" else "Check the database now", ButtonKind.Secondary, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
                        checking = true; SignInStatus.message = "Checking the database…"
                        memory.checkGraph { _, problem -> checking = false; SignInStatus.message = problem?.let { "Signed in, but the database did not answer: $it" } ?: "The database answered." }
                    }
                }
            },
        )
        SetupStepId.DATABASE -> listOf(
            Step("Prepare the database", "Jarvis looks at what the database holds and sets it up when it is empty. It adds none of your data.", ready = { settings.memoryState == MemoryState.READY }) { DatabaseContent(vm) },
        )
        SetupStepId.CONNECTOR -> listOf(
            Step("Open Gemini's Connectors", "Open the Connectors page (the link below) and click “+ Custom”.", R.drawable.setup_c1_connectors, contentFirst = true) { GeminiLink(GeminiPage.CONNECTORS, settings, primary = true) },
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
                Step("Create the skill", "Open Skills (the link below), click “Create”, then “Create manually”.", R.drawable.setup_s1_create, contentFirst = true) { GeminiLink(GeminiPage.SKILLS, settings, primary = true) },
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
