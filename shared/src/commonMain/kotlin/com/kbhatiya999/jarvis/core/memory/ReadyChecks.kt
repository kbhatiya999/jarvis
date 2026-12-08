package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Origin
import com.kbhatiya999.jarvis.core.memory.local.Intention

/**
 * 40/6.2 and 40/6.3 What the phone raises on its own about the day, as the wake's candidates, pure. Three kinds, all made by the phone from facts it already holds, none written to the graph:
 *
 * - **readiness** ([readiness]): a short lead before an anchor, a routine slot or an appointment with open prerequisites (`DEPENDS_ON`) or blockers (`BLOCKS`): "Dinner at 20:00: are the dishes and cloths ready?";
 * - **the deadline sentinel, before** ([before]): a hard deadline with no step planned (or squeezed by [Lookahead]) is warned about once per stage ahead of time, 3 days then 1 day (a Project 7, 3 and 1);
 * - **the deadline sentinel, after** ([after]): a hard deadline that passed gets one short, guilt-free renegotiation in plain words. The phone never moves the date: what the person answers is queued for Gemini.
 *
 * Each is an [Intention] by `phone` whose `moveId` starts with [READY_PREFIX], [SENTINEL_PREFIX] or [AFTER_PREFIX] and whose `reason` holds the fixed words, so the planner and the wake handle it like a routine slot:
 * it goes through [SpeakPolicy.decide] (quiet hours, the ask windows of 40/4.1, the budget, the ledger), needs no model (the words are fixed, as the heavy question's are) and an ignored one counts in the
 * [Neglect] store like any other raise (`Origin.READINESS` and `Origin.SENTINEL` are items that strike).
 */
object ReadyChecks {
    const val READY_PREFIX = "ready:"
    const val SENTINEL_PREFIX = "sentinel:"
    const val AFTER_PREFIX = "sentinel-after:"

    const val ACTION_READY = "readiness"
    const val ACTION_SENTINEL = "sentinel"

    /** The level the gate sees for a readiness check and a sentinel raise (a talk that earns a voice, but not an emergency). */
    const val URGENCY = 2

    /** How long before the prerequisites are due the check comes (a setting, 15 to 120 minutes). */
    const val DEFAULT_LEAD_MIN = 45
    const val MIN_LEAD_MIN = 15
    const val MAX_LEAD_MIN = 120

    /** A deadline that passed this long ago is the Stuck card's business, not a fresh renegotiation. */
    const val AFTER_DAYS = 3

    /** The renegotiation comes this long after the time (a deadline that has just passed is not pounced on). */
    const val AFTER_DELAY_MS = 60 * 60_000L

    private const val DAY_MS = 86_400_000L

    fun isDerived(moveId: String?): Boolean = originOf(moveId) != null

    /** The origin a derived step is raised as, or null for any other step. */
    fun originOf(moveId: String?): Origin? = when {
        moveId == null -> null
        moveId.startsWith(READY_PREFIX) -> Origin.READINESS
        moveId.startsWith(AFTER_PREFIX) || moveId.startsWith(SENTINEL_PREFIX) -> Origin.SENTINEL
        else -> null
    }

    /** What an item with a time needs before it starts. [readyByMs] is when the prerequisites must be done (an anchor's `ready_by`), else [atMs]. [prepLeadMin] optionally enables & sizes advance prep nudges per item. */
    data class Source(
        val id: String,
        val title: String,
        val atMs: Long,
        val readyByMs: Long?,
        val needs: List<String>,
        val blockedBy: List<String>,
        val visibility: String = "normal",
        val prepLeadMin: Int? = null,
    ) {
        val hasPrepLead get() = (prepLeadMin ?: 0) > 0
        val deadlineMs get() = readyByMs?.takeIf { it < atMs } ?: atMs
        val open get() = needs.isNotEmpty() || blockedBy.isNotEmpty() || hasPrepLead
        fun effectiveLeadMs(defaultLeadMs: Long): Long = prepLeadMin?.takeIf { it > 0 }?.let { it * 60_000L } ?: defaultLeadMs
    }

