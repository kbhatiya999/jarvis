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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import com.kbhatiya999.jarvis.core.memory.McpOAuth
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.ModelCatalog
import com.kbhatiya999.jarvis.core.memory.ModelOption
import dev.freellm.Provider
import com.kbhatiya999.jarvis.core.memory.Role
import com.kbhatiya999.jarvis.core.memory.Route
import com.kbhatiya999.jarvis.core.memory.Source
import com.kbhatiya999.jarvis.core.memory.TaskClass
import com.kbhatiya999.jarvis.core.memory.Tier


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

/** One detail page of Settings: a Back button to Settings and a title, then [content], which is made of blocks (37/2.7) and puts the [intro] line inside its first one. */
@Composable
internal fun DetailPage(vm: JarvisViewModel, title: String, intro: String, content: @Composable (intro: String) -> Unit) {
    vm.jarvis.memory.settings.changes.observe() // recompose on any change
    Page(title, onBack = { vm.closeScreen() }) {
        content(intro)
    }
}

/** Settings, Memory: where the memory lives (the Neo4j login), testing it and setting the database up. */
@Composable
fun MemoryLoginScreen(vm: JarvisViewModel) = DetailPage(
    vm, "Memory login",
    "View, copy, edit, or verify your Neo4j connection, and sign in.",
) { intro -> NeoSection(vm, intro) }

/** Settings, Export memory: the whole graph to a file in Downloads, read-only. */
@Composable
fun MemoryExportScreen(vm: JarvisViewModel) = DetailPage(
    vm, "Export memory",
    "Writes your whole memory to a file in Downloads: a backup, or what you upload elsewhere to move it into the new layout. It only reads; nothing in your database changes.",
) { intro -> ExportSection(vm, intro) }

@Composable
private fun ExportSection(vm: JarvisViewModel, intro: String) {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    var includePrivate by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<android.net.Uri?>(null) }

    Block("Export memory") {
        Hint(intro)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Include private items")
                Note("Off: private and vault items stay out. Turn it on for a full backup.")
            }
            androidx.compose.material3.Switch(checked = includePrivate, onCheckedChange = { includePrivate = it })
        }
        AppButton(if (busy) "Exporting…" else "Export to Downloads", ButtonKind.Primary, enabled = settings.neo4jConfigured && !busy) {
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
            }
        if (!settings.neo4jConfigured) Note("Connect memory first (Settings, Memory connection).", Ui.Warn)
        status?.let { Text(it, fontSize = 13.sp, color = Ui.Muted) }
        error?.let { Text("Failed: $it", fontSize = 13.sp, color = Ui.Bad) }
        saved?.let { uri -> AppButton("Share…", ButtonKind.Secondary) { ExportFiles.share(context, uri) } }
        Note("The file is plain text: anyone you share it with can read it.", Ui.Warn)
    }
}

@Composable
internal fun Title(text: String) = Text(text, color = Ui.Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))

@Composable
internal fun Note(text: String, color: Color = Ui.Muted) = Text(text, color = color, fontSize = 12.sp)

/** Neo4j Aura's console, opened only when a button is tapped. */
internal const val AURA_CONSOLE_URL = "https://console.neo4j.io"

internal fun openPage(context: android.content.Context, url: String) =
    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))

/**
 * From nothing to a signed-in memory (35/2.3): a [Playbook] of short steps (where the Neo4j database lives, what to switch on in Aura, which address to copy, then sign in), hidden behind "Show steps"
 * once you have done it. [oauth] is the sign-in-with-Aura way (the MCP address); otherwise the database's own address and password.
 */
