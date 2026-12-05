package com.kbhatiya999.jarvis.core.memory

/**
 * 14/7 Briefs on the phone: named looks at how things stand that the model chooses by meaning (the edit lane's `brief` tool: "brief me", "what is on today", "check in on me"), never typed commands or keyword
 * matching. Each kind runs the same sequence of reads the Gemini skill runs (the same query parts, the same rules), on the best model the person allows, with a larger call budget, and each kind has its **own
 * cooldown**: a run too soon after the last one of its kind shows that result with its age instead of spending tokens again. Pure: the kinds, the words of the request, the cooldown rule and the cached reply.
 * Making a brief cheap enough to run more often (and shortening the cooldowns) is a future draft, 14/7.4F.
 */
object Briefs {
    /** [writesBasics]: the full lap also writes the Basics record (`by: phone-skill`); the other two look at one part of the picture. */
    enum class Kind(val id: String, val title: String, val defaultCooldownMin: Int, val writesBasics: Boolean) {
        TODAY("today", "today brief", 60, false),
        CHECKIN("checkin", "check-in", 180, false),
        BRIEF("brief", "full brief", 360, true);

        companion object { fun of(s: String?): Kind? = entries.firstOrNull { it.id.equals(s?.trim(), ignoreCase = true) } }
    }

    /** The run budget: the whole sequence of one brief, more than a deep run's. */
    const val CALLS = 16

    /** How many runs are kept for tuning. */
    const val MAX_RUNS = 30

    /** What the model is asked to do, by kind. The skill's parts hold the queries and the rules; this names the order. */
    fun request(kind: Kind): String = when (kind) {
        Kind.TODAY ->
            "(Run the today brief. Read from the graph, never from the planned list: run SLIPPING and plan a step for each hard deadline in its lead time that has none, then TODAY 1, 2 and 3. Say " +
                "appointments first, essentials, hard deadlines in their lead time, then the top few, and help with whatever is still winnable today. Keep it short.)"
        Kind.CHECKIN ->
            "(Run the check-in. Read from the graph, never from the planned list: run SLIPPING and CHECKIN, raise at most three, ask for outcomes and record only what they confirm, and update next_nudge_at or log a nudge Event. Keep it short.)"
        Kind.BRIEF ->
            "(Run the full brief, in this order, reading from the graph and never from the planned list: SLIPPING (plan a step for each), MISSED, CHECKIN, then TODAY 1, 2 and 3, and read everything overdue and every " +
                "hard deadline in its lead time whether or not a step is planned. Say what slipped, what is on today and the top things, with appointments first. Then write the basics (refresh the basics) " +
                "with the same facts, naming only normal items. Keep the answer short.)"
    }

    /** True when a run is allowed: none yet, or the cooldown has passed since the last one of this kind. A cooldown of 0 never blocks. */
    fun canRun(lastRunAt: Long, now: Long, cooldownMs: Long): Boolean = lastRunAt <= 0L || cooldownMs <= 0L || now - lastRunAt >= cooldownMs

    /** "40 minutes", "2 hours", "3 days": how long ago, for a person. */
    fun age(ms: Long): String {
        val minutes = (ms / 60_000L).coerceAtLeast(0)
        return when {
            minutes < 1 -> "less than a minute"
            minutes < 60 -> "$minutes minute${if (minutes == 1L) "" else "s"}"
            minutes < 48 * 60 -> (minutes / 60).let { "$it hour${if (it == 1L) "" else "s"}" }
            else -> (minutes / (24 * 60)).let { "$it days" }
        }
    }

    /** The reply when a run is too soon: the last result with its age, when it may run again, what the person changed since, and how to run it anyway or ask Gemini. */
    fun cachedReply(kind: Kind, text: String, lastAt: Long, now: Long, cooldownMs: Long, changes: List<String>, describe: (Long) -> String): String = buildString {
        append("Here is the ${kind.title} from ${age(now - lastAt)} ago (I run it at most every ${age(cooldownMs)}; it can run again ${describe(lastAt + cooldownMs)}).\n")
        append(text.trim())
        if (changes.isNotEmpty()) append("\n\nSince then: ").append(changes.take(3).joinToString("; ").take(300)).append('.')
        append("\n\nSay \"run it again now\" to run it again, or ask the Gemini app.")
    }

    /** One run, kept for tuning (14/7.5): what ran, on what, how heavy it was and how long it took. */
    data class Run(val kind: String, val at: Long, val model: String, val calls: Int, val seconds: Int, val wrote: Boolean, val cooldownMin: Int, val chars: Int) {
        fun line(describe: (Long) -> String) = "${describe(at)} · $kind · $model · $calls calls · ${seconds}s · ${if (wrote) "wrote" else "read only"} · cooldown $cooldownMin min"
    }

    /** The last result of a kind: when it was run and what it said. */
    data class Last(val at: Long, val text: String)
}
