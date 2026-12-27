package com.kbhatiya999.jarvis.domain

/**
 * 145/40.145 Pure rule for when an item's moment has passed (docs/design-v2/29-when-a-moment-passes.md, slices 1 & 2).
 *
 * One function shared by screens, greetings, reminder cards, alarms, retries, and coach context.
 * Stored data is never rewritten: callers evaluate on read.
 *
 * Depends only on Kotlin stdlib (iOS-safe, zero Android/Java APIs).
 */
object ItemMoment {
    /** Default hour (0..23) when the previous day ends (3 am). */
    const val DEFAULT_DAY_END_HOUR = 3

    /** Mealtime cutoffs (local hour 0..23) after which a non-owed meal has passed. */
    const val BREAKFAST_END_HOUR = 11
    const val LUNCH_END_HOUR = 16
    const val DINNER_END_HOUR = 23

    enum class State {
        /** Still current or upcoming (undated tasks, current-day items, and pending alarms set before 3 am). */
        LIVE,
        /** Firm/owed item, money, form, renewal, legal obligation, or medicine past its day: stays visible and may say overdue. */
        OWED,
        /** Soft/chosen date whose day has ended: leaves cards, greeting, retries and coach context; stays on To do without "Overdue". */
        QUIET,
        /** Moment-only item (meal, gym, class, wish-luck) whose moment has passed: gone from screens, reminders, retries and coach context. */
        PASSED,
    }

    data class Item(
        val title: String,
        /** Local calendar date (`YYYY-MM-DD`) of the due time or reminder time; null when undated. */
        val itemDateIso: String? = null,
        /** Optional local hour (0..23) of the due time or reminder time. */
        val itemHour: Int? = null,
        /** True when the deadline is firm (`due_kind == "hard"`). */
        val isFirm: Boolean = false,
        /** True when marked as a bill (`is_bill == true`). */
        val isBill: Boolean = false,
        /** True when this is a pending alarm still ahead (or firing on time), so a time set before 3 am still rings. */
        val isFuturePendingAlarm: Boolean = false,
        /** True when this is a fixed `:Appointment`. */
        val isAppointment: Boolean = false,
        /** Optional extra hint text (for example a linked item's title when evaluating a reminder). */
        val textHint: String = "",
        /** True for a standalone typed reminder (`aboutId == null`): unsure day-old ones stay on Still-to-do without "Overdue" or speech. */
        val isTypedReminder: Boolean = false,
        /** 148/3.1 What the person said about when ([TurnBook.holds]). Ignored for protected items. */
        val hold: Hold? = null,
        /** 148/8.2 The exact due or ring time, when known. */
        val itemAtMs: Long? = null,
    )

    /** 148/3.1 "Not today, this week": off the card and the voice, still listed, never overdue. On [dayIso] it is back for that day. */
    data class Hold(
        /** Last day of the hold; after it the item is judged by its own date again. */
        val untilIso: String,
        /** The day the person named, if any. */
        val dayIso: String? = null,
        /** 148/4.1 Set when the person said done: nothing more is asked about it until [untilIso] has ended. */
        val doneAtMs: Long? = null,
        /**
         * 148/8.2 When the person let an old thing go: what had rung or was due by then is off the cards and the voice. It stays
         * listed. Anything undated or timed later is judged as usual.
         */
        val letGoAtMs: Long? = null,
    ) {
        val letGo: Boolean get() = letGoAtMs != null
    }

    /** 148/4.1 The day the person ended by saying they were going to bed, and when they said it. */
    data class BedMark(val dayIso: String, val atMs: Long)

    /** [Decision.reason] of a held item. */
    const val HELD_REASON = "held"

    /** [Decision.reason] of an item the person said is done. */
    const val DONE_REASON = "done"

    data class Now(
        /** Local calendar date (`YYYY-MM-DD`). */
        val dateIso: String,
        /** Local hour (0..23). */
        val hour: Int,
        /** Local minute (0..59). */
        val minute: Int = 0,
        /** Hour (0..23) when the previous day ends. */
        val dayEndHour: Int = DEFAULT_DAY_END_HOUR,
        /** Optional effective day (`YYYY-MM-DD`) that the person already ended by saying they are going to bed. */
        val bedEndedDayIso: String? = null,
    )

