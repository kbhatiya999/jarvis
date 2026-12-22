package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.HardRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * 40/4.2 The neglect count: how many times Jarvis raised an item on its own and got no answer, kept on the phone (a local store, never written to the graph), as the Bullet Journal does for a task that keeps
 * being migrated. Pure and KMP-clean.
 *
 * What counts as one miss for an item: a raise that was ignored, one the person answered "not now", or a notification nobody answered (the ledger's [Reaction.IGNORED] and [Reaction.DECLINED]). An answer ends
 * the count ([Store.answered]). A heavy item's "not today" ([HeavyAsk]) is never a miss: it has its own count ([Entry.notToday]).
 *
 * It also counts pushing back ([Entry.postponed]): the Bullet Journal's migration. At [DEFAULT_THRESHOLD] (a setting) of either, the next raise says the whole history in plain words ([sentence]) and asks keep, move or drop; the phone drops and moves nothing, and what the person answers goes
 * to Gemini through the usual queue. At Hand over the counts at or over the threshold go to Gemini as one request ([handOver]), and the skill asks the person about each, never acting silently.
 */
object Neglect {
    const val DEFAULT_THRESHOLD = HardRules.NEGLECT_THRESHOLD
    const val MIN_THRESHOLD = 2
    const val MAX_THRESHOLD = 10

    /** An entry not missed for this long is forgotten (the item has either been dealt with or no longer matters). */
    const val KEEP_MS = 120 * 86_400_000L
    const val MAX_ENTRIES = 100

    /** The words a Hand over request starts with; the skill's CLEANSE and NEGLECT rules listen for them. */
    const val REQUEST = "Neglected on my phone"

    /** At most this many items travel in one Hand over, the worst first. */
    const val MAX_HAND_OVER = 8

    /**
     * One item raised without an answer. [count] misses since [firstAt] (the first time Jarvis asked), the last at [lastAt]; [notToday] is how many times a heavy item got "not today" (not a miss), the last on the local
     * date [notTodayDay] (so the gate does not raise it again that day). [visibility] keeps a private title out of the Hand over.
     */
    data class Entry(
        val id: String, val title: String, val firstAt: Long, val lastAt: Long, val count: Int, val notToday: Int = 0, val notTodayDay: String = "", val visibility: String = "normal",
        /** 40/4.2 (BuJo migration) How many times the item was pushed back: a planned step that passed without being done, or an explicit "later" on it. Counted apart from [count]. */
        val postponed: Int = 0,
    ) {
        /** Reached [threshold] either way: asked that often without an answer, or pushed back that often. */
        fun reached(threshold: Int) = count >= threshold || postponed >= threshold
    }

    /** The store: an immutable list of [Entry]s with the changes made to it. */
    class Store(val entries: List<Entry> = emptyList()) {
        fun get(id: String) = entries.firstOrNull { it.id == id }

        private fun put(e: Entry) = Store(entries.filterNot { it.id == e.id } + e)

        /** [id] was raised at [at] and nobody answered. The first miss sets the first-asked time. */
        fun miss(id: String, title: String, at: Long, visibility: String = "normal"): Store {
            if (id.isBlank() || ':' in id) return this
            val e = get(id)
            return put(if (e == null) Entry(id, title, at, at, 1, visibility = visibility) else e.copy(title = title.ifBlank { e.title }, lastAt = maxOf(e.lastAt, at), count = e.count + 1, visibility = visibility))
        }

        /** 40/4.2 [id] was pushed back (a planned step lapsed unraised or undone, or the person said later): one more migration, not a miss. */
        fun postponed(id: String, title: String, at: Long, visibility: String = "normal"): Store {
            if (id.isBlank() || ':' in id) return this
            val e = get(id) ?: return put(Entry(id, title, at, at, 0, visibility = visibility, postponed = 1))
            return put(e.copy(title = title.ifBlank { e.title }, lastAt = maxOf(e.lastAt, at), postponed = e.postponed + 1, visibility = visibility))
        }

        /** 40/4.3 [id] is heavy and the person said today is not a good day: counted apart, not a miss. [day] is the local date, so the gate keeps it quiet for the rest of it. */
        fun notToday(id: String, title: String, at: Long, day: String, visibility: String = "normal"): Store {
            if (id.isBlank() || ':' in id) return this
            val e = get(id) ?: Entry(id, title, at, at, 0, visibility = visibility)
            return put(e.copy(title = title.ifBlank { e.title }, lastAt = maxOf(e.lastAt, at), notToday = e.notToday + 1, notTodayDay = day, visibility = visibility))
        }

        /** The person answered [ids]: their count ends. */
        fun answered(ids: Collection<String>): Store = if (entries.none { it.id in ids }) this else Store(entries.filterNot { it.id in ids })

        /** The items with at least [threshold] misses, the most missed first (then the oldest asked). */
        fun neglected(threshold: Int): List<Entry> = entries.filter { it.reached(threshold) }.sortedWith(compareByDescending<Entry> { maxOf(it.count, it.postponed) }.thenBy { it.firstAt })

        /** The ids that said "not today" on the local date [day]. */
        fun notTodayOn(day: String): Set<String> = entries.filter { it.notTodayDay == day }.map { it.id }.toSet()

        /** Forgets what was last touched more than [KEEP_MS] ago, and all but the [MAX_ENTRIES] most recent. */
        fun prune(now: Long): Store = Store(entries.filter { now - it.lastAt <= KEEP_MS }.sortedByDescending { it.lastAt }.take(MAX_ENTRIES))

        fun encode(): String = JsonArray(entries.map { e ->
            buildJsonObject {
                put("i", e.id); put("t", e.title); put("f", e.firstAt); put("l", e.lastAt); put("c", e.count)
                if (e.notToday > 0) put("n", e.notToday)
                if (e.postponed > 0) put("p", e.postponed)
                if (e.notTodayDay.isNotEmpty()) put("d", e.notTodayDay)
                if (e.visibility != "normal") put("v", e.visibility)
            }
        }).toString()

        companion object {
            /** The store a stored text says; an unreadable or empty one is an empty store (never an error: the phone starts counting again). */
            fun decode(text: String?): Store {
                if (text.isNullOrBlank()) return Store()
                return try {
                    Store((Json.parseToJsonElement(text) as? JsonArray).orEmpty().mapNotNull { x ->
                        val o = x as? JsonObject ?: return@mapNotNull null
                        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
                        fun l(k: String) = (o[k] as? JsonPrimitive)?.longOrNull
                        Entry(
                            s("i") ?: return@mapNotNull null, s("t").orEmpty(), l("f") ?: return@mapNotNull null, l("l") ?: return@mapNotNull null, l("c")?.toInt() ?: 0,
                            l("n")?.toInt() ?: 0, s("d").orEmpty(), s("v") ?: "normal", l("p")?.toInt() ?: 0,
                        )
                    })
                } catch (e: Exception) {
                    Store()
                }
            }
        }
    }

    private const val DAY_MS = 86_400_000L
    private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    /** "14 November" from a local date "2026-11-14"; with the year when it is not [nowDate]'s year. Falls back to the text itself when it is not a date. */
    fun dateWords(localDate: String, nowDate: String): String {
        val p = localDate.split('-')
        val m = p.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..12 } ?: return localDate
        val d = p.getOrNull(2)?.toIntOrNull() ?: return localDate
        val y = p[0]
        return "$d ${MONTHS[m - 1]}" + if (y != nowDate.substringBefore('-')) " $y" else ""
    }

    /** How long ago, in the words a person says it: "a day", "5 days", "3 weeks", "2 months". Under a day is "today". */
    fun span(fromMs: Long, nowMs: Long): String {
        val days = ((nowMs - fromMs).coerceAtLeast(0) / DAY_MS).toInt()
        return when {
            days < 1 -> "today"
            days == 1 -> "a day"
            days < 14 -> "$days days"
            days < 60 -> "${days / 7} weeks"
            else -> "${days / 30} months"
        }
    }

    private fun times(n: Int) = when (n) { 1 -> "once"; 2 -> "twice"; else -> "$n times" }

    /**
     * The sentence Jarvis says when it raises an item whose count reached the threshold: the history in plain words and the three ways out. [dateOf] gives the local date of a time ("2026-11-14", the clock's
     * `localDate`). After four weeks it adds that the item may not be needed any more. The wording is the phone's, not a model's: the person hears the same facts every time.
     */
    fun sentence(e: Entry, nowMs: Long, dateOf: (Long) -> String): String {
        val since = dateWords(dateOf(e.firstAt), dateOf(nowMs))
        val long = (nowMs - e.firstAt) >= 28 * DAY_MS
        val title = if (e.visibility == "normal") e.title else "that private item"
        val history = when {
            e.count >= 1 && e.postponed >= 1 -> "I have asked about $title ${times(e.count)} since $since (${span(e.firstAt, nowMs)}) without an answer, and it has been pushed back ${times(e.postponed)}."
            e.count >= 1 -> "I have asked about $title ${times(e.count)} since $since (${span(e.firstAt, nowMs)}) without an answer."
            else -> "$title has been pushed back ${times(e.postponed)} since $since (${span(e.firstAt, nowMs)})."
        }
        return history + (if (long) " It may not be needed any more." else "") + " Keep it, schedule it for later, or drop it?"
    }

    /** The sentence for [id] when its count reached [threshold], else null. */
    fun sentenceFor(store: Store, id: String, threshold: Int, nowMs: Long, dateOf: (Long) -> String): String? =
        store.get(id)?.takeIf { it.reached(threshold) }?.let { sentence(it, nowMs, dateOf) }

    /**
     * The request that carries the counts to Gemini at Hand over, or null when no item is at the threshold: one line per item (id, title, how many times, since when, the last time, not-today count), at most
     * [MAX_HAND_OVER], the most missed first; a private item names only its id. The skill is told what to do with it: ask the person about each (keep, move, drop), never drop or move silently.
     */
    fun handOver(store: Store, threshold: Int, nowMs: Long, dateOf: (Long) -> String): String? {
        val list = store.neglected(threshold).take(MAX_HAND_OVER)
        if (list.isEmpty()) return null
        val nowDate = dateOf(nowMs)
        val lines = list.joinToString("; ") { e ->
            val name = if (e.visibility == "normal") "“${e.title.replace('\n', ' ').take(60)}”" else "a private item"
            "${e.id} $name " + listOfNotNull(e.count.takeIf { it > 0 }?.let { "asked ${times(it)}" }, e.postponed.takeIf { it > 0 }?.let { "pushed back ${times(it)}" }).joinToString(", ") +
                ", since ${dateWords(dateOf(e.firstAt), nowDate)} (${span(e.firstAt, nowMs)}), last ${dateWords(dateOf(e.lastAt), nowDate)}" +
                if (e.notToday > 0) ", not today ${e.notToday}" else ""
        }
        return "$REQUEST, ask me about each (keep it, schedule it for later, or drop it; never act without my yes): $lines"
    }

    /** A signature of what [handOver] would say (ids and counts), so the same list is not sent again at the next Hand over. */
    fun signature(store: Store, threshold: Int): String = store.neglected(threshold).take(MAX_HAND_OVER).joinToString(",") { "${it.id}=${it.count}/${it.postponed}" }
}
