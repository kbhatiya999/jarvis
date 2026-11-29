package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock

/** The times a "Later" tap on Today offers, made from the clock (no model, no typing): in an hour, this evening at 6 pm, tomorrow at 9 am. Never in the past, never two near each other. */
object LaterChoices {
    data class Choice(val label: String, val atMs: Long)

    private const val HOUR = 3_600_000L

    fun choices(clock: AgentClock): List<Choice> {
        val now = clock.now()
        val out = ArrayList<Choice>()
        out += Choice("In 1 hour", now + HOUR)
        val today = clock.localDate(now)
        // Only when it is clearly later than the first choice: an evening that is under an hour and a half away is not a different time.
        clock.parseLocal("${today}T18:00")?.takeIf { it - now >= HOUR + HOUR / 2 }?.let { out += Choice("This evening", it) }
        val tomorrow = clock.localDate(now + 24 * HOUR).let { if (it == today) clock.localDate(now + 48 * HOUR) else it }
        clock.parseLocal("${tomorrow}T09:00")?.takeIf { it - now >= HOUR + HOUR / 2 }?.let { out += Choice("Tomorrow morning", it) }
        return out
    }
}
