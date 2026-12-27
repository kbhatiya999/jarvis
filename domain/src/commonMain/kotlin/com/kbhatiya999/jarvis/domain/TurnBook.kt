package com.kbhatiya999.jarvis.domain

/**
 * 148/3.1 One entry in the book of turns (ADR-053): what one sentence asked for about one thing, and the message shown for it.
 * The book sits above the old stores and rewrites none of them; undoing the entry reverses everything the sentence did.
 */
data class Turn(
    val id: String,
    val atMs: Long,
    /** What it is about: an item id or `local-rem:<id>` (see [KeptWords.thingOfReminder]). */
    val thing: String,
    val kind: Kind,
    val state: State,
    /** The message shown and spoken for this entry. */
    val reply: String,
    /** Short name of the thing, "that" for a private one. */
    val name: String = "that",
    /** [Kind.WEEK] and [Kind.DAY]: the last day of the hold. */
    val untilIso: String? = null,
    /** [Kind.DAY]: the day the person named. */
    val dayIso: String? = null,
    /** [Kind.WAITING_FOR]: who. [Kind.NEW_TASK]: the task's words. */
    val detail: String? = null,
    /** [Kind.WAITING_FOR]: since which day. */
    val sinceIso: String? = null,
    /** [Kind.NEW_TASK] after a yes: the id of the entry added to To sort, so Undo can take it out. */
    val addedId: String? = null,
    /** The person has dealt with the message. */
    val seen: Boolean = false,
    /** The day it was written; a question is only open on that day. */
    val onIso: String? = null,
    /** [Kind.MOVE]: the reminder to move; [detail] holds the new time in the person's words. */
    val reminderId: String? = null,
    /** [Kind.MOVE]: when the reminder was set for as it was asked; a different time since makes the question stale. */
    val reminderAtMs: Long? = null,
) {
    enum class Kind {
        /** Not today, this week. */
        WEEK,
        /** A day the person named. */
        DAY,
        WAITING_FOR,
        NEW_TASK,
        /** Moving a reminder: always asked first. */
        MOVE,
        /** One question, when the sentence was unclear. */
        QUESTION,
        /** A message that changed nothing. */
        TOLD,
        /** 148/4.1 The person said or tapped done. A record with no message of its own: the button pressed keeps its own Undo. */
        DONE,
        /** 148/4.1 "Going to bed": today is over. */
        BED,
        /** 148/4.1 "Bring back the soup": a put-off thing is on for today again. */
        BACK,
        /** 148/5.1 A repeating thing was made or changed; [detail] holds all of it (see [Rhythms]). */
        RHYTHM,
        /** 148/5.1 A repeating thing was done on [dayIso]. */
        WENT,
        /** 148/5.1 "Not today" for a repeating thing. */
        SKIPPED,
        /** 148/8.2 The line naming what went by last week, so it is said once (see [LookBack]). */
        LOOKED,
        /** 148/8.2 The one offer of a late birthday wish. */
        LATE,
        /** 148/8.2 A yes to letting an old thing go: off the cards, never deleted, until its date changes. */
        LETGO,
        /** 148/8.2 An old thing the person chose to keep. */
        KEPT,
        /** 148/8.2 An old thing was shown with "let it go?": it is offered on one day only. */
        OFFERED,
    }

    enum class State { ASKING, APPLIED, DECLINED, UNDONE }
}

/** The phone's own record of turns. Nothing is removed; an undone turn stays, marked. */
interface TurnBookPort {
    fun all(): List<Turn>

    /** Adds [turn], or replaces the entry with the same id. False when it could not be written. */
    fun put(turn: Turn): Boolean
}

/** 148/3.1 Pure rules: what a sentence means on this phone, with no key and no network, and what the book says now. */
object TurnBook {
    const val ID_PREFIX = "turn:"

