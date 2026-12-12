package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * 40/4.1 Ask windows: when Jarvis may bring things up on its own, in the person's words. Pure and KMP-clean.
 *
 * The source of truth is the graph (`AskWindow` nodes, written by Gemini at Hand over from what the person said; the phone only queues the request and reads the result back, read-only, in the working set). A
 * [Window] is hours (one or more spans) on some days of the week, how many items in one go ([Window.perGo]), how many interruptions a day ([Window.perDay]), and optionally a topic or items it is about
 * ("ask me about MongoDB on weekends"). A window with no topic is a global one.
 *
 * The rules ([closed]):
 * - No windows at all (the graph has none and no local fallback is set): nothing changes, as before 40/4.1.
 * - An item that a topic window is about ([Window.matches]: its id is in [Window.about], or its title holds the topic) is judged by its topic windows only. Anything else is judged by the global windows.
 * - Once windows apply, the thing may be raised only inside one of them (an empty day list is every day, no spans is the whole day) and only while that day's [Window.perDay] is not used up.
 * - [Window.perGo] lowers the number of things spoken in one talk (the batch); only global windows carry it.
 * - What the windows do not stop (the gate, [SpeakPolicy], decides): the person's own timers and reminders, the answers to them, the rhythm events they switched on, the digest and notices (none of them asks
 *   something unprompted); a hard deadline that is urgent enough (level [Urgency.MAX]) may still pass, but only as a quiet notification, never a voice.
 */
object AskWindows {
    /** A stretch of the day in minutes after local midnight: [from] inclusive to [to] exclusive. [to] at or before [from] runs through midnight; equal is empty. */
    data class Span(val from: Int, val to: Int) {
        operator fun contains(minute: Int) = when {
            from == to -> false
            from < to -> minute in from until to
            else -> minute >= from || minute < to
        }

        fun label() = "${clock(from)} to ${clock(to)}"

        private fun clock(m: Int) = (m / 60).toString().padStart(2, '0') + ":" + (m % 60).toString().padStart(2, '0')

        companion object {
            /** "09:00-11:30" (or "9-11"); null when it is not two times. 24:00 is the end of the day. */
            fun parse(text: String): Span? {
                val p = text.trim().split('-').takeIf { it.size == 2 } ?: return null
                val a = minutes(p[0]) ?: return null
                val b = minutes(p[1]) ?: return null
                return Span(a, b)
            }

            private fun minutes(t: String): Int? {
                val q = t.trim().split(':')
                val h = q.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
                val m = if (q.size > 1) q[1].trim().toIntOrNull() ?: return null else 0
                if (q.size > 2 || h !in 0..24 || m !in 0..59 || (h == 24 && m != 0)) return null
                return h * 60 + m
            }
        }
    }

    /** One window as the graph holds it: [days] are ISO weekdays 1 to 7 (empty = every day), [spans] the hours (empty = the whole day). */
    data class Window(
        val id: String, val days: Set<Int> = emptySet(), val spans: List<Span> = emptyList(), val perGo: Int? = null, val perDay: Int? = null,
        val topic: String? = null, val about: Set<String> = emptySet(),
    ) {
        val isTopic get() = !topic.isNullOrBlank() || about.isNotEmpty()
        fun coversDay(day: Int) = days.isEmpty() || day in days
        fun covers(day: Int, minute: Int) = coversDay(day) && (spans.isEmpty() || spans.any { minute in it })
        fun matches(id: String, title: String) = id in about || (!topic.isNullOrBlank() && title.contains(topic, ignoreCase = true))
    }

    /** The windows in force. */
    class Windows(val all: List<Window> = emptyList()) {
        val isEmpty get() = all.isEmpty()

        /** The topic windows that [id] / [title] is about. */
        fun topicFor(id: String, title: String) = all.filter { it.isTopic && it.matches(id, title) }

        /** The windows that judge [id] / [title]: its topic windows when it has any, else the global ones. */
        fun applicable(id: String, title: String) = topicFor(id, title).ifEmpty { all.filterNot { it.isTopic } }

        /** True when a raise of [id] / [title] is allowed at [day] and [minute] by the hours alone (counts are [closed]'s business). */
        fun open(day: Int, minute: Int, id: String = "", title: String = ""): Boolean = applicable(id, title).let { w -> w.isEmpty() || w.any { it.covers(day, minute) } }

