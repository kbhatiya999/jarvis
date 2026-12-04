package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.SpeakPolicy.Channel

/**
 * 30/6.2 The weekly behaviour page: what Jarvis did in the last 7 days and how the person took it, as numbers to tune by. Pure: the [Ledger] (what was raised and how it went), the daily [Tally] of the wake
 * log (how many looks were made, how many stayed silent, how many model runs they cost) and the tuning of 30/6.3 in, a [Report] out.
 *
 * - **talks** and **notifications**: distinct batches by voice and by quiet notification (one talk about three items is one), not the ones never delivered and not the person's own timers;
 * - **digests**: distinct items kept for the digest;
 * - **answered** and **ignored**: how those talks and notifications ended (a "not now" counts as ignored; one still waiting counts as neither);
 * - **silent looks**: wakes that ended without a word (nothing to raise, held, nothing changed), **requests spent**: the model runs those wakes made.
 */
object Weekly {
    const val DAYS = 7

    /** One local day of the wake log: wakes made, how many ended silent, model runs asked. */
    data class Tally(val woke: Int = 0, val silent: Int = 0, val requests: Int = 0) {
        operator fun plus(o: Tally) = Tally(woke + o.woke, silent + o.silent, requests + o.requests)
    }

    data class Report(
        val talks: Int, val notifications: Int, val digests: Int, val answered: Int, val ignored: Int, val silentLooks: Int, val requests: Int, val wakes: Int,
        /** What the tuning decided ([Tuning.Table.lines]): the kinds kept for the digest in a part of the day, and the ones that may speak. */
        val tuning: List<String>, val tunedCells: Int,
    ) {
        /** Answered out of the talks and notifications that ended, as a whole percent; null before one ended. */
        val answeredPercent: Int? get() = (answered + ignored).takeIf { it > 0 }?.let { answered * 100 / it }
    }

    fun of(ledger: Ledger, tally: Map<String, Tally>, now: Long, dayOf: (Long) -> String, hourOf: (Long) -> Int): Report {
        val since = now - DAYS * 86_400_000L
        val raises = ledger.rows.filter { it.at >= since && it.origin.spends && it.origin != SpeakPolicy.Origin.HISTORY && it.channel != Channel.DIGEST && it.reaction != Reaction.UNDELIVERED }
        val batches = raises.groupBy { it.channel to it.batch }
        val talks = batches.keys.count { it.first == Channel.VOICE }
        val notes = batches.keys.count { it.first == Channel.NOTIFY }
        val answered = batches.values.count { b -> b.any { it.reaction == Reaction.ANSWERED } }
        val ignored = batches.values.count { b -> b.none { it.reaction == Reaction.ANSWERED } && b.any { it.reaction == Reaction.IGNORED || it.reaction == Reaction.DECLINED } }
        val digests = ledger.rows.filter { it.at >= since && it.channel == Channel.DIGEST && it.origin.kind == SpeakPolicy.Kind.ITEM }.map { it.item }.distinct().size
        val days = (0 until DAYS).map { dayOf(now - it * 86_400_000L) }.toSet()
        val t = tally.filterKeys { it in days }.values.fold(Tally()) { a, b -> a + b }
        val table = Tuning.from(ledger, hourOf)
        return Report(talks, notes, digests, answered, ignored, t.silent, t.requests, t.woke, table.lines(), table.cells.count { it.verdict == Tuning.Verdict.TO_DIGEST || it.verdict == Tuning.Verdict.MAY_SPEAK })
    }

    /** The page's lines, in order, for the screen and the handover: the numbers first, then what the tuning did. */
    fun lines(r: Report): List<String> = buildList {
        add("Talks ${r.talks}, notifications ${r.notifications}, kept for the digest ${r.digests}")
        add("Answered ${r.answered}, ignored ${r.ignored}" + (r.answeredPercent?.let { " ($it% answered)" } ?: ""))
        add("Looks that stayed silent ${r.silentLooks} of ${r.wakes}, model requests spent ${r.requests}")
        if (r.tuning.isEmpty()) add("Tuning: no kind has enough answers yet (${Tuning.MIN_SAMPLE} needed), so nothing is tuned") else r.tuning.forEach { add("Tuning: $it") }
    }

    // ---- the stored tally

    /** `day=woke,silent,requests` entries as the settings keep them. */
    fun encode(t: Map<String, Tally>): List<String> = t.entries.sortedBy { it.key }.takeLast(14).map { "${it.key}=${it.value.woke},${it.value.silent},${it.value.requests}" }

    fun decode(list: List<String>): Map<String, Tally> = list.mapNotNull { e ->
        val day = e.substringBefore('=', "").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        val n = e.substringAfter('=').split(',').map { it.toIntOrNull() ?: 0 }
        day to Tally(n.getOrElse(0) { 0 }, n.getOrElse(1) { 0 }, n.getOrElse(2) { 0 })
    }.toMap()
}
