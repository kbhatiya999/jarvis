package com.kbhatiya999.jarvis

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.ConnectionMode
import com.kbhatiya999.jarvis.core.memory.GeminiLinks
import com.kbhatiya999.jarvis.core.memory.GeminiSkill
import com.kbhatiya999.jarvis.core.memory.HandOff
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.ModelCatalog
import com.kbhatiya999.jarvis.core.memory.ModelOption
import com.kbhatiya999.jarvis.core.memory.Provider
import com.kbhatiya999.jarvis.core.memory.Role
import com.kbhatiya999.jarvis.core.memory.Route
import com.kbhatiya999.jarvis.core.memory.Source
import com.kbhatiya999.jarvis.core.memory.TaskClass
import com.kbhatiya999.jarvis.core.memory.Tier

private val Accent = Color(0xFF4FC3F7)
private val Amber = Color(0xFFFFC107)

/**
 * Reads `changes`, so the composable that calls this redraws whenever any setting changes. Settings are plain stored values, not Compose
 * state, and Compose skips a child whose arguments look unchanged, so **every composable that shows a setting calls this itself**.
 * (Without it a switch changed the setting but the page kept showing the old position, and the next tap switched it back.)
 */
@Composable
internal fun MemorySettings.live(): MemorySettings {
    changes.observe()
    return this
}

/** A switch bound to one setting, redrawn by itself whenever that setting changes. */
@Composable
internal fun LiveSwitch(settings: MemorySettings, read: MemorySettings.() -> Boolean, write: MemorySettings.(Boolean) -> Unit) {
    settings.live()
    Switch(checked = settings.read(), onCheckedChange = { settings.write(it) })
}

/** One detail page of Settings: a Back button to Settings and a title, then [content]. */
@Composable
internal fun DetailPage(vm: JarvisViewModel, title: String, intro: String, content: @Composable () -> Unit) {
    vm.jarvis.memory.settings.changes.observe() // recompose on any change
    BackHandler { vm.closeScreen() }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { vm.closeScreen() }) { Text("Back") }
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        }
        Text(intro, color = Color.LightGray)
        content()
    }
}

/** Settings, Memory: where the memory lives (the Neo4j login), testing it and setting the database up. */
@Composable
fun MemoryLoginScreen(vm: JarvisViewModel) = DetailPage(
    vm, "Memory login",
    "Jarvis remembers in a Neo4j database. Sign in to it, test the connection, then set the database up once.",
) { NeoSection(vm) }

/** Settings, Models: where requests run, which providers and models, and what each would do now. */
@Composable
fun ModelsScreen(vm: JarvisViewModel) = DetailPage(
    vm, "Models",
    "A request runs on this phone with one of these models, or is copied to the Gemini app when it needs a heavier one.",
) {
    WhatHappens(vm)
    PowerfulSection(vm.jarvis.memory.settings)
    ProvidersSection(vm)
    ModelsSection(vm)
}

/** Settings, Gemini app: the skill, what is copied, and whether to hand off without a phone login. */
@Composable
fun GeminiAppScreen(vm: JarvisViewModel) = DetailPage(
    vm, "Gemini app",
    "Big requests, like a new deadline or a review, run better in the Gemini app. Jarvis copies them from the chat. Gemini needs the memory connector and the Jarvis skill, set up once.",
) { GeminiAppSection(vm) }

/** Settings, Export memory: the whole graph to a file in Downloads, read-only. */
@Composable
fun MemoryExportScreen(vm: JarvisViewModel) = DetailPage(
    vm, "Export memory",
    "Writes your whole memory to a file in Downloads: a backup, or what you upload to Gemini to move it into the new layout. It only reads; nothing in your database changes.",
) { ExportSection(vm) }

