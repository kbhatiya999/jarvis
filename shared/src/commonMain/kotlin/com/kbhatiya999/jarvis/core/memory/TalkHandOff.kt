package com.kbhatiya999.jarvis.core.memory

/**
 * 16/6.3: the Gemini app as the heavy fallback. Behind the wall, when something asked in a voice talk needs Gemini (no free model can run it
 * now, or the mind judged it needs the deep side), it is not handed off in the middle of the talk: it is kept on the talk ([Ask]), the voice
 * says it goes to Gemini when the talk ends, and when the talk is captured one hand-off carries the owner's words, why, the Capture's id and
 * the mind's notes ([prompt]), so Gemini starts already understanding the talk.
 */
object TalkHandOff {
    /** Something the owner asked in a talk that Gemini must answer: their words and why it went to Gemini. */
    data class Ask(val words: String, val why: String)

    /** At most this many asks are kept from one talk. */
    const val MAX_ASKS = 5

    /** The mind's notes as they go into the hand-off, at most. */
    const val MAX_NOTES_CHARS = 2_000

    /** [list] with [ask] added, once per words, at most [MAX_ASKS]. */
    fun add(list: List<Ask>, ask: Ask): List<Ask> =
        if (list.size >= MAX_ASKS || list.any { Proposals.normalize(it.words) == Proposals.normalize(ask.words) }) list else list + ask

    /**
     * The prompt: the owner's words as the request (several numbered), why, and as what the phone already has: the talk in the inbox as
     * [capture] (Gemini files it too, 16/6.1) and the mind's [notes] on one line, a secret-shaped line withheld.
     */
    fun prompt(asks: List<Ask>, capture: String?, notes: String?, nowLocal: String): String {
        val (request, why, saved) = parts(asks, capture, notes)
        return HandOff.prompt(request, nowLocal, Source.VOICE, why, saved)
    }

    /** 36/3.1 What [prompt] is made of (the request, why, what the phone already has), so the talk can wait in the tray as one item and go out with the rest from the Gemini tab. */
    fun parts(asks: List<Ask>, capture: String?, notes: String?): Triple<String, String, List<String>> {
        val request = if (asks.size == 1) asks.single().words.trim()
        else "a few things from my talk with Jarvis: " + asks.mapIndexed { i, a -> "${i + 1}. ${a.words.trim()}" }.joinToString(" ")
        val why = asks.map { it.why }.distinct().joinToString("; ")
        val notesLine = notes?.lines()?.map { if (MemoryConvert.secretShaped(it)) MemoryConvert.REDACTED else it.trim() }?.filter { it.isNotEmpty() }
            ?.joinToString(" / ")?.take(MAX_NOTES_CHARS)?.takeIf { it.isNotEmpty() }
        val saved = listOfNotNull(
            capture?.let { "the whole talk is in the inbox as capture=$it (answer first, then offer to file it)" },
            notesLine?.let { "the mind's notes on the talk: $it" },
        )
        return Triple(request, why, saved)
    }
}
