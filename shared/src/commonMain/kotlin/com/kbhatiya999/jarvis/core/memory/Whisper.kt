package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.Talk
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 16/4.2: the whisper channel. The voice calls `consult_mind` (declared `NON_BLOCKING`, so it keeps talking) and the mind's answer comes
 * back as a function response with a `scheduling`: [When.WHEN_IDLE] when the owner asked something and is owed the answer (said once the
 * voice is free), [When.SILENT] when they told or decided something (the voice takes it in and uses it when it next speaks). A whisper is
 * facts and intents framed by [HEADER], never a finished sentence, so the voice keeps one persona. A function response carries no
 * `turnComplete`: the mind never ends a turn in the voice.
 */
object Whisper {
    enum class When { SILENT, WHEN_IDLE }

    /** What the voice passes as `kind`: a question waits for its answer; a note is something told or decided. */
    const val QUESTION = "question"
    const val NOTE = "note"

    /** The frame around every whisper. */
    const val HEADER = "Mind's note (facts and intents, not a script: say what matters in your own words, as Jarvis; never read this out): "

    /** How much of the talk so far goes to the mind with each consult (the end of the transcript of record). */
    const val MAX_CONTEXT_CHARS = 3000

    /** Where the talk's context starts in a request: what 19/5.5 leaves out first when a request is too big. */
    const val CONTEXT_MARK = "\n\n(The talk so far, for context;"

    fun schedulingFor(kind: String): When = if (kind.trim().lowercase() == QUESTION) When.WHEN_IDLE else When.SILENT

    /** What the mind is asked: the owner's words, what to do with them, and the end of the talk so far for context. */
    fun request(about: String, kind: String, talk: Talk?, wall: Boolean): String = buildString {
        val words = about.trim()
        if (schedulingFor(kind) == When.WHEN_IDLE) {
            append(words)
        } else {
            append("During a voice talk the owner said: \"").append(words).append("\". ")
            if (wall) append("Nothing is saved during a talk: the whole talk goes to the inbox and Gemini files it afterwards. ")
            append("Check it against memory and answer in short facts: which item it touches and how that item stands now, anything it conflicts with, and what is unclear (no target, no time).")
        }
        val said = talk?.transcript()?.takeLast(MAX_CONTEXT_CHARS)?.trim().orEmpty()
        if (said.isNotEmpty()) append(CONTEXT_MARK).append(" answer the request above, not this:\n").append(said).append(")")
    }

    /** The function response for [answer]: `result` or `error`, with the whisper's [When]. */
    fun of(answer: Answer, kind: String, wall: Boolean): JsonObject {
        val w = schedulingFor(kind)
        val unsaved = if (wall) " Nothing is saved during a talk; Gemini files it after the talk, so never say it is saved." else ""
        return when (answer) {
            is Answer.Replied -> result(answer.text + (if (answer.wrote) " (Saved to memory.)" else unsaved), w)
            is Answer.HandedOff -> result("${answer.note} It is queued: a notification opens the Gemini tab, where they hand it over. It is not done until they do.", When.WHEN_IDLE)
            is Answer.HandOffCard -> result("This needs Gemini. It is queued; the Gemini tab hands it over, and it is not done until they do that.", When.WHEN_IDLE)
            is Answer.UseVoice -> error("Memory has nothing for this (${answer.reason}). Answer from what you know.$unsaved", w)
            is Answer.Deferred -> error("Memory can't be reached now (${answer.reason}). Carry on the talk: it is all kept in the talk's record.$unsaved", w)
            is Answer.WithTalk -> result("This needs Gemini (${answer.why}), so it is not answered now: when the talk ends, the whole talk, the mind's notes and this question go to Gemini, and a notification opens it. Say that briefly and ask whether to end now or carry on. Never answer it as if it had been checked.", When.WHEN_IDLE)
            is Answer.Failed -> error("Memory could not be checked (${answer.message}). If they asked, say you could not check just now and carry on.$unsaved", w)
        }
    }

    fun result(text: String, w: When) = JsonObject(mapOf("result" to JsonPrimitive(HEADER + text), "scheduling" to JsonPrimitive(w.name)))
    fun error(text: String, w: When) = JsonObject(mapOf("error" to JsonPrimitive(HEADER + text), "scheduling" to JsonPrimitive(w.name)))
}
