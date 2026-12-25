package com.kbhatiya999.jarvis.core.memory

/**
 * 40/2.2 The reasons Today and Plan ahead give, in plain words, never the engine's names ("slipping", "stuck", "squeeze"). Each sentence says what is true of the item and why it is shown. Pure: the caller passes the
 * time writer ([describe], the clock's "Sun 6 Dec, 23:59").
 */
object Plain {
    /** "Due Sun 6 Dec, 23:59, and nothing is planned to move it forward before then" (a deadline with no step planned); "Due Sun 6 Dec, 23:59" with a step; "Has no date" without one. */
    fun due(dueMs: Long?, noStep: Boolean, describe: (Long) -> String): String {
        if (dueMs == null) return if (noStep) "Has no date, and nothing is planned to move it forward" else "Has no date"
        return "Due ${describe(dueMs)}" + if (noStep) ", and nothing is planned to move it forward before then" else ""
    }

    /** The line of a deadline row on Today / Now: firm dates read "Due <date> (firm)"; soft dates read "Target <date>". */
    fun dueRow(dueMs: Long?, hard: Boolean, noStep: Boolean, describe: (Long) -> String): String {
        if (dueMs == null) return if (noStep) "Has no date, and nothing is planned to move it forward" else "Has no date"
        val head = if (hard) "Due ${describe(dueMs)} (firm)" else "Target ${describe(dueMs)}"
        return head + if (noStep) ", and nothing is planned to move it forward before then" else ""
    }

    /** A project with nothing to do next: "Nothing to do next: no next action, nothing waited for, nothing on the calendar" (with ", due Fri 6 Dec" when [dueMs] is set). */
    fun noStepProject(dueMs: Long?, describe: (Long) -> String): String =
        "Nothing to do next: no next action, nothing waited for, nothing on the calendar" + (dueMs?.let { ", due ${describe(it)}" } ?: "")

    /** What a day over its cap says: "12 points planned in a day that usually holds 8; Fri has only 3". [cap] is the person's own setting. */
    fun overload(load: Int, cap: Int, lighterDay: String?, lighterLoad: Int?): String =
        "$load points planned in a day that usually holds $cap" + if (lighterDay != null && lighterLoad != null) "; $lighterDay has only $lighterLoad" else ""

    /** The title of the card of a deadline that was raised again and again, or passed. */
    fun keepsComingBack(title: String) = "“$title” keeps coming back"

    /** A routine with nothing that repeats: "it has one date (Sat 7 Dec) and nothing that repeats". */
    fun oneDateRoutine(whenText: String) = "it has one date ($whenText) and nothing that repeats"

    /** An aim that never got a rhythm: "no days or times set for 10 days". */
    fun noRhythm(days: Int) = "no days or times set for $days days"

    /** A firm deadline with no step before it: the flag text of a day on Plan ahead. */
    fun dueNoStepFlag(title: String) = "“$title” is due soon and nothing is planned to move it forward"

    /** A firm deadline whose lead days hold an overloaded day. */
    fun dueBusyFlag(title: String) = "“$title” is due, and a day before it is overloaded, so there is little room to work on it"
}
