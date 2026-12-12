package com.kbhatiya999.jarvis.core.memory

/**
 * 30/2.4 One identity for a reminder. A reminder the person asks for lives in three places: an exact phone timer, an overlay step with a made-up id (`phone:<entry id>`), and, once Gemini applies the
 * entry, a real Move with a new id. By Move id the timer and the applied Move look like two reminders, and the planner would say it a second time. By what the reminder is they are one: the same item
 * at the same minute (or, when the applied Move is about a Task Gemini made, with a new item id, the same words at the same minute).
 *
 * Pure: the timer and the planned step are passed in as the two small records below, so the planner, the timers and the tests share one rule.
 */
object ReminderIdentity {
    /** The identity of a reminder: the item it is about and the minute it is due. [toString] is the key the ledger and the logs use (`<item>@<minute>`). */
    data class Key(val item: String, val minute: Long) {
        override fun toString() = "$item@$minute"
    }

    /** An exact timer: the item it was armed for (null for a free-standing one), the words it says and when. */
    data class Timer(val aboutId: String?, val text: String, val atMs: Long)

    /** A planned step: the item (id and title), the words of its reason and when it is due. */
    data class Planned(val aboutId: String, val about: String, val reason: String, val dueMs: Long)

    /** The minute a time falls in (epoch minutes): reminders are armed and planned at minute precision. */
    fun minute(ms: Long): Long = ms.floorDiv(60_000L)

    fun key(aboutId: String, atMs: Long) = Key(aboutId, minute(atMs))

    fun key(t: Timer): Key? = t.aboutId?.let { key(it, t.atMs) }

    fun key(p: Planned) = key(p.aboutId, p.dueMs)

    /** Words compared without case, spacing or end punctuation. */
    fun words(s: String): String = s.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ").trimEnd('.', '!', '?', ',', ';', ':')

    /**
     * True when the timer and the planned step are the same reminder: the same minute, and the same item id or the same words. The words test is for an entry that had no item (`phone:<id>`): Gemini files
     * it as a new Task, so the item id changes at the sync while the minute and the words do not. Words are the timer's text against the step's reason or its item title.
     */
    fun same(t: Timer, p: Planned): Boolean {
        if (minute(t.atMs) != minute(p.dueMs)) return false
        if (t.aboutId != null && t.aboutId == p.aboutId) return true
        val w = words(t.text)
        return w.isNotEmpty() && (w == words(p.reason) || w == words(p.about))
    }

    /** True when any of [timers] is the same reminder as [p]: the planner then leaves it to the timer. */
    fun covered(timers: Collection<Timer>, p: Planned): Boolean = timers.any { same(it, p) }
}
