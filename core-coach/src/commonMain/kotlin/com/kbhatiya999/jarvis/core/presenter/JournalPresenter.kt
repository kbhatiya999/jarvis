package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.local.JournalEntry

data class JournalState(
    val all: List<JournalEntry> = emptyList(),
    val query: String = "",
    val mood: String? = null,
) {
    /** Newest first, narrowed by the words typed and the mood picked. */
    val shown: List<JournalEntry> get() = all
        .filter { e -> query.isBlank() || e.text.contains(query.trim(), ignoreCase = true) }
        .filter { e -> mood == null || e.mood.any { it.equals(mood, ignoreCase = true) } }
        .sortedByDescending { it.atMs }
    val moods: List<String> get() = all.flatMap { it.mood }.map { it.lowercase() }.distinct().sorted()
}

sealed interface JournalIntent {
    data object Refresh : JournalIntent
    data class Search(val query: String) : JournalIntent
    data class PickMood(val mood: String?) : JournalIntent
}

/** The journal as a full page, read back: search and mood filter over what [CoachReads.journal] holds. */
class JournalPresenter(private val reads: CoachReads) : Presenter<JournalState, JournalIntent>(JournalState()) {
    override fun onIntent(intent: JournalIntent) {
        when (intent) {
            JournalIntent.Refresh -> set(current.copy(all = reads.journal()))
            is JournalIntent.Search -> set(current.copy(query = intent.query))
            is JournalIntent.PickMood -> set(current.copy(mood = intent.mood))
        }
    }
}
