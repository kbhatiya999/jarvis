package com.kbhatiya999.jarvis.domain

/**
 * T29: Single pure finder for "What's pending?" (English and Hinglish, spoken and typed)
 * built over [NowPicker] rules.
 *
 * Returns up to three things that will hurt if missed (money, this week's work deadlines,
 * promises — never ordinary chores), then asks "Want the rest?" when anything else remains.
 * Output is plain words with no counts or item codes. On a weekend evening (Sat/Sun from 17:00
 * or weekend day-mode evening), office deadlines are suppressed unless due Monday morning.
 */
object PendingFinder {
    const val TOP_LIMIT = 3
    const val WEEK_MS = 7 * 86_400_000L
    const val WEEKEND_EVENING_START_MIN = 17 * 60
    const val MONDAY_MORNING_END_MIN = 12 * 60
    const val WANT_THE_REST = "Want the rest?"
    const val PRIVATE_LABEL = "a private item"
    const val ALL_PRIVATE_LINE = "Something private is pending."

    enum class Category(val priority: Int) {
        MONEY(0),
        WORK_DEADLINE(1),
        PROMISE(2),
        OTHER(3),
        CHORE(4),
    }

    data class LocalDayTime(val epochDay: Long, val isoDow: Int, val minOfDay: Int)

    data class Candidate(
        val deadline: NowPicker.DeadlineInput,
        val home: String? = null,
        val isBill: Boolean = false,
    )

    data class Item(
        val id: String,
        val title: String,
        val dueMs: Long?,
        val hard: Boolean,
        val visibility: String,
        val category: Category,
        val isOfficeDeadline: Boolean,
    )

    data class Result(
        val top: List<Item>,
        val rest: List<Item>,
    ) {
        val hasMore: Boolean get() = rest.isNotEmpty()
    }

    data class FormattedAnswer(
        val text: String,
        val unmaskedText: String,
        val redactedForSpeech: Boolean,
    )

    /** True for English or Hinglish "what's pending?" queries (spoken or typed). */
    fun isPendingQuery(text: String): Boolean {
        val clean = normalizeQuery(text)
        if (clean.length < 4) return false
        return PENDING_PATTERNS.any { it.matches(clean) }
    }

    /** True for English or Hinglish follow-ups asking for the rest of pending items. */
    fun isRestQuery(text: String): Boolean {
        val clean = normalizeQuery(text)
        if (clean.length < 4) return false
        return REST_PATTERNS.any { it.matches(clean) }
    }

    /** True on Saturday/Sunday (or explicit weekend mode) from 17:00 onward. */
    fun isWeekendEvening(now: LocalDayTime, isWeekendMode: Boolean = false): Boolean =
        (now.isoDow == 6 || now.isoDow == 7 || isWeekendMode) && now.minOfDay >= WEEKEND_EVENING_START_MIN

    /** True when [due] falls on the coming Monday morning (before noon). */
    fun isDueMondayMorning(due: LocalDayTime, now: LocalDayTime): Boolean {
        val dayDiff = due.epochDay - now.epochDay
        return due.isoDow == 1 && due.minOfDay < MONDAY_MORNING_END_MIN && dayDiff in 1L..2L
    }

    /**
     * Classifies a candidate into money, work deadline, promise, chore, or other,
     * and reports whether it is an office/work deadline eligible for weekend-evening suppression.
     */
    fun classify(candidate: Candidate, nowMs: Long): Pair<Category, Boolean> {
        val d = candidate.deadline
        val title = d.title.trim()
        val home = candidate.home.orEmpty().trim()
        val dueWithinWeek = d.dueMs != null && d.dueMs <= nowMs + WEEK_MS

        val officeCue = isOfficeText(title) || isOfficeHome(home)
        // 145/29.1 work money and work promises are office items too, so weekend evenings leave them out
        if (candidate.isBill || isMoney(title)) return Category.MONEY to officeCue
        if (isPromise(title)) return Category.PROMISE to officeCue
        if (officeCue) return Category.WORK_DEADLINE to true

        if (isChore(title) && !d.hard) return Category.CHORE to false

        if (d.hard && (dueWithinWeek || d.horizon == "today" || d.horizon == "week" || d.dueMs == null)) {
            return Category.WORK_DEADLINE to false
        }
        if (dueWithinWeek && (d.horizon == "today" || d.horizon == "week" || d.urgency >= 2)) {
            return Category.WORK_DEADLINE to false
        }
        return Category.OTHER to false
    }

