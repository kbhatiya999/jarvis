package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.RoutineSchedule.Day

/**
 * 31/4.2 Which day a report is FOR. "I did it yesterday" or "I did it on Saturday instead" is a report for that day, not for the day it is said: the result Event is keyed by the day it is for
 * (`<want id>|<YYYY-MM-DD>`), and a second report for the same day counts (`count`), it does not overwrite. This resolves the words the model passes (`today`, `yesterday`, a date, or a weekday name within the
 * last week) to a day, and refuses what cannot be a report: a future day, or one more than [MAX_DAYS_BACK] days back (ask instead). Pure.
 */
object ResultDay {
    /** Reports reach back this many days: older ones are asked about, never written from a passing remark. */
    const val MAX_DAYS_BACK = 7

    private val NAMES = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")

    /** The day [text] means on [today]: empty or "today" is today, "yesterday", an ISO date, or a weekday name (the latest such day before today). Throws [IllegalArgumentException] with the reason otherwise. */
    fun resolve(text: String?, today: Day): Day {
        val t = text?.trim()?.lowercase().orEmpty()
        val day = when {
            t.isEmpty() || t == "today" -> today
            t == "yesterday" -> Day.ofEpochDay(today.epochDay - 1)
            t in NAMES -> { val dow = NAMES.indexOf(t) + 1; Day.ofEpochDay(today.epochDay - ((today.isoDow - dow + 6) % 7 + 1)) }
            else -> Day.parse(t) ?: throw IllegalArgumentException("I could not tell which day “$text” is")
        }
        require(day.epochDay <= today.epochDay) { "$day is in the future: a result is only recorded for a day that has come" }
        require(day.epochDay >= today.epochDay - MAX_DAYS_BACK) { "$day is more than $MAX_DAYS_BACK days back: ask Gemini to correct an older day" }
        return day
    }

    /** "yesterday", "today", or the date: how a reply names the day a result was recorded for. */
    fun label(day: Day, today: Day): String = when (today.epochDay - day.epochDay) { 0L -> "today"; 1L -> "yesterday"; else -> day.toString() }
}
