package com.kbhatiya999.jarvis.domain

/** 148/5.1 A repeating thing the person said (ADR-050): so many days a week, Monday to Sunday. Nothing about it is ever overdue. */
data class Rhythm(
    /** `rhythm:<id>`, the thing its entries in the book are about. */
    val id: String,
    val name: String,
    /** A label on this phone only; null when none is known. */
    val area: String?,
    val perWeek: Int,
    /** A weekday in lowercase, [Rhythms.VARIES], or null when not said. */
    val dayOff: String? = null,
    /** "Shall I push harder?": null until a clear yes or no. */
    val push: Boolean? = null,
    /** Unclear answers to that question. */
    val tries: Int = 0,
    /** The first day that question is asked. */
    val pushFromIso: String? = null,
    val paused: Boolean = false,
    val createdIso: String,
)

/**
 * 148/5.1 Pure rules for repeating things. A rhythm is read from the book of turns: each change is one [Turn.Kind.RHYTHM] entry
 * holding the whole rhythm, so Undo is the book's own. A day done is a [Turn.Kind.WENT] entry, or a done on a reminder of the same name.
 */
object Rhythms {
    const val THING_PREFIX = "rhythm:"
    const val VARIES = "varies"
    private const val MAX_TRIES = 2
    private const val RECENT_MS = 120_000L

    enum class Question { DAY_OFF, PUSH }

    /** A reminder on this phone, as far as a rhythm cares. */
    data class Reminder(
        val thing: String,
        val text: String,
        val dueIso: String,
        val open: Boolean,
        /** The day it was set for before it was moved. */
        val movedFromIso: String? = null,
    )

    /** What the home screen shows for one rhythm. */
    data class Card(
        val rhythm: Rhythm,
        val done: Int,
        val target: Int,
        val question: Question?,
        /** "How did it go?" is asked today. */
        val askHow: Boolean,
        /** An old reminder of the same name already asks today, so this card does not. */
        val reminderAsks: Boolean,
    )

    fun all(turns: List<Turn>): List<Rhythm> = turns
        .filter { it.kind == Turn.Kind.RHYTHM }
        .sortedBy { it.atMs }
        .groupBy { it.thing }
        .mapNotNull { (thing, entries) ->
            // undoing the first entry removes the whole thing
            if (entries.first().state != Turn.State.APPLIED) return@mapNotNull null
            entries.lastOrNull { it.state == Turn.State.APPLIED }?.detail?.let { decode(thing, it) }
        }

    fun card(r: Rhythm, turns: List<Turn>, todayIso: String, reminders: List<Reminder>): Card {
        val mine = reminders.filter { isSame(r.name, it.text) }
        val days = daysThisWeek(r, turns, todayIso, mine.mapTo(HashSet()) { it.thing })
        val target = target(r, todayIso)
        val skipped = turns.any {
            it.kind == Turn.Kind.SKIPPED && it.state == Turn.State.APPLIED && it.thing == r.id && it.onIso == todayIso
        }
        val open = !r.paused && todayIso !in days
        // only today's: an old unanswered one must not silence the card for good
        val reminderAsks = open && mine.any { it.open && it.dueIso == todayIso }
        // one that was answered or moved away today has asked already
        val asked = mine.any { it.dueIso == todayIso || it.movedFromIso == todayIso }
        val askHow = open && !asked && !skipped && days.size < target &&
            TurnBook.weekdayName(todayIso).lowercase() != r.dayOff
        // the day off comes first, then "how did it go?", and the push question only once that is answered
        val question = question(r, todayIso).takeUnless { it == Question.PUSH && askHow }
        return Card(r, days.size, target, question, askHow, reminderAsks)
    }

    /** The book's holds, plus those of [answered]. A newer or longer put-off of the same reminder stays. */
    fun holds(turns: List<Turn>, reminders: List<Reminder>): Map<String, ItemMoment.Hold> {
        val holds = LinkedHashMap(TurnBook.holds(turns))
        answered(turns, reminders).forEach { (thing, hold) ->
            val old = holds[thing]
            if (old == null || old.untilIso < hold.untilIso) holds[thing] = hold
        }
        return holds
    }

