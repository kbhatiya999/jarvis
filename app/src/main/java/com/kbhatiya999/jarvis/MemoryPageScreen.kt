package com.kbhatiya999.jarvis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.memory.MemoryState

/**
 * Memory: the Neo4j database Jarvis remembers in. Its connection and its state, the Aura pages that make one, and the maintenance that is rarely needed (export, convert an
 * earlier memory). Replaces Memory connection, Database, Export and Convert as separate rows. Signing in itself is on its own page, reached from here.
 */
@Composable
fun MemoryScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val state = settings.memoryState
    Page("Memory", onBack = { vm.closeScreen() }) {
        SectionLabel("Connection")
        Group {
            PrefRow("Neo4j Aura", if (state == MemoryState.NO_LOGIN) "Not signed in" else "Signed in", onClick = { vm.open("memory-login", "memory") }) {
                Chip(if (state == MemoryState.NO_LOGIN) "Sign in" else "Signed in", if (state == MemoryState.NO_LOGIN) ChipKind.Warn else ChipKind.Ok)
            }
            PrefRow("Database", when (state) { MemoryState.READY -> "In Jarvis's layout, ready to use"; MemoryState.NOT_SET_UP -> "Signed in, not set up for Jarvis yet"; MemoryState.UNTESTED -> "Not checked yet"; else -> "Sign in first" }, last = true) {
                Chip(if (state == MemoryState.READY) "Ready" else "Check", if (state == MemoryState.READY) ChipKind.Ok else ChipKind.Warn)
            }
        }
        if (state != MemoryState.NO_LOGIN) {
            when (settings.graphLayout) {
                "EMPTY" -> {
                    Hint("The database is empty. Setting it up creates Jarvis's labels, indexes and your profile node. It adds none of your data.")
                    AppButton(if (busy) "Setting up…" else "Set up the database", enabled = !busy, modifier = Modifier.fillMaxWidthCompat()) { busy = true; result = "Setting up…"; memory.setUpGraph { result = it; busy = false } }
                }
                "OLD", "OTHER" -> {
                    val old = settings.graphLayout == "OLD"
                    Hint(if (old) "This database already holds your earlier Jarvis memory, in the old layout. Jarvis does not change it and nothing was deleted." else "This database already holds other data. The new layout needs an empty database of its own; Jarvis will not set one up here.", Ui.Warn)
                    if (old) {
                        Hint("Two ways to move to the new format: replace this database in place (the app makes a complete backup and checks it first), or sign in to a second, empty database and leave this one as it is.")
                        AppButton("Convert this memory (backup first)", modifier = Modifier.fillMaxWidthCompat()) { vm.open("memory-convert", "memory") }
                    }
                    AppButton("Use another database", ButtonKind.Secondary, modifier = Modifier.fillMaxWidthCompat()) { vm.open("memory-login", "memory") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(if (busy) "Checking…" else "Check connection", if (settings.graphLayout == "EMPTY") ButtonKind.Secondary else ButtonKind.Primary, enabled = !busy) {
                    busy = true; result = "Checking…"
                    memory.checkGraph { _, error -> busy = false; result = error?.let { "Failed: $it" } ?: "Connected." }
                }
                AppButton("Sign in again", ButtonKind.Secondary) { vm.open("memory-login", "memory") }
            }
        } else {
            AppButton("Sign in", modifier = Modifier.fillMaxWidthCompat()) { vm.open("memory-login", "memory") }
        }
        result?.let { Hint(it, if (it.startsWith("Failed") || it.startsWith("Setup stopped")) Ui.Bad else Ui.Muted) }

        SectionLabel("Your database on the web")
        WebButton(WebSite.NEO4J_AURA, "Create or open your database", AURA_CONSOLE_URL)
        WebButton(WebSite.NEO4J_DOCS, "How the MCP address works", AURA_MCP_GUIDE_URL)
        AppButton("Show me the steps, with screenshots", ButtonKind.Text) { vm.open("setup", "memory") }

        SectionLabel("Maintenance")
        Group {
            PrefRow("Export memory", "A file to keep, or to give to Gemini", onClick = { vm.open("memory-export", "memory") })
            PrefRow("Convert earlier memory", when (settings.convertStage) { "INTERRUPTED" -> "Cut short: open it to finish"; "FORMING" -> "Gemini still has to form it"; "CHECKING" -> "To check that nothing was lost"; "DONE" -> "Done"; else -> "Bring an old export over, with a backup first" }, onClick = { vm.open("memory-convert", "memory") }, last = true) {
                if (settings.convertStage in listOf("INTERRUPTED", "FORMING", "CHECKING")) Chip("Open", ChipKind.Warn)
            }
        }
        SectionLabel("Advanced")
        Group { PrefRow("Use a database password instead", "Full control of the database; signing in is safer", onClick = { vm.open("memory-login", "memory") }, last = true) }
        Hint("Signing in only works while “Tool authentication with Aura user” is on for your instance (Aura: Organization, Security).")
    }
}

private fun Modifier.fillMaxWidthCompat() = this.then(Modifier.fillMaxWidth())