@Composable
private fun ExportSection(vm: JarvisViewModel) {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    var includePrivate by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<android.net.Uri?>(null) }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Include private items")
            Note("Off: anything marked private or vault stays out of the file. Turn it on for a backup: a copy without private items is not a full copy. The skill's own text and migrations are never included.")
        }
        androidx.compose.material3.Switch(checked = includePrivate, onCheckedChange = { includePrivate = it })
    }
    Button(
        enabled = settings.neo4jConfigured && !busy,
        onClick = {
            busy = true; error = null; saved = null; status = "Reading…"
            memory.exportAsync(includePrivate, progress = { status = it }) { result, problem ->
                busy = false
                if (result == null) {
                    error = problem; status = null
                } else {
                    val name = "jarvis-memory-" + java.text.SimpleDateFormat("yyyy-MM-dd-HHmm", java.util.Locale.US).format(java.util.Date()) + ".json"
                    val uri = ExportFiles.saveToDownloads(context, name, result.json)
                    if (uri == null) {
                        error = "The file could not be saved (it needs Android 10 or newer)."; status = null
                    } else {
                        saved = uri
                        status = "Saved Download/$name: ${result.nodes} nodes and ${result.relationships} relationships" +
                            (if (result.includesPrivate) " (private items included)" else " (private items left out)") +
                            ". ${result.leftOut} nodes were left out: the skill's own text and migrations" +
                            (if (result.includesPrivate) "." else ", and anything private.")
                    }
                }
            }
        },
    ) { Text(if (busy) "Exporting…" else "Export to Downloads") }
    if (!settings.neo4jConfigured) Note("Connect memory first (Settings, Memory connection).", Amber)
    status?.let { Text(it, fontSize = 13.sp, color = Color.LightGray) }
    error?.let { Text("Failed: $it", fontSize = 13.sp, color = Color(0xFFE57373)) }
    saved?.let { uri -> OutlinedButton(onClick = { ExportFiles.share(context, uri) }) { Text("Share…") } }
    Note("The file holds your memory as plain text. Anyone you share it with can read it. In the Gemini app, attach it from Downloads, or pick Gemini in Share.", Amber)
}

@Composable
internal fun Title(text: String) = Text(text, color = Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))

@Composable
internal fun Note(text: String, color: Color = Color.Gray) = Text(text, color = color, fontSize = 12.sp)

@Composable
private fun SwitchRow(title: String, description: String, settings: MemorySettings, read: MemorySettings.() -> Boolean, write: MemorySettings.(Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title)
            Note(description)
        }
        LiveSwitch(settings, read, write)
    }
}

private fun describe(r: Route) = when (r) {
    is Route.Local -> "runs on this phone with ${r.model}"
    Route.HandOff -> "is copied and opens the Gemini app"
    is Route.VoiceOnly -> "stays with the voice model (${r.reason})"
    is Route.Defer -> "waits (${r.reason})"
}

/** Where a request goes now, with the settings as they are: the quick side first, and the deep side when the quick side says it needs it. */
@Composable
private fun WhatHappens(vm: JarvisViewModel) {
    vm.jarvis.memory.settings.live()
    val memory = vm.jarvis.memory
    Title("What would happen now")
    Text("Any request, first: ${describe(memory.routeFor(Source.TEXT, TaskClass.LIGHT))}", fontSize = 13.sp)
    Text("When the quick model says it needs deeper work: ${describe(memory.routeFor(Source.TEXT, TaskClass.HEAVY))}", fontSize = 13.sp)
    Text("The same by voice: the deep answer comes back later; with powerful models off it is copied for the Gemini app.", fontSize = 13.sp)
    if (!memory.enabled) Note("Memory is off until you add a Neo4j login below, or turn on the Gemini hand-off.", Amber)
}

/** Neo4j's own pages, opened only when a button is tapped. */
internal const val AURA_CONSOLE_URL = "https://console.neo4j.io"
internal const val AURA_MCP_GUIDE_URL = "https://neo4j.com/docs/mcp/current/mcp-for-aura/"

internal fun openPage(context: android.content.Context, url: String) =
    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))

/**
 * From nothing to a signed-in memory: where the Neo4j database lives (Neo4j Aura), what to switch on there, which address to copy, and a button that
 * opens Aura's page. [oauth] is the sign-in-with-Aura way (the MCP address); otherwise the database's own address and password.
 */
