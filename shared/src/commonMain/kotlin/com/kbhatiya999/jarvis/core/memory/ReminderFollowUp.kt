package com.kbhatiya999.jarvis.core.memory

/**
 * 14/5 What happens after a reminder is raised, as pure rules. A reminder always says what it is for ([subjectless] refuses "remind me in 5 minutes" with no subject); when the person answers "I'm
 * working on it" the raised step is marked done and one more is planned a while later ([afterAnswer] WORKING); a reminder may repeat (an item's `repeat_every_min` and `repeat_left`): each raise nobody
 * answers plans the next until none is left, and a last line says it stays on Today. "Done" stops it. Quiet hours move the next raise to the first waking moment ([shift]).
 */
object ReminderFollowUp {
    /** "I'm working on it" comes back this long after (the setting `workingGapMinutes` overrides it). */
    const val WORKING_GAP_MIN = 45

    /** A reminder with no wish of its own is raised once more after this long when nobody answered, then rests. */
    const val DEFAULT_REPEAT_GAP_MIN = 30
    const val DEFAULT_REPEATS = 1

    /** The most extra raises one reminder may ask for ("keep reminding me until it is done"). */
    const val MAX_REPEATS = 8

    private val FILLER = setOf(
        "remind", "reminder", "reminders", "me", "my", "i", "in", "at", "to", "about", "of", "on", "for", "by", "after", "before", "a", "an", "the", "that", "it", "this", "again", "please",
        "minute", "minutes", "min", "mins", "hour", "hours", "hr", "hrs", "second", "seconds", "sec", "later", "soon", "now", "tomorrow", "today", "tonight", "morning", "afternoon", "evening", "night",
        "am", "pm", "something", "thing", "one", "next", "few", "couple", "half", "quarter",
    )
    private val CLOCKISH = Regex("""\d+([:.]\d+)?(am|pm)?""")

    /** True when [text] says when but not what ("remind me in 5 minutes", "reminder at 6"): the reminder has no subject. */
    fun subjectless(text: String): Boolean =
        text.lowercase().split(Regex("""[^a-z0-9:.]+""")).filter { it.isNotBlank() }.none { it !in FILLER && !CLOCKISH.matches(it) }

    /** What the person said to a reminder that was raised. */
    enum class Reply { DONE, WORKING, UNANSWERED }

    /**
     * What follows. [planNext] with [atMs] is one more step to plan (then [repeatLeft] is what the item keeps); [sayRest] means the last raise was spent: the person is told it stays on Today.
     * [workingGapMs] is the wait after "working on it", [repeatEveryMs] and [repeatLeft] the item's own repeat (0 = it does not repeat), [shift] moves a time out of quiet hours.
     */
    data class Next(val planNext: Boolean, val atMs: Long?, val repeatLeft: Int, val sayRest: Boolean)

    fun afterAnswer(reply: Reply, now: Long, workingGapMs: Long, repeatEveryMs: Long, repeatLeft: Int, shift: (Long) -> Long = { it }): Next = when (reply) {
        Reply.DONE -> Next(false, null, 0, false)
        // "working on it" starts the wait again and does not use up a repeat
        Reply.WORKING -> Next(true, shift(now + workingGapMs.coerceAtLeast(60_000L)), repeatLeft, false)
        Reply.UNANSWERED -> when {
            repeatEveryMs > 0 && repeatLeft > 0 -> Next(true, shift(now + repeatEveryMs), repeatLeft - 1, false)
            repeatEveryMs > 0 -> Next(false, null, 0, true)
            else -> Next(false, null, 0, false)
        }
    }

    /** The reminder's repeat as the model gave it: minutes between raises and how many extra raises, kept in range, with the defaults when it gave none. */
    fun repeatOf(everyMinutes: String?, times: String?): Pair<Int, Int> {
        val every = everyMinutes?.trim()?.toDoubleOrNull()?.toInt()?.coerceIn(5, 24 * 60) ?: DEFAULT_REPEAT_GAP_MIN
        val left = times?.trim()?.toDoubleOrNull()?.toInt()?.coerceIn(0, MAX_REPEATS) ?: DEFAULT_REPEATS
        return every to left
    }
}
