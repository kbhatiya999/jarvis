package com.kbhatiya999.jarvis

import androidx.activity.compose.BackHandler
import kotlinx.coroutines.launch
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.ConnectionMode
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.ModelCatalog
import com.kbhatiya999.jarvis.core.memory.ModelOption
import dev.freellm.Provider
import com.kbhatiya999.jarvis.core.memory.Role
import com.kbhatiya999.jarvis.core.memory.Route
import com.kbhatiya999.jarvis.core.memory.Source
import com.kbhatiya999.jarvis.core.memory.TaskClass
import com.kbhatiya999.jarvis.core.memory.Tier
import com.kbhatiya999.jarvis.living.LocalLook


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
    Switch(checked = settings.read(), onCheckedChange = { settings.write(it) }, colors = monolithSwitchColors())
}

/** One detail page of Settings: a Back button to Settings and a title, then [content], which is made of blocks (37/2.7) and puts the [intro] line inside its first one. */
@Composable
internal fun DetailPage(vm: JarvisViewModel, title: String, intro: String, content: @Composable (intro: String) -> Unit) {
    vm.jarvis.app.choices.changes.observe() // recompose on any change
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
    val look = LocalLook.current
    val context = LocalContext.current
    val setup = vm.jarvis.app.setup
    val settings = vm.jarvis.app.choices.live()
    var includePrivate by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<android.net.Uri?>(null) }

    Block("Export memory") {
        Hint(intro)
        val look = LocalLook.current
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Include private items", color = look.text)
                Note("Off: private and vault items stay out. Turn it on for a full backup.")
            }
            androidx.compose.material3.Switch(checked = includePrivate, onCheckedChange = { includePrivate = it }, colors = monolithSwitchColors())
        }
        AppButton(if (busy) "Exporting…" else "Export to Downloads", ButtonKind.Primary, enabled = settings.neo4jConfigured && !busy) {
                busy = true; error = null; saved = null; status = "Reading…"
                setup.exportAsync(includePrivate, progress = { status = it }) { result, problem ->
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
        if (!settings.neo4jConfigured) Note("Connect memory first (Settings, Memory connection).", look.amber)
        status?.let { Text(it, fontSize = 13.sp, color = look.muted) }
        error?.let { Text("Failed: $it", fontSize = 13.sp, color = look.red) }
        saved?.let { uri -> AppButton("Share…", ButtonKind.Secondary) { ExportFiles.share(context, uri) } }
        Note("The file is plain text: anyone you share it with can read it.", look.amber)
    }
}

@Composable
internal fun Title(text: String) = Text(text, color = LocalLook.current.text, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))

@Composable
internal fun Note(text: String, color: Color = Color.Unspecified) = Text(text, color = if (color == Color.Unspecified) LocalLook.current.muted else color, fontSize = 13.sp)

/** Neo4j Aura's console, opened only when a button is tapped. */
internal const val AURA_CONSOLE_URL = "https://console.neo4j.io"

internal fun openPage(context: android.content.Context, url: String) =
    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))

/**
 * 10-step onboarding guide tucked behind a collapsible toggle for returning users and expanded by default only when credentials are unconfigured.
 */