    data class Decision(
        val state: State,
        val showOnCard: Boolean,
        val showOnTodoList: Boolean,
        val showOnReminderCard: Boolean,
        val countInGreeting: Boolean,
        val allowSpeechAndContext: Boolean,
        val allowOverdueLabel: Boolean,
        val isDueToday: Boolean,
        val reason: String,
    )

    /**
     * Evaluate whether [item] is [State.LIVE], [State.OWED], [State.QUIET], or [State.PASSED] at [now].
     *
     * Rules:
     * - A pending alarm set for a time still ahead (or firing on time), including before [Now.dayEndHour], stays [State.LIVE].
     * - Undated items stay [State.LIVE] and are never marked due today or overdue.
     * - Money, bills, forms, renewals, legal obligations, firm deadlines, fixed appointments, and medicine are NEVER
     *   let go by guesswork: they stay [State.LIVE] during their day and [State.OWED] after it.
     * - A meal (breakfast, lunch, dinner, soup, etc.) ends with its mealtime (or after midnight) and becomes [State.PASSED].
     * - A day ends at [Now.dayEndHour] (default 3 am) or when [Now.bedEndedDayIso] marks that effective day ended.
     * - Other moment-only items (gym, workout, class, wish luck) become [State.PASSED] after their day ends.
     * - Anything else with a soft/chosen date becomes [State.QUIET] after its day ends: off the card, off the reminder
     *   card, out of greeting/retries/coach context, still listed on To do without "Overdue".
     */
    fun evaluate(item: Item, now: Now): Decision {
        if (item.isFuturePendingAlarm) {
            return LIVE_TIMED
        }

        val currentEffectiveDay = effectiveDayIso(now.dateIso, now.hour, now.dayEndHour)
        val hold = item.hold
        val letGoAt = hold?.letGoAtMs
        if (letGoAt != null && item.itemDateIso != null && !isProtected(item) &&
            (item.itemAtMs?.let { it <= letGoAt } ?: (item.itemDateIso <= hold.untilIso))
        ) {
            return Decision(
                state = State.QUIET,
                showOnCard = false,
                showOnTodoList = true,
                showOnReminderCard = false,
                countInGreeting = false,
                allowSpeechAndContext = false,
                allowOverdueLabel = false,
                isDueToday = false,
                reason = HELD_REASON,
            )
        }
        // a hold ends after its last day; a put-off leaves an item dated later than that alone, a done does not
        if (hold != null && !hold.letGo && currentEffectiveDay <= hold.untilIso && !isProtected(item) &&
            (hold.doneAtMs != null || item.itemDateIso == null || item.itemDateIso <= hold.untilIso)
        ) {
            val done = hold.doneAtMs != null
            val picked = !done && hold.dayIso == currentEffectiveDay
            return Decision(
                state = if (picked) State.LIVE else State.QUIET,
                showOnCard = picked,
                showOnTodoList = true,
                showOnReminderCard = picked || (!done && item.isTypedReminder),
                countInGreeting = picked,
                allowSpeechAndContext = picked,
                allowOverdueLabel = false,
                isDueToday = picked,
                reason = if (done) DONE_REASON else if (picked) "named day" else HELD_REASON,
            )
        }

        val itemDate = item.itemDateIso?.trim()?.takeIf { it.length == 10 }
            ?: return LIVE_UNDATED

        val itemEffectiveDay = if (item.itemHour != null && item.itemHour < now.dayEndHour) {
            previousDayIso(itemDate)
        } else {
            itemDate
        }
        val dayEndedByClock = itemEffectiveDay < currentEffectiveDay
        val dayEndedByBed = now.bedEndedDayIso != null && itemEffectiveDay <= now.bedEndedDayIso
        val dayEnded = dayEndedByClock || dayEndedByBed

        val hay = buildString {
            append(item.title)
            if (item.textHint.isNotBlank()) {
                append(' ')
                append(item.textHint)
            }
        }.lowercase()

        // Money, medicine, forms/renewals, firm deadlines, and appointments are never dropped by guesswork.
        val protectedReason = protectedReason(item, hay)
        if (protectedReason != null) {
            // 148/4.1 going to bed makes nothing overdue: only the clock does
            return if (dayEndedByClock) {
                Decision(
                    state = State.OWED,
                    showOnCard = true,
                    showOnTodoList = true,
                    showOnReminderCard = true,
                    countInGreeting = true,
                    allowSpeechAndContext = true,
                    allowOverdueLabel = true,
                    isDueToday = false,
                    reason = "$protectedReason still owed",
                )
            } else {
                Decision(
                    state = State.LIVE,
                    showOnCard = true,
                    showOnTodoList = true,
                    showOnReminderCard = true,
                    countInGreeting = true,
                    allowSpeechAndContext = true,
                    allowOverdueLabel = false,
                    isDueToday = itemEffectiveDay == currentEffectiveDay,
                    reason = "$protectedReason live",
                )
            }
        }

        // Meals end with their mealtime (and always after midnight on the next calendar date).
        val meal = detectMeal(item.title, item.textHint)
        if (meal != null && isMealEnded(meal, itemDate, now)) {
            return Decision(
                state = State.PASSED,
                showOnCard = false,
                showOnTodoList = false,
                showOnReminderCard = false,
                countInGreeting = false,
                allowSpeechAndContext = false,
                allowOverdueLabel = false,
                isDueToday = false,
                reason = "${meal.label} ended",
            )
        }

        if (!dayEnded) {
            return Decision(
                state = State.LIVE,
                showOnCard = true,
                showOnTodoList = true,
                showOnReminderCard = true,
                countInGreeting = true,
                allowSpeechAndContext = true,
                allowOverdueLabel = false,
                isDueToday = itemEffectiveDay == currentEffectiveDay,
                reason = if (itemEffectiveDay == currentEffectiveDay) "still today" else "ahead",
            )
        }

        if (OTHER_MOMENT_RE.containsMatchIn(hay)) {
            return Decision(
                state = State.PASSED,
                showOnCard = false,
                showOnTodoList = false,
                showOnReminderCard = false,
                countInGreeting = false,
                allowSpeechAndContext = false,
                allowOverdueLabel = false,
                isDueToday = false,
                reason = "moment passed",
            )
        }

        // Soft or unsure chosen date after its day ends: leaves cards/voice quietly, stays on To do (and Still-to-do for typed reminders) without "Overdue".
        return Decision(
            state = State.QUIET,
            showOnCard = false,
            showOnTodoList = true,
            showOnReminderCard = item.isTypedReminder,
            countInGreeting = false,
            allowSpeechAndContext = false,
            allowOverdueLabel = false,
            isDueToday = false,
            reason = if (dayEndedByBed) "day ended for bed" else "chosen date passed",
        )
    }

