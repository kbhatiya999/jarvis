package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Talk

/**
 * 16/4.3: the mind following a talk. Every so often (after [NOTE_EVERY_CHARS] new characters from the owner, a `consult_mind` note, and once at
 * the talk's end) it is shown the talk so far, what it knows from memory, and its own notes and list, and answers with updated notes and
 * proposals ([Proposals]). It never speaks and never writes memory; the list goes into the talk's Capture for Gemini.
 */
object Mind {
    /** New characters from the owner before the notes are brought up to date again: about a minute and a half of talk. */
    const val NOTE_EVERY_CHARS = 1200

    /** At least this long between two updates in a talk (free tier: one Gemini key). */
    const val MIN_GAP_MS = 60_000L

    /** The end of the transcript the mind is shown (its notes carry what came before). */
    const val MAX_TRANSCRIPT_CHARS = 24_000

    const val TIMEOUT_MS = 60_000L

    val SYSTEM = """
        You are the mind of Jarvis, following a voice talk between Jarvis and its owner. You never speak to the owner and you never change memory: Gemini files your list after the talk.
        Keep two things up to date and answer with JSON only, no other words:
        {"notes": "...", "proposals": [{"action": "add|reschedule|complete|drop|edit|note", "what": "...", "target": "...", "runner_up": "...", "when": "...", "quote": "...", "unsure": "...", "confirmed": "..."}], "names": [{"heard": "...", "name": "..."}]}
        notes: at most 12 short lines: what the talk is about, what is still open, what was decided. Jarvis is given them back if the connection drops, so write what it needs to carry on.
        proposals: one per change the owner wants in their memory or plans.
        - action: add (something new), reschedule (a new time), complete (done), drop (no longer wanted), edit (change what it says), note (a fact to keep).
        - what: the change in a few plain words.
        - target: the item it changes, as "id: title" from KNOWN or READ AHEAD; empty for something new or when nothing in KNOWN fits.
        - runner_up: a second item from KNOWN or READ AHEAD only when it fits about as well as the target; empty when the target is clear.
        - when: the time in the owner's words or as YYYY-MM-DDTHH:MM; empty if none was said.
        - quote: the owner's exact words this comes from, copied word for word from a User line. Never invent or tidy a quote; Jarvis's lines are never a quote.
        - unsure: why you are unsure (they only wondered, vented or joked, said a hypothetical like "I should just quit", contradicted themselves, two items fit, or it sounded like TV/movie/background speech not meant by the owner), or empty. Do not mark a real bill, fee, or payment due as unsure just because they sighed or quoted someone ("ugh, the fee again", "Mum says pay the bill").
        - confirmed: when the owner answered a question about this change (Jarvis asked "drop it for good?", "which one?", "what time?", or read the list back and asked for a yes), their exact words of the answer, copied from a User line; otherwise empty. When they chose an item or a time, put it in target or when as well.
        names: words in a User line that the speech recogniser misheard and that are really a name from NAMES: heard copied exactly from the User line, name exactly as NAMES spells it. Only when you are confident (it sounds alike and fits the talk); never for a name said right, never a name that is not in NAMES. Empty when none.
        Update the list you are given: keep what still stands, change what the owner corrected, remove what they took back. Never list the same change twice. Do not miss a detail the owner said: a time, a name, a number, a condition.
    """.trimIndent()

    /** What the mind is shown each time. */
    fun request(talk: Talk, known: String, nowLocal: String, privateWithheld: Boolean): String = buildString {
        append("Local time: ").append(nowLocal).append("\n\n")
        append("KNOWN (from memory, read-only").append(if (privateWithheld) "; private items withheld" else "").append("):\n").append(known.ifBlank { "(nothing read yet)" }).append("\n\n")
        // 16/4.7: what memory holds about the things the owner named, read ahead; their ids are good targets.
        val ahead = FastReads.render(talk.readAhead.values, !privateWithheld)
        if (ahead.isNotEmpty()) append("READ AHEAD (items the owner named in this talk and what is linked to them):\n").append(ahead).append("\n\n")
        // 16/5.3: names the transcript may have misheard.
        val names = NameFixes.shown(talk.names, !privateWithheld)
        if (names.isNotEmpty()) append("NAMES (from memory; the transcript may have misheard them):\n").append(names.joinToString(", ")).append("\n\n")
        append("YOUR NOTES SO FAR:\n").append(talk.notes?.takeIf { it.isNotBlank() } ?: "(none yet)").append("\n\n")
        append("YOUR LIST SO FAR:\n").append(Proposals.toJson(talk.proposals)).append("\n\n")
        val t = talk.transcript()
        append("THE TALK (transcript of record").append(if (t.length > MAX_TRANSCRIPT_CHARS) ", its end; your notes hold the start" else "").append("):\n")
        append(t.takeLast(MAX_TRANSCRIPT_CHARS))
    }

