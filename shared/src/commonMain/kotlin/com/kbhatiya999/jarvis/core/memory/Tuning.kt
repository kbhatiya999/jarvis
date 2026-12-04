package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel
import kotlin.math.roundToInt

/**
 * 30/6.3 Tuning from what the person did. Pure: the [Ledger] in, a table of response rates out. For each kind of thing Jarvis raises (the planned step's action: remind, check-in, coach-toward ...; a deadline
 * found by a look is the kind `deadline`) and each part of the day ([IdleLook.dayPart]) it counts how often the person answered. Below [SILENCE_BELOW] the kind goes to the digest in that band; above [SPEAK_ABOVE] it
 * may speak even one level below the voice threshold. A cell needs [MIN_SAMPLE] raises that were reacted to before it says anything, so one ignore never flips a band. An urgency 3 item is never tuned away.
 *
 * What counts: a raise by voice or notification of an origin that strikes (not the person's own timer, not a digest row, not what was never delivered) that ended answered, ignored or declined. The rows
 * come from the phone's own ledger and, after a reinstall, from the graph's `Move.outcome` history ([Ledger.withHistory]); no graph write, no model.
 */
object Tuning {
    const val SILENCE_BELOW = 0.20
    const val SPEAK_ABOVE = 0.60
    const val MIN_SAMPLE = 5

    enum class Verdict { TO_DIGEST, MAY_SPEAK, NEUTRAL, TOO_FEW }

    /** One kind in one part of the day: how many raises were answered out of how many were reacted to. */
    data class Cell(val kind: String, val band: String, val answered: Int, val total: Int) {
        val rate: Double get() = if (total == 0) 0.0 else answered.toDouble() / total
        val percent: Int get() = (rate * 100).roundToInt()
        val verdict: Verdict get() = when {
            total < MIN_SAMPLE -> Verdict.TOO_FEW
            rate < SILENCE_BELOW -> Verdict.TO_DIGEST
            rate > SPEAK_ABOVE -> Verdict.MAY_SPEAK
            else -> Verdict.NEUTRAL
        }
    }

    /** The table: every cell that has at least one reacted raise, most raised first. */
    class Table(val cells: List<Cell> = emptyList()) {
        fun verdict(kind: String, band: String): Verdict = cells.firstOrNull { it.kind == kind && it.band == band }?.verdict ?: Verdict.TOO_FEW
        fun cell(kind: String, band: String): Cell? = cells.firstOrNull { it.kind == kind && it.band == band }

        /** The cells that change what the gate does, for the weekly page: "reminders in the morning: 12% answered, kept for the digest". */
        fun lines(): List<String> = cells.filter { it.verdict == Verdict.TO_DIGEST || it.verdict == Verdict.MAY_SPEAK }.map {
            "${it.kind} in the ${it.band}: ${it.percent}% answered of ${it.total}" + if (it.verdict == Verdict.TO_DIGEST) ", kept for the digest" else ", may speak"
        }

        companion object { val EMPTY = Table() }
    }

    /** What a raise is counted under. */
    fun kindOf(action: String, origin: SpeakPolicy.Origin): String = action.ifBlank { origin.name.lowercase() }

    fun kindOf(c: SpeakPolicy.Candidate): String = kindOf(c.action, c.origin)

    /** The tuning of [ledger]; [hourOf] is the local hour of a time (the clock's), UTC by default. */
    fun from(ledger: Ledger, hourOf: (Long) -> Int = { ((it / 3_600_000L) % 24).toInt() }): Table {
        val counted = ledger.rows.filter {
            it.origin.strikes && it.origin != SpeakPolicy.Origin.ACTED && it.channel != Channel.DIGEST &&
                (it.reaction == Reaction.ANSWERED || it.reaction == Reaction.IGNORED || it.reaction == Reaction.DECLINED)
        }
        return Table(
            counted.groupBy { kindOf(it.action, it.origin) to IdleLook.dayPart(hourOf(it.at)) }
                .map { (k, rs) -> Cell(k.first, k.second, rs.count { it.reaction == Reaction.ANSWERED }, rs.size) }
                .sortedWith(compareByDescending<Cell> { it.total }.thenBy { it.kind }.thenBy { it.band }),
        )
    }
}

/**
 * 30/7.3 The skill's outcome rule as code, so the phone and Gemini ask the same question. The skill's CHECKIN query skips a want with two ignored non-hold Moves in 3 days unless it is a hard deadline in its
 * lead time ([SkillParts.Q_CHECKIN]; `OutcomeRuleTest` holds that the line carries these very numbers). The phone's gate counts the ignored raises of the ledger the same way ([Ledger.ignoredSince]).
 * Urgency 2 or more is, by [Urgency]'s levels, a hard deadline in its lead (or past) or a critical one raised to it: the climb ([Climb]) handles those, so the rule leaves them alone.
 */
object OutcomeRule {
    const val IGNORED_MIN = 2
    const val WINDOW_DAYS = 3
    const val WINDOW_MS = WINDOW_DAYS * 86_400_000L

    /** True when a want with [ignored] ignored raises in the window is left out of the check-in. */
    fun skip(ignored: Int, hardInLead: Boolean): Boolean = ignored >= IGNORED_MIN && !hardInLead
}
