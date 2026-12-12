package com.kbhatiya999.jarvis.core.presenter

import com.kbhatiya999.jarvis.core.memory.local.JournalEntry

data class PensieveState(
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

sealed interface PensieveIntent {
    data object Refresh : PensieveIntent
    data class Search(val query: String) : PensieveIntent
    data class PickMood(val mood: String?) : PensieveIntent
}

/** The journal, read back: search and mood filter over what [CoachReads.journal] holds. */
class PensievePresenter(private val reads: CoachReads) : Presenter<PensieveState, PensieveIntent>(PensieveState()) {
    override fun onIntent(intent: PensieveIntent) {
        when (intent) {
            PensieveIntent.Refresh -> set(current.copy(all = reads.journal()))
            is PensieveIntent.Search -> set(current.copy(query = intent.query))
            is PensieveIntent.PickMood -> set(current.copy(mood = intent.mood))
        }
    }
}
