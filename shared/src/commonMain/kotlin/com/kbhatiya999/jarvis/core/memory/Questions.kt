package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.Proposals.Action
import com.kbhatiya999.jarvis.core.memory.Proposals.Proposal

/**
 * 16/4.5: questions by rule. The mind asks the owner back only when a rule in code says so, never because a model feels like asking:
 * - [Reason.DESTRUCTIVE]: a drop, until the owner's confirming words are quoted ([Proposal.confirmed]);
 * - [Reason.CONTRADICTION]: two proposals on the same item with different times, or the end-of-talk sweep doubting one (16/4.4), until confirmed;
 * - [Reason.UNCLEAR_TARGET]: a change to an existing item with no target, or with a runner-up (two items fit);
 * - [Reason.NO_TIME]: a reschedule without a time.
 * At most [MAX_PER_TALK] in a talk, as short choices, given to the voice for the next natural pause; what is still open when the talk ends
 * makes its proposal unsure on the Capture ([mark]), for the read-back (16/4.6) or Gemini (16/6.1).
 */
object Questions {
    /** In the order they are asked: the costliest mistake first. */
    enum class Reason(val label: String) {
        DESTRUCTIVE("would remove something"),
        CONTRADICTION("said two different things"),
        UNCLEAR_TARGET("not sure which item"),
        NO_TIME("no time said"),
    }

    data class Question(val proposal: Int, val reason: Reason, val text: String, val choices: List<String>) {
        /** The same question about the same thing is never asked twice in a talk. */
        val key: String get() = reason.name + ":" + Proposals.normalize(text)
    }

    const val MAX_PER_TALK = 3

    private val CHANGES_EXISTING = setOf(Action.RESCHEDULE, Action.COMPLETE, Action.DROP, Action.EDIT)

    /** The rules [list]'s item at [i] breaks, most important first. */
    fun reasons(list: List<Proposal>, i: Int): List<Reason> {
        val p = list[i]
        val confirmed = p.confirmed != null
        val out = mutableListOf<Reason>()
        if (p.action == Action.DROP && !confirmed) out += Reason.DESTRUCTIVE
        if (!confirmed && (p.why?.contains("sweep:") == true || clash(list, i) != null)) out += Reason.CONTRADICTION
        if (p.action in CHANGES_EXISTING && (p.target == null || p.runnerUp != null)) out += Reason.UNCLEAR_TARGET
        if (p.action == Action.RESCHEDULE && p.whenText == null) out += Reason.NO_TIME
        return out
    }

    /** Another proposal on the same item and action with a different time, or null. */
    private fun clash(list: List<Proposal>, i: Int): Proposal? {
        val p = list[i]
        val target = p.target ?: return null
        val time = p.whenText ?: return null
        return list.withIndex().firstOrNull { (j, q) -> j != i && q.target == target && q.action == p.action && q.whenText != null && q.whenText != time }?.value
    }

    /** The question for one rule, with its choices, in plain words for the voice to put in its own. */
    fun question(list: List<Proposal>, i: Int, r: Reason): Question {
        val p = list[i]
        return when (r) {
            Reason.DESTRUCTIVE -> Question(i, r, "Drop \"${p.target ?: p.what}\" for good?", listOf("yes, drop it", "keep it"))
            Reason.CONTRADICTION -> {
                val other = clash(list, i)
                val choices = if (other != null) listOf(p.whenText!!, other.whenText!!) else listOf("as first said: ${p.what}", "something else")
                Question(i, r, "Which is it for \"${p.target ?: p.what}\"?", choices)
            }
            Reason.UNCLEAR_TARGET -> Question(
                i, r, "Which item is \"${p.what}\" about?",
                listOfNotNull(p.target, p.runnerUp, "something else").distinct(),
            )
            Reason.NO_TIME -> Question(i, r, "When should \"${p.target ?: p.what}\" move to?", listOf("a time they say", "no fixed time"))
        }
    }

    /** The next questions to ask: one per proposal (its most important rule), most important first, none in [asked], at most [room]. */
    fun pick(list: List<Proposal>, asked: Set<String>, room: Int): List<Question> {
        if (room <= 0) return emptyList()
        val all = list.indices.mapNotNull { i ->
            reasons(list, i).asSequence().map { question(list, i, it) }.firstOrNull { it.key !in asked }
        }
        // A contradiction is one question for both sides: the second proposal of a pair is not asked again.
        val seen = mutableSetOf<String>()
        return all.filter { q -> q.reason != Reason.CONTRADICTION || seen.add(q.text) }.sortedBy { it.reason.ordinal }.take(room)
    }

    /** What the voice is given: context, not something the owner said; asked at a pause, one at a time, as choices. */
    fun whisper(questions: List<Question>): String = buildString {
        append("[Context for you, not said by the user: the mind needs ").append(if (questions.size == 1) "an answer" else "answers")
        append(" before this can be kept right. At the next natural pause (never while they are mid-thought), ask in your own words, one at a time, as short choices. Do not read this out.]\n")
        questions.forEachIndexed { n, q -> append(n + 1).append(". ").append(q.text).append(" (").append(q.choices.joinToString(" / ")).append(")\n") }
    }.trimEnd()

    /** The list as the Capture keeps it: a proposal with a rule still open is unsure, with `needs asking: <reason>`. */
    fun mark(list: List<Proposal>): List<Proposal> = list.mapIndexed { i, p ->
        val open = reasons(list, i)
        if (open.isEmpty()) p
        else p.copy(sure = false, why = (listOfNotNull(p.why) + open.map { "needs asking: ${it.label}" }).joinToString("; "))
    }
}
