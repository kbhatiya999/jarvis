package com.kbhatiya999.jarvis.domain

/**
 * 148/8.2 Looking back: what went by last week, one late birthday wish and old things offered a few at a time. Pure rules.
 * No old store is read or written here, nothing is deleted, and a thing leaves a list only by a [Turn.Kind.LETGO] entry the
 * person asked for. No answer changes nothing.
 */
object LookBack {
    const val OFFER_AT_A_TIME = 3
    private const val LATE_DAYS = 3
    private const val NAMES_IN_LINE = 6

    /** One dated thing from the old stores, already passed or not. */
    data class Old(
        val thing: String,
        val title: String,
        /** The effective day (3 am boundary) it was for. */
        val dateIso: String,
        val state: ItemMoment.State,
        /** Money, medicine, firm date or appointment: never offered and never named. */
        val isProtected: Boolean,
        /** A reminder for it is still ahead. */
        val ringsAhead: Boolean,
    )

    /** What passed in the last seven days with no answer. */
    fun passedLastWeek(old: List<Old>, turns: List<Turn>, holds: Map<String, ItemMoment.Hold>, todayIso: String): List<Old> {
        val from = TurnBook.plusDays(todayIso, -7)
        return old.filter {
            it.dateIso >= from && it.dateIso < todayIso &&
                (it.state == ItemMoment.State.PASSED || it.state == ItemMoment.State.QUIET) &&
                open(it, turns, holds, todayIso) && !putOffSince(it, turns)
        }.sortedBy { it.dateIso }
    }

    /** "This week" or a day said on or after its date is an answer: it was heard. */
    private fun putOffSince(o: Old, turns: List<Turn>): Boolean = turns.any {
        it.thing == o.thing && it.state == Turn.State.APPLIED && (it.kind == Turn.Kind.WEEK || it.kind == Turn.Kind.DAY) &&
            it.onIso.orEmpty() >= o.dateIso
    }

    /** The line naming them; null when there is nothing to name. It never says missed or overdue. */
    fun line(passed: List<Old>): String? {
        val names = passed.map { label(it.title) }.distinct()
        if (names.isEmpty()) return null
        val more = names.size - NAMES_IN_LINE
        val shown = names.take(NAMES_IN_LINE).joinToString(", ") + if (more > 0) " and $more more" else ""
        return "In the last seven days these went by: $shown. I didn't hear either way."
    }

    /** The week's line, written once: null when one was written in the last week or there is nothing to say. */
    fun looked(id: String, nowMs: Long, todayIso: String, passed: List<Old>, turns: List<Turn>): Turn? {
        val since = TurnBook.plusDays(todayIso, -6)
        if (turns.any { it.kind == Turn.Kind.LOOKED && it.onIso.orEmpty() >= since }) return null
        val line = line(passed) ?: return null
        return Turn(id, nowMs, "lookback:$todayIso", Turn.Kind.LOOKED, Turn.State.APPLIED, line, onIso = todayIso)
    }

    /** The week's line while it is still to be shown: the day it was written, until OK. */
    fun weekLine(turns: List<Turn>, todayIso: String): Turn? =
        turns.lastOrNull { it.kind == Turn.Kind.LOOKED && it.onIso == todayIso && !it.seen }

    /** A birthday wish of the last few days that has not been offered before today. One at a time. */
    fun lateBirthday(old: List<Old>, turns: List<Turn>, holds: Map<String, ItemMoment.Hold>, todayIso: String): Old? {
        val from = TurnBook.plusDays(todayIso, -LATE_DAYS)
        return old.filter { it.dateIso >= from && it.dateIso < todayIso && isWish(it.title) && open(it, turns, holds, todayIso) }
            .sortedByDescending { it.dateIso }
            .firstOrNull { o ->
                turns.none {
                    it.kind == Turn.Kind.LATE && it.thing == o.thing && it.onIso.orEmpty() >= o.dateIso &&
                        !(it.state == Turn.State.ASKING && it.onIso == todayIso)
                }
            }
    }

    /** The one offer of a late wish, written when it is first shown: it is not made again on another day. */
    fun lateOffer(id: String, nowMs: Long, todayIso: String, old: Old): Turn = Turn(
        id, nowMs, old.thing, Turn.Kind.LATE, Turn.State.ASKING,
        "${label(old.title)} was for ${TurnBook.weekdayName(old.dateIso)}. Still worth a wish?",
        name = label(old.title), untilIso = todayIso, onIso = todayIso,
    )

