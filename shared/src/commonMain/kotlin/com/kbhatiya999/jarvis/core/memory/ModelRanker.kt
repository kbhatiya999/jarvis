package com.kbhatiya999.jarvis.core.memory

import dev.freellm.ModelRef
import dev.freellm.ModelStats
import dev.freellm.Provider

/** Where a model stands for the ranking. [OK] and [UNTESTED] may run; the others are held back and listed after the ones that may. [LIMIT]: the free requests of its account are used up (or kept for the person's own requests). */
enum class ModelState { OK, UNTESTED, RESTING, LIMIT, FAILED, TOO_SMALL, NO_KEY }

/** One allowed model in a list, in order: [position] is its rank among those that may run (null when held back), with what the screens say about it. */
data class Ranked(
    val ref: ModelRef,
    val option: ModelOption?,
    val state: ModelState,
    val position: Int?,
    val pinned: Boolean,
    val typicalMs: Long?,
    val answered: Int,
    val outOf: Int,
    val restUntil: Long,
    val lastTestAt: Long?,
    val lastTestOk: Boolean?,
    val failNote: String?,
)

/**
 * Puts the allowed models in the order they are tried, from what the phone has seen of each.
 *
 * Who may run: its provider has a key that works, it is not resting after a failure, and its last test did not fail for a reason about the model. Never tested is allowed (it
 * is tested soon). Among those: quick requests go to free models first, then the shortest typical time, then the fewest failures; deep requests go to the most capable first,
 * then the fewest failures, then the shortest typical time, then the newest. A pinned model that may run comes first. The rest follow in the catalogue's order.
 * Answer quality is not measured: "capable" is the catalogue's idea ([ModelOption.isCapable]).
 */
object ModelRanker {
    /** The order the person set by hand (the lists' order): no rest, no ranking. A model whose provider has no key is held back, the others are tried in [order]. */
    fun manual(
        order: List<ModelRef>, statsOf: (ModelRef) -> ModelStats, keyUsable: (Provider) -> Boolean, now: Long, custom: Map<Provider, List<String>> = emptyMap(),
        limitUntil: (ModelRef) -> Long = { 0L },
    ): List<Ranked> {
        val listed = ModelCatalog.listed(custom)
        // A used-up daily allowance is a fact, not a ranking: it holds a model back here too.
        val (usable, held) = order.distinct().partition { keyUsable(it.provider) && limitUntil(it) == 0L }
        return (usable + held).mapIndexed { i, ref ->
            val stats = statsOf(ref)
            val t = stats.lastTest
            val may = i < usable.size
            Ranked(
                ref = ref, option = listed.firstOrNull { it.ref == ref },
                state = if (!may) (if (!keyUsable(ref.provider)) ModelState.NO_KEY else ModelState.LIMIT) else if (stats.everAnswered) ModelState.OK else ModelState.UNTESTED,
                position = if (may) i + 1 else null, pinned = false, typicalMs = stats.typicalMs, answered = stats.answered, outOf = stats.outOf,
                restUntil = if (may) 0 else limitUntil(ref), lastTestAt = t?.at, lastTestOk = t?.ok, failNote = null,
            )
        }
    }

    fun order(
        c: TaskClass,
        allowed: List<ModelRef>,
        statsOf: (ModelRef) -> ModelStats,
        keyUsable: (Provider) -> Boolean,
        pinned: ModelRef?,
        now: Long,
        custom: Map<Provider, List<String>> = emptyMap(),
        /** When a model's daily free allowance is back (0: it is not held by one). */
        limitUntil: (ModelRef) -> Long = { 0L },
    ): List<Ranked> {
        val listed = ModelCatalog.listed(custom)
        val index = listed.withIndex().associate { it.value.ref to it.index }
        data class Row(val ref: ModelRef, val option: ModelOption?, val stats: ModelStats, val state: ModelState, val limit: Long = 0L)
        val rows = allowed.distinct().map { ref ->
            val stats = statsOf(ref)
            val state = when {
                !keyUsable(ref.provider) -> ModelState.NO_KEY
                stats.tooLarge(now) -> ModelState.TOO_SMALL
                limitUntil(ref) > 0 -> ModelState.LIMIT
                stats.resting(now) -> ModelState.RESTING
                stats.failedTest -> ModelState.FAILED
                !stats.everAnswered -> ModelState.UNTESTED
                else -> ModelState.OK
            }
            Row(ref, listed.firstOrNull { it.ref == ref }, stats, state, limitUntil(ref))
        }
        fun idx(r: Row) = index[r.ref] ?: Int.MAX_VALUE
        fun tierRank(r: Row) = when (r.option?.tier ?: Tier.UNKNOWN) { Tier.FREE -> 0; Tier.UNKNOWN -> 1; Tier.PAID -> 2 }
        val mayRun = rows.filter { it.state == ModelState.OK || it.state == ModelState.UNTESTED }
        val sorted = when (c) {
            TaskClass.LIGHT -> mayRun.sortedWith(
                compareBy<Row>({ tierRank(it) }, { it.stats.typicalMs ?: Long.MAX_VALUE }, { it.stats.failures }, { idx(it) }),
            )
            TaskClass.HEAVY -> mayRun.sortedWith(
                compareBy<Row> { if (it.option?.isCapable == true) 0 else 1 }
                    .thenBy { it.stats.failures }
                    .thenBy { it.stats.typicalMs ?: Long.MAX_VALUE }
                    .thenByDescending { it.option?.released ?: "" }
                    .thenBy { idx(it) },
            )
        }
        val first = sorted.firstOrNull { it.ref == pinned }
        val ordered = if (first != null) listOf(first) + sorted.filter { it !== first } else sorted
        val held = rows.filter { it !in mayRun }.sortedWith(compareBy<Row>({ it.state.ordinal }, { idx(it) }))
        return (ordered + held).mapIndexed { i, r ->
            val ranked = i < ordered.size
            val t = r.stats.lastTest
            Ranked(
                ref = r.ref, option = r.option, state = r.state, position = if (ranked) i + 1 else null, pinned = r.ref == pinned,
                typicalMs = r.stats.typicalMs, answered = r.stats.answered, outOf = r.stats.outOf, restUntil = if (r.state == ModelState.LIMIT) r.limit else r.stats.restUntil,
                lastTestAt = t?.at, lastTestOk = t?.ok, failNote = if (r.state == ModelState.FAILED) "failed its last test" else null,
            )
        }
    }
}
