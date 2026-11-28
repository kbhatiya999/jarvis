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
        WebButton(WebSite.NEO4J_AURA, "Create or open your database", AURA_CONSOLE_URL)
        WebButton(WebSite.NEO4J_DOCS, "How the MCP address works", AURA_MCP_GUIDE_URL)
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