    /**
     * Reminders of the same name as a thing that was answered for its own day ("I went", "not today"): nothing more is asked
     * about them that day. One timed after the answer still rings and shows. Money and medicine are never taken.
     */
    fun answered(turns: List<Turn>, reminders: List<Reminder>): Map<String, ItemMoment.Hold> {
        val rhythms = all(turns).associateBy { it.id }
        val out = LinkedHashMap<String, ItemMoment.Hold>()
        turns.filter { it.state == Turn.State.APPLIED && (it.kind == Turn.Kind.WENT || it.kind == Turn.Kind.SKIPPED) }
            .sortedBy { it.atMs }
            .forEach { t ->
                val r = rhythms[t.thing] ?: return@forEach
                val day = t.onIso ?: return@forEach
                // "I went yesterday" answers nothing about today
                if (t.dayIso != null && t.dayIso != day) return@forEach
                reminders.filter { isSame(r.name, it.text) && !ItemMoment.isProtected(ItemMoment.Item(title = it.text)) }
                    .forEach { out[it.thing] = ItemMoment.Hold(day, doneAtMs = t.atMs) }
            }
        return out
    }

    /** What is said once a yes saved [asked]. */
    fun savedReply(turns: List<Turn>, asked: Turn): String {
        val r = asked.detail?.let { decode(asked.thing, it) } ?: return "Saved."
        val changes = turns.any { it.kind == Turn.Kind.RHYTHM && it.thing == asked.thing && it.id != asked.id }
        return when {
            changes -> "Okay, ${spoken(r.name)} is ${perWeek(r.perWeek)} now."
            r.dayOff == null && r.perWeek < 7 -> "Saved. $DAY_OFF_QUESTION"
            else -> "Saved. It is on your home screen."
        }
    }

    /** Whether [turn] ends in a question a voice talk can take the answer to. */
    fun askedAloud(turn: Turn): Boolean =
        turn.kind == Turn.Kind.RHYTHM && (turn.state == Turn.State.ASKING || turn.reply.endsWith(DAY_OFF_QUESTION))

    /** The day off is asked on the first day only; the push question on its first day and once more on the next. */
    fun question(r: Rhythm, todayIso: String): Question? {
        if (r.paused) return null
        if (r.dayOff == null && r.perWeek < 7 && todayIso == r.createdIso) return Question.DAY_OFF
        if (r.push != null || r.tries >= MAX_TRIES) return null
        val from = r.pushFromIso ?: TurnBook.plusDays(r.createdIso, 1)
        return Question.PUSH.takeIf { todayIso >= from && todayIso <= TurnBook.plusDays(from, 1) }
    }

    /** The days of this week that count. Doing it unasked or late counts; two on one day count once. */
    fun daysThisWeek(r: Rhythm, turns: List<Turn>, todayIso: String, sameThings: Set<String> = emptySet()): Set<String> {
        val sunday = TurnBook.sundayOf(todayIso)
        return daysBetween(r, turns, TurnBook.plusDays(sunday, -6), sunday, sameThings)
    }

    /** 148/8.2 The days from [fromIso] to [toIso] that count. */
    fun daysBetween(r: Rhythm, turns: List<Turn>, fromIso: String, toIso: String, sameThings: Set<String> = emptySet()): Set<String> {
        return turns.filter { it.state == Turn.State.APPLIED }.mapNotNull { t ->
            when {
                t.kind == Turn.Kind.WENT && t.thing == r.id -> t.dayIso
                t.kind == Turn.Kind.DONE && (t.thing in sameThings || isSame(r.name, t.name)) -> t.dayIso ?: t.onIso
                else -> null
            }
        }.filter { it >= fromIso && it <= toIso }.toSet()
    }

    /** A week it started part way through counts only the days that were left. */
    fun target(r: Rhythm, todayIso: String): Int {
        val sunday = TurnBook.sundayOf(todayIso)
        if (r.createdIso < TurnBook.plusDays(sunday, -6)) return r.perWeek
        var day = r.createdIso
        var left = 0
        while (day <= sunday) {
            if (TurnBook.weekdayName(day).lowercase() != r.dayOff) left++
            day = TurnBook.plusDays(day, 1)
        }
        return minOf(r.perWeek, left)
    }

    /** Whether [text] is only the thing's name ("Go to the gym at 7"), never merely a mention of it ("Buy gym shoes"). */
    fun isSame(name: String, text: String): Boolean {
        fun core(s: String) = s.lowercase().split(NOT_LETTERS).filter { it.isNotEmpty() && it !in FILLERS }
        val wanted = core(name)
        return wanted.isNotEmpty() && core(text) == wanted
    }