    /** What the sentence was said about. [thing] null when it is not about one item (only questions about the book are answered). */
    data class About(
        val thing: String?,
        val title: String = "",
        /** Today (`YYYY-MM-DD`), already the effective day (3 am boundary). */
        val todayIso: String,
        val sensitive: Boolean = false,
        /** Money, medicine, firm date or appointment: a sentence never takes it off the screen. */
        val isProtected: Boolean = false,
        /** A reminder the person set for this thing is still ahead. */
        val willRing: Boolean = false,
        /** The reminder being talked about, or the open one for this thing. */
        val reminderId: String? = null,
        /** The item's own date, when it has one. */
        val itemDateIso: String? = null,
        /** 148/4.1 The clock hour now, for "going to bed". Midday when unknown, so it ends no day by guess. */
        val hour: Int = 12,
        /** 148/5.1 The names of the person's areas, to read a new repeating thing back with one. */
        val areas: List<String> = emptyList(),
        /** 148/5.1 The reminders on this phone, as far as repeating things care. */
        val reminders: List<Rhythms.Reminder> = emptyList(),
    )

    sealed interface Read {
        /** A new entry to write. */
        data class New(val turn: Turn) : Read

        /** A yes or no to the entry that was asking. */
        data class Answer(val turn: Turn, val yes: Boolean) : Read
    }

    /** What each thing is held to now: its newest applied "this week", named day, "done" or "bring it back". */
    fun holds(turns: List<Turn>): Map<String, ItemMoment.Hold> {
        val holds = LinkedHashMap<String, ItemMoment.Hold>()
        turns.filter { it.state == Turn.State.APPLIED }.sortedBy { it.atMs }.forEach { t ->
            val until = t.untilIso ?: return@forEach
            when (t.kind) {
                Turn.Kind.WEEK, Turn.Kind.DAY, Turn.Kind.BACK -> holds[t.thing] = ItemMoment.Hold(until, t.dayIso)
                // money, medicine, firm dates and appointments are only recorded, never hidden
                Turn.Kind.DONE -> if (t.detail != KEEPS) holds[t.thing] = ItemMoment.Hold(until, doneAtMs = t.atMs)
                // 148/8.2 by a yes only
                Turn.Kind.LETGO, Turn.Kind.LATE -> holds[t.thing] = ItemMoment.Hold(until, letGoAtMs = t.atMs)
                else -> Unit
            }
        }
        return holds
    }

    /** 148/4.1 The entry for a "done" the person said or tapped. It shows no message. [keeps] is for what is never hidden. */
    fun done(
        id: String,
        nowMs: Long,
        thing: String,
        name: String,
        todayIso: String,
        keeps: Boolean,
        /** 148/5.1 The earlier day it belongs to, when it was tapped late. */
        dayIso: String? = null,
    ): Turn = Turn(
        id, nowMs, thing, Turn.Kind.DONE, Turn.State.APPLIED, "", name = name, untilIso = todayIso, onIso = todayIso,
        detail = if (keeps) KEEPS else null, seen = true, dayIso = dayIso,
    )

    /** 148/4.1 The day the person last ended by saying they were going to bed. */
    fun bedMark(turns: List<Turn>): ItemMoment.BedMark? = turns
        .filter { it.kind == Turn.Kind.BED && it.state == Turn.State.APPLIED && it.onIso != null }
        .maxByOrNull { it.atMs }
        ?.let { ItemMoment.BedMark(it.onIso!!, it.atMs) }

    /** The newest message the person has not dealt with. A question left from another day is no longer open. */
    fun open(turns: List<Turn>, todayIso: String): Turn? = turns.filter { hasMessage(it) }.maxByOrNull { it.atMs }?.takeIf {
        !it.seen && it.state != Turn.State.UNDONE && (it.state != Turn.State.ASKING || it.onIso == todayIso)
    }

    /** 148/8.2 Records and the looking-back cards have no message of their own, so no later "yes" can reach them. */
    private fun hasMessage(t: Turn): Boolean = when (t.kind) {
        Turn.Kind.DONE, Turn.Kind.LOOKED, Turn.Kind.KEPT, Turn.Kind.OFFERED -> false
        Turn.Kind.LATE -> t.state == Turn.State.APPLIED
        else -> true
    }