    private fun joinNames(names: List<String>): String = when (names.size) { 0 -> ""; 1 -> names[0]; else -> names.dropLast(1).joinToString(", ") + " and " + names.last() }

    /** "Dinner at 20:00: are the dishes and cloths ready?" (a private item: "Something private at 20:00: is it ready?"). [time] writes a time of the day ("20:00"). */
    fun readyWords(s: Source, time: (Long) -> String): String {
        val at = time(s.atMs)
        if (s.visibility != "normal") return "Something private at $at: is it ready?"
        val who = s.title.trim().ifEmpty { "Something" }
        return when {
            s.needs.isNotEmpty() && s.blockedBy.isEmpty() -> "$who at $at: are ${joinNames(s.needs)} ready?"
            s.needs.isNotEmpty() -> "$who at $at: are ${joinNames(s.needs)} ready, and is ${joinNames(s.blockedBy)} out of the way?"
            s.blockedBy.isNotEmpty() -> "$who at $at: is ${joinNames(s.blockedBy)} out of the way?"
            else -> "Prep for $who at $at."
        }
    }

    /** "Needs first: a; b · In the way: c" (the same line [ItemHome.dependLine] writes), for a source that may be an anchor with no catalogue entry of its own. */
    fun dependLine(s: Source): String =
        listOfNotNull(s.needs.takeIf { it.isNotEmpty() }?.let { "Needs first: " + it.joinToString("; ") }, s.blockedBy.takeIf { it.isNotEmpty() }?.let { "In the way: " + it.joinToString("; ") }).joinToString(" · ")

    /** The key a local "ready" answer is kept under: the item and the time it starts, so the next day's check is new. */
    fun ackKey(id: String, atMs: Long): String = "$id@$atMs"

    /**
     * The readiness checks that may be raised: each source with open prerequisites or blockers, not yet started, not answered "ready" today ([acked], by [ackKey]), raised [leadMs] before its deadline. A check whose
     * time has come is due now. Sorted by time.
     */
    fun readiness(sources: List<Source>, now: Long, leadMs: Long, acked: Set<String>, time: (Long) -> String): List<Intention> =
        sources.filter { it.open && it.atMs > now && ackKey(it.id, it.atMs) !in acked }.map { s ->
            Intention(s.id, s.title, s.deadlineMs - s.effectiveLeadMs(leadMs), ACTION_READY, readyWords(s, time), READY_PREFIX + ackKey(s.id, s.atMs), s.visibility, "phone")
        }.sortedBy { it.dueMs }

    /** Sources whose prep/readiness window has arrived and have not yet started or been acked. */
    fun dueCards(sources: List<Source>, now: Long, defaultLeadMs: Long, acked: Set<String>): List<Source> =
        sources.filter {
            it.open && it.atMs > now &&
                it.deadlineMs - it.effectiveLeadMs(defaultLeadMs) <= now &&
                ackKey(it.id, it.atMs) !in acked
        }.sortedBy { it.deadlineMs }

    /** A hard deadline as the sentinel sees it. [planned] is true when a step is planned for it; [squeezed] when the lookahead says there is little room before it. */
    data class Deadline(
        val id: String, val title: String, val dueMs: Long, val hard: Boolean, val kind: String = "Task", val visibility: String = "normal", val planned: Boolean = false, val squeezed: Boolean = false,
    )

    /** The days before the deadline at which it is warned about: 3 then 1, and a week before for a Project (a bigger piece of work needs more notice). */
    fun leadDays(kind: String): List<Int> = if (kind == "Project") listOf(7, 3, 1) else listOf(3, 1)

    private fun raisedSince(ledger: Ledger, id: String, at: Long) = ledger.rows.any { it.item == id && it.origin == Origin.SENTINEL && it.at >= at }

