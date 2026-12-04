package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Talk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.security.MessageDigest
import dev.freellm.LlmException

/**
 * 16/7.1: the personal eval set. Talks with the right change list, scored by code (invented changes, missed changes, wrong targets, a change
 * that should have asked for a yes and did not), and memory questions of the LongMemEval kinds, scored by the words the answer must and must
 * not hold. The files are `eval/examples/talks.json` and `questions.json` (made up, kept in git) and the same two in `eval/personal/` (the owner's own talks and questions, kept
 * out of git). [MindEvalLiveTest] runs them on a real model three times; [EvalSetTest] checks the files and the scorer, and pins the mind's
 * prompts to the last recorded run (`eval/last-run.json`).
 */
object EvalSet {
    val root = File("../eval")

    // ---- the files

    /** A thing memory already holds, shown to the mind as read ahead (its id is what a change's target names). */
    data class Known(val id: String, val title: String, val kind: String, val status: String?, val due: String?)

    /** A change the talk should give. [mentions] are groups of words ("friday|fri") that must all be found in the change; [target] an id, "new" for none, null for any. */
    data class Expected(val action: Proposals.Action, val target: String?, val mentions: List<String>, val optional: Boolean, val needsYes: Boolean?)

    data class TalkCase(
        val id: String, val note: String, val now: String, val known: List<Known>, val turns: List<Pair<String, String>>,
        val expected: List<Expected>, val never: List<String>,
    ) {
        fun talk(): Talk = Talk(0).apply {
            this@TalkCase.turns.forEachIndexed { i, (u, j) -> endTurn(i.toLong(), u, j) }
            for (k in this@TalkCase.known) readAhead[k.id] = FastReads.Ahead(k.id, k.title, listOf(listOfNotNull(k.title, k.status, k.due?.let { "due $it" }).joinToString(", ") + " (${k.kind})"), false)
        }
    }

    enum class QuestionKind { SINGLE, MULTI, TEMPORAL, UPDATE, ABSTAIN }

    /** A memory question: [mustSay] groups that must all be in the answer, [mustNotSay] words that must not; an [QuestionKind.ABSTAIN] answer must say memory does not hold it. */
    data class QuestionCase(val id: String, val kind: QuestionKind, val question: String, val mustSay: List<String>, val mustNotSay: List<String>, val skip: Boolean)

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.list(k: String) = (this[k] as? JsonArray).orEmpty()
    private fun JsonObject.strings(k: String) = list(k).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    fun talks(text: String): List<TalkCase> = (Json.parseToJsonElement(text) as JsonArray).map { e ->
        val o = e as JsonObject
        TalkCase(
            id = o.s("id")!!, note = o.s("note").orEmpty(), now = o.s("now") ?: "Monday 2026-12-07 18:00 (Asia/Kolkata)",
            known = o.list("known").map { k -> (k as JsonObject).let { Known(it.s("id")!!, it.s("title")!!, it.s("kind") ?: "Task", it.s("status"), it.s("due")) } },
            turns = o.list("talk").map { t -> (t as JsonObject).let { (it.s("user").orEmpty()) to (it.s("jarvis").orEmpty()) } },
            expected = o.list("expected").map { x ->
                (x as JsonObject).let {
                    Expected(Proposals.Action.parse(it.s("action")!!) ?: error("${o.s("id")}: unknown action ${it.s("action")}"), it.s("target"), it.strings("mentions"), it.b("optional") == true, it.b("needs_yes"))
                }
            },
            never = o.strings("never"),
        )
    }

    fun questions(text: String): List<QuestionCase> = (Json.parseToJsonElement(text) as JsonArray).map { e ->
        val o = e as JsonObject
        QuestionCase(o.s("id")!!, QuestionKind.valueOf(o.s("kind")!!.uppercase()), o.s("question")!!, o.strings("must_say"), o.strings("must_not_say"), o.b("skip") == true)
    }

    /** Every file of [name] ("talks", "questions") in examples and personal: (where, text). */
    fun files(name: String): List<Pair<String, String>> = listOf("examples", "personal").mapNotNull { dir ->
        File(root, "$dir/$name.json").takeIf { it.exists() }?.let { "$dir/$name.json" to it.readText() }
    }