    /** True when [words] name a time of day, or how long from now. */
    fun hasClockTime(words: String): Boolean = CLOCK.containsMatchIn(clean(words) + " ")

    fun isWhatChanged(words: String): Boolean = WHAT_CHANGED.containsMatchIn(clean(words))

    /** 148/4.1 A sentence for the book that needs no card: what changed, going to bed, bring something back. */
    fun isBookSentence(words: String, turns: List<Turn>, todayIso: String, nowMs: Long = Long.MAX_VALUE): Boolean {
        val sentence = "${clean(words)} "
        // "bring back milk" with nothing put off by that name is an ordinary thing to capture
        return isWhatChanged(words) || BED.matches(sentence) ||
            Rhythms.read(clean(words), About(thing = null, todayIso = todayIso), turns, "", nowMs) != null ||
            (BRING_BACK.matches(sentence) && read(words, About(thing = null, todayIso = todayIso), turns, "", 0L) != null)
    }

    /** "What did you change?" for [todayTurns], the entries of the last day. */
    fun whatChanged(todayTurns: List<Turn>): String {
        val lines = todayTurns.filter { it.state == Turn.State.APPLIED }.sortedBy { it.atMs }.mapNotNull {
            // this is said aloud: a private name is "that"
            val t = if (PrivacyPolicy.isSensitive(null, it.name)) it.copy(name = "that") else it
            when (t.kind) {
                Turn.Kind.WEEK -> "${t.name} stays for this week"
                Turn.Kind.DAY -> "${t.name} is for ${weekdayName(t.dayIso.orEmpty())}"
                Turn.Kind.WAITING_FOR -> "noted that you are waiting for ${t.detail}"
                Turn.Kind.NEW_TASK -> "added \"${t.detail}\" to To sort"
                Turn.Kind.MOVE -> "moved the reminder for ${t.name} to ${t.detail}"
                Turn.Kind.DONE -> "${t.name} is marked done"
                Turn.Kind.BED -> "ended the day"
                Turn.Kind.BACK -> "brought ${t.name} back for today"
                Turn.Kind.RHYTHM -> "updated how ${t.name} repeats"
                Turn.Kind.WENT -> "counted ${t.name}"
                Turn.Kind.SKIPPED -> "left ${t.name} for that day"
                Turn.Kind.LATE -> "noted ${t.name} as wished"
                Turn.Kind.LETGO -> "stopped bringing up ${t.name}"
                else -> null
            }
        }
        return if (lines.isEmpty()) "In the last day I have not changed anything from your own words."
        else "In the last day: " + lines.joinToString("; ") + "."
    }