@Composable
internal fun AuraGuide(oauth: Boolean = true) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF1E2A44), RoundedCornerShape(10.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Your memory lives in a Neo4j Aura database", fontWeight = FontWeight.Bold, fontSize = 14.sp)
        Text("1. Open Neo4j Aura and sign in. With no instance yet, create one (a free one is enough). Jarvis checks what it holds in the next step, and changes nothing before you say so.", fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { openPage(context, AURA_CONSOLE_URL) }) { Text("Open Neo4j Aura") }
            OutlinedButton(onClick = { openPage(context, AURA_MCP_GUIDE_URL) }) { Text("Neo4j's guide") }
        }
        if (oauth) {
            Text("2. In Aura, pick your organization in the top bar, open Security in the left menu, and turn on \"Tool authentication with Aura user\".", fontSize = 13.sp)
            Text("3. Copy the instance's MCP address: it is in the instance's details, or build it as https://<instance id>.mcp-instances.neo4j.io with the id from the Instances list. It is not the connection address and not the query API address.", fontSize = 13.sp)
            Text("4. Paste it below and sign in. Your browser opens Aura's sign-in and brings you back here. No database password is kept on this phone.", fontSize = 13.sp)
        } else {
            Text("2. Keep the password Aura showed when it created the instance (it is shown once, in a file you can download).", fontSize = 13.sp)
            Text("3. Copy the connection address (neo4j+s://…databases.neo4j.io) from the instance's page, paste it below with the user and password, then test the connection.", fontSize = 13.sp)
        }
    }
}

@Composable
private fun NeoSection(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    val oauth = settings.connectionMode == ConnectionMode.OAUTH
    AuraGuide(oauth)
    Title("How Jarvis reaches your memory")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (oauth) Button(onClick = {}) { Text("Sign in with Aura") } else OutlinedButton(onClick = { settings.connectionMode = ConnectionMode.OAUTH }) { Text("Sign in with Aura") }
        if (!oauth) Button(onClick = {}) { Text("Database password") } else OutlinedButton(onClick = { settings.connectionMode = ConnectionMode.PASSWORD }) { Text("Database password") }
    }
    if (oauth) OAuthBlock(vm) else PasswordBlock(vm)
}

/** Signing in to Aura's MCP server in the browser (OAuth): no database password on this phone. */
@Composable
private fun OAuthBlock(vm: JarvisViewModel) {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    var url by remember { mutableStateOf(settings.mcpUrl) }
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val signedIn = settings.oauthSignedIn
    Note("Only a sign-in token that Aura can revoke is kept on this phone. It is the same address you give the Gemini app's Jarvis Memory connector.")
    OutlinedTextField(
        url, { url = it }, label = { Text("MCP address") }, placeholder = { Text("https://xxxx.mcp-instances.neo4j.io") },
        singleLine = true, modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !busy && url.isNotBlank(), onClick = {
            settings.mcpUrl = url
            busy = true; result = "Opening Aura's sign-in…"; SignInStatus.message = null
            memory.startSignIn { page, error ->
                busy = false
                if (page != null) {
                    result = "Finish signing in in the browser. It brings you back here."
                    openPage(context, page)
                } else {
                    result = "Failed: $error"
                }
            }
        }) { Text(if (signedIn) "Sign in again" else "Sign in with Aura") }
        if (signedIn) OutlinedButton(onClick = { memory.signOut(); result = "Signed out."; SignInStatus.message = null }) { Text("Sign out") }
    }
    Text(if (signedIn) "Signed in." else "Not signed in.", fontSize = 13.sp, color = if (signedIn) Color(0xFF7FE0A8) else Color.Gray)
    (SignInStatus.message ?: result)?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Failed") || it.startsWith("Sign-in failed")) Color(0xFFE57373) else Color.LightGray) }
    CheckAndSetUp(vm, canRun = signedIn && !busy)
}