        /** The least number of interruptions a day the windows in force today allow, or null (no cap). */
        fun perDay(day: Int, id: String = "", title: String = ""): Int? = applicable(id, title).filter { it.coversDay(day) }.mapNotNull { it.perDay }.minOrNull()

        /** The least number of things in one talk the global windows of [day] allow, or null. */
        fun perGo(day: Int): Int? = all.filterNot { it.isTopic }.filter { it.coversDay(day) }.mapNotNull { it.perGo }.minOrNull()

        companion object { val EMPTY = Windows() }
    }

    /** How many distinct interruptions today were about [id] / [title]'s topic windows (a talk or a notification each, as the budget counts them). */
    private fun topicSpent(ledger: Ledger, dayStartMs: Long, topic: List<Window>): Int =
        ledger.rows.filter { r -> r.at >= dayStartMs && r.origin.spends && r.channel != SpeakPolicy.Channel.DIGEST && r.reaction != Reaction.UNDELIVERED && topic.any { it.matches(r.item, r.title) } }.map { it.batch }.distinct().size

    /** True when the day's count of raises is used up for [id] / [title] (the planner skips such a day). */
    fun full(w: Windows, day: Int, ledger: Ledger, dayStartMs: Long, id: String = "", title: String = ""): Boolean {
        val cap = w.perDay(day, id, title) ?: return false
        val topic = w.topicFor(id, title)
        val spent = if (topic.isNotEmpty()) topicSpent(ledger, dayStartMs, topic) else ledger.spent(dayStartMs)
        return spent >= cap
    }

    /**
     * Why the windows do not let [c] be raised now, or null when they do (or when they do not apply). [day] is the ISO weekday and [minute] the minutes after local midnight now; [dayStartMs] is local midnight
     * (the count of today's raises starts there).
     */
    fun closed(c: SpeakPolicy.Candidate, w: Windows, day: Int, minute: Int, ledger: Ledger, dayStartMs: Long): String? {
        if (w.isEmpty) return null
        val use = w.applicable(c.id, c.title)
        if (use.isEmpty()) return null
        val label = if (use.any { it.isTopic }) "your ask window for ${use.first { it.isTopic }.topic ?: "this"}" else "your ask windows"
        if (!use.any { it.covers(day, minute) }) {
            val today = use.filter { it.coversDay(day) }.flatMap { it.spans }
            return if (today.isEmpty()) "$label are closed today" else "outside $label (today ${today.joinToString(", ") { it.label() }})"
        }
        val cap = w.perDay(day, c.id, c.title)
        if (cap != null && full(w, day, ledger, dayStartMs, c.id, c.title)) return "$label allow $cap a day and today's are used"
        return null
    }

    /**
     * The first moment at or after [from] when [id] / [title] may be raised: inside a window, on a day that is not full, and where [accept] says (the planner passes "not in quiet hours"). Quarter-hour steps,
     * eight days ahead; null when the windows never open in that time (the caller leaves its plan alone).
     */
    fun nextOpen(from: Long, w: Windows, clock: AgentClock, ledger: Ledger, id: String = "", title: String = "", accept: (Long) -> Boolean = { true }): Long? {
        if (w.applicable(id, title).isEmpty()) return from
        val step = 15 * 60_000L
        var t = from
        repeat(8 * 96) {
            val dayStart = clock.parseLocal(clock.localDate(t) + "T00:00") ?: return null
            val day = clock.dayOfWeek(t)
            val minute = ((t - dayStart) / 60_000L).toInt()
            if (w.open(day, minute, id, title) && !full(w, day, ledger, dayStart, id, title) && accept(t)) return t
            t = (t / step + 1) * step
        }
        return null
    }

    /** The windows in force: the graph's when it has any (it wins), else the local fallback, else none. */
    fun effective(graph: Windows, fallback: Window?): Windows = when {
        !graph.isEmpty -> graph
        fallback != null -> Windows(listOf(fallback))
        else -> Windows.EMPTY
    }