    /**
     * What [words] ask for, or null when they are not understood here (the caller has already kept them).
     * [turns] is the whole book, used to read a yes, a no or a correction.
     */
    fun read(words: String, about: About, turns: List<Turn>, id: String, nowMs: Long): Read? {
        val said = clean(words)
        if (said.isEmpty()) return null
        fun turn(kind: Turn.Kind, reply: String, state: Turn.State = Turn.State.APPLIED) =
            Turn(
                id, nowMs, about.thing.orEmpty(), kind, state, reply,
                name = shortName(about.title, about.sensitive), onIso = about.todayIso,
            )
        if (WHAT_CHANGED.containsMatchIn(said)) {
            return Read.New(turn(Turn.Kind.TOLD, whatChanged(turns.filter { nowMs - it.atMs < DAY_MS })))
        }
        if (BED.matches("$said ")) {
            // said by day it may be a nap: no day is ended by guess
            return if (about.hour >= BED_FROM_HOUR || about.hour < ItemMoment.DEFAULT_DAY_END_HOUR) {
                Read.New(turn(Turn.Kind.BED, BED_REPLY))
            } else {
                Read.New(turn(Turn.Kind.TOLD, "It's early, so I have not ended the day."))
            }
        }
        // 148/5.1 repeating things; words on such a card are never read as a put-off of one item
        Rhythms.read(said, about, turns, id, nowMs)?.let { return it }
        if (about.thing?.startsWith(Rhythms.THING_PREFIX) == true) {
            return blocked(said)?.let { Read.New(turn(Turn.Kind.TOLD, it)) }
        }
        BRING_BACK.find("$said ")?.let { found ->
            val what = found.groupValues[1].ifEmpty { found.groupValues[2] }
            return bringBack(what, about, turns, ::turn)
        }
        val thing = about.thing ?: return null
        val asking = open(turns, about.todayIso)?.takeIf { it.thing == thing && it.state == Turn.State.ASKING }
        if (asking != null) {
            if (said in YES) {
                return if (asking.kind == Turn.Kind.QUESTION) week(about, ::turn) else Read.Answer(asking, true)
            }
            if (said in NO) return Read.Answer(asking, false)
        }

        blocked(said)?.let { return Read.New(turn(Turn.Kind.TOLD, it)) }

        maybePaid(said)?.let { who ->
            val whom = whoWords(who)
            return Read.New(
                turn(Turn.Kind.WAITING_FOR, "I'm keeping it open. Shall I note that you're waiting for $whom, since today?", Turn.State.ASKING)
                    .copy(detail = whom, sinceIso = about.todayIso),
            )
        }
        if (NEW_NUMBER.containsMatchIn(said)) {
            return Read.New(turn(Turn.Kind.TOLD, "I saved that. I can't change a number yet, so nothing has changed."))
        }

        // whole sentences only: anything longer or different is asked about, or only kept
        val sentence = "$said "
        val day = dayOnly(sentence)
        val correcting = day != null && day != "tomorrow" && thing in holds(turns)
        if (about.reminderId != null && !correcting && isAboutMoving(sentence, about)) {
            val time = newTime(sentence)
                ?: return Read.New(turn(Turn.Kind.TOLD, "Say the new time, and I'll ask before moving the reminder."))
            return Read.New(
                turn(Turn.Kind.MOVE, "Shall I move the reminder to $time?", Turn.State.ASKING)
                    .copy(detail = time, reminderId = about.reminderId),
            )
        }
        if (day != null) return hold(about, dayIso(day, about.todayIso), ::turn)
        if (isThisWeek(sentence, about)) return week(about, ::turn)

        newTask(said)?.let { task ->
            return Read.New(turn(Turn.Kind.NEW_TASK, "Shall I add \"$task\" to To sort?", Turn.State.ASKING).copy(detail = task))
        }
        // one question only: a second unclear sentence is just kept
        if (asking == null && !about.isProtected && UNSURE.containsMatchIn(said)) {
            return Read.New(
                turn(Turn.Kind.QUESTION, "Is ${shortName(about.title, about.sensitive)} still for this week? Say yes, or a day.", Turn.State.ASKING),
            )
        }
        return null
    }

    private fun week(about: About, turn: (Turn.Kind, String, Turn.State) -> Turn): Read = hold(about, null, turn)

    /** Only what was put off can be brought back: by "it" on its own card, or by a word of its name. */
    private fun bringBack(
        what: String,
        about: About,
        turns: List<Turn>,
        turn: (Turn.Kind, String, Turn.State) -> Turn,
    ): Read? {
        val held = holds(turns)
        val putOff = turns
            .filter {
                it.state == Turn.State.APPLIED &&
                    (it.kind == Turn.Kind.WEEK || it.kind == Turn.Kind.DAY || it.kind == Turn.Kind.LETGO)
            }
            .sortedByDescending { it.atMs }
            .distinctBy { it.thing }
            .filter { t ->
                val now = held[t.thing] ?: return@filter false
                now.letGo || (now.doneAtMs == null && now.untilIso >= about.todayIso && now.dayIso != about.todayIso)
            }
        val words = what.split(' ').filter { it.isNotEmpty() && it !in setOf("the", "my", "that", "this") }
        val found = if (words.isEmpty() || words == listOf("it")) {
            putOff.filter { it.thing == about.thing }
        } else {
            putOff.filter { t -> clean(t.name).split(' ').any { it in words && it != "it" } }
        }
        if (found.isEmpty()) return null
        val one = found.singleOrNull() ?: return Read.New(
            turn(Turn.Kind.TOLD, "More than one matches. Say bring it back on its own card.", Turn.State.APPLIED),
        )
        return Read.New(
            turn(Turn.Kind.BACK, "Okay, ${one.name} is back for today.", Turn.State.APPLIED)
                .copy(thing = one.thing, name = one.name, untilIso = about.todayIso, dayIso = about.todayIso),
        )
    }