/** The database's own user and password, over the Query API. The password is kept encrypted on this phone. */
@Composable
private fun PasswordBlock(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    var url by remember { mutableStateOf(settings.neo4jUrl) }
    var user by remember { mutableStateOf(settings.neo4jUser) }
    var password by remember { mutableStateOf(settings.neo4jPassword) }
    var database by remember { mutableStateOf(settings.neo4jDatabase) }
    Note("The address is on the AuraDB page (neo4j+s://…databases.neo4j.io). The phone talks to it over HTTPS and keeps the password encrypted on this device only. This is the database's own login, with full control of it.")
    OutlinedTextField(url, { url = it }, label = { Text("Address") }, placeholder = { Text("neo4j+s://xxxx.databases.neo4j.io") }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(user, { user = it }, label = { Text("User") }, singleLine = true, modifier = Modifier.weight(1f))
        OutlinedTextField(database, { database = it }, label = { Text("Database") }, singleLine = true, modifier = Modifier.weight(1f))
    }
    OutlinedTextField(
        password, { password = it }, label = { Text("Password") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
    )
    CheckAndSetUp(vm, canRun = url.isNotBlank() && password.isNotEmpty()) {
        settings.neo4jUrl = url; settings.neo4jUser = user; settings.neo4jPassword = password; settings.neo4jDatabase = database
    }
}

private const val FOREIGN_MESSAGE = "Connected. This database already holds %d nodes that are not in the new layout, probably your earlier Jarvis memory. " +
    "Nothing was changed, and Jarvis will not write to it or set it up. Before you delete, reset or replace anything in Aura: read Settings, Setup, Prepare the database."

/** "Test the connection" and "Set up memory", the same for both ways in. [beforeRun] saves what was typed. */
@Composable
private fun CheckAndSetUp(vm: JarvisViewModel, canRun: Boolean, beforeRun: () -> Unit = {}) {
    val memory = vm.jarvis.memory
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun setUp() {
        busy = true
        memory.setUpGraph { result = it; busy = false }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = !busy && canRun, onClick = {
            beforeRun(); busy = true; result = "Connecting…"
            memory.checkGraph { state, error ->
                busy = false
                result = when {
                    error != null -> "Failed: $error"
                    state == null -> "Failed."
                    state.ready -> "Connected. Memory is set up (${state.nodes} nodes)."
                    state.foreign -> FOREIGN_MESSAGE.format(state.nodes)
                    else -> "Connected. The database is empty: tap Set up memory."
                }
            }
        }) { Text("Test the connection") }
        OutlinedButton(enabled = !busy && canRun, onClick = {
            beforeRun(); busy = true; result = "Checking…"
            memory.checkGraph { state, error ->
                if (error != null) { busy = false; result = "Failed: $error" }
                else if (state != null && state.foreign) { busy = false; result = FOREIGN_MESSAGE.format(state.nodes) }
                else setUp()
            }
        }) { Text("Set up memory") }
    }
    result?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Failed") || it.startsWith("Setup stopped")) Color(0xFFE57373) else Color.LightGray) }
    Note("Set up memory creates the labels, indexes and the Archive, the seven moment slots and your profile node. It adds no data of yours, is safe to run twice, and refuses a database that already holds anything else: it never deletes or changes what is there.")
}

@Composable
private fun PowerfulSection(settings: MemorySettings) {
    settings.live()
    Title("Powerful models")
    SwitchRow(
        "Run everything on this phone",
        "On: every request runs here, with Groq and OpenRouter as well as Gemini, and nothing is handed to the Gemini app. " +
            "Off: light requests run here on Gemini; heavy ones are copied to the Gemini app.",
        settings, { powerful }, { powerful = it },
    )
    if (settings.live().powerful) Note("Privacy: Groq and OpenRouter see what a request reads. Private notes stay hidden from them unless you allow it below; the vault never goes to them.", Amber)
}