@Composable
internal fun FirstTimeSetupGuide(startOpen: Boolean, onOpenSetup: (() -> Unit)? = null) {
    val look = LocalLook.current
    var open by remember(startOpen) { mutableStateOf(startOpen) }
    Block("First-time setup guide (10 steps)") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (open) "Hide the initial Aura + Gemini setup wizard." else "Returning user? Collapsed — expand only when setting up a new database.",
                fontSize = 13.sp, color = look.muted, modifier = Modifier.weight(1f),
            )
            AppButton(if (open) "Hide guide" else "Show guide", ButtonKind.Text, compact = true) { open = !open }
        }
    }
    if (open) {
        Playbook(
            listOf(
                PlaybookStep("Open Neo4j Aura", "Sign in at console.neo4j.io and create or choose your AuraDB instance.") {
                    WebButton(WebSite.NEO4J_AURA, "Open Aura", AURA_CONSOLE_URL, primary = true, note = "Opens console.neo4j.io in your browser")
                },
                PlaybookStep("Enable tool auth", "In Aura Organization → Security, turn on “Tool authentication with Aura user”."),
                PlaybookStep("Copy the MCP address", "Copy https://<instance id>.mcp-instances.neo4j.io from your instance details."),
                PlaybookStep("Set Google email", "Save your Google email under Settings → Google accounts (Continue with Google)."),
                PlaybookStep("Sign in with Aura", "Paste the MCP URL above/below and tap Sign in / Reconnect."),
                PlaybookStep("Prepare database", "Tap Test the connection, then Set up memory (safe to run anytime)."),
                PlaybookStep("Add Gemini connector", "In Gemini Customize → Connectors, add custom connector “Jarvis Memory” with your MCP URL."),
                PlaybookStep("Authorize connector", "Leave Client ID and secret empty, click Connect, and accept Neo4j Aura OAuth."),
                PlaybookStep("Allow tools & add skills", "Set Get Neo4j Schema, Read Cypher, and Write Cypher to Always allow; recreate jarvis & jarvis-usage."),
                PlaybookStep("Verify in Gemini", "Send Verify in Gemini in a fresh Task chat so Contract version syncs back to Jarvis.") {
                    onOpenSetup?.let { openVisual ->
                        AppButton("With pictures", ButtonKind.Secondary, compact = true) { openVisual() }
                    }
                },
            ),
            key = "first-time-10-step-guide",
            finishLabel = "Hide guide",
            onFinish = { open = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NeoSection(vm: JarvisViewModel, intro: String) {
    val look = LocalLook.current
    val context = LocalContext.current
    val setup = vm.jarvis.app.setup
    val settings = vm.jarvis.app.choices.live()
    val oauth = settings.connectionMode == ConnectionMode.OAUTH
    val hasConfig = settings.hasSavedMemoryConfig
    var quickBusy by remember { mutableStateOf(false) }
    var quickMsg by remember { mutableStateOf<String?>(null) }
    var quickOk by remember { mutableStateOf<Boolean?>(null) }

    if (hasConfig) {
        Block("Quick Reconnect", tone = if (!settings.neo4jConfigured) CardTone.Highlight else CardTone.Plain) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when {
                        settings.neo4jConfigured && settings.graphReady -> "Saved endpoint · Connected & ready"
                        settings.neo4jConfigured -> "Saved endpoint · Signed in"
                        else -> "Saved endpoint · Sign in expired or signed out"
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (settings.neo4jConfigured) look.go else look.amber,
                    modifier = Modifier.weight(1f),
                )
                Chip(if (settings.neo4jConfigured) "Ready" else "Reconnect", if (settings.neo4jConfigured) ChipKind.Ok else ChipKind.Warn)
            }
            if (oauth && settings.mcpUrl.isNotBlank()) {
                CopyBlock("MCP server URL", settings.mcpUrl)
                val googleEmail = settings.webEmail()
                Note(
                    if (googleEmail != null) "Auth: Aura OAuth · Google $googleEmail"
                    else "Auth: Aura OAuth · set Google email to pre-fill",
                )
            } else if (settings.neo4jUrl.isNotBlank()) {
                CopyBlock("Database address", settings.neo4jUrl)
                Note("Auth: User ${settings.neo4jUser} · Database ${settings.neo4jDatabase}")
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (oauth && settings.mcpUrl.isNotBlank()) {
                    AppButton(if (quickBusy) "Opening…" else "Sign in / Reconnect", ButtonKind.Primary, enabled = !quickBusy, compact = true) {
                        quickBusy = true; quickOk = null; quickMsg = "Opening Aura's sign-in…"; SignInStatus.message = null; SignInStatus.origin = "memory-login"
                        setup.startSignIn { page, error ->
                            quickBusy = false
                            if (page != null) {
                                quickMsg = GeminiHandOff.launchAuraSignIn(context, settings.webEmail(), page)
                            } else {
                                quickOk = false
                                quickMsg = "Failed: $error"
                            }
                        }
                    }
                    AppButton("Verify MCP", ButtonKind.Secondary, enabled = !quickBusy, compact = true) {
                        quickBusy = true; quickOk = null; quickMsg = "Verifying MCP…"
                        setup.verifyMcp(settings.mcpUrl) { ok, err ->
                            quickBusy = false
                            quickOk = ok != null
                            quickMsg = ok ?: "Failed: ${err ?: "could not verify MCP."}"
                        }
                    }
                } else {
                    AppButton(if (quickBusy) "Checking…" else "Sign in / Reconnect", ButtonKind.Primary, enabled = !quickBusy && settings.neo4jUrl.isNotBlank(), compact = true) {
                        quickBusy = true; quickOk = null; quickMsg = "Checking…"
                        setup.checkGraph { state, error ->
                            quickBusy = false
                            quickOk = error == null
                            quickMsg = error?.let { "Failed: $it" }
                                ?: if (state?.ready == true) "Connected. Memory is ready." else "Connected."
                        }
                    }
                }
                AppButton("Google account", ButtonKind.Open, enabled = !quickBusy, compact = true) { vm.open("google-account", "memory-login") }
            }
            (SignInStatus.message ?: quickMsg)?.let { msg ->
                Text(
                    msg,
                    fontSize = 13.sp,
                    color = when {
                        msg.startsWith("Failed") || msg.startsWith("Sign-in failed") || quickOk == false -> look.red
                        quickOk == true || msg.startsWith("Signed in to Aura") -> look.go
                        else -> look.muted
                    },
                )
            }
        }
    } else {
        FirstTimeSetupGuide(startOpen = true) { vm.open("setup", "memory-login") }
    }
    Block("How Jarvis reaches your memory") {
        Hint(intro)
        PrefChoice(listOf(true to "Sign in with Aura", false to "Database password"), oauth) { settings.connectionMode = if (it) ConnectionMode.OAUTH else ConnectionMode.PASSWORD }
        if (oauth) OAuthFields(vm) else PasswordBlock(vm)
    }
    if (oauth) {
        Block("Database check & setup") {
            if (settings.graphReady) Text("Database is set up ✓", fontSize = 13.sp, color = look.go, fontWeight = FontWeight.SemiBold)
            CheckAndSetUp(vm, canRun = settings.oauthSignedIn)
        }
    }
    if (hasConfig) FirstTimeSetupGuide(startOpen = false) { vm.open("setup", "memory-login") }
}

/** Viewing, copying, editing, verifying, and signing in to Aura's MCP server (OAuth). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OAuthFields(vm: JarvisViewModel) {
    val look = LocalLook.current
    val context = LocalContext.current
    val setup = vm.jarvis.app.setup
    val settings = vm.jarvis.app.choices.live()
    val savedUrl = settings.mcpUrl
    var url by remember(savedUrl) { mutableStateOf(savedUrl) }
    val normalizedInput = setup.normalizeMcpUrl(url)
    val normalizedSaved = setup.normalizeMcpUrl(savedUrl)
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
                dirty -> look.amber
                signedIn -> look.go
                savedUrl.isNotBlank() -> look.amber
                else -> look.muted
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
        colors = monolithFieldColors(),
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    )
    if (dirty) {
        Note(
            if (signedIn) "Saving a new MCP address clears the previous sign-in so you can sign in to the new address."
            else "Tap Save MCP to keep this address, or Verify MCP to test it without saving first.",
            look.amber,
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
            setup.verifyMcp(normalizedInput) { ok, err ->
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
            setup.startSignIn { page, error ->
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
                setup.signOut()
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
                msg.startsWith("Failed") || msg.startsWith("Sign-in failed") || resultOk == false -> look.red
                resultOk == true || msg.startsWith("Signed in to Aura") -> look.go
                else -> look.muted
            },
        )
    }
}

private const val CREDENTIALS_FILE_NAME = "jarvis-neo4j-credentials.txt"
private const val DRIVE_PACKAGE = "com.google.android.apps.docs"
private const val DRIVE_SEARCH_URL = "https://drive.google.com/drive/search?q=$CREDENTIALS_FILE_NAME"
private const val CRED_FILE_PREFS = "jarvis_memory_file"
private const val CRED_FILE_URI_KEY = "credentials_uri"
private const val MAX_CRED_FILE_CHARS = 20_000

private data class CredFormValues(val url: String, val user: String, val password: String, val database: String)
private enum class FilledTone { Ok, Warn, Error, Muted }

private fun loadRememberedCredUri(context: android.content.Context): android.net.Uri? =
    context.applicationContext
        .getSharedPreferences(CRED_FILE_PREFS, android.content.Context.MODE_PRIVATE)
        .getString(CRED_FILE_URI_KEY, null)
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() }

private fun saveRememberedCredUri(context: android.content.Context, uri: android.net.Uri) {
    context.applicationContext
        .getSharedPreferences(CRED_FILE_PREFS, android.content.Context.MODE_PRIVATE)
        .edit()
        .putString(CRED_FILE_URI_KEY, uri.toString())
        .apply()
}

private fun clearRememberedCredUri(context: android.content.Context) {
    context.applicationContext
        .getSharedPreferences(CRED_FILE_PREFS, android.content.Context.MODE_PRIVATE)
        .edit()
        .remove(CRED_FILE_URI_KEY)
        .apply()
}

private fun takeCredUriPermissions(context: android.content.Context, uri: android.net.Uri) {
    val resolver = context.contentResolver
    val rw = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    val r = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
    if (runCatching { resolver.takePersistableUriPermission(uri, rw) }.isFailure) {
        runCatching { resolver.takePersistableUriPermission(uri, r) }
    }
}

private fun readTextFromUri(context: android.content.Context, uri: android.net.Uri): String? =
    runCatching {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(MAX_CRED_FILE_CHARS + 1) }
    }.getOrNull()

private fun writeTextToUri(context: android.content.Context, uri: android.net.Uri, text: String): Boolean =
    runCatching {
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: return@runCatching false
        stream.bufferedWriter().use { it.write(text) }
        true
    }.getOrDefault(false)

/** The database's own user and password, over the Query API. The password is kept encrypted on this phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PasswordBlock(vm: JarvisViewModel) {
    val settings = vm.jarvis.app.choices.live()
    val setup = vm.jarvis.app.setup
    val initialDraft = remember { settings.neo4jLoginDraft }
    var url by remember { mutableStateOf(initialDraft?.url ?: settings.neo4jUrl) }
    var user by remember { mutableStateOf(initialDraft?.user ?: settings.neo4jUser) }
    var password by remember { mutableStateOf(initialDraft?.password ?: settings.neo4jPassword) }
    var database by remember { mutableStateOf(initialDraft?.database ?: settings.neo4jDatabase) }
    var hasDraft by remember { mutableStateOf(initialDraft != null) }
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var filled by remember { mutableStateOf<String?>(null) }
    var filledTone by remember { mutableStateOf(FilledTone.Muted) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var testResultTone by remember { mutableStateOf(FilledTone.Muted) }
    var testBusy by remember { mutableStateOf(false) }
    var rememberedUri by remember { mutableStateOf(loadRememberedCredUri(context)) }
    var loadedUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var loadedFileText by remember { mutableStateOf<String?>(null) }
    var loadedSnapshot by remember { mutableStateOf<CredFormValues?>(null) }
    var showPassword by remember { mutableStateOf(false) }
    var focusPasswordTick by remember { mutableStateOf(0) }
    val passwordFocus = remember { FocusRequester() }
    var askOverwrite by remember { mutableStateOf(false) }
    var savingFile by remember { mutableStateOf(false) }
    var saveFileFailed by remember { mutableStateOf(false) }
    var askSave by remember { mutableStateOf(false) }

    fun persistDraft(u: String = url, usr: String = user, pw: String = password, db: String = database) {
        val draft = com.kbhatiya999.jarvis.core.memory.Neo4jLoginDraft(u, usr, pw, db)
        settings.neo4jLoginDraft = draft.takeUnless { it.isEmpty }
        hasDraft = !draft.isEmpty
    }

    LaunchedEffect(focusPasswordTick) {
        if (focusPasswordTick > 0) runCatching { passwordFocus.requestFocus() }
    }

    /**
     * 105/1.1, 145/40.101, 145/40.102: fills all 4 boxes from Aura's credentials file or paste (clearing stale
     * values from any earlier paste/file), saves the encrypted draft immediately, and reports box names only.
     */
    fun fill(text: String?): CredFormValues? {
        val c = text?.let { com.kbhatiya999.jarvis.core.memory.AuraCredentials.parse(it) }
        if (text == null || c == null) {
            filled = "That is not Aura's credentials text. It should have lines like NEO4J_URI=… and NEO4J_PASSWORD=…"
            filledTone = FilledTone.Muted
            return null
        }
        val placeholderPassword = com.kbhatiya999.jarvis.core.memory.AuraCredentials.hasPlaceholderPassword(text)
        val newUrl = c.url.orEmpty()
        val newUser = c.user.orEmpty()
        val newPassword = if (placeholderPassword) "" else c.password.orEmpty()
        val newDatabase = c.database.orEmpty()
        url = newUrl
        user = newUser
        password = newPassword
        database = newDatabase
        persistDraft(newUrl, newUser, newPassword, newDatabase)
        val filledNames = c.filledFieldNames()
        val missingNames = c.missingFieldNames()
        filled = com.kbhatiya999.jarvis.core.memory.AuraCredentials.fillSummaryMessage(filledNames, missingNames, placeholderPassword)
        filledTone = when {
            placeholderPassword -> FilledTone.Warn
            missingNames.isEmpty() -> FilledTone.Ok
            else -> FilledTone.Muted
        }
        if (placeholderPassword) focusPasswordTick++
        testResult = null
        return CredFormValues(newUrl, newUser, newPassword, newDatabase)
    }

    fun loadFromUri(uri: android.net.Uri, fromSaved: Boolean, fallbackPicker: () -> Unit) {
        scope.launch {
            val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                readTextFromUri(context, uri)
            }
            if (text == null) {
                if (fromSaved) {
                    clearRememberedCredUri(context)
                    rememberedUri = null
                    loadedUri = null
                    loadedFileText = null
                    loadedSnapshot = null
                    saveFileFailed = false
                    filled = "Your saved file could not be opened. Choose it again."
                    filledTone = FilledTone.Warn
                    fallbackPicker()
                } else {
                    filled = "The file could not be read."
                    filledTone = FilledTone.Error
                }
                return@launch
            }
            val applied = fill(text)
            if (applied != null) {
                saveRememberedCredUri(context, uri)
                rememberedUri = uri
                saveFileFailed = false
                if (text.length <= MAX_CRED_FILE_CHARS) {
                    loadedUri = uri
                    loadedFileText = text
                    loadedSnapshot = applied
                } else {
                    loadedUri = null
                    loadedFileText = null
                    loadedSnapshot = null
                    filled = (filled ?: "") + " This file is too large to edit in place; use Save a copy."
                }
            } else {
                loadedUri = null
                loadedFileText = null
                loadedSnapshot = null
                saveFileFailed = false
            }
        }
    }

    val pickFile = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri: android.net.Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        takeCredUriPermissions(context, uri)
        loadFromUri(uri, fromSaved = false) {}
    }
    var askDrive by remember { mutableStateOf(false) }
    val driveInstalled = remember(askDrive) { context.packageManager.getLaunchIntentForPackage(DRIVE_PACKAGE) != null }
    Note("Easiest: open Aura's credentials .txt file (Neo4j-…-Created-….txt) or copy its text, then use a button below. The form fills itself.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rememberedUri?.let { savedUri ->
            AppButton("Open my saved file", ButtonKind.Primary, enabled = !savingFile, compact = true) {
                loadFromUri(savedUri, fromSaved = true) {
                    pickFile.launch(arrayOf("text/plain", "application/octet-stream", "*/*"))
                }
            }
        }
        AppButton(
            "Choose the .txt file",
            if (rememberedUri == null) ButtonKind.Primary else ButtonKind.Secondary,
            enabled = !savingFile,
            compact = true,
        ) { pickFile.launch(arrayOf("text/plain", "application/octet-stream", "*/*")) }
        AppButton("Paste copied text", ButtonKind.Secondary, enabled = !savingFile, compact = true) {
            val clip = runCatching { context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
            loadedUri = null
            loadedFileText = null
            loadedSnapshot = null
            saveFileFailed = false
            fill(clip)
        }
        AppButton("Search Drive for file", ButtonKind.Secondary, compact = true) {
            if (AndroidPlatform.paymentOn(context)) {
                filled = "Payment mode is on. Exit it to open Google Drive."
                filledTone = FilledTone.Muted
            } else {
                askDrive = true
            }
        }
    }
    Note("Your saved $CREDENTIALS_FILE_NAME file is your database password. Keep it private.")
    if (askDrive) {
        val look = LocalLook.current
        AlertDialog(
            onDismissRequest = { askDrive = false },
            containerColor = look.sheet, titleContentColor = look.text, textContentColor = look.text,
            title = { Text("Open Google Drive?") },
            text = { Text("Searches for $CREDENTIALS_FILE_NAME. This file is your database password, so keep it private.") },
            confirmButton = {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (driveInstalled) {
                        AppButton("Drive app", ButtonKind.Primary, compact = true) {
                            askDrive = false
                            if (AndroidPlatform.paymentOn(context)) {
                                filled = "Payment mode is on. Exit it to open Google Drive."
                                filledTone = FilledTone.Muted
                                return@AppButton
                            }
                            val opened = runCatching {
                                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(DRIVE_SEARCH_URL))
                                    .setPackage(DRIVE_PACKAGE)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            }.isSuccess
                            if (!opened) {
                                filled = "The Drive app could not open that search. Try Drive web."
                                filledTone = FilledTone.Error
                            }
                        }
                    }
                    AppButton("Drive web", if (driveInstalled) ButtonKind.Secondary else ButtonKind.Primary, compact = true) {
                        askDrive = false
                        if (AndroidPlatform.paymentOn(context)) {
                            filled = "Payment mode is on. Exit it to open Google Drive."
                            filledTone = FilledTone.Muted
                            return@AppButton
                        }
                        runCatching { GeminiHandOff.openInBrowser(context, DRIVE_SEARCH_URL) }
                            .onFailure {
                                filled = "Could not open the browser."
                                filledTone = FilledTone.Error
                            }
                    }
                }
            },
            dismissButton = { AppButton("Not now", ButtonKind.Text, compact = true) { askDrive = false } },
        )
    }
    val passwordValid = !com.kbhatiya999.jarvis.core.memory.AuraCredentials.isPlaceholderPassword(password)
    filled?.let {
        val look = LocalLook.current
        val msgColor = when (filledTone) {
            FilledTone.Ok -> look.go
            FilledTone.Warn -> look.amber
            FilledTone.Error -> look.red
            FilledTone.Muted -> look.muted
        }
        Text(it, fontSize = 13.sp, color = msgColor)
    }
    if (saveFileFailed && url.isNotBlank() && passwordValid) {
        AppButton("Save a copy", ButtonKind.Primary, enabled = !savingFile, compact = true) { askSave = true }
    }
    Note("The address is on the AuraDB page. The password stays encrypted on this phone. It is the database's own login, with full control of it.")
    if (hasDraft) {
        Note("Keeping your draft encrypted on this phone. Your saved login stays unchanged until you tap Save or Test succeeds.", LocalLook.current.amber)
    }
    OutlinedTextField(
        url, { url = it; persistDraft(u = it) },
        label = { Text("Address") }, placeholder = { Text("neo4j+s://xxxx.databases.neo4j.io") },
        singleLine = true, colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            user, { user = it; persistDraft(usr = it) },
            label = { Text("User") }, singleLine = true,
            colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            database, { database = it; persistDraft(db = it) },
            label = { Text("Database") }, singleLine = true,
            colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            password, { password = it; persistDraft(pw = it) },
            label = { Text("Password") }, singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp),
            modifier = Modifier.weight(1f).focusRequester(passwordFocus),
        )
        AppButton(if (showPassword) "Hide" else "Show", ButtonKind.Secondary, compact = true) { showPassword = !showPassword }
    }
    // 105/1.2 The connector address is never asked for: it follows from the database address (same Aura instance id).
    val inferredMcp = com.kbhatiya999.jarvis.core.memory.AuraCredentials.mcpUrlFor(url)
    inferredMcp?.let { Note("Gemini connector address, worked out from the database address: $it") }
    val anyFieldFilled = url.isNotBlank() || user.isNotBlank() || password.isNotEmpty() || database.isNotBlank()
    fun missingForTest(): List<String> = buildList {
        if (url.isBlank()) add("Address")
        if (user.isBlank()) add("User")
        if (!passwordValid) add("Password")
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AppButton("Save", ButtonKind.Secondary, enabled = !testBusy && anyFieldFilled, compact = true) {
            val cleanPassword = if (passwordValid) password else ""
            val trimmedUrl = url.trim()
            val trimmedUser = user.trim()
            val trimmedDb = database.trim()
            settings.neo4jUrl = trimmedUrl
            settings.neo4jUser = trimmedUser
            settings.neo4jDatabase = trimmedDb
            settings.neo4jPassword = cleanPassword
            if (inferredMcp != null && settings.mcpUrl != inferredMcp) settings.mcpUrl = inferredMcp
            settings.neo4jLoginDraft = null
            hasDraft = false
            val missing = com.kbhatiya999.jarvis.core.memory.AuraCredentials(
                trimmedUrl.ifBlank { null },
                trimmedUser.ifBlank { null },
                cleanPassword.ifEmpty { null },
                trimmedDb.ifBlank { null },
            ).missingFieldNames()
            testResultTone = if (missing.isEmpty()) FilledTone.Ok else FilledTone.Warn
            testResult = buildString {
                append("Saved, not tested yet.")
                if (missing.isNotEmpty()) append(" Still missing: ${missing.joinToString(", ")}.")
                if (password.isNotEmpty() && !passwordValid) append(" Placeholder password was not saved.")
            }
        }
        AppButton("Test the connection", ButtonKind.Primary, enabled = !testBusy, compact = true) {
            val missing = missingForTest()
            if (missing.isNotEmpty()) {
                testResultTone = FilledTone.Warn
                testResult = "Missing: ${missing.joinToString(", ")}. Fill ${if (missing.size == 1) "it" else "them"} in before testing."
                if ("Password" in missing) focusPasswordTick++
                return@AppButton
            }
            val candidate = com.kbhatiya999.jarvis.core.memory.Neo4jConnection(
                url.trim(),
                user.trim(),
                password,
                database.trim().ifBlank { "neo4j" },
            )
            testBusy = true
            testResultTone = FilledTone.Muted
            testResult = "Connecting…"
            setup.testPasswordConnection(candidate) { state, error, effectiveDb ->
                testBusy = false
                if (error == null) {
                    if (effectiveDb != null) database = effectiveDb
                    hasDraft = false
                }
                testResultTone = when {
                    error != null || state == null -> FilledTone.Error
                    state.ready -> FilledTone.Ok
                    state.foreign -> FilledTone.Warn
                    else -> FilledTone.Muted
                }
                testResult = when {
                    error != null -> "Failed: $error"
                    state == null -> "Failed."
                    state.ready -> "Connected. Memory is set up (${state.nodes} nodes)."
                    state.foreign -> FOREIGN_MESSAGE.format(state.nodes)
                    else -> "Connected. The database is empty: tap Set up memory."
                }
            }
        }
        AppButton("Set up memory", ButtonKind.Done, enabled = !testBusy, compact = true) {
            val missing = missingForTest()
            if (missing.isNotEmpty()) {
                testResultTone = FilledTone.Warn
                testResult = "Missing: ${missing.joinToString(", ")}. Fill ${if (missing.size == 1) "it" else "them"} in before setting up."
                if ("Password" in missing) focusPasswordTick++
                return@AppButton
            }
            val candidate = com.kbhatiya999.jarvis.core.memory.Neo4jConnection(
                url.trim(),
                user.trim(),
                password,
                database.trim().ifBlank { "neo4j" },
            )
            testBusy = true
            testResultTone = FilledTone.Muted
            testResult = "Checking…"
            setup.testPasswordConnection(candidate) { state, error, effectiveDb ->
                if (error != null) {
                    testBusy = false
                    testResultTone = FilledTone.Error
                    testResult = "Failed: $error"
                } else {
                    if (effectiveDb != null) database = effectiveDb
                    hasDraft = false
                    if (state != null && state.foreign) {
                        testBusy = false
                        testResultTone = FilledTone.Warn
                        testResult = FOREIGN_MESSAGE.format(state.nodes)
                    } else {
                        setup.setUpGraph { msg ->
                            testBusy = false
                            testResultTone = if (msg.startsWith("Failed") || msg.startsWith("Setup stopped")) FilledTone.Error else FilledTone.Ok
                            testResult = msg
                        }
                    }
                }
            }
        }
    }
    testResult?.let {
        val look = LocalLook.current
        val msgColor = when (testResultTone) {
            FilledTone.Ok -> look.go
            FilledTone.Warn -> look.amber
            FilledTone.Error -> look.red
            FilledTone.Muted -> look.muted
        }
        Text(it, fontSize = 13.sp, color = msgColor)
    }
    Note("Set up memory adds the labels, indexes, Archive, moment slots and your profile node. It is safe to run twice and never deletes or changes anything else.")
    // 105/1.2, 145/40.101 Rewrite the remembered file in place when changed, or save a copy (e.g. Google Drive via the system picker).
    val currentSnapshot = CredFormValues(url, user, password, database)
    val fileChanged = loadedUri != null && loadedFileText != null && loadedSnapshot != null && currentSnapshot != loadedSnapshot
    val saveCopy = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")) { uri: android.net.Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        takeCredUriPermissions(context, uri)
        val snapshot = CredFormValues(url, user, password, database)
        val creds = com.kbhatiya999.jarvis.core.memory.AuraCredentials(snapshot.url, snapshot.user, snapshot.password, snapshot.database)
        val text = loadedFileText?.let { com.kbhatiya999.jarvis.core.memory.AuraCredentials.rewriteFileText(it, creds) } ?: creds.toFileText()
        savingFile = true
        scope.launch {
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                writeTextToUri(context, uri, text)
            }
            savingFile = false
            if (ok) {
                saveRememberedCredUri(context, uri)
                rememberedUri = uri
                loadedUri = uri
                loadedFileText = text
                loadedSnapshot = snapshot
                saveFileFailed = false
                filled = "Saved a copy where you chose."
                filledTone = FilledTone.Ok
            } else {
                filled = "The copy could not be saved."
                filledTone = FilledTone.Error
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (fileChanged) {
            AppButton(
                if (savingFile) "Saving…" else "Save changes to the file",
                ButtonKind.Secondary,
                enabled = !savingFile && url.isNotBlank() && passwordValid,
                compact = true,
            ) { askOverwrite = true }
        }
        if (!saveFileFailed && url.isNotBlank() && passwordValid) {
            AppButton("Save a copy (Google Drive)…", ButtonKind.Secondary, enabled = !savingFile, compact = true) { askSave = true }
        }
    }
    if (askOverwrite) {
        val look = LocalLook.current
        AlertDialog(
            onDismissRequest = { askOverwrite = false },
            containerColor = look.sheet, titleContentColor = look.text, textContentColor = look.text,
            title = { Text("Save changes to this file?") },
            text = { Text("This rewrites your saved $CREDENTIALS_FILE_NAME file in place. It holds your database password in plain text, so keep it private. Only the address, user, password, and database lines change; every other line stays as it was.") },
            confirmButton = {
                AppButton("Save changes", ButtonKind.Done, compact = true) {
                    askOverwrite = false
                    val targetUri = loadedUri ?: return@AppButton
                    val original = loadedFileText ?: return@AppButton
                    val snapshot = CredFormValues(url, user, password, database)
                    val updatedText = com.kbhatiya999.jarvis.core.memory.AuraCredentials.rewriteFileText(
                        original,
                        com.kbhatiya999.jarvis.core.memory.AuraCredentials(snapshot.url, snapshot.user, snapshot.password, snapshot.database),
                    )
                    savingFile = true
                    scope.launch {
                        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            writeTextToUri(context, targetUri, updatedText)
                        }
                        savingFile = false
                        if (ok) {
                            loadedFileText = updatedText
                            loadedSnapshot = snapshot
                            saveFileFailed = false
                            filled = "Saved changes to your file."
                            filledTone = FilledTone.Ok
                        } else {
                            saveFileFailed = true
                            filled = "This file could not be written (it may be read-only). Use Save a copy instead."
                            filledTone = FilledTone.Error
                        }
                    }
                }
            },
            dismissButton = { AppButton("Not now", ButtonKind.Text, compact = true) { askOverwrite = false } },
        )
    }
    if (askSave) {
        val look = LocalLook.current
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { askSave = false },
            containerColor = look.sheet, titleContentColor = look.text, textContentColor = look.text,
            title = { Text("Save a copy of these details?") },
            text = { Text("It is a plain text file with the database password in it. In the next screen choose Google Drive (or any folder). Anyone who can open that file can use your database, so keep it in a private place.") },
            confirmButton = { AppButton("Choose where", ButtonKind.Done) { askSave = false; saveCopy.launch(CREDENTIALS_FILE_NAME) } },
            dismissButton = { AppButton("Not now", ButtonKind.Text) { askSave = false } },
        )
    }
}