    /** Holds the thing to this week, or to the named [day]. */
    private fun hold(about: About, day: String?, turn: (Turn.Kind, String, Turn.State) -> Turn): Read {
        if (about.isProtected) return Read.New(turn(Turn.Kind.TOLD, PROTECTED_REPLY, Turn.State.APPLIED))
        val name = shortName(about.title, about.sensitive)
        val sunday = sundayOf(about.todayIso)
        val until = if (day == null) sunday else maxOf(day, sunday)
        if (about.itemDateIso != null && about.itemDateIso > until) {
            val start = name.replaceFirstChar { it.uppercase() }
            return Read.New(turn(Turn.Kind.TOLD, "$start keeps its date, so nothing has changed.", Turn.State.APPLIED))
        }
        val reply = if (day == null) "Okay, $name stays for this week." else "Okay, $name on ${weekdayName(day)}."
        val kind = if (day == null) Turn.Kind.WEEK else Turn.Kind.DAY
        return Read.New(turn(kind, reply + ringLine(about), Turn.State.APPLIED).copy(untilIso = until, dayIso = day))
    }

    private fun ringLine(about: About) = if (about.willRing) " Your reminder still rings." else ""

    fun shortName(title: String, sensitive: Boolean): String {
        if (sensitive) return "that"
        DISH.find(title.lowercase())?.let { return it.value }
        val t = title.trim()
        return if (t.isNotEmpty() && t.length <= 40) "\"$t\"" else "that"
    }

    private fun blocked(said: String): String? {
        val verb = BLOCKED.find(said)?.groupValues?.get(1) ?: return null
        val change = when (verb) {
            "send", "email", "text", "message" -> ChangeRule.Change.SEND
            "pay" -> ChangeRule.Change.PAY
            else -> ChangeRule.Change.DELETE
        }
        return if (ChangeRule.gate(change) == ChangeRule.Gate.UNLOCK) UNLOCK_REPLY else null
    }

    private fun maybePaid(said: String): String? =
        (HEDGED_PAID.find(said) ?: THINK_PAID.find(said))?.groupValues?.get(1)?.trim()?.takeUnless { it == "i" || it == "it" }

    private fun whoWords(who: String): String {
        val bare = who.removePrefix("my ").trim()
        return if (bare in RELATIONS) "your $bare" else bare.replaceFirstChar { it.uppercase() }
    }

    /** Words of the thing's own name, which may sit inside a sentence about it. */
    private fun named(about: About): String {
        val words = clean(about.title).split(' ').filter { it.length > 1 && it !in NEVER_A_NAME }
        return if (words.isEmpty()) "" else "(?:(?:the |my )?(?:(?:${words.joinToString("|") { Regex.escape(it) }}) )+)?"
    }

    private fun isThisWeek(sentence: String, about: About): Boolean {
        val name = named(about)
        return Regex("^$LEAD$name$NOT_NOW?$name$JOIN$TRY?$WEEK$TAIL$").matches(sentence)
    }

    /** The weekday or "tomorrow" when the whole sentence only names it for this thing. */
    private fun dayOnly(sentence: String): String? = DAY_SENTENCE.find(sentence)?.groupValues?.get(1)

