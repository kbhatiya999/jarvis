package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * 86/1.2 Pure KMP (`commonMain`) calendar schedule engine: expands `repeat`
 * (`daily`, `weekdays`, `weekly`, `monthly`, `yearly`, `every:<N>:<days|weeks|months>`)
 * on `:Appointment` (`starts_at` is the first occurrence) and must-confirm `:Task`
 * (`due_at` is the next occurrence), supports `lead_days` warnings before an occurrence
 * and `count_from_done` chores anchored to the last completion date, identifies missed
 * hard deadlines for today, and computes plain `"free until HH:MM"` / `"free after HH:MM"`
 * gaps between fixed appointments.
 */
object CalendarSchedule {

    data class SourceAppointment(
        val id: String,
        val title: String,
        val startsMs: Long,
        val endsMs: Long? = null,
        val repeat: String? = null,
        val prepLeadMin: Int? = null,
        val visibility: String = "normal",
        val code: String? = null,
        val leadDays: Int? = null,
        val countFromDone: Boolean = false,
        val lastDoneDay: RoutineSchedule.Day? = null,
        val isBill: Boolean = false,
        val amount: Double? = null,
        val amountOverrides: String? = null,
    )

    data class SourceDeadline(
        val id: String,
        val title: String,
        val dueMs: Long?,
        val hard: Boolean,
        val repeat: String? = null,
        val isTask: Boolean = true,
        val visibility: String = "normal",
        val code: String? = null,
        val homeId: String? = null,
        val homeTitle: String? = null,
        val leadDays: Int? = null,
        val countFromDone: Boolean = false,
        val lastDoneDay: RoutineSchedule.Day? = null,
        val isBill: Boolean = false,
        val amount: Double? = null,
        val amountOverrides: String? = null,
    )

    data class ScheduledAppointment(
        val id: String,
        val title: String,
        val occurrenceStartMs: Long,
        val occurrenceEndMs: Long?,
        val startMin: Int,
        val endMin: Int?,
        val leaveMin: Int?,
        val repeat: String?,
        val prepLeadMin: Int?,
        val visibility: String,
        val code: String?,
        val seriesStartsMs: Long,
        val seriesEndsMs: Long?,
        val leadDays: Int? = null,
        val countFromDone: Boolean = false,
        val isBill: Boolean = false,
        val amount: Double? = null,
        val amountOverrides: String? = null,
        val defaultAmount: Double? = null,
        val hasAmountOverride: Boolean = false,
        val occurrenceDay: String? = null,
    ) {
        val isRepeating: Boolean get() = repeat != null
    }

    data class ScheduledDeadline(
        val id: String,
        val title: String,
        val occurrenceDueMs: Long,
        val hard: Boolean,
        val repeat: String?,
        val isTask: Boolean,
        val visibility: String,
        val code: String?,
        val homeId: String?,
        val homeTitle: String?,
        val seriesDueMs: Long,
        val leadDays: Int? = null,
        val countFromDone: Boolean = false,
    )

    /** T27 Early warning for an upcoming repeating or dated item within its `lead_days` window. */
    data class UpcomingWarning(
        val id: String,
        val title: String,
        val dueDay: RoutineSchedule.Day,
        val daysUntil: Int,
        val leadDays: Int,
        val repeat: String?,
        val isAppointment: Boolean,
        val visibility: String,
        val code: String?,
        val isBill: Boolean = false,
        val amount: Double? = null,
    )

    /** T26 One big bill occurrence contributing to a weekly early warning. */
    data class BigBillHit(
        val id: String,
        val title: String,
        val dueDay: RoutineSchedule.Day,
        val amount: Double,
        val visibility: String,
    )

    /** T26 Single early warning when several big payments fall in the same ISO week. */
    data class BigWeekWarning(
        val weekStart: RoutineSchedule.Day,
        val weekEnd: RoutineSchedule.Day,
        val items: List<BigBillHit>,
        val total: Double,
        val threshold: Double,
    ) {
        val count: Int get() = items.size
    }

    const val DEFAULT_BIG_BILL_THRESHOLD = 5000.0
    const val BIG_WEEK_MIN_COUNT = 2
    /** Stored for one occurrence whose amount the person left blank. */
    const val UNKNOWN_AMOUNT = -1.0