    /**
     * The warnings ahead of a hard deadline that has no step planned (or is squeezed). The stage is the latest of its days that has begun; it is raised once (the ledger has no sentinel row of the item since the
     * stage began) and a stage still ahead is planned for. A stage that has begun is due about now, so the planner finds it. Pure; [time] writes the time of the deadline.
     */
    fun before(deadlines: List<Deadline>, now: Long, ledger: Ledger, describe: (Long) -> String): List<Intention> =
        deadlines.filter { it.hard && it.dueMs > now && (!it.planned || it.squeezed) }.mapNotNull { d ->
            val stages = leadDays(d.kind).map { d.dueMs - it * DAY_MS }.sorted()
            val begun = stages.lastOrNull { it <= now }
            val next = stages.firstOrNull { it > now }
            val at = when {
                begun != null && !raisedSince(ledger, d.id, begun) -> maxOf(begun, now - 60_000L)
                next != null -> next
                else -> return@mapNotNull null
            }
            Intention(d.id, d.title, at, ACTION_SENTINEL, beforeWords(d, describe), SENTINEL_PREFIX + d.id + "@" + d.dueMs + "@" + at, d.visibility, "phone")
        }

    fun beforeWords(d: Deadline, describe: (Long) -> String): String {
        if (d.visibility != "normal") return "A deadline is coming up, ${describe(d.dueMs)}, and little is planned for it. Plan a step now?"
        val t = d.title.trim()
        return if (d.planned) "$t is due ${describe(d.dueMs)} and there is little room before it. Plan some time for it?"
        else "$t is due ${describe(d.dueMs)} and nothing is planned to move it forward. Plan a step now?"
    }

    /**
     * The one renegotiation after a miss: a hard deadline that passed within [AFTER_DAYS] days, not on the Stuck card ([stuck]) and not already asked about in the morning brief ([asked]), raised once
     * ([AFTER_DELAY_MS] after its time). The phone offers words and queues the answer; it never moves the date.
     */
    fun after(deadlines: List<Deadline>, now: Long, ledger: Ledger, stuck: Set<String>, asked: Set<String>): List<Intention> =
        deadlines.filter { d ->
            d.hard && d.dueMs < now && now - d.dueMs <= AFTER_DAYS * DAY_MS && d.id !in stuck && d.id !in asked && d.dueMs + AFTER_DELAY_MS <= now &&
                !raisedSince(ledger, d.id, d.dueMs) && !ledger.answeredSince(d.id, d.dueMs)
        }.map { d -> Intention(d.id, d.title, maxOf(d.dueMs + AFTER_DELAY_MS, now - 60_000L), ACTION_SENTINEL, afterWords(d), AFTER_PREFIX + d.id + "@" + d.dueMs, d.visibility, "phone") }

    /** "The deadline for X passed. Shift it, or do a bit more each day?" (a private item: "A deadline passed."). */
    fun afterWords(d: Deadline): String =
        if (d.visibility != "normal") "A deadline passed. Shift it, or do a bit more each day?" else "The deadline for ${d.title.trim()} passed. Shift it, or do a bit more each day?"

    /** The sentences the person can answer with, for the voice to offer in its own words; the phone never acts on them, they are queued ([Suggest.say]-style). */
    fun sayPhrases(title: String): List<String> = listOf("Shift the deadline of $title to next Friday", "Do a bit more of $title each day", "Drop $title")

    /** The voice's rule for a talk that opens with these words: ask only that, pass the answer on and never decide a date. */
    fun voiceRule(moveId: String?, title: String): String = when {
        moveId == null -> ""
        moveId.startsWith(READY_PREFIX) ->
            "THIS IS A READINESS CHECK: ask only that one question and stop. If they say it is ready or done, say a few kind words and stop; nothing is saved. If not yet, ask what is missing, pass their words to consult_mind (kind note), and end. Never set a time or change anything yourself."
        moveId.startsWith(AFTER_PREFIX) ->
            "THIS IS A SHORT RENEGOTIATION, WITHOUT BLAME: ask only that one question and stop. They may say: " + sayPhrases(title).joinToString("; ") { "\"$it\"" } +
                ". Pass whatever they say to consult_mind (kind note). Never pick or move a date yourself; the phone only queues it for Gemini."
        moveId.startsWith(SENTINEL_PREFIX) ->
            "THIS IS A HEADS-UP BEFORE A DEADLINE: say it in one sentence and one question, then stop. If they name a step or a time, pass their words to consult_mind (kind note). Never pick a date yourself."
        else -> ""
    }
}