    /** The local fallback window (settings, 40/4.1): from [fromHour] to [toHour] every day, [perDay] and [perGo] counts (0 = no cap). Both hours equal is off (null). */
    fun fallback(fromHour: Int, toHour: Int, perDay: Int, perGo: Int): Window? =
        if (fromHour == toHour && perDay <= 0 && perGo <= 0) null
        else Window("local", spans = if (fromHour == toHour) emptyList() else listOf(Span(fromHour.mod(24) * 60, if (toHour == 24) 1440 else toHour.mod(24) * 60)), perDay = perDay.takeIf { it > 0 }, perGo = perGo.takeIf { it > 0 })

    /** The windows the working set's `ask_windows` rows say. A row with no readable id is skipped; unreadable spans are ignored (a window with none is the whole day). */
    fun fromRows(rows: List<JsonObject>): Windows = Windows(rows.mapNotNull { o ->
        fun text(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
        fun list(k: String): List<JsonElement> = (o[k] as? JsonArray)?.toList().orEmpty()
        val id = text("id") ?: return@mapNotNull null
        Window(
            id = id,
            days = list("days").mapNotNull { (it as? JsonPrimitive)?.let { p -> p.intOrNull ?: p.contentOrNull?.toIntOrNull() } }.filter { it in 1..7 }.toSet(),
            spans = list("ranges").mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(Span::parse) },
            perGo = (o["per_go"] as? JsonPrimitive)?.let { p -> p.intOrNull ?: p.contentOrNull?.toIntOrNull() }?.takeIf { it > 0 },
            perDay = (o["per_day"] as? JsonPrimitive)?.let { p -> p.intOrNull ?: p.contentOrNull?.toIntOrNull() }?.takeIf { it > 0 },
            topic = text("topic")?.trim()?.takeIf { it.isNotEmpty() },
            about = list("about").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet(),
        )
    })

    private val NAMES = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    /** "weekdays", "weekends", "every day" or "Mon, Wed". */
    fun daysWords(days: Set<Int>): String = when {
        days.isEmpty() || days.size == 7 -> "every day"
        days == setOf(1, 2, 3, 4, 5) -> "weekdays"
        days == setOf(6, 7) -> "weekends"
        else -> days.sorted().joinToString(", ") { NAMES[it - 1] }
    }

    /** One window in plain words: "weekdays 09:00 to 11:00, up to 2 at a time, 3 times a day" (about "MongoDB" first for a topic one). */
    fun describe(w: Window): String = buildString {
        if (w.isTopic) append("About ").append(w.topic?.let { "\"$it\"" } ?: "named items").append(": ")
        append(daysWords(w.days)).append(' ').append(if (w.spans.isEmpty()) "all day" else w.spans.joinToString(", ") { it.label() })
        w.perGo?.let { append(", up to ").append(it).append(" at a time") }
        w.perDay?.let { append(", ").append(it).append(if (it == 1) " time a day" else " times a day") }
    }

    enum class StatusState { ACTIVE, QUIET, NONE }

    data class Status(val state: StatusState, val label: String, val detail: String)

    /** Summary of whether proactive AskWindows are currently active, quiet, or unconfigured (65/1.2). */
    fun status(w: Windows, day: Int, minute: Int, ledger: Ledger, dayStartMs: Long, quietNow: Boolean = false): Status {
        if (w.isEmpty) {
            return if (quietNow) {
                Status(StatusState.QUIET, "AskWindow: Quiet", "Quiet hours or proactive speech paused (no AskWindow set).")
            } else {
                Status(StatusState.NONE, "AskWindow: None", "No AskWindow set yet — ask @jarvis to add one or set hours in Settings.")
            }
        }
        val global = w.all.filterNot { it.isTopic }
        val openNow = if (global.isNotEmpty()) global.any { it.covers(day, minute) } else w.all.any { it.covers(day, minute) }
        val fullToday = if (global.isNotEmpty()) full(w, day, ledger, dayStartMs) else false
        return if (!quietNow && openNow && !fullToday) {
            Status(StatusState.ACTIVE, "AskWindow: Active", "An AskWindow is open right now.")
        } else {
            val why = when {
                quietNow -> "Quiet hours or proactive speech paused."
                fullToday -> "Today's AskWindow interruption cap is used."
                else -> "Outside configured AskWindow hours."
            }
            Status(StatusState.QUIET, "AskWindow: Quiet", why)
        }
    }

    /** What the speak-up page says about the windows in force, one line each; empty when there are none. */
    fun lines(w: Windows): List<String> = w.all.map(::describe)
}