    fun parseAmountOverrides(raw: String?): Map<String, Double> {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyMap()
        return try {
            val obj = Json.parseToJsonElement(text) as? JsonObject ?: return emptyMap()
            buildMap {
                for ((k, v) in obj) {
                    val d = (v as? JsonPrimitive)?.doubleOrNull
                    if (d != null && (d >= 0.0 || d == UNKNOWN_AMOUNT) && d.isFinite()) put(k, d)
                }
            }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun encodeAmountOverrides(map: Map<String, Double>): String? {
        if (map.isEmpty()) return null
        val obj = JsonObject(map.entries.sortedBy { it.key }.associate { (k, v) -> k to JsonPrimitive(v) })
        return obj.toString()
    }

    /** Returns the updated JSON overrides map with [day]'s amount set (or cleared when [amount] is null). */
    fun withAmountOverride(raw: String?, day: RoutineSchedule.Day, amount: Double?): String? {
        val next = parseAmountOverrides(raw).toMutableMap()
        if (amount == null || !amount.isFinite() || amount < 0.0) {
            next[day.toString()] = UNKNOWN_AMOUNT
        } else {
            next[day.toString()] = amount
        }
        return encodeAmountOverrides(next)
    }

    /** Resolves the effective amount for a single occurrence on [day] (override wins over series default). */
    fun effectiveAmount(defaultAmount: Double?, overridesRaw: String?, day: RoutineSchedule.Day): Double? {
        val overrides = parseAmountOverrides(overridesRaw)
        val own = overrides[day.toString()]
        if (own != null) return own.takeIf { it >= 0.0 }
        return defaultAmount?.takeIf { it.isFinite() && it >= 0.0 }
    }

    /** Formats a bill amount for on-screen display (never for lock screen or spoken output). */
    fun formatAmount(amount: Double?): String {
        if (amount == null || !amount.isFinite() || amount < 0.0) return "Amount unknown"
        val rounded = (amount * 100.0).roundToLong()
        val whole = rounded / 100L
        val frac = abs(rounded % 100L)
        val wholeStr = formatWithCommas(whole)
        return if (frac == 0L) "₹$wholeStr" else "₹$wholeStr.${frac.toString().padStart(2, '0')}"
    }

    private fun formatWithCommas(value: Long): String {
        val s = value.toString()
        if (s.length <= 3) return s
        val last3 = s.takeLast(3)
        val rest = s.dropLast(3)
        val grouped = rest.reversed().chunked(2).joinToString(",").reversed()
        return "$grouped,$last3"
    }

    /**
     * T26: Scans the ISO week containing [day] and the following ISO week (early warning)
     * for [minCount]+ big bill occurrences (amount >= [threshold]). Returns one warning per
     * qualifying week, earliest first.
     */
    fun bigPaymentsWeekWarnings(
        day: RoutineSchedule.Day,
        appointments: List<SourceAppointment>,
        localDate: (Long) -> String,
        threshold: Double = DEFAULT_BIG_BILL_THRESHOLD,
        minCount: Int = BIG_WEEK_MIN_COUNT,
    ): List<BigWeekWarning> {
        val cleanThreshold = threshold.takeIf { it.isFinite() && it > 0.0 } ?: DEFAULT_BIG_BILL_THRESHOLD
        val bills = appointments.filter { it.isBill || it.amount != null || !it.amountOverrides.isNullOrBlank() }
        if (bills.isEmpty()) return emptyList()
        val thisWeekStart = RoutineSchedule.Day.ofEpochDay(day.epochDay - (day.isoDow - 1).toLong())
        val out = mutableListOf<BigWeekWarning>()
        for (weekIdx in 0..1) {
            val weekStart = RoutineSchedule.Day.ofEpochDay(thisWeekStart.epochDay + weekIdx * 7L)
            val weekEnd = RoutineSchedule.Day.ofEpochDay(weekStart.epochDay + 6L)
            val hits = mutableListOf<BigBillHit>()
            for (src in bills) {
                val rawAnchorDay = RoutineSchedule.Day.parse(localDate(src.startsMs)) ?: continue
                val rep = normalizeRepeat(src.repeat)
                val anchorDay = effectiveAnchor(rawAnchorDay, rep, src.countFromDone, src.lastDoneDay)
                for (dOffset in 0..6) {
                    val target = RoutineSchedule.Day.ofEpochDay(weekStart.epochDay + dOffset)
                    if (!occursOn(anchorDay, rep, target)) continue
                    val amt = effectiveAmount(src.amount, src.amountOverrides, target) ?: continue
                    if (amt >= cleanThreshold) {
                        hits += BigBillHit(src.id, src.title, target, amt, src.visibility)
                    }
                }
            }
            if (hits.size >= minCount) {
                val sorted = hits.sortedWith(compareBy({ it.dueDay.epochDay }, { it.title }))
                out += BigWeekWarning(
                    weekStart = weekStart,
                    weekEnd = weekEnd,
                    items = sorted,
                    total = sorted.sumOf { it.amount },
                    threshold = cleanThreshold,
                )
            }
        }
        return out
    }

    data class FreeGap(
        val startMin: Int,
        val endMin: Int?,
        val label: String,
    )

    data class DaySchedule(
        val day: RoutineSchedule.Day,
        val appointments: List<ScheduledAppointment>,
        val hardDeadlines: List<ScheduledDeadline>,
        val dueTasks: List<ScheduledDeadline>,
        val missedHardDeadlines: List<ScheduledDeadline>,
        val gaps: List<FreeGap>,
        val warnings: List<UpcomingWarning> = emptyList(),
    )

    private val EVERY_CANONICAL_RE = Regex("""^every:(\d+):(days|weeks|months)$""")
    private val EVERY_FRIENDLY_RE = Regex("""^every\s+(\d+)\s+(day|days|week|weeks|month|months)$""")
    const val MAX_EVERY_INTERVAL = 3650

    /**
     * Normalizes stored or user-entered repeat text.
     * Supports legacy values (`daily`, `weekdays`, `weekly`, `monthly`), `yearly` (or `annual`/`annually`),
     * and `every:<N>:<days|weeks|months>` (or friendly `"every N days/weeks/months"`).
     */
    fun normalizeRepeat(raw: String?): String? {
        val clean = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (clean in Contract.REPEAT_VALUES) return clean
        if (clean == "yearly" || clean == "annual" || clean == "annually") return "yearly"
        val m = EVERY_CANONICAL_RE.matchEntire(clean) ?: EVERY_FRIENDLY_RE.matchEntire(clean) ?: return null
        val n = m.groupValues[1].toIntOrNull()?.takeIf { it in 1..MAX_EVERY_INTERVAL } ?: return null
        val unit = when (m.groupValues[2]) {
            "day", "days" -> "days"
            "week", "weeks" -> "weeks"
            "month", "months" -> "months"
            else -> return null
        }
        return "every:$n:$unit"
    }

    /** Parses `"every:<N>:<unit>"` into `(N, unit)` or null for non-interval repeats. */
    fun parseEveryRepeat(repeat: String?): Pair<Int, String>? {
        val norm = normalizeRepeat(repeat) ?: return null
        val m = EVERY_CANONICAL_RE.matchEntire(norm) ?: return null
        val n = m.groupValues[1].toIntOrNull() ?: return null
        return n to m.groupValues[2]
    }

    fun formatEveryRepeat(count: Int, unit: String): String? {
        if (count !in 1..MAX_EVERY_INTERVAL) return null
        val normUnit = when (unit.trim().lowercase()) {
            "day", "days" -> "days"
            "week", "weeks" -> "weeks"
            "month", "months" -> "months"
            else -> return null
        }
        return "every:$count:$normUnit"
    }

    fun repeatLabel(repeat: String?): String? {
        val norm = normalizeRepeat(repeat) ?: return null
        return when (norm) {
            "daily" -> "Daily"
            "weekdays" -> "Weekdays"
            "weekly" -> "Weekly"
            "monthly" -> "Monthly"
            "yearly" -> "Yearly"
            else -> {
                val (n, unit) = parseEveryRepeat(norm) ?: return null
                val singular = when (unit) {
                    "days" -> "day"
                    "weeks" -> "week"
                    "months" -> "month"
                    else -> unit
                }
                if (n == 1) "Every $singular" else "Every $n $unit"
            }
        }
    }

    fun isLeapYear(year: Int): Boolean =
        year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)

    fun daysInMonth(year: Int, month: Int): Int = when (month) {
        1, 3, 5, 7, 8, 10, 12 -> 31
        4, 6, 9, 11 -> 30
        2 -> if (isLeapYear(year)) 29 else 28
        else -> 30
    }

    /** Adds [months] calendar months to [day], clamping the day-of-month (e.g. Feb 29 -> Feb 28). */
    fun addMonthsClamped(day: RoutineSchedule.Day, months: Int): RoutineSchedule.Day {
        val total = day.year * 12 + (day.month - 1) + months
        val year = total.floorDiv(12)
        val month = total.mod(12) + 1
        val d = minOf(day.day, daysInMonth(year, month))
        return RoutineSchedule.Day(year, month, d)
    }

    /**
     * Pure recurrence rule on calendar dates. [anchorDay] is `starts_at` for an Appointment
     * (first occurrence) or `due_at` for a repeating Task (next occurrence).
     * For `yearly` and `monthly` repeats, a day past month-end (including 29 February in
     * non-leap years) clamps to the last day of that month (e.g. 28 February).
     */
    fun occursOn(
        anchorDay: RoutineSchedule.Day,
        repeat: String?,
        targetDay: RoutineSchedule.Day,
    ): Boolean {
        if (targetDay.epochDay < anchorDay.epochDay) return false
        if (targetDay == anchorDay) return true
        val norm = normalizeRepeat(repeat) ?: return false
        return when (norm) {
            "daily" -> true
            "weekdays" -> targetDay.isoDow in 1..5
            "weekly" -> targetDay.isoDow == anchorDay.isoDow
            "monthly" -> targetDay.day == minOf(anchorDay.day, daysInMonth(targetDay.year, targetDay.month))
            "yearly" -> targetDay.month == anchorDay.month &&
                targetDay.day == minOf(anchorDay.day, daysInMonth(targetDay.year, targetDay.month))
            else -> {
                val (n, unit) = parseEveryRepeat(norm) ?: return false
                when (unit) {
                    "days" -> (targetDay.epochDay - anchorDay.epochDay) % n.toLong() == 0L
                    "weeks" -> (targetDay.epochDay - anchorDay.epochDay) % (n.toLong() * 7L) == 0L
                    "months" -> {
                        val mDiff = (targetDay.year - anchorDay.year) * 12 + (targetDay.month - anchorDay.month)
                        mDiff >= 0 && mDiff % n == 0 &&
                            targetDay.day == minOf(anchorDay.day, daysInMonth(targetDay.year, targetDay.month))
                    }
                    else -> false
                }
            }
        }
    }

    /**
     * Computes the next occurrence strictly after [fromDay] for [repeat].
     * Used when completing a chore with `count_from_done = true` or rolling a series forward.
     */
    fun nextOccurrenceAfter(fromDay: RoutineSchedule.Day, repeat: String?): RoutineSchedule.Day? {
        val norm = normalizeRepeat(repeat) ?: return null
        return when (norm) {
            "daily" -> RoutineSchedule.Day.ofEpochDay(fromDay.epochDay + 1)
            "weekdays" -> {
                var next = RoutineSchedule.Day.ofEpochDay(fromDay.epochDay + 1)
                while (next.isoDow !in 1..5) next = RoutineSchedule.Day.ofEpochDay(next.epochDay + 1)
                next
            }
            "weekly" -> RoutineSchedule.Day.ofEpochDay(fromDay.epochDay + 7)
            "monthly" -> addMonthsClamped(fromDay, 1)
            "yearly" -> addMonthsClamped(fromDay, 12)
            else -> {
                val (n, unit) = parseEveryRepeat(norm) ?: return null
                when (unit) {
                    "days" -> RoutineSchedule.Day.ofEpochDay(fromDay.epochDay + n.toLong())
                    "weeks" -> RoutineSchedule.Day.ofEpochDay(fromDay.epochDay + n.toLong() * 7L)
                    "months" -> addMonthsClamped(fromDay, n)
                    else -> null
                }
            }
        }
    }

    /**
     * Effective anchor day for a repeating item. When [countFromDone] is true and [lastDoneDay]
     * is known, the next occurrence counts forward from when the item was last done.
     */
    fun effectiveAnchor(
        anchorDay: RoutineSchedule.Day,
        repeat: String?,
        countFromDone: Boolean,
        lastDoneDay: RoutineSchedule.Day?,
    ): RoutineSchedule.Day {
        if (countFromDone && lastDoneDay != null) {
            nextOccurrenceAfter(lastDoneDay, repeat)?.let { return it }
        }
        return anchorDay
    }

    fun formatHm(minuteOfDay: Int): String {
        val m = minuteOfDay.mod(24 * 60)
        val hh = (m / 60).toString().padStart(2, '0')
        val mm = (m % 60).toString().padStart(2, '0')
        return "$hh:$mm"
    }

    fun freeGaps(
        appointments: List<ScheduledAppointment>,
        isToday: Boolean,
        nowMin: Int?,
    ): List<FreeGap> {
        if (appointments.isEmpty()) return emptyList()
        data class Span(val start: Int, val end: Int, val explicitEnd: Boolean)
        val raw = appointments
            .sortedBy { it.startMin }
            .map { a ->
                val end = a.endMin?.coerceAtLeast(a.startMin) ?: (a.startMin + 60).coerceAtMost(24 * 60)
                Span(a.startMin, end, a.endMin != null)
            }
        val merged = mutableListOf<Span>()
        for (s in raw) {
            val prev = merged.lastOrNull()
            if (prev == null || s.start > prev.end) {
                merged += s
            } else {
                merged[merged.lastIndex] = Span(
                    start = prev.start,
                    end = maxOf(prev.end, s.end),
                    explicitEnd = if (s.end >= prev.end) s.explicitEnd else prev.explicitEnd,
                )
            }
        }
        val out = mutableListOf<FreeGap>()
        val dayAnchor = if (isToday && nowMin != null) nowMin else 8 * 60
        val first = merged.first()
        if (first.start - dayAnchor >= 15) {
            out += FreeGap(dayAnchor, first.start, "free until ${formatHm(first.start)}")
        }
        for (i in 0 until merged.lastIndex) {
            val cur = merged[i]
            val next = merged[i + 1]
            if (next.start - cur.end >= 15) {
                out += FreeGap(cur.end, next.start, "free until ${formatHm(next.start)}")
            }
        }
        val last = merged.last()
        val endAnchor = last.end
        if (endAnchor < 22 * 60 && (!isToday || nowMin == null || nowMin < 22 * 60)) {
            out += FreeGap(endAnchor, null, "free after ${formatHm(endAnchor)}")
        }
        return out
    }

    fun expandDay(
        day: RoutineSchedule.Day,
        today: RoutineSchedule.Day,
        nowMin: Int?,
        appointments: List<SourceAppointment>,
        deadlines: List<SourceDeadline>,
        localDate: (Long) -> String,
        localMinuteOfDay: (Long) -> Int,
        toEpochMs: (RoutineSchedule.Day, Int) -> Long?,
    ): DaySchedule {
        val warnings = mutableListOf<UpcomingWarning>()
        val dayAppts = appointments.mapNotNull { src ->
            val rawAnchorDay = RoutineSchedule.Day.parse(localDate(src.startsMs)) ?: return@mapNotNull null
            val rep = normalizeRepeat(src.repeat)
            val anchorDay = effectiveAnchor(rawAnchorDay, rep, src.countFromDone, src.lastDoneDay)
            val lead = src.leadDays?.takeIf { it > 0 }
            if (lead != null) {
                for (offset in 1..lead) {
                    val future = RoutineSchedule.Day.ofEpochDay(day.epochDay + offset)
                    if (occursOn(anchorDay, rep, future)) {
                        warnings += UpcomingWarning(
                            id = src.id,
                            title = src.title,
                            dueDay = future,
                            daysUntil = offset,
                            leadDays = lead,
                            repeat = rep,
                            isAppointment = true,
                            visibility = src.visibility,
                            code = src.code,
                            isBill = src.isBill,
                            amount = effectiveAmount(src.amount, src.amountOverrides, future),
                        )
                        break
                    }
                }
            }
            if (!occursOn(anchorDay, rep, day)) return@mapNotNull null
            val startMin = localMinuteOfDay(src.startsMs).coerceIn(0, 24 * 60 - 1)
            val durMin = src.endsMs?.takeIf { it > src.startsMs }?.let { ((it - src.startsMs) / 60_000L).toInt() }
            val occStart = if (day == rawAnchorDay) src.startsMs else (toEpochMs(day, startMin) ?: return@mapNotNull null)
            val occEnd = durMin?.let { occStart + it * 60_000L }
            val endMin = durMin?.let { startMin + it }
            val prep = src.prepLeadMin?.takeIf { it > 0 }
            val leaveMin = prep?.let { (startMin - it).coerceAtLeast(0) }
            val overridesMap = parseAmountOverrides(src.amountOverrides)
            val hasOverride = overridesMap.containsKey(day.toString())
            val effAmount = overridesMap[day.toString()] ?: src.amount?.takeIf { it.isFinite() && it >= 0.0 }
            ScheduledAppointment(
                id = src.id,
                title = src.title,
                occurrenceStartMs = occStart,
                occurrenceEndMs = occEnd,
                startMin = startMin,
                endMin = endMin,
                leaveMin = leaveMin,
                repeat = rep,
                prepLeadMin = prep,
                visibility = src.visibility,
                code = src.code,
                seriesStartsMs = src.startsMs,
                seriesEndsMs = src.endsMs,
                leadDays = lead,
                countFromDone = src.countFromDone,
                isBill = src.isBill,
                amount = effAmount,
                amountOverrides = src.amountOverrides,
                defaultAmount = src.amount,
                hasAmountOverride = hasOverride,
                occurrenceDay = day.toString(),
            )
        }.sortedWith(compareBy({ it.startMin }, { it.title }))

        val isToday = day == today
        val hardToday = mutableListOf<ScheduledDeadline>()
        val dueTodayTasks = mutableListOf<ScheduledDeadline>()
        val missedHard = mutableListOf<ScheduledDeadline>()

        for (d in deadlines) {
            val dueMs = d.dueMs ?: continue
            val rawAnchorDay = RoutineSchedule.Day.parse(localDate(dueMs)) ?: continue
            val rep = if (d.isTask) normalizeRepeat(d.repeat) else null
            val anchorDay = effectiveAnchor(rawAnchorDay, rep, d.countFromDone, d.lastDoneDay)
            val lead = d.leadDays?.takeIf { it > 0 }
            if (lead != null) {
                for (offset in 1..lead) {
                    val future = RoutineSchedule.Day.ofEpochDay(day.epochDay + offset)
                    if (occursOn(anchorDay, rep, future)) {
                        warnings += UpcomingWarning(
                            id = d.id,
                            title = d.title,
                            dueDay = future,
                            daysUntil = offset,
                            leadDays = lead,
                            repeat = rep,
                            isAppointment = false,
                            visibility = d.visibility,
                            code = d.code,
                        )
                        break
                    }
                }
            }
            if (isToday && d.hard && anchorDay.epochDay < today.epochDay) {
                missedHard += ScheduledDeadline(
                    id = d.id,
                    title = d.title,
                    occurrenceDueMs = dueMs,
                    hard = true,
                    repeat = rep,
                    isTask = d.isTask,
                    visibility = d.visibility,
                    code = d.code,
                    homeId = d.homeId,
                    homeTitle = d.homeTitle,
                    seriesDueMs = dueMs,
                    leadDays = lead,
                    countFromDone = d.countFromDone,
                )
            }
            if (!occursOn(anchorDay, rep, day)) continue
            val dueMin = localMinuteOfDay(dueMs).coerceIn(0, 24 * 60 - 1)
            val occDue = if (day == rawAnchorDay) dueMs else (toEpochMs(day, dueMin) ?: continue)
            val row = ScheduledDeadline(
                id = d.id,
                title = d.title,
                occurrenceDueMs = occDue,
                hard = d.hard,
                repeat = rep,
                isTask = d.isTask,
                visibility = d.visibility,
                code = d.code,
                homeId = d.homeId,
                homeTitle = d.homeTitle,
                seriesDueMs = dueMs,
                leadDays = lead,
                countFromDone = d.countFromDone,
            )
            if (d.hard) {
                hardToday += row
            } else if (d.isTask) {
                dueTodayTasks += row
            }
        }

        val sortedHard = hardToday.sortedWith(compareBy({ it.occurrenceDueMs }, { it.title }))
        val sortedTasks = dueTodayTasks.sortedWith(compareBy({ it.occurrenceDueMs }, { it.title }))
        val sortedMissed = missedHard.sortedWith(compareBy({ it.seriesDueMs }, { it.title }))
        val sortedWarnings = warnings.sortedWith(compareBy({ it.daysUntil }, { it.title }))
        val gaps = freeGaps(dayAppts, isToday = isToday, nowMin = if (isToday) nowMin else null)

        return DaySchedule(
            day = day,
            appointments = dayAppts,
            hardDeadlines = sortedHard,
            dueTasks = sortedTasks,
            missedHardDeadlines = sortedMissed,
            gaps = gaps,
            warnings = sortedWarnings,
        )
    }
}