    fun areaFor(name: String, areas: List<String>): String? =
        areas.firstOrNull { it.equals(name, ignoreCase = true) }
            ?: if (BODY.containsMatchIn(name)) {
                areas.firstOrNull { BODY_AREA.containsMatchIn(it.lowercase()) } ?: "Health"
            } else {
                null
            }

    /**
     * What [said] (already cleaned by [TurnBook]) asks for about a repeating thing, or null when it is about none. Only whole
     * short sentences act. A new one is asked about before it is saved.
     */
    internal fun read(said: String, about: TurnBook.About, turns: List<Turn>, id: String, nowMs: Long): TurnBook.Read? {
        val today = about.todayIso
        val asking = TurnBook.open(turns, today)?.takeIf {
            it.kind == Turn.Kind.RHYTHM && it.state == Turn.State.ASKING &&
                // away from its own card only a fresh question takes a yes
                (about.thing == it.thing || (about.thing == null && nowMs - it.atMs < RECENT_MS))
        }
        if (asking != null) {
            if (said in TurnBook.YES) return TurnBook.Read.Answer(asking, true)
            if (said in TurnBook.NO) return TurnBook.Read.Answer(asking, false)
        }

        val rhythms = all(turns)
        fun entry(kind: Turn.Kind, thing: String, name: String, reply: String, state: Turn.State = Turn.State.APPLIED) =
            Turn(id, nowMs, thing, kind, state, reply, name = spoken(name), onIso = today)
        fun told(r: Rhythm, reply: String) = TurnBook.Read.New(entry(Turn.Kind.TOLD, r.id, r.name, reply))
        fun changed(r: Rhythm, reply: String) =
            TurnBook.Read.New(entry(Turn.Kind.RHYTHM, r.id, r.name, reply).copy(detail = encode(r)))

        CREATE.find(said)?.let { found ->
            val name = bare(found.groupValues[1])
            if (name.isEmpty() || name.split(' ').any { it in NOT_A_NAME }) return null
            val count = number(found.groupValues[2])
            val old = rhythms.firstOrNull { it.name == name }
            if (old != null) {
                return if (old.perWeek == count) told(old, "${cap(spoken(name))} is already ${perWeek(count)}.")
                else changed(old.copy(perWeek = count), "Okay, ${spoken(name)} is ${perWeek(count)} now.")
            }
            val r = Rhythm(
                THING_PREFIX + id, name, areaFor(name, about.areas), count,
                pushFromIso = today.takeIf { count == 7 }, createdIso = today,
            )
            val under = r.area?.let { "under $it" } ?: "with no area yet"
            return TurnBook.Read.New(
                entry(Turn.Kind.RHYTHM, r.id, name, "${cap(spoken(name))}, ${perWeek(count)}, $under. Shall I save it?", Turn.State.ASKING)
                    .copy(detail = encode(r)),
            )
        }
        if (rhythms.isEmpty()) return null

        val card = rhythms.firstOrNull { it.id == about.thing }
        // the reminder being talked about may be an old one of the same name
        val byTitle = rhythms.firstOrNull { isSame(it.name, about.title) }
        fun named(name: String): Rhythm? = when (bare(name)) {
            "" -> card ?: byTitle ?: rhythms.singleOrNull().takeIf { about.thing == null }
            "it" -> card ?: byTitle
            else -> rhythms.firstOrNull { it.name == bare(name) }
        }

        // 148/8.2 "how often did I go last month?"
        HOW_OFTEN.find(said)?.let { found ->
            val name = bare(found.groupValues[1])
            val r = if (name.isEmpty()) card ?: byTitle ?: rhythms.singleOrNull() else rhythms.firstOrNull { it.name == name }
            if (r == null) {
                // a name that is not counted here is left to whoever else can answer
                if (name.isNotEmpty()) return null
                return TurnBook.Read.New(entry(Turn.Kind.TOLD, "", "that", "Which one? Say its name too."))
            }
            val same = about.reminders.filter { isSame(r.name, it.text) }.mapTo(HashSet()) { it.thing }
            return told(r, history(r, turns, found.groupValues[2], today, same))
        }

        COUNT.find(said)?.let { found ->
            val count = number(found.groupValues[2].ifEmpty { found.groupValues[3] })
            val name = found.groupValues[1]
            val r = named(name)
            if (r == null) {
                if (name.isNotEmpty() || about.thing != null) return null
                return TurnBook.Read.New(
                    entry(Turn.Kind.TOLD, "", "that", "Which one? Say its name first, then how many days now."),
                )
            }
            if (r.perWeek == count) return told(r, "${cap(spoken(r.name))} is already ${perWeek(count)}.")
            // "make it two days", with no name and no card, may be about something else: ask first
            if (found.groupValues[2].isNotEmpty() && name.isEmpty() && card == null && byTitle == null) {
                return TurnBook.Read.New(
                    entry(Turn.Kind.RHYTHM, r.id, r.name, "Shall I make ${spoken(r.name)} ${perWeek(count)}?", Turn.State.ASKING)
                        .copy(detail = encode(r.copy(perWeek = count))),
                )
            }
            return changed(r.copy(perWeek = count), "Okay, ${spoken(r.name)} is ${perWeek(count)} now.")
        }
        (PAUSE.find(said) ?: OFF.find(said))?.let { found ->
            val r = named(found.groupValues[1]) ?: return@let
            if (r.paused) return told(r, "${cap(spoken(r.name))} is already paused.")
            val rings = about.reminders.any { it.open && it.dueIso >= today && isSame(r.name, it.text) }
            val still = if (rings) " Your reminder still rings." else ""
            return changed(r.copy(paused = true), "${cap(spoken(r.name))} is paused.$still")
        }
        (RESUME.find(said) ?: BACK_ON.find(said))?.let { found ->
            val r = named(found.groupValues[1]) ?: return@let
            return if (r.paused) changed(r.copy(paused = false), "${cap(spoken(r.name))} is back on.")
            else told(r, "${cap(spoken(r.name))} is already on.")
        }

        if (card != null) {
            // only what the card is showing can be answered
            val question = card(card, turns, today, about.reminders).question
            val dayOff = DAY_OFF.find(said)?.groupValues?.get(1)
                ?: if (question == Question.DAY_OFF) {
                    BARE_DAY.find(said)?.groupValues?.get(1)
                        ?: VARIES.takeIf { said in VARIES_WORDS || said in NO_DAY_OFF || said in SKIP_QUESTION }
                } else {
                    null
                }
            if (dayOff != null) {
                val next = card.copy(dayOff = dayOff, pushFromIso = card.pushFromIso ?: today)
                val reply = when {
                    said in SKIP_QUESTION -> "Okay, I'll skip that. Any days count."
                    said in NO_DAY_OFF -> "Okay, no day off."
                    dayOff == VARIES -> "Okay, it varies, so any days count."
                    else -> "Okay, ${cap(dayOff)} off."
                }
                return changed(next, reply)
            }
            if (question == Question.PUSH) {
                if (said in PUSH_YES) return changed(card.copy(push = true), "Okay, noted. I can't push harder yet.")
                if (said in PUSH_NO) return changed(card.copy(push = false), "Okay, I won't push.")
            }
            AREA.find(said)?.let { found ->
                val wanted = found.groupValues[1]
                val area = about.areas.firstOrNull { it.equals(wanted, ignoreCase = true) } ?: cap(wanted)
                return changed(card.copy(area = area), "Okay, ${spoken(card.name)} is under $area.")
            }
        }

        val went = WENT_NAMED.find(said)?.let { found ->
            rhythms.firstOrNull { it.name == bare(found.groupValues[1]) }?.let { it to found.groupValues[2] }
        } ?: WENT_BARE.find(said)?.let { found ->
            (card ?: byTitle.takeIf { said.contains("went") })?.let { it to found.groupValues[1] }
        }
        if (went != null) {
            val (r, whenWords) = went
            val day = if (whenWords == "yesterday") TurnBook.plusDays(today, -1) else today
            val same = about.reminders.filter { isSame(r.name, it.text) }.mapTo(HashSet()) { it.thing }
            if (day in daysThisWeek(r, turns, day, same)) return told(r, "That day is already counted.")
            val count = daysThisWeek(r, turns, today, same) + day
            val inWeek = day >= TurnBook.plusDays(TurnBook.sundayOf(today), -6)
            val reply = if (inWeek) "Counted. ${cap(spoken(r.name))}: ${count.size} of ${target(r, today)} this week."
            else "Counted for last week."
            return TurnBook.Read.New(
                entry(Turn.Kind.WENT, r.id, r.name, reply)
                    .copy(dayIso = day, reminderId = about.reminderId.takeIf { day == today && isSame(r.name, about.title) }),
            )
        }
        val skipped = SKIP_NAMED.find(said)?.let { found -> rhythms.firstOrNull { it.name == bare(found.groupValues[1]) } }
            ?: card?.takeIf { SKIP_BARE.matches(said) }
        if (skipped != null) {
            return TurnBook.Read.New(
                entry(Turn.Kind.SKIPPED, skipped.id, skipped.name, "Okay, not today. Nothing carries over.")
                    .copy(reminderId = about.reminderId.takeIf { isSame(skipped.name, about.title) }),
            )
        }
        // an unsure answer is not a yes: ask once more, then leave it
        if (card != null && said in UNSURE_WORDS && card(card, turns, today, about.reminders).question == Question.PUSH) {
            val next = card.copy(tries = card.tries + 1)
            val reply = if (next.tries < MAX_TRIES) {
                "I didn't catch a yes or a no. If it gets tight, shall I push harder?"
            } else {
                "I'll leave pushing off."
            }
            return TurnBook.Read.New(entry(Turn.Kind.RHYTHM, card.id, card.name, reply).copy(detail = encode(next)))
        }
        return null
    }

