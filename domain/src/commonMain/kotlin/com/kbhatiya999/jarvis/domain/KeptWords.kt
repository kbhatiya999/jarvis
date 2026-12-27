package com.kbhatiya999.jarvis.domain

/**
 * 148/1.1 A sentence said to the coach that nothing has acted on. It stays on this phone, listed in "To sort", until the person decides.
 * [text] is what a recogniser heard (it may be wrong, or empty when only the [recording] could be kept); [recording] is a private file name;
 * [about] is the reminder being asked about, left null for a private one.
 */
data class KeptWord(
    val id: String,
    val atMs: Long,
    val text: String,
    val recording: String? = null,
    val about: String? = null,
)

/** The phone's own list of kept sentences. Nothing here is capped or expires: only the person removes an entry. */
interface KeptWordsPort {
    fun all(): List<KeptWord>

    /** Adds [word], or replaces the entry with the same id. False when it could not be written. */
    fun keep(word: KeptWord): Boolean

    /** Removes and returns the entry, or null when there is none. */
    fun remove(id: String): KeptWord?
}

/** 148/1.1 Pure rules for what is kept and what is said about it. */
object KeptWords {
    const val ID_PREFIX = "kept:"
    const val RECORDING_TITLE = "A recording (no words made out)"
    const val DETAIL = "Said to the coach"
    const val SAVED_LINE = "I saved what I heard in To sort."
    const val RECORDING_LINE = "I could not make out the words, so I kept a recording in To sort."
    const val NOT_SAVED_LINE = "I could not keep that."
    const val CANNOT_HEAR_LINE =
        "I can't hear you, because the offline speech model is missing. I will keep this reminder open."

    private const val SHORT_INSTRUCTION_WORDS = 6

    private val ANSWER_WORDS = setOf(
        "yes", "yeah", "yep", "no", "nope", "okay", "ok", "sure", "thanks", "thank", "you", "bye", "goodbye",
        "hello", "hi", "hey", "hmm", "um", "uh", "done", "later", "undo", "stop", "quiet", "jarvis", "please",
    )

    fun title(word: KeptWord): String = word.text.ifBlank { RECORDING_TITLE }

    fun detail(word: KeptWord): String = if (word.about.isNullOrBlank()) DETAIL else "$DETAIL about ${word.about}"

    /** True when [text] is only an answer to the coach (a fixed phrase, "yes", "thanks") or nothing at all: not a sentence to keep. */
    fun isOnlyAnswer(text: String?): Boolean {
        val words = words(text)
        if (words.isEmpty()) return true
        val phrase = words.joinToString(" ")
        // The command parsers ignore other scripts, so a mixed sentence must not reach them.
        val latin = phrase.all { it.code < 128 }
        if (latin && (CoachTurn.parseMainAnswer(phrase) != null || CoachTurn.parseDropAnswer(phrase) != null ||
                CoachTurn.parseCoachToggle(phrase) != null)
        ) {
            return true
        }
        return words.all { it in ANSWER_WORDS }
    }

    /** True when [text] is short enough to have been nothing but the instruction that was just carried out. */
    fun isShortInstruction(text: String?): Boolean = words(text).size <= SHORT_INSTRUCTION_WORDS

    private fun words(text: String?): List<String> =
        text.orEmpty().lowercase()
            .replace("[unk]", " ")
            .replace("'", "")
            .replace("’", "")
            .split(SEPARATORS)
            .filter { it.isNotEmpty() }

    private val SEPARATORS = Regex("""[\s.,!?;:"()\[\]\-]+""")
}
