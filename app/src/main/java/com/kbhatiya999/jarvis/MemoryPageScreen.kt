package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.ConnectionMode
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.living.LocalLook

/**
 * Memory: the Neo4j database Jarvis remembers in. The screen shows what a person needs now and nothing else: how the connection stands with the one action that state asks for, and the
 * count of what waits to be filed (36/2.3). What is rarely needed (check the connection, sign in again, another database, a password login,
 * export, convert an earlier memory, Aura's console, the setup steps) is in the three dots.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryScreen(vm: JarvisViewModel) {
    val look = LocalLook.current
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val ws = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }
    var result by remember { mutableStateOf<String?>(null) }
    var resultOk by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    val state = settings.memoryState
    val converting = settings.convertStage in listOf("INTERRUPTED", "FORMING", "CHECKING")
    val hasConfig = settings.hasSavedMemoryConfig
    val oauth = settings.connectionMode == ConnectionMode.OAUTH

    fun check() {
        busy = true; resultOk = null; result = "Checking…"
        memory.checkGraph { _, error ->
            busy = false
            resultOk = error == null
            result = error?.let { "Failed: $it" } ?: "Connected."
        }
    }
    fun login() = vm.open("memory-login", "memory")

    Page("Memory", onBack = { vm.closeScreen() }) {
        // Primary database state and Quick Reconnect fast-path for returning users
        Block(if (hasConfig && state == MemoryState.NO_LOGIN) "Quick Reconnect" else "Connection", tone = if (hasConfig && state == MemoryState.NO_LOGIN) CardTone.Highlight else CardTone.Plain) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        when (state) {
                            MemoryState.NO_LOGIN -> if (hasConfig) "Saved endpoint · Sign in to reconnect" else "Not signed in to Neo4j Aura"
                            MemoryState.NOT_SET_UP -> "Signed in, not set up for Jarvis yet"
                            MemoryState.UNTESTED -> "Signed in, not checked yet"
                            MemoryState.READY -> "Signed in, in Jarvis's layout, ready to use"
                        },
                        color = if (state == MemoryState.READY) look.go else if (hasConfig && state == MemoryState.NO_LOGIN) look.amber else look.muted,
                        fontSize = 14.sp,
                        fontWeight = if (hasConfig) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
                Chip(if (state == MemoryState.READY) "Ready" else if (state == MemoryState.NO_LOGIN) (if (hasConfig) "Reconnect" else "Sign in") else "Check", if (state == MemoryState.READY) ChipKind.Ok else ChipKind.Warn)
            }
            val stealth = settings.stealthMode // 76/8.1
            val scrub = memory.stealthScrub()
            if (oauth && settings.mcpUrl.isNotBlank()) {
                if (!stealth) CopyBlock("MCP server URL", settings.mcpUrl)
                else Note("MCP server URL hidden in Stealth Mode")
            } else if (!oauth && settings.neo4jUrl.isNotBlank()) {
                if (!stealth) {
                    CopyBlock("Database address", settings.neo4jUrl)
                    Note("User: ${settings.neo4jUser} · Database: ${settings.neo4jDatabase}")
                } else {
                    Note("Database connection details hidden in Stealth Mode")
                }
            }
            if (state == MemoryState.NO_LOGIN) {
                if (oauth && settings.mcpUrl.isNotBlank()) {
                    val googleEmail = if (stealth) null else settings.webEmail()
                    Note(
                        if (googleEmail != null) "Uses Google account: $googleEmail (Continue with Google)"
                        else if (stealth) "Uses your saved Google account (hidden in Stealth Mode)"
                        else "Set your Google email in Google accounts to pre-fill Continue with Google.",
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppButton(if (busy) "Opening…" else "Sign in / Reconnect", ButtonKind.Primary, enabled = !busy, compact = true) {
                            busy = true; resultOk = null; result = "Opening Aura's sign-in…"; SignInStatus.message = null; SignInStatus.origin = "memory"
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
                        AppButton("Verify MCP", ButtonKind.Secondary, enabled = !busy, compact = true) {
                            busy = true; resultOk = null; result = "Verifying MCP…"
                            memory.verifyMcp(settings.mcpUrl) { ok, error ->
                                busy = false
                                resultOk = ok != null
                                result = ok ?: "Failed: ${error ?: "could not verify MCP."}"
                            }
                        }
                        AppButton("Google account", ButtonKind.Open, enabled = !busy, compact = true) { vm.open("google-account", "memory") }
                        AppButton("Edit MCP & login", ButtonKind.Open, enabled = !busy, compact = true) { login() }
                    }
                } else {
                    AppButton("Set up / Sign in", ButtonKind.Done) { login() }
                }
            } else {
                when (settings.graphLayout) {
                    "EMPTY" -> {
                        Hint("The database is empty. Setting it up adds Jarvis's labels, indexes and your profile; none of your data.")
                        AppButton(if (busy) "Setting up…" else "Set up the database", ButtonKind.Done, enabled = !busy) {
                            busy = true; resultOk = null; result = "Setting up…"; memory.setUpGraph { result = it; resultOk = !it.startsWith("Setup stopped") && !it.startsWith("Failed"); busy = false }
                        }
                    }
                    "OLD" -> {
                        Hint("This database holds your earlier Jarvis memory, in the old layout. Nothing was changed or deleted.")
                        AppButton("Convert this memory (backup first)", ButtonKind.Open) { vm.open("memory-convert", "memory") }
                        AppButton("Use another database", ButtonKind.Secondary) { login() }
                    }
                    "OTHER" -> {
                        Hint("This database holds other data. Jarvis needs an empty one of its own, and will not write to this one.")
                        AppButton("Use another database", ButtonKind.Secondary) { login() }
                    }
                    else -> if (state == MemoryState.UNTESTED) AppButton(if (busy) "Checking…" else "Check connection", enabled = !busy) { check() }
                }
            }
            if (converting) {
                Hint("A conversion of your earlier memory is not finished.", look.amber)
                AppButton("Open the conversion", ButtonKind.Open) { vm.open("memory-convert", "memory") }
            }
            (SignInStatus.message ?: result)?.let { msg ->
                Hint(
                    scrub(msg),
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

        if (!hasConfig) {
            FirstTimeSetupGuide(startOpen = true) { vm.open("setup", "memory") }
        }

        // Database tools surfaced directly instead of hidden in an overflow menu
        Group("Database tools") {
            if (state != MemoryState.NO_LOGIN) {
                PrefRow("Check connection", if (busy) "Checking…" else "Verify Aura reachability and schema state", onClick = { if (!busy) check() })
            }
            PrefRow(
                if (state == MemoryState.NO_LOGIN) "Set up or edit MCP & login" else "View, copy, edit MCP & sign-in",
                if (settings.connectionMode == ConnectionMode.OAUTH) "Inspect, copy, edit, or verify your MCP address and Aura sign-in" else "Edit database login or switch to Aura OAuth",
                onClick = { login() },
            )
            PrefRow("Export memory", "Write your whole graph to a JSON file in Downloads", onClick = { vm.open("memory-export", "memory") })
            PrefRow(
                "Convert earlier memory",
                when (settings.convertStage) {
                    "INTERRUPTED" -> "Unfinished conversion: finish it"
                    "FORMING" -> "It still has to be formed"
                    "CHECKING" -> "Check nothing was lost"
                    "DONE" -> "Done"
                    else -> "Optional: migrate an older Jarvis graph layout"
                },
                onClick = { vm.open("memory-convert", "memory") },
            )
            PrefRow("Open Neo4j Aura", "Open console.neo4j.io in your browser", onClick = { openPage(context, AURA_CONSOLE_URL) })
            PrefRow("Setup steps, with screenshots", "Guided walkthrough for Neo4j Aura and Jarvis", onClick = { vm.open("setup", "memory") }, last = true)
        }
        if (hasConfig) {
            FirstTimeSetupGuide(startOpen = false) { vm.open("setup", "memory") }
        }
    }
}
