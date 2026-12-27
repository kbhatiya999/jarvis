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
    /** Already added to the inbox: the entry stays only so the recording can still be played, until it is binned. */
    val sent: Boolean = false,
    /** 148/2.1 What it was said about (an item id, `local-rem:<id>`, or `card:<name>`), so it shows on that card. */
    val thing: String? = null,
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
    const val SENT_DETAIL = "Added to your inbox. The recording stays until you bin it."
    const val SAVED_LINE = "I saved what I heard in To sort."
    const val RECORDING_LINE = "I could not make out the words, so I kept a recording in To sort."
    const val NOT_SAVED_LINE = "I could not keep that."
    const val CANNOT_HEAR_LINE =
        "I can't hear you, because the offline speech model is missing. I will keep this reminder open."

    private val ANSWER_WORDS = setOf(
        "yes", "yeah", "yep", "no", "nope", "okay", "ok", "sure", "thanks", "thank", "you", "bye", "goodbye",
        "hello", "hi", "hey", "hmm", "um", "uh", "done", "later", "undo", "stop", "quiet", "jarvis", "please",
    )

    /** Noise is often read as one of these, so on their own they are not words. */
    private val STRAY_WORDS = setOf("the", "a", "and", "uh", "um", "huh", "hmm", "mm", "ah", "eh", "oh", "er")

    /** What a carried-out instruction is made of; a sentence with any other word says something more. */
    private val INSTRUCTION_WORDS = ANSWER_WORDS + setOf(
        "i", "im", "ive", "have", "did", "it", "its", "that", "this", "mark", "as", "finished", "finish", "complete",
        "move", "push", "snooze", "remind", "me", "to", "in", "at", "by", "for", "an", "half", "hour", "hours",
        "minute", "minutes", "today", "tonight", "tomorrow", "morning", "afternoon", "evening", "pm", "not", "skip",
        "drop", "delete", "cancel", "remove", "good", "forever", "one", "two", "three", "four", "five", "six", "seven",
        "eight", "nine", "ten", "eleven", "twelve", "fifteen", "twenty", "thirty", "forty", "fifty",
    )

    /** 148/2.1 A typed reminder's thing: the item it is about, else the reminder itself. */
    fun thingOfReminder(reminderId: String, aboutId: String?): String =
        aboutId?.takeIf { it.isNotBlank() } ?: "local-rem:$reminderId"

    /** 148/2.1 The thing behind a "Needs you" card, the same before and after its time passes. */
    fun thingOfCard(key: String): String = when (key.substringBefore(':')) {
        "ask", "ask_passed" -> "ask:${key.substringAfter(':')}"
        "coach_missed", "cant_alert" -> "coach:${key.substringAfter(':')}"
        else -> "card:$key"
    }

    /**
     * 148/2.1 What a card shows: its own sentences that are still waiting to be decided. A `card:` name is shared by later, unrelated
     * cards, so those show only what was said since [todayStartMs]; an item or reminder shows all of its own.
     */
    fun onThing(words: List<KeptWord>, thing: String, todayStartMs: Long): List<KeptWord> = words.filter {
        it.thing == thing && !it.sent && (!thing.startsWith("card:") || it.atMs >= todayStartMs)
    }

    fun title(word: KeptWord): String = word.text.ifBlank { RECORDING_TITLE }

    fun detail(word: KeptWord): String = when {
        word.sent -> SENT_DETAIL
        word.about.isNullOrBlank() -> DETAIL
        else -> "$DETAIL about ${word.about}"
    }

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

    /** True when [text] holds something beyond noise readings and stray filler. */
    fun hasRealWords(text: String?): Boolean = words(text).isNotEmpty()

    /** True when [text] is nothing but the instruction that was just carried out. */
    fun isOnlyInstruction(text: String?): Boolean =
        words(text).all { word -> word in INSTRUCTION_WORDS || word.all { it.isDigit() || it == ':' } }

    fun count(text: String?): Int = words(text).size

    private fun words(text: String?): List<String> =
        text.orEmpty().lowercase()
            .replace("[unk]", " ")
            .replace("'", "")
            .replace("’", "")
            .split(SEPARATORS)
            .filter { it.isNotEmpty() && it !in STRAY_WORDS }

    private val SEPARATORS = Regex("""[\s.,!?;:"()\[\]\-]+""")
}
