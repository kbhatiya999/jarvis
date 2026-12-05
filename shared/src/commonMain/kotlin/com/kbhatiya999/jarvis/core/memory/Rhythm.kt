package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 30/4.3 and 30/5.1 What Today and the briefs show that is not an interruption, and when the day's rhythm happens. All pure: facts in, words and decisions out, so the phone, Today and the tests share them.
 *
 * - [Digest]: the things the gate kept aside (not urgent enough for a voice, or the budget was spent, or the person was asleep), as the card on Today and a line of the morning brief.
 * - [GeminiBacklog]: "Waiting for Gemini: 10 talks, 7 changes, oldest 11 h", with one tap to hand off.
 * - [Morning]: the morning is an event, the first unlock after the quiet window, once a day; [MorningBrief] is what it says.
 * - [SortTime]: the one time a day the evening wrap runs and the one quiet notification of the Gemini backlog may be posted.
 */
object Digest {
    /** What the digest keeps: an item by its latest kept row, with the words of why it was kept. */
    data class Item(val id: String, val title: String, val reason: String, val at: Long, val urgency: Int, val dueMs: Long?)

    /** Kept items are shown for this long (a night's worth reaches the next morning's brief). */
    const val KEEP_MS = 24 * 3_600_000L
    const val MAX_SHOWN = 8

    /**
     * The items kept for the digest in the last [KEEP_MS] before [now], newest first: an item whose latest row is a digest row (it was raised, answered or acted on since, it is no longer waiting), with
     * a title, that is a thing of the person's life (not a notice or a look). [excluding] are the ids already shown elsewhere (the cards of 30/4.2).
     */
    fun items(ledger: Ledger, now: Long, excluding: Set<String> = emptySet()): List<Item> =
        ledger.rows.filter { it.at >= now - KEEP_MS && it.item !in excluding && it.origin.kind in setOf(SpeakPolicy.Kind.ITEM, SpeakPolicy.Kind.SUGGESTION) }.groupBy { it.item }
            .mapNotNull { (id, rs) ->
                val last = rs.maxByOrNull { it.at } ?: return@mapNotNull null
                if (last.channel != SpeakPolicy.Channel.DIGEST || last.title.isBlank()) return@mapNotNull null
                Item(id, last.title, last.reason, last.at, last.urgency, last.dueMs)
            }.sortedByDescending { it.at }.take(MAX_SHOWN)

    fun title(n: Int) = if (n == 1) "1 thing kept for later" else "$n things kept for later"

    /** 40/2.3 The title of the group on Today: what the gate held back is waiting for a good moment, not lost. */
    fun groupTitle(n: Int) = "Waiting for a good moment ($n)"

    /** 40/2.2 The id of the item a kept row is about, for its chip: a suggestion's ledger key (`suggest:<rule>:<item>`) names its item last; a suggestion about a day (`day:...`) has none. */
    fun itemIdOf(id: String): String? =
        if (!id.startsWith(Suggest.KEY_PREFIX)) id else id.split(":", limit = 3).getOrNull(2)?.takeIf { !it.startsWith("day:") }

    /** 40/2.3 The one line under that title. */
    const val GROUP_NOTE = "Jarvis held these back instead of interrupting you; they are also in the morning brief."

    /** One line for a brief: how many and the first few titles. */
    fun line(items: List<Item>, nameThem: Boolean): String? =
        if (items.isEmpty()) null else title(items.size) + if (nameThem) ": " + items.take(3).joinToString("; ") { "\"${it.title}\"" } + (if (items.size > 3) " and more" else "") else ""
}

object GeminiBacklog {
    /** What waits for Gemini: captured talks, the changes they drafted and the phone made, and requests waiting in the tray; [oldestMs] is the oldest of them. */
    data class Backlog(val talks: Int, val changes: Int, val requests: Int, val oldestMs: Long?) {
        val any: Boolean get() = talks > 0 || changes > 0 || requests > 0

        /** "Waiting for Gemini: 10 talks, 7 changes, oldest 11 h". */
        fun title(now: Long): String =
            "Waiting for Gemini: " + listOfNotNull(
                plural(talks, "talk"), plural(changes, "change"), plural(requests, "request"),
                oldestMs?.let { "oldest ${hours(now - it)}" },
            ).joinToString(", ")

