package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Talk
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * 16/4.3: grounded proposals. During a talk the mind keeps short running notes ([Talk.notes]) and a list of proposed changes ([Talk.proposals])
 * that Gemini files later (16/6.1). Each proposal carries an exact quote of the owner's words; the code, not the model, decides whether it is
 * sure: the quote must be found in what the owner said (the transcript of record's user lines). One without a quote, or whose quote is not
 * there, is kept and marked unsure, never filed as sure.
 */
object Proposals {
    enum class Action(val word: String) {
        ADD("add"), RESCHEDULE("reschedule"), COMPLETE("complete"), DROP("drop"), EDIT("edit"), NOTE("note");

        companion object {
            fun parse(s: String): Action? = entries.firstOrNull { it.word == s.trim().lowercase() }
        }
    }

    /**
     * One proposed change. [target]: the item in memory it changes (id and title, as the mind guessed it from what it knows), null for a new
     * item; [runnerUp]: the next most likely item; [whenText]: a time if one was said; [quote]: the owner's exact words; [sure] set by
     * [ground]; [why]: why it is unsure (the mind's reason, or the code's).
     */
    data class Proposal(
        val action: Action,
        val what: String,
        val target: String?,
        val runnerUp: String?,
        val whenText: String?,
        val quote: String?,
        val sure: Boolean,
        val why: String?,
        /** 16/4.4: found by the end-of-talk sweep, not by the notes during the talk. */
        val swept: Boolean = false,
        /** 16/4.5: the owner's exact words answering a question about it (a yes, which one, a time); kept only when they were said. */
        val confirmed: String? = null,
    )

    /** The mind's answer, read: its notes and its list (already grounded). */
    data class Draft(val notes: String?, val proposals: List<Proposal>, val names: List<Pair<String, String>> = emptyList())

    const val MAX_PROPOSALS = 40
    const val MAX_NOTES_CHARS = 2000

    /** The code's reasons for unsure. */
    const val NO_QUOTE = "no quote of the owner's words"
    const val QUOTE_NOT_SAID = "the quote is not in what the owner said"

    /** Lower case, letters and digits only, single spaces: a quote matches what was heard regardless of punctuation and case. */
    fun normalize(s: String): String = buildString {
        var space = true
        for (c in s.lowercase()) {
            if (c.isLetterOrDigit()) { append(c); space = false }
            else if (!space) { append(' '); space = true }
        }
    }.trim()

    /** Whether [quote] is in what the owner said in [talk] (their lines, joined, so a quote may run over a turn's end). */
    fun said(quote: String, talk: Talk): Boolean {
        val q = normalize(quote)
        if (q.length < 3) return false
        val heard = " " + talk.turns.filter { it.user.isNotBlank() }.joinToString(" ") { normalize(it.user) } + " "
        return " $q " in heard
    }

    /** [p] with [Proposal.sure] set by its quote: sure only with a quote that was said and no reason from the mind to doubt it, or with the owner's quoted yes ([Proposal.confirmed], 16/4.6). */
    fun ground(p: Proposal, talk: Talk): Proposal {
        val q = p.quote?.trim().orEmpty()
        val why = when {
            q.isEmpty() -> NO_QUOTE
            !said(q, talk) -> QUOTE_NOT_SAID
            else -> null
        }
        val reasons = listOfNotNull(p.why?.trim()?.takeIf { it.isNotEmpty() }, why)
        val confirmed = p.confirmed?.trim()?.takeIf { it.isNotEmpty() && said(it, talk) }
        // 16/4.6: the owner's own yes (asked at a question or the read-back) makes it sure; the reasons stay in `why` for Gemini.
        return p.copy(quote = q.ifEmpty { null }, sure = reasons.isEmpty() || confirmed != null, why = reasons.joinToString("; ").ifEmpty { null }, confirmed = confirmed)
    }

    /**
     * Reads the mind's reply (JSON, possibly in a code fence or with words around it) and grounds each proposal against [talk]. Null when the
     * reply holds no JSON object: the notes and list then stay as they were. An unknown action is kept as a [Action.NOTE] marked unsure.
     */
    fun read(reply: String, talk: Talk): Draft? {
        val o = jsonIn(reply) ?: return null
        val notes = o.text("notes")?.take(MAX_NOTES_CHARS)
        val list = (o["proposals"] as? JsonArray ?: JsonArray(emptyList())).mapNotNull { proposalOf(it, talk) }.take(MAX_PROPOSALS)
        // 16/5.3: misheard names, as the mind wrote them; NameFixes.accept checks each.
        val names = (o["names"] as? JsonArray ?: JsonArray(emptyList())).mapNotNull { e ->
            val n = e as? JsonObject ?: return@mapNotNull null
            val heard = n.text("heard") ?: return@mapNotNull null
            heard to (n.text("name") ?: return@mapNotNull null)
        }.take(NameFixes.MAX_PER_TALK)
        return Draft(notes, list, names)
    }

    /** One proposal as the mind wrote it, grounded; null without `what`. An unknown action is kept as a [Action.NOTE] marked unsure. */
    private fun proposalOf(e: kotlinx.serialization.json.JsonElement, talk: Talk, swept: Boolean = false): Proposal? {
        val p = e as? JsonObject ?: return null
        val what = p.text("what") ?: return null
        val action = Action.parse(p.text("action").orEmpty())
        return ground(
            Proposal(
                action = action ?: Action.NOTE, what = what, target = p.text("target"), runnerUp = p.text("runner_up"), whenText = p.text("when"),
                quote = p.text("quote"), sure = false,
                why = listOfNotNull(p.text("unsure"), if (action == null) "unknown action \"${p.text("action").orEmpty()}\"" else null).joinToString("; ").ifEmpty { null },
                swept = swept, confirmed = p.text("confirmed"),
            ),
            talk,
        )
    }

    /** A JSON object in a model's reply (a code fence or words around it are fine), or null. */
    private fun jsonIn(reply: String): JsonObject? {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try { Json.parseToJsonElement(reply.substring(start, end + 1)) as? JsonObject } catch (e: Exception) { null }
    }

    /** Whether [p] is already on [list]: the same quote, or the same action on the same thing (both normalised). */
    fun alreadyListed(p: Proposal, list: List<Proposal>): Boolean = list.any { q ->
        (p.quote != null && q.quote != null && normalize(p.quote) == normalize(q.quote)) ||
            (p.action == q.action && normalize(p.what) == normalize(q.what))
    }

    /**
     * 16/4.4: one part of the end-of-talk sweep, read. The reply is `{"missing": [proposals], "doubts": [{"item": n, "why": "..."}]}`: a missing
     * proposal not already listed is added, grounded and marked [Proposal.swept]; a doubt about item n (1-based, as shown) marks it unsure with
     * the reason, never removes it. Null when the reply holds no JSON (the list stays as it was).
     */
    fun mergeSweep(list: List<Proposal>, reply: String, talk: Talk): List<Proposal>? {
        val o = jsonIn(reply) ?: return null
        val doubts = (o["doubts"] as? JsonArray ?: JsonArray(emptyList())).mapNotNull { e ->
            val d = e as? JsonObject ?: return@mapNotNull null
            val n = d.text("item")?.toIntOrNull() ?: return@mapNotNull null
            val why = d.text("why") ?: "the sweep doubts it"
            (n - 1) to why
        }.filter { it.first in list.indices }.groupBy({ it.first }, { it.second })
        val checked = list.mapIndexed { i, p ->
            val why = doubts[i] ?: return@mapIndexed p
            p.copy(sure = false, why = (listOfNotNull(p.why) + why.map { "sweep: $it" }).joinToString("; "))
        }
        val added = mutableListOf<Proposal>()
        for (e in o["missing"] as? JsonArray ?: JsonArray(emptyList())) {
            val p = proposalOf(e, talk, swept = true) ?: continue
            if (!alreadyListed(p, checked + added)) added += p
        }
        return (checked + added).take(MAX_PROPOSALS)
    }

    /** The list as JSON text, as the mind is shown it and the Capture keeps it; [redact] withholds a secret-looking text. */
    fun toJson(list: List<Proposal>, redact: (String) -> String = { it }): String = JsonArray(list.map { p ->
        JsonObject(buildMap {
            put("action", JsonPrimitive(p.action.word))
            put("what", JsonPrimitive(redact(p.what)))
            p.target?.let { put("target", JsonPrimitive(it)) }
            p.runnerUp?.let { put("runner_up", JsonPrimitive(it)) }
            p.whenText?.let { put("when", JsonPrimitive(it)) }
            p.quote?.let { put("quote", JsonPrimitive(redact(it))) }
            put("sure", JsonPrimitive(p.sure))
            p.why?.let { put("unsure", JsonPrimitive(it)) }
            if (p.swept) put("swept", JsonPrimitive(true))
            p.confirmed?.let { put("confirmed", JsonPrimitive(redact(it))) }
        })
    }).toString()

    private fun JsonObject.text(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}
