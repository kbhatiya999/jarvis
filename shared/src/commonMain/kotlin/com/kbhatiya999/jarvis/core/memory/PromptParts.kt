package com.kbhatiya999.jarvis.core.memory

/** One named slice of a prompt and its size in characters. The slices of a message add up to the whole message. */
data class PromptPart(val label: String, val chars: Int)

/**
 * Cuts the system prompt of a run into the named sections it is assembled from ([SkillText.build]), so a size can be put next to each: the graph's
 * rules, the queries, the charter, what the app already knows, and so on. A section starts at a line that begins with its heading, and runs to the next one;
 * the slices add up to the whole text, so nothing is left out of the count.
 */
object PromptParts {
    /** The headings in [SkillText], with what each section is called on the screen. */
    private val HEADINGS = listOf(
        "TOOLS:" to "Tools paragraph",
        "THE USER AND THE CLOCK" to "How to use the profile and the clock",
        "THE GRAPH." to "The graph: labels, edges, fields",
        "FILING " to "Filing and write shapes",
        "THE CHARTER" to "The charter",
        "WHAT PEOPLE ASK YOU" to "What people ask you",
        "ON THE PHONE" to "Quick and deep side rules",
        "IN THE GEMINI APP" to "Quick and deep side rules",
        "THE QUERIES" to "The queries (Cypher)",
        "PRIVACY ON THIS MODEL" to "Privacy on a third-party model",
        "YOU WOKE ON YOUR OWN" to "Wake rules",
        "THE SITUATION:" to "The situation of this wake",
        "SPOKEN:" to "Spoken answer rule",
        "THE USER (from the graph):" to "The user: profile and time",
        "PLANNED (a filtered window" to "The plan: a filtered window, not the truth",
        "CANDIDATES (only to find an id" to "Candidates to find an id",
        "YOUR WORDS:" to "Id of the saved words",
        "ALREADY SAVED" to "What the quick model saved",
    )

    /** What comes before the first heading: who Jarvis is. */
    const val OPENING = "Who Jarvis is"

    fun sections(system: String): List<PromptPart> {
        val starts = ArrayList<Pair<Int, String>>()
        for ((heading, label) in HEADINGS) {
            var from = 0
            while (true) {
                val i = system.indexOf(heading, from)
                if (i < 0) break
                if (i == 0 || system[i - 1] == '\n') { starts += i to label; break }
                from = i + 1
            }
        }
        starts.sortBy { it.first }
        val out = ArrayList<PromptPart>()
        val first = starts.firstOrNull()?.first ?: system.length
        if (first > 0) out += PromptPart(OPENING, first)
        for ((n, s) in starts.withIndex()) {
            val end = starts.getOrNull(n + 1)?.first ?: system.length
            out += PromptPart(s.second, end - s.first)
        }
        // Two headings of one kind side by side (the quick and the deep rules) are one line.
        return out.fold(ArrayList<PromptPart>()) { acc, p ->
            val last = acc.lastOrNull()
            if (last != null && last.label == p.label) acc[acc.size - 1] = last.copy(chars = last.chars + p.chars) else acc += p
            acc
        }
    }
}