        private fun plural(n: Int, word: String) = if (n <= 0) null else "$n $word${if (n == 1) "" else "s"}"
    }

    /**
     * The backlog from the talks waiting ([ready]), the times of the phone's changes waiting ([phoneChangeTimes]) and of the requests waiting in the tray ([trayTimes]). 33/4.3 [graphWaiting] is the
     * graph's count of Captures still new or needs-asking (oldest [graphOldestMs]): the talks are the larger of the two, since the phone's list is cleared when a hand-off is copied, not when Gemini files.
     */
    fun of(ready: List<ChangesReady.Ready>, phoneChangeTimes: List<Long>, trayTimes: List<Long>, graphWaiting: Int = 0, graphOldestMs: Long? = null): Backlog {
        val times = ready.map { it.at } + phoneChangeTimes + trayTimes + listOfNotNull(graphOldestMs.takeIf { graphWaiting > 0 })
        return Backlog(maxOf(ready.size, graphWaiting), ready.sumOf { it.changes } + phoneChangeTimes.size, trayTimes.size, times.minOrNull())
    }

    /** "40 min", "11 h", "3 d": how long, in the short form the card uses. */
    fun hours(ms: Long): String {
        val minutes = (ms / 60_000L).coerceAtLeast(0)
        return when {
            minutes < 60 -> "$minutes min"
            minutes < 48 * 60 -> "${minutes / 60} h"
            else -> "${minutes / (24 * 60)} d"
        }
    }

    /** The one daily notification's text: the backlog and, when something was kept for the digest, how many. */
    fun noticeText(b: Backlog, digest: Int): String =
        "Tap to hand it to Gemini in one go." + if (digest > 0) " ${Digest.title(digest).replaceFirstChar { it.uppercase() }} on Today." else ""
}

object Morning {
    /** After this hour the first unlock is no longer "the morning": the evening wrap takes over the day. */
    const val UNTIL_HOUR = 17

    /**
     * The first unlock after the quiet window, once a day: not while quiet hours hold ([quietNow]), not after [UNTIL_HOUR], not when the morning brief is off ([on]) and not when [lastDay] is already [today]
     * (a second unlock, a routine wake that opened with the brief). An unlock inside the quiet window is not the morning and does not use up the day.
     */
    fun due(hour: Int, quietNow: Boolean, today: String, lastDay: String?, on: Boolean): Boolean =
        on && !quietNow && hour < UNTIL_HOUR && lastDay != today
}

object MorningBrief {
    /** The routine slots still open today, as one line (private routines are left out: a brief is spoken). Null when none. */
    fun slotsLine(slots: List<RoutineSchedule.Slot>, describe: (Long) -> String): String? {
        val open = slots.filter { it.open && it.visibility == "normal" }.sortedWith(compareBy({ it.endMs ?: Long.MAX_VALUE }, { it.title }))
        if (open.isEmpty()) return null
        return "Today's routines: " + open.take(5).joinToString("; ") { s -> s.title + (s.endMs?.let { " by ${describe(it)}" } ?: "") + if (s.essential) " (essential)" else "" } + if (open.size > 5) " and ${open.size - 5} more" else ""
    }

    /** The one question about a hard deadline that passed with no answer. */
    fun passedLine(d: WorkingSet.Deadline, describe: (Long) -> String): String =
        "A hard deadline passed and you never heard how it went: \"${d.title}\" (id ${d.id}), it was due ${d.dueMs?.let(describe) ?: "earlier"}. Ask once whether it got done; this is the only time it is asked."

    /**
     * What a morning brief adds to a wake's situation, in plain words, or null when there is nothing to say: the day's routines, the deadline that passed, what was kept for the digest (named only when it
     * is few) and the instruction that it is all one short talk of [maxItems] things at most.
     */
    fun describe(slots: List<RoutineSchedule.Slot>, passed: WorkingSet.Deadline?, digest: List<Digest.Item>, describe: (Long) -> String, maxItems: Int): String? {
        val tail = Digest.line(digest, nameThem = digest.size <= 3)?.let { "Kept aside, not urgent: $it. Say it in one sentence and that Now shows them." }
        val parts = listOfNotNull(slotsLine(slots, describe), passed?.let { passedLine(it, describe) }, tail)
        if (parts.isEmpty()) return null
        return "This is the morning brief: one short talk of at most $maxItems things, the most urgent first. " + parts.joinToString(" ")
    }
}