    private fun history(r: Rhythm, turns: List<Turn>, period: String, todayIso: String, same: Set<String>): String {
        val monday = TurnBook.plusDays(TurnBook.sundayOf(todayIso), -6)
        val monthStart = todayIso.take(8) + "01"
        val lastMonthEnd = TurnBook.plusDays(monthStart, -1)
        val (from, to) = when (period) {
            "this week" -> monday to todayIso
            "last week" -> TurnBook.plusDays(monday, -7) to TurnBook.plusDays(monday, -1)
            "this month" -> monthStart to todayIso
            else -> lastMonthEnd.take(8) + "01" to lastMonthEnd
        }
        val count = daysBetween(r, turns, from, to, same).size
        val name = cap(spoken(r.name))
        val started = "I started counting on ${dateWords(r.createdIso)}"
        if (count == 0 && r.createdIso > to) return "$started, so I have nothing for $period."
        val days = when (count) {
            0 -> "no days"
            1 -> "one day"
            else -> "$count days"
        }
        val partial = if (r.createdIso > from && r.createdIso <= to) " $started." else ""
        return "$name: $days noted $period.$partial"
    }

    private fun dateWords(iso: String): String =
        "${iso.substring(8).toInt()} ${MONTHS[iso.substring(5, 7).toInt() - 1]}"