    private fun dayIso(day: String, todayIso: String): String {
        if (day == "tomorrow") return plusDays(todayIso, 1)
        val ahead = (WEEKDAYS.indexOf(day) - weekday(todayIso) + 7) % 7
        return plusDays(todayIso, if (ahead == 0) 7 else ahead)
    }

    private fun isAboutMoving(sentence: String, about: About): Boolean {
        val name = named(about).ifEmpty { "(?!x)x" }
        val whole = Regex(
            "^$LEAD$NOT_NOW?(?:(?:can you |please )?(?:(?:move|push) (?:(?:it|this|that|the reminder) |$name)|remind me )" +
                "(?:(?:to|at|on|until|till) )?|$TRY(?:on )?)?$WHEN$TAIL$",
        )
        if (whole.matches(sentence)) return true
        return !NEGATION.containsMatchIn(sentence) && (MOVE_VERB.containsMatchIn(sentence) || CLOCK.containsMatchIn(sentence))
    }

    /** The new time in the person's words, numbers as digits; null when none was said ("not today" is not one). */
    private fun newTime(sentence: String): String? {
        val found = WHEN_FINDER.findAll(sentence).firstOrNull { !sentence.substring(0, it.range.first).endsWith("not ") }
            ?: return null
        return found.value.trim().split(' ').joinToString(" ") { word ->
            NUMBER_WORDS.indexOf(word).let { if (it < 0) word else (it + 1).toString() }
        }
    }

    /** 0 = Monday. */
    fun weekday(iso: String): Int = (((epochDay(iso) + 3) % 7 + 7) % 7).toInt()

    fun weekdayName(iso: String): String =
        if (iso.length == 10) WEEKDAYS[weekday(iso)].replaceFirstChar { it.uppercase() } else "that day"

    fun sundayOf(iso: String): String = plusDays(iso, 6 - weekday(iso))

    fun plusDays(iso: String, days: Int): String {
        var z = epochDay(iso) + days + 719468
        val era = (if (z >= 0) z else z - 146096) / 146097
        z -= era * 146097
        val yoe = (z - z / 1460 + z / 36524 - z / 146096) / 365
        val doy = z - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        val y = yoe + era * 400 + if (m <= 2) 1 else 0
        return "${y.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
    }

    private fun epochDay(iso: String): Long {
        val parts = iso.split('-')
        val month = parts[1].toLong()
        val y = parts[0].toLong() - if (month <= 2) 1 else 0
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val doy = (153 * (if (month > 2) month - 3 else month + 9) + 2) / 5 + parts[2].toLong() - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097 + doe - 719468
    }