private const val FOREIGN_MESSAGE = "Connected. This database already holds %d nodes that are not in the new layout, probably your earlier Jarvis memory. " +
    "Nothing was changed, and Jarvis will not write to it or set it up. Before you delete, reset or replace anything in Aura: read Settings, Memory & Gemini, Connection (⋮ → Setup steps)."

/** "Test the connection" and "Set up memory", the same for both ways in. [beforeRun] saves what was typed. */
@Composable
private fun CheckAndSetUp(vm: JarvisViewModel, canRun: Boolean, beforeRun: () -> Unit = {}) {
    val setup = vm.jarvis.app.setup
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun setUp() {
        busy = true
        setup.setUpGraph { result = it; busy = false }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppButton("Test the connection", ButtonKind.Primary, enabled = !busy && canRun) {
            beforeRun(); busy = true; result = "Connecting…"
            setup.checkGraph { state, error ->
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
            setup.checkGraph { state, error ->
                if (error != null) { busy = false; result = "Failed: $error" }
                else if (state != null && state.foreign) { busy = false; result = FOREIGN_MESSAGE.format(state.nodes) }
                else setUp()
            }
        }
    }
    val look = LocalLook.current
    result?.let { Text(it, fontSize = 13.sp, color = if (it.startsWith("Failed") || it.startsWith("Setup stopped")) look.red else look.muted) }
    Note("Set up memory adds the labels, indexes, Archive, moment slots and your profile node. It is safe to run twice and never deletes or changes anything else.")
}