@Composable
private fun GeminiAppSection(vm: JarvisViewModel) {
    val context = LocalContext.current
    val settings = vm.jarvis.memory.settings.live()
    var copied by remember { mutableStateOf<String?>(null) }
    val address = settings.mcpUrl
    val instructions = remember { GeminiSkill.instructions() }
    fun copy(key: String, text: String) { copyText(context, text); copied = key }

    AccountPicker(settings)
    // Every write of the skill carries its version: when Gemini's last write came from an older one, the instructions there need replacing.
    vm.jarvis.memory.workingSet.observe()
    vm.jarvis.memory.currentWorkingSet()?.geminiSkillVersion?.let { v ->
        if (v != com.kbhatiya999.jarvis.core.memory.SkillText.SKILL_VERSION) Note(
            "Gemini's Jarvis still runs version $v of the skill; this app has version ${com.kbhatiya999.jarvis.core.memory.SkillText.SKILL_VERSION}. " +
                "Open the skills page, select all of the skill's instructions and paste the ones below in their place" +
                (if (settings.convertStage == "FORMING" || settings.convertStage == "CHECKING") " (while the conversion is not finished, paste the convert instructions instead)." else "."),
            Amber,
        )
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text("Open Gemini in the browser, not the Gemini app")
            Note("Off: a hand-off opens the Gemini app, which uses whichever Google account is signed in inside it. On: it opens gemini.google.com in the browser as account ${settings.geminiAccount} above, the one that holds the skill.")
        }
        LiveSwitch(settings, { handOffInBrowser }, { handOffInBrowser = it })
    }
    NumberedStep(1, "Add the memory connector in Gemini", "On the web, open the Connectors page and add a custom app (MCP) with these two values. Leave Client ID and secret empty.") {
        GeminiButton("Open the connectors page", settings, GeminiLinks::connectors)
        CopyField("Connector name", GeminiSkill.CONNECTOR_NAME, copied == "cname") { copy("cname", GeminiSkill.CONNECTOR_NAME) }
        CopyField("MCP address", address.ifBlank { "Not set: sign in first (Settings, Memory connection)" }, copied == "caddr", enabled = address.isNotBlank()) { copy("caddr", address) }
        Note("In Aura, under Organization, Security, \"Tool authentication with Aura user\" must be on for the instance.")
    }
    NumberedStep(2, "Create the skill in Gemini", "On the web, open the Skills page, then Create, Create manually. A skill has three parts: paste each into its field.") {
        GeminiButton("Open the skills page", settings, GeminiLinks::skills)
        CopyField("Name", GeminiSkill.NAME, copied == "sname") { copy("sname", GeminiSkill.NAME) }
        CopyField("Description", GeminiSkill.DESCRIPTION, copied == "sdesc") { copy("sdesc", GeminiSkill.DESCRIPTION) }
        CopyField("Instructions", "${instructions.length} characters: " + instructions.take(110).replace('\n', ' ') + "…", copied == "sinst") { copy("sinst", instructions) }
        Note("Run it in a Task chat in Gemini, not Chat. The chat is where you paste and use the skill:")
        GeminiButton("Open a Gemini chat", settings, GeminiLinks::chat)
    }
    NumberedStep(3, "Tell Jarvis it is there", "Then big requests are copied to Gemini from the chat, even if this phone is not signed in to memory.") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Skill is in Gemini", modifier = Modifier.weight(1f))
            LiveSwitch(settings, { skillAdded }, { skillAdded = it })
        }
    }
    Note("When a request suits Gemini better, the chat shows a card with the text and a Copy and open Gemini button. The same steps are in docs/v3/gemini-skill.md.")
}

/** One value to paste into Gemini: its name, what it holds (a short preview) and a button that copies all of it. */
@Composable
internal fun CopyField(label: String, shown: String, copied: Boolean, enabled: Boolean = true, onCopy: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, fontSize = 13.sp, color = Color.LightGray)
        Text(
            shown,
            fontSize = 12.sp,
            maxLines = 3,
            color = Color.Gray,
            modifier = Modifier.fillMaxWidth().background(Color(0xFF0F1626), androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).padding(8.dp),
        )
        OutlinedButton(enabled = enabled, onClick = onCopy) { Text(if (copied) "Copied" else "Copy $label") }
    }
}

@Composable
private fun NumberedStep(n: Int, title: String, text: String, action: @Composable () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Text("$n", color = Accent, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, fontWeight = FontWeight.Bold)
            Note(text)
            action()
        }
    }
}