    fun select(
        candidates: List<Candidate>,
        hiddenIds: Set<String>,
        nowMs: Long,
        nowLocal: LocalDayTime,
        isWeekendMode: Boolean = false,
        toLocalDayTime: (Long) -> LocalDayTime,
    ): Result {
        val quietWeekendEvening = isWeekendEvening(nowLocal, isWeekendMode)

        val eligible = candidates.asSequence()
            .filter { it.deadline.id !in hiddenIds }
            .filter { it.deadline.horizon != "future" }
            .filterNot { NowPicker.isStaleUndatedNudge(it.deadline, nowMs) }
            .map { c ->
                val (cat, isOffice) = classify(c, nowMs)
                c to Item(
                    id = c.deadline.id,
                    title = c.deadline.title,
                    dueMs = c.deadline.dueMs,
                    hard = c.deadline.hard,
                    visibility = c.deadline.visibility,
                    category = cat,
                    isOfficeDeadline = isOffice,
                )
            }
            .filter { (_, item) ->
                if (!quietWeekendEvening || !item.isOfficeDeadline) {
                    true
                } else {
                    val due = item.dueMs
                    due != null && isDueMondayMorning(toLocalDayTime(due), nowLocal)
                }
            }
            .sortedWith(
                compareBy<Pair<Candidate, Item>> { it.second.category.priority }
                    .thenByDescending { it.first.deadline.slipping }
                    .thenByDescending { it.first.deadline.urgency >= NowPicker.MAX_URGENCY }
                    .thenByDescending { it.first.deadline.horizon == "today" }
                    .thenByDescending { it.first.deadline.urgency }
                    .thenByDescending { it.first.deadline.hard }
                    .thenByDescending { it.first.deadline.criticality }
                    .thenBy { it.first.deadline.dueMs ?: Long.MAX_VALUE }
                    .thenBy { it.second.title.lowercase() },
            )
            .map { it.second }
            .toList()

        val highStakes = eligible.filter {
            it.category == Category.MONEY ||
                it.category == Category.WORK_DEADLINE ||
                it.category == Category.PROMISE
        }
        val top = highStakes.take(TOP_LIMIT)
        val topIds = top.mapTo(HashSet()) { it.id }
        val rest = eligible.filterNot { it.id in topIds }
        return Result(top = top, rest = rest)
    }

    /** Strips inline item codes like `[TASK-12]` or `TASK-12:` for plain spoken/typed words. */
    fun cleanTitle(raw: String): String = raw
        .replace(CODE_PREFIX, "")
        .replace(CODE_BRACKET, "")
        .replace(Regex("""\s+"""), " ")
        .trim()

    /**
     * Formats [result] in plain words with no counts.
     * When [forSpeech] is true, enforces [PrivacyPolicy] so private items, amounts, and health
     * topics are never spoken aloud when forbidden.
     */
    fun format(
        result: Result,
        showRest: Boolean = false,
        forSpeech: Boolean = false,
        headphones: Boolean = false,
    ): FormattedAnswer {
        val items = if (showRest) result.rest else result.top
        if (items.isEmpty()) {
            val line = when {
                showRest -> "Nothing else is pending."
                result.hasMore -> "Nothing urgent is pending. $WANT_THE_REST"
                else -> "Nothing is pending right now."
            }
            return FormattedAnswer(text = line, unmaskedText = line, redactedForSpeech = false)
        }

        val suffix = if (!showRest && result.hasMore) " $WANT_THE_REST" else ""
        val rawTitles = items.map { cleanTitle(it.title).ifBlank { "Untitled item" } }
        val unmaskedText = joinPlain(rawTitles) + "." + suffix

        if (!forSpeech) {
            return FormattedAnswer(text = unmaskedText, unmaskedText = unmaskedText, redactedForSpeech = false)
        }

        var redacted = false
        val spokenParts = ArrayList<String>(items.size)
        var addedPrivate = false
        for (item in items) {
            val title = cleanTitle(item.title).ifBlank { "Untitled item" }
            val isPrivate = PrivacyPolicy.isPrivateVisibility(item.visibility)
            val blocked = PrivacyPolicy.neverSpeakAloud(title) ||
                !PrivacyPolicy.canSpeakAloud(isPrivate, headphones, title)
            if (blocked) {
                redacted = true
                if (!addedPrivate) {
                    spokenParts += PRIVATE_LABEL
                    addedPrivate = true
                }
            } else {
                spokenParts += title
            }
        }

        val spokenText = if (redacted && spokenParts.size == 1 && spokenParts[0] == PRIVATE_LABEL) {
            "$ALL_PRIVATE_LINE$suffix"
        } else {
            joinPlain(spokenParts) + "." + suffix
        }

        return FormattedAnswer(
            text = spokenText,
            unmaskedText = unmaskedText,
            redactedForSpeech = redacted,
        )
    }

    private fun joinPlain(parts: List<String>): String = when (parts.size) {
        0 -> ""
        1 -> parts[0]
        2 -> "${parts[0]}, and ${parts[1]}"
        else -> parts.dropLast(1).joinToString(", ") + ", and ${parts.last()}"
    }

    private fun normalizeQuery(text: String): String = text
        .trim()
        .lowercase()
        .replace('\u2019', '\'')
        .trimEnd('?', '.', '!', ',', ' ')
        .replace(Regex("""\s+"""), " ")

    private fun isMoney(text: String): Boolean =
        PrivacyPolicy.hasAmount(text) || MONEY_WORDS.containsMatchIn(text)

