package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.kbhatiya999.jarvis.core.memory.MemoryState

/**
 * Memory: the Neo4j database Jarvis remembers in. The screen shows what a person needs now and nothing else: how the connection stands with the one action that state asks for, and the
 * count of what waits to be filed (36/2.3). What is rarely needed (check the connection, sign in again, another database, a password login,
 * export, convert an earlier memory, Aura's console, the setup steps) is in the three dots.
 */
@Composable
fun MemoryScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val ws = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val state = settings.memoryState
    val converting = settings.convertStage in listOf("INTERRUPTED", "FORMING", "CHECKING")

    fun check() {
        busy = true; result = "Checking…"
        memory.checkGraph { _, error -> busy = false; result = error?.let { "Failed: $it" } ?: "Connected." }
    }
    fun login() = vm.open("memory-login", "memory")

    Page("Memory database", onBack = { vm.closeScreen() }) {
        // Primary database state and action
        Block("Connection") {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        when (state) {
                            MemoryState.NO_LOGIN -> "Not signed in to Neo4j Aura"
                            MemoryState.NOT_SET_UP -> "Signed in, not set up for Jarvis yet"
                            MemoryState.UNTESTED -> "Signed in, not checked yet"
                            MemoryState.READY -> "Signed in, in Jarvis's layout, ready to use"
                        },
                        color = Ui.Muted, fontSize = 14.sp,
                    )
                }
                Chip(if (state == MemoryState.READY) "Ready" else if (state == MemoryState.NO_LOGIN) "Sign in" else "Check", if (state == MemoryState.READY) ChipKind.Ok else ChipKind.Warn)
            }
            if (state == MemoryState.NO_LOGIN) {
                AppButton("Sign in", ButtonKind.Done) { login() }
            } else {
                when (settings.graphLayout) {
                    "EMPTY" -> {
                        Hint("The database is empty. Setting it up adds Jarvis's labels, indexes and your profile; none of your data.")
                        AppButton(if (busy) "Setting up…" else "Set up the database", ButtonKind.Done, enabled = !busy) {
                            busy = true; result = "Setting up…"; memory.setUpGraph { result = it; busy = false }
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
                Hint("A conversion of your earlier memory is not finished.", Ui.Warn)
                AppButton("Open the conversion", ButtonKind.Open) { vm.open("memory-convert", "memory") }
            }
            result?.let { Hint(it, if (it.startsWith("Failed") || it.startsWith("Setup stopped")) Ui.Bad else Ui.Muted) }
            // 36/2.3 What waits to be filed is only counted here; queuing it and handing it over is the Gemini tab's.
            val raw = ws?.unsortedRaw ?: 0
            val inbox = ws?.unsortedInbox ?: 0
            if (raw + inbox > 0) Hint("$raw things you said and $inbox notes with no home are waiting to be filed.")
        }

        // Database tools surfaced directly instead of hidden in an overflow menu
        Group("Database tools") {
            if (state != MemoryState.NO_LOGIN) {
                PrefRow("Check connection", if (busy) "Checking…" else "Verify Aura reachability and schema state", onClick = { if (!busy) check() })
            }
            PrefRow(if (state == MemoryState.NO_LOGIN) "Sign in to Neo4j Aura" else "Switch database or sign in again", "Configure Aura OAuth or database password credentials", onClick = { login() })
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
    }
}
