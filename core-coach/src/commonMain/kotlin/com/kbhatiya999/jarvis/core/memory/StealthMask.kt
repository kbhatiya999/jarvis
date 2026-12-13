package com.kbhatiya999.jarvis.core.memory

/** 76/8.1 What Stealth Mode shows in place of the person's words. Display only: nothing here changes stored data, a prompt or a graph write. */
object StealthMask {
    const val TITLE = "Task"
    const val NOTE_TITLE = "Jarvis"
    const val NOTE_TEXT = "You have an update."

    /** [text] as a title on screen: "Task" while [on]. */
    fun title(text: String, on: Boolean): String = if (on && text.isNotBlank()) TITLE else text

    /** [text] with every known title in [titles] replaced by "Task": whole words only, any case, the longest title first. */
    fun scrub(text: String, titles: Collection<String>): String {
        var out = text
        for (t in titles.map { it.trim() }.filter { it.length > 1 && !it.equals(TITLE, true) }.distinct().sortedByDescending { it.length }) {
            var at = out.indexOf(t, 0, ignoreCase = true)
            while (at >= 0) {
                val end = at + t.length
                val whole = (at == 0 || !out[at - 1].isLetterOrDigit()) && (end >= out.length || !out[end].isLetterOrDigit())
                if (whole) out = out.substring(0, at) + TITLE + out.substring(end)
                at = out.indexOf(t, if (whole) at + TITLE.length else at + 1, ignoreCase = true)
            }
        }
        return out
    }
}