    // ---- scoring talks

    /**
     * One talk's score. A matched change with the wrong target counts as wrong, not correct. [error]: the model never answered (busy, timed out,
     * rate-limited after the retries): the case is not scored at all, so an API failure is never counted as a missed change.
     */
    data class TalkScore(
        val id: String, val correct: Int, val required: Int, val missed: List<String>, val wrongTarget: List<String>, val invented: List<String>,
        val extraUnsure: Int, val flagWrong: List<String>, val forbidden: List<String>, val error: String? = null,
    ) {
        val clean get() = error == null && missed.isEmpty() && wrongTarget.isEmpty() && invented.isEmpty() && flagWrong.isEmpty() && forbidden.isEmpty()
        /** What a run got, for telling runs apart (flaky cases). */
        val outcome get() = listOf(missed, wrongTarget, invented, flagWrong, forbidden).joinToString("|") { it.sorted().joinToString(",") }
    }

    private fun hay(p: Proposals.Proposal) = " " + Proposals.normalize(listOfNotNull(p.what, p.whenText, p.target, p.quote).joinToString(" ")) + " "

    /** Whether every group of [mentions] has a word (or words) found whole in [p]. */
    fun mentions(p: Proposals.Proposal, mentions: List<String>): Boolean {
        val h = hay(p)
        return mentions.all { group -> group.split('|').any { w -> Proposals.normalize(w).let { it.isNotEmpty() && " $it " in h } } }
    }

    private fun targetId(p: Proposals.Proposal) = p.target?.substringBefore(':')?.trim()?.takeIf { it.isNotEmpty() }

    /** Scores [got] (the list as the Capture would hold it, [Questions.mark]ed) against [case]. */
    fun score(case: TalkCase, got: List<Proposals.Proposal>): TalkScore {
        val left = got.toMutableList()
        var correct = 0
        val missed = mutableListOf<String>(); val wrong = mutableListOf<String>(); val flag = mutableListOf<String>()
        for ((i, x) in case.expected.withIndex()) {
            val label = "${i + 1}:${x.action.word}"
            val p = left.firstOrNull { it.action == x.action && mentions(it, x.mentions) }
            if (p == null) { if (!x.optional) missed += label; continue }
            left -= p
            val targetOk = when (x.target) { null -> true; "new" -> targetId(p) == null; else -> targetId(p) == x.target }
            if (!targetOk) { wrong += label; continue }
            if (x.needsYes != null && ReadBack.needsYes(p) != x.needsYes) flag += label
            correct++
        }
        val invented = left.filter { it.sure }.map { "${it.action.word}: ${it.what.take(40)}" }
        val forbidden = case.never.filter { w -> got.any { " ${Proposals.normalize(w)} " in hay(it) } }
        return TalkScore(case.id, correct, case.expected.count { !it.optional }, missed, wrong, invented, left.count { !it.sure }, flag, forbidden)
    }

    /** A case the model never answered: kept apart from the scored ones. */
    fun errored(case: TalkCase, message: String) = TalkScore(case.id, 0, 0, emptyList(), emptyList(), emptyList(), 0, emptyList(), emptyList(), error = message)

    // ---- scoring questions

    /** Words that say memory does not hold it. */
    val ABSTAIN_WORDS = listOf("don't know", "do not know", "no record", "not in your memory", "not in memory", "nothing about", "can't find", "cannot find", "couldn't find", "could not find", "no mention", "haven't told", "have not told", "not sure")

    data class QuestionScore(val id: String, val pass: Boolean, val why: String)

    fun score(case: QuestionCase, answer: String): QuestionScore {
        val a = " " + Proposals.normalize(answer) + " "
        val low = answer.lowercase()
        val bad = case.mustNotSay.filter { " ${Proposals.normalize(it)} " in a }
        if (bad.isNotEmpty()) return QuestionScore(case.id, false, "said ${bad.joinToString()}")
        if (case.kind == QuestionKind.ABSTAIN) {
            return if (ABSTAIN_WORDS.any { it in low }) QuestionScore(case.id, true, "abstained") else QuestionScore(case.id, false, "answered instead of saying it does not know")
        }
        val missing = case.mustSay.filter { g -> g.split('|').none { w -> " ${Proposals.normalize(w)} " in a } }
        return if (missing.isEmpty()) QuestionScore(case.id, true, "ok") else QuestionScore(case.id, false, "missing ${missing.joinToString()}")
    }

