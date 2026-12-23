package com.kbhatiya999.jarvis.domain

/**
 * T77/T101 The one next step on the first screen, in this order: a fix without which your own things cannot work, something due today or late, a question for you, the next timed thing today, the best thing on your list,
 * else adding something. "Not this one" skips a timed thing or a to-do; a fix and a question cannot be skipped away.
 */
object NextStep {
    enum class Kind { FIX, QUESTION, APPOINTMENT, TODO, ADD }

    /** A to-do, best first. [overdue] and [dueToday] give the reason shown under it. */
    data class Todo(val id: String, val title: String, val overdue: Boolean = false, val dueToday: Boolean = false, val movable: Boolean = true)

    /** A timed thing today that has not passed yet; [at] is its time as shown. */
    data class Timed(val id: String, val title: String, val at: String)

    data class Pick(val kind: Kind, val title: String, val why: String, val id: String? = null)

    fun pick(fix: String?, questions: Int, timed: List<Timed>, todos: List<Todo>, skipped: Set<String> = emptySet()): Pick {
        if (fix != null) return Pick(Kind.FIX, fix, "Your reminders cannot reach you without it")
        // T101 something dated due today or late leads before a question or a timed thing
        todos.firstOrNull { it.id !in skipped && (it.overdue || it.dueToday) }?.let { return Pick(Kind.TODO, it.title, if (it.overdue) "Overdue" else "Due today", it.id) }
        if (questions > 0) return Pick(Kind.QUESTION, if (questions == 1) "A question for you" else "$questions questions for you", "Waiting on your answer")
        timed.firstOrNull { it.id !in skipped }?.let { return Pick(Kind.APPOINTMENT, it.title, "Today at ${it.at}", it.id) }
        todos.firstOrNull { it.id !in skipped }?.let {
            val why = when {
                it.overdue -> "Overdue"
                it.dueToday -> "Due today"
                else -> "Next on your list"
            }
            return Pick(Kind.TODO, it.title, why, it.id)
        }
        return Pick(Kind.ADD, "Add something", "Nothing is waiting on you")
    }

    /** "I'm swamped today": the other to-dos with no date move; anything dated stays. */
    fun swamped(todos: List<Todo>, keep: String?): List<String> = todos.filter { it.movable && it.id != keep }.map { it.id }
}