    private fun isPromise(text: String): Boolean =
        PROMISE_WORDS.containsMatchIn(text)

    private fun isOfficeText(text: String): Boolean =
        OFFICE_WORDS.containsMatchIn(text)

    private fun isOfficeHome(home: String): Boolean =
        home.isNotEmpty() && OFFICE_HOME_WORDS.containsMatchIn(home)

    private fun isChore(text: String): Boolean =
        CHORE_WORDS.containsMatchIn(text)

    private val CODE_PREFIX = Regex("""^\s*(?:TASK|PROJECT|ROUTINE|APPOINTMENT|NOTE)-\d+\s*[:—\-]\s*""", RegexOption.IGNORE_CASE)
    private val CODE_BRACKET = Regex("""\s*\[(?:TASK|PROJECT|ROUTINE|APPOINTMENT|NOTE)-\d+\]\s*""", RegexOption.IGNORE_CASE)

    private val MONEY_WORDS = Regex(
        """(?i)\b(?:bill|bills|invoice|emi|rent|tax|taxes|tds|gst|insurance|premium|payment|pay|paid|loan|fee|fees|salary|payroll|electricity|broadband|wifi\s*bill|recharge|credit\s*card|debit\s*card|bank|upi|neft|rtgs|imps|refund|debt|overdraft|owe|owed|paisa|paise|rupee|rupees|kiraya|bijli|kharcha)\b""",
    )

    private val PROMISE_WORDS = Regex(
        """(?i)\b(?:promise|promised|commit|committed|call\s+back|callback|promised\s+call|revert|follow\s*up|reply\s+to|respond\s+to|return\s+to|give\s+back|send\s+to|deliver\s+to|birthday|anniversary|wish\s+\w+|wada|vaada|dena\s+hai|bhejna\s+hai|call\s+karna\s+hai)\b""",
    )

    private val OFFICE_WORDS = Regex(
        """(?i)\b(?:office|work|client|boss|manager|lead|director|vp|ceo|standup|stand-up|sprint|jira|ticket|pr|pull\s*request|deploy|deployment|release|launch|deck|slides?|presentation|report|proposal|spec|rfc|audit|roadmap|stakeholder|quarterly|q[1-4]|kpi|okr|sync|demo|meeting|deadline|submit|submission|office\s+cab|commute|timesheet|appraisal)\b""",
    )

    private val OFFICE_HOME_WORDS = Regex(
        """(?i)\b(?:office|work|job|career|client|company|team|engineering|product|management)\b""",
    )

    private val CHORE_WORDS = Regex(
        """(?i)\b(?:laundry|dishes|wash|clean|cleaning|sweep|mop|dust|vacuum|grocer(?:y|ies)|shop|shopping|milk|bread|veggies|vegetables|cook|cooking|dinner|lunch|breakfast|water\s+plants?|trash|garbage|tidy|organi[sz]e|fold\s+clothes|iron|ironing|jhadu|pocha|bartan|kapde|safai|sabzi|doodh)\b""",
    )

    private val PENDING_PATTERNS = listOf(
        Regex("""^(?:tell me |show me |show |check |list |give me )?(?:what(?:'s| is| all is| are)?|anything)\s+(?:pending|due|left|outstanding|overdue)(?:\s+(?:today|now|this week|for me|right now|on my plate))?$"""),
        Regex("""^(?:what do i have|what have i got)\s+(?:pending|due|left)(?:\s+(?:today|now|this week|right now))?$"""),
        Regex("""^(?:what am i forgetting|what(?:'s| is) important|what needs doing|what will hurt if missed|what hurts if missed)(?:\s+(?:today|now|this week|right now))?$"""),
        Regex("""^(?:pending|pending items|pending tasks|pending list|show pending|list pending|check pending)$"""),
        Regex("""^(?:aaj |is hafte |abhi )?(?:kya|kuch)\s+(?:pending|baaki|baki|bacha|reh gaya|zaroori)(?:\s+hai)?(?:\s+kya)?$"""),
        Regex("""^(?:pending|baaki|baki|bacha|zaroori)\s+kya\s+hai$"""),
        Regex("""^(?:kya\s+bhool\s+(?:raha\s+hoon|rahi\s+hoon|raha\s+hu|rahi\s+hu|gaya|gayi)(?:\s+hoon|\s+hu)?)$"""),
    )

    private val REST_PATTERNS = listOf(
        Regex("""^(?:want|show|give me|tell me|read|see)\s+the\s+rest$"""),
        Regex("""^(?:the\s+)?rest(?:\s+of\s+(?:it|them|pending|the\s+list))?$"""),
        Regex("""^(?:show\s+rest|what\s+else\s+is\s+pending|anything\s+else\s+pending)$"""),
        Regex("""^(?:baaki|baki)\s+(?:sab|dikhao|batao|kya\s+hai)$"""),
        Regex("""^(?:aur\s+kya\s+(?:pending|baaki|baki|bacha)(?:\s+hai)?)$"""),
    )
}
