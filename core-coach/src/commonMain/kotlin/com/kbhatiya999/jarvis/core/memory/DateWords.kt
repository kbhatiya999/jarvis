package com.kbhatiya999.jarvis.core.memory

/**
 * 86/1.2 A date said in words, read on the phone: "tomorrow", "friday 3pm", "in 2 weeks", "18 dec", "kal", or `2026-12-18T15:00`.
 * The screen always shows what was understood and the person confirms it.
 */
object DateWords {
    /** [day] is null when only a time was said; [minute] (of the day) is null when only a day was. */
    data class Said(val day: RoutineSchedule.Day?, val minute: Int?)

    private val DAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val NUMBERS = listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
    private val WEEKDAY = Regex("""\b(mon|tue|tues|wed|wednes|thu|thur|thurs|fri|sat|satur|sun)(day)?\b""")
    private val PRECEDED_WEEKDAY = Regex("""\b(?:on|this|next|by|for)\s+(mon|tue|tues|wed|wednes|thu|thur|thurs|fri|sat|satur|sun)(day)?\b""")
    private val RELATIVE_TIME = Regex("""\b(?:in|after)\s+(\d{1,3}|a|an|one|two|three|four|five|six|seven|eight|nine|ten)\s*(min|mins|minute|minutes|hr|hrs|hour|hours)\b""", RegexOption.IGNORE_CASE)
    private val PART_OF_DAY = listOf("afternoon" to 15, "morning" to 9, "evening" to 18, "tonight" to 20, "noon" to 12)
        .map { (word, hour) -> Regex("""\b$word\b""") to hour }
    private val MONTH = "(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*"

    /** Parses relative time offsets like "in 2 hours", "in 30 minutes", or "in an hour" into milliseconds. */
    fun readRelativeOffsetMs(text: String): Long? {
        val m = RELATIVE_TIME.find(text) ?: return null
        val n = m.groupValues[1].toIntOrNull()
            ?: if (m.groupValues[1].lowercase() in setOf("a", "an")) 1
            else (NUMBERS.indexOf(m.groupValues[1].lowercase()) + 1).coerceAtLeast(1)
        val unit = m.groupValues[2].lowercase()
        val perUnitMs = if (unit.startsWith("h")) 3_600_000L else 60_000L
        return n.toLong() * perUnitMs
    }

