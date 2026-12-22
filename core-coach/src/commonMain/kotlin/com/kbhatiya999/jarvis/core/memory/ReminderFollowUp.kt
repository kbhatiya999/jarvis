package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.HardRules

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
    const val MAX_REPEATS = HardRules.MAX_REPEAT_TIMES

    private val FILLER = setOf(
        "remind", "reminder", "reminders", "me", "my", "i", "in", "at", "to", "about", "of", "on", "for", "by", "after", "before", "a", "an", "the", "that", "it", "this", "again", "please",
        "minute", "minutes", "min", "mins", "hour", "hours", "hr", "hrs", "second", "seconds", "sec", "later", "soon", "now", "tomorrow", "today", "tonight", "morning", "afternoon", "evening", "night",
        "am", "pm", "something", "thing", "one", "next", "few", "couple", "half", "quarter",
    )
    private val CLOCKISH = Regex("""\d+([:.]\d+)?(am|pm)?""")

    /** True when [text] says when but not what ("remind me in 5 minutes", "reminder at 6"): the reminder has no subject. */
    fun subjectless(text: String): Boolean =
        text.lowercase().split(Regex("""[^a-z0-9:.]+""")).filter { it.isNotBlank() }.none { it !in FILLER && !CLOCKISH.matches(it) }

    private val READY_BY_REGEX = Regex("""\b(?:be\s+)?ready\s+by\b""")

    /** 70/2 True when [text] specifies a "ready by <time>" hard cutoff. */
    fun isReadyByText(text: String): Boolean = READY_BY_REGEX.containsMatchIn(text.trim().lowercase())

    /**
     * 70/1 Urgency-scaled `(repeatEveryMin, repeatLeft)` cadence from `T_remaining = cutoffMs - nowMs`:
     * - `> 4h`: `120 min`, `1`
     * - `2h..4h`: `60 min`, `1`
     * - `45m..2h`: `25 min`, `2`
     * - `15m..45m`: `10 min`, `2`
     * - `0m..15m`: `5 min`, `1`
     */
    fun cadenceFor(cutoffMs: Long, nowMs: Long): Pair<Int, Int> {
        val remMs = (cutoffMs - nowMs).coerceAtLeast(0L)
        return when {
            remMs > 4 * 3_600_000L -> 120 to 1
            remMs > 2 * 3_600_000L -> 60 to 1
            remMs > 45 * 60_000L -> 25 to 2
            remMs > 15 * 60_000L -> 10 to 2
            else -> 5 to 1
        }
    }

    /** Formats the confirmation suffix stating the computed cadence and cutoff. */
    fun confirmationSuffix(everyMin: Int, repeatsLeft: Int, cutoffLabel: String? = null, isHard: Boolean = false): String {
        if (repeatsLeft <= 0) return ""
        val timesWord = "$repeatsLeft more time${if (repeatsLeft == 1) "" else "s"}"
        return if (isHard && !cutoffLabel.isNullOrBlank()) {
            " I'll check back in $everyMin minutes before your $cutoffLabel cutoff (up to $timesWord)."
        } else {
            " If you do not answer I will come back every $everyMin minutes, up to $timesWord."
        }
    }

    /** What the person said to a reminder that was raised. */
    enum class Reply { DONE, WORKING, UNANSWERED }

    /**
     * What follows. [planNext] with [atMs] is one more step to plan (then [repeatLeft] is what the item keeps); [sayRest] means the last raise was spent: the person is told it stays on Today.
     * [workingGapMs] is the wait after "working on it", [repeatEveryMs] and [repeatLeft] the item's own repeat (0 = it does not repeat), [shift] moves a time out of quiet hours.
     * When [cutoffMs] is set, retries clamp strictly at or before [cutoffMs] and `repeatLeft` drops to `0` if the next retry would exceed [cutoffMs] (or stop completely once past [cutoffMs]).
     */
    data class Next(val planNext: Boolean, val atMs: Long?, val repeatLeft: Int, val sayRest: Boolean)

    fun afterAnswer(
        reply: Reply,
        now: Long,
        workingGapMs: Long,
        repeatEveryMs: Long,
        repeatLeft: Int,
        shift: (Long) -> Long = { it },
        cutoffMs: Long? = null,
    ): Next = when (reply) {
        Reply.DONE -> Next(false, null, 0, false)
        // "working on it" starts the wait again and does not use up a repeat unless clamped at cutoff
        Reply.WORKING -> {
            val raw = shift(now + workingGapMs.coerceAtLeast(60_000L))
            when {
                cutoffMs != null && now >= cutoffMs -> Next(false, null, 0, true)
                cutoffMs != null && raw > cutoffMs ->
                    if (cutoffMs - now >= 60_000L) Next(true, cutoffMs, 0, false) else Next(false, null, 0, true)
                else -> Next(true, raw, repeatLeft, false)
            }
        }
        Reply.UNANSWERED -> when {
            cutoffMs != null && now >= cutoffMs -> Next(false, null, 0, true)
            repeatEveryMs > 0 && repeatLeft > 0 -> {
                val candidate = shift(now + repeatEveryMs)
                if (cutoffMs != null && candidate > cutoffMs) {
                    if (cutoffMs - now >= 60_000L) Next(true, cutoffMs, 0, false) else Next(false, null, 0, true)
                } else {
                    Next(true, candidate, repeatLeft - 1, false)
                }
            }
            repeatEveryMs > 0 -> Next(false, null, 0, true)
            else -> Next(false, null, 0, false)
        }
    }

    /** The reminder's repeat as the model gave it: minutes between raises and how many extra raises, kept in range, with urgency cadence (or defaults) when omitted. */
    fun repeatOf(everyMinutes: String?, times: String?, cutoffMs: Long? = null, nowMs: Long = 0L): Pair<Int, Int> {
        val (autoEvery, autoLeft) = if (cutoffMs != null) cadenceFor(cutoffMs, nowMs) else (DEFAULT_REPEAT_GAP_MIN to DEFAULT_REPEATS)
        val every = everyMinutes?.trim()?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.toInt()?.coerceIn(5, 24 * 60) ?: autoEvery
        val left = times?.trim()?.takeIf { it.isNotEmpty() }?.toDoubleOrNull()?.toInt()?.coerceIn(0, MAX_REPEATS) ?: autoLeft
        return every to left
    }
}
