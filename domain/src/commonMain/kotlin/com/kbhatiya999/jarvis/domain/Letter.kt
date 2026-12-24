package com.kbhatiya999.jarvis.domain

/**
 * 145/40.50 Pure rules for Piece A's letter (docs/design-v2/17-first-piece.md, A2).
 * Things in, plain rule-written sentences and a "See all N" count out. No model is ever called.
 * [Length] hides reading only and never drops or moves an entry.
 */
object Letter {
    enum class Length(val label: String) {
        SHORT("Short"),
        USUAL("Usual"),
        LONG("Long"),
    }

    /** Exact order shared by the letter and See all. */
    enum class Section(val label: String) {
        TODAY("Today"),
        COMING("Coming"),
        WAITING("Waiting"),
        UNDECIDED("Not yet decided"),
        STUCK("Stuck"),
        SAVED("Saved"),
        FINISHED("Finished"),
    }

    data class Entry(
        val id: String,
        val title: String,
        val section: Section,
        val detail: String? = null,
        val time: String? = null,
        val faint: Boolean = false,
    )

    data class Sentence(
        val section: Section,
        val text: String,
        val ids: List<String>,
    )

    data class Note(
        val hour: Int,
        val length: Length,
        val greeting: String,
        val sentences: List<Sentence>,
        val shownCount: Int,
        val totalCount: Int,
        val seeAllLabel: String,
        val entries: List<Entry>,
        val unconfirmedCount: Int = 0,
        val sundayLine: String? = null,
        val syncSummary: String? = null,
        val readAtLabel: String? = null,
    ) {
        val footer: String
            get() = if (totalCount == 0) "Nothing stored here yet." else "$shownCount here. $seeAllLabel."
    }

    /** Pure rule builder: same [items] always give the same letter and total count. */
    fun compose(
        hour: Int,
        items: List<Entry>,
        length: Length = Length.USUAL,
        syncSummary: String? = null,
        readAtLabel: String? = null,
        unconfirmedCount: Int = 0,
        dayOfWeekIso: Int? = null,
    ): Note {
        val bySection = Section.entries.associateWith { sec -> items.filter { it.section == sec } }
        val ordered = Section.entries.flatMap { sec -> bySection[sec].orEmpty() }
        val allSentences = Section.entries.mapNotNull { sec ->
            val list = bySection[sec].orEmpty()
            if (list.isEmpty()) null else buildSentence(sec, list)
        }
        val limit = when (length) {
            Length.SHORT -> 1
            Length.USUAL -> 3
            Length.LONG -> allSentences.size
        }
        val visible = allSentences.take(limit)
        val shownIds = visible.flatMap { it.ids }.toSet()
        val greet = when {
            hour < 12 -> "Morning."
            hour < 17 -> "Afternoon."
            else -> "Evening."
        }
        val total = ordered.size
        val shown = shownIds.size.coerceAtMost(total)
        val finalSentences = if (visible.isEmpty()) {
            listOf(Sentence(Section.TODAY, "Nothing is waiting on you right now.", emptyList()))
        } else {
            visible
        }
        return Note(
            hour = hour,
            length = length,
            greeting = greet,
            sentences = finalSentences,
            shownCount = shown,
            totalCount = total,
            seeAllLabel = "See all $total",
            entries = ordered,
            unconfirmedCount = unconfirmedCount,
            sundayLine = if (dayOfWeekIso == 7 && unconfirmedCount > 0) "$unconfirmedCount still not confirmed" else null,
            syncSummary = syncSummary?.takeIf { it.isNotBlank() },
            readAtLabel = readAtLabel?.takeIf { it.isNotBlank() },
        )
    }

    /** Case-insensitive jump filter for See all. Blank query returns every entry in order. */
    fun jump(entries: List<Entry>, query: String): List<Entry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return entries
        return entries.filter { e ->
            e.title.lowercase().contains(q) ||
                e.section.label.lowercase().contains(q) ||
                (e.detail?.lowercase()?.contains(q) == true) ||
                (e.time?.lowercase()?.contains(q) == true)
        }
    }

    private fun buildSentence(section: Section, list: List<Entry>): Sentence {
        val n = list.size
        val sample = list.take(2).joinToString(" and ") { item ->
            if (!item.time.isNullOrBlank()) "${item.title} (${item.time})" else item.title
        }
        val rest = if (n > 2) ", plus ${n - 2} more" else ""
        val text = when (section) {
            Section.TODAY -> if (n == 1) "Today: $sample." else "Today ($n): $sample$rest."
            Section.COMING -> if (n == 1) "Coming up: $sample." else "Coming up ($n): $sample$rest."
            Section.WAITING -> if (n == 1) "Waiting on $sample." else "Waiting on $n: $sample$rest."
            Section.UNDECIDED -> if (n == 1) "Not yet decided: $sample." else "$n not yet decided: $sample$rest."
            Section.STUCK -> if (n == 1) "Stuck: $sample." else "$n stuck: $sample$rest."
            Section.SAVED -> if (n == 1) "Saved: $sample." else "$n saved: $sample$rest."
            Section.FINISHED -> if (n == 1) "Finished: $sample." else "$n finished: $sample$rest."
        }
        return Sentence(
            section = section,
            text = text,
            ids = list.take(2).map { it.id },
        )
    }
}
