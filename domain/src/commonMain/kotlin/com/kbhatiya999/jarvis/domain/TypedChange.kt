package com.kbhatiya999.jarvis.domain

/**
 * O2 (`139/1.1`): pure typed-change model and validator for shadow measurement.
 * Operations match `ReorgRequest.Op` wire names plus `create`, `complete`, and `remind`.
 * Zero dependencies on other modules, JSON, databases, clocks, or Android APIs.
 */
enum class TypedChangeOp(val wire: String, val requiresTarget: Boolean = true) {
    // ReorgRequest.Op wire values
    TERMINATE("terminate"),
    RETIRE("retire"),
    PAUSE("pause"),
    CONVERT("convert"),
    MOVE("move"),
    RENAME("rename"),
    DROP("drop"),
    ONLY_REMINDER("only_reminder"),
    MOVE_DATE("move_date"),
    RESCHEDULE("reschedule"),
    MOVE_STEP("move_step"),
    MERGE_AREA("merge_area"),
    RESUME("resume"),
    UNDO("undo"),
    SET_HORIZON("set_horizon"),
    SET_FIT("set_fit"),
    WAIT_FOR("wait_for"),
    ADD_TASK("add_task"),

    // O2 additions
    CREATE("create", requiresTarget = false),
    COMPLETE("complete"),
    REMIND("remind");

    companion object {
        fun parse(wire: String?): TypedChangeOp? {
            val clean = wire?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return entries.firstOrNull { it.wire == clean }
        }
    }
}

/**
 * A date and/or time parsed by code outside `domain/` (for example `DateWords.read`).
 * Either the calendar day (`year`, `month`, `day`) or `minuteOfDay` may be null when only the other was said.
 */
data class ParsedDate(
    val year: Int?,
    val month: Int?,
    val day: Int?,
    val minuteOfDay: Int? = null,
) {
    val hasDay: Boolean get() = year != null && month != null && day != null
    val hasTime: Boolean get() = minuteOfDay != null

    fun format(): String = buildString {
        if (hasDay) {
            append(year.toString().padStart(4, '0'))
            append('-')
            append(month.toString().padStart(2, '0'))
            append('-')
            append(day.toString().padStart(2, '0'))
        }
        if (minuteOfDay != null) {
            if (isNotEmpty()) append(' ')
            append((minuteOfDay / 60).toString().padStart(2, '0'))
            append(':')
            append((minuteOfDay % 60).toString().padStart(2, '0'))
        }
    }
}

/** A validated typed change (not applied during O2 shadow measurement). */
data class TypedChange(
    val op: TypedChangeOp,
    val what: String,
    val targetId: String?,
    val date: ParsedDate?,
    val whenText: String?,
    val quote: String,
    /** T69: true when the mind or grounding check doubted this proposal. */
    val unsure: Boolean = false,
    val unsureReason: String? = null,
)

/** A raw proposal translated before validation. [parsedDate] must come from code parsing [whenText]. */
data class TypedChangeCandidate(
    val rawOp: String,
    val what: String,
    val targetId: String?,
    val whenText: String?,
    val parsedDate: ParsedDate?,
    val quote: String?,
    /** T69: true when the mind or grounding check doubted this proposal. */
    val unsure: Boolean = false,
    val unsureReason: String? = null,
)

/** Outcome of validating a [TypedChangeCandidate]. Anything rejected stays a note with reasons. */
sealed class TypedChangeOutcome {
    data class Accepted(val change: TypedChange) : TypedChangeOutcome()

    data class Rejected(
        val rawOp: String,
        val what: String,
        val targetId: String?,
        val date: ParsedDate?,
        val whenText: String?,
        val quote: String?,
        val reasons: List<String>,
    ) : TypedChangeOutcome()
}

/**
 * Pure validator for O2 typed changes.
 * Checks:
 * 1. Operation is on [TypedChangeOp].
 * 2. Target id exists in [catalogueIds] (required for ops where [TypedChangeOp.requiresTarget] is true;
 *    if provided on an op where it is optional, it must still exist in [catalogueIds]).
 * 3. If [TypedChangeCandidate.whenText] is non-blank, [TypedChangeCandidate.parsedDate] must be non-null.
 * 4. [TypedChangeCandidate.quote] is non-blank and appears in [saidText] after normalization.
 */
object TypedChangeValidator {
    const val NO_QUOTE = "no quote of the owner's words"
    const val QUOTE_NOT_SAID = "the quote is not in what the owner said"
    const val MISSING_TARGET = "missing target id"

    /** Lower case, letters and digits only, single spaces (matches `Proposals.normalize`). */
    fun normalize(s: String): String = buildString {
        var space = true
        for (c in s.lowercase()) {
            if (c.isLetterOrDigit()) {
                append(c)
                space = false
            } else if (!space) {
                append(' ')
                space = true
            }
        }
    }.trim()

    /** Whether [quote] appears in [saidText] as normalized whole words (at least 3 chars). */
    fun wasSaid(quote: String, saidText: String): Boolean {
        val q = normalize(quote)
        if (q.length < 3) return false
        val heard = " " + normalize(saidText) + " "
        return " $q " in heard
    }

    fun validate(
        candidate: TypedChangeCandidate,
        catalogueIds: Set<String>,
        saidText: String,
    ): TypedChangeOutcome {
        val reasons = mutableListOf<String>()
        val rawOp = candidate.rawOp.trim()
        val op = TypedChangeOp.parse(rawOp)
        if (op == null) {
            reasons += "operation \"${rawOp.ifEmpty { "(empty)" }}\" is not on the allowed list"
        }

        val targetId = candidate.targetId?.trim()?.takeIf { it.isNotEmpty() }
        if (targetId == null) {
            if (op == null || op.requiresTarget) {
                reasons += MISSING_TARGET
            }
        } else if (targetId !in catalogueIds) {
            reasons += "target \"$targetId\" not in catalogue"
        }

        val whenText = candidate.whenText?.trim()?.takeIf { it.isNotEmpty() }
        val parsedDate = candidate.parsedDate?.takeIf { it.hasDay || it.hasTime }
        if (whenText != null && parsedDate == null) {
            reasons += "date \"$whenText\" could not be parsed"
        }

        val quote = candidate.quote?.trim().orEmpty()
        when {
            quote.isEmpty() -> reasons += NO_QUOTE
            !wasSaid(quote, saidText) -> reasons += QUOTE_NOT_SAID
        }

        if (reasons.isNotEmpty() || op == null) {
            return TypedChangeOutcome.Rejected(
                rawOp = rawOp,
                what = candidate.what.trim(),
                targetId = targetId,
                date = parsedDate,
                whenText = whenText,
                quote = quote.ifEmpty { null },
                reasons = reasons,
            )
        }

        val unsureReason = candidate.unsureReason?.trim()?.takeIf { it.isNotEmpty() }
        val isUnsure = candidate.unsure || unsureReason != null
        return TypedChangeOutcome.Accepted(
            TypedChange(
                op = op,
                what = candidate.what.trim(),
                targetId = targetId,
                date = parsedDate,
                whenText = whenText,
                quote = quote,
                unsure = isUnsure,
                unsureReason = unsureReason,
            ),
        )
    }
}
