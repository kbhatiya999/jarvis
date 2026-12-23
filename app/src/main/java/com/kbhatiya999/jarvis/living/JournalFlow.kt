package com.kbhatiya999.jarvis.living

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.core.memory.local.JournalEntry
import com.kbhatiya999.jarvis.granted
import com.kbhatiya999.jarvis.observe
import kotlinx.coroutines.launch

private val MOODS = listOf("calm", "happy", "grateful", "tired", "anxious", "sad", "frustrated", "stressed")

/** 84/9.4 The journal in the living look: write or talk, entries by day, delete with a second tap. */
@Composable
fun JournalPane(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val look = LocalLook.current
    val journal = vm.jarvis.app.journal
    val entries = journal.entries.observe()
    val unsorted = journal.workingSet.observe()?.takeIf { journal.currentWorkingSet() != null }?.unsortedJournal ?: 0
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    // T94 a half-written entry is kept when you leave, until it is saved
    val draft = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("screens", android.content.Context.MODE_PRIVATE)
    var text by remember { mutableStateOf(draft.getString("journal_draft", "").orEmpty()) }
    var moods by remember { mutableStateOf(setOf<String>()) }
    var visibility by remember { mutableStateOf("private") }
    var filter by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<JournalEntry?>(null) }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) vm.startJournalTalk() }
    LaunchedEffect(Unit) { journal.opened() }

    LivingPage("Journal", host, modifier) {
        LivingCard {
            LivingField(text, { text = it; draft.edit().putString("journal_draft", it).apply() }, "What is on your mind?", lines = 3)
            LivingChips(MOODS.map { it to it }, { it in moods }) { moods = if (it in moods) moods - it else moods + it }
            LivingChips(listOf("private" to "Private", "normal" to "Normal", "vault" to "Vault"), { it == visibility }) { visibility = it }
            Text(
                when (visibility) {
                    "vault" -> "Vault: never counted, offered or sorted, and not read unless you ask."
                    "normal" -> "Normal: it can be sorted into notes and a mood reading, and what comes from it is not private."
                    else -> "Private: it can be sorted into notes and a mood reading. It is never shown to other models."
                },
                style = LivingType.small, color = look.muted,
            )
            LivingButtons {
                LivingButton("Save", primary = true) {
                    if (text.isBlank()) return@LivingButton
                    val words = text
                    val chosen = moods.toList()
                    scope.launch {
                        val r = journal.write(words, chosen, visibility, "app")
                        note = if (r.ok) "That's done. ${r.text}" else r.text
                        if (r.ok) { text = ""; moods = emptySet(); draft.edit().remove("journal_draft").apply() }
                    }
                }
                LivingButton(if (vm.listening) "Stop" else "Talk") {
                    if (granted(context, Manifest.permission.RECORD_AUDIO) || vm.listening) vm.startJournalTalk() else mic.launch(Manifest.permission.RECORD_AUDIO)
                }
                LivingButton("Read again") {
                    note = "Reading…"
                    scope.launch { note = if (journal.refresh()) "Read just now." else "Could not read your journal now." }
                }
            }
            note?.let { Text(it, style = LivingType.small, color = look.muted) }
        }
        if (unsorted > 0) Text(if (unsorted == 1) "1 entry is not sorted yet" else "$unsorted entries are not sorted yet", style = LivingType.small, color = look.accent)
        if (entries.size > 5) LivingField(filter, { filter = it }, "Find a word or a mood")
        val word = filter.trim()
        val shown = entries.filter { word.isEmpty() || it.text.contains(word, true) || it.mood.any { m -> m.contains(word, true) } }
        if (entries.isEmpty()) Text("Nothing here yet. Write something above, or tap Talk and say it.", style = LivingType.body, color = look.muted)
        val today = clock.localDate(clock.now())
        shown.groupBy { clock.localDate(it.atMs) }.forEach { (day, list) ->
            LivingCard {
                Text(if (day == today) "Today" else day, style = LivingType.small, color = look.accent)
                list.forEach { e ->
                    val bits = buildList {
                        add(clock.describe(e.atMs))
                        if (e.mood.isNotEmpty()) add(e.mood.joinToString(", "))
                        if (e.visibility == "vault") add("vault")
                        if (e.pending) add("waiting to be sent") else if (e.sorted) add("sorted")
                    }
                    Text(e.text, style = LivingType.body, color = look.text)
                    Text(bits.joinToString(" · "), style = LivingType.small, color = look.muted)
                    if (e.filedAs.isNotEmpty()) Text("Filed as: " + e.filedAs.joinToString("; "), style = LivingType.small, color = look.muted)
                    e.reading?.let { Text("Mood: $it", style = LivingType.small, color = look.muted) }
                    LivingButtons {
                        if (deleting?.id == e.id) {
                            LivingButton("Delete for good", primary = true) { deleting = null; scope.launch { note = journal.delete(e.id).text } }
                            LivingButton("Keep") { deleting = null }
                        } else LivingButton("Delete") { deleting = e }
                    }
                }
            }
        }
    }
}