    fun read(text: String, today: RoutineSchedule.Day): Said? {
        var t = " " + text.lowercase().replace(Regex("""[,!?]"""), " ").replace("a.m.", "am").replace("p.m.", "pm") + " "
        var minute: Int? = null
        fun take(r: Regex, use: (MatchResult) -> Boolean) {
            val m = r.find(t) ?: return
            if (use(m)) t = t.removeRange(m.range).let { it.substring(0, m.range.first) + " " + it.substring(m.range.first) }
        }
        fun at(h: Int, min: Int): Boolean = (h in 0..23 && min in 0..59).also { if (it) minute = h * 60 + min }

        var day: RoutineSchedule.Day? = null
        take(Regex("""\b(\d{4}-\d{2}-\d{2})""")) { day = RoutineSchedule.Day.parse(it.groupValues[1]); day != null }
        take(Regex("""(?:t|\b)(\d{1,2}):(\d{2}) ?(am|pm)?\b""")) { at(hour(it.groupValues[1].toInt(), it.groupValues[3]), it.groupValues[2].toInt()) }
        if (minute == null) take(Regex("""\b(\d{1,2}) ?(am|pm)\b""")) { at(hour(it.groupValues[1].toInt(), it.groupValues[2]), 0) }
        // "at 3" in ordinary talk is the afternoon
        if (minute == null) take(Regex("""\bat (\d{1,2})\b""")) { val h = it.groupValues[1].toInt(); at(if (h in 1..7) h + 12 else h, 0) }
        if (minute == null) PART_OF_DAY.firstOrNull { (r, _) -> r.containsMatchIn(t) }?.let { (_, h) -> minute = h * 60 }

        fun plus(days: Long) = RoutineSchedule.Day.ofEpochDay(today.epochDay + days)
        if (day == null) day = when {
            Regex("""\b(day after tomorrow|parso|parson)\b""").containsMatchIn(t) -> plus(2)
            Regex("""\b(tomorrow|tmrw|kal)\b""").containsMatchIn(t) -> plus(1)
            Regex("""\b(today|tonight|aaj)\b""").containsMatchIn(t) -> today
            else -> null
        }
        if (day == null) Regex("""\b(?:in |after )?(\d{1,3}|a|an|one|two|three|four|five|six|seven|eight|nine|ten) (day|week|month)s?\b""").find(t)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: (NUMBERS.indexOf(m.groupValues[1]) + 1).coerceAtLeast(1)
            day = when (m.groupValues[2]) { "day" -> plus(n.toLong()); "week" -> plus(7L * n); else -> months(today, n) }
        }
        if (day == null) Regex("""\b(\d{1,2})(?:st|nd|rd|th)? (?:of )?$MONTH""").find(t)?.let { day = dated(today, it.groupValues[1].toInt(), MONTHS.indexOf(it.groupValues[2]) + 1) }
        if (day == null) Regex("""\b$MONTH (\d{1,2})(?:st|nd|rd|th)?\b""").find(t)?.let { day = dated(today, it.groupValues[2].toInt(), MONTHS.indexOf(it.groupValues[1]) + 1) }
        if (day == null) {
            // Prefer the last explicit "on/this/next <weekday>", else the trailing weekday match (avoids "sun" in "sit in the sun on Friday").
            val m = PRECEDED_WEEKDAY.findAll(t).lastOrNull() ?: WEEKDAY.findAll(t).lastOrNull()
            if (m != null) {
                val dow = DAYS.indexOf(m.groupValues[1].take(3)) + 1
                var ahead = (dow - today.isoDow + 7) % 7
                if (ahead == 0) ahead = 7
                if (Regex("""\bnext week\b""").containsMatchIn(t)) ahead += if (ahead <= 7 - today.isoDow) 7 else 0
                day = plus(ahead.toLong())
            }
        }
        if (day == null && Regex("""\bnext week\b""").containsMatchIn(t)) day = plus(7)
        if (day == null && Regex("""\bnext month\b""").containsMatchIn(t)) day = months(today, 1)
        if (day == null) Regex("""\bthe (\d{1,2})(?:st|nd|rd|th)\b""").find(t)?.let { m ->
            val n = m.groupValues[1].toInt()
            val month = if (n >= today.day) today else months(today.copy(day = 1), 1)
            day = valid(month.year, month.month, n)
        }
        return if (day == null && minute == null) null else Said(day, minute)
    }

    /**
     * Strips leading/trailing date and time phrases from a reminder body (e.g.
     * "pay the electricity bill on Friday" -> "pay the electricity bill") so the
     * reminder title stays readable while keeping the original words intact.
     */
    fun stripReminderWords(body: String): String {
        val dateTail = Regex(
            """\s*\b(?:on|at|by|for|this|next|in|after)?\s*(?:""" +
                """day after tomorrow|parso|parson|tomorrow|tmrw|kal|today|tonight|aaj|""" +
                """(?:mon|tue|tues|wed|wednes|thu|thur|thurs|fri|sat|satur|sun)(?:day)?|""" +
                """next week|next month|""" +
                """(?:\d{1,3}|a|an|one|two|three|four|five|six|seven|eight|nine|ten)\s*(?:min|mins|minute|minutes|hr|hrs|hour|hours|day|week|month)s?|""" +
                """\d{4}-\d{2}-\d{2}|""" +
                """\d{1,2}(?:st|nd|rd|th)? (?:of )?(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*|""" +
                """(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]* \d{1,2}(?:st|nd|rd|th)?|""" +
                """the \d{1,2}(?:st|nd|rd|th)|""" +
                """\d{1,2}:\d{2}\s*(?:a\.?m\.?|p\.?m\.?)?|""" +
                """\d{1,2}\s*(?:a\.?m\.?|p\.?m\.?)|""" +
                """at \d{1,2}|noon|morning|afternoon|evening""" +
                """)\s*$""",
            RegexOption.IGNORE_CASE,
        )
        val dateHead = Regex(
            """^\s*(?:on|at|this|next|in)?\s*(?:""" +
                """day after tomorrow|tomorrow|tmrw|kal|today|tonight|aaj|""" +
                """(?:mon|tue|tues|wed|wednes|thu|thur|thurs|fri|sat|satur|sun)(?:day)?|""" +
                """\d{1,2}:\d{2}\s*(?:a\.?m\.?|p\.?m\.?)?|\d{1,2}\s*(?:a\.?m\.?|p\.?m\.?)""" +
                """)\s+(?:to\s+)?""",
            RegexOption.IGNORE_CASE,
        )
        var s = body.trim()
        repeat(3) {
            val next = dateTail.replace(s, "").trim()
            if (next.length >= 2) s = next
        }
        repeat(2) {
            val next = dateHead.replace(s, "").trim()
            if (next.length >= 2) s = next
        }
        return s.removePrefix("to ").trim().ifBlank { body.trim() }
    }

    private fun hour(h: Int, half: String) = when (half) {
        "pm" -> if (h < 12) h + 12 else h
        "am" -> if (h == 12) 0 else h
        else -> h
    }

    private fun valid(year: Int, month: Int, day: Int): RoutineSchedule.Day? {
        val d = RoutineSchedule.Day(year, month, day)
        return d.takeIf { month in 1..12 && day >= 1 && RoutineSchedule.Day.ofEpochDay(d.epochDay) == d }
    }

    private fun dated(today: RoutineSchedule.Day, day: Int, month: Int): RoutineSchedule.Day? =
        valid(today.year, month, day)?.takeIf { it.epochDay >= today.epochDay } ?: valid(today.year + 1, month, day)

    private fun months(from: RoutineSchedule.Day, n: Int): RoutineSchedule.Day {
        val total = from.month - 1 + n
        val year = from.year + total / 12
        val month = total % 12 + 1
        return generateSequence(from.day) { it - 1 }.firstNotNullOf { valid(year, month, it) }
    }
}