    private fun clean(words: String): String = words.lowercase()
        .replace("[unk]", " ")
        .replace('’', '\'')
        .replace(Regex("""\b([ap])[. ]m\b\.?"""), "$1m")
        .replace(Regex("""[^\p{L}\p{N}': ]+"""), " ")
        .replace(Regex("""(?<![0-9]):|:(?![0-9])"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    private const val DAY_MS = 86_400_000L
    /** [Turn.detail] of a done that hides nothing. */
    private const val KEEPS = "keeps"
    private const val BED_FROM_HOUR = 19
    private const val BED_REPLY = "Good night. That's today closed. Reminders you set still ring."
    private const val UNLOCK_REPLY =
        "I saved that. Deleting, sending and paying wait for you to unlock and tap. Nothing has changed."
    private const val PROTECTED_REPLY =
        "I saved that. This has a date, money or health in it, so it stays on screen as it is."

    private val WEEKDAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    internal val YES = setOf("yes", "yeah", "yep", "ok", "okay", "sure", "yes please")
    internal val NO = setOf("no", "nope", "no thanks", "leave it", "never mind")
    private val RELATIONS = setOf("partner", "wife", "husband", "mum", "mom", "dad", "flatmate", "sister", "brother")
    /** Never taken as part of a thing's name. */
    private val NEVER_A_NAME = setOf("not", "no", "maybe", "can't", "try", "this", "week")

    // The sentence patterns: every token ends with one space, and the sentence is given one at its end.
    private const val DAYS = "monday|tuesday|wednesday|thursday|friday|saturday|sunday|tomorrow"
    private const val LEAD = "(?:(?:oh|no|um|uh|ok|okay|well|actually|so) )*"
    private const val NOT_NOW =
        "(?:(?:not (?:today|tonight)|(?:i )?(?:couldn't|could not|can't|cannot) (?:make|do) it (?:today|tonight)) )"
    private const val JOIN = "(?:(?:but|and|all right|alright|okay|ok|so|then) )*"
    private const val TRY = "(?:(?:(?:let's|lets|i'll|we'll) )?(?:try )?(?:to )?(?:(?:make|do|keep|leave|move) it )?)"
    private const val WEEK =
        "(?:(?:(?:within|sometime|some time|later|for|in) )?this week |(?:later |sometime )?in the week |within the week )"
    private const val TAIL = "(?:(?:please|instead|then) )?"
    private val BED = Regex("^$LEAD(?:(?:i'm |im |i am )?(?:going|off|heading) (?:to|for) (?:bed|sleep) )(?:now )?$")
    private val BRING_BACK = Regex("^$LEAD(?:(?:can|could) you |please )?(?:bring back ([\\p{L}' ]+?)|bring ([\\p{L}' ]+?) back) (?:please )?$")
    private val DAY_SENTENCE = Regex("^$LEAD$NOT_NOW?(?:i mean )?$TRY?(?:on )?($DAYS) $TAIL$")

    private val NUMBER_WORDS =
        listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
    private const val NUMBER = "(?:[0-9]{1,2}(?::[0-9]{2})?|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve)"
    private const val TIME = "(?:(?:at )?$NUMBER ?(?:am|pm|o'clock) |at $NUMBER )"
    private const val DAY_PART = "(?:(?:next )?(?:$DAYS|today|tonight) (?:(?:morning|afternoon|evening|night) )?)"
    private const val FROM_NOW = "(?:in (?:half an hour|an hour|[0-9]{1,3} (?:minutes?|hours?)) )"
    private const val WHEN = "(?:$DAY_PART(?:$TIME)?|$TIME(?:(?:on )?$DAY_PART)?|$FROM_NOW)"
    private val WHEN_FINDER = Regex("\\b$WHEN")
    private val CLOCK = Regex("\\b(?:$TIME|$FROM_NOW)")
    private val MOVE_VERB = Regex("""\b(move|push|snooze|remind me)\b""")
    private val NEGATION = Regex("""\b(not|can't|cannot|couldn't|won't|didn't|don't)\b""")
    private val WHAT_CHANGED = Regex("""\bwhat (did you|have you|you) change|\bwhat (has )?changed\b""")
    private val BLOCKED = Regex("""^(?:please |just |can you )?(delete|remove|drop|send|email|text|message|pay)\b""")
    private val HEDGED_PAID =
        Regex("""\b((?:my )?[\p{L}]+) (?:may|might|probably|maybe|possibly) (?:have |has )?(?:already )?paid\b""")
    private val THINK_PAID = Regex("""\bi think ((?:my )?[\p{L}]+) (?:has |have )?(?:already )?paid\b""")
    private val NEW_NUMBER = Regex(
        """\b(one|two|three|four|five|six|seven|\d+) (days|times) now\b|\b(make it|change it to) (one|two|three|four|five|six|seven|\d+) (days?|times?)\b""",
    )
    private val UNSURE = Regex(
        """\b(not today|not tonight|some other day|another day|couldn't make it|could not make it|can't make it|maybe later|next week|not this week)\b""",
    )
    private val NEW_TASK = Regex("""^(?:and |also )*(?:i (?:also )?(?:need|have) to |add |also )((?:buy |get |call |order |book )?[\p{L}\p{N}' ]{2,60})$""")
    private fun newTask(said: String): String? = NEW_TASK.find(said)?.groupValues?.get(1)?.trim()
    private val DISH = Regex("""\b(soup|khichdi|curry|dinner|lunch|breakfast)\b""")
}