@Composable
private fun ProvidersSection(vm: JarvisViewModel) {
    vm.jarvis.memory.settings.live()
    val memory = vm.jarvis.memory
    val settings = memory.settings
    Title("Providers")
    KeySummary(vm, Provider.GEMINI, settings, memory)
    Note("Free tier only: the Gemini models listed here are the ones Google lists as free of charge (checked 2026-11-28). The paid-only ones are left out. Whether a model works with your key is what the test says.")
    Note("It is free only while this key's project has no billing account. If you ever linked one, every call is billed, even to these models. Check the Billing Tier column of your project:", Amber)
    StudioProjectsButton(settings)
    Note("On the free tier Google may use what is sent to improve its products. Jarvis sends notes and results through it when it runs a request on this phone.", Amber)
    KeySummary(vm, Provider.GROQ, settings, memory)
    KeySummary(vm, Provider.OPENROUTER, settings, memory)
}

/** One provider in Settings: the key in use by name with its status, the way to test it, and the way to its page or to the other keys. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeySummary(vm: JarvisViewModel, p: Provider, settings: MemorySettings, memory: Memory) {
    settings.live()
    val keys = settings.keyEntries(p)
    val active = settings.activeKey(p)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "${p.label}: " + if (active != null && settings.key(p) != null) "${active.label} …${settings.key(p)!!.takeLast(4)}" else "no key",
            fontSize = 13.sp, modifier = Modifier.weight(1f),
        )
        if (active != null) KeyStatusChip(settings.keyHealth(p, active.id))
    }
    if (active != null) Note(healthLine(settings.keyHealth(p, active.id)), if (settings.keyHealth(p, active.id)?.ok == false) Color(0xFFE57373) else Color.Gray)
    if (keys.size > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            keys.forEach { k -> androidx.compose.material3.FilterChip(selected = k.id == active?.id, onClick = { settings.useKey(p, k.id) }, label = { Text(k.label) }) }
        }
    }
    if (keys.isEmpty()) KeyPageButton(p, settings)
    OutlinedButton(onClick = { vm.open("accounts", "models") }) { Text(if (keys.isEmpty()) "Add a ${p.label} key" else "Keys, page links and tests") }
    if (active != null && settings.key(p) != null) {
        TestKeyRow(p, active.id, memory)
        if (p != Provider.GEMINI) SwitchRow("Let ${p.label} see private notes", "Off: only normal notes are read by this provider. The vault is never sent.", settings, { allowPrivate(p) }, { setAllowPrivate(p, it) })
    }
    if (p != Provider.GEMINI) Note(if (settings.live().powerful) "Used only while powerful models is on." else "Not used while powerful models is off.")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelsSection(vm: JarvisViewModel) {
    vm.jarvis.memory.settings.live()
    val settings = vm.jarvis.memory.settings
    val allowed = (if (settings.powerful) settings.keys else settings.keys.intersect(setOf(Provider.GEMINI))).toSet()
    Title("Models")
    Note("Voice: Gemini Live (fixed). Tick the models that may answer light requests and heavy ones. The first ticked model in the list whose provider is usable answers; if it fails, the next ticked one does, and nothing unticked is ever used. Newest first within each provider; every free model with a free tier is listed. Free models may be slow or limited.")
    ModelChecklist(vm.jarvis.memory, allowed)

    Title("Add my own model name")
    Note("For a model that is not in the lists. The name is sent to the provider unchanged; if it is refused, Jarvis tells you and goes back to the last model that worked. The key test (Providers, above) asks each ticked one and shows which answer.")
    Provider.entries.forEach { p ->
        var typed by remember(p) { mutableStateOf("") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(typed, { typed = it }, label = { Text("${p.label} model id") }, singleLine = true, modifier = Modifier.weight(1f))
            Button(enabled = typed.isNotBlank(), onClick = { settings.addCustom(p, typed); typed = "" }) { Text("Add") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            settings.custom(p).forEach { id -> AssistChip(onClick = { settings.removeCustom(p, id) }, label = { Text("$id  ✕") }) }
        }
    }
}

private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** "2026-11-12" or "2026-11" as "Nov 2026". */
private fun monthYear(released: String?): String? {
    val parts = released?.split('-') ?: return null
    val month = parts.getOrNull(1)?.toIntOrNull()?.let { MONTHS.getOrNull(it - 1) } ?: return parts.firstOrNull()
    return "$month ${parts[0]}"
}

