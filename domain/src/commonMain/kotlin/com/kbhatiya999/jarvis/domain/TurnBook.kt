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
) {
    enum class Kind {
        /** Not today, this week. */
        WEEK,
        /** A day the person named. */
        DAY,
        WAITING_FOR,
        NEW_TASK,
        /** One question, when the sentence was unclear. */
        QUESTION,
        /** A message that changed nothing. */
        TOLD,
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
    )

    sealed interface Read {
        /** A new entry to write. */
        data class New(val turn: Turn) : Read

        /** A yes or no to the entry that was asking. */
        data class Answer(val turn: Turn, val yes: Boolean) : Read
    }

    /** What each thing is held to now: its newest applied "this week" or named day. */
    fun holds(turns: List<Turn>): Map<String, ItemMoment.Hold> = turns
        .filter { it.state == Turn.State.APPLIED && (it.kind == Turn.Kind.WEEK || it.kind == Turn.Kind.DAY) && it.untilIso != null }
        .sortedBy { it.atMs }
        .associate { it.thing to ItemMoment.Hold(it.untilIso!!, it.dayIso) }

    /** The newest message the person has not dealt with. */
    fun open(turns: List<Turn>): Turn? = turns.maxByOrNull { it.atMs }?.takeIf { !it.seen && it.state != Turn.State.UNDONE }

    fun isWhatChanged(words: String): Boolean = WHAT_CHANGED.containsMatchIn(clean(words))

    /** "What did you change?" for [todayTurns], the entries of the last day. */
    fun whatChanged(todayTurns: List<Turn>): String {
        val lines = todayTurns.filter { it.state == Turn.State.APPLIED }.sortedBy { it.atMs }.mapNotNull { t ->
            when (t.kind) {
                Turn.Kind.WEEK -> "${t.name} stays for this week"
                Turn.Kind.DAY -> "${t.name} is for ${weekdayName(t.dayIso.orEmpty())}"
                Turn.Kind.WAITING_FOR -> "noted that you are waiting for ${t.detail}"
                Turn.Kind.NEW_TASK -> "added \"${t.detail}\" to To sort"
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
            Turn(id, nowMs, about.thing.orEmpty(), kind, state, reply, name = shortName(about.title, about.sensitive))
        if (WHAT_CHANGED.containsMatchIn(said)) {
            return Read.New(turn(Turn.Kind.TOLD, whatChanged(turns.filter { nowMs - it.atMs < DAY_MS })))
        }
        val thing = about.thing ?: return null
        val asking = open(turns)?.takeIf { it.thing == thing && it.state == Turn.State.ASKING }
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

        val day = namedDay(said, about)
        if (day != null) {
            if (about.isProtected) return Read.New(turn(Turn.Kind.TOLD, PROTECTED_REPLY))
            val until = maxOf(day, sundayOf(about.todayIso))
            val name = shortName(about.title, about.sensitive)
            return Read.New(
                turn(Turn.Kind.DAY, "Okay, $name on ${weekdayName(day)}." + ringLine(about)).copy(untilIso = until, dayIso = day),
            )
        }
        if (isThisWeek(said)) return week(about, ::turn)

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

    private fun week(about: About, turn: (Turn.Kind, String, Turn.State) -> Turn): Read {
        if (about.isProtected) return Read.New(turn(Turn.Kind.TOLD, PROTECTED_REPLY, Turn.State.APPLIED))
        val name = shortName(about.title, about.sensitive)
        return Read.New(
            turn(Turn.Kind.WEEK, "Okay, $name stays for this week." + ringLine(about), Turn.State.APPLIED)
                .copy(untilIso = sundayOf(about.todayIso)),
        )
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

    private fun isThisWeek(said: String): Boolean {
        if (!THIS_WEEK.containsMatchIn(said) || NOT_THIS_WEEK.containsMatchIn(said)) return false
        val rest = said.replace(THIS_WEEK, " ").split(' ').filter { it.isNotEmpty() }
        // a bare "this week" is an answer; otherwise the sentence must be about putting it off
        return rest.all { it in FILLER } || PUT_OFF.containsMatchIn(said)
    }

    /** The one weekday (or tomorrow) the sentence names for this thing, as a date; null when it says more, less or "not Thursday". */
    private fun namedDay(said: String, about: About): String? {
        val days = DAY_WORD.findAll(said).map { it.value }.toList()
        if (days.size != 1) return null
        val day = days.single()
        if (Regex("""\bnot (on )?$day\b""").containsMatchIn(said)) return null
        val titleWords = clean(about.title).split(' ').toSet()
        val rest = said.split(' ').filter { it.isNotEmpty() && it != day && it !in FILLER && it !in titleWords }
        if (rest.isNotEmpty() && !PUT_OFF.containsMatchIn(said)) return null
        if (rest.size > MAX_EXTRA_WORDS) return null
        if (day == "tomorrow") return plusDays(about.todayIso, 1)
        val target = WEEKDAYS.indexOf(day)
        val ahead = (target - weekday(about.todayIso) + 7) % 7
        return plusDays(about.todayIso, if (ahead == 0) 7 else ahead)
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
        .replace(Regex("""[^\p{L}\p{N}' ]+"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    private const val DAY_MS = 86_400_000L
    private const val MAX_EXTRA_WORDS = 8
    private const val UNLOCK_REPLY =
        "I saved that. Deleting, sending and paying wait for you to unlock and tap. Nothing has changed."
    private const val PROTECTED_REPLY =
        "I saved that. This has a date, money or health in it, so it stays on screen as it is."

    private val WEEKDAYS = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    private val DAY_WORD = Regex("""\b(monday|tuesday|wednesday|thursday|friday|saturday|sunday|tomorrow)\b""")
    private val YES = setOf("yes", "yeah", "yep", "ok", "okay", "sure", "yes please")
    private val NO = setOf("no", "nope", "no thanks", "leave it", "never mind")
    private val RELATIONS = setOf("partner", "wife", "husband", "mum", "mom", "dad", "flatmate", "sister", "brother")
    private val FILLER = setOf(
        "no", "not", "today", "tonight", "make", "it", "that", "this", "on", "for", "let's", "lets", "do", "move", "to",
        "instead", "actually", "i", "mean", "meant", "try", "the", "but", "and", "oh", "um", "uh", "okay", "ok", "yes",
        "please", "maybe", "then", "a", "week", "all", "right", "alright", "so", "we'll", "i'll", "can", "will",
    )
    private val WHAT_CHANGED = Regex("""\bwhat (did you|have you|you) change|\bwhat (has )?changed\b""")
    private val BLOCKED = Regex("""^(?:please |just |can you )?(delete|remove|drop|send|email|text|message|pay)\b""")
    private val HEDGED_PAID =
        Regex("""\b((?:my )?[\p{L}]+) (?:may|might|probably|maybe|possibly) (?:have |has )?(?:already )?paid\b""")
    private val THINK_PAID = Regex("""\bi think ((?:my )?[\p{L}]+) (?:has |have )?(?:already )?paid\b""")
    private val NEW_NUMBER = Regex(
        """\b(one|two|three|four|five|six|seven|\d+) (days|times) now\b|\b(make it|change it to) (one|two|three|four|five|six|seven|\d+) (days?|times?)\b""",
    )
    private val THIS_WEEK = Regex("""\b(within this week|in the week|later in the week|later this week|this week)\b""")
    private val NOT_THIS_WEEK = Regex(
        """\b(not|can't|cannot|couldn't|won't|didn't)\b(?:(?!\b(?:today|tonight|but|let|let's|try)\b).){0,25}\bthis week\b""",
    )
    private val PUT_OFF = Regex(
        """\b(not today|not tonight|not now|couldn't|could not|can't|cannot|let's|lets|try|leave it|keep it|sometime|some time|later|maybe|do it|make it|move it|push)\b""",
    )
    private val UNSURE = Regex(
        """\b(not today|not tonight|some other day|another day|couldn't make it|could not make it|can't make it|maybe later|next week|not this week)\b""",
    )
    private val NEW_TASK = Regex("""^(?:and |also )*(?:i (?:also )?(?:need|have) to |add |also )((?:buy |get |call |order |book )?[\p{L}\p{N}' ]{2,60})$""")
    private fun newTask(said: String): String? = NEW_TASK.find(said)?.groupValues?.get(1)?.trim()
    private val DISH = Regex("""\b(soup|khichdi|curry|dinner|lunch|breakfast)\b""")
}
