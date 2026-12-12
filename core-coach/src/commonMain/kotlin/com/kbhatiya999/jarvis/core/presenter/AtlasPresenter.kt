package com.kbhatiya999.jarvis.core.presenter

data class AtlasEntry(val destination: Destination, val label: String, val hint: String, val count: Int = 0)

data class AtlasState(val entries: List<AtlasEntry> = emptyList())

sealed interface AtlasIntent {
    data object Refresh : AtlasIntent
    data class Open(val destination: Destination) : AtlasIntent
}

/** The map of everywhere: one line per place, with the number worth seeing next to it (what waits in the queue). */
class AtlasPresenter(private val reads: CoachReads, private val go: (Destination) -> Unit = {}) : Presenter<AtlasState, AtlasIntent>(AtlasState()) {
    override fun onIntent(intent: AtlasIntent) {
        when (intent) {
            AtlasIntent.Refresh -> set(AtlasState(entries(reads.queueView().count)))
            is AtlasIntent.Open -> go(intent.destination)
        }
    }

    companion object {
        fun entries(queued: Int): List<AtlasEntry> = listOf(
            AtlasEntry(Destination.Stage, "Stage", "Who is here and the one thing to look at"),
            AtlasEntry(Destination.Broadsheet(BroadsheetPage.TODAY), "Today", "What to do now"),
            AtlasEntry(Destination.Broadsheet(BroadsheetPage.TALK), "Talk", "The conversation"),
            AtlasEntry(Destination.Landscape(LandscapeLens.STRUCTURE), "Structure", "Projects, areas, resources, archive"),
            AtlasEntry(Destination.Landscape(LandscapeLens.REVIEW), "Review", "Plan ahead and look back"),
            AtlasEntry(Destination.Pensieve, "Journal", "What you said, kept"),
            AtlasEntry(Destination.QueueSheet, "Queue", "Waiting for Gemini", queued),
            AtlasEntry(Destination.PersonaSheet, "Persona", "Who is on stage"),
            AtlasEntry(Destination.Settings(), "Settings", "Connections, keys, voice, data"),
        )
    }
}
