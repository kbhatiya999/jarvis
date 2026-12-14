package com.kbhatiya999.jarvis.core.memory

/** 86/2.4 What no longer fits today, from the clock alone: nothing is moved into a time slot. */
object DayClash {
    /** A fixed block of today; [leave] is when the person has to move. Minutes of the day. */
    data class Fixed(val title: String, val start: Int, val end: Int?, val leave: Int)

    /** A thing due today at a time of its own. */
    data class Due(val title: String, val at: Int)

    private const val DEFAULT_LENGTH = 30
    private const val NO_NEW_START = 15

    /** The one warning worth saying now, or null. */
    fun warning(now: Int, fixed: List<Fixed>, due: List<Due>): String? {
        val ahead = fixed.filter { (it.end ?: (it.start + DEFAULT_LENGTH)) > now }.sortedBy { it.start }
        ahead.zipWithNext().firstOrNull { (a, b) -> b.leave < (a.end ?: (a.start + DEFAULT_LENGTH)) }
            ?.let { (a, b) -> return "${a.title} no longer fits before ${b.title}." }
        due.filter { it.at >= now }.forEach { d ->
            ahead.firstOrNull { d.at > it.leave && d.at <= (it.end ?: (it.start + DEFAULT_LENGTH)) }
                ?.let { return "${d.title} is due during ${it.title}: do it before you leave." }
        }
        val next = ahead.firstOrNull { it.leave >= now } ?: return null
        val left = next.leave - now
        return when {
            left <= NO_NEW_START -> "Leave in $left minutes: start nothing new."
            left <= 45 -> "Only $left minutes before you move. Pick something that fits."
            else -> null
        }
    }
}
