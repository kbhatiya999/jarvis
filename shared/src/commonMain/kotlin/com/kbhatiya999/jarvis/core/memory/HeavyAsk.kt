package com.kbhatiya999.jarvis.core.memory

/**
 * 40/4.3 A heavy topic asks first. An item that takes several talks or is emotionally heavy (a big decision, a long evaluation) carries `heavy: true` in the graph, written only by the skill: the phone never
 * guesses it from the words, the title or how often it was ignored ([isHeavy] reads the marks the working set holds, nothing else).
 *
 * Before Jarvis raises a heavy item it asks only [question] ("Is today a good day to talk about X?"), alone (never in a batch with other things), with no model request: the words are fixed. "Yes" opens the talk
 * (the person answered: the item's neglect count ends). "No" ends the talk with the reason `not_now` as always; for a heavy item the phone then counts a "not today" ([Neglect.Store.notToday], not a miss), keeps
 * the item quiet for the rest of the day (the gate: [SpeakPolicy.State.notToday]) and asks again in the next ask window ([nextTry]) by moving its planned step there, a `later` change that Gemini applies or
 * overrules.
 */
object HeavyAsk {
    /** The one thing said first, in the person's words. [title] is the item's own title; a private item that may not be read aloud is "that private matter". */
    fun question(title: String, readable: Boolean = true): String = "Is today a good day to talk about ${if (readable) title.trim().ifEmpty { "something heavy" } else "that private matter"}?"

    /** The voice's rule for a talk that opens with [question]: wait for the answer, then follow it. Added to the wake talk's instructions only for a heavy item. */
    const val VOICE_RULE =
        "THIS IS A HEAVY SUBJECT: ask only that one question and stop. If they say yes, call consult_mind with their words (kind note) and then talk about it with what it says, gently. " +
            "If they say no, not today or later, say a few kind words, pass it to consult_mind, then call end_conversation with reason not_now. Do not start the subject unless they say yes."

    /** True when the graph marked [id] heavy (the working set's `heavy_ids`). Never a guess. */
    fun isHeavy(id: String, heavyIds: Set<String>) = id in heavyIds

    /**
     * The first moment to try again after "not today" on the local date of [now]: the next ask window on a later day (the windows decide when), else the next waking moment of the next day. [windowAt] is
     * [AskWindows.nextOpen] from tomorrow's start; [fallback] the next day's first awake moment.
     */
    fun nextTry(windowAt: Long?, fallback: Long): Long = windowAt ?: fallback
}