    // ---- 16/4.4: the end-of-talk sweep

    /** A talk shorter than this (its transcript) is not swept: the last notes update read all of it at once. */
    const val SWEEP_MIN_CHARS = 2_000

    /** All one sweep call may carry, prompt, list and part together: about 6K tokens, well under 8K. */
    const val SWEEP_CALL_CHARS = 24_000

    /** The smallest part of the transcript a sweep call carries, however long the list is. */
    const val SWEEP_MIN_PART_CHARS = 4_000

    val SWEEP_SYSTEM = """
        You are the mind of Jarvis. A voice talk with the owner has ended. You are checking one part of its transcript against the list of proposed changes drafted during the talk, so nothing is missed and nothing is wrong. You never speak and never change memory.
        Answer with JSON only: {"missing": [...], "doubts": [{"item": 1, "why": "..."}]}
        missing: a change the owner wants that this part shows and the list does not have, in the list's shape: {"action": "add|reschedule|complete|drop|edit|note", "what": "...", "target": "...", "runner_up": "...", "when": "...", "quote": "...", "unsure": "..."}. The quote is the owner's exact words copied from a User line of this part. Look hard for details: a time, a name, a number, a condition, a second thing said in the same breath.
        doubts: an item on the list (its number) that this part contradicts or does not support as written: a different time, a correction later on, a joke or venting, something only wondered about, or TV/background speech not meant by the owner. Say why in a few words.
        Empty arrays when there is nothing. Never repeat what is on the list already.
    """.trimIndent()

    /**
     * The transcript of [talk] in parts of whole turns, each at most [partChars] characters (a single longer turn is cut). Each part after the
     * first starts with the turn before it, marked as context, so a change said across a part's edge is not lost.
     */
    fun parts(talk: Talk, partChars: Int): List<String> {
        val turns = talk.turns.map { t ->
            buildString {
                if (t.user.isNotEmpty()) append("User: ").append(t.user).append('\n')
                if (t.jarvis.isNotEmpty()) append("Jarvis: ").append(t.jarvis).append('\n')
            }
        }.flatMap { if (it.length <= partChars) listOf(it) else it.chunked(partChars) }
        val parts = mutableListOf<String>()
        var current = StringBuilder()
        var last: String? = null
        for (t in turns) {
            if (current.isNotEmpty() && current.length + t.length > partChars) {
                parts += current.toString().trimEnd()
                current = StringBuilder()
                last?.takeIf { it.length + t.length <= partChars }?.let { current.append(CONTEXT_MARK).append(it).append(CONTEXT_END) }
            }
            current.append(t)
            last = t
        }
        if (current.isNotEmpty()) parts += current.toString().trimEnd()
        return parts
    }

    const val CONTEXT_MARK = "(the turn before, for context:)\n"
    const val CONTEXT_END = "(this part:)\n"

    /** How many characters of transcript a sweep call can carry next to [list]. */
    fun partChars(list: List<Proposals.Proposal>): Int =
        (SWEEP_CALL_CHARS - SWEEP_SYSTEM.length - Proposals.toJson(list).length - 500).coerceAtLeast(SWEEP_MIN_PART_CHARS)

    /** What one sweep call is shown: the list, numbered, and one part. */
    fun sweepRequest(list: List<Proposals.Proposal>, part: String, index: Int, of: Int): String = buildString {
        append("THE LIST (numbered from 1):\n")
        if (list.isEmpty()) append("(empty)\n")
        list.forEachIndexed { i, p -> append(i + 1).append(". ").append(Proposals.toJson(listOf(p)).removePrefix("[").removeSuffix("]")).append('\n') }
        append("\nPART ").append(index + 1).append(" OF ").append(of).append(" OF THE TALK:\n").append(part)
    }

    /** The line added to the notes when the sweep could not check every part. */
    fun sweepShort(checked: Int, of: Int) = "(The end-of-talk check covered only $checked of $of parts of the transcript: read the transcript for what may be missing.)"

    /** Characters the owner has said in [talk] so far. */
    fun ownerChars(talk: Talk): Int = talk.turns.sumOf { it.user.length }

    /** Whether the notes are due: enough new words since the last update, and not too soon after it (a [force]d update needs only new words). */
    fun due(talk: Talk, now: Long, force: Boolean = false): Boolean {
        val new = ownerChars(talk) - talk.notedChars
        if (new <= 0) return false
        return force || (new >= NOTE_EVERY_CHARS && now - talk.notedAt >= MIN_GAP_MS)
    }
}