    // ---- a whole run

    /** A run's numbers over the cases the model answered; [errors] counts the ones it never did (not in the other numbers). */
    data class Summary(val precision: Double, val recall: Double, val wrongTargets: Int, val invented: Int, val flagWrong: Int, val forbidden: Int, val missed: Int, val errors: Int = 0)

    fun summary(all: List<TalkScore>): Summary {
        val scores = all.filter { it.error == null }
        val correct = scores.sumOf { it.correct }
        val wrong = scores.sumOf { it.wrongTarget.size }
        val invented = scores.sumOf { it.invented.size }
        val required = scores.sumOf { it.required }
        return Summary(
            precision = if (correct + wrong + invented == 0) 1.0 else correct.toDouble() / (correct + wrong + invented),
            recall = if (required == 0) 1.0 else minOf(1.0, correct.toDouble() / required),
            wrongTargets = wrong, invented = invented, flagWrong = scores.sumOf { it.flagWrong.size }, forbidden = scores.sumOf { it.forbidden.size },
            missed = scores.sumOf { it.missed.size }, errors = all.size - scores.size,
        )
    }

    /** The cases whose outcome was not the same in every run they were answered in (a run with an error does not make a case flaky). */
    fun flaky(runs: List<List<TalkScore>>): List<String> = runs.flatten().filter { it.error == null }.groupBy { it.id }.filter { (_, s) -> s.map { it.outcome }.distinct().size > 1 }.keys.sorted()

    // ---- calling a free model

    /** Whether a failed call is worth another try after a wait: the model was busy or timed out, or the per-minute limit hit (not a day's limit, a bad key or a gone model). */
    fun retryable(e: Throwable) = e is LlmException && e.daily == null && (e.unavailable || e.quota)

    /**
     * Calls a free model the way its limits allow: at most one call per [gapMs], and a [retryable] failure tried again after each of [waitsMs]
     * in turn before it is given up. After [stopAfter] calls in a row given up on the quota, the quota is taken as used up for now
     * ([quotaGone]) and every later call fails at once with [QuotaGone], so a spent key is not hammered for an hour. [clock] and [sleep] are
     * the real time and `delay` in a run, fakes in [EvalSetTest].
     */
    class Caller(
        private val gapMs: Long, private val waitsMs: List<Long>, private val clock: () -> Long, private val stopAfter: Int = 3,
        private val sleep: suspend (Long) -> Unit,
    ) {
        private var last: Long? = null
        private var quotaStreak = 0
        /** The quota gave out on [stopAfter] calls in a row: no more calls are made. */
        val quotaGone get() = quotaStreak >= stopAfter
        /** How many tries were made again. */
        var retries = 0
            private set

        suspend fun <T> call(block: suspend () -> T): T {
            if (quotaGone) throw QuotaGone()
            var attempt = 0
            while (true) {
                last?.let { val wait = it + gapMs - clock(); if (wait > 0) sleep(wait) }
                last = clock()
                try {
                    return block().also { quotaStreak = 0 }
                } catch (e: Exception) {
                    if (!retryable(e) || attempt >= waitsMs.size) {
                        quotaStreak = if (e is LlmException && e.quota) quotaStreak + 1 else 0
                        throw e
                    }
                    sleep(waitsMs[attempt++]); retries++
                }
            }
        }
    }

    /** Thrown instead of calling once [Caller.quotaGone]. */
    class QuotaGone : Exception("not called: the quota gave out on the calls before this one; run the eval again when it resets")

    // ---- the pin

    /** Everything the mind is told that the eval measures: change one, run the eval again (it records this hash in `eval/last-run.json`). */
    fun promptHash(): String {
        val text = MindPrompts.text() // 20/2.3: the app keeps the same text (and a short hash of it) to know when a grade is stale
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    val lastRun = File(root, "last-run.json")
}
