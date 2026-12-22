package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.HardRules

/**
 * One request waiting for Gemini: the person's words, and the same context a single hand-off carries ([HandOff.prompt]). Several wait together and leave as one bundle
 * ([HandOff.bundle]) on one tap. [captured] is the id of the raw Event the phone already wrote for these words.
 */
data class TrayItem(
    val id: String,
    val text: String,
    val at: Long,
    val source: Source,
    val why: String,
    val saved: List<String> = emptyList(),
    val captured: String? = null,
)

/**
 * Offload first: Gemini (the Jarvis skill, on the web or in the app) is where Jarvis's work goes by default, because the free API limits of the phone's own models are the scarce
 * thing and Gemini sees the whole memory. The phone keeps being the one the person talks to: it chats, reminds, asks, speaks up on its own and keeps the journal, and it
 * stays on top of what it handed over (it reads memory afterwards and says what changed). Small changes (postpone, done, remind, quiet) it makes itself in the edit lane ([EditLane]); only
 * deep work goes to Gemini, and a wake never does (nobody is there to paste).
 */
object Offload {
    /** The most requests one bundle carries (the clipboard and Gemini's box take only so much); the rest stay waiting and the next copy takes them. */
    const val BUNDLE_MAX_ITEMS = 100
    const val BUNDLE_MAX_CHARS = 80_000
    const val BATCH_50 = HardRules.MAX_CAPTURES_PER_BATCH
    const val BATCH_100 = HardRules.MAX_PHONE_CHANGES_PER_BATCH
    const val BATCH_ALL = 0
    val BATCH_OPTIONS = listOf(BATCH_50, BATCH_100, BATCH_ALL)

    fun maxItemsFor(batchSize: Int): Int = if (batchSize <= 0) Int.MAX_VALUE else batchSize
    fun batchLabel(batchSize: Int): String = if (batchSize <= 0) "All" else batchSize.toString()

    /** Whether a request from [source] goes through the edit lane and, when it is deep work, to Gemini first. A wake never does: nobody is there to paste, and looking around on its own is the phone's job. */
    fun applies(offloadFirst: Boolean, source: Source, canHandOff: Boolean): Boolean = offloadFirst && source != Source.WAKE && canHandOff
}
