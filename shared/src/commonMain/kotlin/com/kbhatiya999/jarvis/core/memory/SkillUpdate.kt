package com.kbhatiya999.jarvis.core.memory

/**
 * 34/1.1 Is a newer Gemini skill waiting? The version this app bundles ([Contract.EXPECTED_SKILL_VERSION], the one `docs/v3/gemini-skill.md` is generated from) against the version the graph's `Contract`
 * handshake reports (`skill_version`). Pure: no platform, no graph access; the Gemini tab and its badge only draw what this says.
 */
object SkillUpdate {
    enum class Status {
        /** The graph could not be read yet (no copy, not ready): nothing can be said, so no badge. */
        UNKNOWN,
        /** The graph is read and has no `Contract` version: the skill was never pasted (or never used once). An update is waiting. */
        NOT_INSTALLED,
        /** Gemini runs an older skill than this app bundles. An update is waiting. */
        UPDATE_WAITING,
        CURRENT,
        /** Gemini runs a newer skill than this app bundles: nothing to paste (the app is the old one). */
        NEWER,
    }

    /** What the handshake says. [known] is true once the phone has read the graph at least once ([h] null then means no `Contract` node). */
    fun status(h: Contract.Handshake?, known: Boolean, expected: Int = Contract.EXPECTED_SKILL_VERSION): Status {
        if (!known) return Status.UNKNOWN
        val v = h?.skillVersion ?: return Status.NOT_INSTALLED
        return when {
            v < expected -> Status.UPDATE_WAITING
            v > expected -> Status.NEWER
            else -> Status.CURRENT
        }
    }

    /** True for the badge on the Gemini tab and the numbered steps on its screen. */
    fun updateWaiting(s: Status): Boolean = s == Status.NOT_INSTALLED || s == Status.UPDATE_WAITING

    /** The one line of the screen's status row: "Gemini runs skill v8, this app has v13", "not installed" and so on. */
    fun line(s: Status, h: Contract.Handshake?, expected: Int = Contract.EXPECTED_SKILL_VERSION): String = when (s) {
        Status.UNKNOWN -> "Not known yet: memory has not been read. This app has skill v$expected."
        Status.NOT_INSTALLED -> "The Gemini skill is not installed (memory has no version from it). This app has skill v$expected."
        Status.UPDATE_WAITING -> "Gemini runs skill v${h?.skillVersion}, this app has v$expected."
        Status.CURRENT -> "Gemini runs skill v${h?.skillVersion}, the same as this app."
        Status.NEWER -> "Gemini runs skill v${h?.skillVersion}, newer than this app's v$expected: nothing to paste."
    }

    /** The steps to update the skill, in order, as plain text (the screen numbers them and links the first two). [firstTime]: the skill is not installed, so it is created instead of edited. */
    fun steps(firstTime: Boolean): List<String> =
        if (firstTime) listOf(
            "Open Gemini's Skills page on the web (the link below).",
            "Create a skill, \"Create manually\".",
            "Copy the name, the description and the instructions from the Gemini skill page of this app and paste each into its field.",
            "Save, wait until it says Saved, then tap Reconnect Jarvis memory below.",
        ) else listOf(
            "Open Gemini's Skills page on the web (the link below).",
            "Find the Jarvis skill, open its menu, \"Edit manually\".",
            "Copy the new instructions from the Gemini skill page of this app and replace everything in the instructions field with them. Your memories are not touched.",
            "Save, wait until it says Saved, then tap Reconnect Jarvis memory below.",
        )

    /** 34/1.4 The text the reconnect button types into Gemini on the web and sends. */
    const val RECONNECT_REQUEST = "@jarvis brief"
}