/**
 * Every model, grouped by provider and newest first, with a Light and a Heavy checkbox each. A provider that cannot be used now (no key, or powerful models is off) is
 * shown dimmed with the reason, but can still be ticked ahead of time. Under a model, the result of the last key test for it, if there was one.
 */
@Composable
private fun ModelChecklist(memory: Memory, allowed: Set<Provider>) {
    val settings = memory.settings.live()
    val listed = ModelCatalog.listed(settings.customModels)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.weight(1f))
        Text("Light", fontSize = 12.sp, color = Color.LightGray, modifier = Modifier.width(52.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text("Heavy", fontSize = 12.sp, color = Color.LightGray, modifier = Modifier.width(52.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
    Provider.entries.forEach { p ->
        val options = listed.filter { it.provider == p }
        if (options.isEmpty()) return@forEach
        val usable = p in allowed
        val why = when {
            usable -> ""
            settings.key(p) == null -> " · no key"
            else -> " · not used while powerful models is off"
        }
        Text("${p.label}$why", fontWeight = FontWeight.Bold, color = if (usable) Color.White else Color.Gray, modifier = Modifier.padding(top = 8.dp))
        if (p == Provider.GROQ) Note("Groq's own pages could not be read when this list was made: it is from reports of its free plan (2026-11-24). The key test says which of these your key can really use.", Amber)
        options.filter { it.tier != Tier.PAID }.forEach { ModelRow(it, usable, settings) }
        val paid = options.filter { it.tier == Tier.PAID }
        if (paid.isNotEmpty()) {
            Note("Paid: these cost money and are never ticked unless you tick them.", Amber)
            paid.forEach { ModelRow(it, usable, settings) }
        }
    }
    TaskClass.entries.forEach { c ->
        val name = if (c == TaskClass.LIGHT) "light" else "heavy"
        if (settings.chosen(c).isEmpty()) Note("Nothing is ticked for $name requests: the first suggested model is used.", Amber)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = settings.hasOwnChoice(TaskClass.LIGHT), onClick = { settings.resetChosen(TaskClass.LIGHT) }) { Text("Suggested light") }
        OutlinedButton(enabled = settings.hasOwnChoice(TaskClass.HEAVY), onClick = { settings.resetChosen(TaskClass.HEAVY) }) { Text("Suggested heavy") }
    }
    Note("The ✓ and ✗ under a model are the last key test (Providers above, or Accounts and keys).")
}

@Composable
private fun ModelRow(o: ModelOption, usable: Boolean, settings: MemorySettings) {
    settings.live() // a row is skipped when its arguments look unchanged, so it must subscribe itself or a tick would not redraw
    val test = settings.activeKey(o.provider)?.let { k -> settings.pingResults(o.provider, k.id).firstOrNull { it.model == o.id } }
    val sub = listOfNotNull(
        monthYear(o.released), if (o.preview) "preview" else null,
        when (o.tier) { Tier.FREE -> "free"; Tier.PAID -> "paid"; Tier.UNKNOWN -> "price not checked" },
    ).joinToString(" · ")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(o.label, fontSize = 14.sp, color = if (usable) Color.White else Color.Gray)
            Text(sub, fontSize = 11.sp, color = Color.Gray)
            if (test != null) Text(if (test.ok) "✓ ${test.note}" else "✗ ${test.note}", fontSize = 11.sp, color = if (test.ok) Color(0xFF7FE0A8) else Color(0xFFE57373))
        }
        androidx.compose.material3.Checkbox(checked = settings.isChecked(TaskClass.LIGHT, o.ref), onCheckedChange = { settings.setChecked(TaskClass.LIGHT, o.ref, it) }, modifier = Modifier.width(52.dp))
        androidx.compose.material3.Checkbox(checked = settings.isChecked(TaskClass.HEAVY, o.ref), onCheckedChange = { settings.setChecked(TaskClass.HEAVY, o.ref, it) }, modifier = Modifier.width(52.dp))
    }
}
