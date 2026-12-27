package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.AuraCredentials
import com.kbhatiya999.jarvis.core.memory.ConnectionMode
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.Neo4jConnection
import com.kbhatiya999.jarvis.core.memory.Neo4jLoginDraft
import com.kbhatiya999.jarvis.living.LocalLook

/**
 * 145/40.133 Memory: plain top shows only whether memory works, the password-copy line and button,
 * change memory password, download all my memory, your data & privacy, and a Fix line only when something
 * is broken. Database address, user/database ids, check connection, verify MCP, sign-in rows, Aura console,
 * and setup steps sit behind one collapsed "For whoever is fixing this" (stays open on Back). Nothing removed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryScreen(vm: JarvisViewModel) {
    val look = LocalLook.current
    val context = LocalContext.current
    val setup = vm.jarvis.app.setup
    val settings = vm.jarvis.app.choices.live()
    val ws = setup.workingSet.observe()?.takeIf { setup.currentWorkingSet() != null }
    var result by remember { mutableStateOf<String?>(null) }
    var resultOk by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var changePasswordOpen by remember { mutableStateOf(false) }
    var showTech by rememberSaveable { mutableStateOf(false) }
    val state = settings.memoryState
    val hasConfig = settings.hasSavedMemoryConfig
    val oauth = settings.connectionMode == ConnectionMode.OAUTH
    val hasPasswordLogin = !oauth && settings.neo4jConfigured
    val copyStatus = passwordCopyStatusLine(context)
    val needsFix = state != MemoryState.READY || settings.graphLayout in listOf("EMPTY", "OLD", "OTHER")
    LaunchedEffect(vm.openChangePasswordOnMemory) {
        if (vm.openChangePasswordOnMemory) {
            vm.openChangePasswordOnMemory = false
            if (hasPasswordLogin) changePasswordOpen = true
        }
    }

    fun check() {
        busy = true; resultOk = null; result = "Checking…"
        setup.checkGraph { _, error ->
            busy = false
            resultOk = error == null
            result = error?.let { "Failed: $it" } ?: "Connected."
        }
    }
    fun signIn() {
        busy = true; resultOk = null; result = "Opening Aura's sign-in…"; SignInStatus.message = null; SignInStatus.origin = "memory"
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
    fun login() = vm.open("memory-login", "memory")

    Page("Memory", onBack = { vm.closeScreen() }) {
        // 145/40.133 Plain status block: whether memory works, password-copy line/button, and a Fix line only when broken.
        Block("Memory", tone = if (hasConfig && state == MemoryState.NO_LOGIN) CardTone.Highlight else CardTone.Plain) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        when (state) {
                            MemoryState.READY -> "Memory is working"
                            MemoryState.NO_LOGIN -> when {
                                !hasConfig -> "Memory is not set up yet"
                                !oauth -> "Memory needs its password"
                                else -> "Memory needs you to sign back in"
                            }
                            MemoryState.NOT_SET_UP -> "Memory is not set up yet"
                            MemoryState.UNTESTED -> "Memory is not checked yet"
                        },
                        color = if (state == MemoryState.READY) look.go else if (hasConfig && state == MemoryState.NO_LOGIN) look.amber else look.text,
                        fontSize = 14.sp,
                        fontWeight = if (hasConfig || state == MemoryState.READY) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
                Chip(
                    when (state) {
                        MemoryState.READY -> "Working"
                        MemoryState.NO_LOGIN -> if (!oauth) "Add password" else if (hasConfig) "Reconnect" else "Sign in"
                        MemoryState.NOT_SET_UP -> "Set up"
                        MemoryState.UNTESTED -> "Check"
                    },
                    if (state == MemoryState.READY) ChipKind.Ok else ChipKind.Warn,
                )
            }
            if (hasPasswordLogin) {
                Note(copyStatus)
                AppButton(AuraCredentials.PASSWORD_COPY_BUTTON, ButtonKind.Secondary, compact = true) { login() }
            }
            if (needsFix) {
                if (state == MemoryState.NO_LOGIN) {
                    if (oauth && settings.mcpUrl.isNotBlank()) {
                        AppButton(if (busy) "Opening…" else "Sign in / Reconnect", ButtonKind.Primary, enabled = !busy, compact = true) { signIn() }
                    } else {
                        AppButton(if (oauth) "Set up / Sign in" else "Add the database password", ButtonKind.Done) { login() }
                    }
                } else {
                    when (settings.graphLayout) {
                        "EMPTY" -> {
                            Hint("The database is empty. Setting it up adds Jarvis's layout and your profile; none of your data.")
                            AppButton(if (busy) "Setting up…" else "Set up memory", ButtonKind.Done, enabled = !busy) {
                                busy = true; resultOk = null; result = "Setting up…"; setup.setUpGraph { result = it; resultOk = !it.startsWith("Setup stopped") && !it.startsWith("Failed"); busy = false }
                            }
                        }
                        "OLD" -> {
                            Hint("This database holds your earlier Jarvis memory, in the old layout. Nothing was changed or deleted.")
                            AppButton("Use another database", ButtonKind.Secondary) { login() }
                        }
                        "OTHER" -> {
                            Hint("This database holds other data. Jarvis needs an empty one of its own, and will not write to this one.")
                            AppButton("Use another database", ButtonKind.Secondary) { login() }
                        }
                        else -> if (state == MemoryState.UNTESTED) AppButton(if (busy) "Checking…" else "Check connection", enabled = !busy) { check() }
                    }
                }
            }
            (SignInStatus.message ?: result)?.let { msg ->
                Hint(
                    msg,
                    when {
                        msg.startsWith("Failed") || msg.startsWith("Sign-in failed") || msg.startsWith("Setup stopped") || resultOk == false -> look.red
                        resultOk == true || msg.startsWith("Signed in to Aura") -> look.go
                        else -> look.muted
                    },
                )
            }
            // 36/2.3 What waits to be filed is only counted here; queuing it and handing it over is the Gemini tab's.
            val raw = ws?.unsortedRaw ?: 0
            val inbox = ws?.unsortedInbox ?: 0
            if (raw + inbox > 0) Hint("$raw things you said and $inbox notes with no home are waiting to be filed.")
        }

        // Password actions appear only for a saved database-password login, kept apart from downloading memory.
        if (hasPasswordLogin) {
            Group("Your password") {
                PrefRow(
                    "Change memory password",
                    "Change it on the database website, then put the new one here",
                    onClick = { changePasswordOpen = !changePasswordOpen },
                    last = true,
                )
            }
            if (changePasswordOpen) {
                ChangePasswordBlock(vm, copyStatus = copyStatus, onOpenLogin = { login() })
            }
        }

        // Kept apart from the password so neither is mistaken for the other.
        Group("Your memory copy") {
            PrefRow(
                AuraCredentials.DOWNLOAD_MEMORY_TITLE,
                AuraCredentials.DOWNLOAD_MEMORY_NOTE,
                onClick = { vm.open("memory-export", "memory") },
                last = true,
            )
        }
        // 145/40.132 The person's own recordings, chats, and phone-copy controls stay under My memory and password, not in the fixer section.
        Group {
            PrefRow(
                "Your data & privacy",
                "Recordings, clear chats, voice notice, and phone copy",
                onClick = { vm.open("privacy", "memory") },
                last = true,
            )
        }

        // 145/40.133 Technical connection details, checks, MCP/sign-in rows, Aura console, and setup steps live collapsed here (stays open on Back).
        Group {
            PrefRow(
                "For whoever is fixing this",
                if (showTech) "Tap to hide" else "Database address, sign-in, check, setup steps",
                onClick = { showTech = !showTech },
                last = true,
            )
        }
        if (showTech) {
            if ((oauth && settings.mcpUrl.isNotBlank()) || (!oauth && settings.neo4jUrl.isNotBlank())) {
                Block("Connection details") {
                    if (oauth && settings.mcpUrl.isNotBlank()) {
                        CopyBlock("MCP server URL", settings.mcpUrl)
                        if (state == MemoryState.NO_LOGIN) {
                            val googleEmail = settings.webEmail()
                            Note(
                                if (googleEmail != null) "Uses Google account: $googleEmail (Continue with Google)"
                                else "Set your Google email in Google accounts to pre-fill Continue with Google.",
                            )
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                AppButton(if (busy) "Opening…" else "Sign in / Reconnect", ButtonKind.Primary, enabled = !busy, compact = true) { signIn() }
                                AppButton("Verify MCP", ButtonKind.Secondary, enabled = !busy, compact = true) {
                                    busy = true; resultOk = null; result = "Verifying MCP…"
                                    setup.verifyMcp(settings.mcpUrl) { ok, error ->
                                        busy = false
                                        resultOk = ok != null
                                        result = ok ?: "Failed: ${error ?: "could not verify MCP."}"
                                    }
                                }
                                AppButton("Google account", ButtonKind.Open, enabled = !busy, compact = true) { vm.open("google-account", "memory") }
                                AppButton("Edit MCP & login", ButtonKind.Open, enabled = !busy, compact = true) { login() }
                            }
                        }
                    } else if (!oauth && settings.neo4jUrl.isNotBlank()) {
                        CopyBlock("Database address", settings.neo4jUrl)
                        Note("User: ${settings.neo4jUser} · Database: ${settings.neo4jDatabase}")
                    }
                }
            }
            Group("Database tools") {
                if (state != MemoryState.NO_LOGIN) {
                    PrefRow("Check connection", if (busy) "Checking…" else "Verify Aura reachability and schema state", onClick = { if (!busy) check() })
                }
                PrefRow(
                    if (state == MemoryState.NO_LOGIN) "Set up or edit MCP & login" else "View, copy, edit MCP & sign-in",
                    if (settings.connectionMode == ConnectionMode.OAUTH) "Inspect, copy, edit, or verify your MCP address and Aura sign-in" else "Edit database login or switch to Aura OAuth",
                    onClick = { login() },
                )
                PrefRow("Open Neo4j Aura", "Open console.neo4j.io in your browser", onClick = { openPage(context, AURA_CONSOLE_URL) })
                PrefRow("Setup steps, with screenshots", "Guided walkthrough for Neo4j Aura and Jarvis", onClick = { vm.open("setup", "memory") }, last = true)
            }
            FirstTimeSetupGuide(startOpen = !hasConfig) { vm.open("setup", "memory") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChangePasswordBlock(
    vm: JarvisViewModel,
    copyStatus: String,
    onOpenLogin: () -> Unit,
) {
    val look = LocalLook.current
    val context = LocalContext.current
    val setup = vm.jarvis.app.setup
    val settings = vm.jarvis.app.choices.live()
    var newPassword by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var pwBusy by remember { mutableStateOf(false) }
    var pwMsg by remember { mutableStateOf<String?>(null) }
    var pwRawError by remember { mutableStateOf<String?>(null) }
    var pwOk by remember { mutableStateOf<Boolean?>(null) }
    var pwFailed by remember { mutableStateOf(false) }
    var pwMissingConfig by remember { mutableStateOf(false) }
    var pwSavedOk by remember { mutableStateOf(false) }
    val passwordFocus = remember { FocusRequester() }
    var focusTick by remember { mutableStateOf(1) }

    LaunchedEffect(focusTick) {
        runCatching { passwordFocus.requestFocus() }
    }

    fun clearStatus() {
        pwMsg = null
        pwRawError = null
        pwOk = null
        pwFailed = false
        pwMissingConfig = false
        pwSavedOk = false
    }

    fun savePassword() {
        if (AuraCredentials.isPlaceholderPassword(newPassword)) {
            pwOk = false
            pwFailed = false
            pwMissingConfig = false
            pwSavedOk = false
            pwRawError = null
            pwMsg = "Type the new password first."
            focusTick++
            return
        }
        if (settings.neo4jUrl.isBlank() || settings.neo4jUser.isBlank()) {
            val base = settings.neo4jLoginDraft
            writeDraftAsync(
                settings,
                Neo4jLoginDraft(
                    url = base?.url?.ifBlank { settings.neo4jUrl } ?: settings.neo4jUrl,
                    user = base?.user?.ifBlank { settings.neo4jUser } ?: settings.neo4jUser,
                    password = newPassword,
                    database = base?.database?.ifBlank { settings.neo4jDatabase } ?: settings.neo4jDatabase,
                ),
            )
            pwOk = null
            pwFailed = false
            pwMissingConfig = true
            pwSavedOk = false
            pwRawError = null
            pwMsg = "Add your database address and user first to check this password. Your password is kept in the draft."
            return
        }
        val candidate = Neo4jConnection(
            settings.neo4jUrl.trim(),
            settings.neo4jUser.trim(),
            newPassword,
            settings.neo4jDatabase.trim().ifBlank { "neo4j" },
        )
        pwBusy = true
        clearStatus()
        setup.testPasswordConnection(candidate) { state, error, _ ->
            pwBusy = false
            when {
                error != null || state == null -> {
                    pwOk = false
                    pwFailed = true
                    pwRawError = error
                    pwMsg = plainTestErrorCause(error)
                }
                state.ready -> {
                    pwOk = true
                    pwSavedOk = true
                    newPassword = ""
                    pwMsg = "Done. Password saved and connected."
                }
                state.foreign -> {
                    pwOk = null
                    pwSavedOk = true
                    newPassword = ""
                    pwMsg = "Connected and saved, but this database uses a different layout."
                }
                else -> {
                    pwOk = null
                    pwSavedOk = true
                    newPassword = ""
                    pwMsg = "Connected and saved. This database is empty."
                }
            }
        }
    }

    Block("Change memory password") {
        Note("Change it on the database website first, then put the new one here.")
        AppButton("Open the website", ButtonKind.Secondary, compact = true) {
            if (AndroidPlatform.paymentOn(context)) {
                pwOk = null
                pwMsg = "Stopped while paying. Start again to open the website."
            } else {
                openPage(context, AURA_CONSOLE_URL)
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            OutlinedTextField(
                value = newPassword,
                onValueChange = { if (it != newPassword) { newPassword = it; clearStatus() } },
                label = { Text("New password") },
                singleLine = true,
                enabled = !pwBusy,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                colors = monolithFieldColors(),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.weight(1f).focusRequester(passwordFocus),
            )
            AppButton(if (showPassword) "Hide" else "Show", ButtonKind.Secondary, compact = true) { showPassword = !showPassword }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AppButton(if (pwBusy) "Saving…" else "Save", ButtonKind.Primary, enabled = !pwBusy, compact = true) { savePassword() }
            if (pwFailed) {
                AppButton("Save without testing", ButtonKind.Text, enabled = !pwBusy, compact = true) {
                    if (AuraCredentials.isPlaceholderPassword(newPassword)) {
                        pwOk = false
                        pwMsg = "Type the new password first."
                        focusTick++
                    } else {
                        settings.neo4jPassword = newPassword
                        clearLoginDraftPasswordAsync(settings)
                        newPassword = ""
                        pwFailed = false
                        pwRawError = null
                        pwOk = true
                        pwSavedOk = true
                        pwMsg = "Saved, not tested yet."
                    }
                }
            }
            if (pwMissingConfig) {
                AppButton("Open login details", ButtonKind.Secondary, compact = true) { onOpenLogin() }
            }
            if (pwSavedOk) {
                AppButton(AuraCredentials.PASSWORD_COPY_BUTTON, ButtonKind.Secondary, compact = true) { onOpenLogin() }
            }
        }
        pwMsg?.let { msg ->
            Text(
                msg,
                fontSize = 13.sp,
                color = when (pwOk) {
                    true -> look.go
                    false -> if (pwFailed) look.red else look.amber
                    null -> look.muted
                },
            )
        }
        pwRawError?.takeIf { it.isNotBlank() }?.let { Note(it) }
        if (pwFailed) Note("Nothing was saved.")
        if (pwSavedOk) Note("Save a new copy of your password so you have a spare.")
        Note(copyStatus)
    }
}
