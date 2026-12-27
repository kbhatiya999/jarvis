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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.input.KeyboardType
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

/** Settings, Download all my memory: the whole graph to a file in Downloads, read-only. */
@Composable
fun MemoryExportScreen(vm: JarvisViewModel) = DetailPage(
    vm, com.kbhatiya999.jarvis.core.memory.AuraCredentials.DOWNLOAD_MEMORY_TITLE,
    com.kbhatiya999.jarvis.core.memory.AuraCredentials.DOWNLOAD_MEMORY_NOTE,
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

    Block(com.kbhatiya999.jarvis.core.memory.AuraCredentials.DOWNLOAD_MEMORY_TITLE) {
        Hint(intro)
        Note("It only reads and saves a file in Downloads; nothing in your database changes.")
        val look = LocalLook.current
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                Text("Include private items", color = look.text)
                Note("Off: private and vault items stay out. Turn it on for a full backup.")
            }
            androidx.compose.material3.Switch(checked = includePrivate, onCheckedChange = { includePrivate = it }, colors = monolithSwitchColors())
        }
        AppButton(
            if (busy) "Downloading…" else com.kbhatiya999.jarvis.core.memory.AuraCredentials.DOWNLOAD_MEMORY_TITLE,
            ButtonKind.Primary,
            enabled = settings.neo4jConfigured && !busy,
        ) {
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
        if (oauth) HadSavedCopyBlock(context)
        FirstTimeSetupGuide(startOpen = true) { vm.open("setup", "memory-login") }
    }
    if (hasConfig && oauth && !settings.neo4jConfigured) {
        HadSavedCopyBlock(context)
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
private const val CRED_DRIVE_SHARE_PENDING_KEY = "drive_share_pending"
private const val CRED_DRIVE_SAVED_AT_KEY = "drive_saved_at_ms"
private const val CRED_SHARE_DIR = "cred-share"
private const val SAVED_COPY_MSG = "Saved a copy where you chose."
private const val MAX_CRED_FILE_CHARS = 20_000

private data class CredFormValues(val url: String, val user: String, val password: String, val database: String)
private enum class FilledTone { Ok, Warn, Error, Muted }

private sealed class ReadUriResult {
    data class Ok(val text: String) : ReadUriResult()
    data class Lost(val message: String) : ReadUriResult()
    data class Failed(val message: String) : ReadUriResult()
}

private sealed class WriteUriResult {
    object Ok : WriteUriResult()
    object NotOpened : WriteUriResult()
    object FailedAfterOpen : WriteUriResult()
}

private sealed class PasswordStep {
    /** Not tested yet, or any login box changed since the last result. */
    object Untested : PasswordStep()

    /** Connected and memory is set up. */
    data class Ready(val nodes: Long? = null) : PasswordStep()

    /** Connected and saved, but the database is brand new and empty. */
    data class NeedsSetup(val setupError: String? = null) : PasswordStep()

    /** Test failed; nothing was saved and what the user typed is kept. */
    data class Failed(val cause: String, val rawError: String?) : PasswordStep()

    /** Connected, but the database holds a foreign layout. */
    data class Foreign(val nodes: Long) : PasswordStep()
}

internal fun plainTestErrorCause(error: String?): String {
    if (error.isNullOrBlank()) return "Could not connect."
    val lower = error.lowercase()
    return when {
        "refused the login" in lower ||
            "wrong user or password" in lower ||
            "unauthorized" in lower ||
            "http 401" in lower ||
            "authentication" in lower ||
            "invalid credentials" in lower -> "The user or password was not accepted."
        "can't reach" in lower ||
            "unable to resolve host" in lower ||
            "unknownhost" in lower ||
            "failed to connect" in lower ||
            "connectexception" in lower ||
            "timeout" in lower ||
            "timed out" in lower ||
            "http 502" in lower ||
            "http 503" in lower ||
            "http 504" in lower ||
            "network" in lower ||
            "unreachable" in lower ||
            "connection reset" in lower -> "Can't reach the database. Check your internet and the address."
        "no such database" in lower ||
            "database does not exist" in lower ||
            "http 404" in lower -> "No database was found at that address or name."
        "http 403" in lower || "forbidden" in lower -> "Access was refused for this login."
        else -> "Could not connect."
    }
}

/**
 * In-process session cache for the loaded credentials file and off-main draft queue (145/40.103).
 * Never logged, displayed, or synced. Keeps "Save changes to the file" working after leaving the screen
 * and preserves the full original text after a failed "wt" write.
 */
private object CredFileSession {
    @Volatile var uri: android.net.Uri? = null
    @Volatile var originalText: String? = null
    @Volatile var snapshot: CredFormValues? = null
    @Volatile var saveFailed: Boolean = false
    @Volatile var writeIncomplete: Boolean = false
    @Volatile var hasPendingDraft: Boolean = false
    @Volatile var pendingDraft: com.kbhatiya999.jarvis.core.memory.Neo4jLoginDraft? = null
    @Volatile var driveShareLaunched: Boolean = false
    @Volatile var driveShareAsk: Boolean = false
    @Volatile var driveDidNotWork: Boolean = false

    fun clearFile() {
        uri = null
        originalText = null
        snapshot = null
        saveFailed = false
        writeIncomplete = false
    }

    fun clearPendingDraft() {
        hasPendingDraft = false
        pendingDraft = null
    }

    fun clearDriveShare() {
        driveShareLaunched = false
        driveShareAsk = false
        driveDidNotWork = false
    }
}

private val draftIoScope = kotlinx.coroutines.CoroutineScope(
    kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
)
private val draftWriteLock = Any()
private val draftSeq = java.util.concurrent.atomic.AtomicLong(0L)

internal fun writeDraftAsync(
    settings: com.kbhatiya999.jarvis.core.app.AppChoices,
    draft: com.kbhatiya999.jarvis.core.memory.Neo4jLoginDraft?,
    seq: Long = draftSeq.incrementAndGet(),
) {
    CredFileSession.hasPendingDraft = true
    CredFileSession.pendingDraft = draft
    draftIoScope.launch {
        synchronized(draftWriteLock) {
            if (draftSeq.get() == seq) {
                settings.neo4jLoginDraft = draft
                CredFileSession.clearPendingDraft()
            }
        }
    }
}

/** Clears only the saved draft's password field off the main thread, keeping any edited address, user, or database. */
internal fun clearLoginDraftPasswordAsync(settings: com.kbhatiya999.jarvis.core.app.AppChoices) {
    val seq = draftSeq.incrementAndGet()
    draftIoScope.launch {
        synchronized(draftWriteLock) {
            if (draftSeq.get() != seq) return@synchronized
            val wasPending = CredFileSession.hasPendingDraft
            val current = if (wasPending) CredFileSession.pendingDraft else settings.neo4jLoginDraft
            if (current == null) {
                if (wasPending) {
                    settings.neo4jLoginDraft = null
                    CredFileSession.clearPendingDraft()
                }
                return@synchronized
            }
            if (current.password.isEmpty() && !wasPending) return@synchronized
            val updated = current.copy(password = "").takeUnless { it.isEmpty }
            settings.neo4jLoginDraft = updated
            CredFileSession.clearPendingDraft()
        }
    }
}

private fun cancelAndClearDraftAsync(settings: com.kbhatiya999.jarvis.core.app.AppChoices) {
    writeDraftAsync(settings, null, draftSeq.incrementAndGet())
}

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

private fun loadDriveSharePending(context: android.content.Context): Boolean =
    context.applicationContext
        .getSharedPreferences(CRED_FILE_PREFS, android.content.Context.MODE_PRIVATE)
        .getBoolean(CRED_DRIVE_SHARE_PENDING_KEY, false)

private fun saveDriveSharePending(context: android.content.Context, pending: Boolean) {
    context.applicationContext
        .getSharedPreferences(CRED_FILE_PREFS, android.content.Context.MODE_PRIVATE)
        .edit()
        .putBoolean(CRED_DRIVE_SHARE_PENDING_KEY, pending)
        .apply()
}

internal fun loadDriveSavedAtMs(context: android.content.Context): Long =
    context.applicationContext
        .getSharedPreferences(CRED_FILE_PREFS, android.content.Context.MODE_PRIVATE)
        .getLong(CRED_DRIVE_SAVED_AT_KEY, 0L)

private fun saveDriveSavedAtMs(context: android.content.Context, atMs: Long) {
    context.applicationContext
        .getSharedPreferences(CRED_FILE_PREFS, android.content.Context.MODE_PRIVATE)
        .edit()
        .putLong(CRED_DRIVE_SAVED_AT_KEY, atMs)
        .apply()
}

internal fun formatDriveSavedDate(atMs: Long): String =
    java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(atMs))

