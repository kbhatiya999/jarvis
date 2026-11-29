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
 * place to ask Gemini to organise what was captured (always there, with how much waits). What is rarely needed (check the connection, sign in again, another database, a password login,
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
    var organiseNote by remember { mutableStateOf<String?>(null) }
    val state = settings.memoryState
    val converting = settings.convertStage in listOf("INTERRUPTED", "FORMING", "CHECKING")

    fun check() {
        busy = true; result = "Checking…"
        memory.checkGraph { _, error -> busy = false; result = error?.let { "Failed: $it" } ?: "Connected." }
    }
    fun login() = vm.open("memory-login", "memory")

    Page("Memory", onBack = { vm.closeScreen() }, action = {
        OverflowMenu { close ->
            if (state != MemoryState.NO_LOGIN) MenuItem("Check connection", enabled = !busy) { close(); check() }
            MenuItem(if (state == MemoryState.NO_LOGIN) "Sign in" else "Sign in again") { close(); login() }
            MenuItem("Use another database") { close(); login() }
            MenuItem("Use a database password instead") { close(); login() }
            MenuItem("Export memory") { close(); vm.open("memory-export", "memory") }
            MenuItem(
                when (settings.convertStage) {
                    "INTERRUPTED" -> "Convert earlier memory: finish it"
                    "FORMING" -> "Convert earlier memory: Gemini still has to form it"
                    "CHECKING" -> "Convert earlier memory: check nothing was lost"
                    "DONE" -> "Convert earlier memory: done"
                    else -> "Convert earlier memory"
                },
            ) { close(); vm.open("memory-convert", "memory") }
            MenuItem("Open Neo4j Aura") { close(); openPage(context, AURA_CONSOLE_URL) }
            MenuItem("Setup steps, with screenshots") { close(); vm.open("setup", "memory") }
        }
    }) {
        // How the connection stands, and the one action that state asks for.
        AppCard {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Your memory", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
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
                AppButton("Sign in", modifier = Modifier.fillMaxWidth()) { login() }
            } else {
                when (settings.graphLayout) {
                    "EMPTY" -> {
                        Hint("The database is empty. Setting it up adds Jarvis's labels, indexes and your profile; none of your data.")
                        AppButton(if (busy) "Setting up…" else "Set up the database", enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            busy = true; result = "Setting up…"; memory.setUpGraph { result = it; busy = false }
                        }
                    }
                    "OLD" -> {
                        Hint("This database holds your earlier Jarvis memory, in the old layout. Nothing was changed or deleted.")
                        AppButton("Convert this memory (backup first)", modifier = Modifier.fillMaxWidth()) { vm.open("memory-convert", "memory") }
                        AppButton("Use another database", ButtonKind.Secondary, modifier = Modifier.fillMaxWidth()) { login() }
                    }
                    "OTHER" -> {
                        Hint("This database holds other data. Jarvis needs an empty one of its own, and will not write to this one.")
                        AppButton("Use another database", ButtonKind.Secondary, modifier = Modifier.fillMaxWidth()) { login() }
                    }
                    else -> if (state == MemoryState.UNTESTED) AppButton(if (busy) "Checking…" else "Check connection", enabled = !busy, modifier = Modifier.fillMaxWidth()) { check() }
                }
            }
            if (converting) {
                Hint("A conversion of your earlier memory is not finished.", Ui.Warn)
                AppButton("Open the conversion", ButtonKind.Secondary, modifier = Modifier.fillMaxWidth()) { vm.open("memory-convert", "memory") }
            }
            result?.let { Hint(it, if (it.startsWith("Failed") || it.startsWith("Setup stopped")) Ui.Bad else Ui.Muted) }
        }

        // Where Jarvis asks Gemini to organise: always here, with how much waits.
        val raw = ws?.unsortedRaw ?: 0
        val inbox = ws?.unsortedInbox ?: 0
        val waiting = raw + inbox > 0
        AppCard {
            Text("Organise with Gemini", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text(
                if (waiting) "$raw things you said and $inbox notes with no home are waiting to be filed." else "Nothing is waiting. You can still ask Gemini to tidy up.",
                color = Ui.Muted, fontSize = 14.sp,
            )
            Hint("Gemini files them in the right place in your memory. Jarvis copies the request and opens Gemini: paste it in a Task chat.")
            if (settings.skillAdded) {
                AppButton("Organise with Gemini", if (waiting) ButtonKind.Primary else ButtonKind.Secondary, modifier = Modifier.fillMaxWidth()) { organiseNote = memory.sortInGemini() }
            } else {
                AppButton("Set up Gemini first", modifier = Modifier.fillMaxWidth()) { vm.open("setup", "memory") }
            }
            organiseNote?.let { Hint(it) }
        }
    }
}