    /** 148/3.1 Money, medicine, firm dates and appointments: words alone never take these off the screen. */
    fun isProtected(item: Item): Boolean {
        val hay = (if (item.textHint.isBlank()) item.title else "${item.title} ${item.textHint}").lowercase()
        // 148/8.2 any amount, and the usual words for an appointment
        return protectedReason(item, hay) != null || PrivacyPolicy.hasAmount(hay) || APPOINTMENT_WORDS_RE.containsMatchIn(hay)
    }

    /** Action button labels for a Next card, keeping the same underlying actions named for what the item is (148/1.2). */
    data class CardLabels(
        val done: String = "Done",
        val later: String = "Not now",
        val drop: String = "Drop",
        val dropLocal: String = "Not needed",
        val dropPrompt: String = "Drop this for good?",
        val dropConfirm: String = "Yes, drop it",
        val isMeal: Boolean = false,
    )

    /** Choose plain button names for a Next card without changing the underlying actions (148/1.2). */
    fun cardLabels(
        title: String,
        isBill: Boolean = false,
        textHint: String = "",
        isFirm: Boolean = false,
        isAppointment: Boolean = false,
    ): CardLabels {
        val cleanTitle = title.trim().lowercase()
        val hay = buildString {
            append(title)
            if (textHint.isNotBlank()) {
                append(' ')
                append(textHint)
            }
        }.lowercase()
        if (isBill || PAY_BILL_CARD_RE.containsMatchIn(cleanTitle)) {
            return CardLabels(done = "Paid")
        }
        val isProtected = protectedReason(
            Item(title = title, isFirm = isFirm, isBill = isBill, isAppointment = isAppointment, textHint = textHint),
            hay,
        ) != null
        if (!isProtected && detectMeal(title, textHint) != null) {
            return CardLabels(
                done = "Made it",
                later = "Another day",
                drop = "Not making it",
                dropLocal = "Not making it",
                isMeal = true,
            )
        }
        return CardLabels()
    }