internal fun passwordCopyStatusLine(context: android.content.Context): String {
    val savedAt = loadDriveSavedAtMs(context)
    return if (savedAt > 0L) {
        com.kbhatiya999.jarvis.core.memory.AuraCredentials.passwordCopySavedLine(formatDriveSavedDate(savedAt))
    } else {
        com.kbhatiya999.jarvis.core.memory.AuraCredentials.PASSWORD_COPY_NONE_YET
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DriveSearchDialog(
    onDismiss: () -> Unit,
    onMessage: (String, Boolean) -> Unit,
) {
    val look = LocalLook.current
    val context = LocalContext.current
    val driveInstalled = remember { context.packageManager.getLaunchIntentForPackage(DRIVE_PACKAGE) != null }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = look.sheet, titleContentColor = look.text, textContentColor = look.text,
        title = { Text("Open Google Drive?") },
        text = { Text("Searches for $CREDENTIALS_FILE_NAME. This file is your database password, so keep it private.") },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (driveInstalled) {
                    AppButton("Drive app", ButtonKind.Primary, compact = true) {
                        onDismiss()
                        if (AndroidPlatform.paymentOn(context)) {
                            onMessage("Stopped while paying. Start again to open Google Drive.", false)
                            return@AppButton
                        }
                        val opened = runCatching {
                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(DRIVE_SEARCH_URL))
                                .setPackage(DRIVE_PACKAGE)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        }.isSuccess
                        if (!opened) {
                            onMessage("The Drive app could not open that search. Try Drive web.", true)
                        }
                    }
                }
                AppButton("Drive web", if (driveInstalled) ButtonKind.Secondary else ButtonKind.Primary, compact = true) {
                    onDismiss()
                    if (AndroidPlatform.paymentOn(context)) {
                        onMessage("Stopped while paying. Start again to open Google Drive.", false)
                        return@AppButton
                    }
                    runCatching { GeminiHandOff.openInBrowser(context, DRIVE_SEARCH_URL) }
                        .onFailure { onMessage("Could not open the browser.", true) }
                }
            }
        },
        dismissButton = { AppButton("Not now", ButtonKind.Text, compact = true, onClick = onDismiss) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HadSavedCopyBlock(context: android.content.Context) {
    val look = LocalLook.current
    var askDrive by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var msgError by remember { mutableStateOf(false) }
    Block("Had a saved copy?") {
        Note(passwordCopyStatusLine(context))
        AppButton(com.kbhatiya999.jarvis.core.memory.AuraCredentials.SEARCH_DRIVE_BUTTON, ButtonKind.Secondary, compact = true) {
            if (AndroidPlatform.paymentOn(context)) {
                msg = "Stopped while paying. Start again to open Google Drive."
                msgError = false
            } else {
                msg = null
                askDrive = true
            }
        }
        msg?.let { Text(it, fontSize = 13.sp, color = if (msgError) look.red else look.muted) }
        Note("Your saved $CREDENTIALS_FILE_NAME file is your database password. Keep it private.")
    }
    if (askDrive) {
        DriveSearchDialog(
            onDismiss = { askDrive = false },
            onMessage = { text, isError -> msg = text; msgError = isError },
        )
    }
}

private val credShareLock = Any()

private fun deleteCredShareFiles(context: android.content.Context) {
    synchronized(credShareLock) {
        runCatching {
            val dir = java.io.File(context.applicationContext.cacheDir, CRED_SHARE_DIR)
            if (dir.exists()) {
                dir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
            }
        }
    }
}

private fun writeCredShareFile(context: android.content.Context, text: String): java.io.File? =
    synchronized(credShareLock) {
        runCatching {
            val dir = java.io.File(context.applicationContext.cacheDir, CRED_SHARE_DIR)
            if (dir.exists()) {
                dir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
            }
            if (!dir.exists() && !dir.mkdirs()) return@runCatching null
            val out = java.io.File(dir, CREDENTIALS_FILE_NAME)
            out.writeText(text, kotlin.text.Charsets.UTF_8)
            out
        }.getOrNull()
    }

private fun takeCredUriPermissions(context: android.content.Context, uri: android.net.Uri) {
    val resolver = context.contentResolver
    val rw = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    val r = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
    if (runCatching { resolver.takePersistableUriPermission(uri, rw) }.isFailure) {
        runCatching { resolver.takePersistableUriPermission(uri, r) }
    }
}

private fun readTextFromUri(context: android.content.Context, uri: android.net.Uri): ReadUriResult =
    try {
        val stream = context.contentResolver.openInputStream(uri)
            ?: return ReadUriResult.Failed("The file could not be read right now.")
        val text = stream.bufferedReader().use { it.readText().take(MAX_CRED_FILE_CHARS + 1) }
        ReadUriResult.Ok(text)
    } catch (_: SecurityException) {
        ReadUriResult.Lost("Your saved file can no longer be accessed. Choose it again.")
    } catch (_: java.io.FileNotFoundException) {
        ReadUriResult.Lost("Your saved file could not be found. Choose it again.")
    } catch (_: Exception) {
        ReadUriResult.Failed("The file could not be read right now. Your saved file link was kept.")
    }

private fun writeTextToUri(context: android.content.Context, uri: android.net.Uri, text: String): WriteUriResult {
    val stream = try {
        context.contentResolver.openOutputStream(uri, "wt")
    } catch (_: Exception) {
        return WriteUriResult.NotOpened
    } ?: return WriteUriResult.NotOpened
    return try {
        stream.bufferedWriter().use { it.write(text) }
        WriteUriResult.Ok
    } catch (_: Exception) {
        WriteUriResult.FailedAfterOpen
    }
}

private fun parsedFormValues(text: String): CredFormValues? {
    val c = com.kbhatiya999.jarvis.core.memory.AuraCredentials.parse(text) ?: return null
    val placeholder = com.kbhatiya999.jarvis.core.memory.AuraCredentials.hasPlaceholderPassword(text)
    return CredFormValues(
        url = c.url.orEmpty(),
        user = c.user.orEmpty(),
        password = if (placeholder) "" else c.password.orEmpty(),
        database = c.database.orEmpty(),
    )
}

/** The database's own user and password, over the Query API. The password is kept encrypted on this phone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PasswordBlock(vm: JarvisViewModel) {
    val settings = vm.jarvis.app.choices.live()
    val setup = vm.jarvis.app.setup
    val initialDraft = remember {
        if (CredFileSession.hasPendingDraft) CredFileSession.pendingDraft else settings.neo4jLoginDraft
    }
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
    var step by remember { mutableStateOf<PasswordStep>(PasswordStep.Untested) }
    var activeTestId by remember { mutableStateOf(0) }
    var editVersion by remember { mutableStateOf(0) }
    var rememberedUri by remember { mutableStateOf(loadRememberedCredUri(context)) }
    var loadedUri by remember { mutableStateOf(CredFileSession.uri) }
    var loadedFileText by remember { mutableStateOf(CredFileSession.originalText) }
    var loadedSnapshot by remember { mutableStateOf(CredFileSession.snapshot) }
    var showPassword by remember { mutableStateOf(false) }
    var focusPasswordTick by remember { mutableStateOf(0) }
    val passwordFocus = remember { FocusRequester() }
    var askOverwrite by remember { mutableStateOf(false) }
    var savingFile by remember { mutableStateOf(false) }
    var saveFileFailed by remember { mutableStateOf(CredFileSession.saveFailed) }
    var writeIncomplete by remember { mutableStateOf(CredFileSession.writeIncomplete) }
    var askSave by remember { mutableStateOf(false) }
    var askDriveSave by remember { mutableStateOf(false) }
    var askDriveSaved by remember {
        mutableStateOf(
            CredFileSession.driveShareAsk ||
                (!CredFileSession.driveShareLaunched && loadDriveSharePending(context)),
        )
    }
    var driveDidNotWork by remember { mutableStateOf(CredFileSession.driveDidNotWork) }
    var driveSavedAtMs by remember { mutableStateOf(loadDriveSavedAtMs(context)) }
    var pendingReplace by remember { mutableStateOf<Pair<android.net.Uri, String>?>(null) }
    var draftRevision by remember { mutableStateOf(0) }
    val dirtyDraft = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val pendingDraftRef = remember { java.util.concurrent.atomic.AtomicReference<com.kbhatiya999.jarvis.core.memory.Neo4jLoginDraft?>(null) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

    fun setLoadedFile(uri: android.net.Uri?, text: String?, snapshot: CredFormValues?, failed: Boolean = false, incomplete: Boolean = false) {
        loadedUri = uri
        loadedFileText = text
        loadedSnapshot = snapshot
        saveFileFailed = failed
        writeIncomplete = incomplete
        CredFileSession.uri = uri
        CredFileSession.originalText = text
        CredFileSession.snapshot = snapshot
        CredFileSession.saveFailed = failed
        CredFileSession.writeIncomplete = incomplete
    }

    fun markDraftChanged(u: String = url, usr: String = user, pw: String = password, db: String = database, flushNow: Boolean = false) {
        val draft = com.kbhatiya999.jarvis.core.memory.Neo4jLoginDraft(u, usr, pw, db).takeUnless { it.isEmpty }
        hasDraft = draft != null
        editVersion++
        step = PasswordStep.Untested
        testResult = null
        testResultTone = FilledTone.Muted
        pendingDraftRef.set(draft)
        if (flushNow) {
            dirtyDraft.set(false)
            writeDraftAsync(settings, draft)
        } else {
            dirtyDraft.set(true)
            draftSeq.incrementAndGet()
            draftRevision++
        }
    }

    // Debounce draft encryption off the main thread while typing.
    LaunchedEffect(draftRevision) {
        if (draftRevision == 0) return@LaunchedEffect
        val target = pendingDraftRef.get()
        val mySeq = draftSeq.get()
        kotlinx.coroutines.delay(400)
        if (dirtyDraft.get() && draftSeq.get() == mySeq) {
            dirtyDraft.set(false)
            writeDraftAsync(settings, target, mySeq)
        }
    }

    // Still persist any un-flushed draft off the main thread when leaving the screen.
    DisposableEffect(Unit) {
        onDispose {
            if (dirtyDraft.getAndSet(false)) {
                writeDraftAsync(settings, pendingDraftRef.get())
            }
        }
    }

    // Remove any leftover temp credentials file on screen open (unless a Drive launch is actively in flight).
    LaunchedEffect(Unit) {
        if (!CredFileSession.driveShareLaunched) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                deleteCredShareFiles(context)
            }
        }
    }

    // Show the Drive save confirmation question when returning to Jarvis after launching Drive.
    DisposableEffect(lifecycleOwner) {
        var ignoreFirstResume = lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                if (ignoreFirstResume) {
                    ignoreFirstResume = false
                    return@LifecycleEventObserver
                }
                if (CredFileSession.driveShareLaunched) {
                    CredFileSession.driveShareLaunched = false
                    CredFileSession.driveShareAsk = true
                    askDriveSaved = true
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // After app restart, quietly re-attach the remembered file baseline without overwriting the user's draft.
    LaunchedEffect(rememberedUri) {
        val uri = rememberedUri ?: return@LaunchedEffect
        if (CredFileSession.uri == uri && CredFileSession.originalText != null) return@LaunchedEffect
        val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            readTextFromUri(context, uri)
        }
        if (res is ReadUriResult.Ok && res.text.length <= MAX_CRED_FILE_CHARS) {
            val snap = parsedFormValues(res.text)
            if (snap != null && loadedUri == null && CredFileSession.uri == null) {
                setLoadedFile(uri, res.text, snap)
            }
        }
    }

    LaunchedEffect(focusPasswordTick) {
        if (focusPasswordTick > 0) runCatching { passwordFocus.requestFocus() }
    }

    /**
     * 105/1.1, 145/40.101–40.103: fills all 4 boxes from Aura's credentials file or paste (clearing stale
     * values from any earlier paste/file), saves the encrypted draft off the main thread, and reports box names only.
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
        markDraftChanged(newUrl, newUser, newPassword, newDatabase, flushNow = true)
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

    fun applyLoadedFile(uri: android.net.Uri, text: String) {
        val applied = fill(text)
        if (applied != null) {
            saveRememberedCredUri(context, uri)
            rememberedUri = uri
            if (text.length <= MAX_CRED_FILE_CHARS) {
                setLoadedFile(uri, text, applied)
            } else {
                setLoadedFile(null, null, null)
                filled = (filled ?: "") + " This file is too large to edit in place; use ${com.kbhatiya999.jarvis.core.memory.AuraCredentials.PASSWORD_COPY_BUTTON}."
            }
        } else {
            setLoadedFile(null, null, null)
        }
    }

    fun loadFromUri(uri: android.net.Uri, fromSaved: Boolean, fallbackPicker: () -> Unit) {
        scope.launch {
            val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                readTextFromUri(context, uri)
            }
            when (res) {
                is ReadUriResult.Lost -> {
                    if (fromSaved) {
                        clearRememberedCredUri(context)
                        rememberedUri = null
                        setLoadedFile(null, null, null)
                        filled = res.message
                        filledTone = FilledTone.Warn
                        fallbackPicker()
                    } else {
                        filled = res.message
                        filledTone = FilledTone.Error
                    }
                }
                is ReadUriResult.Failed -> {
                    filled = res.message
                    filledTone = FilledTone.Error
                }
                is ReadUriResult.Ok -> {
                    if (fromSaved && hasDraft) {
                        val incoming = parsedFormValues(res.text)
                        val current = CredFormValues(url, user, password, database)
                        if (incoming != null && current != incoming) {
                            pendingReplace = uri to res.text
                            return@launch
                        }
                    }
                    applyLoadedFile(uri, res.text)
                }
            }
        }
    }

    val pickFile = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri: android.net.Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        takeCredUriPermissions(context, uri)
        loadFromUri(uri, fromSaved = false) {}
    }
    var askDrive by remember { mutableStateOf(false) }
    if (!settings.neo4jConfigured) {
        Text("Had a saved copy?", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = LocalLook.current.text)
    }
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
            setLoadedFile(null, null, null)
            fill(clip)
        }
        AppButton(com.kbhatiya999.jarvis.core.memory.AuraCredentials.SEARCH_DRIVE_BUTTON, ButtonKind.Secondary, compact = true) {
            if (AndroidPlatform.paymentOn(context)) {
                filled = "Stopped while paying. Start again to open Google Drive."
                filledTone = FilledTone.Muted
            } else {
                askDrive = true
            }
        }
    }
    Note("Your saved $CREDENTIALS_FILE_NAME file is your database password. Keep it private.")
    pendingReplace?.let { (replaceUri, replaceText) ->
        val look = LocalLook.current
        AlertDialog(
            onDismissRequest = { pendingReplace = null },
            containerColor = look.sheet, titleContentColor = look.text, textContentColor = look.text,
            title = { Text("Replace your draft?") },
            text = { Text("Opening your saved file will replace the values currently typed in the form.") },
            confirmButton = {
                AppButton("Replace", ButtonKind.Done, compact = true) {
                    pendingReplace = null
                    applyLoadedFile(replaceUri, replaceText)
                }
            },
            dismissButton = { AppButton("Keep my draft", ButtonKind.Text, compact = true) { pendingReplace = null } },
        )
    }
    if (askDrive) {
        DriveSearchDialog(
            onDismiss = { askDrive = false },
            onMessage = { text, isError ->
                filled = text
                filledTone = if (isError) FilledTone.Error else FilledTone.Muted
            },
        )
    }
    val passwordValid = !com.kbhatiya999.jarvis.core.memory.AuraCredentials.isPlaceholderPassword(password)
    if (writeIncomplete) {
        Text(
            "Writing failed partway, so your saved file may be incomplete. Use ${com.kbhatiya999.jarvis.core.memory.AuraCredentials.PASSWORD_COPY_BUTTON} now to keep the full file.",
            fontSize = 13.sp,
            color = LocalLook.current.red,
        )
    }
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
    if (saveFileFailed && (loadedFileText != null || (url.isNotBlank() && passwordValid))) {
        AppButton(com.kbhatiya999.jarvis.core.memory.AuraCredentials.PASSWORD_COPY_BUTTON, ButtonKind.Primary, enabled = !savingFile, compact = true) { askSave = true }
    }
    Note("The address is on the AuraDB page. The password stays encrypted on this phone. It is the database's own login, with full control of it.")
    if (hasDraft) {
        Note("Keeping your draft encrypted on this phone. Your saved login stays unchanged until Test succeeds or you choose Save without testing.", LocalLook.current.amber)
    }
    OutlinedTextField(
        url, { if (it != url) { url = it; markDraftChanged(u = it) } },
        label = { Text("Address") }, placeholder = { Text("neo4j+s://xxxx.databases.neo4j.io") },
        singleLine = true, colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            user, { if (it != user) { user = it; markDraftChanged(usr = it) } },
            label = { Text("User") }, singleLine = true,
            colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            database, { if (it != database) { database = it; markDraftChanged(db = it) } },
            label = { Text("Database") }, singleLine = true,
            colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            password, { if (it != password) { password = it; markDraftChanged(pw = it) } },
            label = { Text("Password") }, singleLine = true,
            visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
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
    fun saveWithoutTesting() {
        val trimmedUrl = url.trim()
        val trimmedUser = user.trim()
        val trimmedDb = database.trim()
        val savePassword = password.takeIf { passwordValid }
        val savedAny = trimmedUrl.isNotBlank() || trimmedUser.isNotBlank() || trimmedDb.isNotBlank() || savePassword != null
        if (!savedAny) {
            step = PasswordStep.Untested
            testResultTone = FilledTone.Warn
            testResult = "Placeholder password was not saved. Fill in a real value first."
            focusPasswordTick++
            return
        }
        val hadPassword = !com.kbhatiya999.jarvis.core.memory.AuraCredentials.isPlaceholderPassword(settings.neo4jPassword)
        val keptNames = mutableListOf<String>()
        if (trimmedUrl.isNotBlank()) settings.neo4jUrl = trimmedUrl else if (settings.neo4jUrl.isNotBlank()) keptNames.add("Address")
        if (trimmedUser.isNotBlank()) settings.neo4jUser = trimmedUser
        if (trimmedDb.isNotBlank()) settings.neo4jDatabase = trimmedDb
        if (savePassword != null) settings.neo4jPassword = savePassword else if (hadPassword) keptNames.add("Password")
        val saveInferredMcp = if (trimmedUrl.isNotBlank()) com.kbhatiya999.jarvis.core.memory.AuraCredentials.mcpUrlFor(trimmedUrl) else null
        if (saveInferredMcp != null && settings.mcpUrl != saveInferredMcp) settings.mcpUrl = saveInferredMcp
        dirtyDraft.set(false)
        pendingDraftRef.set(null)
        cancelAndClearDraftAsync(settings)
        hasDraft = false
        val missing = buildList {
            if (settings.neo4jUrl.isBlank()) add("Address")
            if (settings.neo4jUser.isBlank()) add("User")
            if (com.kbhatiya999.jarvis.core.memory.AuraCredentials.isPlaceholderPassword(settings.neo4jPassword)) add("Password")
            if (settings.neo4jDatabase.isBlank()) add("Database")
        }
        step = PasswordStep.Untested
        testResultTone = if (missing.isEmpty()) FilledTone.Ok else FilledTone.Warn
        testResult = buildString {
            append("Saved, not tested yet.")
            if (keptNames.isNotEmpty()) append(" Kept saved: ${keptNames.joinToString(", ")}.")
            if (missing.isNotEmpty()) append(" Still missing: ${missing.joinToString(", ")}.")
            if (password.isNotEmpty() && !passwordValid) append(" Placeholder password was not saved.")
        }
    }
    fun runTest() {
        val missing = missingForTest()
        if (missing.isNotEmpty()) {
            step = PasswordStep.Untested
            testResultTone = FilledTone.Warn
            testResult = "Missing: ${missing.joinToString(", ")}. Fill ${if (missing.size == 1) "it" else "them"} in before testing."
            if ("Password" in missing) focusPasswordTick++
            return
        }
        val candidate = com.kbhatiya999.jarvis.core.memory.Neo4jConnection(
            url.trim(),
            user.trim(),
            password,
            database.trim().ifBlank { "neo4j" },
        )
        val startedAtEdit = editVersion
        val thisTest = ++activeTestId
        testBusy = true
        testResultTone = FilledTone.Muted
        testResult = null
        setup.testPasswordConnection(candidate) { state, error, effectiveDb ->
            if (thisTest == activeTestId) testBusy = false
            if (editVersion != startedAtEdit) return@testPasswordConnection
            if (error == null) {
                if (effectiveDb != null) database = effectiveDb
                dirtyDraft.set(false)
                pendingDraftRef.set(null)
                draftSeq.incrementAndGet()
                CredFileSession.clearPendingDraft()
                hasDraft = false
            }
            testResult = null
            testResultTone = FilledTone.Muted
            step = when {
                error != null -> PasswordStep.Failed(plainTestErrorCause(error), error)
                state == null -> PasswordStep.Failed(plainTestErrorCause(null), null)
                state.ready -> PasswordStep.Ready(state.nodes)
                state.foreign -> PasswordStep.Foreign(state.nodes)
                else -> PasswordStep.NeedsSetup()
            }
        }
    }
    fun runSetUp() {
        val missing = missingForTest()
        if (missing.isNotEmpty()) {
            step = PasswordStep.Untested
            testResultTone = FilledTone.Warn
            testResult = "Missing: ${missing.joinToString(", ")}. Fill ${if (missing.size == 1) "it" else "them"} in before setting up."
            if ("Password" in missing) focusPasswordTick++
            return
        }
        val candidate = com.kbhatiya999.jarvis.core.memory.Neo4jConnection(
            url.trim(),
            user.trim(),
            password,
            database.trim().ifBlank { "neo4j" },
        )
        val startedAtEdit = editVersion
        val thisTest = ++activeTestId
        testBusy = true
        testResult = null
        testResultTone = FilledTone.Muted
        step = PasswordStep.NeedsSetup(setupError = null)
        setup.testPasswordConnection(candidate) { state, error, effectiveDb ->
            if (editVersion != startedAtEdit) {
                if (thisTest == activeTestId) testBusy = false
                return@testPasswordConnection
            }
            if (error != null) {
                if (thisTest == activeTestId) testBusy = false
                step = PasswordStep.NeedsSetup(setupError = "Failed: $error")
            } else {
                if (effectiveDb != null) database = effectiveDb
                dirtyDraft.set(false)
                pendingDraftRef.set(null)
                draftSeq.incrementAndGet()
                CredFileSession.clearPendingDraft()
                hasDraft = false
                if (state != null && state.foreign) {
                    if (thisTest == activeTestId) testBusy = false
                    step = PasswordStep.Foreign(state.nodes)
                } else {
                    setup.setUpGraph { msg ->
                        if (thisTest == activeTestId) testBusy = false
                        if (editVersion != startedAtEdit) return@setUpGraph
                        if (msg.startsWith("Failed") || msg.startsWith("Setup stopped") || msg.startsWith("Setup refused")) {
                            step = PasswordStep.NeedsSetup(setupError = msg)
                        } else {
                            step = PasswordStep.Ready(nodes = null)
                        }
                    }
                }
            }
        }
    }
    val look = LocalLook.current
    when (val current = step) {
        PasswordStep.Untested -> {
            AppButton("Test the connection", ButtonKind.Primary, enabled = !testBusy, compact = true) { runTest() }
            if (testBusy) {
                Note("Connecting…")
            } else if (testResult == null) {
                Note("If it works, it's saved.")
            }
            testResult?.let {
                val msgColor = when (testResultTone) {
                    FilledTone.Ok -> look.go
                    FilledTone.Warn -> look.amber
                    FilledTone.Error -> look.red
                    FilledTone.Muted -> look.muted
                }
                Text(it, fontSize = 13.sp, color = msgColor)
            }
        }
        is PasswordStep.Ready -> {
            val doneText = if (current.nodes != null) {
                "Connected and saved. You're done. (${current.nodes} nodes)"
            } else {
                "Connected and saved. You're done."
            }
            Text(doneText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = look.go)
            AppButton("Done", ButtonKind.Done, enabled = !testBusy, compact = true) { vm.closeScreen() }
        }
        is PasswordStep.NeedsSetup -> {
            Text("Connected and saved. This store is brand new and empty.", fontSize = 14.sp, color = look.text)
            if (testBusy) Note("Setting up memory…")
            current.setupError?.let { err -> Text(err, fontSize = 13.sp, color = look.red) }
            AppButton("Set up memory", ButtonKind.Done, enabled = !testBusy, compact = true) { runSetUp() }
            Note("Set up memory adds the labels, indexes, Archive, moment slots and your profile node. It is safe to run twice and never deletes or changes anything else.")
        }
        is PasswordStep.Failed -> {
            Text(current.cause, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = look.red)
            current.rawError?.takeIf { it.isNotBlank() }?.let { raw ->
                Text(raw, fontSize = 13.sp, color = look.muted)
            }
            Note("Nothing was saved. What you typed is kept.")
            if (testBusy) Note("Connecting…")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AppButton("Try again", ButtonKind.Primary, enabled = !testBusy, compact = true) { runTest() }
                AppButton("Save without testing", ButtonKind.Text, enabled = !testBusy && anyFieldFilled, compact = true) { saveWithoutTesting() }
            }
        }
        is PasswordStep.Foreign -> {
            Text(FOREIGN_MESSAGE.format(current.nodes), fontSize = 13.sp, color = look.amber)
            AppButton("Done", ButtonKind.Done, enabled = !testBusy, compact = true) { vm.closeScreen() }
        }
    }
    // 105/1.2, 145/40.101–40.103 Safe in-place rewrite (only when clean KEY=value and verified) or save a copy.
    val currentSnapshot = CredFormValues(url, user, password, database)
    val fileChanged = loadedUri != null && loadedFileText != null && loadedSnapshot != null && currentSnapshot != loadedSnapshot
    val rewriteCheck = remember(loadedFileText, url, user, password, database, fileChanged) {
        val original = loadedFileText
        if (!fileChanged || original == null) null
        else com.kbhatiya999.jarvis.core.memory.AuraCredentials.tryRewriteFileText(
            original,
            com.kbhatiya999.jarvis.core.memory.AuraCredentials(
                url.trim().ifBlank { null },
                user.trim().ifBlank { null },
                password.takeIf { passwordValid },
                database.trim().ifBlank { null },
            ),
        )
    }
    val canRewriteInPlace = fileChanged && url.isNotBlank() && passwordValid && rewriteCheck is com.kbhatiya999.jarvis.core.memory.AuraCredentials.RewriteResult.Safe
    fun buildSaveCopyPayload(): Pair<CredFormValues, String> {
        val snapshot = CredFormValues(url.trim(), user.trim(), password, database.trim())
        val creds = com.kbhatiya999.jarvis.core.memory.AuraCredentials(
            snapshot.url.ifBlank { null },
            snapshot.user.ifBlank { null },
            snapshot.password.takeIf { !com.kbhatiya999.jarvis.core.memory.AuraCredentials.isPlaceholderPassword(it) },
            snapshot.database.ifBlank { null },
        )
        val existingText = loadedFileText
        val text = when {
            existingText != null && snapshot.url.isNotBlank() && !com.kbhatiya999.jarvis.core.memory.AuraCredentials.isPlaceholderPassword(snapshot.password) -> {
                (com.kbhatiya999.jarvis.core.memory.AuraCredentials.tryRewriteFileText(existingText, creds) as? com.kbhatiya999.jarvis.core.memory.AuraCredentials.RewriteResult.Safe)?.text
                    ?: creds.toFileText()
            }
            saveFileFailed && existingText != null -> existingText
            else -> creds.toFileText()
        }
        return snapshot to text
    }
    val saveCopy = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")) { uri: android.net.Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        takeCredUriPermissions(context, uri)
        val (snapshot, text) = buildSaveCopyPayload()
        savingFile = true
        scope.launch {
            val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                writeTextToUri(context, uri, text)
            }
            savingFile = false
            if (res is WriteUriResult.Ok) {
                saveRememberedCredUri(context, uri)
                rememberedUri = uri
                setLoadedFile(uri, text, parsedFormValues(text) ?: snapshot, failed = false, incomplete = false)
                filled = SAVED_COPY_MSG
                filledTone = FilledTone.Ok
            } else {
                filled = "The copy could not be saved."
                filledTone = FilledTone.Error
            }
        }
    }
    fun fallbackToDrivePicker(message: String) {
        filled = message
        filledTone = FilledTone.Warn
        saveCopy.launch(CREDENTIALS_FILE_NAME)
    }
    fun launchDriveShare() {
        if (filled == SAVED_COPY_MSG) filled = null
        CredFileSession.driveDidNotWork = false
        driveDidNotWork = false
        if (AndroidPlatform.paymentOn(context)) {
            filled = "Stopped while paying. Start again to open Google Drive."
            filledTone = FilledTone.Muted
            return
        }
        val driveProbe = android.content.Intent(android.content.Intent.ACTION_SEND)
            .setType("text/plain")
            .setPackage(DRIVE_PACKAGE)
        val canSendToDrive = context.packageManager.getLaunchIntentForPackage(DRIVE_PACKAGE) != null &&
            driveProbe.resolveActivity(context.packageManager) != null
        if (!canSendToDrive) {
            fallbackToDrivePicker("Google Drive isn't available here. Pick Drive from the menu at the top left.")
            return
        }
        val (_, text) = buildSaveCopyPayload()
        savingFile = true
        scope.launch {
            val file = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                writeCredShareFile(context, text)
            }
            savingFile = false
            if (file == null) {
                fallbackToDrivePicker("Couldn't open Google Drive directly. Pick Drive from the menu at the top left.")
                return@launch
            }
            if (AndroidPlatform.paymentOn(context)) {
                draftIoScope.launch { deleteCredShareFiles(context) }
                filled = "Stopped while paying. Start again to open Google Drive."
                filledTone = FilledTone.Muted
                return@launch
            }
            CredFileSession.driveShareLaunched = true
            CredFileSession.driveShareAsk = false
            saveDriveSharePending(context, true)
            val launched = runCatching {
                val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.logs", file)
                val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    .putExtra(android.content.Intent.EXTRA_SUBJECT, CREDENTIALS_FILE_NAME)
                    .setPackage(DRIVE_PACKAGE)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                send.clipData = android.content.ClipData.newUri(context.contentResolver, CREDENTIALS_FILE_NAME, uri)
                if (context !is android.app.Activity) {
                    send.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(send)
            }.isSuccess
            if (!launched) {
                CredFileSession.clearDriveShare()
                saveDriveSharePending(context, false)
                draftIoScope.launch { deleteCredShareFiles(context) }
                fallbackToDrivePicker("Couldn't open Google Drive directly. Pick Drive from the menu at the top left.")
            }
        }
    }
    if (fileChanged && rewriteCheck is com.kbhatiya999.jarvis.core.memory.AuraCredentials.RewriteResult.Unsafe) {
        Note(rewriteCheck.reason, LocalLook.current.amber)
    }
    val showSaveCopy = !saveFileFailed && ((url.isNotBlank() && passwordValid) || (fileChanged && rewriteCheck is com.kbhatiya999.jarvis.core.memory.AuraCredentials.RewriteResult.Unsafe && loadedFileText != null))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (canRewriteInPlace) {
            AppButton(
                if (savingFile) "Saving…" else "Save changes to the file",
                ButtonKind.Secondary,
                enabled = !savingFile,
                compact = true,
            ) { askOverwrite = true }
        }
        if (showSaveCopy) {
            AppButton(com.kbhatiya999.jarvis.core.memory.AuraCredentials.PASSWORD_COPY_BUTTON, ButtonKind.Secondary, enabled = !savingFile, compact = true) {
                if (filled == SAVED_COPY_MSG) filled = null
                if (AndroidPlatform.paymentOn(context)) {
                    filled = "Stopped while paying. Start again to open Google Drive."
                    filledTone = FilledTone.Muted
                } else {
                    askDriveSave = true
                }
            }
        }
    }
    if (showSaveCopy) {
        Note("Nothing is copied unless you press this. Opens Google Drive; press Save there.")
    }
    // 145/40.107 Jarvis cannot see Drive, so neither answer is highlighted and nothing is claimed.
    if (askDriveSaved) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "What happened in Drive? Jarvis can't see it.",
                fontSize = 13.sp,
                color = look.amber,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AppButton("I pressed Save", ButtonKind.Secondary, compact = true) {
                    CredFileSession.clearDriveShare()
                    saveDriveSharePending(context, false)
                    val now = System.currentTimeMillis()
                    saveDriveSavedAtMs(context, now)
                    driveSavedAtMs = now
                    askDriveSaved = false
                    draftIoScope.launch { deleteCredShareFiles(context) }
                }
                AppButton("It didn't work", ButtonKind.Secondary, compact = true) {
                    CredFileSession.clearDriveShare()
                    saveDriveSharePending(context, false)
                    CredFileSession.driveDidNotWork = true
                    driveDidNotWork = true
                    askDriveSaved = false
                    draftIoScope.launch { deleteCredShareFiles(context) }
                }
            }
        }
    } else if (driveDidNotWork) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "No copy recorded. If Drive asked you to sign in: open the Drive app, sign in with your Google account, then try again.",
                fontSize = 13.sp,
                color = look.amber,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AppButton("Open the Drive app", ButtonKind.Secondary, compact = true) {
                    val open = context.packageManager.getLaunchIntentForPackage(DRIVE_PACKAGE)
                    if (AndroidPlatform.paymentOn(context)) {
                        filled = "Stopped while paying. Start again to open Google Drive."
                        filledTone = FilledTone.Muted
                    } else if (open == null || runCatching { context.startActivity(open) }.isFailure) {
                        filled = "The Drive app could not be opened."
                        filledTone = FilledTone.Warn
                    }
                }
                AppButton("Try again", ButtonKind.Secondary, enabled = !savingFile, compact = true) {
                    if (AndroidPlatform.paymentOn(context)) {
                        filled = "Stopped while paying. Start again to open Google Drive."
                        filledTone = FilledTone.Muted
                    } else {
                        askDriveSave = true
                    }
                }
            }
        }
    } else if (driveSavedAtMs > 0L) {
        Note(com.kbhatiya999.jarvis.core.memory.AuraCredentials.passwordCopySavedLine(formatDriveSavedDate(driveSavedAtMs)))
    } else {
        Note(com.kbhatiya999.jarvis.core.memory.AuraCredentials.PASSWORD_COPY_NONE_YET)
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
                    val checked = com.kbhatiya999.jarvis.core.memory.AuraCredentials.tryRewriteFileText(
                        original,
                        com.kbhatiya999.jarvis.core.memory.AuraCredentials(
                            snapshot.url.trim().ifBlank { null },
                            snapshot.user.trim().ifBlank { null },
                            snapshot.password.takeIf { !com.kbhatiya999.jarvis.core.memory.AuraCredentials.isPlaceholderPassword(it) },
                            snapshot.database.trim().ifBlank { null },
                        ),
                    )
                    if (checked !is com.kbhatiya999.jarvis.core.memory.AuraCredentials.RewriteResult.Safe) {
                        filled = (checked as com.kbhatiya999.jarvis.core.memory.AuraCredentials.RewriteResult.Unsafe).reason
                        filledTone = FilledTone.Warn
                        return@AppButton
                    }
                    val updatedText = checked.text
                    savingFile = true
                    scope.launch {
                        val currentRead = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            readTextFromUri(context, targetUri)
                        }
                        when (currentRead) {
                            is ReadUriResult.Lost -> {
                                savingFile = false
                                filled = "Your saved file could not be re-read before saving, so nothing was changed. Use ${com.kbhatiya999.jarvis.core.memory.AuraCredentials.PASSWORD_COPY_BUTTON} instead."
                                filledTone = FilledTone.Error
                                return@launch
                            }
                            is ReadUriResult.Failed -> {
                                savingFile = false
                                filled = "Your saved file could not be re-read before saving, so nothing was changed. Try again or use ${com.kbhatiya999.jarvis.core.memory.AuraCredentials.PASSWORD_COPY_BUTTON}."
                                filledTone = FilledTone.Error
                                return@launch
                            }
                            is ReadUriResult.Ok -> if (currentRead.text != original) {
                                savingFile = false
                                filled = "The file changed since you loaded it, so nothing was overwritten. Tap Open my saved file to reload, or use ${com.kbhatiya999.jarvis.core.memory.AuraCredentials.PASSWORD_COPY_BUTTON}."
                                filledTone = FilledTone.Warn
                                return@launch
                            }
                        }
                        val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            writeTextToUri(context, targetUri, updatedText)
                        }
                        savingFile = false
                        when (res) {
                            WriteUriResult.Ok -> {
                                setLoadedFile(targetUri, updatedText, snapshot, failed = false, incomplete = false)
                                filled = "Saved changes to your file."
                                filledTone = FilledTone.Ok
                            }
                            WriteUriResult.NotOpened -> {
                                // Keep the full original text intact so Save a copy always has it.
                                setLoadedFile(targetUri, original, loadedSnapshot, failed = true, incomplete = false)
                                filled = "This file could not be written (it may be read-only). Use ${com.kbhatiya999.jarvis.core.memory.AuraCredentials.PASSWORD_COPY_BUTTON} instead."
                                filledTone = FilledTone.Error
                            }
                            WriteUriResult.FailedAfterOpen -> {
                                // Keep the full original text intact so Save a copy can recover it.
                                setLoadedFile(targetUri, original, loadedSnapshot, failed = true, incomplete = true)
                                filled = "Writing failed partway, so your saved file may be incomplete. Use ${com.kbhatiya999.jarvis.core.memory.AuraCredentials.PASSWORD_COPY_BUTTON} now to keep the full file."
                                filledTone = FilledTone.Error
                            }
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
    if (askDriveSave) {
        val look = LocalLook.current
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { askDriveSave = false },
            containerColor = look.sheet, titleContentColor = look.text, textContentColor = look.text,
            title = { Text("Save a copy to Google Drive?") },
            text = { Text("It is a plain text file with the database password in it. The next screen is Google Drive — press Save there. Anyone who can open that file can use your database, so keep it in a private place.") },
            confirmButton = { AppButton("Open Drive", ButtonKind.Done) { askDriveSave = false; launchDriveShare() } },
            dismissButton = { AppButton("Not now", ButtonKind.Text) { askDriveSave = false } },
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
