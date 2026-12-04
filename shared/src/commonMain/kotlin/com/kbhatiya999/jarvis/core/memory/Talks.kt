package com.kbhatiya999.jarvis.core.memory

/**
 * 14/8 A talk: the lines of one stretch of conversation with Jarvis (typed or spoken), kept in long-term memory as a `Talk` record so that a later request, on the phone or in the Gemini app, can be understood
 * in its context. Pure: how lines are grouped into talks and how a talk is summarised, so it is tested. The phone writes the record itself, with no model request, through the write queue (`shape.talk`).
 */
object Talks {
    data class Line(val fromUser: Boolean, val text: String, val at: Long)

    /** A silence longer than this starts another talk. */
    const val GAP_MS = 30 * 60_000L

    /** A talk is written once nothing was said for this long (a hand-off or the end of a voice conversation writes it at once). */
    const val IDLE_MS = 5 * 60_000L

    /** Lines kept per talk (the first half and the last half when there are more) and characters per line. */
    const val MAX_LINES = 40
    const val LINE_CHARS = 600

    /** [lines] (oldest first) grouped into talks. */
    fun group(lines: List<Line>, gapMs: Long = GAP_MS): List<List<Line>> {
        val out = ArrayList<MutableList<Line>>()
        for (l in lines.sortedBy { it.at }) {
            val current = out.lastOrNull()
            if (current == null || l.at - current.last().at > gapMs) out += mutableListOf(l) else current += l
        }
        return out
    }

    /** `voice` when the person ended a voice conversation ([hint]), `wake` when Jarvis spoke first (it started the talk), else `chat`. */
    fun source(group: List<Line>, hint: String? = null): String = hint ?: if (group.firstOrNull()?.fromUser == false) "wake" else "chat"

    /** One line about the talk: what the person said first (or what Jarvis opened with), and how many more lines there were. */
    fun summary(group: List<Line>): String {
        val first = group.firstOrNull { it.fromUser } ?: group.firstOrNull() ?: return ""
        val more = group.size - 1
        return first.text.replace(Regex("\\s+"), " ").trim().take(100) + if (more > 0) " (+$more line${if (more == 1) "" else "s"})" else ""
    }

    /** The lines as stored: "You: ..." and "Jarvis: ...", each cut at [LINE_CHARS]; a long talk keeps its first and last halves. */
    fun linesOf(group: List<Line>): List<String> {
        val all = group.map { (if (it.fromUser) "You: " else "Jarvis: ") + it.text.replace(Regex("\\s+"), " ").trim().take(LINE_CHARS) }
        return if (all.size <= MAX_LINES) all else all.take(MAX_LINES / 2) + all.takeLast(MAX_LINES / 2)
    }
}
