package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/**
 * 30/2.3 Routines are schedules, derived on the phone. A routine says when it repeats (`days`, `rrule`, `next_due_at`) and when in the day (`win_start`, `win_end` in minutes after local midnight, or a
 * `time_anchor`); [slots] turns that and today's report into the day's slots. Nothing writes: the skill keeps writing its per-day Moves until 30/7.4, and the phone ignores the ones a slot covers
 * ([withoutCovered]).
 *
 * A slot is raised only at the end of its window, only when the routine is essential or a hard deadline depends on it, and only while it is unreported ([Slot.raiseAtMs], [candidates]). Every other
 * slot is a line in the brief (30/3.3, 30/5.1): it is returned here with no raise time. A slot with no window has no raise time either.
 */
object RoutineSchedule {
    /** A calendar day. [isoDow] is 1 (Monday) to 7 (Sunday); [epochDay] counts days from 1970-01-01. No time zone: the caller says which local day it is. */
    data class Day(val year: Int, val month: Int, val day: Int) {
        val epochDay: Long get() = daysFromCivil(year, month, day)
        val isoDow: Int get() = ((epochDay + 3).mod(7L) + 1).toInt()
        override fun toString() = "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"

        companion object {
            /** "2026-12-02" (the clock's `localDate`), or null when it is not a date. */
            fun parse(text: String): Day? {
                val m = Regex("""^(\d{4})-(\d{2})-(\d{2})""").find(text.trim()) ?: return null
                val d = Day(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                return d.takeIf { it.month in 1..12 && it.day in 1..31 }
            }

            fun ofEpochDay(z: Long): Day {
                val z2 = z + 719468
                val era = z2.floorDiv(146097L)
                val doe = z2 - era * 146097
                val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
                val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
                val mp = (5 * doy + 2) / 153
                val d = (doy - (153 * mp + 2) / 5 + 1).toInt()
                val m = (if (mp < 10) mp + 3 else mp - 9).toInt()
                return Day(((yoe + era * 400) + if (m <= 2) 1 else 0).toInt(), m, d)
            }

            private fun daysFromCivil(y0: Int, m: Int, d: Int): Long {
                val y = if (m <= 2) y0 - 1 else y0
                val era = y.floorDiv(400)
                val yoe = y - era * 400
                val doy = (153 * (if (m > 2) m - 3 else m + 9) + 2) / 5 + d - 1
                val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
                return era * 146097L + doe - 719468
            }
        }
    }

    /** One routine on one day. [startMs] and [endMs] are the window in epoch milliseconds (null: none). [reported] is how the day went (done, skipped, partial, missed, unsure) or null. */
    data class Slot(
        val routineId: String, val title: String, val day: String, val startMs: Long?, val endMs: Long?,
        val essential: Boolean, val tied: Boolean, val reported: String?, val visibility: String = "normal",
        /**
         * 31/4.1 What a floating rhythm adds: [remaining] times still to do in the period and [daysLeft] eligible days left in it ("2 of 3 this week, 3 days left"); [overdueDays] for an every-N routine past
         * its due day; [mustRaise] false when the slot is not worth raising yet (essential per-period: only when it can no longer be made unless today; every-N: only when overdue by half the interval);
         * [fallbackRaiseMs] when to raise a slot with no window (the evening, 18:00), null for the plain rhythms, which never had one.
         */
        val remaining: Int? = null, val daysLeft: Int? = null, val overdueDays: Int? = null, val mustRaise: Boolean = true, val fallbackRaiseMs: Long? = null,
        val prepLeadMin: Int? = null,
    ) {
        /** One slot a day per routine: `<routine id>|<day>`, the same key as the report Event. */
        val key get() = "$routineId|$day"

        /** Still waiting for the person: nothing was reported, or only a partial or an unsure. A done, skipped or missed report closes the slot. */
        val open get() = reported == null || reported !in Contract.CLOSING_RESULTS

        /** When the phone may raise this slot: the end of its window, when it is open and essential or tied to a deadline. Null otherwise (it is a line in the brief). */
        val raiseAtMs: Long? get() = if (open && (essential || tied) && mustRaise) endMs ?: fallbackRaiseMs else null
    }

    /** The prefix of the id a raised slot carries as its "move" (`slot:<routine id>|<day>`): there is no Move for it in the graph. */
    const val SLOT_PREFIX = "slot:"