@Composable
internal fun AuraGuide(oauth: Boolean = true, startOpen: Boolean = true) {
    var open by remember { mutableStateOf(startOpen) }
    if (!open) {
        Block {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Your memory lives in a Neo4j Aura database", fontSize = 13.sp, color = Ui.Muted, modifier = Modifier.weight(1f))
                AppButton("Show steps", ButtonKind.Text, compact = true) { open = true }
            }
        }
        return
    }
    val aura = PlaybookStep("Open Aura", "Sign in. With no instance yet, create a free one.", more = "Jarvis checks what it holds in the next step, and changes nothing before you say so.") {
        WebButton(WebSite.NEO4J_AURA, "Open Aura", AURA_CONSOLE_URL, primary = true, note = "Opens console.neo4j.io in your browser")
    }
    Playbook(
        if (oauth) listOf(
            aura,
            PlaybookStep("Tool authentication", "Organization, Security: turn on “Tool authentication with Aura user”."),
            PlaybookStep("Copy the MCP address", "It is in the instance's details.", more = "Or build it: https://<instance id>.mcp-instances.neo4j.io, with the id from the Instances list. It is not the connection address and not the query API address."),
            PlaybookStep("Paste it and sign in", "Below. Aura's sign-in opens in your browser and brings you back.", more = "No database password is kept on this phone."),
        ) else listOf(
            aura,
            PlaybookStep("Keep the password", "Aura shows it once, in a file you can download."),
            PlaybookStep("Copy the address", "neo4j+s://…databases.neo4j.io, from the instance's page. Paste it below with the user and password, then test."),
        ),
        key = "aura-guide-$oauth", finishLabel = "Hide steps", onFinish = { open = false },
    )
}

@Composable
private fun NeoSection(vm: JarvisViewModel, intro: String) {
    val settings = vm.jarvis.memory.settings.live()
    val oauth = settings.connectionMode == ConnectionMode.OAUTH
    val hasConfig = settings.mcpUrl.isNotBlank() || settings.neo4jUrl.isNotBlank()
    if (!hasConfig) AuraGuide(oauth, startOpen = true)
    Block("How Jarvis reaches your memory") {
        Hint(intro)
        PrefChoice(listOf(true to "Sign in with Aura", false to "Database password"), oauth) { settings.connectionMode = if (it) ConnectionMode.OAUTH else ConnectionMode.PASSWORD }
        if (oauth) OAuthFields(vm) else PasswordBlock(vm)
    }
    if (oauth) {
        Block("Database check & setup") {
            if (settings.graphReady) Text("Database is set up ✓", fontSize = 13.sp, color = Ui.Ok, fontWeight = FontWeight.SemiBold)
            CheckAndSetUp(vm, canRun = settings.oauthSignedIn)
        }
    }
    if (hasConfig) AuraGuide(oauth, startOpen = false)
}

