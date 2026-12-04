package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry

/**
 * 16/5.3: a correction pass that only swaps in known names. The mind, in the calls it already makes (16/4.3), may say that some words in a
 * User line are a misheard name from memory (`"names": [{"heard": "...", "name": "..."}]`). The code keeps a fix only when the name is one of
 * the talk's [Known] names, the heard words are in what the owner said (whole words), are not a known name themselves, and sound close to the
 * name ([close]). The Capture's transcript then reads `Name [heard: original words]` ([apply]): the original stays beside it, the model's
 * guess never replaces what was heard silently, and nothing else in the transcript is ever changed.
 */
object NameFixes {
    /** A name the talk knows: from memory or the owner's contacts; [private] ones are not shown to a third-party model. */
    data class Known(val name: String, val private: Boolean)

    /** Words in the owner's lines that were heard as [heard] and stand for the known name [name]. */
    data class Fix(val heard: String, val name: String)

    const val MAX_PER_TALK = 20
    const val MAX_HEARD_WORDS = 5

    /** Heard words shorter than this ("the", "and") are too common to swap for a name. */
    const val MIN_HEARD_LETTERS = 4

    /** The names for the mind: the owner's own name and contacts first (private: personal), then memory's names as for the voice (16/5.1). */
    fun known(catalogue: List<CatalogueEntry>, people: List<String>, max: Int = Vocabulary.MAX_TERMS): List<Known> {
        val privateNames = catalogue.filter { it.visibility != "normal" }.mapNotNull { Vocabulary.term(it.title) }.map(Proposals::normalize).toSet()
        val peopleNames = people.mapNotNull(Vocabulary::term).map(Proposals::normalize).toSet()
        return Vocabulary.of(catalogue, people, max).map { n -> Proposals.normalize(n).let { Known(n, it in peopleNames || it in privateNames) } }
    }

    /** The names a model may be shown. */
    fun shown(names: List<Known>, privateAllowed: Boolean): List<String> = names.filter { privateAllowed || !it.private }.map { it.name }

    /** How many single-letter edits turn [a] into [b]. */
    internal fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }

    /** Whether [heard] could be [name] misheard: letters alone (spaces dropped), at most half the longer one's letters differ. */
    fun close(heard: String, name: String): Boolean {
        val h = Proposals.normalize(heard).replace(" ", "")
        val n = Proposals.normalize(name).replace(" ", "")
        if (h.isEmpty() || n.isEmpty() || h == n) return false
        return distance(h, n) * 2 <= maxOf(h.length, n.length)
    }

    /**
     * The fix the mind proposed, checked; null when any check fails. [names] are the names the mind was shown, so it can only swap in one of
     * those, spelled as memory spells it.
     */
    fun accept(heard: String, name: String, talk: Talk, names: List<String>): Fix? {
        val h = Proposals.normalize(heard)
        val canonical = names.firstOrNull { Proposals.normalize(it) == Proposals.normalize(name) } ?: return null
        if (h.replace(" ", "").length < MIN_HEARD_LETTERS || h.split(' ').size > MAX_HEARD_WORDS) return null
        if (names.any { Proposals.normalize(it) == h }) return null // a known name is never swapped for another
        if (!Proposals.said(heard, talk)) return null
        if (!close(heard, canonical)) return null
        return Fix(heard.trim(), canonical)
    }

    /** [found] added to [fixes]: one fix per heard words (the first kept), at most [MAX_PER_TALK]. */
    fun merge(fixes: List<Fix>, found: List<Fix>): List<Fix> {
        val out = fixes.toMutableList()
        for (f in found) if (out.size < MAX_PER_TALK && out.none { Proposals.normalize(it.heard) == Proposals.normalize(f.heard) }) out += f
        return out
    }

    /** The words of [line] as (start, end, lower case) spans: runs of letters and digits. */
    private fun words(line: String): List<Triple<Int, Int, String>> {
        val out = mutableListOf<Triple<Int, Int, String>>()
        var i = 0
        while (i < line.length) {
            if (line[i].isLetterOrDigit()) {
                val s = i
                while (i < line.length && line[i].isLetterOrDigit()) i++
                out += Triple(s, i, line.substring(s, i).lowercase())
            } else i++
        }
        return out
    }

    /** [line] with every whole-word occurrence of a fix's heard words written as `Name [heard: original]`; longer heard words first, no overlaps. */
    fun apply(line: String, fixes: List<Fix>): String {
        if (fixes.isEmpty()) return line
        val tokens = words(line)
        val taken = BooleanArray(tokens.size)
        val swaps = mutableListOf<Triple<Int, Int, String>>()
        for (f in fixes.sortedByDescending { Proposals.normalize(it.heard).length }) {
            val want = Proposals.normalize(f.heard).split(' ')
            var i = 0
            while (i + want.size <= tokens.size) {
                if ((0 until want.size).all { k -> !taken[i + k] && tokens[i + k].third == want[k] }) {
                    for (k in want.indices) taken[i + k] = true
                    val start = tokens[i].first
                    val end = tokens[i + want.size - 1].second
                    swaps += Triple(start, end, "${f.name} [heard: ${line.substring(start, end)}]")
                    i += want.size
                } else i++
            }
        }
        val sb = StringBuilder()
        var at = 0
        for ((s, e, text) in swaps.sortedBy { it.first }) { sb.append(line, at, s).append(text); at = e }
        return sb.append(line, at, line.length).toString()
    }
}