    /** A time anchor the schedule understands: "07:30" or one of these words, as a minute after midnight. Anything else (the graph holds one) gives the slot no time. */
    private val ANCHOR_WORDS = mapOf("morning" to 8 * 60, "noon" to 12 * 60, "afternoon" to 15 * 60, "evening" to 18 * 60, "night" to 21 * 60)

    fun anchorMinute(anchor: String?): Int? {
        val a = anchor?.trim()?.lowercase() ?: return null
        ANCHOR_WORDS[a]?.let { return it }
        val m = Regex("""^(\d{1,2}):(\d{2})$""").matchEntire(a) ?: return null
        val h = m.groupValues[1].toInt()
        val mi = m.groupValues[2].toInt()
        return if (h in 0..23 && mi in 0..59) h * 60 + mi else null
    }

    /**
     * 42/2.1 Resolves a routine or task `time_anchor` (`morning`, `afternoon`, `evening`, `night`, or `"HH:MM"` / `"noon"`) into a `[startMin, endMin]` range in minutes after local midnight.
     * Band words resolve via [LivingDay.band] (always wider than [LivingDay.SLOT_BLOCK_MAX_MIN]); point times resolve to `m to m`.
     */
    fun anchorRange(
        anchor: String?,
        anchors: List<Basics.Anchor> = emptyList(),
        isoDay: Int = 1,
        freeFromHour: Int = 0,
        sleepHours: Int = 0,
    ): Pair<Int, Int>? {
        val band = LivingDay.TimeBand.parse(anchor)
        if (band != null) {
            val w = LivingDay.band(band, anchors, isoDay, sleepHours.takeIf { it > 0 }, freeFromHour.takeIf { it > 0 })
            return w.startMin to w.endMin
        }
        return anchorMinute(anchor)?.let { it to it }
    }

    private val DOW = mapOf("MO" to 1, "TU" to 2, "WE" to 3, "TH" to 4, "FR" to 5, "SA" to 6, "SU" to 7)

