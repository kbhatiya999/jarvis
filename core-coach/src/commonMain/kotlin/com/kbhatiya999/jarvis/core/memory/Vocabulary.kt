package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry

/**
 * 16/5.1: the names from memory the voice's transcription is told to listen for (`customVocabulary` in `inputAudioTranscription`, plain
 * strings; the Live API takes up to 1,000 and works best with about 100). People first (the owner's contacts and the people in memory),
 * then Areas, Projects, Things and Resources, the most recently changed first; nothing archived, done or dropped, never the vault, nothing
 * that reads like a sentence. The names go to Google with the audio they help to hear, the same provider as the talk itself.
 */
object Vocabulary {
    const val MAX_TERMS = 100
    const val MAX_WORDS = 4
    const val MAX_CHARS = 40

    private val ORDER = listOf("Person", "Area", "Project", "Thing", "Resource")
    private val ENDED = setOf("done", "dropped", "archived", "cancelled")

    /** A title that can be a name: a few words, not too long, some letter in it; trailing punctuation dropped. */
    fun term(title: String): String? {
        val t = title.trim().trimEnd('.', ',', ';', ':', '!', '?').replace(Regex("\\s+"), " ")
        if (t.length < 2 || t.length > MAX_CHARS || t.split(' ').size > MAX_WORDS || t.none { it.isLetter() }) return null
        return t
    }

    /** The terms, at most [max]: [people] (contacts and the owner's name) first, then the [catalogue] by kind and recency. */
    fun of(catalogue: List<CatalogueEntry>, people: List<String>, max: Int = MAX_TERMS): List<String> {
        fun rank(e: CatalogueEntry) = e.kinds.minOfOrNull { k -> ORDER.indexOf(k).takeIf { it >= 0 } ?: ORDER.size } ?: ORDER.size
        val items = catalogue.asSequence()
            .filter { !it.archived && it.visibility != "vault" && it.status?.lowercase() !in ENDED }
            .sortedWith(compareBy<CatalogueEntry> { rank(it) }.thenByDescending { it.updatedMs })
            .map { it.title }
        val seen = mutableSetOf<String>()
        return (people.asSequence() + items).mapNotNull(::term).filter { seen.add(Proposals.normalize(it)) }.take(max).toList()
    }
}
