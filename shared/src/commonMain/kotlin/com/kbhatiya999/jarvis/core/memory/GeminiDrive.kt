package com.kbhatiya999.jarvis.core.memory

/**
 * 11/3: what Jarvis may do in the Gemini app after it opens it, and how it says what happened. The Android half (`GeminiAccountWatcher`) looks at one screen at a time and acts; this is the pure half:
 * the order of the steps and the words. Every sentence is about what was actually done: "sent" is only said when the Send button was found and pressed, never from hope.
 */
object GeminiDrive {
    /** How much Jarvis does for the person once the Gemini app is open. */
    enum class Mode { OFF, TYPE, SEND;
        companion object { fun of(s: String?): Mode = entries.firstOrNull { it.name.equals(s, ignoreCase = true) } ?: OFF }
    }

    enum class Step { SWITCH_TASK, FILL, SEND, LIVE, CHECK_ACCOUNT }

    /** The steps for an open of the Gemini app, in order. [prompt] is what would be typed (none for "just open" or "talk"); [live] starts Gemini Live instead of typing; [checkAccount] reads which account it is on, last. */
    fun plan(mode: Mode, hasPrompt: Boolean, live: Boolean, checkAccount: Boolean): List<Step> = buildList {
        if (live) add(Step.LIVE)
        else if (hasPrompt && mode != Mode.OFF) {
            add(Step.SWITCH_TASK); add(Step.FILL)
            if (mode == Mode.SEND) add(Step.SEND)
        }
        if (checkAccount) add(Step.CHECK_ACCOUNT)
    }

    data class Result(val step: Step, val ok: Boolean, val note: String = "")

    /** One honest line for what the steps came to ([results] in the order they ran; a step that never ran is absent). */
    fun summary(results: List<Result>, accountLine: String?): String {
        val by = results.associateBy { it.step }
        val parts = ArrayList<String>()
        by[Step.FILL]?.let { r ->
            val task = by[Step.SWITCH_TASK]
            parts += when {
                !r.ok -> "I could not type into Gemini (${r.note.ifBlank { "no text field found" }}): paste it yourself, it is copied."
                by[Step.SEND]?.ok == true -> "Typed it into Gemini and pressed send."
                by[Step.SEND] != null -> "Typed it into Gemini, but I could not press send (${by.getValue(Step.SEND).note.ifBlank { "no Send button found" }}): tap send yourself."
                else -> "Typed it into Gemini: read it and tap send."
            }
            if (task != null && !task.ok && r.ok) parts += "I could not switch to Task (${task.note.ifBlank { "not found" }}), so it is in the chat as it was."
            if (task != null && task.ok && task.note.isNotBlank()) parts += task.note
        }
        by[Step.LIVE]?.let { parts += if (it.ok) "Started Gemini Live." else "I could not start Gemini Live (${it.note.ifBlank { "button not found" }}): tap it yourself." }
        accountLine?.let { parts += it }
        return parts.joinToString(" ")
    }

    /** The one place to say a handed-over text is cut: the Gemini chat box takes plenty, but a share into Jarvis keeps this many characters. */
    const val SHARED_MAX_CHARS = 6_000
}