    /**
     * Whether [rrule] (the iCalendar text, `FREQ=WEEKLY;BYDAY=MO,WE`) falls on [day]. Supported: FREQ DAILY, WEEKLY (BYDAY), MONTHLY (BYMONTHDAY) and YEARLY (BYMONTH/BYMONTHDAY or [anchor] month/day,
     * clamping Feb 29 to Feb 28 in non-leap years), INTERVAL counted from [anchor] (the routine's `next_due_at` day; without one an interval above 1 is not applied). BYDAY with a number ("1MO")
     * and YEARLY with neither [anchor] nor BYMONTH/BYMONTHDAY give false, never a guess.
     */
    fun ruleMatches(rrule: String, day: Day, anchor: Day?): Boolean {
        val parts = rrule.removePrefix("RRULE:").split(';').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().uppercase() to it[1].trim().uppercase() } }.toMap()
        val interval = (parts["INTERVAL"]?.toIntOrNull() ?: 1).coerceAtLeast(1)
        val byDay = parts["BYDAY"]?.split(',')?.map { DOW[it.trim()] ?: return false }?.toSet()
        val byMonth = parts["BYMONTH"]?.split(',')?.map { it.trim().toIntOrNull()?.takeIf { m -> m in 1..12 } ?: return false }?.toSet()
        val byMonthDay = parts["BYMONTHDAY"]?.split(',')?.map { it.trim().toIntOrNull() ?: return false }?.toSet()
        return when (parts["FREQ"]) {
            "DAILY" -> interval == 1 || anchor == null || (day.epochDay - anchor.epochDay).mod(interval.toLong()) == 0L
            "WEEKLY" -> {
                val dows = byDay ?: anchor?.let { setOf(it.isoDow) } ?: return false
                val weekOk = interval == 1 || anchor == null || ((day.epochDay - (day.isoDow - 1)) - (anchor.epochDay - (anchor.isoDow - 1))).floorDiv(7L).mod(interval.toLong()) == 0L
                day.isoDow in dows && weekOk
            }
            "MONTHLY" -> {
                val dates = byMonthDay ?: anchor?.let { setOf(it.day) } ?: return false
                val monthOk = interval == 1 || anchor == null || ((day.year - anchor.year) * 12 + (day.month - anchor.month)).mod(interval) == 0
                day.day in dates && monthOk
            }
            "YEARLY" -> {
                val months = byMonth ?: anchor?.let { setOf(it.month) } ?: return false
                val dates = byMonthDay ?: anchor?.let { setOf(it.day) } ?: return false
                val yearOk = interval == 1 || anchor == null || (day.year - anchor.year).mod(interval) == 0
                val maxDay = CalendarSchedule.daysInMonth(day.year, day.month)
                day.month in months && dates.any { day.day == minOf(it, maxDay) } && yearOk
            }
            else -> false
        }
    }

    // ---- 31/4.1 and 31/4.2 the new rhythms, the pause and the end date

    private fun parseDay(text: String?): Day? = text?.let { Day.parse(it) }

    /** The pause and the end date: false before `pause_until` (it comes back on that day) and after `ends_on` (its last day). */
    fun inForce(r: WorkingSet.Routine, day: Day): Boolean {
        parseDay(r.rhythm.pauseUntil)?.let { if (day.epochDay < it.epochDay) return false }
        parseDay(r.rhythm.endsOn)?.let { if (day.epochDay > it.epochDay) return false }
        return true
    }

    /** The reports of [r] with today's (the `reported` the working set carries) added when the list has none for [today]. */
    private fun reportsOf(r: WorkingSet.Routine, today: Day?): List<DayReport> =
        if (r.reported != null && today != null && r.reports.none { it.day == today.toString() }) r.reports + DayReport(today.toString(), r.reported) else r.reports

    private fun typeOn(reports: List<DayReport>, day: Day): String? = reports.firstOrNull { it.day == day.toString() }?.type

    /** First and last epoch day of the period (Monday to Sunday, or the calendar month) that holds [day]. */
    fun periodBounds(rh: RoutineRhythm, day: Day): Pair<Long, Long> =
        if (rh.isMonthly) Day(day.year, day.month, 1).epochDay.let { first -> first to Day(day.year + if (day.month == 12) 1 else 0, day.month % 12 + 1, 1).epochDay - 1 }
        else (day.epochDay - (day.isoDow - 1)).let { it to it + 6 }

    private fun eligible(rh: RoutineRhythm, epochDay: Long) = rh.daysAllowed.isEmpty() || Day.ofEpochDay(epochDay).isoDow in rh.daysAllowed

    /** Where a per-period routine stands on [day]: [remaining] times still to do (reports before the day taken off the target) and [daysLeft] eligible days left in the period, today included. */
    data class PeriodState(val target: Int, val done: Int, val remaining: Int, val daysLeft: Int)

    fun periodState(r: WorkingSet.Routine, day: Day, today: Day? = null): PeriodState? {
        val rh = r.rhythm
        val target = rh.perPeriod?.takeIf { it > 0 } ?: return null
        val (start, end) = periodBounds(rh, day)
        val done = reportsOf(r, today).filter { it.type == "done" && (parseDay(it.day)?.epochDay ?: Long.MIN_VALUE) in start until day.epochDay }.sumOf { it.count }
        val left = (day.epochDay..end).count { eligible(rh, it) }
        return PeriodState(target, done, (target - done).coerceAtLeast(0), left)
    }

    private fun perPeriodApplies(r: WorkingSet.Routine, day: Day, today: Day?): Boolean {
        val rh = r.rhythm
        val reports = reportsOf(r, today)
        if (today != null && day.epochDay < today.epochDay) return false
        if (!eligible(rh, day.epochDay)) return false
        if ((today == null || day == today) && typeOn(reports, day) != null) return true
        val st = periodState(r, day, today) ?: return false
        if (st.remaining <= 0) return false
        val (start, _) = periodBounds(rh, day)
        val anchor = if (today != null && today.epochDay >= start && today.epochDay <= day.epochDay) today.epochDay else start
        val k = (anchor..day.epochDay).count { eligible(rh, it) && typeOn(reports, Day.ofEpochDay(it)) == null }
        return k <= st.remaining
    }

    /** The day an every-N routine is next due: [RoutineRhythm.everyDays] after its last `done` day (floating), else its `next_due_at` day, else today (never done: due now). Null on a fixed grid and when nothing says. */
    fun nextEveryDue(r: WorkingSet.Routine, today: Day?, nextDueDay: Day?): Long? {
        val n = r.rhythm.everyDays ?: return null
        val last = reportsOf(r, today).filter { it.type == "done" }.mapNotNull { parseDay(it.day)?.epochDay }.filter { today == null || it <= today.epochDay }.maxOrNull()
        return last?.plus(n) ?: nextDueDay?.epochDay ?: today?.epochDay
    }

    private fun everyApplies(r: WorkingSet.Routine, day: Day, today: Day?, nextDueDay: Day?): Boolean {
        val rh = r.rhythm
        val n = rh.everyDays ?: return false
        parseDay(rh.everyFrom)?.let { grid -> return day.epochDay >= grid.epochDay && (day.epochDay - grid.epochDay) % n == 0L }
        if ((today == null || day == today) && typeOn(reportsOf(r, today), day) != null) return true
        val due = nextEveryDue(r, today, nextDueDay) ?: return false
        return day.epochDay == due || (!rh.skips && today != null && day == today && due < today.epochDay)
    }

    /**
     * Whether routine [r] falls on [day]: it is in force (not paused, not ended), then by its rhythm: [RoutineRhythm.perPeriod] times in a period, every N days, or the older tests (its `days` has the
     * weekday, its `next_due_at` is the day, or its `rrule` says so). A routine with none of them has no slots. [today] is the local day the caller stands on (null for a plain "does it fall on that day",
     * which cannot slide an overdue every-N routine onto today nor count the days left in a period from today).
     */
    fun appliesOn(r: WorkingSet.Routine, day: Day, nextDueDay: Day? = null, today: Day? = null): Boolean {
        if (!inForce(r, day)) return false
        if (r.rhythm.isPerPeriod) return perPeriodApplies(r, day, today)
        if (r.rhythm.isEveryN) return everyApplies(r, day, today, nextDueDay)
        return day.isoDow in r.days || (nextDueDay != null && nextDueDay == day) || (r.rrule?.let { ruleMatches(it, day, nextDueDay) } == true)
    }

    private fun slotOf(
        r: WorkingSet.Routine,
        day: Day,
        dayStartMs: Long,
        today: Day? = null,
        nextDueDay: Day? = null,
        bandAnchors: List<Basics.Anchor>? = null,
        freeFromHour: Int = 0,
        sleepHours: Int = 0,
    ): Slot {
        val range = if (bandAnchors != null) anchorRange(r.timeAnchor, bandAnchors, day.isoDow, freeFromHour, sleepHours)
        else anchorMinute(r.timeAnchor)?.let { it to it }
        val start = r.winStart ?: range?.first?.toLong()
        val end = r.winEnd ?: range?.second?.toLong()
        var remaining: Int? = null; var daysLeft: Int? = null; var overdue: Int? = null; var must = true
        var fallback: Long? = null
        if (r.rhythm.isPerPeriod) {
            val st = periodState(r, day, today)
            remaining = st?.remaining; daysLeft = st?.daysLeft
            must = st != null && st.remaining >= st.daysLeft
            fallback = dayStartMs + EVENING_MINUTE * 60_000L
        } else if (r.rhythm.isEveryN) {
            val due = nextEveryDue(r, today, nextDueDay)
            overdue = if (due != null && today != null && day == today) (today.epochDay - due).toInt().coerceAtLeast(0) else 0
            must = overdue > 0 && overdue * 2 >= (r.rhythm.everyDays ?: 1)
            fallback = dayStartMs + EVENING_MINUTE * 60_000L
        }
        return Slot(r.id, r.title, day.toString(), start?.let { dayStartMs + it * 60_000L }, end?.let { dayStartMs + it * 60_000L }, r.essential, r.tied, r.reported, r.visibility, remaining, daysLeft, overdue, must, fallback, r.prepLeadMin)
    }

    /** The minute of the day (18:00) a windowless floating slot is raised at, when it is essential and must be raised. */
    const val EVENING_MINUTE = 18 * 60

    private fun ordered(slots: List<Slot>) = slots.sortedWith(compareBy<Slot> { it.startMs ?: Long.MAX_VALUE }.thenBy { it.title }.thenBy { it.routineId })

    /**
     * The day's slots for [routines], in the order of their window start (no window last). [dayStartMs] is local midnight of [day] in the person's zone; [nextDueDay] gives a routine's `next_due_at` as a
     * local day. A window is minutes after local midnight, so on the two days a year the clock changes it is an hour out: a slot is a prompt, not an alarm.
     */
    fun slots(routines: List<WorkingSet.Routine>, day: Day, dayStartMs: Long, today: Day? = null, nextDueDay: (WorkingSet.Routine) -> Day? = { null }): List<Slot> =
        ordered(routines.filter { appliesOn(it, day, nextDueDay(it), today) }.map { slotOf(it, day, dayStartMs, today, nextDueDay(it)) })

    /**
     * The slots of a working set for the local day [today] ("2026-12-02", the clock's `localDate`) that starts at [dayStartMs]; [dayOf] gives the local day of an instant. When [ws.readAt] is from today,
     * the routines the graph chose (`ws.routines`) plus applicable `ws.ruleRoutines` are included; when [ws.readAt] is from an earlier day (midnight rollover), yesterday's `reported` scalar is ignored
     * (using only ISO-dated `r.reports`) and both `ws.routines` and `ws.ruleRoutines` are evaluated against [today].
     */
    fun slots(
        ws: WorkingSet,
        today: String,
        dayStartMs: Long,
        dayOf: (Long) -> String,
        anchors: List<Basics.Anchor> = ws.anchors,
        freeFromHour: Int = 0,
        sleepHours: Int = 0,
    ): List<Slot> {
        val day = Day.parse(today) ?: return emptyList()
        val sameDay = dayOf(ws.readAt) == today
        fun due(r: WorkingSet.Routine) = r.nextDueMs?.let { ms -> Day.parse(dayOf(ms)) }
        val active = if (sameDay) {
            val chosen = ws.routines.filter { inForce(it, day) }
            val ids = chosen.map { it.id }.toSet()
            val byRule = ws.ruleRoutines.filter { it.id !in ids && appliesOn(it, day, due(it), day) }
            chosen + byRule
        } else {
            (ws.routines + ws.ruleRoutines)
                .distinctBy { it.id }
                .map { it.copy(reported = typeOn(it.reports, day)) }
                .filter { appliesOn(it, day, due(it), day) }
        }
        return ordered(active.map { slotOf(it, day, dayStartMs, day, due(it), anchors, freeFromHour, sleepHours) })
    }

    /** The slots that may be raised: open, essential or tied, with a window, not already talked about since the window ended ([talkedAbout]: item id and when it came up), and not long past. */
    fun candidates(slots: List<Slot>, now: Long, talkedAbout: List<Pair<String, Long>> = emptyList(), graceMs: Long = WakePlanner.OVERDUE_GRACE_MS): List<Intention> =
        slots.mapNotNull { s ->
            val at = s.raiseAtMs ?: return@mapNotNull null
            if (at < now - graceMs) return@mapNotNull null
            if (talkedAbout.any { it.first == s.routineId && it.second >= (s.startMs ?: at) }) return@mapNotNull null
            Intention(s.routineId, s.title, at, "check-in", "the window of this routine ends", SLOT_PREFIX + s.key, s.visibility, "phone")
        }

    /**
     * The planned steps left once those the schedule covers are dropped: phone-created steps and slot raises stay, distinct Gemini-planned pre-`win_end` nudges survive on routine days,
     * while redundant phone-skill / unstamped / at-or-after-`win_end` steps for routines covered by a slot are suppressed.
     */
    fun withoutCovered(intentions: List<Intention>, slots: List<Slot>): List<Intention> {
        if (slots.isEmpty()) return intentions
        val byRoutine = slots.associateBy { it.routineId }
        return intentions.filterNot { intention ->
            val slot = byRoutine[intention.aboutId] ?: return@filterNot false
            val isPhone = intention.by == "phone" || intention.moveId?.startsWith(SLOT_PREFIX) == true
            val isGeminiPreEnd = Contract.isGeminiBy(intention.by) && slot.endMs != null && intention.dueMs < slot.endMs
            !isPhone && !isGeminiPreEnd
        }
    }

    /** The slot a raise's "move" names (`slot:<routine id>|<day>`) in [slots], or null (not a slot, or no longer there). */
    fun slotFor(moveId: String?, slots: List<Slot>): Slot? = moveId?.takeIf { it.startsWith(SLOT_PREFIX) }?.removePrefix(SLOT_PREFIX)?.let { k -> slots.firstOrNull { it.key == k } }
}