    /** "the gym" and "my run" are "gym" and "run". */
    private fun bare(name: String): String = name.removePrefix("the ").removePrefix("my ")

    /** A private name is never said back. */
    private fun spoken(name: String): String = if (name == "that" || PrivacyPolicy.isSensitive(null, name)) "that" else name

    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }

    private fun perWeek(count: Int): String =
        if (count == 1) "one day a week" else "${NUMBERS[count - 1]} days a week"

    private fun number(word: String): Int = NUMBERS.indexOf(word).let { if (it >= 0) it + 1 else word.toInt() }

    private fun encode(r: Rhythm): String = listOf(
        r.perWeek.toString(), r.dayOff.orEmpty(), r.push?.toString().orEmpty(), r.tries.toString(), r.pushFromIso.orEmpty(),
        r.paused.toString(), r.createdIso, r.area.orEmpty().replace('|', ' '), r.name,
    ).joinToString("|")

    private fun decode(id: String, detail: String): Rhythm? {
        val p = detail.split('|')
        if (p.size != 9) return null
        return Rhythm(
            id = id,
            perWeek = p[0].toIntOrNull() ?: return null,
            dayOff = p[1].ifEmpty { null },
            push = p[2].ifEmpty { null }?.toBoolean(),
            tries = p[3].toIntOrNull() ?: 0,
            pushFromIso = p[4].ifEmpty { null },
            paused = p[5].toBoolean(),
            createdIso = p[6],
            area = p[7].ifEmpty { null },
            name = p[8],
        )
    }

    private const val DAY_OFF_QUESTION = "Which is your usual day off?"
    private val UNSURE_WORDS = setOf(
        "maybe", "perhaps", "possibly", "not sure", "i'm not sure", "dunno", "i don't know", "don't know", "i guess", "sometimes",
        "it depends", "depends", "we'll see", "hmm", "kind of", "sort of", "not really",
    )
    private val NO_DAY_OFF = setOf("no", "nope")
    private val SKIP_QUESTION = setOf("cancel", "skip")
    private val NUMBERS = listOf("one", "two", "three", "four", "five", "six", "seven")
    private val NOT_LETTERS = Regex("""[^\p{L}']+""")
    private val FILLERS = setOf(
        "go", "going", "to", "the", "my", "a", "at", "for", "time", "do", "today", "tonight", "morning", "evening", "session",
        "am", "pm",
    )
    private val BODY = Regex("""\b(gym|run|running|yoga|swim|swimming|walk|walking|workout|work out|cycling|exercise|meditat\w*)\b""")
    private val BODY_AREA = Regex("""\b(health|fitness)\b""")

    private const val LEAD = "(?:(?:oh|um|uh|ok|okay|well|actually|so) )*"
    private const val NAME = "([\\p{L}']+(?: [\\p{L}']+){0,2}?)"
    private const val N = "(one|two|three|four|five|six|seven|[1-7])"
    private const val WHEN = "(?: (today|yesterday|this morning|this evening|tonight))?"
    private const val DAYS = "(monday|tuesday|wednesday|thursday|friday|saturday|sunday)s?"

    private val CREATE = Regex(
        "^$LEAD(?:(?:i want to|i'd like to|add) )?(?:go to (?:the )?|do )?$NAME $N (?:days|times) (?:a|per|each|every) week$",
    )
    private val NOT_A_NAME = setOf(
        "i", "i'm", "im", "we", "he", "she", "they", "you", "it", "not", "no", "never", "maybe", "might", "should", "could",
        "would", "think", "was", "were", "is", "are", "been", "had", "have", "has", "did", "make", "change", "can't", "don't",
        "about", "only", "just", "now", "me", "pause", "resume", "stop", "remind", "this", "that", "and", "but",
    )
    private val MONTHS = listOf(
        "January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December",
    )
    private val HOW_OFTEN = Regex(
        "^${LEAD}how (?:often|many times|many days) (?:did i|have i) (?:go|gone|been|do|done)(?: to)?(?: (?:the|my))?" +
            "(?: $NAME)??(?: in)?(?: the)? (last month|this month|last week|this week)$",
    )
    private val COUNT = Regex(
        "^$LEAD(?:$NAME )??(?:(?:make it|change it to) $N (?:days|times)(?: a week)?(?: now)?|$N (?:days|times)(?: a week)? now)$",
    )
    private val PAUSE = Regex("^$LEAD(?:please )?pause (?:the |my )?$NAME(?: please)?$")
    private val OFF = Regex("^$LEAD$NAME off$")
    private val RESUME = Regex("^$LEAD(?:please )?(?:resume|restart|unpause) (?:the |my )?$NAME(?: please)?$")
    private val BACK_ON = Regex("^$LEAD$NAME (?:is )?back(?: on)?$")
    private val WENT_NAMED = Regex(
        "^$LEAD(?:yes )?(?:i )?(?:went to|been to|have been to|i've been to|did|i've done|done) (?:(?:the|my) )?$NAME$WHEN$",
    )
    private val WENT_BARE = Regex("^$LEAD(?:yes )?(?:(?:i )?(?:went|did it|did half|did some)|done|half)$WHEN$")
    private val SKIP_NAMED = Regex("^$LEAD(?:not|no|skip|skipping) (?:the )?$NAME today$")
    private val SKIP_BARE = Regex("^(?:no|not today|skip|skip it|skipped|skipped it|i didn't go|didn't go|not this time)$")
    private val DAY_OFF = Regex("^$LEAD(?:my )?day off (?:is )?(?:on )?$DAYS$")
    private val BARE_DAY = Regex("^$LEAD(?:on )?$DAYS$")
    private val VARIES_WORDS = setOf("varies", "it varies", "no fixed day", "no day off", "none", "no fixed days")
    private val PUSH_YES = TurnBook.YES + setOf("push harder", "yes push harder", "yes push", "do push")
    private val PUSH_NO = TurnBook.NO + setOf("don't push", "no don't", "no don't push")
    private val AREA = Regex("^(?:put it |it's |it is )?under ([\\p{L}]+(?: [\\p{L}]+)?)$")
}