/** Viewing, copying, editing, verifying, and signing in to Aura's MCP server (OAuth). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OAuthFields(vm: JarvisViewModel) {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val savedUrl = settings.mcpUrl
    var url by remember(savedUrl) { mutableStateOf(savedUrl) }
    val normalizedInput = McpOAuth.normalize(url)
    val normalizedSaved = McpOAuth.normalize(savedUrl)
    val dirty = normalizedInput != normalizedSaved
    var result by remember { mutableStateOf<String?>(null) }
    var resultOk by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    val signedIn = settings.oauthSignedIn

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            when {
                dirty -> "Unsaved MCP change"
                signedIn && settings.graphReady -> "Signed in · Database ready"
                signedIn -> "Signed in with Aura"
                savedUrl.isNotBlank() -> "MCP saved · Not signed in"
                else -> "Not set up yet"
            },
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = when {
                dirty -> Ui.Warn
                signedIn -> Ui.Ok
                savedUrl.isNotBlank() -> Ui.Warn
                else -> Ui.Muted
            },
            modifier = Modifier.weight(1f),
        )
        Chip(if (signedIn) "Signed in" else "Signed out", if (signedIn) ChipKind.Ok else ChipKind.Warn)
    }
    CopyBlock("Saved MCP address", savedUrl.ifBlank { "Not set yet" }, enabled = savedUrl.isNotBlank())
    OutlinedTextField(
        url,
        { url = it; result = null; resultOk = null },
        label = { Text("Edit MCP address") },
        placeholder = { Text("https://xxxx.mcp-instances.neo4j.io") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    if (dirty) {
        Note(
            if (signedIn) "Saving a new MCP address clears the previous sign-in so you can sign in to the new address."
            else "Tap Save MCP to keep this address, or Verify MCP to test it without saving first.",
            Ui.Warn,
        )
    } else {
        Note("Only a sign-in token Aura can revoke is kept here. The same address goes in Gemini's connector.")
    }
    val googleEmail = settings.webEmail()
    Note(
        if (googleEmail != null) "Google sign-in email: $googleEmail (Continue with Google)"
        else "Google sign-in email: Not set — add it in Google accounts to pre-fill Aura sign-in.",
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (dirty && normalizedInput.isNotBlank()) {
            AppButton("Save MCP", ButtonKind.Done, enabled = !busy, compact = true) {
                val hadLogin = signedIn
                settings.mcpUrl = normalizedInput
                SignInStatus.message = null
                resultOk = true
                result = if (hadLogin) "Saved new MCP address — tap Sign in with Aura to connect." else "Saved MCP address."
            }
        }
        AppButton(if (busy) "Working…" else "Verify MCP", ButtonKind.Secondary, enabled = !busy && normalizedInput.isNotBlank(), compact = true) {
            busy = true
            resultOk = null
            result = "Verifying MCP…"
            SignInStatus.message = null
            memory.verifyMcp(normalizedInput) { ok, err ->
                busy = false
                if (ok != null) {
                    resultOk = true
                    result = ok
                } else {
                    resultOk = false
                    result = "Failed: ${err ?: "could not verify MCP."}"
                }
            }
        }
        AppButton(
            if (signedIn && !dirty) "Sign in again" else "Sign in with Aura",
            if (!signedIn || dirty) ButtonKind.Primary else ButtonKind.Secondary,
            enabled = !busy && normalizedInput.isNotBlank(),
            compact = true,
        ) {
            if (dirty) settings.mcpUrl = normalizedInput
            busy = true
            resultOk = null
            result = "Opening Aura's sign-in…"
            SignInStatus.message = null
            SignInStatus.origin = "memory-login"
            memory.startSignIn { page, error ->
                busy = false
                if (page != null) {
                    result = GeminiHandOff.launchAuraSignIn(context, settings.webEmail(), page)
                } else {
                    resultOk = false
                    result = "Failed: $error"
                }
            }
        }
        AppButton("Google account", ButtonKind.Open, enabled = !busy, compact = true) { vm.open("google-account", "memory-login") }
        if (signedIn) {
            AppButton("Sign out", ButtonKind.Secondary, enabled = !busy, compact = true) {
                memory.signOut()
                resultOk = null
                result = "Signed out."
                SignInStatus.message = null
            }
        }
        if (dirty) {
            AppButton("Reset", ButtonKind.Text, enabled = !busy, compact = true) {
                url = savedUrl
                result = null
                resultOk = null
            }
        }
    }
    (SignInStatus.message ?: result)?.let { msg ->
        Text(
            msg,
            fontSize = 13.sp,
            color = when {
                msg.startsWith("Failed") || msg.startsWith("Sign-in failed") || resultOk == false -> Ui.Bad
                resultOk == true || msg.startsWith("Signed in to Aura") -> Ui.Ok
                else -> Ui.Muted
            },
        )
    }
}

/** The database's own user and password, over the Query API. The password is kept encrypted on this phone. */
@Composable
private fun PasswordBlock(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    var url by remember { mutableStateOf(settings.neo4jUrl) }
    var user by remember { mutableStateOf(settings.neo4jUser) }
    var password by remember { mutableStateOf(settings.neo4jPassword) }
    var database by remember(settings.neo4jDatabase) { mutableStateOf(settings.neo4jDatabase) }
    Note("The address is on the AuraDB page. The password stays encrypted on this phone. It is the database's own login, with full control of it.")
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
    "Nothing was changed, and Jarvis will not write to it or set it up. Before you delete, reset or replace anything in Aura: read Settings, Memory & Gemini, Connection (⋮ → Setup steps)."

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
        AppButton("Test the connection", ButtonKind.Primary, enabled = !busy && canRun) {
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
        }
        AppButton("Set up memory", ButtonKind.Done, enabled = !busy && canRun) {
            beforeRun(); busy = true; result = "Checking…"
            memory.checkGraph { state, error ->
                if (error != null) { busy = false; result = "Failed: $error" }
                else if (state != null && state.foreign) { busy = false; result = FOREIGN_MESSAGE.format(state.nodes) }
                else setUp()
            }
        }
    }
    result?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Failed") || it.startsWith("Setup stopped")) Ui.Bad else Ui.Muted) }
    Note("Set up memory adds the labels, indexes, Archive, moment slots and your profile node. It is safe to run twice and never deletes or changes anything else.")
}