    /** Greeting for local [hour] (0..23). Never says "Morning." at night or before 5 am. */
    fun greeting(hour: Int, dayEndHour: Int = DEFAULT_DAY_END_HOUR): String {
        val h = hour.coerceIn(0, 23)
        return when {
            h < dayEndHour -> "Late one."
            h < 5 -> "Late night."
            h < 12 -> "Morning."
            h < 17 -> "Afternoon."
            else -> "Evening."
        }
    }

    /** The effective local day (`YYYY-MM-DD`): hours before [dayEndHour] still belong to the previous calendar day. */
    fun effectiveDayIso(dateIso: String, hour: Int, dayEndHour: Int = DEFAULT_DAY_END_HOUR): String =
        if (hour < dayEndHour) previousDayIso(dateIso) else dateIso

    /** Gregorian previous calendar date for `YYYY-MM-DD`. */
    fun previousDayIso(dateIso: String): String {
        val parts = dateIso.split('-')
        if (parts.size != 3) return dateIso
        var y = parts[0].toIntOrNull() ?: return dateIso
        var m = parts[1].toIntOrNull() ?: return dateIso
        var d = parts[2].toIntOrNull() ?: return dateIso
        if (m !in 1..12 || d !in 1..31) return dateIso
        if (d > 1) {
            d -= 1
        } else {
            m -= 1
            if (m < 1) {
                m = 12
                y -= 1
            }
            d = daysInMonth(y, m)
        }
        return "${y.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
    }

