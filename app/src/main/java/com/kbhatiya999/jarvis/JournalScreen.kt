package com.kbhatiya999.jarvis

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import kotlinx.coroutines.launch

/** The words a mood can be told in, one tap each (a few, not a form). */
private val MOODS = listOf("calm", "happy", "grateful", "tired", "anxious", "sad", "frustrated", "stressed")

/**
 * The journal (09/3.2): the person's own words, kept in their memory, private. A write card (text or Talk), the entries by day, and, when some wait, a count (36/2.3: sorting them is queued and handed over from the Gemini tab; nothing on this phone sorts the journal). Writing needs no model: Save puts the words in memory at once, or in the outbox while memory cannot be reached,
 * and the entry says it is waiting.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JournalScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val stealth = settings.stealthMode // 76/8.1
    val scrub = memory.stealthScrub()
    val entries = memory.journalEntries.observe()
    val unsorted = memory.workingSet.observe()?.takeIf { memory.currentWorkingSet() != null }?.unsortedJournal ?: 0
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var moods by remember { mutableStateOf(setOf<String>()) }
    var visibility by remember { mutableStateOf("private") } // 11/5: private, normal or vault: the person chooses
    var filter by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<JournalEntry?>(null) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) vm.startJournalTalk() }
    LaunchedEffect(Unit) { memory.journalOpened() }

    Page("Journal", onBack = { vm.closeScreen() }, action = {
        AppButton("Read again", ButtonKind.Text) { note = "Reading…"; scope.launch { note = if (memory.refreshJournal()) "Read just now." else "Could not read your journal now." } }
    }) {
        Block("Write it down") {
            OutlinedTextField(
                value = text, onValueChange = { text = it }, placeholder = { Text("What is on your mind?") },
                modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 8,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MOODS.forEach { m -> ChoiceChip(m, m in moods) { moods = if (m in moods) moods - m else moods + m } }
            }
            PrefChoice(listOf("private" to "Private", "normal" to "Normal", "vault" to "Vault"), visibility) { visibility = it }
            Hint(when (visibility) {
                "vault" -> "Vault: never counted, offered or sorted, and not read unless you ask."
                "normal" -> "Normal: it can be sorted into notes and a mood reading, and what comes from it is not private."
                else -> "Private: it can be sorted into notes and a mood reading. It is never shown to other models."
            })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Save", ButtonKind.Done, enabled = text.isNotBlank()) {
                    val words = text
                    val chosen = moods.toList()
                    scope.launch {
                        val r = memory.journal(words, chosen, visibility, "app")
                        note = r.text
                        if (r.ok) { text = ""; moods = emptySet() }
                    }
                }
                AppButton(if (vm.listening) "Stop" else "Talk", if (vm.listening) ButtonKind.Danger else ButtonKind.Secondary) {
                    if (granted(context, Manifest.permission.RECORD_AUDIO) || vm.listening) vm.startJournalTalk() else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
            note?.let { Hint(if (stealth) scrub(it) else it) }
        }

        if (unsorted > 0) {
            Block(tone = CardTone.Highlight) {
                Text(if (unsorted == 1) "1 entry is not sorted yet" else "$unsorted entries are not sorted yet", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Hint("They become notes and a mood reading in your memory. This phone does not sort the journal.")
            }
        }

        val word = filter.trim()
        val shown = entries.filter { word.isEmpty() || it.text.contains(word, ignoreCase = true) || it.mood.any { m -> m.contains(word, ignoreCase = true) } }
        if (entries.size > 5 || entries.isEmpty() || shown.isEmpty()) Block("Entries") {
            if (entries.size > 5) OutlinedTextField(value = filter, onValueChange = { filter = it }, placeholder = { Text("Find a word or a mood") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (entries.isEmpty()) {
                Hint("Nothing here yet. Write something above, or tap Talk and say it.")
            } else if (shown.isEmpty()) {
                Hint(if (stealth) "Nothing matches." else "Nothing matches “$word”.")
            }
        }
        val today = clock.localDate(clock.now())
        shown.groupBy { clock.localDate(it.atMs) }.forEach { (day, list) ->
            Group(if (day == today) "Today" else day) {
                list.forEachIndexed { i, e -> JournalRow(e, clock::describe, stealth, last = i == list.lastIndex) { deleting = e } }
            }
        }
    }

    deleting?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this entry?") },
            text = { Text("It is removed from your memory. What was made from it stays, without the link to these words.") },
            confirmButton = {
                AppButton("Delete", ButtonKind.Danger) {
                    deleting = null
                    scope.launch { note = memory.deleteJournal(entry.id).text }
                }
            },
            dismissButton = { AppButton("Cancel", ButtonKind.Text) { deleting = null } },
        )
    }
}

/** One entry: the words, when, the mood and whether it waits to be sent or is sorted, what Gemini made of it, and a menu to delete it. */
@Composable
private fun JournalRow(e: JournalEntry, describe: (Long) -> String, stealth: Boolean, last: Boolean, onDelete: () -> Unit) {
    val bits = buildList {
        add(describe(e.atMs))
        if (e.mood.isNotEmpty()) add(if (stealth) "${e.mood.size} mood${if (e.mood.size == 1) "" else "s"}" else e.mood.joinToString(", "))
        if (e.visibility == "vault") add("vault")
        if (e.pending) add("waiting to be sent") else if (e.sorted) add("sorted")
    }
    val filed = if (e.filedAs.isNotEmpty()) {
        "\nFiled as: " + if (stealth) e.filedAs.joinToString("; ") { com.kbhatiya999.jarvis.core.memory.StealthMask.title(it, true) } else e.filedAs.joinToString("; ")
    } else ""
    val reading = if (stealth) e.reading?.let { "\nMood reading: hidden" }.orEmpty() else e.reading?.let { "\nMood: $it" }.orEmpty()
    PrefRow(com.kbhatiya999.jarvis.core.memory.StealthMask.title(e.text, stealth), bits.joinToString(" · ") + filed + reading, last = last, trailing = {
        OverflowMenu { close -> MenuItem("Delete") { close(); onDelete() } }
    })
}
