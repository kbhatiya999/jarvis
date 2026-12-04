package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Proposals.Action
import com.kbhatiya999.jarvis.core.memory.Proposals.Proposal

/**
 * 16/4.6: the read-back, as the owner chose it (2026-11-30): spoken, the counts plus what is new, what changed and what is unsure; on screen,
 * the full list; a yes asked for only on a change that would remove something or is unsure. The voice is given facts ([spoken]) and says
 * them in its own words. A correction ("no, Thursday") goes to the mind (`consult_mind`, kind note), which redrafts the list; the next
 * read-back in the same talk then says only what changed since the last one ([since]).
 */
object ReadBack {
    /** At most this many items are spoken; the rest are counted and are on the screen. */
    const val MAX_SPOKEN = 8

    /** What one item is called: the item's title (the target without its id) or what changes, with the time if one was said. */
    fun label(p: Proposal): String {
        val name = p.target?.substringAfter(": ", p.target)?.trim()?.takeIf { it.isNotEmpty() } ?: p.what
        val base = if (p.target != null && p.action != Action.DROP && p.action != Action.COMPLETE) "$name: ${p.what}" else name
        return base + (p.whenText?.let { " ($it)" } ?: "")
    }

    /** Whether the owner must say yes to [p]: it would remove something, or it is not sure (16/4.3–4.5). */
    fun needsYes(p: Proposal) = p.action == Action.DROP && p.confirmed == null || !p.sure

    private fun word(a: Action) = when (a) {
        Action.ADD -> "new"
        Action.RESCHEDULE -> "moved"
        Action.COMPLETE -> "done"
        Action.DROP -> "dropped"
        Action.EDIT -> "changed"
        Action.NOTE -> "noted"
    }

    /** "5 changes: 2 new, 1 moved, 1 done, 1 noted; 2 need a yes." */
    fun counts(list: List<Proposal>): String {
        if (list.isEmpty()) return "No changes from this talk."
        val by = Action.entries.mapNotNull { a -> list.count { it.action == a }.takeIf { it > 0 }?.let { "$it ${word(a)}" } }
        val yes = list.count(::needsYes)
        return "${list.size} change${if (list.size == 1) "" else "s"}: ${by.joinToString(", ")}" + if (yes > 0) "; $yes need${if (yes == 1) "s" else ""} a yes." else "."
    }

    /** What the voice is given at the first read-back of a talk. [list] is already marked ([Questions.mark]). */
    fun spoken(list: List<Proposal>): String = buildString {
        append("Read back, as facts to say in your own words, briefly: ").append(counts(list))
        if (list.isEmpty()) { append(" Say nothing was noted to change, then carry on or end as they wish."); return@buildString }
        val yes = list.filter(::needsYes)
        val new = list.filter { it.action == Action.ADD && it !in yes }
        val changed = list.filter { it.action in setOf(Action.RESCHEDULE, Action.EDIT) && it !in yes }
        var room = MAX_SPOKEN
        fun part(title: String, items: List<Proposal>, line: (Proposal) -> String) {
            if (items.isEmpty() || room <= 0) return
            val said = items.take(room)
            room -= said.size
            append(' ').append(title).append(": ").append(said.joinToString("; ", transform = line)).append('.')
        }
        part("New", new, ::label)
        part("Changed", changed, ::label)
        part("Need a yes", yes) { p -> "${word(p.action)} ${label(p)} (${p.why ?: if (p.action == Action.DROP) "would remove it" else "unsure"})" }
        val left = new.size + changed.size + yes.size - (MAX_SPOKEN - room)
        if (left > 0) append(" And $left more.")
        append(" The full list is on the screen.")
        if (yes.isNotEmpty()) append(" Ask for a yes on the ones that need it, nothing else.")
        append(" If they correct something, call consult_mind with their words (kind note), then read_back again. Nothing is saved now: Gemini files it after the talk.")
    }

    /** What a later read-back in the same talk says: only what is new, changed or gone since [before]. */
    fun since(before: List<Proposal>, now: List<Proposal>): String = buildString {
        val key = { p: Proposal -> p.action.name + ":" + Proposals.normalize(p.what) }
        val old = before.associateBy(key)
        val cur = now.associateBy(key)
        val added = now.filter { key(it) !in old }
        val changed = now.filter { p -> old[key(p)]?.let { it.target != p.target || it.whenText != p.whenText || it.sure != p.sure } == true }
        val gone = before.filter { key(it) !in cur }
        append("Read back again, as facts to say in your own words, briefly: ")
        if (added.isEmpty() && changed.isEmpty() && gone.isEmpty()) { append("nothing changed since the last read-back. ").append(counts(now)); return@buildString }
        if (added.isNotEmpty()) append("Now also: ").append(added.joinToString("; ") { "${word(it.action)} ${label(it)}" }).append(". ")
        if (changed.isNotEmpty()) append("Now: ").append(changed.joinToString("; ") { "${word(it.action)} ${label(it)}" + if (needsYes(it)) " (needs a yes)" else "" }).append(". ")
        if (gone.isNotEmpty()) append("Taken off: ").append(gone.joinToString("; ", transform = ::label)).append(". ")
        append(counts(now)).append(" The list on the screen is updated.")
    }

    /** The full list for the screen, one line per change: ✓ sure, ? needs a yes (with why). */
    fun screen(list: List<Proposal>): String = buildString {
        append("From this talk (Gemini files it after the talk): ").append(counts(list))
        for (p in list) {
            append('\n').append(if (needsYes(p)) "? " else "✓ ").append(word(p.action).replaceFirstChar { it.uppercase() }).append(": ").append(label(p))
            if (needsYes(p)) append(" — needs a yes").append(p.why?.let { " ($it)" } ?: "")
        }
    }
}