    private fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if ((year % 4 == 0 && year % 100 != 0) || year % 400 == 0) 29 else 28
        else -> 30
    }

    private fun protectedReason(item: Item, hay: String): String? = when {
        item.isBill -> "bill"
        item.isFirm -> "firm date"
        item.isAppointment -> "appointment"
        Containment.isMedicineOrHealth(hay) || EXTRA_MEDICINE_RE.containsMatchIn(hay) || MEAL_DOSE_RE.containsMatchIn(hay) -> "medicine"
        BillFollowUp.isBillWords(hay) || EXTRA_MONEY_RE.containsMatchIn(hay) -> "bill"
        Containment.isMoneyOrLegal(hay) -> "money or legal"
        Containment.isFormOrExpiry(hay) -> "form or expiry"
        else -> null
    }

    private enum class Meal(val label: String, val endHour: Int) {
        BREAKFAST("breakfast", BREAKFAST_END_HOUR),
        LUNCH("lunch", LUNCH_END_HOUR),
        DINNER("dinner", DINNER_END_HOUR),
    }

    private fun detectMeal(title: String, textHint: String = ""): Meal? {
        val cleanTitle = title.trim().lowercase()
        val cleanHint = textHint.trim().lowercase()
        val combined = if (cleanHint.isEmpty()) cleanTitle else "$cleanTitle $cleanHint"
        if (SOCIAL_MEAL_RE.containsMatchIn(combined)) return null
        return detectSingleMeal(cleanTitle) ?: cleanHint.takeIf { it.isNotEmpty() }?.let(::detectSingleMeal)
    }

    private fun detectSingleMeal(clean: String): Meal? = when {
        EXPLICIT_BREAKFAST_RE.containsMatchIn(clean) -> Meal.BREAKFAST
        EXPLICIT_LUNCH_RE.containsMatchIn(clean) -> Meal.LUNCH
        EXPLICIT_DINNER_RE.containsMatchIn(clean) -> Meal.DINNER
        else -> null
    }

    private fun isMealEnded(meal: Meal, itemDateIso: String, now: Now): Boolean =
        when {
            itemDateIso < now.dateIso -> true
            itemDateIso == now.dateIso -> now.hour >= meal.endHour || (now.bedEndedDayIso != null && itemDateIso <= now.bedEndedDayIso)
            else -> false
        }

    private val LIVE_UNDATED = Decision(
        state = State.LIVE,
        showOnCard = true,
        showOnTodoList = true,
        showOnReminderCard = true,
        countInGreeting = false,
        allowSpeechAndContext = true,
        allowOverdueLabel = false,
        isDueToday = false,
        reason = "undated",
    )

    private val LIVE_TIMED = Decision(
        state = State.LIVE,
        showOnCard = true,
        showOnTodoList = true,
        showOnReminderCard = true,
        countInGreeting = true,
        allowSpeechAndContext = true,
        allowOverdueLabel = false,
        isDueToday = true,
        reason = "pending alarm",
    )

    private val EXTRA_MEDICINE_RE = Regex(
        """\b(vitamins?|iron|calcium|zinc|supplements?|eye\s*drops?|thyroxine|levothyroxine|tabs?|capsules?|syrup|ointment|injection|bp|thyroid)\b""",
    )
    private val MEAL_DOSE_RE = Regex(
        """\btake\b.{0,30}\b(with|after|before)\b.{0,20}\b(breakfast|brunch|lunch|dinner|supper|meal|food)\b""",
    )
    private val APPOINTMENT_WORDS_RE = Regex(
        """\b(appointment|appt|interview|meeting|consultation|check-?up|hearing|exam|flight|booking|reservation|visa)\b""",
    )
    private val EXTRA_MONEY_RE = Regex(
        """\b(split|transfer|loans?|credit\s+card|debit\s+card|tax|taxes|gst|tds|itr|upi|neft|rtgs|imps|repay)\b""",
    )
    private const val MEAL_DESC_WORDS =
        """(?:(?!(?:for|after|before|with|to|about|over|from|at|on|during|by|into|under|near)\b)[a-z'-]+\s+){0,4}"""
    private const val MEAL_TIME_TAIL = """(?:today|tonight|now|this\s+morning|this\s+afternoon|this\s+evening|please)"""
    private const val MEAL_COOK_TAIL =
        """in\s+(?:the\s+)?(?:instant\s+pot|slow\s+cooker|crock\s*pot|air\s+fryer|oven|pan|pot|microwave|skillet|pressure\s+cooker|cooker|kadhai|kadai|wok|tawa)(?:\s+$MEAL_TIME_TAIL)?"""
    private const val MEAL_TAIL =
        """(?:\s+(?:$MEAL_COOK_TAIL|$MEAL_TIME_TAIL|with\s+(?:[a-z'-]+\s+){0,3}[a-z'-]+|for\s+(?:breakfast|brunch|lunch|dinner|supper|us|me|everyone|guests|family|the\s+family|the\s+kids)(?:\s+$MEAL_TIME_TAIL)?))?[.!?]*$"""
    private val PAY_BILL_CARD_RE = Regex(
        """^(?:pay|recharge)\b.*\b(?:bill|bills|fee|fees)\b""",
    )
    private val SOCIAL_MEAL_RE = Regex(
        """\b(?:have|having|eat|eating|grab|grabbing)\s+$MEAL_DESC_WORDS(?:breakfast|brunch|lunch|dinner|supper|meal)\s+with\b""",
    )
    private val EXPLICIT_BREAKFAST_RE = Regex(
        // A few describing words may sit before the meal, and only time/cooking tails may follow it.
        """\b(?:make|making|cook|eat|have|serve|grab|prep)\s+$MEAL_DESC_WORDS(?:breakfast|brunch)$MEAL_TAIL|^(breakfast|brunch)(\s+(today|now|this\s+morning))?[.!?]*$""",
    )
    private val EXPLICIT_LUNCH_RE = Regex(
        // A few describing words may sit before the meal, and only time/cooking tails may follow it.
        """\b(?:make|making|cook|eat|have|serve|grab|prep)\s+$MEAL_DESC_WORDS(?:lunch)$MEAL_TAIL|^lunch(\s+(today|now))?[.!?]*$""",
    )
    private val EXPLICIT_DINNER_RE = Regex(
        // A few describing words may sit between the verb and the dish ("make soothing tomato soup in instant pot today").
        """\b(?:make|making|cook|eat|have|serve|grab|prep)\s+$MEAL_DESC_WORDS(?:dinner|supper|soup|meal)$MEAL_TAIL|^(dinner|supper|soup)(\s+(today|now|tonight|for\s+dinner))?[.!?]*$|\b(soup|curry|khichdi)\s+for\s+(dinner|supper)(\s+(today|tonight))?[.!?]*$""",
    )
    private val OTHER_MOMENT_RE = Regex(
        """\b(gym|workout|yoga|run|jog|swim|walk|class|lecture|session|match|game|concert|movie|film|good luck|wish .{1,24} luck)\b""",
    )
}