    /**
     * Old things still listed, a few a week, oldest first. Each is offered on one day only, whether or not it is answered, and
     * one that had a late-wish offer is never offered to let go.
     */
    fun toOffer(old: List<Old>, turns: List<Turn>, holds: Map<String, ItemMoment.Hold>, todayIso: String): List<Old> {
        val lateFrom = TurnBook.plusDays(todayIso, -LATE_DAYS)
        val eligible = old.filter { o ->
            o.dateIso < todayIso && o.state == ItemMoment.State.QUIET && open(o, turns, holds, todayIso) &&
                !(isWish(o.title) && o.dateIso >= lateFrom) &&
                turns.none {
                    (it.kind == Turn.Kind.LETGO || it.kind == Turn.Kind.KEPT || it.kind == Turn.Kind.LATE) &&
                        it.thing == o.thing && it.onIso.orEmpty() >= o.dateIso
                }
        }.sortedBy { it.dateIso }
        fun offers(o: Old) = turns.filter { it.kind == Turn.Kind.OFFERED && it.thing == o.thing && it.onIso.orEmpty() >= o.dateIso }
        val shownToday = eligible.filter { o -> offers(o).any { it.onIso == todayIso } }
        val since = TurnBook.plusDays(todayIso, -6)
        val thisWeek = turns
            .filter {
                (it.kind == Turn.Kind.OFFERED || it.kind == Turn.Kind.LETGO || it.kind == Turn.Kind.KEPT) &&
                    it.onIso.orEmpty() >= since
            }
            .distinctBy { it.thing }.size
        val fresh = eligible.filter { offers(it).isEmpty() }.take(maxOf(0, OFFER_AT_A_TIME - thisWeek))
        return (shownToday + fresh).sortedBy { it.dateIso }
    }

    /** The record that [old] has been shown; it has no message and changes nothing. */
    fun offered(id: String, nowMs: Long, todayIso: String, old: Old): Turn =
        Turn(id, nowMs, old.thing, Turn.Kind.OFFERED, Turn.State.DECLINED, "", name = label(old.title), onIso = todayIso)

    /** What is let go now, newest first, so each can be brought back. */
    fun letGoList(turns: List<Turn>): List<Turn> {
        val holds = TurnBook.holds(turns)
        return turns
            .filter { it.kind == Turn.Kind.LETGO && it.state == Turn.State.APPLIED && holds[it.thing]?.letGo == true }
            .sortedByDescending { it.atMs }
            .distinctBy { it.thing }
    }

    /** The person's yes ([go]) or "keep" to one offered thing. */
    fun answer(id: String, nowMs: Long, todayIso: String, old: Old, go: Boolean): Turn {
        val name = label(old.title)
        return Turn(
            id, nowMs, old.thing, if (go) Turn.Kind.LETGO else Turn.Kind.KEPT,
            if (go) Turn.State.APPLIED else Turn.State.DECLINED,
            if (go) "Okay, I've stopped bringing up $name. It is not deleted." else "Okay, $name stays.",
            name = name, untilIso = todayIso, onIso = todayIso,
        )
    }

    /** A dish by its own word, else the title cut short. */
    fun label(title: String): String {
        DISH.find(title.lowercase())?.let { return it.value }
        val t = title.trim()
        return if (t.length <= 40) t else t.take(39).trimEnd() + "…"
    }

    private fun isWish(title: String): Boolean {
        val t = title.lowercase()
        return BIRTHDAY.containsMatchIn(t) && !NOT_A_WISH.containsMatchIn(t)
    }

    /** Not protected, not ringing later, and nothing in the book answers it. */
    private fun open(o: Old, turns: List<Turn>, holds: Map<String, ItemMoment.Hold>, todayIso: String): Boolean {
        if (o.isProtected || o.ringsAhead) return false
        val answered = turns.any {
            it.thing == o.thing && it.state == Turn.State.APPLIED &&
                (it.kind == Turn.Kind.DONE || it.kind == Turn.Kind.LATE || it.kind == Turn.Kind.LETGO) &&
                (it.dayIso ?: it.onIso).orEmpty() >= o.dateIso
        }
        if (answered) return false
        val hold = holds[o.thing] ?: return true
        // still put off, or "I went" said for a repeating thing of the same name
        return !(hold.untilIso >= todayIso && !hold.letGo) && !(hold.doneAtMs != null && hold.untilIso >= o.dateIso)
    }

    private val DISH = Regex("""\b(soup|khichdi|curry|dinner|lunch|breakfast)\b""")
    private val BIRTHDAY = Regex("""\b(birthday|bday)\b""")
    private val NOT_A_WISH = Regex("""\b(buy|order|gift|present|cake|book|plan|party|invite|shop|pay|dinner|lunch)\b""")
}
